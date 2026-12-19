package org.kohra

import org.json.JSONArray
import org.json.JSONObject
import org.kohra.geo.MapStyle
import java.io.File
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The Indian-viewpoint boundary correction (interim Natural Earth data): what is suppressed, where, what replaces it, and that
 * nothing else on the map changed. The overlay data is interim and not an official Survey of India product.
 */
class IndiaBoundaryTest {
    private val assets = listOf("kohra-dark.json", "kohra-nav.json", "kohra-day.json", "kohra-day-nav.json")
    private fun style(name: String) = JSONObject(File(TestFixtures.dataDir, "map/$name").readText())
    private fun layers(s: JSONObject) = s.getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    private fun layer(s: JSONObject, id: String) = layers(s).firstOrNull { it.getString("id") == id }
    private val data = JSONObject(File(TestFixtures.dataDir, "map/india-boundary.geojson").readText())
    private fun features() = data.getJSONArray("features").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    private fun kind(f: JSONObject) = f.getJSONObject("properties").getString("kind")

    private fun points(g: JSONObject): List<Pair<Double, Double>> {
        val out = ArrayList<Pair<Double, Double>>()
        fun walk(a: Any?) {
            if (a is JSONArray) {
                if (a.length() >= 2 && a.get(0) is Number) out += a.getDouble(0) to a.getDouble(1) else for (i in 0 until a.length()) walk(a.get(i))
            }
        }
        walk(g.getJSONArray("coordinates")); return out
    }

    private fun boxOf(within: JSONArray): DoubleArray {
        val ring = within.getJSONObject(1).getJSONArray("coordinates").getJSONArray(0)
        val xs = (0 until ring.length()).map { ring.getJSONArray(it).getDouble(0) }
        val ys = (0 until ring.length()).map { ring.getJSONArray(it).getDouble(1) }
        return doubleArrayOf(xs.min(), ys.min(), xs.max(), ys.max())
    }

    /** every [within] in an expression tree, in order */
    private fun withins(a: Any?, out: MutableList<JSONArray> = ArrayList()): List<JSONArray> {
        if (a is JSONArray) {
            if (a.length() > 0 && a.opt(0) == "within") out += a else for (i in 0 until a.length()) withins(a.get(i), out)
        }
        return out
    }

    @Test fun `the data records its source, licence and limits and does not claim to be official`() {
        val src = data.getJSONObject("source")
        assertTrue("Natural Earth" in src.getString("dataset") && "India point of view" in src.getString("dataset"))
        assertTrue("Public domain" in src.getString("dataset_licence"))
        assertTrue(src.getString("dataset_sha256").length == 64)
        assertTrue("1:10" in src.getString("scale"))
        assertTrue("NOT an official Survey of India product" in src.getString("status"))
        assertTrue("authoritative boundary and licensing review" in src.getString("status"))
        assertTrue(src.getJSONArray("limitations").length() >= 3)
        assertTrue("not an official Survey of India map" in MapStyle.BOUNDARY_NOTE)
        assertFalse("official Survey of India boundary" in MapStyle.BOUNDARY_NOTE)
    }

