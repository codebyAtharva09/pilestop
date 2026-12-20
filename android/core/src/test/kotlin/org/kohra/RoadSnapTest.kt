package org.kohra

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.kohra.geo.RoadSnap
import org.kohra.weather.HazardGuidance
import org.kohra.weather.HazardGuidance.Point

class RoadSnapTest {
    private val o = Point(13.60, 79.40)
    private fun east(m: Double, north: Double = 0.0) = Point(o.lat + north / 111_195.0, o.lon + m / (111_195.0 * Math.cos(Math.toRadians(o.lat))))

    /** A road that runs east 1 km, then bends north for 1 km (as two separate lines that meet at the bend), and a side road crossing it. */
    private val first = listOf(east(0.0), east(500.0), east(1000.0))
    private val second = listOf(east(1000.0), east(1000.0, 500.0), east(1000.0, 1000.0))
    private val cross = listOf(east(500.0, -300.0), east(500.0, 300.0))
    private val roads = listOf(first, second, cross)

    @Test fun `a position a little off the road is put on it, with the road's direction`() {
        val s = assertNotNull(RoadSnap.snap(roads, east(200.0, 10.0), 90.0))
        assertEquals(0, s.road)
        assertEquals(0.0, HazardGuidance.haversineM(s.point, east(200.0)), 1.0)
        assertEquals(90.0, s.bearingDeg, 1.0)
        assertEquals(10.0, s.offsetM, 1.0)
    }

    @Test fun `driving the other way along the road gives the opposite direction`() {
        val s = assertNotNull(RoadSnap.snap(roads, east(200.0, 5.0), 270.0))
        assertEquals(270.0, s.bearingDeg, 1.0)
    }

    @Test fun `too far from any road, or on a road that runs the wrong way, is not snapped`() {
        assertNull(RoadSnap.snap(roads, east(200.0, 80.0), 90.0))
        assertNull(RoadSnap.snap(listOf(first), east(200.0, 5.0), 0.0), "a road running east is not one the vehicle heading north is on")
    }

    @Test fun `at the crossing the road that matches the heading wins`() {
        val east = assertNotNull(RoadSnap.snap(roads, east(500.0, 3.0), 90.0)); assertEquals(0, east.road)
        val north = assertNotNull(RoadSnap.snap(roads, east(497.0, 5.0), 0.0)); assertEquals(2, north.road)
    }

    @Test fun `the path ahead follows the bend instead of going straight on`() {
        val s = assertNotNull(RoadSnap.snap(roads, east(100.0, 2.0), 90.0))
        val path = RoadSnap.pathAhead(roads, s, 1_800.0)
        assertTrue(RoadSnap.length(path) in 1_790.0..1_950.0, "length ${RoadSnap.length(path)}")
        // 1.5 km along: the road has turned north, so the point is 600 m north of the east-west line, not 1.5 km east of the start
        val p = RoadSnap.slice(path, 1_500.0, 1_501.0).first()
        assertEquals(1000.0, HazardGuidance.haversineM(Point(o.lat, p.lon), o) , 60.0)
        assertTrue(p.lat > o.lat + 400.0 / 111_195.0, "turned north")
    }

    @Test fun `the path stops where the known roads stop`() {
        val s = assertNotNull(RoadSnap.snap(listOf(first), east(100.0, 2.0), 90.0))
        assertEquals(900.0, RoadSnap.length(RoadSnap.pathAhead(listOf(first), s, 5_000.0)), 30.0)
    }

    @Test fun `a sharp turn off is not taken - the road goes on only where it carries on`() {
        val back = listOf(east(1000.0), east(500.0, 1.0)) // doubles back: a turn of about 180 degrees
        val s = assertNotNull(RoadSnap.snap(listOf(first, back), east(100.0, 2.0), 90.0))
        assertEquals(900.0, RoadSnap.length(RoadSnap.pathAhead(listOf(first, back), s, 5_000.0)), 30.0)
    }

    @Test fun `a stretch is cut out of the path by distance, and follows the bend`() {
        val s = assertNotNull(RoadSnap.snap(roads, east(0.0, 1.0), 90.0))
        val path = RoadSnap.pathAhead(roads, s, 2_000.0)
        val cut = RoadSnap.slice(path, 800.0, 1_400.0)
        assertTrue(cut.size >= 3, "it has a corner in it: ${cut.size} points")
        assertEquals(600.0, RoadSnap.length(cut), 5.0)
        assertTrue(RoadSnap.slice(path, 5_000.0, 6_000.0).isEmpty(), "beyond the known road: nothing")
        assertTrue(RoadSnap.slice(path, 100.0, 100.0).isEmpty())
    }

