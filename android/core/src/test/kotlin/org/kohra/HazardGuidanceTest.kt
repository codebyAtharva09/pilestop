package org.kohra

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.kohra.net.Alert
import org.kohra.weather.FogLevel
import org.kohra.weather.HazardGuidance
import org.kohra.weather.HazardGuidance.Point

class HazardGuidanceTest {
    private val hazard = Point(26.8, 80.9)
    /** A driver `m` metres west of the hazard, heading east (90 deg). */
    private fun driver(m: Double) = Point(hazard.lat, hazard.lon - m / (111_195 * Math.cos(Math.toRadians(hazard.lat))))
    private fun g(m: Double, speed: Double? = 80.0, vis: Int? = null, heading: Double? = 90.0) =
        HazardGuidance.compute(driver(m), heading, speed, hazard, vis)

    @Test fun `from the speed it gives, a driver can react and stop inside the distance`() {
        for (m in listOf(50.0, 100.0, 200.0, 500.0, 1000.0)) {
            val v = HazardGuidance.stoppingSpeedKmh(m) / 3.6
            val stopAt = v * HazardGuidance.REACTION_S + v * v / (2 * HazardGuidance.BRAKE_DECEL)
            assertTrue(stopAt <= m + 0.01, "$m m: stops in $stopAt m")
        }
    }

    @Test fun `fog levels use the owner's cut-offs and never call missing data clear`() {
        assertEquals(FogLevel.HIGH, FogLevel.of(0)); assertEquals(FogLevel.HIGH, FogLevel.of(199))
        assertEquals(FogLevel.MEDIUM, FogLevel.of(200)); assertEquals(FogLevel.MEDIUM, FogLevel.of(499))
        assertEquals(FogLevel.LOW, FogLevel.of(500)); assertEquals(FogLevel.LOW, FogLevel.of(999))
        assertNull(FogLevel.of(1000)); assertNull(FogLevel.of(10_000))
        assertNull(FogLevel.of(null), "unknown visibility is not a level and not 'clear'"); assertNull(FogLevel.of(-1))
    }

    @Test fun `the distance is live and shrinks as the driver approaches`() {
        val ds = listOf(3000.0, 2000.0, 1000.0, 500.0, 200.0, 50.0).map { assertNotNull(g(it)).distanceM }
        assertEquals(ds.sortedDescending(), ds)
        assertTrue(ds[0] in 2990..3010 && ds[5] in 45..55, ds.toString())
    }

    @Test fun `the recommended speed only goes down as the driver approaches, and reaches zero at the vehicles`() {
        val recs = listOf(4000.0, 3000.0, 2000.0, 1000.0, 500.0, 300.0, 150.0, 80.0, 40.0, 20.0).map { assertNotNull(g(it)).recommendedKmh }
        assertEquals(recs.sortedDescending(), recs, "never rises while approaching: $recs")
        assertEquals(HazardGuidance.GENERAL_CAP_KMH, recs[0], "far away it is the general ceiling")
        assertTrue(recs.last() == 0 && assertNotNull(g(20.0)).stop)
        assertTrue(recs.all { it % 5 == 0 }, "whole 5 km/h steps")
    }

    @Test fun `fog lowers the ceiling, and a denser fog lowers it more`() {
        val clear = assertNotNull(g(3000.0)).recommendedKmh
        val low = assertNotNull(g(3000.0, vis = 800)).recommendedKmh
        val med = assertNotNull(g(3000.0, vis = 300)).recommendedKmh
        val high = assertNotNull(g(3000.0, vis = 100)).recommendedKmh
        assertTrue(clear > low && low > med && med > high, "$clear $low $med $high")
        assertTrue(high <= 40 && med <= 60 && low <= 80)
    }

    @Test fun `in dense fog the visible distance limits the speed even when the hazard is far`() {
        val v = assertNotNull(g(3000.0, vis = 30))
        assertEquals("visibility", v.limitedBy); assertTrue(v.recommendedKmh <= 35, v.recommendedKmh.toString())
    }

