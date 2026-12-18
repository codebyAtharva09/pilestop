import unittest
from pathlib import Path

from kohra.roads import load_corridor
from kohra.zone import _signed_area, point_in_ring, upstream_zone

CORRIDOR = Path(__file__).resolve().parents[1] / "kohra" / "data" / "demo_corridor.json"


class ZoneTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        net, _ = load_corridor(CORRIDOR)
        cls.agra = net.carriageways["agra-bound"].polyline
        cls.delhi = net.carriageways["delhi-bound"].polyline

    def test_ring_is_closed_counter_clockwise_and_lon_lat(self):
        ring = upstream_zone(self.agra, 6000, 1000)
        self.assertEqual(ring[0], ring[-1])
        self.assertGreaterEqual(len(ring), 4)
        self.assertGreater(_signed_area(ring[:-1]), 0)
        lon, lat = ring[0]
        self.assertTrue(77 < lon < 78 and 27 < lat < 28)     # [lon, lat], not [lat, lon]

    def test_vehicles_behind_the_stop_are_inside(self):
        ring = upstream_zone(self.agra, 6000, 1000)
        for ch in (5100, 5500, 5990):
            lat, lon = self.agra.point_at(ch)
            self.assertTrue(point_in_ring(lon, lat, ring), ch)

    def test_vehicles_ahead_or_too_far_back_are_outside(self):
        ring = upstream_zone(self.agra, 6000, 1000)
        for ch in (6200, 4500):
            lat, lon = self.agra.point_at(ch)
            self.assertFalse(point_in_ring(lon, lat, ring), ch)

    def test_other_carriageway_is_outside(self):
        ring = upstream_zone(self.agra, 6000, 1000, half_width_m=20)
        lat, lon = self.delhi.point_at(self.delhi.length_m - 5500)   # opposite side of the median
        self.assertFalse(point_in_ring(lon, lat, ring))

    def test_larger_radius_covers_more_road(self):
        small = upstream_zone(self.agra, 6000, 1000)
        big = upstream_zone(self.agra, 6000, 3000)
        lat, lon = self.agra.point_at(3500)
        self.assertFalse(point_in_ring(lon, lat, small))
        self.assertTrue(point_in_ring(lon, lat, big))

    def test_near_start_of_road_does_not_go_negative(self):
        ring = upstream_zone(self.agra, 500, 3000)
        self.assertGreaterEqual(len(ring), 4)


if __name__ == "__main__":
    unittest.main()
