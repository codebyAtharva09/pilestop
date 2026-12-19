package org.kohra

import kotlin.test.Test
import kotlin.test.assertEquals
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

    @Test fun `the yellows are the owner's colours`() {
        assertEquals("#F5B942", org.kohra.geo.MapStyle.FOG_YELLOW_LIGHT); assertEquals("#FFC857", org.kohra.geo.MapStyle.FOG_YELLOW_DARK)
    }
}
