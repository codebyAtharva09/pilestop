import unittest

from kohra.incident import StopRecord, add_sos, open_incident
from kohra.models import Report
from kohra.refusal import GPS_ACCURACY, STALE_FIX
from kohra.targeting import (ALREADY_ALERTED, IS_STOPPED_VEHICLE, NOT_SAME_CARRIAGEWAY,
                             NOT_UPSTREAM, OUT_OF_RADIUS, TOO_SLOW, Skip, Target, assess_vehicle,
                             select_targets)
from tests.helpers import NB_LON, SB_LON, network, nb_lat

NOW = 5_000.0


def vehicle(dev, ch, speed=80.0, lon=NB_LON, heading=0.0, acc=8.0, age=2.0):
    return Report(dev, nb_lat(ch), lon, speed, heading, acc, NOW - age)


class TargetingTests(unittest.TestCase):
    def setUp(self):
        self.net = network()
        self.inc = open_incident("i1", "nb", StopRecord("stopped", NOW - 20, 5000.0))

    def assess(self, v, inc=None, **kw):
        return assess_vehicle(inc or self.inc, v, self.net, NOW, **kw)

    def test_vehicle_behind_is_targeted_with_distance(self):
        r = self.assess(vehicle("v1", 4200))
        self.assertIsInstance(r, Target)
        self.assertAlmostEqual(r.distance_m, 800, delta=15)

    def test_vehicle_ahead_is_not_upstream(self):
        self.assertEqual(self.assess(vehicle("v2", 6000)).reason, NOT_UPSTREAM)

    def test_opposite_carriageway_is_not_alerted(self):
        r = self.assess(vehicle("v3", 4200, lon=SB_LON, heading=180.0))
        self.assertEqual(r.reason, NOT_SAME_CARRIAGEWAY)

    def test_radius_grows_when_confirmed(self):
        far = vehicle("v4", 2500)       # 2.5 km behind
        self.assertEqual(self.assess(far).reason, OUT_OF_RADIUS)
        confirmed = add_sos(self.inc)
        self.assertIsInstance(self.assess(far, confirmed), Target)

    def test_fast_vehicles_get_at_least_the_lead_time(self):
        # 1.4 km behind: outside the 1 km POSSIBLE radius, but at 100 km/h that is only 50 s
        fast = vehicle("fast", 3600, speed=100)
        self.assertIsInstance(self.assess(fast), Target)
        self.assertEqual(self.assess(vehicle("slow", 3600, speed=50)).reason, OUT_OF_RADIUS)

    def test_lead_time_never_exceeds_the_confirmed_radius(self):
        from kohra.targeting import effective_radius_m
        self.assertEqual(effective_radius_m(self.inc, 200), 3000)
        self.assertEqual(effective_radius_m(self.inc, 40), 1000)

    def test_slow_vehicle_is_skipped(self):
        self.assertEqual(self.assess(vehicle("v5", 4500, speed=8)).reason, TOO_SLOW)
        self.assertIsInstance(self.assess(vehicle("v5b", 4500, speed=12)), Target)   # crawling but closing in

    def test_refusal_gate_runs_first(self):
        self.assertEqual(self.assess(vehicle("v6", 4500, acc=60)).reason, GPS_ACCURACY)
        self.assertEqual(self.assess(vehicle("v7", 4500, age=30)).reason, STALE_FIX)

    def test_stopped_vehicle_is_not_warned_about_itself(self):
        self.assertEqual(self.assess(vehicle("stopped", 5000, speed=0)).reason, IS_STOPPED_VEHICLE)

    def test_one_alert_per_vehicle_per_incident(self):
        r = self.assess(vehicle("v1", 4200), already_alerted={"v1"})
        self.assertEqual(r.reason, ALREADY_ALERTED)

    def test_select_targets_sorts_nearest_first_and_reports_skips(self):
        vs = [vehicle("far", 4100), vehicle("near", 4800), vehicle("ahead", 6000),
              vehicle("other", 4500, lon=SB_LON, heading=180.0)]
        targets, skips = select_targets(self.inc, vs, self.net, NOW)
        self.assertEqual([t.device_id for t in targets], ["near", "far"])
        self.assertEqual({s.device_id: s.reason for s in skips},
                         {"ahead": NOT_UPSTREAM, "other": NOT_SAME_CARRIAGEWAY})

    def test_tail_of_queue_is_the_reference_point(self):
        from kohra.incident import add_stop
        inc = add_stop(self.inc, StopRecord("second", NOW - 5, 4900.0))
        r = self.assess(vehicle("v1", 4200), inc)
        self.assertAlmostEqual(r.distance_m, 700, delta=15)


if __name__ == "__main__":
    unittest.main()
