package org.kohra

import org.json.JSONObject
import org.kohra.geo.MapStyle
import org.kohra.ui.UiRules
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The automotive refinement: a quieter navigation style, the neutral night palette, the camera framing and the pins. */
class AutomotiveRefinementTest {
    private fun style(asset: String) = JSONObject(File(TestFixtures.dataDir, asset).readText())
    private fun ids(s: JSONObject) = s.getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }

    @Test fun `the navigation style drops the repeated road names but keeps the route shields`() {
        val normal = ids(style(MapStyle.BASE_ASSET))
        val nav = ids(style(MapStyle.NAV_ASSET))
        assertTrue("road_name" in normal)
        assertFalse("road_name" in nav, "road names repeat along a road: the turn card names the next road instead")
        assertTrue("road_ref" in nav, "NH48 style shields stay")
        // nothing else is lost: the navigation style is the normal one without the road names and the small villages
        assertTrue((normal - nav.toSet()).all { it == "road_name" || it == "place_village" })
    }

    @Test fun `the night palette is neutral and follows the design`() {
        val text = File(TestFixtures.dataDir, MapStyle.NAV_ASSET).readText().lowercase()
        for (c in listOf("#111820", "#18212a", "#35414d", "#626e7b", "#35414e", "#424d59", "#f1f5f9")) assertTrue(c in text, "$c in the style")
        // the old blue-green tint is gone
        for (old in listOf("#0a1f23", "#0e2a2f", "#12363d", "#0b111a", "#151e28")) assertFalse(old in text)
    }

    @Test fun `status colours`() {
        assertEquals("#438BFF", MapStyle.ROUTE_BLUE)
        assertEquals("#FF554D", MapStyle.HAZARD_RED)
    }

    @Test fun `the driving camera puts the vehicle about three quarters of the way down`() {
        val h = 1100
        val centre = (h + UiRules.drivingTopPaddingPx(h)) / 2   // the middle of the area left under the top padding
        assertTrue(centre / h in 0.70..0.76, "vehicle at ${centre / h}")
    }

    @Test fun `expressway speed keeps a readable zoom and the view widens a little as speed rises`() {
        val at60 = UiRules.immersiveZoom(60f, null, null)
        val at75 = UiRules.immersiveZoom(75f, null, null)
        val at110 = UiRules.immersiveZoom(110f, null, null)
        assertTrue(at75 in 16.0..16.6, "75 km/h zoom $at75")
        assertTrue(at60 > at75 && at75 > at110)
        assertTrue(at110 >= 15.5, "never so far out that the road disappears")
    }

    @Test fun `the approximate corridor is drawn dashed so it is not mistaken for the road surface`() {
        val layer = JSONObject(MapStyle.json(false, File(TestFixtures.dataDir, MapStyle.BASE_ASSET).readText()))
            .getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.first { it.getString("id") == "roads" }
        assertTrue(layer.getJSONObject("paint").has("line-dasharray"))
    }
}
