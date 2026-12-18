import json
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "replay"))
import replay  # noqa: E402

DEVICES = json.loads((ROOT / "replay" / "devices.example.json").read_text(encoding="utf-8"))
NOW = 1_800_000_000_000


def test_I1_two_trials_dry_run_prints_a_start_for_A_and_B_and_an_S1_stop_at_t_plus_45(capsys):
    rc = subprocess.run([sys.executable, str(ROOT / "replay" / "replay.py"), "--scenario", "I1", "--trials", "2", "--dry-run"],
                        capture_output=True, text=True, encoding="utf-8")
    assert rc.returncode == 0
    out = rc.stdout
    assert out.count("START_REPLAY") == 4                      # A and B, two trials
    assert "T001" in out and "T002" in out
    assert out.count("SIMULATED S1_second_stop stops") == 2


def test_each_trial_starts_both_phones_together_five_seconds_ahead():
    sched = replay.build_schedule("I1", 1, DEVICES, NOW)
    starts = [s for s in sched if s["payload"].get("cmd") == "START_REPLAY"]
    assert len(starts) == 2
    assert {s["payload"]["startAtMs"] for s in starts} == {NOW + 5_000}
    assert {s["topic"] for s in starts} == {f"kohra/control/{DEVICES['A']}", f"kohra/control/{DEVICES['B']}"}
    assert [s["payload"]["traceId"] for s in starts] == ["dme-nuh/A_stop", "dme-nuh/B_approach"]


def test_the_synthetic_stop_comes_about_45_s_after_A_stops_and_is_labelled_replay():
    sched = replay.build_schedule("I1", 1, DEVICES, NOW)
    stop = next(s for s in sched if "SIMULATED" in s["note"])
    assert stop["payload"]["replay"] is True
    assert stop["payload"]["deviceId"].startswith("replay-T001-")        # a synthetic id, never a real phone
    assert stop["topic"].startswith("$aws/rules/kohra_stop/v1/replay-T001-")
    a_stop = next(r for r in replay.load_trace("A_stop") if r["speedKmh"] < 5)["t"]
    s_off = stop["at_ms"] - (NOW + 5_000)
    assert 40_000 <= s_off - a_stop <= 50_000


def test_the_synthetic_stop_message_matches_the_stop_schema():
    from jsonschema import Draft202012Validator  # pip install jsonschema (a test-only dependency)
    schema = json.loads((ROOT / "shared" / "schemas" / "stop.schema.json").read_text(encoding="utf-8"))
    for s in replay.build_schedule("I1", 3, DEVICES, NOW):
        if "SIMULATED" in s["note"]:
            errors = list(Draft202012Validator(schema).iter_errors(s["payload"]))
            assert errors == [], errors


def test_control_messages_match_the_control_schema():
    from jsonschema import Draft202012Validator
    schema = json.loads((ROOT / "shared" / "schemas" / "control.schema.json").read_text(encoding="utf-8"))
    for sc in replay.SCENARIOS:
        for s in replay.build_schedule(sc, 1, DEVICES, NOW):
            if s["payload"].get("cmd"):
                assert list(Draft202012Validator(schema).iter_errors(s["payload"])) == [], sc


def test_scenarios_without_a_synthetic_vehicle_publish_nothing_themselves():
    for sc in ("I2", "N1", "N2", "N3", "N4"):
        assert all(s["payload"].get("cmd") for s in replay.build_schedule(sc, 1, DEVICES, NOW)), sc


def test_every_scenario_names_traces_that_exist():
    for a, b, synth in replay.SCENARIOS.values():
        for t in [a, b, *synth]:
            assert (ROOT / "data" / "traces" / "dme-nuh" / f"{t}.csv").exists(), t
