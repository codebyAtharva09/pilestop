package org.kohra

import org.kohra.nav.Places
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlacesTest {
    private val sample = """
        {"type":"FeatureCollection","features":[
          {"type":"Feature","geometry":{"type":"Point","coordinates":[77.0,28.1]},
           "properties":{"name":"Nuh","state":"Haryana","county":"Nuh"}},
          {"type":"Feature","geometry":{"type":"Point","coordinates":[77.67,27.49]},
           "properties":{"street":"Yamuna Expressway","city":"Mathura","state":"Uttar Pradesh"}},
          {"type":"Feature","geometry":{"type":"Point","coordinates":[77.0]},"properties":{"name":"bad"}},
          {"type":"Feature","geometry":{"type":"Point","coordinates":[1.0,2.0]},"properties":{}}
        ]}
    """.trimIndent()

    @Test fun `results become places with latitude first, and unusable features are dropped`() {
        val places = Places.parse(sample)
        assertEquals(2, places.size)
        assertEquals("Nuh", places[0].name)
        assertEquals(28.1, places[0].lat)
        assertEquals(77.0, places[0].lon)
        assertEquals("Haryana", places[0].detail)           // the county repeats the name, so it is left out
        assertEquals("Yamuna Expressway", places[1].name)   // a street stands in for a missing name
        assertEquals("Mathura, Uttar Pradesh", places[1].detail)
    }

    @Test fun `an empty or featureless answer gives no places`() {
        assertTrue(Places.parse("""{"type":"FeatureCollection","features":[]}""").isEmpty())
        assertTrue(Places.parse("{}").isEmpty())
    }

    @Test fun `the search url is encoded, limited to India and biased to the driver`() {
        val url = Places.searchUrl("  Mathura junction ", 27.5, 77.6)
        assertTrue("q=Mathura+junction&" in url)
        assertTrue("bbox=68.0,6.5,97.5,35.7" in url)
        assertTrue(url.endsWith("&lat=27.50000&lon=77.60000"))
        assertTrue("lat=" !in Places.searchUrl("Nuh", null, null))
    }
}
