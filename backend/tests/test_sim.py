import unittest
from pathlib import Path

from kohra.sim import Scenario, run

SCENARIOS = Path(__file__).resolve().parents[2] / "replay" / "scenarios"


class SimTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.sc = Scenario.load(SCENARIOS / "demo_two_phones.json")
        cls.res = run(cls.sc)
        cls.by_id = {v.device_id: v for v in cls.res.vehicles}

    def types(self):
        return [e["type"] for e in self.res.log]

    def test_pipeline_order(self):
        t = self.types()
        self.assertLess(t.index("stop_detected"), t.index("incident"))
        self.assertLess(t.index("incident"), t.index("alert"))

    def test_phone_behind_is_warned_with_seconds_to_spare(self):
        b = self.by_id["phone-b"]
        self.assertIsNotNone(b.alerted_at_s)
        self.assertGreater(self.res.spare_seconds(b), 20)
        self.assertLessEqual(b.alert_distance_m, 1000)       # POSSIBLE incident: 1 km radius

    def test_alert_comes_after_the_stop_not_before(self):
        stop_t = next(e["t"] for e in self.res.log if e["type"] == "stop_detected")
        self.assertGreaterEqual(self.by_id["phone-b"].alerted_at_s, stop_t)

    def test_other_carriageway_is_never_alerted(self):
        self.assertIsNone(self.by_id["opposite-1"].alerted_at_s)
        self.assertEqual(self.res.summary()["wrong_direction_alerts"], [])

    def test_exactly_one_alert_per_vehicle(self):
        alerts = [e["device"] for e in self.res.log if e["type"] == "alert"]
        self.assertEqual(len(alerts), len(set(alerts)))

    def test_alert_text_is_hindi(self):
        alert = next(e for e in self.res.log if e["type"] == "alert")
        self.assertRegex(alert["text_hi"], r"[\u0900-\u097F]")

    def test_clear_weather_sends_nothing(self):
        sc = Scenario.load(SCENARIOS / "demo_two_phones.json")
        sc.visibility_m = 24_000
        res = run(sc)
        self.assertEqual([e for e in res.log if e["type"] == "alert"], [])
        self.assertTrue(any(e["type"] == "policy_denied" for e in res.log))

    def test_stop_inside_toll_plaza_is_refused(self):
        sc = Scenario.load(SCENARIOS / "demo_two_phones.json")
        sc.tail_chainage_m = 2000          # the demo toll plaza
        res = run(sc)
        refusal = [e for e in res.log if e["type"] == "refusal"]
        self.assertEqual(refusal[0]["reason"], "EXCLUSION_ZONE")
        self.assertEqual([e for e in res.log if e["type"] == "alert"], [])


if __name__ == "__main__":
    unittest.main()
