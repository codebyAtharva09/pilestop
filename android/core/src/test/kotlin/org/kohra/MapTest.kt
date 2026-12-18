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

    private val dark = File(TestFixtures.dataDir, MapStyle.BASE_ASSET).readText()
    private val light = File(TestFixtures.dataDir, MapStyle.LIGHT_ASSET).readText()

    private fun layers(json: String) = JSONObject(json).getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    private fun rgb(hex: String) = hex.removePrefix("#").take(6).chunked(2).map { it.toInt(16) }

    @Test fun `satellite is imagery with names, and the default map is the dark vector map`() {
        assertEquals(listOf("imagery", "labels-roads", "labels-places"), layers(MapStyle.json(true, dark)).filter { it.getString("type") == "raster" }.map { it.getString("id") })
        val base = layers(MapStyle.json(false, dark))
        assertTrue(base.none { it.getString("type") == "raster" }, "the street map has no satellite layers")
        assertTrue(base.any { it.getString("id") == "road_motorway" })
        assertEquals("map/kohra-dark.json", MapStyle.BASE_ASSET)
    }

    @Test fun `both maps carry the app's own overlays on top, vehicle last`() {
        for (satellite in listOf(true, false)) {
            val style = MapStyle.json(satellite, dark)
            val ids = layers(style).map { it.getString("id") }
            assertEquals(MapStyle.OVERLAY_LAYERS, ids.takeLast(MapStyle.OVERLAY_LAYERS.size))
            assertEquals("me", ids.last())
            val sources = JSONObject(style).getJSONObject("sources")
            for (s in listOf(MapStyle.SRC_ROADS, MapStyle.SRC_ACCURACY, MapStyle.SRC_AHEAD, MapStyle.SRC_STOP, MapStyle.SRC_ME)) assertTrue(sources.has(s), s)
        }
    }

    @Test fun `every layer's source exists and fonts are present, in both street styles`() {
        for (base in listOf(dark, light)) {
            val style = JSONObject(MapStyle.json(false, base))
            val sources = style.getJSONObject("sources")
            for (l in layers(style.toString())) if (l.has("source")) assertTrue(sources.has(l.getString("source")), l.getString("id"))
            assertTrue(style.has("glyphs"), "labels need fonts")
        }
    }

    @Test fun `the default ground is dark at every zoom and the fallback style is light`() {
        val bg = layers(dark).first { it.getString("id") == "background" }.getJSONObject("paint").get("background-color")
        val colours = Regex("#[0-9A-Fa-f]{6}").findAll(bg.toString()).map { it.value }.toList()
        assertTrue(colours.isNotEmpty())
        for (c in colours) assertTrue(rgb(c).all { it < 0x30 }, "dark ground $c")
        val lightBg = layers(light).first { it.getString("id") == "background" }.getJSONObject("paint").getString("background-color")
        assertTrue(Regex("\\d+").findAll(lightBg).map { it.value.toInt() }.take(3).toList().all { it > 200 }, lightBg)
    }

    @Test fun `the base map keeps red and amber for hazards, no warm colour anywhere in it`() {
        for (c in Regex("#[0-9A-Fa-f]{6}").findAll(dark).map { it.value }.toSet()) {
            val (r, g, b) = rgb(c)
            assertTrue(!(r > g + 40 && r > b + 40), "red or amber in the base map: $c")
        }
    }

    @Test fun `expressways are the brightest roads`() {
        fun brightness(id: String) = rgb(layers(dark).first { it.getString("id") == id }.getJSONObject("paint").getString("line-color")).sum()
        val motorway = brightness("road_motorway")
        for (other in listOf("road_primary", "road_secondary", "road_minor", "road_service", "road_motorway_link")) {
            assertTrue(motorway > brightness(other), "road_motorway vs $other")
        }
    }

    @Test fun `no points of interest, and 3D blocks only where the tile gives a height`() {
        val all = layers(dark)
        assertTrue(all.none { it.optString("source-layer") == "poi" }, "no shops, restaurants or other POIs")
        val b3d = all.single { it.getString("type") == "fill-extrusion" }
        assertEquals("""["get","render_height"]""", b3d.getJSONObject("paint").get("fill-extrusion-height").toString())
        assertTrue(b3d.getInt("minzoom") >= 15, "3D blocks only when zoomed in")
    }

    @Test fun `the vehicle is a turned chevron with a heading and a dot without one`() {
        val withHeading = JSONObject(MapStyle.vehicle(28.1, 77.0, 197.0)).getJSONObject("properties")
        assertEquals(MapStyle.ICON_CHEVRON, withHeading.getString("icon"))
        assertEquals(197.0, withHeading.getDouble("bearing"))
        assertEquals(MapStyle.ICON_DOT, JSONObject(MapStyle.vehicle(28.1, 77.0, null)).getJSONObject("properties").getString("icon"))
    }

    @Test fun `the GPS circle is sized in metres on the ground`() {
        assertEquals(53.59, MapStyle.accuracyPixelsAtZoom22(0.0, 1.0), 0.01)          // 512 x 2^22 / 40,075,016.686
        assertEquals(2 * MapStyle.accuracyPixelsAtZoom22(0.0, 10.0), MapStyle.accuracyPixelsAtZoom22(60.0, 10.0), 0.01)
        val r = JSONObject(MapStyle.accuracy(28.1, 77.0, 12f)).getJSONObject("properties").getDouble("r22")
        assertEquals(MapStyle.accuracyPixelsAtZoom22(28.1, 12.0), r, 1e-6)
    }

    @Test fun `no tile address carries a key or token, and each map names its source`() {
        for (satellite in listOf(true, false)) {
            val style = MapStyle.json(satellite, dark)
            assertTrue(!Regex("[?&](key|token|apikey|access_token)=").containsMatchIn(style))
        }
        assertTrue(JSONObject(MapStyle.json(true, dark)).getJSONObject("sources").getJSONObject("imagery").getString("attribution") == MapStyle.CREDIT)
        assertEquals(MapStyle.CREDIT, MapStyle.credit(true))
        assertEquals(MapStyle.BASE_CREDIT, MapStyle.credit(false))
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
