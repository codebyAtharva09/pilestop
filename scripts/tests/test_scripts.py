import io
import json
import subprocess
import sys
from datetime import datetime, timedelta
from pathlib import Path

import pytest

SCRIPTS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SCRIPTS))
import cloud_latency  # noqa: E402
import fog_backtest  # noqa: E402
import latency_report as lr  # noqa: E402
import render_clips  # noqa: E402
import write_config  # noqa: E402
import fog_finder  # noqa: E402
import physics  # noqa: E402


def trial(e2e, cloud=300, offset=-40, **kw):
    return {"t0": 1000, "t1": 1200, "t2": 1300, "t3": 1200 + cloud, "t4": 1000 + e2e, "clockOffsetMs": offset, "network": "4G", **kw}


class TestLatencyReport:
    def test_percentiles_are_nearest_rank(self):
        xs = list(range(1, 101))
        assert lr.percentile(xs, 50) == 50
        assert lr.percentile(xs, 95) == 95
        assert lr.percentile(xs, 100) == 100

    def test_percentile_is_always_a_measured_value(self):
        xs = [120.0, 340.0, 560.0, 980.0]
        assert lr.percentile(xs, 95) in xs

    def test_review_focus_5_trials_without_a_clock_offset_are_excluded_and_counted(self):
        s = lr.summarise([trial(1500), trial(2500), trial(99_999, offset=None)])
        assert s["n"] == 2 and s["excluded"] == 1
        assert s["max"] == 2500          # the wrong 99,999 never reaches the percentiles

    def test_end_to_end_is_t4_minus_t0_and_cloud_is_t3_minus_t1(self):
        s = lr.summarise([trial(2000, cloud=450)])
        assert s["p50"] == 2000 and s["cloud"]["p50"] == 450

    def test_no_usable_trials_says_no_data_instead_of_a_number(self):
        s = lr.summarise([trial(1500, offset=None)])
        assert s["n"] == 0 and s["p95"] is None
        assert "no data" in lr.render(s)

    def test_fewer_than_50_trials_is_flagged_as_a_small_sample_not_hidden(self):
        small = lr.render(lr.summarise([trial(1500)] * 49))
        assert "SMALL SAMPLE: 49 trials" in small and "never as a guarantee" in small
        assert "1500 ms" in small                      # the number is still printed: the sample size is what is flagged
        assert "SMALL SAMPLE" not in lr.render(lr.summarise([trial(1500)] * 50))

    def test_stages_add_up_to_end_to_end(self):
        s = lr.summarise([trial(1000, cloud=300)])
        assert s["to_aws"]["p50"] == 200 and s["cloud"]["p50"] == 300 and s["p50"] == 1000
        assert s["to_sound"]["p50"] == 1000 - 200 - 300      # t4 - t3

    def test_a_run_that_joined_an_older_incident_is_counted_and_only_dropped_on_request(self):
        rows = [trial(900)] * 3 + [dict(trial(900), t0=-60_000)]          # t1 - t0 = 60 s: the incident was opened a minute earlier
        kept, dropped = lr.summarise(rows), lr.summarise(rows, exclude_joined=True)
        assert kept["n"] == 4 and kept["joined_older"] == 1
        assert dropped["n"] == 3 and dropped["joined_older"] == 1
        assert "INCLUDED" in lr.render(kept) and "left out" in lr.render(dropped)

    def test_no_clock_offset_is_always_left_out_and_counted(self):
        s = lr.summarise([trial(900)] * 2 + [trial(900, offset=None)])
        assert s["n"] == 2 and s["excluded"] == 1

    def test_bad_p(self):
        with pytest.raises(ValueError):
            lr.percentile([1], 0)


class TestFogBacktest:
    def fake(self, vis):
        def f(lat, lon, start, end):
            times = [f"2025-12-15T{h:02d}:00" for h in range(24)]
            return {"hourly": {"time": times, "visibility": [vis(h) for h in range(24)]}}
        return f

    def test_armed_only_between_04_and_09_ist_with_visibility_under_1000(self):
        rows = fog_backtest.backtest(28.1, 77.0, "2025-12-15", "2025-12-15", self.fake(lambda h: 300))
        armed = {int(t[11:13]) for t, v, a in rows if a}
        assert armed == {4, 5, 6, 7, 8}

    def test_exactly_1000_is_not_armed_and_clear_air_is_not_armed(self):
        assert not fog_backtest.is_armed(1000, datetime(2025, 12, 15, 6, 0))
        assert not fog_backtest.is_armed(20_000, datetime(2025, 12, 15, 6, 0))
        assert not fog_backtest.is_armed(None, datetime(2025, 12, 15, 6, 0))

    def test_summer_is_never_armed(self):
        assert not fog_backtest.is_armed(100, datetime(2026, 7, 10, 5, 0))