    @Test fun `the overlay has an outline, the three control lines and the Kalapani note, only where OpenStreetMap is suppressed`() {
        val kinds = features().map(::kind).toSet()
        assertTrue(kinds.containsAll(setOf("outline", "loc", "lac", "label", "note")), "kinds $kinds")
        val north = boxOf(withins(layer(style("kohra-dark.json"), "boundary_country")!!.getJSONArray("filter"))[0])
        val arun = boxOf(withins(layer(style("kohra-dark.json"), "boundary_country")!!.getJSONArray("filter"))[1])
        fun inside(b: DoubleArray, p: Pair<Double, Double>) = p.first in (b[0] - 0.02)..(b[2] + 0.02) && p.second in (b[1] - 0.02)..(b[3] + 0.02)
        for (f in features().filter { kind(it) != "note" }) for (p in points(f.getJSONObject("geometry"))) {
            assertTrue(inside(north, p) || (kind(f) == "outline" && inside(arun, p)), "${kind(f)} point $p is outside the suppression regions")
        }
        // controls are not boundaries: they never appear in the Arunachal region
        for (f in features().filter { kind(it) in listOf("loc", "lac", "agpl", "label") }) for (p in points(f.getJSONObject("geometry"))) assertTrue(inside(north, p))
        val note = features().first { kind(it) == "note" }
        val (lon, lat) = points(note.getJSONObject("geometry"))[0]
        assertEquals(80.78, lon, 0.05); assertEquals(30.22, lat, 0.05)
        assertTrue("Nepal also claims" in note.getJSONObject("properties").getString("label"))
        assertTrue("India's official map" in note.getJSONObject("properties").getString("label"))
    }

    @Test fun `suppression is regional and attribute-limited, never a global removal of disputed borders`() {
        for (name in assets) {
            val s = style(name)
            for (id in listOf("boundary_country", "boundary_state")) {
                val f = layer(s, id)!!.getJSONArray("filter")
                // the clause is ["!", hide]; hide's every branch is an "all" that starts with a region test
                val hide = (0 until f.length()).map { f.get(it) }.filterIsInstance<JSONArray>().first { it.opt(0) == "!" }.getJSONArray(1)
                val branches = if (hide.opt(0) == "any") (1 until hide.length()).map { hide.getJSONArray(it) } else listOf(hide)
                for (b in branches) {
                    assertEquals("all", b.getString(0), "$name $id")
                    assertEquals("within", b.getJSONArray(1).getString(0), "$name $id: each suppression starts with a region test")
                }
                val text = hide.toString()
                for (other in listOf("BTN", "NPL", "BGD", "MMR", "AFG", "LKA", "IND")) assertFalse("\"$other\"" in text, "$name $id must not suppress $other borders")
            }
            val country = layer(s, "boundary_country")!!.getJSONArray("filter").toString()
            assertTrue("PAK" in country && "CHN" in country, "the Pakistan-China line inside the Indian-viewpoint region is the only non-disputed suppression")
            // state lines: only the north box
            assertEquals(1, withins(layer(s, "boundary_state")!!.getJSONArray("filter")).size)
            assertEquals(2, withins(layer(s, "boundary_country")!!.getJSONArray("filter")).size)
        }
    }

    @Test fun `the regions in the style match the regions the data script suppresses and the boxes leave Bhutan and the Durand line alone`() {
        val s = style("kohra-dark.json")
        val w = withins(layer(s, "boundary_country")!!.getJSONArray("filter"))
        val north = boxOf(w[0]); val arun = boxOf(w[1])
        val script = File(TestFixtures.dataDir, "../scripts/make_india_boundary.py").readText()
        fun fmt(b: DoubleArray) = "(${b[0]}, ${b[1]}, ${b[2]}, ${b[3]})"
        assertTrue("NORTH = ${fmt(north)}" in script, "north box in make_india_boundary.py")
        assertTrue("ARUNACHAL = ${fmt(arun)}" in script, "arunachal box in make_india_boundary.py")
        assertTrue(arun[0] > 92.0 - 0.7 && arun[0] >= 91.4, "Arunachal box starts east of Bhutan's central and western border")
        assertTrue(north[0] >= 72.0, "the Durand line and Afghanistan stay outside the north box's west edge")
        assertTrue(north[1] >= 30.0 && north[3] <= 37.3)
    }

