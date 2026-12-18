import unittest

from kohra.stats import latency_summary, percentile


class StatsTests(unittest.TestCase):
    def test_nearest_rank(self):
        xs = list(range(1, 101))
        self.assertEqual(percentile(xs, 50), 50)
        self.assertEqual(percentile(xs, 95), 95)
        self.assertEqual(percentile(xs, 100), 100)

    def test_small_samples(self):
        self.assertEqual(percentile([7], 95), 7)
        self.assertEqual(percentile([3, 1, 2], 50), 2)

    def test_result_is_always_a_measured_value(self):
        xs = [120, 340, 560, 980]
        self.assertIn(percentile(xs, 95), xs)

    def test_empty_is_none_not_zero(self):
        self.assertIsNone(percentile([], 50))
        self.assertEqual(latency_summary([])["p95_ms"], None)

    def test_bad_p(self):
        with self.assertRaises(ValueError):
            percentile([1], 0)

    def test_summary(self):
        s = latency_summary([100, 200, 300, 400, 500])
        self.assertEqual((s["n"], s["p50_ms"], s["p95_ms"], s["min_ms"], s["max_ms"]), (5, 300, 500, 100, 500))


if __name__ == "__main__":
    unittest.main()
