import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools"))
import fog_backtest  # noqa: E402


def fake_fetch(vis_by_utc_hour):
    def f(lat, lon, day):
        times = [f"2025-12-{d:02d}T{h:02d}:00" for d in (14, 15, 16, 17) for h in range(24)]
        values = [vis_by_utc_hour(d, h) for d in (14, 15, 16, 17) for h in range(24)]
        return {"hourly": {"time": times, "visibility": values}}
    return f


class BacktestTests(unittest.TestCase):
    def test_arms_when_the_forecast_is_foggy_at_the_event_hour(self):
        res = fog_backtest.run(fake_fetch(lambda d, h: 300.0))
        self.assertTrue(all(r["armed_at_event_hour"] for r in res))

    def test_clear_forecast_means_the_gate_would_have_stayed_closed(self):
        res = fog_backtest.run(fake_fetch(lambda d, h: 20_000.0))
        self.assertFalse(any(r["armed_any_hour_in_window"] for r in res))

    def test_event_hour_is_converted_from_ist_to_utc(self):
        # Nuh 7:30 IST is 02:00 UTC on 15 Dec: only that hour is foggy in the fake forecast
        res = fog_backtest.run(fake_fetch(lambda d, h: 200.0 if (d, h) == (15, 2) else 20_000.0))
        nuh = res[0]
        self.assertTrue(nuh["armed_at_event_hour"])
        self.assertEqual([h["gate_would_arm"] for h in nuh["hours"]], [False, False, True, False, False])

    def test_unknown_forecast_does_not_arm(self):
        res = fog_backtest.run(fake_fetch(lambda d, h: None))
        self.assertFalse(any(r["armed_any_hour_in_window"] for r in res))


if __name__ == "__main__":
    unittest.main()
