import json
import tempfile
import unittest
from pathlib import Path

from kohra.geo import Polyline
from kohra.roads import (NO_ROAD_MATCH, ROAD_MATCH_UNCERTAIN, Carriageway, RoadNetwork,
                         load_corridor)
from tests.helpers import NB_LON, SB_LON, network, nb_lat


class RoadTests(unittest.TestCase):
    def test_northbound_vehicle_snaps_to_northbound(self):
        m = network().match(nb_lat(5_000), NB_LON, heading_deg=0)
        self.assertTrue(m.ok)
        self.assertEqual(m.road_id, "nb")
        self.assertAlmostEqual(m.chainage_m, 5_000, delta=10)

    def test_southbound_vehicle_snaps_to_southbound(self):
        m = network().match(nb_lat(5_000), SB_LON, heading_deg=180)
        self.assertTrue(m.ok)
        self.assertEqual(m.road_id, "sb")

    def test_wrong_heading_is_uncertain_not_guessed(self):
        # on the northbound line but facing south: refuse rather than guess
        m = network().match(nb_lat(5_000), NB_LON, heading_deg=180)
        self.assertFalse(m.ok)
        self.assertEqual(m.reason, ROAD_MATCH_UNCERTAIN)

    def test_missing_heading_is_uncertain(self):
        self.assertEqual(network().match(nb_lat(5_000), NB_LON, None).reason, ROAD_MATCH_UNCERTAIN)

    def test_far_from_any_road(self):
        m = network().match(nb_lat(5_000), NB_LON + 0.01, heading_deg=0)   # ~1 km east
        self.assertFalse(m.ok)
        self.assertEqual(m.reason, NO_ROAD_MATCH)

    def test_parallel_road_too_close_is_uncertain(self):
        net = RoadNetwork([
            Carriageway("a", "A", Polyline([(28.0, 77.0), (28.2, 77.0)])),
            Carriageway("b", "B parallel", Polyline([(28.0, 77.00005), (28.2, 77.00005)])),
        ])
        m = net.match(28.1, 77.000025, heading_deg=0)   # ~2.5 m from each
        self.assertFalse(m.ok)
        self.assertEqual(m.reason, ROAD_MATCH_UNCERTAIN)

    def test_load_corridor_file(self):
        data = {
            "roads": [{"road_id": "x", "name": "X", "points": [[28.0, 77.0], [28.1, 77.0]]}],
            "exclusion_zones": [{"name": "toll", "lat": 28.05, "lon": 77.0, "radius_m": 300}],
        }
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / "c.json"
            p.write_text(json.dumps(data), encoding="utf-8")
            net, zones = load_corridor(p)
        self.assertIn("x", net.carriageways)
        self.assertEqual(zones[0].name, "toll")


if __name__ == "__main__":
    unittest.main()
