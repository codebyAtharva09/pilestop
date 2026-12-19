package org.kohra

import org.json.JSONArray
import org.json.JSONObject
import org.kohra.geo.MapStyle
import org.kohra.geo.RoadAhead
import org.kohra.nav.Local
import org.kohra.nav.ManeuverArrow
import org.kohra.nav.RouteCallouts
import org.kohra.ui.UiRules
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The immersive 3D map: the base style's roads, buildings and light, the camera, the ribbons and the arrows. */
class ImmersiveMapTest {
    private val dark = File(TestFixtures.dataDir, MapStyle.BASE_ASSET).readText()
    private fun layers(json: String) = JSONObject(json).getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    private fun layer(json: String, id: String) = layers(json).single { it.getString("id") == id }
    private fun rgb(hex: String) = hex.removePrefix("#").take(6).chunked(2).map { it.toInt(16) }

    @Test fun `roads are dark asphalt inside lighter edges, expressway edges the brightest`() {
        fun colour(id: String) = rgb(layer(dark, id).getJSONObject("paint").getString("line-color")).sum()
        for (c in listOf("motorway", "primary", "secondary", "motorway_link", "minor", "service")) {
            assertTrue(colour("road_${c}_casing") > colour("road_$c") + 60, "$c edge lighter than its asphalt")
        }
        for (c in listOf("primary", "secondary", "motorway_link", "minor", "service")) {
            assertTrue(colour("road_motorway_casing") > colour("road_${c}_casing"), "motorway edge vs $c")
        }
    }

    @Test fun `road widths grow with zoom like a surface and edges stay wider than the asphalt`() {
        fun stops(id: String): Map<Double, Double> {
            val w = layer(dark, id).getJSONObject("paint").getJSONArray("line-width")
            return (3 until w.length() step 2).associate { w.getDouble(it) to w.getDouble(it + 1) }
        }
        val fill = stops("road_motorway"); val edge = stops("road_motorway_casing")
        assertTrue(fill.getValue(18.0) / fill.getValue(14.0) > 4, "about doubling per zoom when close")
        for (z in fill.keys.intersect(edge.keys)) assertTrue(edge.getValue(z) > fill.getValue(z), "edge visible at z$z")
    }

    @Test fun `buildings are lit slate blocks from the tiles' own heights, fully shown by zoom 15_4`() {
        val style = JSONObject(dark)
        val light = style.getJSONObject("light")
        assertEquals("viewport", light.getString("anchor"))
        assertTrue(light.getDouble("intensity") in 0.2..0.6)
        val b = layer(dark, "building_3d")
        val paint = b.getJSONObject("paint")
        assertTrue(paint.getBoolean("fill-extrusion-vertical-gradient"))
        assertEquals("""["get","render_height"]""", paint.get("fill-extrusion-height").toString())
        assertTrue("render_height" in paint.get("fill-extrusion-color").toString(), "taller is lighter")
        for (c in Regex("#[0-9A-Fa-f]{6}").findAll(paint.toString()).map { it.value }) {
            val (r, g, bl) = rgb(c); assertTrue(bl >= r && r < 0x50, "cool charcoal or slate: $c")
        }
        val opacity = paint.getJSONArray("fill-extrusion-opacity")
        assertEquals(15.4, opacity.getDouble(5)); assertTrue(opacity.getDouble(6) >= 0.9)
        assertTrue(layers(dark).indexOfFirst { it.getString("id") == "building_3d" } > layers(dark).indexOfFirst { it.getString("id") == "road_motorway" })
    }

    @Test fun `the immersive camera is closer when slow, further out at speed and keeps a hazard in view`() {
        assertEquals(17.0, UiRules.immersiveZoom(10f, null, null))
        assertEquals(15.8, UiRules.immersiveZoom(120f, null, null), 1e-9)
        assertTrue(UiRules.immersiveZoom(75f, null, null) in 16.2..16.4, "75 km/h on an expressway keeps its roads readable")
        assertTrue(UiRules.immersiveZoom(60f, null, null) in 15.8..17.0)
        assertEquals(16.6, UiRules.immersiveZoom(100f, null, 150.0), 1e-9)       // a turn close by: closer view
        assertEquals(UiRules.immersiveZoom(100f, null, null), UiRules.immersiveZoom(100f, null, 900.0))
        assertEquals(UiRules.drivingZoom(1_600), UiRules.immersiveZoom(10f, 1_600, null))   // hazard 1.6 km ahead stays on screen
        assertTrue(UiRules.immersiveZoom(10f, 300, null) == 16.0)
    }

    @Test fun `route ribbons widen with zoom and the hazard keeps priority above them`() {
        val style = MapStyle.json(false, dark)
        val route = layer(style, "route").getJSONObject("paint").getJSONArray("line-width")
        assertEquals("interpolate", route.getString(0))
        assertTrue(route.getDouble(route.length() - 1) > route.getDouble(4), "wider when closer")
        val ids = MapStyle.OVERLAY_LAYERS
        assertTrue(ids.indexOf("route-labels") < ids.indexOf("ahead"), "route times under the hazard")
        val stop = layer(style, "stop")
        assertEquals("symbol", stop.getString("type"))
        assertEquals(MapStyle.ICON_HAZARD, stop.getJSONObject("layout").getString("icon-image"))
        assertTrue(JSONObject(MapStyle.json(true, dark)).has("glyphs"), "satellite can draw the route times too")
    }

