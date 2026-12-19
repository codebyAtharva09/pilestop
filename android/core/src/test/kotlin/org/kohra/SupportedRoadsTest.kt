package org.kohra

import org.kohra.geo.Coverage
import org.kohra.geo.SupportedRoads
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SupportedRoadsTest {
    // a straight north-going carriageway along longitude 77.0, from latitude 28.0 to 28.1, plus a service road that must be ignored
    private fun geojson(): String {
        val pts = (0..100).joinToString(",") { "[77.0,${28.0 + it * 0.001}]" }
        val ch = (0..100).joinToString(",") { "${it * 111.2}" }
        return """{"type":"FeatureCollection","features":[
            {"type":"Feature","properties":{"dir":"N","chainageM":[$ch]},"geometry":{"type":"LineString","coordinates":[$pts]}},
            {"type":"Feature","properties":{"role":"service"},"geometry":{"type":"LineString","coordinates":[[77.5,28.5],[77.5,28.6]]}}]}"""
    }
    private val roads = SupportedRoads(mapOf("dme-nuh" to geojson()))

    @Test fun `a point on the road is covered, and says which road`() {
        assertEquals(Coverage.On("dme-nuh"), roads.locate(28.05, 77.0))
    }

    @Test fun `a point 20 m beside the road is still on it`() {
        assertEquals(Coverage.On("dme-nuh"), roads.locate(28.05, 77.0 + 20 / (111_195.0 * Math.cos(Math.toRadians(28.05)))))
    }

    @Test fun `a point 5 km away is outside and the distance is reported`() {
        val c = roads.locate(28.05, 77.0 + 5000 / (111_195.0 * Math.cos(Math.toRadians(28.05))))
        assertTrue(c is Coverage.Outside && c.nearestM in 4900..5100, "was $c")
    }

    @Test fun `the service road does not count as covered`() {
        val c = roads.locate(28.55, 77.5)
        assertTrue(c is Coverage.Outside && c.nearestM > 40_000, "was $c")
    }

    @Test fun `no roads, no answer`() {
        assertNull(SupportedRoads(emptyMap()).locate(28.0, 77.0))
    }

    @Test fun `names and distances read plainly`() {
        assertEquals("Delhi-Mumbai Expressway (Nuh stretch)", SupportedRoads.displayName("dme-nuh"))
        assertEquals("12 km", SupportedRoads.distanceText(12_345))
        assertEquals("800 m", SupportedRoads.distanceText(800))
    }
}
