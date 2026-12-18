package org.kohra.geo

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.cos

/**
 * The map style used by the app (MapLibre style JSON). Two base maps, both free with no key, no account and no
 * card: "Kohra night", the dark vector map built by scripts/make_dark_map.py from OpenFreeMap tiles (the default),
 * or Esri satellite imagery with road and place names. Each needs its on-screen credit.
 *
 * The app's own overlays are added on top of either base, in this order (bottom to top):
 * the supported corridors, route choices while planning (others muted, the picked one blue), the GPS accuracy circle, the hazard path (dark casing, then red), the hazard marker
 * (soft halo, then the marker), place pins and the vehicle indicator (a chevron that turns with the heading, or a dot when the
 * heading is not reliable). Their sources start empty and are filled by the screen. Red is used only for hazards
 * and blue only for the vehicle and the route, so the two never look alike.
 */
object MapStyle {
    const val CREDIT = "Imagery © Esri, Maxar, Earthstar Geographics"
    const val BASE_CREDIT = "© OpenFreeMap © OpenMapTiles Data from OpenStreetMap"

    /** The street map the app shows, bundled into the APK's assets from data/map/. */
    const val BASE_ASSET = "map/kohra-dark.json"
    const val LIGHT_ASSET = "map/kohra-light.json"

    const val SRC_ROADS = "kohra-roads"
    const val SRC_ACCURACY = "kohra-accuracy"
    const val SRC_AHEAD = "kohra-ahead"
    const val SRC_STOP = "kohra-stop"
    const val SRC_ME = "kohra-me"
    const val SRC_ROUTES = "kohra-routes"
    const val SRC_PINS = "kohra-pins"
    const val SRC_ROUTE_LABELS = "kohra-route-labels"
    const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

    /** Images the screen adds to the style at run time (drawn in code, so no sprite sheet is needed). */
    const val ICON_CHEVRON = "kohra-chevron"
    const val ICON_DOT = "kohra-dot"
    const val ICON_HAZARD = "kohra-hazard"              // red warning sign at the approximate hazard place
    const val ICON_CALLOUT = "kohra-callout"            // dark rounded bubble behind a route time
    const val ICON_CALLOUT_SEL = "kohra-callout-sel"    // blue bubble for the picked route
    const val GLYPHS = "https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf"

    /** Overlay layer ids, bottom to top. */
    val OVERLAY_LAYERS = listOf(
        "roads", "routes-alt-casing", "routes-alt", "route-casing", "route", "accuracy", "route-labels",
        "ahead-casing", "ahead", "stop-halo", "stop", "pins", "me",
    )
    val SOURCES = listOf(SRC_ROADS, SRC_ROUTES, SRC_ACCURACY, SRC_ROUTE_LABELS, SRC_AHEAD, SRC_STOP, SRC_PINS, SRC_ME)

    /** The layer a tap on a route choice hits; its features carry the route's index as "i". */
    const val ROUTE_TAP_LAYERS = "routes-alt"

