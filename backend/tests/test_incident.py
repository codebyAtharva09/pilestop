import unittest

from kohra.incident import (CLOSE_MOVED_ON, CLOSE_TIMEOUT, CLOSED, CONFIRMED, POSSIBLE, StopRecord,
                            add_sos, add_stop, can_join, close, open_incident, patrol_due, radius_m,
                            should_close)

T0 = 1000.0


def stop(dev, t=T0, ch=5000.0):
    return StopRecord(dev, t, ch)


class IncidentTests(unittest.TestCase):
    def test_one_stop_is_possible_with_1km_radius(self):
        inc = open_incident("i1", "nb", stop("a"))
        self.assertEqual(inc.level, POSSIBLE)
        self.assertEqual(radius_m(inc), 1000)

    def test_two_stops_within_200m_and_2min_confirm(self):
        inc = add_stop(open_incident("i1", "nb", stop("a")), stop("b", T0 + 100, 5150))
        self.assertEqual(inc.level, CONFIRMED)
        self.assertEqual(radius_m(inc), 3000)

    def test_two_stops_too_far_apart_in_time_stay_possible(self):
        inc = add_stop(open_incident("i1", "nb", stop("a")), stop("b", T0 + 121, 5100))
        self.assertEqual(inc.level, POSSIBLE)

    def test_same_device_twice_does_not_confirm(self):
        inc = add_stop(open_incident("i1", "nb", stop("a")), stop("a", T0 + 5, 5010))
        self.assertEqual(inc.level, POSSIBLE)
        self.assertEqual(len(inc.stops), 1)

    def test_sos_confirms_a_single_stop(self):
        self.assertEqual(add_sos(open_incident("i1", "nb", stop("a"))).level, CONFIRMED)

    def test_level_never_goes_down(self):
        inc = add_sos(open_incident("i1", "nb", stop("a")))
        inc = add_stop(inc, stop("c", T0 + 900, 5100))
        self.assertEqual(inc.level, CONFIRMED)

    def test_tail_is_the_stop_nearest_oncoming_traffic(self):
        inc = add_stop(open_incident("i1", "nb", stop("a", ch=5000)), stop("b", T0 + 10, 4900))
        self.assertEqual(inc.tail_chainage_m, 4900)

    def test_can_join_rules(self):
        inc = open_incident("i1", "nb", stop("a"))
        self.assertTrue(can_join(inc, "nb", stop("b", T0 + 30, 5100)))
        self.assertFalse(can_join(inc, "sb", stop("b", T0 + 30, 5100)))       # other carriageway
        self.assertFalse(can_join(inc, "nb", stop("b", T0 + 30, 5300)))       # too far
        self.assertFalse(can_join(inc, "nb", stop("b", T0 + 1300, 5100)))     # too late
        self.assertFalse(can_join(close(inc, T0 + 5, CLOSE_TIMEOUT), "nb", stop("b", T0 + 30, 5100)))

    def test_patrol_only_when_confirmed_and_still_stopped_after_2_min(self):
        possible = open_incident("i1", "nb", stop("a"))
        self.assertFalse(patrol_due(possible, T0 + 500))
        confirmed = add_sos(possible)
        self.assertFalse(patrol_due(confirmed, T0 + 119))
        self.assertTrue(patrol_due(confirmed, T0 + 120))
        from dataclasses import replace
        self.assertFalse(patrol_due(replace(confirmed, patrol_sent=True), T0 + 500))

    def test_close_when_every_stopped_vehicle_moves_on(self):
        inc = add_stop(open_incident("i1", "nb", stop("a")), stop("b", T0 + 10, 5050))
        self.assertIsNone(should_close(inc, {"a": 40}, T0 + 60))                  # b silent
        self.assertIsNone(should_close(inc, {"a": 40, "b": 12}, T0 + 60))         # b still slow
        self.assertEqual(should_close(inc, {"a": 40, "b": 35}, T0 + 60), CLOSE_MOVED_ON)

    def test_close_on_timeout(self):
        inc = open_incident("i1", "nb", stop("a"))
        self.assertIsNone(should_close(inc, {}, T0 + 1199))
        self.assertEqual(should_close(inc, {}, T0 + 1200), CLOSE_TIMEOUT)

    def test_closed_incident_stays_closed(self):
        inc = close(open_incident("i1", "nb", stop("a")), T0 + 30, CLOSE_MOVED_ON)
        self.assertEqual(inc.level, CLOSED)
        self.assertIsNone(should_close(inc, {"a": 50}, T0 + 40))
        self.assertEqual(add_sos(inc).level, CLOSED)


if __name__ == "__main__":
    unittest.main()