class TestRenderClips:
    def test_four_clips_with_the_ids_the_app_expects(self):
        c = render_clips.clips()
        assert list(c) == ["confirmed_500", "confirmed_1000", "confirmed_2000", "confirmed_3000"]
        assert "500 metres" in c["confirmed_500"] and "3 kilometres" in c["confirmed_3000"]

    def test_hindi_clips_have_their_own_ids_say_reduce_speed_and_never_brake(self):
        c = render_clips.clips("hi")
        assert list(c) == ["confirmed_500_hi", "confirmed_1000_hi", "confirmed_2000_hi", "confirmed_3000_hi"]
        for text in c.values():
            assert "सावधान" in text and "गति कम करें" in text           # "careful" ... "reduce speed"
            assert "ब्रेक" not in text and "तुरंत" not in text          # never "brake" or "immediately"
        assert "500 मीटर" in c["confirmed_500_hi"] and "3 किलोमीटर" in c["confirmed_3000_hi"]

    def test_wording_is_english_and_never_says_brake_or_immediately(self):
        for text in render_clips.clips().values():
            assert text.isascii()
            assert "Reduce speed" in text
            assert "brake" not in text.lower() and "immediately" not in text.lower()

    def test_request_is_neural_kajal_indian_english(self):
        class P:
            def synthesize_speech(self, **kw):
                self.kw = kw
                return {"AudioStream": io.BytesIO(b"mp3")}
        p = P()
        assert render_clips.render(p, "x") == b"mp3"
        assert (p.kw["VoiceId"], p.kw["Engine"], p.kw["LanguageCode"]) == ("Kajal", "neural", "en-IN")

    def test_missing_voice_fails_early(self):
        class P:
            def describe_voices(self, **kw):
                return {"Voices": [{"Id": "Aditi"}]}

            def synthesize_speech(self, **kw):
                raise RuntimeError("voice not available")
        with pytest.raises(SystemExit):
            render_clips.check_voice(P())

    def test_an_empty_voice_list_is_double_checked_by_a_real_synthesis(self):
        class P:
            calls = 0

            def describe_voices(self, **kw):
                return {"Voices": []}          # what a brand-new account returned

            def synthesize_speech(self, **kw):
                P.calls += 1
                return {"AudioStream": io.BytesIO(b"mp3")}
        render_clips.check_voice(P())
        assert P.calls == 1


class TestConfig:
    OUT = {"Region": "ap-south-1", "IotEndpoint": "x-ats.iot.ap-south-1.amazonaws.com", "IdentityPoolId": "ap-south-1:p"}

    def test_the_app_gets_the_phone_identity_pool(self):
        app = write_config.build_config(self.OUT)
        assert app["identityPoolId"] == "ap-south-1:p"
        assert set(app) == {"region", "iotEndpoint", "identityPoolId"}

    def test_real_cdk_output_names_with_prefixes_and_hashes_are_understood(self):
        real = {"Region": "ap-south-1", "IotIotEndpointB5D6665E": "e", "IotIdentityPoolId192F4564": "phones"}
        app = write_config.build_config(real)
        assert (app["iotEndpoint"], app["identityPoolId"]) == ("e", "phones")

    def test_a_missing_output_stops_with_a_clear_message(self):
        with pytest.raises(SystemExit):
            write_config.build_config({"Region": "ap-south-1"})

    def test_generated_config_files_are_not_committed(self):
        gi = (SCRIPTS.parent / ".gitignore").read_text(encoding="utf-8")
        assert "config.json" in gi


def test_physics_matches_the_plan_table():
    assert [round(x) for x in physics.stopping_distance(75)] == [31, 36, 67]
    assert [round(x) for x in physics.stopping_distance(60)] == [25, 23, 48]


class TestFogFinder:
    TOWNS = {"A": (28.0, 77.0), "B": (27.0, 78.0)}
    NOW = datetime(2026, 12, 18, 16, 40, tzinfo=fog_finder.IST)

    def payload(self, values):
        return {"hourly": {"time": [f"2026-12-{d:02d}T{h:02d}:00" for d, h in values], "visibility": list(values.values())}}

    def test_only_foggy_towns_are_listed_lowest_first_with_their_window(self):
        a = self.payload({(18, 16): 8000, (19, 5): 400, (19, 6): 150, (19, 9): 5000})
        b = self.payload({(18, 16): 9000, (19, 5): 7000})
        found = fog_finder.find_fog(self.TOWNS, [a, b], self.NOW)
        assert [e["town"] for e in found] == ["A"]
        e = found[0]
        assert (e["now_m"], e["lowest_m"], e["lowest_at"].hour, e["first_at"].hour, e["last_at"].hour) == (8000, 150, 6, 5, 6)

    def test_hours_outside_the_window_and_missing_values_are_ignored(self):
        a = self.payload({(18, 10): 50, (18, 16): None, (20, 23): 50})
        assert fog_finder.find_fog(self.TOWNS, [a, a], self.NOW) == []

    def test_a_missing_current_hour_prints_as_not_available(self, monkeypatch, capsys):
        now = datetime.now(fog_finder.IST)
        later = now + timedelta(hours=1)
        payload = {"hourly": {"time": [f"{now:%Y-%m-%dT%H}:00", f"{later:%Y-%m-%dT%H}:00"], "visibility": [None, 200]}}
        monkeypatch.setattr(fog_finder, "fetch", lambda towns, days: [payload] * len(towns))
        monkeypatch.setattr(sys, "argv", ["fog_finder.py"])
        assert fog_finder.main() == 0
        assert "now n/a)" in capsys.readouterr().out

    def test_exactly_the_limit_is_not_fog(self):
        a = self.payload({(18, 17): 1000})
        assert fog_finder.find_fog(self.TOWNS, [a, a], self.NOW) == []