    @Test fun `the crisp lines fade out by zoom 10 and a soft band takes over, so nothing vanishes and nothing claims street precision`() {
        fun opacityAt(l: JSONObject, z: Double): Double {
            val e = l.getJSONObject("paint").getJSONArray("line-opacity")
            // ["interpolate", ["linear"], ["zoom"], z0, v0, z1, v1]
            val z0 = e.getDouble(3); val v0 = e.getDouble(4); val z1 = e.getDouble(5); val v1 = e.getDouble(6)
            return when { z <= z0 -> v0; z >= z1 -> v1; else -> v0 + (v1 - v0) * (z - z0) / (z1 - z0) }
        }
        for (name in assets) {
            val s = style(name)
            for (id in listOf("india_outline_casing", "india_outline", "india_control_loc", "india_control_lac")) {
                assertTrue(layer(s, id)!!.getDouble("maxzoom") <= 10.0, "$name $id maxzoom")
            }
            val op = layer(s, "india_outline")!!.getJSONObject("paint").getJSONArray("line-opacity")
            assertEquals(0, op.getInt(op.length() - 1), "crisp line fully transparent at its maxzoom")
            for ((crisp, band) in listOf("india_outline" to "india_outline_band", "india_control_loc" to "india_control_line_band")) {
                val c = layer(s, crisp)!!; val bl = layer(s, band)!!
                assertTrue(!bl.has("maxzoom"), "$name $band has no maxzoom: the band carries on at every zoom")
                var z = 9.0
                while (z <= 12.0) {
                    val visible = (if (z < 10.0) opacityAt(c, z) else 0.0) + opacityAt(bl, z)
                    assertTrue(visible >= 0.25, "$name $band at zoom $z: a boundary is still drawn (visible $visible)")
                    z += 0.25
                }
                assertTrue(opacityAt(bl, 14.0) in 0.2..0.4, "$name $band stays soft, never a crisp line")
                val w = bl.getJSONObject("paint").getJSONArray("line-width")
                assertTrue(w.getDouble(w.length() - 1) >= 40.0, "$name $band is wide at high zoom: it shows a region, not a line")
            }
            // labels and the Kalapani note persist so the band is never unexplained
            assertTrue(layer(s, "india_control_label")!!.getDouble("maxzoom") >= 12.0, name)
        }
    }

    @Test fun `the lines of control are described as approximate OpenStreetMap derived data, not surveyed boundaries`() {
        val data = JSONObject(File(TestFixtures.dataDir, "map/india-boundary.geojson").readText())
        val feats = data.getJSONArray("features")
        for (i in 0 until feats.length()) {
            val p = feats.getJSONObject(i).getJSONObject("properties")
            when (p.getString("kind")) {
                "loc", "lac", "agpl" -> assertTrue(p.getBoolean("approximate"), "approximate flag")
                "label" -> assertTrue("approximate" in p.getString("label"), p.getString("label"))
            }
        }
        val src = data.getJSONObject("source").toString()
        assertTrue("approximate, not officially surveyed" in src && "vertex-by-vertex" in src && "not a measure of boundary accuracy" in src)
        val n = MapStyle.BOUNDARY_NOTE
        assertTrue("not a measured or verified margin of error" in n && "generalised cartographic representation" in n)
        assertTrue("not a verified geographic uncertainty range" in src)
        assertTrue("approximate" in n && "OpenStreetMap" in n && "not officially surveyed" in n && "not an official Survey of India map" in n)
    }

    @Test fun `every street map has the overlay above the base lines and below the labels, and both control lines are labelled`() {
        for (name in assets) {
            val ids = layers(style(name)).map { it.getString("id") }
            assertTrue(ids.indexOf("boundary_country") < ids.indexOf("india_outline"), name)
            assertTrue(ids.indexOf("india_outline") < ids.indexOf("place_city"), name)
            val sources = style(name).getJSONObject("sources")
            assertEquals("asset://map/india-boundary.geojson", sources.getJSONObject("kohra-india").getString("data"))
                    }
        val labels = features().filter { kind(it) == "label" }.map { it.getJSONObject("properties").getString("label") }.toSet()
        assertTrue(labels.containsAll(setOf("Line of Control (LoC), approximate", "Line of Actual Control (LAC), approximate")), "labels $labels")
        for (name in assets) assertEquals(listOf("label"), listOf(layer(style(name), "india_control_label")!!.getJSONArray("filter").getString(2)))
    }