    @Test fun `alternative routes stand apart from every road edge`() {
        val (ar, ag, ab) = rgb(MapStyle.ROUTE_ALT)
        val edges = layers(dark).filter { it.getString("id").endsWith("_casing") }.map { it.getJSONObject("paint").getString("line-color") }
        assertTrue(edges.isNotEmpty())
        for (e in edges) {
            val (r, g, b) = rgb(e)
            assertTrue((ab - ar) - (b - r) >= 40, "alternative is clearly bluer than road edge $e")
        }
    }

    // ---- callouts

    private val straight = listOf(RoadAhead.Point(28.0, 77.0), RoadAhead.Point(28.1, 77.0))
    private val detour = listOf(RoadAhead.Point(28.0, 77.0), RoadAhead.Point(28.05, 77.05), RoadAhead.Point(28.1, 77.0))

    @Test fun `the picked route's time sits mid-route and another's where it differs most`() {
        val mid = RouteCallouts.anchor(listOf(straight, detour), 0, 0)!!
        assertEquals(28.05, mid.lat, 1e-3)
        val apart = RouteCallouts.anchor(listOf(straight, detour), 1, 0)!!
        assertEquals(77.05, apart.lon, 0.01)   // on the detour's far side, a little inside the area's edge
        assertNull(RouteCallouts.anchor(listOf(straight), 3, 0))
    }

    @Test fun `an alternative's bubble stays off the edge of the area the routes cover`() {
        // the farthest point from the picked route is the far-west end; the bubble must be pulled inwards
        val picked = listOf(RoadAhead.Point(28.0, 77.10), RoadAhead.Point(28.1, 77.10))
        val west = listOf(RoadAhead.Point(28.0, 77.10), RoadAhead.Point(28.05, 77.0), RoadAhead.Point(28.1, 77.10))
        val a = RouteCallouts.anchor(listOf(picked, west), 1, 0)!!
        assertTrue(a.lon >= 77.0 + 0.10 * 0.12 - 1e-9, "anchor lon ${a.lon} must be inside the 12% margin")
        assertTrue(a.lat in 28.0..28.1)
    }

    @Test fun `two alternatives sharing a corridor do not stack their bubbles`() {
        val picked = listOf(RoadAhead.Point(28.0, 77.10), RoadAhead.Point(28.1, 77.10))
        val a = listOf(RoadAhead.Point(28.0, 77.10), RoadAhead.Point(28.05, 77.0), RoadAhead.Point(28.1, 77.10))
        val b = listOf(RoadAhead.Point(28.0, 77.10), RoadAhead.Point(28.049, 77.0), RoadAhead.Point(28.1, 77.10))
        val lines = listOf(picked, a, b)
        val first = RouteCallouts.anchor(lines, 1, 0)!!
        val second = RouteCallouts.anchor(lines, 2, 0, listOf(first))!!
        assertTrue(Local.metres(first, second) > 1_500.0, "bubbles ${Local.metres(first, second)} m apart")
    }

    @Test fun `route times are the router's estimates with the difference, never a traffic saving`() {
        val d = { s: Double -> UiRules.durationText(s) }
        assertEquals("1 h 28 min", RouteCallouts.label(5280.0, 5280.0, true, d))
        assertEquals("2 h 02 min · +34 min", RouteCallouts.label(7320.0, 5280.0, false, d))
        assertEquals("1 h 20 min · −8 min", RouteCallouts.label(4800.0, 5280.0, false, d))
        // 5 min 25 s vs 5 min 35 s: shown as 5 and 6 min, so the label must say +1, not "same time"
        assertEquals("6 min · +1 min", RouteCallouts.label(335.0, 325.0, false, d))
        assertEquals("5 min · same time", RouteCallouts.label(290.0, 315.0, false, d))
        for (s in listOf(RouteCallouts.label(4800.0, 5280.0, false, d), RouteCallouts.label(7320.0, 5280.0, false, d))) {
            assertFalse("faster" in s || "traffic" in s.lowercase())
        }
        val json = JSONObject(MapStyle.routeLabels(listOf(Triple(RoadAhead.Point(28.0, 77.0), "1 h", true)))).getJSONArray("features")
        assertEquals("1 h", json.getJSONObject(0).getJSONObject("properties").getString("label"))
    }

    // ---- maneuver arrow

    @Test fun `the turn arrow runs into and out of the turn and points the way out`() {
        // north for 200 m, then east for 200 m
        val into = listOf(RoadAhead.Point(28.0, 77.0), RoadAhead.Point(28.0 + 200 / 110_540.0, 77.0))
        val corner = into.last()
        val kx = 111_320.0 * Math.cos(Math.toRadians(28.0))
        val out = listOf(corner, RoadAhead.Point(corner.lat, corner.lon + 200 / kx))
        val a = assertNotNull(ManeuverArrow.build(into, out))
        val tip = a.shaft.last()
        assertEquals(ManeuverArrow.AFTER_M, (tip.lon - corner.lon) * kx, 0.5)                  // 30 m out of the turn
        assertEquals(ManeuverArrow.BEFORE_M, (corner.lat - a.shaft.first().lat) * 110_540.0, 0.5)   // 45 m into it
        assertEquals(tip, a.head[1])
        for (side in listOf(a.head[0], a.head[2])) assertTrue((side.lon - tip.lon) * kx < 0, "head sides sit behind the tip")
        assertTrue(abs((a.head[0].lat - tip.lat) + (a.head[2].lat - tip.lat)) < 1e-7, "symmetric about the way out")
        assertNull(ManeuverArrow.build(into.take(1), out))
    }
}
