import json
import unittest

from lambdas import ack, api, fog_refresh, register
from tests.fakes import make_ctx


def seed_alert(ctx, device="b", sent_off=2.0, stop_off=0.0):
    t0 = int(ctx.now() * 1000)
    ctx.store.try_put_alert({"incident_id": "i1", "device_id": device, "sent_ms": t0 + int(sent_off * 1000),
                             "stop_time_ms": t0 + int(stop_off * 1000), "distance_m": 700})
    return t0


class AckTests(unittest.TestCase):
    def test_latency_is_measured_from_the_stop_not_from_the_backend(self):
        ctx, _ = make_ctx()
        t0 = seed_alert(ctx, sent_off=1.5)
        out = ack.process_ack(ctx, {"device_id": "b", "incident_id": "i1",
                                    "received_ms": t0 + 2000, "audio_start_ms": t0 + 2300})
        self.assertEqual(out["status"], "recorded")
        self.assertEqual((out["StopToSentMs"], out["DeliveryMs"], out["EndToEndMs"]), (1500.0, 500.0, 2300.0))
        stored = ctx.store.get_alert("i1", "b")
        self.assertEqual(stored["end_to_end_ms"], 2300)

    def test_negative_latency_means_clock_skew_and_is_not_charted(self):
        ctx, _ = make_ctx()
        t0 = seed_alert(ctx)
        out = ack.process_ack(ctx, {"device_id": "b", "incident_id": "i1",
                                    "received_ms": t0 + 100, "audio_start_ms": t0 + 400})
        self.assertEqual(out["status"], "clock_skew")
        self.assertNotIn("end_to_end_ms", ctx.store.get_alert("i1", "b"))

    def test_unknown_alert_or_bad_ack_is_ignored(self):
        ctx, _ = make_ctx()
        self.assertEqual(ack.process_ack(ctx, {"device_id": "x", "incident_id": "none",
                                               "received_ms": 1, "audio_start_ms": 2})["status"], "ignored")
        self.assertEqual(ack.process_ack(ctx, {"device_id": "x"})["status"], "ignored")

    def test_embedded_metric_format_line(self):
        line = json.loads(ack.emf({"EndToEndMs": 1800.0}, 123))
        self.assertEqual(line["EndToEndMs"], 1800.0)
        self.assertEqual(line["_aws"]["CloudWatchMetrics"][0]["Namespace"], "Kohra")
        self.assertEqual(line["_aws"]["CloudWatchMetrics"][0]["Dimensions"], [[]])


class ApiTests(unittest.TestCase):
    def test_latency_endpoint_reports_percentiles_of_measured_acks_only(self):
        ctx, _ = make_ctx()
        for i, e2e in enumerate([1200, 1500, 1800, 2500, 4000]):
            t0 = seed_alert(ctx, device=f"d{i}")
            ack.process_ack(ctx, {"device_id": f"d{i}", "incident_id": "i1",
                                  "received_ms": t0 + 2000, "audio_start_ms": t0 + e2e + 2000})
        body = json.loads(api.route(ctx, "/latency")["body"])
        self.assertEqual(body["end_to_end"]["n"], 5)
        self.assertIn("measured on real phones", body["note"])
        seed_alert(ctx, device="never-acked")
        self.assertEqual(json.loads(api.route(ctx, "/latency")["body"])["end_to_end"]["n"], 5)

    def test_empty_latency_is_null_not_zero(self):
        ctx, _ = make_ctx()
        body = json.loads(api.route(ctx, "/latency")["body"])
        self.assertIsNone(body["end_to_end"]["p95_ms"])

    def test_refusals_come_with_counts_by_reason(self):
        ctx, _ = make_ctx()
        for reason in ("GPS_ACCURACY", "GPS_ACCURACY", "STALE_FIX"):
            ctx.store.put_refusal("d", reason, "", 1.0)
        body = json.loads(api.route(ctx, "/refusals")["body"])
        self.assertEqual(body["counts"], {"GPS_ACCURACY": 2, "STALE_FIX": 1})

    def test_unknown_path_is_404_and_cors_is_set(self):
        ctx, _ = make_ctx()
        r = api.route(ctx, "/nope")
        self.assertEqual(r["statusCode"], 404)
        self.assertEqual(r["headers"]["access-control-allow-origin"], "*")
        self.assertEqual(api.route(ctx, "/incidents/")["statusCode"], 200)