    @Test fun `too fast is flagged only when the driver is over the recommendation by more than 5 km per hour`() {
        val near = assertNotNull(g(300.0, speed = 90.0)); assertTrue(near.tooFast)
        val ok = assertNotNull(g(300.0, speed = near.recommendedKmh.toDouble())); assertFalse(ok.tooFast)
        assertFalse(assertNotNull(g(300.0, speed = null)).tooFast, "unknown speed is not 'too fast'")
    }

    @Test fun `nothing is shown beyond 5 km or once the vehicles are behind the driver`() {
        assertNull(g(5200.0)); assertNotNull(g(4900.0))
        assertNull(g(300.0, heading = 270.0), "heading away from the vehicles: passed")
        assertNotNull(g(300.0, heading = null), "unknown heading: still shown")
        assertNotNull(g(300.0, heading = 120.0), "a bend: 30 degrees off is still ahead")
    }

    @Test fun `distance wording`() {
        assertEquals("1.8 km ahead", HazardGuidance.distanceText(1_830)); assertEquals("350 m ahead", HazardGuidance.distanceText(356))
        assertEquals("0 m ahead", HazardGuidance.distanceText(7))
    }

    @Test fun `an alert carries the hazard position when the backend sends it, and still parses when it does not`() {
        val base = """{"alertId":"a","incidentId":"i","level":"CONFIRMED","distanceBucketM":1000,"clipId":"confirmed_1000","t0":1,"t1":2,"t2":3,"t3":4,"expiresAt":5"""
        val withPos = Alert.parse("$base,\"hazardLat\":26.8,\"hazardLon\":80.9}")
        assertEquals(26.8, withPos.hazardLat); assertEquals(80.9, withPos.hazardLon)
        val without = Alert.parse("$base}")
        assertNull(without.hazardLat); assertNull(without.hazardLon)
        assertNull(Alert.parse("$base,\"hazardLat\":999,\"hazardLon\":80.9}").hazardLat, "an impossible latitude is ignored")
    }

    @Test fun `on a bend the angle alone does not end the warning, only a distance that grows again does`() {
        // 150 m from the vehicle, the road bends so the heading points away from it: the closest so far was this same distance
        val d = driver(150.0)
        assertNotNull(HazardGuidance.compute(d, 270.0, 60.0, hazard, null, closestM = 150.0), "still driving toward it round the bend")
        assertNotNull(HazardGuidance.compute(d, 270.0, 60.0, hazard, null, closestM = 120.0), "30 m farther than the closest is not yet passed")
        assertNull(HazardGuidance.compute(d, 270.0, 60.0, hazard, null, closestM = 60.0), "90 m farther than the closest, heading away: passed")
    }

    @Test fun `fog on the way to the vehicle lowers the recommended speed`() {
        val clear = assertNotNull(HazardGuidance.compute(driver(3000.0), 90.0, 80.0, hazard, null))
        val inFog = assertNotNull(HazardGuidance.compute(driver(3000.0), 90.0, 80.0, hazard, null, fogOnWay = FogLevel.MEDIUM))
        assertTrue(inFog.recommendedKmh <= 60 && inFog.recommendedKmh < clear.recommendedKmh)
        assertEquals("fog", inFog.limitedBy)
    }
}

class HazardGuidanceHeadingTest {
    @Test fun `a direction is worked out from two positions`() {
        val a = Point(26.80, 80.90)
        assertEquals(0.0, HazardGuidance.bearing(a, Point(26.81, 80.90)), 0.5)
        assertEquals(90.0, HazardGuidance.bearing(a, Point(26.80, 80.91)), 0.5)
        assertEquals(180.0, HazardGuidance.bearing(a, Point(26.79, 80.90)), 0.5)
    }
}
