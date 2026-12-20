package org.kohra

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.json.JSONObject
import org.kohra.net.FogAhead
import org.kohra.weather.FogLevel
import org.kohra.weather.HazardGuidance
import org.kohra.weather.HazardGuidance.Point

class FogAheadTest {
    private val now = java.time.ZonedDateTime.of(2026, 12, 20, 5, 10, 0, 0, java.time.ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
    private val here = Point(28.37, 79.43)

    private fun answer(vararg vis: Double?): String =
        "[" + vis.joinToString(",") { v -> """{"hourly":{"time":["2026-12-20T04:00","2026-12-20T05:00"],"visibility":[9000.0,${v ?: "null"}]}}""" } + "]"

    @Test fun `points are every 2500 m up to 20 km ahead along the direction of travel`() {
        val s = FogAhead.samples(here, 90.0)
        assertEquals(listOf(2500, 5000, 7500, 10000, 12500, 15000, 17500, 20000), s.map { it.distanceM })
        for (x in s) assertEquals(x.distanceM.toDouble(), HazardGuidance.haversineM(here, x.point), 20.0)
        assertEquals(90.0, HazardGuidance.bearing(here, s.last().point), 1.0)
        val north = FogAhead.samples(here, 0.0).first().point
        assertTrue(north.lat > here.lat && Math.abs(north.lon - here.lon) < 1e-3)
    }

    @Test fun `one request asks for every point as a grid cell centre, never the exact position`() {
        val s = FogAhead.samples(here, 90.0); val u = FogAhead.url(s)
        assertTrue(u.startsWith("https://api.open-meteo.com/v1/forecast?latitude="))
        assertEquals(8, u.substringAfter("latitude=").substringBefore("&").split(",").size)
        assertTrue(!u.contains("%.5f") && "%.3f".format(here.lat) !in u.substringAfter("latitude=").substringBefore("&").split(","), "the phone's own latitude is not sent")
    }

    @Test fun `readings come back one per point, and what cannot be read is unknown, not clear`() {
        val s = FogAhead.samples(here, 90.0)
        val r = assertNotNull(FogAhead.parse(answer(8000.0, 450.0, null, 150.0, 8000.0, 8000.0, 8000.0, 8000.0), s, now))
        assertEquals(listOf(8000, 450, null, 150, 8000, 8000, 8000, 8000), r.map { it.visibilityM })
        assertEquals(listOf(null, FogLevel.MEDIUM, null, FogLevel.HIGH, null, null, null, null), r.map { it.level })
        assertNull(FogAhead.parse(answer(1.0, 2.0), s, now), "the wrong number of locations")
        assertNull(FogAhead.parse("nonsense", s, now))
    }

    @Test fun `the nearest fog is found and its distance counts down as the phone moves`() {
        val s = FogAhead.samples(here, 90.0)
        val res = FogAhead.Result(here, 90.0, assertNotNull(FogAhead.parse(answer(8000.0, 8000.0, 8000.0, 450.0, 300.0, 9000.0, 9000.0, 9000.0), s, now)), now)
        val f = assertNotNull(FogAhead.nearestFog(res)); assertEquals(10_000, f.distanceM)
        assertEquals(8_750, FogAhead.distanceAheadM(res, here, f), "fog starts between 7.5 and 10 km: the middle is used")
        val later = FogAhead.destination(here, 90.0, 6_000.0)
        assertEquals(2_750.0, FogAhead.distanceAheadM(res, later, f).toDouble(), 30.0)
        assertEquals(0, FogAhead.distanceAheadM(res, FogAhead.destination(here, 90.0, 12_000.0), f), "never negative")
        assertNull(FogAhead.nearestFog(res.copy(readings = res.readings.map { it.copy(visibilityM = 6000) })), "no fog ahead")
    }

    @Test fun `distance wording`() {
        assertEquals("5 km", FogAhead.distanceText(5_000)); assertEquals("2 km", FogAhead.distanceText(2_100))
        assertEquals("800 m", FogAhead.distanceText(850)); assertEquals("under 100 m", FogAhead.distanceText(60))
    }

    @Test fun `foggy stretches are drawn as yellow lines, neighbours joined, with the densest level`() {
        val s = FogAhead.samples(here, 90.0)
        val res = FogAhead.Result(here, 90.0, assertNotNull(FogAhead.parse(answer(8000.0, 8000.0, 8000.0, 450.0, 150.0, 9000.0, 9000.0, 9000.0), s, now)), now)
        val fc = JSONObject(FogAhead.yellowGeoJson(res)).getJSONArray("features")
        assertEquals(1, fc.length(), "10 and 12.5 km are neighbours: one stretch")
        val f = fc.getJSONObject(0)
        assertEquals("high", f.getJSONObject("properties").getString("level"))
        val c = f.getJSONObject("geometry").getJSONArray("coordinates")
        val a = Point(c.getJSONArray(0).getDouble(1), c.getJSONArray(0).getDouble(0)); val b = Point(c.getJSONArray(1).getDouble(1), c.getJSONArray(1).getDouble(0))
        assertEquals(8_750.0, HazardGuidance.haversineM(here, a), 40.0); assertEquals(13_750.0, HazardGuidance.haversineM(here, b), 40.0)
        val none = JSONObject(FogAhead.yellowGeoJson(res.copy(readings = res.readings.map { it.copy(visibilityM = 7000) }))).getJSONArray("features")
        assertEquals(0, none.length())
        val two = JSONObject(FogAhead.yellowGeoJson(res.copy(readings = listOf(res.readings[0].copy(visibilityM = 300), res.readings[1].copy(visibilityM = 6000), res.readings[2].copy(visibilityM = 6000), res.readings[3].copy(visibilityM = 6000), res.readings[4].copy(visibilityM = 100), res.readings[5], res.readings[6], res.readings[7])))).getJSONArray("features")
        assertEquals(2, two.length(), "a clear gap in between: two stretches")
    }

    @Test fun `stretches are counted from the phone, and the driven part is cut off`() {
        val s = FogAhead.samples(here, 90.0)
        val res = FogAhead.Result(here, 90.0, assertNotNull(FogAhead.parse(answer(8000.0, 8000.0, 8000.0, 450.0, 150.0, 9000.0, 9000.0, 9000.0), s, now)), now)
        val st = FogAhead.stretches(res); assertEquals(1, st.size); assertEquals(8_750, st[0].fromM); assertEquals(13_750, st[0].toM)
        val at6 = FogAhead.stretchesFrom(res, FogAhead.destination(here, 90.0, 6_000.0))[0]
        assertEquals(2_750.0, at6.fromM.toDouble(), 30.0); assertEquals(7_750.0, at6.toM.toDouble(), 30.0)
        val inside = FogAhead.stretchesFrom(res, FogAhead.destination(here, 90.0, 10_000.0))[0]
        assertEquals(0, inside.fromM); assertEquals(3_750.0, inside.toM.toDouble(), 30.0)
        assertTrue(FogAhead.stretchesFrom(res, FogAhead.destination(here, 90.0, 15_000.0)).isEmpty(), "driven through: nothing left")
    }

    @Test fun `on a road the yellow follows the road's bend`() {
        val road = listOf(here, FogAhead.destination(here, 90.0, 1_000.0), FogAhead.destination(FogAhead.destination(here, 90.0, 1_000.0), 0.0, 1_000.0))
        val gj = JSONObject(FogAhead.yellowOnRoadGeoJson(listOf(FogAhead.Stretch(500, 1_500, FogLevel.HIGH)), road)).getJSONArray("features")
        assertEquals(1, gj.length())
        val c = gj.getJSONObject(0).getJSONObject("geometry").getJSONArray("coordinates")
        assertEquals(3, c.length(), "start, the corner, the end: not a straight line")
        assertEquals(0, JSONObject(FogAhead.yellowOnRoadGeoJson(listOf(FogAhead.Stretch(5_000, 6_000, FogLevel.LOW)), road)).getJSONArray("features").length(), "the known road does not reach it")
    }

    @Test fun `the part already driven stays yellow for the map, up to 3 km behind`() {
        val s = FogAhead.samples(here, 90.0)
        val res = FogAhead.Result(here, 90.0, assertNotNull(FogAhead.parse(answer(8000.0, 8000.0, 8000.0, 450.0, 150.0, 9000.0, 9000.0, 9000.0), s, now)), now)   // fog 8750..13750 m
        val inside = FogAhead.stretchesWithBehind(res, FogAhead.destination(here, 90.0, 10_000.0)).single()
        assertEquals(-1_250.0, inside.fromM.toDouble(), 30.0, "1250 m of the fog is already behind the car")
        assertEquals(3_750.0, inside.toM.toDouble(), 30.0)
        val past = FogAhead.stretchesWithBehind(res, FogAhead.destination(here, 90.0, 15_000.0)).single()
        assertEquals(-1_250.0, past.toM.toDouble(), 30.0, "driven right through: still drawn behind")
        assertTrue(FogAhead.stretchesWithBehind(res, FogAhead.destination(here, 90.0, 19_000.0)).isEmpty(), "more than 3 km behind: dropped")
        // the cards still count only what is ahead
        assertTrue(FogAhead.stretchesFrom(res, FogAhead.destination(here, 90.0, 15_000.0)).isEmpty())
    }

    @Test fun `one yellow line runs through the car's place, behind it and ahead of it`() {
        val east = FogAhead.destination(here, 90.0, 1_000.0)
        val ahead = listOf(here, east)
        val behind = listOf(here, FogAhead.destination(here, 270.0, 1_000.0))
        val gj = JSONObject(FogAhead.yellowOnRoadGeoJson(listOf(FogAhead.Stretch(-400, 600, FogLevel.HIGH)), ahead, behind)).getJSONArray("features")
        assertEquals(1, gj.length())
        val c = gj.getJSONObject(0).getJSONObject("geometry").getJSONArray("coordinates")
        val firstLon = c.getJSONArray(0).getDouble(0); val lastLon = c.getJSONArray(c.length() - 1).getDouble(0)
        assertTrue(firstLon < here.lon && lastLon > here.lon, "starts 400 m behind the car and ends 600 m ahead of it")
    }

    @Test fun `the yellows are the owner's colours`() {
        assertEquals("#F5B942", org.kohra.geo.MapStyle.FOG_YELLOW_LIGHT); assertEquals("#FFC857", org.kohra.geo.MapStyle.FOG_YELLOW_DARK)
    }

    @Test fun `in fog now is true only on a foggy stretch, and false with no or a stale forecast`() {
        val here = Point(28.0, 77.0)
        val s = FogAhead.samplesWithHere(here, 90.0)
        assertEquals(0, s.first().distanceM)
        val now = 1_000_000_000L
        // fog at the phone's own place and 2.5 km ahead, clear after
        val readings = s.mapIndexed { i, x -> FogAhead.Reading(x.distanceM, x.point, if (i <= 1) 300 else 8000) }
        val r = FogAhead.Result(here, 90.0, readings, now)
        assertTrue(FogAhead.inFogNow(r, here, now))
        assertTrue(FogAhead.inFogNow(r, FogAhead.destination(here, 90.0, 2_000.0), now))
        assertFalse(FogAhead.inFogNow(r, FogAhead.destination(here, 90.0, 6_000.0), now))
        assertFalse(FogAhead.inFogNow(null, here, now))
        assertFalse(FogAhead.inFogNow(r, here, now + 3 * 3_600_000L))
    }
}
