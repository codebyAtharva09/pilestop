import unittest
from pathlib import Path

from kohra.geohash import cells_for_stretch, decode_bbox, encode, neighbors
from kohra.roads import load_corridor

CORRIDOR = Path(__file__).resolve().parents[1] / "kohra" / "data" / "demo_corridor.json"


class GeohashTests(unittest.TestCase):
    def test_known_values(self):
        self.assertEqual(encode(57.64911, 10.40744, 11), "u4pruydqqvj")   # the standard reference example
        self.assertEqual(encode(42.6, -5.6, 5), "ezs42")

    def test_decode_contains_the_point(self):
        la0, la1, lo0, lo1 = decode_bbox(encode(27.65, 77.72))
        self.assertTrue(la0 <= 27.65 <= la1 and lo0 <= 77.72 <= lo1)

    def test_cell_is_about_5_km(self):
        la0, la1, lo0, lo1 = decode_bbox("tsq4z")
        self.assertAlmostEqual((la1 - la0) * 111_195, 4_900, delta=300)

    def test_eight_distinct_neighbours(self):
        n = neighbors("ezs42")
        self.assertEqual(len(set(n)), 8)
        self.assertNotIn("ezs42", n)

    def test_neighbour_is_adjacent(self):
        la0, la1, lo0, lo1 = decode_bbox("ezs42")
        east = encode((la0 + la1) / 2, lo1 + 0.001, 5)
        self.assertIn(east, neighbors("ezs42"))

    def test_stretch_cells_cover_every_point_on_the_road(self):
        net, _ = load_corridor(CORRIDOR)
        line = net.carriageways["agra-bound"].polyline
        cells = set(cells_for_stretch(line, 2000, 6000))
        for ch in range(2000, 6001, 100):
            lat, lon = line.point_at(ch)
            self.assertIn(encode(lat, lon), cells, ch)

    def test_stretch_is_a_few_cells_not_the_world(self):
        net, _ = load_corridor(CORRIDOR)
        line = net.carriageways["agra-bound"].polyline
        self.assertLessEqual(len(cells_for_stretch(line, 5000, 6000)), 25)


if __name__ == "__main__":
    unittest.main()
