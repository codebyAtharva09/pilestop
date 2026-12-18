package org.kohra.geo

import org.json.JSONArray
import org.json.JSONObject

/**
 * The map style used by the app (MapLibre style JSON). Two base maps, both free with no key, no account and no
 * card: Esri satellite imagery with road and place names, or the vector street map (data/map/, OpenFreeMap
 * tiles; scripts/make_dark_map.py makes the light and dark styles). Each needs its on-screen credit. The overlay
 * sources start empty and are filled by the screen.
 */
object MapStyle {
    const val CREDIT = "Imagery © Esri, Maxar, Earthstar Geographics. Roads © OpenStreetMap contributors"
    const val BASE_CREDIT = "© OpenFreeMap © OpenMapTiles Data from OpenStreetMap"

    /** The street map the app shows, bundled into the APK's assets from data/map/. Use kohra-dark.json for the dark one. */
    const val BASE_ASSET = "map/kohra-light.json"
    const val SRC_ROADS = "kohra-roads"
    const val SRC_AHEAD = "kohra-ahead"
    const val SRC_STOP = "kohra-stop"
    const val SRC_ME = "kohra-me"
    const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

    private const val ESRI = "https://server.arcgisonline.com/ArcGIS/rest/services"
    private val SATELLITE = mapOf(
        "imagery" to "World_Imagery",
        "labels-roads" to "Reference/World_Transportation",
        "labels-places" to "Reference/World_Boundaries_and_Places",
    )

    fun credit(satellite: Boolean): String = if (satellite) CREDIT else BASE_CREDIT

    /** [base] is the text of the [BASE_ASSET] style; it is the map unless [satellite] is asked for. */
    fun json(satellite: Boolean, base: String): String {
        val style = if (satellite) satelliteBase() else JSONObject(base)
        val sources = style.getJSONObject("sources")
        val layers = style.getJSONArray("layers")
        for (id in listOf(SRC_ROADS, SRC_AHEAD, SRC_STOP, SRC_ME)) {
            sources.put(id, JSONObject().put("type", "geojson").put("data", JSONObject(EMPTY)))
        }
        layers.put(line("roads", SRC_ROADS, "#00897b", 4.0))
        layers.put(line("ahead", SRC_AHEAD, "#ff6b5e", 9.0))
        layers.put(circle("stop", SRC_STOP, "#ff3b30", 14.0))
        layers.put(circle("me", SRC_ME, "#2f80ed", 10.0))
        return style.toString()
    }

    private fun satelliteBase(): JSONObject {
        val sources = JSONObject()
        val layers = JSONArray()
        for ((id, service) in SATELLITE) {
            sources.put(
                id,
                JSONObject().put("type", "raster").put("tileSize", 256).put("maxzoom", 18).put("attribution", CREDIT)
                    .put("tiles", JSONArray().put("$ESRI/$service/MapServer/tile/{z}/{y}/{x}")),
            )
            layers.put(JSONObject().put("id", id).put("type", "raster").put("source", id))
        }
        return JSONObject().put("version", 8).put("sources", sources).put("layers", layers)
    }

    private fun line(id: String, source: String, colour: String, width: Double) =
        JSONObject().put("id", id).put("type", "line").put("source", source)
            .put("paint", JSONObject().put("line-color", colour).put("line-width", width))

    private fun circle(id: String, source: String, colour: String, radius: Double) =
        JSONObject().put("id", id).put("type", "circle").put("source", source).put(
            "paint",
            JSONObject().put("circle-color", colour).put("circle-radius", radius)
                .put("circle-stroke-color", "#ffffff").put("circle-stroke-width", 3),
        )

    fun point(lat: Double, lon: Double): String = feature("Point", JSONArray().put(lon).put(lat))

    fun path(points: List<RoadAhead.Point>): String =
        feature("LineString", JSONArray().apply { points.forEach { put(JSONArray().put(it.lon).put(it.lat)) } })

    private fun feature(type: String, coordinates: JSONArray): String =
        JSONObject().put("type", "Feature").put("properties", JSONObject())
            .put("geometry", JSONObject().put("type", type).put("coordinates", coordinates)).toString()
}
