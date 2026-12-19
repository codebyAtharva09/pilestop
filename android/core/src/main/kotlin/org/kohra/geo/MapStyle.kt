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

    /** The same map with fewer labels for active navigation (the turn card and the route carry the road names). */
    const val NAV_ASSET = "map/kohra-nav.json"
    const val LIGHT_ASSET = "map/kohra-light.json"

    /** The premium light theme's street map and its navigation twin (scripts/make_dark_map.py, Phase 2.8). */
    const val DAY_ASSET = "map/kohra-day.json"
    const val DAY_NAV_ASSET = "map/kohra-day-nav.json"

    /** The street map for the app's current appearance; [nav] is the one with fewer labels for active navigation. */
    fun baseAsset(dark: Boolean, nav: Boolean): String = when {
        dark -> if (nav) NAV_ASSET else BASE_ASSET
        else -> if (nav) DAY_NAV_ASSET else DAY_ASSET
    }

    const val SRC_ROADS = "kohra-roads"
    const val SRC_ACCURACY = "kohra-accuracy"
    const val SRC_AHEAD = "kohra-ahead"
    const val SRC_STOP = "kohra-stop"
    const val SRC_ME = "kohra-me"
    const val SRC_ROUTES = "kohra-routes"
    const val SRC_PINS = "kohra-pins"
    const val SRC_ROUTE_LABELS = "kohra-route-labels"
    const val SRC_WEATHER = "kohra-weather"
    const val SRC_FOG_AHEAD = "kohra-fog-ahead"
    /** The yellow of road stretches with fog ahead: light theme and dark theme (the project owner's colours). */
    const val FOG_YELLOW_LIGHT = "#F5B942"
    const val FOG_YELLOW_DARK = "#FFC857"
    const val EMPTY = """{"type":"FeatureCollection","features":[]}"""

    /** Images the screen adds to the style at run time (drawn in code, so no sprite sheet is needed). */
    const val ICON_CHEVRON = "kohra-chevron"
    const val ICON_DOT = "kohra-dot"
    const val ICON_HAZARD = "kohra-hazard"              // red warning sign at the approximate hazard place
    const val ICON_PIN = "kohra-pin-"                  // + a PIN_* kind
    const val ICON_CALLOUT = "kohra-callout"            // dark rounded bubble behind a route time
    const val ICON_CALLOUT_SEL = "kohra-callout-sel"    // blue bubble for the picked route
    const val GLYPHS = "https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf"

    /** What a pin stands for; each has its own image, so places are told apart by their symbol. */
    const val PIN_DEST = "dest"          // the place picked or the destination
    const val PIN_START = "start"        // a chosen start
    const val PIN_STOP = "stop"          // a stop on the way
    const val PIN_FUEL = "fuel"
    const val PIN_HOSPITAL = "hospital"
    const val PIN_REST = "rest"
    const val PIN_FOOD = "food"
    /** The kinds drawn as teardrop pins with a symbol (start and stop are small marks on the point itself). */
    val PIN_KINDS = listOf(PIN_DEST, PIN_FUEL, PIN_HOSPITAL, PIN_REST, PIN_FOOD)

    /** Overlay layer ids, bottom to top. */
    val OVERLAY_LAYERS = listOf(
        "roads", "routes-alt-casing", "routes-alt", "route-casing", "route", "fog-ahead-band", "fog-ahead-casing", "fog-ahead", "accuracy", "route-labels",
        "ahead-casing", "ahead", "stop-halo", "stop", "pins", "me",
    )
    val SOURCES = listOf(SRC_WEATHER, SRC_FOG_AHEAD, SRC_ROADS, SRC_ROUTES, SRC_ACCURACY, SRC_ROUTE_LABELS, SRC_AHEAD, SRC_STOP, SRC_PINS, SRC_ME)

    /** The layer a tap on a route choice hits; its features carry the route's index as "i". */
    const val ROUTE_TAP_LAYERS = "routes-alt"

    // overlay colours (the app theme, ui/Theme.kt)
    const val ROUTE_BLUE = "#438BFF"
    const val HAZARD_RED = "#FF554D"
    const val HAZARD_DEEP = "#B3261E"
    const val CORRIDOR_TEAL = "#4BE0A5"
    const val CASING = "#0B111A"
    const val HAZARD_CASING = "#0B111A"   // the dark outline of the red hazard path, on either map
    const val ROUTE_EDGE = "#0D2F66"      // the deep-blue outline around the picked route
    const val ROUTE_ALT = "#5F7BA3"       // a route choice not picked: muted blue, apart from the grey road edges
    // the same roles on the light map: a stronger blue against white asphalt, a white casing on the choices not picked
    const val ROUTE_BLUE_DAY = "#2B6EF2"
    const val ROUTE_EDGE_DAY = "#123E94"
    const val ROUTE_ALT_DAY = "#7F9BC8"
    const val CORRIDOR_DAY = "#0A8F63"

    /**
     * The colours of the app's own overlays on one kind of map: the blue route and its casing, the muted route
     * choices, the supported corridors and the callout bubbles. The hazard colours are not here: a warning looks the
     * same whatever the appearance ([HAZARD_RED], [HAZARD_DEEP]).
     */
    data class Overlay(
        val routeBlue: String, val routeEdge: String, val routeAlt: String, val altCasing: String,
        val corridor: String, val calloutText: String, val calloutTextSelected: String, val dark: Boolean,
        /** Weather points: a soft cool halo, a ring, and the label with its halo (silver-blue on dark, slate on light). */
        val wxHalo: String = "#B8C7D9", val wxRing: String = "#D5E0EC", val wxText: String = "#E4ECF4", val wxTextHalo: String = "#0E151D",
    )

    private val NIGHT_OVERLAY = Overlay(ROUTE_BLUE, ROUTE_EDGE, ROUTE_ALT, CASING, CORRIDOR_TEAL, "#FFFFFF", "#FFFFFF", dark = true)
    private val DAY_OVERLAY = Overlay(
        routeBlue = ROUTE_BLUE_DAY, routeEdge = ROUTE_EDGE_DAY, routeAlt = ROUTE_ALT_DAY, altCasing = "#FFFFFF",
        corridor = CORRIDOR_DAY, calloutText = "#1E2832", calloutTextSelected = "#FFFFFF", dark = false,
        wxHalo = "#7F90A3", wxRing = "#4E6176", wxText = "#24323F", wxTextHalo = "#FFFFFF",
    )

    /** The overlay colours for the dark or light appearance. Satellite imagery is dark whichever the appearance: it uses the night set. */
    fun overlay(dark: Boolean): Overlay = if (dark) NIGHT_OVERLAY else DAY_OVERLAY

    private const val ESRI = "https://server.arcgisonline.com/ArcGIS/rest/services"
    // Imagery and road names are Esri rasters. Esri's "World_Boundaries_and_Places" raster is NOT used: it has its own country
    // borders and country labels baked into the pixels (including a "CHINA | INDIA" label in Ladakh), which cannot be made to agree
    // with the Indian-viewpoint boundary. Place names and borders on the satellite view are vector layers from the street map's style.
    private val SATELLITE = mapOf(
        "imagery" to "World_Imagery",
        "labels-roads" to "Reference/World_Transportation",
    )

    /** What the boundaries on the map are, for the credits and the privacy and data disclosure. */
    const val BOUNDARY_NOTE = "Indian territorial outline: Natural Earth (India viewpoint, public domain), generalised, for display only; " +
        "it is not an official Survey of India map. Lines of control: approximate, derived from OpenStreetMap contributors' data (ODbL); " +
        "they are not officially surveyed boundaries. Names of regions do not show who administers them. " +
        "Zoomed in, the lines give way to a wide soft band: a generalised cartographic representation of an approximate location, not a measured or verified margin of error."

    fun credit(satellite: Boolean): String = if (satellite) CREDIT else BASE_CREDIT

    /** [base] is the text of the [BASE_ASSET] style; it is the map unless [satellite] is asked for. */
    fun json(satellite: Boolean, base: String, dark: Boolean = true): String {
        val o = overlay(dark || satellite)
        val style = if (satellite) satelliteBase(JSONObject(base)) else JSONObject(base)
        val sources = style.getJSONObject("sources")
        var layers = style.getJSONArray("layers")
        for (id in SOURCES) {
            sources.put(id, JSONObject().put("type", "geojson").put("data", JSONObject(EMPTY)))
        }
        // weather points go under every label of the base map (and under all the overlays below), so they never hide a
        // road name, a route, the vehicle or an incident
        val firstLabel = (0 until layers.length()).firstOrNull { layers.getJSONObject(it).optString("type") == "symbol" } ?: layers.length()
        val withWeather = JSONArray()
        for (i in 0 until firstLabel) withWeather.put(layers.getJSONObject(i))
        weatherLayers(o).forEach { withWeather.put(it) }
        for (i in firstLabel until layers.length()) withWeather.put(layers.getJSONObject(i))
        style.put("layers", withWeather)
        layers = withWeather
        // supported corridors: a dashed line, because the shapes are approximate drawings of the corridors (not the road
        // surface, which the base map draws where its data has it); clear enough to read at driving speed
        layers.put(line("roads", SRC_ROADS, o.corridor, 3.0, 0.75).also {
            it.getJSONObject("paint").put("line-dasharray", JSONArray().put(2).put(1.6))
            it.getJSONObject("layout").put("line-cap", "butt")
        })
        // route choices while planning: the others muted, the picked one blue on a dark casing, above them
        val alt = JSONArray().put("!=").put(JSONArray().put("get").put("sel")).put(true)
        val sel = JSONArray().put("==").put(JSONArray().put("get").put("sel")).put(true)
        // ribbons widen with zoom (like the roads), so they keep their place on the road in the tilted view
        layers.put(line("routes-alt-casing", SRC_ROUTES, o.altCasing, 0.0, 0.85).put("filter", alt).also { width(it, 6.0, 9.5, 14.0, 21.0) })
        layers.put(line("routes-alt", SRC_ROUTES, o.routeAlt, 0.0, 0.95).put("filter", alt).also { width(it, 3.5, 6.0, 9.0, 14.0) })
        layers.put(line("route-casing", SRC_ROUTES, o.routeEdge, 0.0, 1.0).put("filter", sel).also { width(it, 7.0, 11.0, 17.0, 26.0) })
        layers.put(line("route", SRC_ROUTES, o.routeBlue, 0.0, 1.0).put("filter", sel).also { width(it, 4.0, 7.0, 11.0, 18.0) })
        // road stretches with fog ahead, in yellow, above the route and under the vehicle and the hazard
        val fogYellow = if (dark || satellite) FOG_YELLOW_DARK else FOG_YELLOW_LIGHT
        // the fog covers the whole road, every lane of it: a soft band about 44 m wide (both carriageways of a divided highway), and the strong
        // yellow about 20 m wide over the lanes themselves; the widths are in metres, so they keep the road's size at every zoom
        layers.put(line("fog-ahead-band", SRC_FOG_AHEAD, fogYellow, 0.0, 0.32).also { metreWidth(it, 44.0, 6.0) })
        layers.put(line("fog-ahead-casing", SRC_FOG_AHEAD, HAZARD_CASING, 0.0, 0.45).also { metreWidth(it, 23.0, 7.0) })
        layers.put(line("fog-ahead", SRC_FOG_AHEAD, fogYellow, 0.0, 0.92).also { metreWidth(it, 20.0, 5.0) })
        layers.put(accuracyLayer(o.routeBlue))
        layers.put(calloutLayer(o))
        layers.put(line("ahead-casing", SRC_AHEAD, HAZARD_CASING, 0.0, 0.9).also { width(it, 7.0, 11.0, 17.0, 26.0) })
        layers.put(line("ahead", SRC_AHEAD, HAZARD_RED, 0.0, 1.0).also { width(it, 4.0, 7.0, 11.0, 18.0) })
        // the hazard place is approximate: a soft red area under a warning sign, never a pin-point dot
        layers.put(circle("stop-halo", SRC_STOP, HAZARD_RED, 34.0, 0.20, 0))
        layers.put(hazardLayer())
        // places: a pin per kind with its own symbol (fuel, hospital, rest, food, destination), a ring for a chosen
        // start and a dark disc for a stop; light or blue, never red, and not the vehicle's shape
        layers.put(pinsLayer())
        layers.put(vehicleLayer())
        return style.toString()
    }

    private fun satelliteBase(base: JSONObject): JSONObject {
        val sources = JSONObject()
        val layers = JSONArray()
        val baseLayers = base.getJSONArray("layers")
        fun baseLayer(pick: (JSONObject) -> Boolean) = (0 until baseLayers.length()).map { baseLayers.getJSONObject(it) }.filter(pick)
        val imagery = SATELLITE.entries.first()
        fun raster(id: String, service: String) {
            sources.put(
                id,
                JSONObject().put("type", "raster").put("tileSize", 256).put("maxzoom", 18).put("attribution", CREDIT)
                    .put("tiles", JSONArray().put("$ESRI/$service/MapServer/tile/{z}/{y}/{x}")),
            )
            layers.put(JSONObject().put("id", id).put("type", "raster").put("source", id))
        }
        raster(imagery.key, imagery.value)
        // borders: the street map's own boundary and Indian-viewpoint overlay layers, restyled for imagery
        val baseSources = base.getJSONObject("sources")
        for (name in listOf("openmaptiles", "kohra-india")) if (baseSources.has(name)) sources.put(name, JSONObject(baseSources.getJSONObject(name).toString()))
        for (l in baseLayer { it.getString("id").let { id -> id.startsWith("boundary_") || id.startsWith("india_outline") || id.startsWith("india_control_l") && it.getString("type") == "line" } }) {
            layers.put(satelliteLine(JSONObject(l.toString())))
        }
        for ((id, service) in SATELLITE.entries.drop(1).map { it.key to it.value }) raster(id, service)
        // names: the street map's vector place labels (and the line-of-control labels), light on a dark halo
        for (l in baseLayer { it.optString("type") == "symbol" && (it.optString("source-layer") == "place" || it.getString("id").startsWith("india_")) }) {
            val c = JSONObject(l.toString())
            c.getJSONObject("paint").put("text-color", "#F1F5F9").put("text-halo-color", "#0B111A").put("text-halo-width", 2.0)
            layers.put(c)
        }
        return JSONObject().put("version", 8).put("glyphs", GLYPHS).put("sources", sources).put("layers", layers)
    }

    /** Boundary lines on imagery: pale, with the dark casing kept dark, so they read on forest, desert and snow alike. */
    private fun satelliteLine(l: JSONObject): JSONObject {
        val paint = l.getJSONObject("paint")
        val colour = when (l.getString("id")) {
            "india_outline_casing" -> "#000000"
            "india_outline", "india_outline_band" -> "#F4F7FA"
            "boundary_state" -> "#C9D3DE"
            "boundary_country" -> "#E6EDF5"
            else -> "#FFF6D6"   // lines of control
        }
        paint.put("line-color", colour)
        when (l.getString("id")) {
            // country borders: solid and wide enough to read on any terrain; province lines: dashed and fainter
            "boundary_country" -> {
                paint.remove("line-dasharray")
                paint.put("line-opacity", 0.9).put("line-width", JSONArray("[\"interpolate\",[\"linear\"],[\"zoom\"],2,1.4,10,2.6]"))
            }
            "boundary_state" -> paint.put("line-opacity", 0.6).put("line-width", JSONArray("[\"interpolate\",[\"linear\"],[\"zoom\"],4,0.9,10,1.6]"))
            "india_outline" -> paint.put("line-width", JSONArray("[\"interpolate\",[\"linear\"],[\"zoom\"],2,1.4,10,2.6]"))
            // the soft band must still read on bright imagery
            "india_outline_band", "india_control_line_band" ->
                paint.put("line-opacity", JSONArray("[\"interpolate\",[\"linear\"],[\"zoom\"],9,0,10,0.6]"))
        }
        return l
    }

    /**
     * Weather points: a soft halo of fixed screen size (it does not stand for an area), a ring that is heavier where the
     * risk is HIGH and fainter where the data is stale, and a label saying what it is. Airport reports are solid dots.
     */
    private fun weatherLayers(o: Overlay): List<JSONObject> {
        fun flag(name: String) = JSONArray().put("==").put(JSONArray().put("get").put(name)).put(true)
        fun airport() = JSONArray().put("==").put(JSONArray().put("get").put("kind")).put("airport")
        val halo = JSONObject().put("id", "wx-halo").put("type", "circle").put("source", SRC_WEATHER).put(
            "paint",
            JSONObject().put("circle-color", o.wxHalo).put("circle-radius", 24).put("circle-blur", 1.0)
                .put("circle-opacity", JSONArray().put("case").put(flag("stale")).put(0.12).put(0.30))
                .put("circle-pitch-alignment", "viewport"),
        )
        val ring = JSONObject().put("id", "wx-point").put("type", "circle").put("source", SRC_WEATHER).put(
            "paint",
            JSONObject()
                .put("circle-color", JSONArray().put("case").put(airport()).put(o.wxRing).put("rgba(0,0,0,0)"))
                .put("circle-radius", JSONArray().put("case").put(airport()).put(5).put(9))
                .put("circle-stroke-color", o.wxRing)
                .put("circle-stroke-width", JSONArray().put("case").put(flag("high")).put(4).put(2))
                .put("circle-stroke-opacity", JSONArray().put("case").put(flag("stale")).put(0.5).put(1.0))
                .put("circle-pitch-alignment", "viewport"),
        )
        val label = JSONObject().put("id", "wx-label").put("type", "symbol").put("source", SRC_WEATHER).put(
            "layout",
            JSONObject().put("text-field", JSONArray().put("get").put("label")).put("text-font", JSONArray().put("Noto Sans Bold"))
                .put("text-size", 12).put("text-anchor", "top").put("text-offset", JSONArray().put(0).put(1.5))
                .put("text-max-width", 14).put("text-allow-overlap", true)
                .put("text-pitch-alignment", "viewport").put("text-rotation-alignment", "viewport"),
        ).put("paint", JSONObject().put("text-color", o.wxText).put("text-halo-color", o.wxTextHalo).put("text-halo-width", 1.6))
        return listOf(halo, ring, label)
    }

    /** Line width by zoom (z8, z12, z15, z17), exponential so it grows like the ground does. */
    /** A line [metres] wide on the ground (at about 20° N), never thinner than [minPx] pixels. */
    private fun metreWidth(layer: JSONObject, metres: Double, minPx: Double) {
        fun px(z: Int) = maxOf(minPx, metres * 512.0 * (1L shl z) / (40_075_016.686 * 0.94))
        layer.getJSONObject("paint").put(
            "line-width",
            JSONArray().put("interpolate").put(JSONArray().put("exponential").put(2)).put(JSONArray().put("zoom"))
                .put(8).put(px(8)).put(12).put(px(12)).put(14).put(px(14)).put(16).put(px(16)).put(18).put(px(18)),
        )
    }

    private fun width(layer: JSONObject, z8: Double, z12: Double, z15: Double, z17: Double) {
        layer.getJSONObject("paint").put(
            "line-width",
            JSONArray().put("interpolate").put(JSONArray().put("exponential").put(1.5)).put(JSONArray().put("zoom"))
                .put(8).put(z8).put(12).put(z12).put(15).put(z15).put(17).put(z17),
        )
    }

    /** Route times floating over the route choices: the picked one in a blue bubble, the others in dark ones. */
    private fun calloutLayer(o: Overlay): JSONObject {
        val selected = JSONArray().put("==").put(JSONArray().put("get").put("sel")).put(true)
        return JSONObject().put("id", "route-labels").put("type", "symbol").put("source", SRC_ROUTE_LABELS).put(
            "layout",
            JSONObject().put("text-field", JSONArray().put("get").put("label"))
                .put("text-font", JSONArray().put("Noto Sans Bold")).put("text-size", 14)
                .put("icon-image", JSONArray().put("case").put(selected).put(ICON_CALLOUT_SEL).put(ICON_CALLOUT))
                .put("icon-text-fit", "both").put("icon-text-fit-padding", JSONArray().put(6).put(12).put(6).put(12))
                .put("text-allow-overlap", true).put("icon-allow-overlap", true)
                .put("symbol-sort-key", JSONArray().put("case").put(selected).put(1).put(0)),
        ).put("paint", JSONObject().put("text-color", JSONArray().put("case").put(selected).put(o.calloutTextSelected).put(o.calloutText)))
    }

    /** The red warning sign; upright on the screen and always drawn, whatever else is there. */
    private fun hazardLayer(): JSONObject =
        JSONObject().put("id", "stop").put("type", "symbol").put("source", SRC_STOP).put(
            "layout",
            JSONObject().put("icon-image", ICON_HAZARD).put("icon-anchor", "center")
                .put("icon-allow-overlap", true).put("icon-ignore-placement", true)
                .put("icon-pitch-alignment", "viewport").put("icon-rotation-alignment", "viewport"),
        )

    /** Pins upright on the screen, tip on the place (the start and stop marks are centred on it). */
    private fun pinsLayer(): JSONObject {
        val kind = JSONArray().put("get").put("kind")
        val onPoint = JSONArray().put("in").put(kind).put(JSONArray().put("literal").put(JSONArray().put(PIN_START).put(PIN_STOP)))
        return JSONObject().put("id", "pins").put("type", "symbol").put("source", SRC_PINS).put(
            "layout",
            JSONObject().put("icon-image", JSONArray().put("concat").put(ICON_PIN).put(kind))
                .put("icon-anchor", JSONArray().put("case").put(onPoint).put("center").put("bottom"))
                .put("icon-allow-overlap", true).put("icon-ignore-placement", true)
                .put("icon-pitch-alignment", "viewport").put("icon-rotation-alignment", "viewport"),
        )
    }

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
    private fun accuracyLayer(blue: String): JSONObject {
        val radius = JSONArray().put("interpolate").put(JSONArray().put("exponential").put(2)).put(JSONArray().put("zoom"))
            .put(0).put(0).put(22).put(JSONArray().put("get").put("r22"))
        return JSONObject().put("id", "accuracy").put("type", "circle").put("source", SRC_ACCURACY).put(
            "paint",
            JSONObject().put("circle-color", blue).put("circle-opacity", 0.12).put("circle-radius", radius)
                .put("circle-stroke-color", blue).put("circle-stroke-opacity", 0.35).put("circle-stroke-width", 1)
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
        JSONObject().put("icon", ICON_DOT).put("bearing", bearingDeg ?: 0.0),   // always the blue dot; the map turns, so the dot needs no direction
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
