import unittest

from kohra.detect import ExclusionZone
from lambdas.on_stop import incident_id_for, process_stop
from tests.fakes import FakeSnapper, make_ctx
from tests.helpers import NB_LON, SB_LON, nb_lat


def stop_event(ctx, device="phone-a", ch=5000.0, **kw):
    now = ctx.now()
    e = dict(device_id=device, lat=nb_lat(ch), lon=NB_LON, speed_kmh=0.0, heading_deg=0.0,
             accuracy_m=6.0, fix_time=now - 1, stop_time=now - 3, fog_drive=False)
    e.update(kw)
    return e


class OnStopTests(unittest.TestCase):
    def test_a_good_stop_in_fog_creates_an_incident_and_starts_one_workflow(self):
        ctx, _ = make_ctx(fog_visibility_m=350)
        out = process_stop(ctx, stop_event(ctx))
        self.assertEqual((out["status"], out["level"], out["created"]), ("incident", "POSSIBLE", True))
        self.assertEqual(ctx.workflow.started, [out["incident_id"]])
        inc = ctx.store.get_incident(out["incident_id"])
        self.assertAlmostEqual(inc.tail_chainage_m, 5000, delta=15)
        self.assertEqual(inc.stops[0].t, ctx.now() - 3)          # stop time is when it came to rest

    def test_clear_weather_without_fog_drive_is_refused_with_a_reason(self):
        ctx, _ = make_ctx(fog_visibility_m=24_000)
        out = process_stop(ctx, stop_event(ctx))
        self.assertEqual((out["status"], out["reason"]), ("refused", "FOG_NOT_ARMED"))
        self.assertEqual(ctx.workflow.started, [])
        self.assertEqual(ctx.store.refusals[0]["reason"], "FOG_NOT_ARMED")

    def test_unknown_forecast_fails_closed_but_fog_drive_still_works(self):
        ctx, _ = make_ctx()                                       # no FogState at all
        self.assertEqual(process_stop(ctx, stop_event(ctx))["reason"], "FOG_NOT_ARMED")
        ok = process_stop(ctx, stop_event(ctx, fog_drive=True))
        self.assertEqual(ok["status"], "incident")

    def test_stale_forecast_is_treated_as_unknown(self):
        ctx, clock = make_ctx(fog_visibility_m=200)
        clock.advance(4 * 3600)
        self.assertEqual(process_stop(ctx, stop_event(ctx))["reason"], "FOG_NOT_ARMED")

    def test_stop_in_a_toll_plaza_is_refused(self):
        toll = ExclusionZone("toll plaza", nb_lat(5000), NB_LON, 300)
        ctx, _ = make_ctx(fog_visibility_m=200, zones=[toll])
        out = process_stop(ctx, stop_event(ctx))
        self.assertEqual(out["reason"], "EXCLUSION_ZONE")

    def test_sos_is_not_blocked_by_an_exclusion_zone(self):
        toll = ExclusionZone("toll plaza", nb_lat(5000), NB_LON, 300)
        ctx, _ = make_ctx(fog_visibility_m=200, zones=[toll])
        out = process_stop(ctx, stop_event(ctx), kind="sos")
        self.assertEqual((out["status"], out["level"]), ("incident", "CONFIRMED"))

    def test_malformed_report_is_refused_not_crashed(self):
        ctx, _ = make_ctx(fog_visibility_m=200)
        out = process_stop(ctx, {"device_id": "x", "lat": "north"})
        self.assertEqual(out["reason"], "MALFORMED_REPORT")

    def test_poor_gps_and_stale_fix_are_refused(self):
        ctx, _ = make_ctx(fog_visibility_m=200)
        self.assertEqual(process_stop(ctx, stop_event(ctx, accuracy_m=60))["reason"], "GPS_ACCURACY")
        self.assertEqual(process_stop(ctx, stop_event(ctx, fix_time=ctx.now() - 30))["reason"], "STALE_FIX")

    def test_wrong_carriageway_heading_is_refused(self):
        ctx, _ = make_ctx(fog_visibility_m=200)
        out = process_stop(ctx, stop_event(ctx, heading_deg=180.0))
        self.assertEqual(out["reason"], "ROAD_MATCH_UNCERTAIN")

    def test_second_stop_within_200m_confirms_without_a_second_workflow(self):
        ctx, clock = make_ctx(fog_visibility_m=200)
        first = process_stop(ctx, stop_event(ctx, "a", 5000))
        clock.advance(30)
        second = process_stop(ctx, stop_event(ctx, "b", 5100))
        self.assertEqual((second["created"], second["level"]), (False, "CONFIRMED"))
        self.assertEqual(second["incident_id"], first["incident_id"])
        self.assertEqual(len(ctx.workflow.started), 1)

    def test_stop_on_the_other_carriageway_is_its_own_incident(self):
        ctx, _ = make_ctx(fog_visibility_m=200)
        process_stop(ctx, stop_event(ctx, "a"))
        out = process_stop(ctx, stop_event(ctx, "b", lon=SB_LON, heading_deg=180.0))
        self.assertTrue(out["created"])
        self.assertEqual(len(ctx.workflow.started), 2)

    def test_the_same_message_delivered_twice_is_idempotent(self):
        ctx, _ = make_ctx(fog_visibility_m=200)
        e = stop_event(ctx)
        a, b = process_stop(ctx, e), process_stop(ctx, e)
        self.assertEqual(a["incident_id"], b["incident_id"])
        self.assertEqual(len(ctx.workflow.started), 1)
        self.assertEqual(len(ctx.store.incidents), 1)

    def test_incident_id_is_deterministic(self):
        self.assertEqual(incident_id_for("nb", 100.4, "d"), incident_id_for("nb", 100.9, "d"))
        self.assertNotEqual(incident_id_for("nb", 100, "d"), incident_id_for("sb", 100, "d"))

    def test_snap_to_roads_is_only_called_when_a_trace_comes_with_a_stop(self):
        ctx, _ = make_ctx(fog_visibility_m=200)
        process_stop(ctx, stop_event(ctx))
        self.assertEqual(ctx.snapper.calls, [])                    # no trace, no call

    def test_snap_unavailable_continues_on_the_local_match_and_says_so(self):
        ctx, _ = make_ctx(fog_visibility_m=200, snapper=FakeSnapper(None))
        trace = [dict(lat=nb_lat(4900), lon=NB_LON, t=ctx.now() - 8, speed_kmh=70, heading_deg=0)]
        out = process_stop(ctx, stop_event(ctx, trace=trace))
        self.assertEqual((out["status"], out["snap"]), ("incident", "snap_unavailable"))
        self.assertEqual(len(ctx.snapper.calls[0]), 2)             # trace plus the stop point

    def test_snap_to_roads_disagreeing_with_our_match_refuses(self):
        ctx, _ = make_ctx(fog_visibility_m=200, snapper=FakeSnapper((nb_lat(5000), SB_LON)))
        trace = [dict(lat=nb_lat(4900), lon=NB_LON, t=ctx.now() - 8)]
        out = process_stop(ctx, stop_event(ctx, trace=trace))
        self.assertEqual(out["reason"], "ROAD_MATCH_UNCERTAIN")
        self.assertEqual(ctx.workflow.started, [])

    def test_snap_to_roads_agreeing_goes_through(self):
        ctx, _ = make_ctx(fog_visibility_m=200, snapper=FakeSnapper((nb_lat(5002), NB_LON)))
        trace = [dict(lat=nb_lat(4900), lon=NB_LON, t=ctx.now() - 8)]
        out = process_stop(ctx, stop_event(ctx, trace=trace))
        self.assertEqual((out["status"], out["snap"]), ("incident", None))

    def test_garbage_trace_points_are_dropped(self):
        ctx, _ = make_ctx(fog_visibility_m=200, snapper=FakeSnapper(None))
        process_stop(ctx, stop_event(ctx, trace=[{"lat": "x"}, "nope", None] +
                                     [dict(lat=nb_lat(4900), lon=NB_LON, t=1)] * 40))
        self.assertLessEqual(len(ctx.snapper.calls[0]), 21)


if __name__ == "__main__":
    unittest.main()