    @Test fun `satellite drops the Esri border and place raster and draws vector borders, place names and the overlay`() {
        for (dark in listOf(true, false)) {
            val base = File(TestFixtures.dataDir, MapStyle.baseAsset(dark, false)).readText()
            val s = JSONObject(MapStyle.json(true, base, dark))
            val ids = layers(s).map { it.getString("id") }
            assertFalse("labels-places" in ids)
            assertFalse(s.getJSONObject("sources").toString().contains("World_Boundaries_and_Places"))
            for (id in listOf("imagery", "boundary_country", "boundary_state", "india_outline", "india_control_loc", "india_control_label", "place_city", "place_country", "place_region_geographic")) {
                assertTrue(id in ids, "$id in the satellite style ($dark)")
            }
            assertEquals(0, ids.indexOf("imagery"))
            assertTrue(s.getJSONObject("sources").has("kohra-india") && s.getJSONObject("sources").has("openmaptiles"))
            // the suppression follows into satellite: the same region-limited filter
            assertEquals(2, withins(layer(s, "boundary_country")!!.getJSONArray("filter")).size)
        }
    }

    @Test fun `light and dark boundary contrast is sufficient against the land`() {
        fun lum(hex: String): Double {
            val c = listOf(1, 3, 5).map { i -> (hex.substring(i, i + 2).toInt(16) / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) } }
            return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]
        }
        fun contrast(a: String, b: String) = (maxOf(lum(a), lum(b)) + 0.05) / (minOf(lum(a), lum(b)) + 0.05)
        for ((name, land) in listOf("kohra-dark.json" to "#18212A", "kohra-day.json" to "#F4F2ED")) {
            val s = style(name)
            fun colour(id: String) = layer(s, id)!!.getJSONObject("paint").getString("line-color")
            assertTrue(contrast(colour("boundary_country"), land) >= 3.0, "$name country boundary ${contrast(colour("boundary_country"), land)}")
            assertTrue(contrast(colour("india_outline"), land) >= 3.0, "$name outline")
            assertTrue(contrast(colour("india_control_loc"), land) >= 3.0, "$name control line")
            assertTrue(contrast(colour("boundary_state"), land) >= 2.0, "$name state boundary")
            assertTrue(contrast(layer(s, "india_note")!!.getJSONObject("paint").getString("text-color"), layer(s, "india_note")!!.getJSONObject("paint").getString("text-halo-color")) >= 3.0)
        }
    }

    @Test fun `Gilgit-Baltistan and Azad Kashmir keep their names as plain geographic labels, not state labels`() {
        for (name in assets) {
            val s = style(name)
            assertTrue("Gilgit-Baltistan" in layer(s, "place_region_geographic")!!.getJSONArray("filter").toString())
            assertTrue("Gilgit-Baltistan" in layer(s, "place_state")!!.getJSONArray("filter").toString(), "state labels exclude them")
            assertFalse(layer(s, "place_region_geographic")!!.getJSONObject("layout").has("text-transform"), "no capitals: not styled as a province")
        }
    }

    @Test fun `roads, buildings, routing overlays and the vehicle are untouched`() {
        for (name in assets) {
            val ids = layers(style(name)).map { it.getString("id") }
            for (id in listOf("road_motorway", "building", "building_3d", "water", "background")) assertTrue(id in ids, "$name $id")
        }
        for (satellite in listOf(false, true)) {
            val ids = layers(JSONObject(MapStyle.json(satellite, File(TestFixtures.dataDir, MapStyle.BASE_ASSET).readText()))).map { it.getString("id") }
            assertEquals(MapStyle.OVERLAY_LAYERS, ids.takeLast(MapStyle.OVERLAY_LAYERS.size))
        }
    }
}
