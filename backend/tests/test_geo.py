import unittest

from kohra.geo import Polyline, angle_diff_deg, bearing_deg, haversine_m


class GeoTests(unittest.TestCase):
    def test_haversine_one_degree_latitude(self):
        self.assertAlmostEqual(haversine_m(28.0, 77.0, 29.0, 77.0), 111_195, delta=200)

    def test_bearing_cardinals(self):
        self.assertAlmostEqual(bearing_deg(28, 77, 29, 77), 0.0, delta=0.1)
        self.assertAlmostEqual(bearing_deg(28, 77, 28, 78), 90.0, delta=0.6)
        self.assertAlmostEqual(bearing_deg(29, 77, 28, 77), 180.0, delta=0.1)

    def test_angle_diff_wraps(self):
        self.assertEqual(angle_diff_deg(350, 10), 20)
        self.assertEqual(angle_diff_deg(10, 350), 20)
        self.assertEqual(angle_diff_deg(0, 180), 180)

    def test_polyline_chainage_and_offset(self):
        line = Polyline([(28.0, 77.0), (28.1, 77.0), (28.2, 77.0)])
        p = line.project(28.05, 77.0)
        self.assertAlmostEqual(p.chainage_m, 5_560, delta=30)
        self.assertLess(p.offset_m, 1.0)
        self.assertAlmostEqual(p.bearing_deg, 0.0, delta=0.1)

    def test_offset_is_distance_from_line(self):
        line = Polyline([(28.0, 77.0), (28.2, 77.0)])
        east_of_line = line.project(28.1, 77.0 + 0.0005)  # about 49 m east
        self.assertAlmostEqual(east_of_line.offset_m, 49, delta=3)

    def test_point_at_round_trip(self):
        line = Polyline([(28.0, 77.0), (28.1, 77.0), (28.1, 77.1)])
        lat, lon = line.point_at(8_000)
        self.assertAlmostEqual(line.project(lat, lon).chainage_m, 8_000, delta=5)

    def test_needs_two_points(self):
        with self.assertRaises(ValueError):
            Polyline([(28.0, 77.0)])


if __name__ == "__main__":
    unittest.main()