class FogRefreshTests(unittest.TestCase):
    PAYLOAD = {"hourly": {"time": [], "visibility": []}}

    def payload_for(self, ctx, vis):
        from datetime import datetime, timezone
        hour = datetime.fromtimestamp(ctx.now(), tz=timezone.utc).replace(minute=0, second=0, microsecond=0)
        return {"hourly": {"time": [hour.strftime("%Y-%m-%dT%H:%M")], "visibility": [vis]}}

    def test_writes_visibility_and_armed_flag(self):
        ctx, _ = make_ctx()
        out = fog_refresh.refresh(ctx, lambda url: self.payload_for(ctx, 350.0))
        self.assertEqual((out[0]["visibility_m"], out[0]["armed"]), (350.0, True))
        self.assertEqual(ctx.store.get_fog("seg")["source"], "open-meteo")

    def test_clear_forecast_does_not_arm(self):
        ctx, _ = make_ctx()
        out = fog_refresh.refresh(ctx, lambda url: self.payload_for(ctx, 18_000.0))
        self.assertFalse(out[0]["armed"])

    def test_a_failed_fetch_writes_nothing(self):
        ctx, _ = make_ctx()

        def boom(url):
            raise TimeoutError("no network")
        self.assertEqual(fog_refresh.refresh(ctx, boom), [])
        self.assertIsNone(ctx.store.get_fog("seg"))

    def test_unknown_visibility_is_stored_as_unknown_not_zero(self):
        ctx, _ = make_ctx()
        out = fog_refresh.refresh(ctx, lambda url: self.PAYLOAD)
        self.assertIsNone(out[0]["visibility_m"])
        self.assertFalse(out[0]["armed"])


class FakeIdentities:
    def token_for(self, user_id):
        return f"ap-south-1:{user_id}", "tok"


class FakePolicies:
    def __init__(self):
        self.attached = []

    def attach(self, identity_id):
        self.attached.append(identity_id)


class RegisterTests(unittest.TestCase):
    GOOD = {"fleet_code": "pilot", "user_id": "5f1c2e9a-aaaa-bbbb", "consent": True, "adult": True,
            "vehicle_type": "bus", "app_version": "0.1"}

    def call(self, ctx, body, policies=None):
        return register.register(ctx, FakeIdentities(), policies or FakePolicies(), body, "pilot",
                                 {"region": "ap-south-1"})

    def test_good_registration_attaches_the_policy_and_records_consent_time(self):
        ctx, _ = make_ctx()
        pol = FakePolicies()
        r = self.call(ctx, self.GOOD, pol)
        self.assertEqual(r["statusCode"], 200)
        body = json.loads(r["body"])
        self.assertEqual(pol.attached, [body["identity_id"]])
        dev = ctx.store.devices[body["identity_id"]]
        self.assertEqual((dev["vehicle_type"], dev["consent_time"]), ("bus", ctx.now()))
        self.assertNotIn("name", dev)                     # anonymous: no names or phone numbers

    def test_wrong_fleet_code_is_refused(self):
        ctx, _ = make_ctx()
        self.assertEqual(self.call(ctx, {**self.GOOD, "fleet_code": "guess"})["statusCode"], 403)

    def test_consent_and_adult_are_both_required(self):
        ctx, _ = make_ctx()
        for patch in ({"consent": False}, {"adult": False}, {"consent": "yes"}):
            r = self.call(ctx, {**self.GOOD, **patch})
            self.assertEqual(r["statusCode"], 400, patch)
        self.assertEqual(ctx.store.devices, {})

    def test_bad_user_id_or_vehicle_type(self):
        ctx, _ = make_ctx()
        self.assertEqual(self.call(ctx, {**self.GOOD, "user_id": "short"})["statusCode"], 400)
        self.assertEqual(self.call(ctx, {**self.GOOD, "user_id": "has spaces in it!"})["statusCode"], 400)
        self.assertEqual(self.call(ctx, {**self.GOOD, "vehicle_type": "tank"})["statusCode"], 400)


if __name__ == "__main__":
    unittest.main()
