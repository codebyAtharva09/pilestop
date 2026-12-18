package org.kohra.nav

import org.json.JSONObject
import java.net.URLEncoder

/** A destination the driver can pick. */
data class Place(val name: String, val detail: String, val lat: Double, val lon: Double)

/** Destination search through Photon (OpenStreetMap data, free, no key). Pure parsing and URL building, no network. */
object Places {
    const val ENDPOINT = "https://photon.komoot.io/api/"
    const val MIN_QUERY = 3

    /** India only (west, south, east, north): the app supports Indian roads, and it keeps results relevant. */
    private const val INDIA_BBOX = "68.0,6.5,97.5,35.7"

    fun searchUrl(query: String, nearLat: Double?, nearLon: Double?): String {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val near = if (nearLat != null && nearLon != null) "&lat=$nearLat&lon=$nearLon" else ""
        return "$ENDPOINT?q=$q&limit=6&lang=en&bbox=$INDIA_BBOX$near"
    }

    fun parse(json: String): List<Place> {
        val features = JSONObject(json).optJSONArray("features") ?: return emptyList()
        return (0 until features.length()).mapNotNull { i ->
            val f = features.getJSONObject(i)
            val c = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return@mapNotNull null
            if (c.length() < 2) return@mapNotNull null
            val p = f.optJSONObject("properties") ?: return@mapNotNull null
            val name = p.optString("name").ifBlank { p.optString("street") }
            if (name.isBlank()) return@mapNotNull null
            val detail = listOf("street", "locality", "city", "county", "state")
                .map { p.optString(it) }.filter { it.isNotBlank() && it != name }.distinct().joinToString(", ")
            Place(name, detail, lat = c.getDouble(1), lon = c.getDouble(0))
        }
    }
}
