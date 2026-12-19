package org.kohra

import org.json.JSONObject
import org.kohra.geo.MapStyle
import org.kohra.net.Publisher
import org.kohra.net.TelemetryGate
import org.kohra.ui.Appearance
import java.io.File
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Phase 2.8: the light and dark appearances, their map styles, and the test-only telemetry gate. */
class PhaseTwoEightTest {
    private fun text(asset: String) = File(TestFixtures.dataDir, asset).readText()
    private fun style(asset: String) = JSONObject(text(asset))
    private fun layers(s: JSONObject) = s.getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    private fun ids(s: JSONObject) = layers(s).map { it.getString("id") }
    private fun layer(s: JSONObject, id: String) = layers(s).first { it.getString("id") == id }
    private fun rgb(hex: String) = listOf(1, 3, 5).map { hex.substring(it, it + 2).toInt(16) }
    private fun lum(hex: String): Double {
        val c = rgb(hex).map { v -> (v / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) } }
        return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]
    }
    private fun contrast(a: String, b: String): Double = (maxOf(lum(a), lum(b)) + 0.05) / (minOf(lum(a), lum(b)) + 0.05)
    private fun paint(s: JSONObject, id: String, key: String) = layer(s, id).getJSONObject("paint").getString(key)

    // ------------------------------------------------------------ the preference

    @Test fun `dark is the default and anything unknown falls back to it`() {
        assertEquals(Appearance.DARK, Appearance.DEFAULT)
        assertEquals(Appearance.DARK, Appearance.fromKey(null))
        assertEquals(Appearance.DARK, Appearance.fromKey(""))
        assertEquals(Appearance.DARK, Appearance.fromKey("sepia"), "a value written by some other build must not break start-up")
    }

    @Test fun `each appearance is stored by its key and read back`() {
        assertEquals(setOf("light", "dark", "system"), Appearance.values().map { it.key }.toSet())
        for (a in Appearance.values()) assertEquals(a, Appearance.fromKey(a.key))
        assertEquals(listOf("Light", "Dark", "System default"), listOf(Appearance.LIGHT, Appearance.DARK, Appearance.SYSTEM).map { it.label })
    }

    @Test fun `system default follows the phone and the other two do not`() {
        for (system in listOf(true, false)) {
            assertTrue(Appearance.DARK.isDark(system))
            assertFalse(Appearance.LIGHT.isDark(system))
            assertEquals(system, Appearance.SYSTEM.isDark(system))
        }
    }

    @Test fun `appearance is changed by hand only when parked and not navigating`() {
        assertTrue(Appearance.canChangeByHand(parked = true, navigating = false))
        assertFalse(Appearance.canChangeByHand(parked = false, navigating = false), "moving")
        assertFalse(Appearance.canChangeByHand(parked = true, navigating = true), "navigation is on screen")
        assertFalse(Appearance.canChangeByHand(parked = false, navigating = true))
    }

    // ------------------------------------------------------------ the map styles

    @Test fun `each appearance has an exploration style and a navigation style`() {
        assertEquals(MapStyle.BASE_ASSET, MapStyle.baseAsset(dark = true, nav = false))
        assertEquals(MapStyle.NAV_ASSET, MapStyle.baseAsset(dark = true, nav = true))
        assertEquals(MapStyle.DAY_ASSET, MapStyle.baseAsset(dark = false, nav = false))
        assertEquals(MapStyle.DAY_NAV_ASSET, MapStyle.baseAsset(dark = false, nav = true))
        for (a in listOf(MapStyle.BASE_ASSET, MapStyle.NAV_ASSET, MapStyle.DAY_ASSET, MapStyle.DAY_NAV_ASSET)) {
            assertTrue(File(TestFixtures.dataDir, a).isFile, "$a is bundled")
            assertEquals(8, style(a).getInt("version"))
        }
    }

    @Test fun `the light styles keep the same layers, in the same order, as the night ones`() {
        assertEquals(ids(style(MapStyle.BASE_ASSET)), ids(style(MapStyle.DAY_ASSET)), "road hierarchy, 3D buildings, labels")
        assertEquals(ids(style(MapStyle.NAV_ASSET)), ids(style(MapStyle.DAY_NAV_ASSET)))
        for (asset in listOf(MapStyle.DAY_ASSET, MapStyle.DAY_NAV_ASSET)) {
            val s = style(asset)
            assertTrue("building_3d" in ids(s), "3D buildings stay")
            assertEquals(15, layer(s, "building_3d").getInt("minzoom"), "from the same zoom as the night style")
            assertEquals("fill-extrusion", layer(s, "building_3d").getString("type"))
        }
        val nav = ids(style(MapStyle.DAY_NAV_ASSET))
        assertFalse("road_name" in nav)
        assertFalse("place_village" in nav)
        assertTrue("road_ref" in nav, "the expressway shields stay in navigation")
    }

    @Test fun `the light navigation style shows fewer shields along a road, as the night one does`() {
        fun spacing(asset: String) = layer(style(asset), "road_ref").getJSONObject("layout").getInt("symbol-spacing")
        assertEquals(spacing(MapStyle.NAV_ASSET), spacing(MapStyle.DAY_NAV_ASSET))
        assertTrue(spacing(MapStyle.DAY_NAV_ASSET) > spacing(MapStyle.DAY_ASSET))
    }

    @Test fun `light ground is warm off-white, roads are white asphalt, buildings are neutral grey`() {
        val s = style(MapStyle.DAY_ASSET)
        val land = Regex("#[0-9A-Fa-f]{6}").findAll(layer(s, "background").getJSONObject("paint").get("background-color").toString()).map { it.value }.toList()
        assertTrue(land.isNotEmpty())
        for (c in land) {
            val (r, g, b) = rgb(c)
            assertTrue(r >= g && g >= b && r - b in 4..30, "warm, not cold or yellow: $c")
            assertTrue(lum(c) > 0.78, "off-white: $c")
        }
        for (id in listOf("road_motorway", "road_primary", "road_secondary", "road_minor")) {
            assertTrue(lum(paint(s, id, "line-color")) > 0.95, "$id is white asphalt")
        }
        val buildingRamp = Regex("#[0-9A-Fa-f]{6}").findAll(layer(s, "building_3d").getJSONObject("paint").get("fill-extrusion-color").toString()).map { it.value }.toList()
        assertEquals(3, buildingRamp.size)
        for (c in buildingRamp) {
            val (r, g, b) = rgb(c)
            assertTrue(maxOf(r, g, b) - minOf(r, g, b) <= 8, "neutral grey: $c")
        }
        assertTrue(buildingRamp.all { lum(it) < lum(land.last()) - 0.12 }, "buildings read against the ground")
        assertTrue(buildingRamp.all { lum(it) < 0.75 }, "and against the white roads")
    }

    @Test fun `light road edges are subtle but still carry the hierarchy`() {
        val s = style(MapStyle.DAY_ASSET)
        fun edge(id: String) = lum(paint(s, "road_${id}_casing", "line-color"))
        // the more important the road, the darker its edge (night does the opposite: brighter edges)
        assertTrue(edge("motorway") < edge("motorway_link") && edge("motorway_link") < edge("primary"))
        assertTrue(edge("primary") < edge("secondary") && edge("secondary") < edge("minor") && edge("minor") < edge("service"))
        // subtle: no edge is darker than a mid grey
        assertTrue(edge("motorway") > 0.25)
    }

    @Test fun `the light base map has no red or amber, which stay for hazards`() {
        for (asset in listOf(MapStyle.DAY_ASSET, MapStyle.DAY_NAV_ASSET)) {
            for (c in Regex("#[0-9A-Fa-f]{6}").findAll(text(asset)).map { it.value }.toSet()) {
                val (r, g, b) = rgb(c)
                assertTrue(!(r > g + 40 && r > b + 40), "red or amber in $asset: $c")
            }
        }
    }

    @Test fun `light label text is dark with a pale halo, and shield badges are dark with white text`() {
        val s = style(MapStyle.DAY_ASSET)
        assertTrue(contrast(paint(s, "place_city", "text-color"), paint(s, "place_city", "text-halo-color")) > 9)
        assertTrue(contrast(paint(s, "place_town", "text-color"), paint(s, "place_town", "text-halo-color")) > 7)
        assertEquals("#FFFFFF", paint(s, "road_ref", "text-color"))
        assertTrue(contrast(paint(s, "road_ref", "text-color"), paint(s, "road_ref", "text-halo-color")) > 7, "white text on the slate badge")
    }

    // ------------------------------------------------------------ the overlays

    private fun withOverlays(base: String, dark: Boolean, satellite: Boolean = false) =
        JSONObject(MapStyle.json(satellite, text(base), dark))

    @Test fun `the dark overlay is what it was before the light theme`() {
        val s = withOverlays(MapStyle.BASE_ASSET, dark = true)
        assertEquals("#438BFF", paint(s, "route", "line-color"))
        assertEquals("#0D2F66", paint(s, "route-casing", "line-color"))
        assertEquals("#5F7BA3", paint(s, "routes-alt", "line-color"))
        assertEquals("#4BE0A5", paint(s, "roads", "line-color"))
        assertEquals("#0B111A", paint(s, "routes-alt-casing", "line-color"))
        // the default argument is the night map too
        assertEquals(MapStyle.json(false, text(MapStyle.BASE_ASSET)), MapStyle.json(false, text(MapStyle.BASE_ASSET), dark = true))
    }

    @Test fun `on the light map the route is a strong blue against white asphalt`() {
        val s = withOverlays(MapStyle.DAY_ASSET, dark = false)
        val route = paint(s, "route", "line-color")
        assertEquals(MapStyle.ROUTE_BLUE_DAY, route)
        assertTrue(contrast(route, "#FFFFFF") >= 3.9, "route against white roads: ${contrast(route, "#FFFFFF")}")
        assertTrue(contrast(paint(s, "route-casing", "line-color"), "#FFFFFF") > 8, "the outline gives the edge")
        assertTrue(lum(paint(s, "route-casing", "line-color")) < lum(route))
        // blue, not grey: much bluer than any road edge, so the route is the one blue line on the map
        val day = style(MapStyle.DAY_ASSET)
        for (road in listOf("motorway", "primary", "secondary", "minor", "service", "motorway_link")) {
            val (r, _, b) = rgb(paint(day, "road_${road}_casing", "line-color"))
            val (rr, _, rb) = rgb(route)
            assertTrue((rb - rr) - (b - r) > 120, "route vs $road edge")
        }
    }

    @Test fun `route choices not picked stay apart from every light road edge`() {
        val s = withOverlays(MapStyle.DAY_ASSET, dark = false)
        val alt = rgb(paint(s, "routes-alt", "line-color"))
        for (id in ids(s).filter { it.startsWith("road_") && it.endsWith("_casing") }) {
            val e = rgb(paint(s, id, "line-color"))
            assertTrue((alt[2] - alt[0]) - (e[2] - e[0]) >= 40, "alternative route vs $id")
        }
        assertNotEquals(paint(s, "routes-alt", "line-color"), paint(s, "route", "line-color"))
    }

    @Test fun `the hazard path and place look the same in every appearance`() {
        val night = withOverlays(MapStyle.BASE_ASSET, dark = true)
        val day = withOverlays(MapStyle.DAY_ASSET, dark = false)
        for (id in listOf("ahead", "ahead-casing", "stop-halo")) {
            assertEquals(layer(night, id).getJSONObject("paint").toString(), layer(day, id).getJSONObject("paint").toString(), id)
        }
        assertEquals(MapStyle.HAZARD_RED, paint(day, "ahead", "line-color"))
        assertEquals(MapStyle.HAZARD_RED, paint(day, "stop-halo", "circle-color"))
        assertEquals(layer(night, "stop").getJSONObject("layout").toString(), layer(day, "stop").getJSONObject("layout").toString())
    }

    @Test fun `the corridor overlay stays dashed and approximate on the light map`() {
        val s = withOverlays(MapStyle.DAY_ASSET, dark = false)
        assertTrue(layer(s, "roads").getJSONObject("paint").has("line-dasharray"))
        assertEquals(MapStyle.CORRIDOR_DAY, paint(s, "roads", "line-color"))
        assertTrue(contrast(MapStyle.CORRIDOR_DAY, "#FFFFFF") > 3.5)
    }

    @Test fun `satellite imagery keeps the night overlay whatever the appearance`() {
        val s = withOverlays(MapStyle.DAY_ASSET, dark = false, satellite = true)
        assertEquals(MapStyle.ROUTE_BLUE, paint(s, "route", "line-color"))
        assertTrue("imagery" in ids(s))
    }

    @Test fun `route time bubbles read on both maps`() {
        val day = withOverlays(MapStyle.DAY_ASSET, dark = false)
        val text = layer(day, "route-labels").getJSONObject("paint").get("text-color").toString()
        assertTrue("#1E2832" in text && "#FFFFFF" in text, "dark text on the white bubble, white on the blue one: $text")
        val night = withOverlays(MapStyle.BASE_ASSET, dark = true)
        assertTrue("#FFFFFF" in layer(night, "route-labels").getJSONObject("paint").get("text-color").toString())
    }

    @Test fun `switching the appearance rebuilds the same overlay layers and sources`() {
        val night = withOverlays(MapStyle.BASE_ASSET, dark = true)
        val day = withOverlays(MapStyle.DAY_ASSET, dark = false)
        for (id in MapStyle.OVERLAY_LAYERS) {
            assertTrue(id in ids(night) && id in ids(day), "$id on both")
        }
        assertEquals(ids(night).filter { it in MapStyle.OVERLAY_LAYERS }, ids(day).filter { it in MapStyle.OVERLAY_LAYERS }, "same order")
        for (src in MapStyle.SOURCES) assertTrue(day.getJSONObject("sources").has(src) && night.getJSONObject("sources").has(src))
        // the vehicle and pins are the topmost layers on both: nothing hides them after a switch
        assertEquals(listOf("pins", "me"), ids(day).takeLast(2))
        assertEquals(listOf("pins", "me"), ids(night).takeLast(2))
    }

    @Test fun `the map credit is not appearance dependent`() {
        assertEquals(MapStyle.BASE_CREDIT, MapStyle.credit(false))
        assertEquals(MapStyle.CREDIT, MapStyle.credit(true))
    }

    @Test fun `a day and night change does not recreate the activity, so navigation survives it`() {
        val manifest = File(TestFixtures.dataDir, "../android/app/src/main/AndroidManifest.xml").readText()
        val handled = Regex("android:configChanges=\"([^\"]*)\"").find(manifest)!!.groupValues[1].split("|").toSet()
        assertTrue("uiMode" in handled, "System default follows the phone's day/night: without uiMode the activity is recreated and an active navigation is lost")
        assertTrue("orientation" in handled && "screenSize" in handled, "rotation stays handled too")
    }

    // ------------------------------------------------------------ the telemetry gate (a debug build's visual-test switch)

    private class Recording : Publisher {
        val got = mutableListOf<String>()
        override fun publish(topic: String, json: String, qos: Int) { got += topic }
    }

    @Test fun `with the gate closed nothing about the device leaves the phone`() {
        val out = Recording()
        val gate = TelemetryGate({ true }, { out })
        repeat(5) { gate.publish("kohra/position/x", "{}", 0) }
        gate.publish("kohra/sos/x", "{}", 1)
        assertTrue(out.got.isEmpty())
        assertEquals(6, gate.withheld)
        assertEquals(0, gate.sent)
    }

    @Test fun `with the gate open messages go through, and before a link exists they are dropped, not queued`() {
        val out = Recording()
        var link: Publisher? = null
        val gate = TelemetryGate({ false }, { link })
        gate.publish("a", "{}", 0)
        assertEquals(0, gate.sent)
        link = out
        gate.publish("b", "{}", 0)
        assertEquals(listOf("b"), out.got)
        assertEquals(1, gate.sent)
        assertEquals(0, gate.withheld)
    }

    @Test fun `the gate can be closed and opened while running`() {
        val out = Recording()
        var off = false
        val gate = TelemetryGate({ off }, { out })
        gate.publish("1", "{}", 0); off = true; gate.publish("2", "{}", 0); off = false; gate.publish("3", "{}", 0)
        assertEquals(listOf("1", "3"), out.got)
        assertEquals(1, gate.withheld)
    }
}
