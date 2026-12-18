import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools"))
from latency_report import MIN_TRIALS, report  # noqa: E402


def alert(e2e, **kw):
    return {"end_to_end_ms": e2e, "stop_to_sent_ms": e2e // 3, "delivery_ms": e2e // 2, **kw}


class LatencyReportTests(unittest.TestCase):
    def test_no_data_is_reported_as_no_data(self):
        r = report([{"incident_id": "i", "device_id": "d"}])     # sent but never acked
        self.assertEqual(r["trials_acked"], 0)
        self.assertIsNone(r["end_to_end_stop_to_audio"]["p95_ms"])
        self.assertFalse(r["enough_trials_to_quote"])

    def test_fewer_than_fifty_trials_may_not_be_quoted(self):
        self.assertFalse(report([alert(1500)] * 49)["enough_trials_to_quote"])
        self.assertTrue(report([alert(1500)] * MIN_TRIALS)["enough_trials_to_quote"])

    def test_clock_skew_rows_are_excluded_and_counted(self):
        r = report([alert(1000), alert(2000), {"clock_skew": True}, alert(9, clock_skew=True)])
        self.assertEqual((r["trials_acked"], r["clock_skew_excluded"]), (2, 2))

    def test_percentiles_come_from_measured_values(self):
        r = report([alert(v) for v in (1000, 1200, 1400, 1600, 5000)])
        self.assertEqual(r["end_to_end_stop_to_audio"]["p50_ms"], 1400)
        self.assertEqual(r["end_to_end_stop_to_audio"]["p95_ms"], 5000)


if __name__ == "__main__":
    unittest.main()
