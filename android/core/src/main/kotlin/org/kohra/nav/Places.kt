package org.kohra.nav

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/** A place the driver can pick: a search result, a nearby place, a dropped pin or "your location". */
data class Place(val name: String, val detail: String, val lat: Double, val lon: Double)

/**
 * Place search through Photon (OpenStreetMap data, free, no key): destination autocomplete, nearby places by
 * category and the address of a dropped pin. Pure parsing and URL building, no network.
 */
object Places {
    const val ENDPOINT = "https://photon.komoot.io/api/"
    const val REVERSE = "https://photon.komoot.io/reverse"
    const val MIN_QUERY = 3

    /** India only (west, south, east, north): the app supports Indian roads, and it keeps results relevant. */
    private const val INDIA_BBOX = "68.0,6.5,97.5,35.7"

    /** How far "nearby" reaches from the centre, in degrees (about 28 km north–south). */
    const val NEARBY_DEG = 0.25

    /**
     * Nearby categories, each an OpenStreetMap tag Photon filters on. [query] is the word Photon matches together with
     * the tag: checked against the live service, "petrol" finds fuel stations near Delhi where "fuel station" finds none.
     */
    enum class Category(val label: String, val tag: String, val query: String, val pin: String) {
        FUEL("Petrol pumps", "amenity:fuel", "petrol", org.kohra.geo.MapStyle.PIN_FUEL),
        HOSPITAL("Hospitals", "amenity:hospital", "hospital", org.kohra.geo.MapStyle.PIN_HOSPITAL),
        REST_AREA("Rest areas", "highway:rest_area", "rest area", org.kohra.geo.MapStyle.PIN_REST),
        RESTAURANT("Restaurants", "amenity:restaurant", "restaurant", org.kohra.geo.MapStyle.PIN_FOOD),
    }

    fun searchUrl(query: String, nearLat: Double?, nearLon: Double?): String {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val near = if (nearLat != null && nearLon != null) "&lat=${f(nearLat)}&lon=${f(nearLon)}" else ""
        return "$ENDPOINT?q=$q&limit=6&lang=en&bbox=$INDIA_BBOX$near"
    }

    /** Places of [category] within [NEARBY_DEG] of the centre, nearest first (Photon ranks by the lat/lon bias). */
    fun nearbyUrl(category: Category, lat: Double, lon: Double): String {
        val q = URLEncoder.encode(category.query, "UTF-8")
        val tag = URLEncoder.encode(category.tag, "UTF-8")
        val box = listOf(lon - NEARBY_DEG, lat - NEARBY_DEG, lon + NEARBY_DEG, lat + NEARBY_DEG).joinToString(",") { f(it) }
        return "$ENDPOINT?q=$q&osm_tag=$tag&limit=$CANDIDATES&lang=en&bbox=$box&lat=${f(lat)}&lon=${f(lon)}"
    }

    /**
     * Photon returns its best text matches with only a light bias to the centre (checked: of 40 petrol pumps within the
     * box the closest was 2 km away, yet its top 10 started at 12 km), so ask for [CANDIDATES] and keep the [SHOWN]
     * nearest by straight-line distance.
     */
    const val CANDIDATES = 40
    const val SHOWN = 10
    fun nearest(places: List<Place>, lat: Double, lon: Double, n: Int = SHOWN): List<Place> {
        val k = Math.cos(Math.toRadians(lat))
        fun d(p: Place) = Math.hypot(p.lat - lat, (p.lon - lon) * k)
        return places.sortedBy { d(it) }.take(n)
    }

    fun reverseUrl(lat: Double, lon: Double): String = "$REVERSE?lat=${f(lat)}&lon=${f(lon)}&lang=en&limit=1"

    private fun f(v: Double) = String.format(Locale.ROOT, "%.5f", v)

    fun parse(json: String): List<Place> {
        val features = JSONObject(json).optJSONArray("features") ?: return emptyList()
        return (0 until features.length()).mapNotNull { i ->
            val f = features.getJSONObject(i)
            val c = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return@mapNotNull null
            if (c.length() < 2) return@mapNotNull null
            val p = f.optJSONObject("properties") ?: return@mapNotNull null
            val name = p.optString("name").ifBlank { p.optString("street") }
            if (name.isBlank()) return@mapNotNull null
            val detail = listOf("street", "locality", "district", "city", "county", "state")
                .map { p.optString(it) }.filter { it.isNotBlank() && it != name }.distinct().joinToString(", ")
            Place(name, detail, lat = c.getDouble(1), lon = c.getDouble(0))
        }
    }

    /**
     * A dropped pin: the reverse-geocoded address names it, but its position stays where the driver put the pin
     * (the address point can be some way off). Without an address it is called a dropped pin, with its coordinates.
     */
    fun pin(lat: Double, lon: Double, reverseJson: String?): Place {
        val found = reverseJson?.let { runCatching { parse(it) }.getOrNull() }?.firstOrNull()
        val coords = String.format(Locale.ROOT, "%.5f, %.5f", lat, lon)
        return if (found == null) Place("Dropped pin", coords, lat, lon)
        else Place(found.name, listOf(found.detail, coords).filter { it.isNotBlank() }.joinToString(" · "), lat, lon)
    }

    // ---- recent searches and saved places, kept on the phone only ----

    const val MAX_RECENT = 8

    fun same(a: Place, b: Place) = a.name == b.name && Math.abs(a.lat - b.lat) < 1e-5 && Math.abs(a.lon - b.lon) < 1e-5

    /** [place] first, without duplicates, at most [max]. */
    fun remember(list: List<Place>, place: Place, max: Int = MAX_RECENT): List<Place> =
        (listOf(place) + list.filterNot { same(it, place) }).take(max)

    fun toJson(list: List<Place>): String = JSONArray().apply {
        list.forEach { put(JSONObject().put("name", it.name).put("detail", it.detail).put("lat", it.lat).put("lon", it.lon)) }
    }.toString()

    fun fromJson(json: String?): List<Place> {
        if (json.isNullOrBlank()) return emptyList()
        val a = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            if (!o.has("lat") || !o.has("lon")) return@mapNotNull null
            Place(o.optString("name"), o.optString("detail"), o.getDouble("lat"), o.getDouble("lon"))
        }
    }
}