class TestCloudLatency:
    def test_a_trial_stop_brakes_to_rest_at_the_asked_place(self):
        line = cloud_latency.load_line("dme-nuh", "N")
        rows = cloud_latency.stop_rows(line, 3600)
        assert rows[-1]["speedKmh"] == 0 and rows[0]["speedKmh"] == 75
        assert (rows[-1]["lat"], rows[-1]["lon"]) == line[360]
        assert rows[0]["lat"] < rows[-1]["lat"]          # northbound: it came from the south

    def test_no_place_is_reused_while_its_incident_can_still_be_joined(self):
        plan = cloud_latency.schedule(50)
        places = [(t["corridor"], t["dir"], t["chainageM"]) for t in plan]
        distinct = len(set(places))
        assert len(plan) == 50 and distinct >= 20
        assert len(set(places[:distinct])) == distinct          # every place is used once before any is used again

    def test_places_keep_clear_of_exclusions_and_service_roads(self):
        assert 2400 not in cloud_latency.spots("yew-mathura", "N")     # beside the toll plaza at 2500 m
        for direction in ("N", "S"):
            line = cloud_latency.load_line("dme-nuh", direction)
            assert cloud_latency.spots("dme-nuh", direction), direction
            assert all(1800 <= x <= (len(line) - 1) * 10 for x in cloud_latency.spots("dme-nuh", direction))


class TestAbuseCheck:
    def test_every_bad_case_is_really_bad_and_the_ttl_case_asks_for_the_far_future(self):
        import abuse_check
        plan = abuse_check.cases("t")
        by = {label: (msg, stored) for label, msg, stored in plan}
        assert by["latitude 999"][0]["lat"] == 999 and by["latitude 999"][1] is False
        assert by["9,000 km/h"][0]["speedKmh"] == 9000 and by["9,000 km/h"][1] is False
        assert by["5 minutes old"][0]["ts"] < by["latitude 999"][0]["ts"] - 5 * 60_000 and by["5 minutes old"][1] is False
        assert by["asks to be kept until 2286"][0]["expiresAt"] == 9_999_999_999 and by["asks to be kept until 2286"][1] is True
        assert all(m["deviceId"].startswith("abuse-") for _, m, _ in plan)


class TestLoadTest:
    def test_followers_are_spread_between_300_m_and_3_km_behind_the_first_stop(self):
        import load_test
        xs = load_test.layout(50)
        assert len(xs) == 48
        assert xs == sorted(xs, reverse=True)
        assert load_test.SPOT_M - xs[0] == 300 and abs((load_test.SPOT_M - xs[-1]) - 3000) <= 1
        assert load_test.layout(2) == [] and load_test.layout(3) == [load_test.SPOT_M - 300]


class TestEvidenceMasking:
    def test_account_ids_endpoints_api_ids_and_pools_never_get_through(self):
        import aws_evidence
        raw = ("arn:aws:iam::473845347687:role/x a17vex9ykehjyp-ats.iot.ap-south-1.amazonaws.com https://5rquku7pbl.execute-api.ap-south-1.amazonaws.com "
               "ap-south-1:94be844f-63c2-409b-86a6-f44bc1e46c5a")
        out = aws_evidence.mask(raw)
        for secret in ("473845347687", "a17vex9ykehjyp", "5rquku7pbl", "94be844f"):
            assert secret not in out
        assert "<account-id>" in out and "<iot-endpoint>" in out and "<identity-pool-id>" in out

    def test_ordinary_numbers_are_left_alone(self):
        import aws_evidence
        assert aws_evidence.mask("113 ms, 50 trials, 1797606949514") == "113 ms, 50 trials, 1797606949514"


class TestScanAll:
    def test_every_page_is_read_not_just_the_first(self):
        import ddbscan

        class Table:
            pages = [{"Items": [1, 2], "LastEvaluatedKey": {"k": 1}}, {"Items": [3], "LastEvaluatedKey": {"k": 2}}, {"Items": [4]}]

            def __init__(self):
                self.calls = []

            def scan(self, **kw):
                self.calls.append(kw)
                return self.pages[len(self.calls) - 1]

        t = Table()
        assert ddbscan.scan_all(t, FilterExpression="x") == [1, 2, 3, 4]
        assert t.calls[0] == {"FilterExpression": "x"} and t.calls[1]["ExclusiveStartKey"] == {"k": 1} and t.calls[2]["ExclusiveStartKey"] == {"k": 2}
