import unittest
from datetime import datetime, timezone

from kohra.fog import fog_armed, forecast_url, visibility_at

PAYLOAD = {"hourly": {
    "time": ["2026-12-19T05:00", "2026-12-19T06:00", "2026-12-19T07:00", "2026-12-19T08:00"],
    "visibility": [24140.0, 350.0, 800.0, None],
}}


def utc(h, m=0):
    return datetime(2026, 12, 19, h, m, tzinfo=timezone.utc)


class FogTests(unittest.TestCase):
    def test_visibility_for_the_hour_containing_the_time(self):
        self.assertEqual(visibility_at(PAYLOAD, utc(6, 59)), 350.0)
        self.assertEqual(visibility_at(PAYLOAD, utc(7, 0)), 800.0)

    def test_unknown_when_outside_forecast_or_null(self):
        self.assertIsNone(visibility_at(PAYLOAD, utc(4)))
        self.assertIsNone(visibility_at(PAYLOAD, utc(8, 30)))      # value is null
        self.assertIsNone(visibility_at({}, utc(6)))

    def test_naive_datetime_is_treated_as_utc(self):
        self.assertEqual(visibility_at(PAYLOAD, datetime(2026, 12, 19, 6, 30)), 350.0)

    def test_armed_below_threshold(self):
        self.assertTrue(fog_armed(350.0, False))
        self.assertTrue(fog_armed(999.0, False))

    def test_silent_in_clear_weather(self):
        self.assertFalse(fog_armed(1000.0, False))
        self.assertFalse(fog_armed(24140.0, False))

    def test_unknown_forecast_does_not_arm_by_itself(self):
        self.assertFalse(fog_armed(None, False))

    def test_fog_drive_arms_regardless(self):
        self.assertTrue(fog_armed(None, True))
        self.assertTrue(fog_armed(24140.0, True))

    def test_forecast_url(self):
        url = forecast_url(27.6, 77.7)
        self.assertIn("hourly=visibility", url)
        self.assertIn("timezone=GMT", url)


if __name__ == "__main__":
    unittest.main()
