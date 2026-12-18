import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools"))
from physics import stopping_distance, warning_seconds  # noqa: E402


class PhysicsTests(unittest.TestCase):
    def test_75_kmh_matches_the_plan_table(self):
        r, b, t = stopping_distance(75)
        self.assertAlmostEqual(r, 31, delta=1)
        self.assertAlmostEqual(b, 36, delta=1)
        self.assertAlmostEqual(t, 67, delta=1)

    def test_60_kmh_matches_the_plan_table(self):
        r, b, t = stopping_distance(60)
        self.assertEqual((round(r), round(b), round(t)), (25, 23, 48))

    def test_warning_seconds_match_the_research_figures(self):
        # 500 m = 24 s, 1 km = 48 s, 2 km = 96 s, 3 km = 144 s at 75 km/h
        self.assertEqual([round(warning_seconds(d, 75)) for d in (500, 1000, 2000, 3000)], [24, 48, 96, 144])


if __name__ == "__main__":
    unittest.main()