    // overlay colours (the app theme, ui/Theme.kt)
    const val ROUTE_BLUE = "#2F80ED"
    const val HAZARD_RED = "#FF5C4D"
    const val HAZARD_DEEP = "#B3261E"
    const val CORRIDOR_TEAL = "#4BE0A5"
    const val CASING = "#0A131A"
    const val ROUTE_EDGE = "#0B2A4F"      // the deep-blue outline around the picked route
    const val ROUTE_ALT = "#4F79B0"       // a route choice not picked: muted blue, apart from the grey road edges
    const val PIN_FILL = "#EAF1F5"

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
        for (id in SOURCES) {
            sources.put(id, JSONObject().put("type", "geojson").put("data", JSONObject(EMPTY)))
        }
        // supported corridors: thin and translucent, so the real expressway underneath stays the main line
        layers.put(line("roads", SRC_ROADS, CORRIDOR_TEAL, 2.5, 0.35))
        // route choices while planning: the others muted, the picked one blue on a dark casing, above them
        val alt = JSONArray().put("!=").put(JSONArray().put("get").put("sel")).put(true)
        val sel = JSONArray().put("==").put(JSONArray().put("get").put("sel")).put(true)
        // ribbons widen with zoom (like the roads), so they keep their place on the road in the tilted view
        layers.put(line("routes-alt-casing", SRC_ROUTES, CASING, 0.0, 0.85).put("filter", alt).also { width(it, 6.0, 9.5, 14.0, 21.0) })
        layers.put(line("routes-alt", SRC_ROUTES, ROUTE_ALT, 0.0, 0.95).put("filter", alt).also { width(it, 3.5, 6.0, 9.0, 14.0) })
        layers.put(line("route-casing", SRC_ROUTES, ROUTE_EDGE, 0.0, 1.0).put("filter", sel).also { width(it, 7.0, 11.0, 17.0, 26.0) })
        layers.put(line("route", SRC_ROUTES, ROUTE_BLUE, 0.0, 1.0).put("filter", sel).also { width(it, 4.0, 7.0, 11.0, 18.0) })
        layers.put(accuracyLayer())
        layers.put(calloutLayer())
        layers.put(line("ahead-casing", SRC_AHEAD, CASING, 0.0, 0.9).also { width(it, 7.0, 11.0, 17.0, 26.0) })
        layers.put(line("ahead", SRC_AHEAD, HAZARD_RED, 0.0, 1.0).also { width(it, 4.0, 7.0, 11.0, 18.0) })
        // the hazard place is approximate: a soft red area under a warning sign, never a pin-point dot
        layers.put(circle("stop-halo", SRC_STOP, HAZARD_RED, 34.0, 0.20, 0))
        layers.put(hazardLayer())
        // picked place, dropped pin, stops and a chosen start: light dots ringed in route blue (never red)
        layers.put(
            JSONObject().put("id", "pins").put("type", "circle").put("source", SRC_PINS).put(
                "paint",
                JSONObject().put("circle-color", PIN_FILL)
                    .put("circle-radius", JSONArray().put("match").put(JSONArray().put("get").put("kind")).put("dest").put(10).put(7))
                    .put("circle-stroke-color", ROUTE_BLUE).put("circle-stroke-width", 4)
                    .put("circle-pitch-alignment", "map"),
            ),
        )
        layers.put(vehicleLayer())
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
        return JSONObject().put("version", 8).put("glyphs", GLYPHS).put("sources", sources).put("layers", layers)
    }

    /** Line width by zoom (z8, z12, z15, z17), exponential so it grows like the ground does. */
    private fun width(layer: JSONObject, z8: Double, z12: Double, z15: Double, z17: Double) {
        layer.getJSONObject("paint").put(
            "line-width",
            JSONArray().put("interpolate").put(JSONArray().put("exponential").put(1.5)).put(JSONArray().put("zoom"))
                .put(8).put(z8).put(12).put(z12).put(15).put(z15).put(17).put(z17),
        )
    }

    /** Route times floating over the route choices: the picked one in a blue bubble, the others in dark ones. */
    private fun calloutLayer(): JSONObject {
        val selected = JSONArray().put("==").put(JSONArray().put("get").put("sel")).put(true)
        return JSONObject().put("id", "route-labels").put("type", "symbol").put("source", SRC_ROUTE_LABELS).put(
            "layout",
            JSONObject().put("text-field", JSONArray().put("get").put("label"))
                .put("text-font", JSONArray().put("Noto Sans Bold")).put("text-size", 14)
                .put("icon-image", JSONArray().put("case").put(selected).put(ICON_CALLOUT_SEL).put(ICON_CALLOUT))
                .put("icon-text-fit", "both").put("icon-text-fit-padding", JSONArray().put(6).put(12).put(6).put(12))
                .put("text-allow-overlap", true).put("icon-allow-overlap", true)
                .put("symbol-sort-key", JSONArray().put("case").put(selected).put(1).put(0)),
        ).put("paint", JSONObject().put("text-color", "#FFFFFF"))
    }

    /** The red warning sign; upright on the screen and always drawn, whatever else is there. */
    private fun hazardLayer(): JSONObject =
        JSONObject().put("id", "stop").put("type", "symbol").put("source", SRC_STOP).put(
            "layout",
            JSONObject().put("icon-image", ICON_HAZARD).put("icon-anchor", "bottom")
                .put("icon-allow-overlap", true).put("icon-ignore-placement", true)
                .put("icon-pitch-alignment", "viewport").put("icon-rotation-alignment", "viewport"),
        )

    private fun line(id: String, source: String, colour: String, width: Double, opacity: Double) =
        JSONObject().put("id", id).put("type", "line").put("source", source)
            .put("layout", JSONObject().put("line-cap", "round").put("line-join", "round"))
            .put("paint", JSONObject().put("line-color", colour).put("line-width", width).put("line-opacity", opacity))

    private fun circle(id: String, source: String, colour: String, radius: Double, opacity: Double, stroke: Int) =
        JSONObject().put("id", id).put("type", "circle").put("source", source).put(
            "paint",
            JSONObject().put("circle-color", colour).put("circle-radius", radius).put("circle-opacity", opacity)
                .put("circle-stroke-color", "#ffffff").put("circle-stroke-width", stroke)
                .put("circle-pitch-alignment", "map"),
        )

    /**
     * The GPS uncertainty as a circle on the ground: the feature carries `r22`, its radius in pixels at zoom 22
     * ([accuracyPixelsAtZoom22]); halving per zoom level keeps it the same size in metres at every zoom.
     */
    private fun accuracyLayer(): JSONObject {
        val radius = JSONArray().put("interpolate").put(JSONArray().put("exponential").put(2)).put(JSONArray().put("zoom"))
            .put(0).put(0).put(22).put(JSONArray().put("get").put("r22"))
        return JSONObject().put("id", "accuracy").put("type", "circle").put("source", SRC_ACCURACY).put(
            "paint",
            JSONObject().put("circle-color", ROUTE_BLUE).put("circle-opacity", 0.12).put("circle-radius", radius)
                .put("circle-stroke-color", ROUTE_BLUE).put("circle-stroke-opacity", 0.35).put("circle-stroke-width", 1)
                .put("circle-pitch-alignment", "map"),
        )
    }

    /** The vehicle: the feature's `icon` (chevron or dot) turned by its `bearing`, lying flat on the tilted map. */
    private fun vehicleLayer(): JSONObject =
        JSONObject().put("id", "me").put("type", "symbol").put("source", SRC_ME).put(
            "layout",
            JSONObject().put("icon-image", JSONArray().put("get").put("icon"))
                .put("icon-rotate", JSONArray().put("get").put("bearing"))
                .put("icon-rotation-alignment", "map").put("icon-pitch-alignment", "map")
                .put("icon-allow-overlap", true).put("icon-ignore-placement", true)
                .put("icon-size", 1.0),
        )

    fun point(lat: Double, lon: Double): String = feature("Point", JSONArray().put(lon).put(lat), JSONObject())

    /** The vehicle indicator: a chevron turned to [bearingDeg], or a dot when there is no reliable heading. */
    fun vehicle(lat: Double, lon: Double, bearingDeg: Double?): String = feature(
        "Point", JSONArray().put(lon).put(lat),
        JSONObject().put("icon", if (bearingDeg == null) ICON_DOT else ICON_CHEVRON).put("bearing", bearingDeg ?: 0.0),
    )

    /** The GPS uncertainty circle around [lat],[lon] with radius [accuracyM] metres. */
    fun accuracy(lat: Double, lon: Double, accuracyM: Float): String = feature(
        "Point", JSONArray().put(lon).put(lat), JSONObject().put("r22", accuracyPixelsAtZoom22(lat, accuracyM.toDouble())),
    )

    /**
     * Pixels covered by [metres] at zoom 22 at latitude [lat]: MapLibre draws the world 512 × 2^zoom pixels wide,
     * so one pixel is 40,075,016.686 × cos(lat) / (512 × 2^22) metres there.
     */
    fun accuracyPixelsAtZoom22(lat: Double, metres: Double): Double =
        metres * 512.0 * (1 shl 22) / (40_075_016.686 * cos(Math.toRadians(lat)))

    /** Route choices: each a LineString with its index "i" and "sel" for the picked one (drawn last). */
    fun routes(lines: List<List<RoadAhead.Point>>, selected: Int): String {
        val features = JSONArray()
        val order = lines.indices.sortedBy { if (it == selected) 1 else 0 }
        for (i in order) {
            val coords = JSONArray().apply { lines[i].forEach { put(JSONArray().put(it.lon).put(it.lat)) } }
            features.put(JSONObject(feature("LineString", coords, JSONObject().put("i", i).put("sel", i == selected))))
        }
        return JSONObject().put("type", "FeatureCollection").put("features", features).toString()
    }

    /** Route time callouts: each a point with its "label" text and "sel" for the picked route. */
    fun routeLabels(labels: List<Triple<RoadAhead.Point, String, Boolean>>): String {
        val features = JSONArray()
        labels.forEach { (p, text, sel) ->
            features.put(JSONObject(feature("Point", JSONArray().put(p.lon).put(p.lat), JSONObject().put("label", text).put("sel", sel))))
        }
        return JSONObject().put("type", "FeatureCollection").put("features", features).toString()
    }

    /** Pins, each with a "kind": dest (the place picked or the destination), stop or start. */
    fun pins(points: List<Pair<RoadAhead.Point, String>>): String {
        val features = JSONArray()
        points.forEach { (p, kind) -> features.put(JSONObject(feature("Point", JSONArray().put(p.lon).put(p.lat), JSONObject().put("kind", kind)))) }
        return JSONObject().put("type", "FeatureCollection").put("features", features).toString()
    }

    fun path(points: List<RoadAhead.Point>): String =
        feature("LineString", JSONArray().apply { points.forEach { put(JSONArray().put(it.lon).put(it.lat)) } }, JSONObject())

    private fun feature(type: String, coordinates: JSONArray, properties: JSONObject): String =
        JSONObject().put("type", "Feature").put("properties", properties)
            .put("geometry", JSONObject().put("type", type).put("coordinates", coordinates)).toString()
}