    @Test fun `at a junction the road the vehicle is pointing along wins over a crossing road`() {
        // a diagonal road crosses the road being driven at the vehicle's position: both are within a few metres, only one runs the way it points
        val main = listOf(east(0.0, -500.0), east(0.0, 0.0), east(0.0, 500.0))          // runs north
        val diagonal = listOf(east(-400.0, -380.0), east(3.0, 0.0), east(400.0, 380.0))  // crosses at about 45 degrees, passing 3 m closer
        val s = assertNotNull(RoadSnap.snap(listOf(diagonal, main), east(0.0, 0.0), 2.0, maxOffsetM = 35.0, maxTurnDeg = 70.0))
        assertEquals(1, s.road, "the main road (north) is the one being driven, not the crossing diagonal")
    }

    @Test fun `a latched path is only ever extended and the vehicle is found on it`() {
        val a = Point(13.0, 79.0); val b = Point(13.0, 79.01); val c = Point(13.0, 79.02)
        val latched = listOf(a, b)
        val ahead = listOf(Point(13.0, 79.005), b, c)
        val grown = RoadSnap.extend(latched, ahead)
        assertEquals(listOf(a, b, c), grown)
        // the same road seen again changes nothing; a road that does not run through the end changes nothing
        assertEquals(grown, RoadSnap.extend(grown, ahead))
        assertEquals(latched, RoadSnap.extend(latched, listOf(Point(13.1, 79.0), Point(13.1, 79.01))))
        val on = RoadSnap.project(grown, Point(13.00005, 79.012))!!
        assertTrue(on.offsetM < 10.0)
        assertTrue(on.alongM > 1_200 && on.alongM < 1_400, "along ${on.alongM}")
    }

    @Test fun `the vehicle is kept on its road through a gap in the road lines, and let go when it really leaves`() {
        val road = listOf(Point(13.0, 79.0), Point(13.0, 79.02))
        val p = Point(13.0, 79.005)
        val first = RoadSnap.snapSticky(listOf(road), p, 90.0, emptyList(), null)!!
        assertTrue(first.road >= 0)
        val path = RoadSnap.pathAhead(listOf(road), first, 800.0)
        // the map now has no road lines here at all (a tile gap), and the position is 60 m beside the road
        val beside = Point(13.00054, 79.007)
        val kept = RoadSnap.snapSticky(emptyList(), beside, 90.0, path, first.bearingDeg)!!
        assertTrue(kept.road < 0 && kept.offsetM > 50.0)
        assertTrue(Math.abs(kept.point.lat - 13.0) < 0.00002, "the shown point is on the road line")
        // far from it (a different place): not held
        assertNull(RoadSnap.snapSticky(emptyList(), Point(13.01, 79.007), 90.0, path, first.bearingDeg))
        // a road 80 m away is found by the wide match
        assertNotNull(RoadSnap.snapSticky(listOf(road), Point(13.00072, 79.007), 90.0, emptyList(), null))
    }

    @Test fun `at a junction with no straight way on the path stops, with a lone bend it follows`() {
        val a = listOf(Point(13.0, 79.0), Point(13.0, 79.01))
        val bendOnly = listOf(Point(13.0, 79.01), Point(13.01, 79.01))                       // one road, a right angle on
        val up = listOf(Point(13.0, 79.01), Point(13.01, 79.01)); val down = listOf(Point(13.0, 79.01), Point(12.99, 79.01))
        val s = RoadSnap.snap(listOf(a, bendOnly), Point(13.0, 79.005), 90.0)!!
        assertTrue(RoadSnap.length(RoadSnap.pathAhead(listOf(a, bendOnly), s, 3_000.0, straightDeg = 40.0)) > 1_500.0, "a lone bend is followed")
        val s2 = RoadSnap.snap(listOf(a, up, down), Point(13.0, 79.005), 90.0)!!
        assertTrue(RoadSnap.length(RoadSnap.pathAhead(listOf(a, up, down), s2, 3_000.0, straightDeg = 40.0)) < 700.0, "two ways, neither straight: stop")
    }

    @Test fun `a path is cut where it turns away from the way the vehicle goes`() {
        val straight = listOf(Point(13.0, 79.0), Point(13.0, 79.01), Point(13.0, 79.02))
        assertEquals(straight, RoadSnap.trimToCorridor(straight, 90.0))
        val hook = listOf(Point(13.0, 79.0), Point(13.0, 79.005), Point(13.0, 79.01), Point(13.004, 79.0104), Point(13.008, 79.0100))
        val cut = RoadSnap.trimToCorridor(hook, 90.0)
        assertTrue(cut.size < hook.size, "the hook is cut off")
    }

    @Test fun `a path is cut at a jog or a sharp corner`() {
        val jog = listOf(Point(13.0, 79.0), Point(13.0, 79.005), Point(13.001, 79.005), Point(13.001, 79.01))   // east, north 110 m, east
        val cut = RoadSnap.trimToCorridor(jog, 90.0)
        assertEquals(2, cut.size, "stops before the jog")
        val gentle = listOf(Point(13.0, 79.0), Point(13.0, 79.005), Point(13.0003, 79.01))
        assertEquals(gentle, RoadSnap.trimToCorridor(gentle, 90.0))
    }
}
