package org.kohra

import org.json.JSONObject
import org.kohra.geo.MapStyle
import org.kohra.geo.RoadAhead
import org.kohra.ui.UiRules
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MapTest {
    private val corridor = File(TestFixtures.dataDir, "corridors/dme-nuh.geojson").readText()
    private val road = RoadAhead(listOf(corridor))

    private fun vertex(dir: String, i: Int): Pair<Double, Double> {
        val features = JSONObject(corridor).getJSONArray("features")
        for (k in 0 until features.length()) {
            val f = features.getJSONObject(k)
            if (f.getJSONObject("properties").optString("dir") != dir) continue
            val c = f.getJSONObject("geometry").getJSONArray("coordinates").getJSONArray(i)
            return c.getDouble(1) to c.getDouble(0)
        }
        error("no $dir line")
    }

    @Test fun `2 km ahead is 2 km further along the same carriageway`() {
        val (lat, lon) = vertex("N", 100)                       // chainage 1,000 m
        val ahead = assertNotNull(road.from(lat, lon, 17f, 2000))
        val (lat3, lon3) = vertex("N", 300)                     // chainage 3,000 m
        assertEquals(lat3, ahead.stop.lat, 0.0002)
        assertEquals(lon3, ahead.stop.lon, 0.0002)
        assertTrue(ahead.path.size in 190..210)
        assertEquals(lat, ahead.path.first().lat, 1e-9)
    }

    @Test fun `the heading picks the carriageway, so travelling south goes south`() {
        val (lat, lon) = vertex("S", 100)
        val ahead = assertNotNull(road.from(lat, lon, 197f, 1000))
        assertTrue(ahead.stop.lat < lat, "southbound must move south")
    }

    @Test fun `off any known road gives nothing instead of a guess`() {
        assertNull(road.from(18.90, 73.37, 90f, 2000))
    }

    @Test fun `the end of the road is not overrun`() {
        val (lat, lon) = vertex("N", 1000)
        val ahead = assertNotNull(road.from(lat, lon, 17f, 3000))
        assertTrue(ahead.path.size < 100)
    }

    private fun visible(json: String): List<String> {
        val layers = JSONObject(json).getJSONArray("layers")
        return (0 until layers.length()).map { layers.getJSONObject(it) }
            .filter { it.getString("type") == "raster" && it.getJSONObject("layout").getString("visibility") == "visible" }
            .map { it.getString("id") }
    }

    @Test fun `satellite has imagery with names, street view has only the street map`() {
        assertEquals(listOf("imagery", "labels-roads", "labels-places"), visible(MapStyle.json(true)))
        assertEquals(listOf("streets"), visible(MapStyle.json(false)))
    }

    @Test fun `no tile address carries a key or token`() {
        val style = MapStyle.json(true)
        assertTrue(!Regex("[?&](key|token|apikey|access_token)=").containsMatchIn(style))
        assertTrue(style.contains(MapStyle.CREDIT) || JSONObject(style).getJSONObject("sources").getJSONObject("imagery").getString("attribution") == MapStyle.CREDIT)
    }

    @Test fun `points are written longitude first`() {
        val c = JSONObject(MapStyle.point(28.1, 77.0)).getJSONObject("geometry").getJSONArray("coordinates")
        assertEquals(77.0, c.getDouble(0))
        assertEquals(28.1, c.getDouble(1))
    }

    @Test fun `the distance left counts down as the vehicle drives towards the stop`() {
        val (lat, lon) = vertex("N", 0)
        val ahead = road.from(lat, lon, null, 2_000)!!
        val atStart = RoadAhead.remainingM(ahead, ahead.path.first())!!
        val halfWay = RoadAhead.remainingM(ahead, ahead.path[ahead.path.size / 2])!!
        assertTrue(atStart in 1_900..2_100, "$atStart")
        assertTrue(halfWay in 900..1_100, "$halfWay")
        assertEquals(0, RoadAhead.remainingM(ahead, ahead.stop))
    }

    @Test fun `no distance is shown once the vehicle has left that stretch`() {
        val (lat, lon) = vertex("N", 0)
        val ahead = road.from(lat, lon, null, 2_000)!!
        assertNull(RoadAhead.remainingM(ahead, RoadAhead.Point(lat + 0.5, lon)))
    }

    @Test fun `the label reads in kilometres far away and metres close by, never as exact`() {
        assertEquals("Stopped vehicles about 1.6 km ahead", UiRules.aheadLabel(1_640))
        assertEquals("Stopped vehicles about 600 m ahead", UiRules.aheadLabel(580))
        assertEquals("Stopped vehicles very close", UiRules.aheadLabel(80))
        assertEquals("Stopped vehicles about here", UiRules.aheadLabel(null))
    }
}
