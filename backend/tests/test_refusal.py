import unittest

from kohra.detect import ExclusionZone
from kohra.models import Report
from kohra.refusal import (EXCLUSION_ZONE, GPS_ACCURACY, NO_ROAD_MATCH, ROAD_MATCH_UNCERTAIN,
                           STALE_FIX, check_report)
from tests.helpers import NB_LON, network, nb_lat

NOW = 1_000_000.0


def report(**kw):
    base = dict(device_id="d1", lat=nb_lat(5_000), lon=NB_LON, speed_kmh=70.0,
                heading_deg=0.0, accuracy_m=8.0, fix_time=NOW - 2)
    base.update(kw)
    return Report(**base)


class RefusalTests(unittest.TestCase):
    def setUp(self):
        self.net = network()

    def test_good_report_passes_and_is_snapped(self):
        g = check_report(report(), NOW, self.net)
        self.assertTrue(g.ok)
        self.assertEqual(g.match.road_id, "nb")

    def test_poor_accuracy_is_refused(self):
        g = check_report(report(accuracy_m=45), NOW, self.net)
        self.assertEqual((g.ok, g.reason), (False, GPS_ACCURACY))

    def test_accuracy_boundary_is_allowed(self):
        self.assertTrue(check_report(report(accuracy_m=30), NOW, self.net).ok)

    def test_stale_fix_is_refused(self):
        g = check_report(report(fix_time=NOW - 11), NOW, self.net)
        self.assertEqual(g.reason, STALE_FIX)

    def test_future_fix_is_refused(self):
        self.assertEqual(check_report(report(fix_time=NOW + 30), NOW, self.net).reason, STALE_FIX)

    def test_off_road_is_refused(self):
        g = check_report(report(lon=NB_LON + 0.01), NOW, self.net)
        self.assertEqual(g.reason, NO_ROAD_MATCH)

    def test_wrong_direction_is_uncertain(self):
        g = check_report(report(heading_deg=180.0), NOW, self.net)
        self.assertEqual(g.reason, ROAD_MATCH_UNCERTAIN)

    def test_exclusion_zone_only_applies_to_stops(self):
        toll = ExclusionZone("toll plaza", nb_lat(5_000), NB_LON, 300)
        stop = check_report(report(speed_kmh=0), NOW, self.net, [toll], check_zones=True)
        self.assertEqual(stop.reason, EXCLUSION_ZONE)
        moving = check_report(report(), NOW, self.net, [toll], check_zones=False)
        self.assertTrue(moving.ok)


class ReportParsingTests(unittest.TestCase):
    GOOD = dict(device_id="d1", lat=28.1, lon=77.0, speed_kmh=60, heading_deg=370,
                accuracy_m=5, fix_time=123.0)

    def test_valid_payload(self):
        r = Report.from_dict(self.GOOD)
        self.assertEqual(r.heading_deg, 10.0)   # normalised into 0..360
        self.assertFalse(r.fog_drive)

    def test_missing_field(self):
        bad = dict(self.GOOD)
        del bad["lat"]
        with self.assertRaises(ValueError):
            Report.from_dict(bad)

    def test_out_of_range(self):
        for patch in ({"lat": 91}, {"speed_kmh": -1}, {"speed_kmh": 400}, {"accuracy_m": -3},
                      {"device_id": ""}, {"device_id": "x" * 65}):
            with self.assertRaises(ValueError, msg=str(patch)):
                Report.from_dict({**self.GOOD, **patch})

    def test_heading_may_be_absent(self):
        d = dict(self.GOOD)
        del d["heading_deg"]
        self.assertIsNone(Report.from_dict(d).heading_deg)


if __name__ == "__main__":
    unittest.main()
