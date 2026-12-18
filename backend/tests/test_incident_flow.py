"""The whole incident flow against in-memory AWS: stop -> zone -> alerts -> patrol -> close."""
import unittest

from kohra.models import Report
from lambdas import incident_steps as steps
from lambdas.on_stop import process_stop
from tests.fakes import make_ctx
from tests.helpers import NB_LON, SB_LON, nb_lat
from tests.test_on_stop import stop_event


def vehicle(ctx, dev, ch, speed=70.0, lon=NB_LON, heading=0.0, acc=8.0, age=1.0, fog_drive=False):
    r = Report(dev, nb_lat(ch), lon, speed, heading, acc, ctx.now() - age, fog_drive)
    ctx.store.put_position(r)
    return r


def start(fog=300):
    ctx, clock = make_ctx(fog_visibility_m=fog)
    out = process_stop(ctx, stop_event(ctx, "stopper", 5000))
    return ctx, clock, out["incident_id"]


class IncidentFlowTests(unittest.TestCase):
    def test_vehicle_behind_is_alerted_once_with_the_right_payload(self):
        ctx, _, iid = start()
        vehicle(ctx, "behind", 4200)
        self.assertEqual(steps.alert_pass(ctx, iid)["alerted"], 1)
        (dev, payload), = ctx.publisher.alerts
        self.assertEqual(dev, "behind")
        self.assertEqual(payload["clip"], "alert_possible_0800")
        self.assertRegex(payload["text_hi"], r"[\u0900-\u097F]")
        self.assertEqual(payload["stop_time_ms"], int((ctx.now() - 3) * 1000))
        # second pass: the same vehicle is not alerted again
        self.assertEqual(steps.alert_pass(ctx, iid)["alerted"], 0)
        self.assertEqual(len(ctx.publisher.alerts), 1)

    def test_a_vehicle_arriving_later_is_warned_by_a_later_pass(self):
        ctx, clock, iid = start()
        vehicle(ctx, "first", 4300)
        steps.alert_pass(ctx, iid)
        clock.advance(10)
        vehicle(ctx, "late", 4400)
        self.assertEqual(steps.alert_pass(ctx, iid)["alerted"], 1)
        self.assertEqual({d for d, _ in ctx.publisher.alerts}, {"first", "late"})

    def test_only_vehicles_behind_on_the_same_carriageway(self):
        ctx, _, iid = start()
        vehicle(ctx, "ahead", 6000)
        vehicle(ctx, "opposite", 4500, lon=SB_LON, heading=180.0)
        vehicle(ctx, "far", 1500)                       # 3.5 km behind: outside every radius
        steps.alert_pass(ctx, iid)
        self.assertEqual(ctx.publisher.alerts, [])
        self.assertEqual(ctx.store.refusals, [])        # selection is not a refusal

    def test_refusal_gate_results_are_logged_with_reasons(self):
        ctx, _, iid = start()
        vehicle(ctx, "bad-gps", 4500, acc=70)
        vehicle(ctx, "stale", 4500, age=14)
        steps.alert_pass(ctx, iid)
        self.assertEqual(sorted(r["reason"] for r in ctx.store.refusals), ["GPS_ACCURACY", "STALE_FIX"])
        self.assertEqual(ctx.publisher.alerts, [])

    def test_policy_outage_fails_closed_and_is_visible(self):
        from tests.fakes import FakePolicy
        ctx, _, iid = start()
        ctx.policy = FakePolicy(down=True)
        vehicle(ctx, "behind", 4500)
        steps.alert_pass(ctx, iid)
        self.assertEqual(ctx.publisher.alerts, [])
        self.assertEqual(ctx.store.refusals[0]["reason"], "POLICY_UNAVAILABLE")
        self.assertEqual(ctx.store.alerted_devices(iid), set())      # nothing recorded as sent

    def test_policy_denies_when_fog_forecast_cleared_after_the_incident_opened(self):
        ctx, _, iid = start(fog=300)
        ctx.store.put_fog({"segment_id": "seg", "visibility_m": 20_000, "updated_at": ctx.now()})
        vehicle(ctx, "behind", 4500)                    # no manual Fog Drive
        steps.alert_pass(ctx, iid)
        self.assertEqual(ctx.publisher.alerts, [])
        self.assertEqual(ctx.store.refusals[0]["reason"], "POLICY_DENIED")
        vehicle(ctx, "manual", 4600, fog_drive=True)    # driver switched Fog Drive on
        steps.alert_pass(ctx, iid)
        self.assertEqual([d for d, _ in ctx.publisher.alerts], ["manual"])

    def test_confirmed_incident_widens_the_zone_and_changes_the_clip(self):
        ctx, clock, iid = start()
        vehicle(ctx, "far", 2500, speed=60)             # 2.5 km behind
        steps.alert_pass(ctx, iid)
        self.assertEqual(ctx.publisher.alerts, [])      # POSSIBLE: 1 km (60 s at 60 km/h is 1 km)
        process_stop(ctx, stop_event(ctx, "second", 5100), kind="sos")   # passenger SOS confirms
        steps.alert_pass(ctx, iid)
        (dev, payload), = ctx.publisher.alerts
        self.assertEqual(payload["clip"], "alert_confirmed_2500")
        self.assertEqual(payload["level"], "CONFIRMED")

    def test_build_zone_stores_the_polygon_for_the_dashboard(self):
        ctx, _, iid = start()
        out = steps.build_zone(ctx, iid)
        self.assertGreater(out["zone_points"], 4)
        self.assertEqual(ctx.store.extras[iid]["zone_radius_m"], 1000)

    def test_recheck_continues_while_traffic_is_stopped(self):
        ctx, clock, iid = start()
        ctx.store.put_position(Report("stopper", nb_lat(5000), NB_LON, 0.0, 0.0, 6.0, ctx.now(), True))
        clock.advance(30)
        ctx.store.put_position(Report("stopper", nb_lat(5000), NB_LON, 0.0, 0.0, 6.0, ctx.now(), True))
        self.assertEqual(steps.recheck(ctx, iid)["decision"], "CONTINUE")

    def test_recheck_closes_when_the_stopped_vehicle_moves_on(self):
        ctx, clock, iid = start()
        clock.advance(40)
        ctx.store.put_position(Report("stopper", nb_lat(5000), NB_LON, 45.0, 0.0, 6.0, ctx.now(), True))
        self.assertEqual(steps.recheck(ctx, iid), {"incident_id": iid, "decision": "CLOSE", "reason": "MOVED_ON"})

    def test_a_silent_stopped_phone_does_not_close_the_incident_early(self):
        ctx, clock, iid = start()
        clock.advance(600)
        self.assertEqual(steps.recheck(ctx, iid)["decision"], "CONTINUE")

    def test_recheck_closes_on_timeout(self):
        ctx, clock, iid = start()
        clock.advance(1200)
        self.assertEqual(steps.recheck(ctx, iid)["reason"], "TIMEOUT")

    def test_patrol_only_for_confirmed_after_two_minutes_and_only_once(self):
        ctx, clock, iid = start()
        clock.advance(125)
        self.assertEqual(steps.recheck(ctx, iid)["decision"], "CONTINUE")      # still POSSIBLE
        process_stop(ctx, stop_event(ctx, "b", 5100), kind="sos")
        self.assertEqual(steps.recheck(ctx, iid)["decision"], "PATROL")
        self.assertEqual(steps.escalate(ctx, iid)["patrol"], "sent")
        (subject, en, hi), = ctx.publisher.patrol
        self.assertIn("towards", en)
        self.assertRegex(hi, r"[\u0900-\u097F]")
        self.assertEqual(steps.recheck(ctx, iid)["decision"], "CONTINUE")      # patrol_sent now

    def test_patrol_is_denied_for_a_possible_incident(self):
        ctx, _, iid = start()
        self.assertEqual(steps.escalate(ctx, iid)["patrol"], "denied")
        self.assertEqual(ctx.publisher.patrol, [])

    def test_close_marks_the_incident_closed_and_stops_alerting(self):
        ctx, _, iid = start()
        steps.close(ctx, iid, "MOVED_ON")
        self.assertEqual(ctx.store.get_incident(iid).level, "CLOSED")
        vehicle(ctx, "behind", 4500)
        self.assertEqual(steps.alert_pass(ctx, iid)["alerted"], 0)

    def test_dispatch_rejects_unknown_actions(self):
        ctx, _, iid = start()
        with self.assertRaises(ValueError):
            steps.dispatch(ctx, {"action": "explode", "incident_id": iid})
        self.assertEqual(steps.dispatch(ctx, {"action": "recheck", "incident_id": iid})["decision"], "CONTINUE")


if __name__ == "__main__":
    unittest.main()
