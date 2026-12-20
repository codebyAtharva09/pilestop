package org.kohra.ui

import android.graphics.RectF
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.kohra.geo.MapStyle
import org.kohra.geo.RoadAhead
import org.kohra.geo.RoadSnap
import org.kohra.net.FogAhead
import org.kohra.weather.HazardGuidance
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiLineString
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource

/**
 * What the floating controls can do to the map, and what they need to know about it. Map settings live here so
 * that the layers sheet, the 2D/3D button and the compass all act on the same map.
 */
class MapController {
    var satellite by mutableStateOf(false)
    var threeD by mutableStateOf(false)
    var corridors by mutableStateOf(true)
    /** The labelled weather points (forecast and airport report); there are no fog areas to draw. */
    var fogPoints by mutableStateOf(true)
    /** Following the driver; any drag, pinch or rotate stops it until "recenter". */
    var follow by mutableStateOf(true)
    /** The map's current bearing, for the compass. */
    var bearing by mutableDoubleStateOf(0.0)
        internal set
    internal var map: MapLibreMap? = null
    internal var recentre by mutableStateOf(false)

    /** The middle of the map: where "nearby" looks when the driver's own position is not known. */
    fun centre(): RoadAhead.Point? = map?.cameraPosition?.target?.let { RoadAhead.Point(it.latitude, it.longitude) }

    fun northUp() { map?.easeCamera(CameraUpdateFactory.bearingTo(0.0), 500) }

    fun toggle3d() {
        threeD = !threeD
        // while following, the next fix applies the tilt too; ease now so the switch shows at once either way
        map?.easeCamera(CameraUpdateFactory.tiltTo(if (threeD) UiRules.EXPLORE_PITCH else 0.0), 600)
    }

    fun recenter() { follow = true; recentre = true }

    fun show(p: RoadAhead.Point, zoom: Double = 16.2) {   // past 15.4, where the 3D blocks are fully shown
        follow = false
        map?.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(p.lat, p.lon), zoom), 800)
    }

    /** Frame [points] with room for the floating controls (pixels: left, top, right, bottom). */
    fun fit(points: List<RoadAhead.Point>, left: Int, top: Int, right: Int, bottom: Int) {
        val m = map ?: return
        if (points.isEmpty()) return
        follow = false
        if (points.size == 1) { show(points[0], 14.0); return }
        val bounds = LatLngBounds.Builder().includes(points.map { LatLng(it.lat, it.lon) }).build()
        // an overview is top-down and north-up (a tilted fit leaves part of the route off screen)
        m.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(m.cameraPosition).tilt(0.0).bearing(0.0).padding(0.0, 0.0, 0.0, 0.0).build()))
        m.easeCamera(CameraUpdateFactory.newLatLngBounds(bounds, left, top, right, bottom), 800)
    }
}

/**
 * The full-screen map: "Kohra night" (dark vector) or satellite, with the supported corridors (switchable), route
 * choices while planning, place pins, the vehicle with its GPS circle and, after a CONFIRMED warning, the stretch
 * up to the approximate place of the stopped vehicles (always shown: it cannot be switched off).
 *
 * The camera follows by itself while driving, so nothing needs a touch: tilted, turned to a smoothed heading, the
 * vehicle low on the screen and zoomed out enough to keep a confirmed hazard in view. When parked it follows flat
 * or in 3D as chosen. Pinch, pan and rotate work as usual and stop following. Taps (only passed on while
 * [tapsEnabled], i.e. parked) pick a route choice when one is under the finger, otherwise drop a pin.
 */
@Composable
fun MapPane(
    controller: MapController,
    position: RoadAhead.Point?,
    ahead: RoadAhead.Ahead?,
    speedKmh: Float,
    accuracyM: Float?,
    headingDeg: Float?,
    remainingM: Int?,
    limitedDetail: Boolean = false,
    routeLines: List<List<RoadAhead.Point>>,
    selectedRoute: Int,
    routeLabels: List<Triple<RoadAhead.Point, String, Boolean>>,
    pins: List<Pair<RoadAhead.Point, String>>,
    tapsEnabled: Boolean,
    onTap: (Double, Double) -> Unit,
    onRouteTap: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** How far the credit stands off the bottom edge: above the peeking sheet and the system navigation bar. */
    creditLift: androidx.compose.ui.unit.Dp = 0.dp,
    creditCompact: Boolean = false,
    /** GeoJSON of the weather points (forecast and airport), from org.kohra.weather.WeatherMap. */
    weather: String = MapStyle.EMPTY,
    /** Road stretches with fog ahead, drawn in yellow (see FogAhead.yellowGeoJson). */
    fogAhead: String = MapStyle.EMPTY,
    /** The foggy stretches counted from the phone, to be drawn on the road itself (see FogAhead.stretchesFrom); [fogAhead] is the straight fallback. */
    fogStretches: List<FogAhead.Stretch> = emptyList(),
    /** A new fog alert: when its key changes, the map zooms out for 5 s to show the phone and [overviewTo] (the far end of the fog). */
    overviewKey: Long = 0L,
    overviewTo: RoadAhead.Point? = null,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var centred by remember { mutableStateOf(false) }
    var driving by remember { mutableStateOf(false) }
    var bearing by remember { mutableStateOf<Double?>(null) }
    // the roads the map has drawn around the phone, and where the phone is on them; the wide fog view holds the camera for a few seconds
    var lastRoads by remember { mutableStateOf<List<List<HazardGuidance.Point>>>(emptyList()) }
    var lastSnap by remember { mutableStateOf<RoadSnap.Snap?>(null) }
    // the road the vehicle was last matched to, 800 m of it ahead: when the map's road lines have a gap, the vehicle is kept on this one
    var lastGoodPath by remember { mutableStateOf<List<HazardGuidance.Point>>(emptyList()) }
    var lastGoodBearing by remember { mutableStateOf<Double?>(null) }
    // which of the road lines are highways (motorway / primary layers of the map), and the steadied answer for the phone's road
    var lastHighway by remember { mutableStateOf(BooleanArray(0)) }
    var lastMain by remember { mutableStateOf(BooleanArray(0)) }   // the main carriageways only (no slip roads, no cross streets): paths for the yellow follow these
    var hwStreak by remember { mutableIntStateOf(0) }
    var hwCandidate by remember { mutableStateOf<Boolean?>(null) }
    var holdUntil by remember { mutableLongStateOf(0L) }
    var roadsAt by remember { mutableLongStateOf(0L) }
    val anim = remember { MapAnim() }
    var idleTick by remember { mutableIntStateOf(0) }
    var yellowOnRoad by remember { mutableStateOf<String?>(null) }
    var yellowOnRoadAt by remember { mutableLongStateOf(0L) }
    // the road under the fog, drawn once and then only ever extended: the yellow is cut from it, so it stays where it was first put
    var fogPath by remember { mutableStateOf<List<HazardGuidance.Point>>(emptyList()) }
    // the stop point of a hazard, put on the road once and then kept (keyed by the place the alert named)
    var dotKey by remember { mutableStateOf<String?>(null) }
    var dotPoint by remember { mutableStateOf<HazardGuidance.Point?>(null) }
    val stretchesNow by rememberUpdatedState(fogStretches)
    val straightNow by rememberUpdatedState(fogAhead)
    val taps by rememberUpdatedState(tapsEnabled)
    val tap by rememberUpdatedState(onTap)
    val routeTap by rememberUpdatedState(onRouteTap)

    val view = remember {
        MapLibre.getInstance(context)
        // texture mode so that the full-screen warning and the sheets draw on top of the map
        MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true)).apply { onCreate(null) }
    }

    DisposableEffect(owner, view) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> {}
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            controller.map = null
            view.onDestroy()
        }
    }

    LaunchedEffect(view) {
        view.getMapAsync { m ->
            // the two supported corridors are south of Delhi: start there rather than on all of India
            m.cameraPosition = CameraPosition.Builder().target(LatLng(28.15, 77.25)).zoom(8.2).build()
            m.uiSettings.isCompassEnabled = false            // our own compass, placed with the other controls
            m.uiSettings.isAttributionEnabled = false        // credited by our own label below
            m.uiSettings.isLogoEnabled = false
            m.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) controller.follow = false
            }
            m.addOnCameraMoveListener { controller.bearing = m.cameraPosition.bearing }
            m.addOnCameraIdleListener { idleTick++ }   // new tiles are in: the road under the fog may now be known
            val onClick = { ll: LatLng ->
                if (taps) {
                    val pt = m.projection.toScreenLocation(ll)
                    val box = RectF(pt.x - 24f, pt.y - 24f, pt.x + 24f, pt.y + 24f)
                    val hit = m.queryRenderedFeatures(box, MapStyle.ROUTE_TAP_LAYERS).firstOrNull()
                        ?.getNumberProperty("i")?.toInt()
                    if (hit != null) routeTap(hit) else tap(ll.latitude, ll.longitude)
                }
                true
            }
            m.addOnMapClickListener { onClick(it) }
            m.addOnMapLongClickListener { onClick(it) }
            controller.map = m
            map = m
        }
    }

    // the style: loaded once, and again only when the base map or the appearance is switched. Every overlay below is
    // keyed on `style`, so it is drawn again on the new one (vehicle, route choices, pins, hazard path); the camera
    // belongs to the map, not to the style, so it stays where it is
    val dark = isDarkTheme
    LaunchedEffect(map, controller.satellite, dark) {
        val m = map ?: return@LaunchedEffect
        style = null
        val base = context.assets.open(MapStyle.baseAsset(dark, nav = false)).bufferedReader().use { it.readText() }
        m.setStyle(Style.Builder().fromJson(MapStyle.json(controller.satellite, base, dark))) { s ->
            MapIcons.addTo(s, context, dark || controller.satellite)
            val corridors = (context.assets.list("corridors") ?: emptyArray())
                .filter { it.endsWith(".geojson") && !it.endsWith(".exclusions.geojson") }
                .map { context.assets.open("corridors/$it").bufferedReader().readText() }
            // one source holds both corridors' lines
            val features = corridors.flatMap { text ->
                val a = org.json.JSONObject(text).getJSONArray("features")
                (0 until a.length()).map { a.getJSONObject(it) }
            }
            val all = org.json.JSONObject().put("type", "FeatureCollection").put("features", org.json.JSONArray(features))
            s.getSourceAs<GeoJsonSource>(MapStyle.SRC_ROADS)?.setGeoJson(all.toString())
            style = s
        }
    }

    LaunchedEffect(style, weather) { style?.getSourceAs<GeoJsonSource>(MapStyle.SRC_WEATHER)?.setGeoJson(weather) }
    // the yellow follows the road: each foggy stretch is cut out of the road ahead of the phone, bends and all. Where no road is known under the
    // phone, the straight line is drawn instead (better a rough warning than none); where the known road stops short of a stretch, that part waits
    // (worked out off the main thread, and dropped when a newer fix arrives: a city view holds thousands of road lines)
    LaunchedEffect(style, fogStretches, straightNow, lastSnap, lastRoads, position) {
        val src = style?.getSourceAs<GeoJsonSource>(MapStyle.SRC_FOG_AHEAD) ?: return@LaunchedEffect
        val st = fogStretches; val snap = lastSnap; val roads = lastRoads; val straight = straightNow
        val me = position?.let { HazardGuidance.Point(it.lat, it.lon) }
        val json = when {
            st.isEmpty() -> { fogPath = emptyList(); yellowOnRoad = null; MapStyle.EMPTY }
            else -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val need = st.maxOf { it.toM }.coerceAtLeast(0) + 100.0
                var path = fogPath
                // is the phone still on the road drawn before? Judged by where the phone is ON THE ROAD (the matched point, a few metres) with a tight
                // margin, so a path that took another branch at a junction is dropped as soon as the phone is not on it; only with no road match
                // (a gap in the map's road lines) the raw fix is used, with a wider margin because a GPS fix wanders
                val probe = snap?.point ?: me
                val margin = if (snap != null) 20.0 else 60.0
                var on = if (path.size >= 2 && probe != null) RoadSnap.project(path, probe)?.takeIf { it.offsetM <= margin } else null
                if (on == null && snap != null) {
                    // a new road (first fog, or the driver turned off the old one): start from the road under the phone
                    val (pr, ps) = mainOnly(roads, lastMain, snap)
                    path = RoadSnap.trimToCorridor(RoadSnap.pathAhead(pr, ps, need, maxTurnDeg = 70.0, straightDeg = if (pr !== roads) Double.MAX_VALUE else HIGHWAY_TURN_DEG), ps.bearingDeg, 75.0, 60.0, 75.0); on = RoadSnap.project(path, snap.point)
                } else if (on != null && snap != null && RoadSnap.length(path) - on.alongM < need) {
                    // the known road now reaches further than the drawn one: add only what is beyond it
                    val (pr, ps) = mainOnly(roads, lastMain, snap)
                    path = RoadSnap.extend(path, RoadSnap.trimToCorridor(RoadSnap.pathAhead(pr, ps, need, maxTurnDeg = 70.0, straightDeg = if (pr !== roads) Double.MAX_VALUE else HIGHWAY_TURN_DEG), ps.bearingDeg, 75.0, 60.0, 75.0)); on = RoadSnap.project(path, probe!!)
                }
                if (on == null || path.size < 2) {
                    // no road known at all: the straight line, only while no road has ever been drawn; a drawn one is never replaced by a guess
                    fogPath = emptyList()
                    return@withContext yellowOnRoad ?: straight
                }
                fogPath = path
                val total = RoadSnap.length(path)
                val ahead = RoadSnap.slice(path, on.alongM, total)
                val back = RoadSnap.slice(path, 0.0, on.alongM).reversed()
                FogAhead.yellowOnRoadGeoJson(st, ahead, back).also { yellowOnRoad = it; yellowOnRoadAt = System.currentTimeMillis() }
            }
        }
        src.setGeoJson(json)
    }
    LaunchedEffect(idleTick) {
        val m = map ?: return@LaunchedEffect
        val p = position ?: return@LaunchedEffect
        if (stretchesNow.isEmpty()) return@LaunchedEffect
        val roads = queryRoads(m, view)
        lastSnap = RoadSnap.snapSticky(roads, HazardGuidance.Point(p.lat, p.lon), headingDeg?.toDouble(), lastGoodPath, lastGoodBearing)?.takeIf { it.road >= 0 }
        lastRoads = roads   // the yellow is worked out again from these
        lastHighway = highwayFlags(m, view, roads, HIGHWAY_LAYERS)
        lastMain = highwayFlags(m, view, roads, MAIN_LAYERS)
    }
    // driving, the map goes back to following the vehicle 8 s after a touch moved it: a driver must not be left looking at an empty map
    val movingFast = speedKmh >= 10f
    LaunchedEffect(controller.follow, movingFast) {
        if (!controller.follow && movingFast) { kotlinx.coroutines.delay(8_000); if (!controller.follow) controller.recenter() }
    }
    // a new fog alert: the map zooms out for about 5 s, showing the phone low on the screen and the fog ahead of it, then follows the phone again
    LaunchedEffect(overviewKey) {
        if (overviewKey == 0L) return@LaunchedEffect
        val m = map ?: return@LaunchedEffect
        val p = position ?: return@LaunchedEffect
        val to = overviewTo ?: return@LaunchedEffect
        if (!controller.follow || !centred) return@LaunchedEffect
        val bounds = LatLngBounds.Builder().include(LatLng(p.lat, p.lon)).include(LatLng(to.lat, to.lon)).build()
        val cp = m.getCameraForLatLngBounds(bounds, intArrayOf(120, 420, 120, 560), bearing ?: m.cameraPosition.bearing, 0.0) ?: return@LaunchedEffect
        holdUntil = System.currentTimeMillis() + 5_200
        m.easeCamera(CameraUpdateFactory.newCameraPosition(
            CameraPosition.Builder(cp).zoom(cp.zoom.coerceIn(8.5, 15.0)).padding(0.0, 0.0, 0.0, 0.0).build()), 900)
        kotlinx.coroutines.delay(5_000)
        holdUntil = 0L
        controller.recentre = true   // back to the normal view on the driver's position
    }
    LaunchedEffect(style, controller.fogPoints) {
        listOf("wx-halo", "wx-point", "wx-label").forEach {
            style?.getLayer(it)?.setProperties(PropertyFactory.visibility(if (controller.fogPoints) Property.VISIBLE else Property.NONE))
        }
    }
    LaunchedEffect(style, controller.corridors) {
        style?.getLayer("roads")?.setProperties(PropertyFactory.visibility(if (controller.corridors) Property.VISIBLE else Property.NONE))
    }

    // each fix: where the dot and the camera are heading. They are not jumped there: the frame loop below glides them, one step per screen
    // frame, so the dot and the map move smoothly (60 per second on this tablet) rather than once a second
    LaunchedEffect(style, position, controller.follow, controller.recentre, controller.threeD) {
        val s = style ?: return@LaunchedEffect
        val p = position ?: run {
            anim.has = false
            s.getSourceAs<GeoJsonSource>(MapStyle.SRC_ME)?.setGeoJson(MapStyle.EMPTY)
            s.getSourceAs<GeoJsonSource>(MapStyle.SRC_ACCURACY)?.setGeoJson(MapStyle.EMPTY)
            return@LaunchedEffect
        }
        val reliable = UiRules.headingReliable(headingDeg, speedKmh, accuracyM)
        // the dot stays on the road: put on the nearest road that runs the way it is heading. The road lines are read from the map at most every
        // 2 s (reading them is the costly part); between those the last ones are used
        val raw = HazardGuidance.Point(p.lat, p.lon)
        val nowMs = System.currentTimeMillis()
        if (nowMs - roadsAt > 2_000 || lastRoads.isEmpty()) {
            lastRoads = map?.let { queryRoads(it, view) } ?: emptyList(); roadsAt = nowMs
            lastHighway = map?.let { highwayFlags(it, view, lastRoads, HIGHWAY_LAYERS) } ?: BooleanArray(0)
            lastMain = map?.let { highwayFlags(it, view, lastRoads, MAIN_LAYERS) } ?: BooleanArray(0)
        }
        val snap = if (headingDeg != null) RoadSnap.snapSticky(lastRoads, raw, headingDeg.toDouble(), lastGoodPath, lastGoodBearing) else null
        // only a match with a road of its own feeds the yellow and the red dot; the kept-on-the-road kind is for drawing the vehicle
        lastSnap = snap?.takeIf { it.road >= 0 }
        if (snap != null && snap.road >= 0) { lastGoodPath = mainOnly(lastRoads, lastMain, snap).let { (pr, ps) -> RoadSnap.pathAhead(pr, ps, 3_000.0, maxTurnDeg = 70.0, straightDeg = if (pr !== lastRoads) Double.MAX_VALUE else HIGHWAY_TURN_DEG) }; lastGoodBearing = snap.bearingDeg; org.kohra.FogDriveState.roadAhead = lastGoodPath }
        // highway or not: from the road the phone is matched to; a change is believed only after 3 fixes in a row (a junction must not flip it)
        val hwNow = if (snap != null && snap.road >= 0 && snap.road < lastHighway.size) lastHighway[snap.road] else null
        if (hwNow != null) {
            if (hwNow == hwCandidate) hwStreak++ else { hwCandidate = hwNow; hwStreak = 1 }
            if (hwStreak >= 3 || org.kohra.FogDriveState.onHighway.value == null) { if (org.kohra.FogDriveState.onHighway.value != hwNow) org.kohra.FogDriveState.setOnHighway(hwNow) else org.kohra.FogDriveState.onHighwayAtMs = System.currentTimeMillis() }
        }
        val shown = if (reliable && snap != null) snap.point else raw
        if (reliable) bearing = UiRules.smoothBearing(bearing, snap?.bearingDeg ?: headingDeg!!.toDouble())
        s.getSourceAs<GeoJsonSource>(MapStyle.SRC_ACCURACY)?.setGeoJson(
            accuracyM?.let { MapStyle.accuracy(p.lat, p.lon, it) } ?: MapStyle.EMPTY,
        )
        // the glide from where the dot is now to the new place, over about the time between fixes
        val tNow = System.nanoTime() / 1_000_000
        if (!anim.has) { anim.curLat = shown.lat; anim.curLon = shown.lon }
        anim.fromLat = anim.curLat; anim.fromLon = anim.curLon
        anim.toLat = shown.lat; anim.toLon = shown.lon
        anim.durMs = if (anim.t0 == 0L) 1_000L else (tNow - anim.t0).coerceIn(400L, 1_500L)
        anim.t0 = tNow
        anim.has = true

        val m = map ?: return@LaunchedEffect
        if (!controller.follow) { anim.goal = false; return@LaunchedEffect }
        driving = UiRules.drivingView(driving, speedKmh)
        val now = m.cameraPosition
        if (driving) {
            anim.full = true
            anim.zoom = UiRules.immersiveZoom(speedKmh, remainingM, null)   // closer when slow, wider at speed
            anim.tilt = UiRules.drivePitch(speedKmh, null, limitedDetail)   // flatter where the map has little to show
            anim.bearing = bearing ?: now.bearing
            anim.padTop = UiRules.drivingTopPaddingPx(view.height)          // the vehicle sits low: more road ahead
        } else {
            // parked: flat or 3D as chosen, keeping the driver's own zoom and rotation once centred
            anim.full = !centred || controller.recentre
            anim.zoom = if (centred && !controller.recentre) now.zoom else UiRules.OVERVIEW_ZOOM
            anim.tilt = if (controller.threeD) UiRules.EXPLORE_PITCH else 0.0
            anim.bearing = if (centred) now.bearing else 0.0
            anim.padTop = 0.0
        }
        anim.goal = true
        if (!centred) {
            m.cameraPosition = CameraPosition.Builder().target(LatLng(shown.lat, shown.lon)).zoom(anim.zoom).tilt(anim.tilt)
                .bearing(anim.bearing).padding(0.0, anim.padTop, 0.0, 0.0).build()
            centred = true
        }
        controller.recentre = false
    }

    // the frame loop: every screen frame the dot and the camera take one small step towards where the last fix says they should be.
    // Nothing is sent anywhere and nothing is worked out here beyond a few multiplications, so a frame stays well inside 16 ms
    LaunchedEffect(style, map) {
        val m = map ?: return@LaunchedEffect
        val s = style ?: return@LaunchedEffect
        val me = s.getSourceAs<GeoJsonSource>(MapStyle.SRC_ME) ?: return@LaunchedEffect
        var last = 0L
        var shownLat = Double.NaN; var shownLon = Double.NaN
        while (true) {
            val fn = androidx.compose.runtime.withFrameNanos { it }
            val dt = if (last == 0L) 16.0 else ((fn - last) / 1e6).coerceIn(1.0, 100.0)
            last = fn
            if (!anim.has) continue
            val t = ((fn / 1_000_000 - anim.t0).toDouble() / anim.durMs).coerceIn(0.0, 1.0)
            anim.curLat = anim.fromLat + (anim.toLat - anim.fromLat) * t
            anim.curLon = anim.fromLon + (anim.toLon - anim.fromLon) * t
            if (anim.curLat != shownLat || anim.curLon != shownLon) {
                shownLat = anim.curLat; shownLon = anim.curLon
                me.setGeoJson(MapStyle.vehicle(shownLat, shownLon, null))
            }
            if (!anim.goal || !controller.follow) continue
            if (System.currentTimeMillis() < holdUntil) continue   // the wide fog view is on: leave the camera alone
            val cp = m.cameraPosition
            val k = 1.0 - Math.exp(-dt / 240.0)
            val z = if (anim.full) cp.zoom + (anim.zoom - cp.zoom) * k else cp.zoom
            val tl = if (anim.full) cp.tilt + (anim.tilt - cp.tilt) * k else cp.tilt
            val dB = ((anim.bearing - cp.bearing + 540.0) % 360.0) - 180.0
            val b = if (anim.full) cp.bearing + dB * k else cp.bearing
            m.moveCamera(CameraUpdateFactory.newCameraPosition(
                CameraPosition.Builder().target(LatLng(anim.curLat, anim.curLon)).zoom(z).tilt(tl).bearing(b)
                    .padding(0.0, anim.padTop, 0.0, 0.0).build()))
        }
    }

    // a CONFIRMED hazard: the path and the approximate place; nothing for POSSIBLE (ahead is null then)
    // the red dot sits ON the road: the stop point is moved onto the road ahead of the phone (the same road line the yellow uses) when that road
    // is known within 300 m of it, and stays where it was reported otherwise
    LaunchedEffect(style, ahead, lastSnap, lastRoads) {
        val s = style ?: return@LaunchedEffect
        // the dot is put on the road ONCE and then kept: it does not move or blink when the map reloads or the position wobbles
        val key = ahead?.let { "${it.stop.lat},${it.stop.lon}" }
        if (key != dotKey) { dotKey = key; dotPoint = null }
        if (ahead != null && dotPoint == null) {
            val sn = lastSnap
            val stop = HazardGuidance.Point(ahead.stop.lat, ahead.stop.lon)
            if (sn != null && lastRoads.isNotEmpty()) {
                val d = HazardGuidance.haversineM(sn.point, stop)
                dotPoint = RoadSnap.snap(listOf(RoadSnap.pathAhead(lastRoads, sn, d + 500.0, maxTurnDeg = 70.0, straightDeg = HIGHWAY_TURN_DEG)), stop, null, maxOffsetM = 300.0)?.point
                    ?: lastGoodPath.takeIf { it.size >= 2 }?.let { RoadSnap.project(it, stop) }?.takeIf { it.offsetM <= 300.0 }?.point
                    ?: fogPath.takeIf { it.size >= 2 }?.let { RoadSnap.project(it, stop) }?.takeIf { it.offsetM <= 300.0 }?.point
                    // any known road within 80 m of the place: the dot is put on it (a place is never left in a field when a road is next to it)
                    ?: RoadSnap.snap(lastRoads, stop, null, maxOffsetM = 80.0)?.point
            }
        }
        // never hidden: a card that says a vehicle is stopped always has its dot on the map. Until the road under it is known the dot is at the
        // reported place; it moves onto the road once, when the road is known, and stays there
        val shownDot = dotPoint ?: ahead?.let { HazardGuidance.Point(it.stop.lat, it.stop.lon) }
        s.getSourceAs<GeoJsonSource>(MapStyle.SRC_STOP)
            ?.setGeoJson(shownDot?.let { MapStyle.point(it.lat, it.lon) } ?: MapStyle.EMPTY)
        s.getSourceAs<GeoJsonSource>(MapStyle.SRC_AHEAD)
            ?.setGeoJson(ahead?.takeIf { it.path.size >= 2 }?.let { MapStyle.path(it.path) } ?: MapStyle.EMPTY)
    }

    // route choices and pins
    LaunchedEffect(style, routeLines, selectedRoute) {
        val s = style ?: return@LaunchedEffect
        // a long route has tens of thousands of points: build its GeoJSON off the main thread
        val json = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            if (routeLines.isEmpty()) MapStyle.EMPTY else MapStyle.routes(routeLines, selectedRoute)
        }
        s.getSourceAs<GeoJsonSource>(MapStyle.SRC_ROUTES)?.setGeoJson(json)
    }
    LaunchedEffect(style, routeLabels) {
        style?.getSourceAs<GeoJsonSource>(MapStyle.SRC_ROUTE_LABELS)
            ?.setGeoJson(if (routeLabels.isEmpty()) MapStyle.EMPTY else MapStyle.routeLabels(routeLabels))
    }
    LaunchedEffect(style, pins) {
        style?.getSourceAs<GeoJsonSource>(MapStyle.SRC_PINS)?.setGeoJson(if (pins.isEmpty()) MapStyle.EMPTY else MapStyle.pins(pins))
    }

    Box(modifier) {
        AndroidView(factory = { view })
        // MapLibre 11.13.5 draws no sky or atmosphere: in the tilted view a band fades the far distance into the
        // background colour instead, like a horizon haze (drawn over the map, under the controls)
        val haze = if (dark || controller.satellite) Color(0xFF060B10) else Color(0xFFF4F2ED)
        androidx.compose.animation.AnimatedVisibility(
            visible = (driving && controller.follow) || controller.threeD,
            enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut(),
        ) {
            Box(
                Modifier.fillMaxSize().background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        0f to haze.copy(alpha = 0.95f), 0.16f to haze.copy(alpha = 0.6f), 0.30f to haze.copy(alpha = 0f),
                    ),
                ),
            )
        }
        var creditOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
        if (creditCompact) {
            // the sheet is up and the map shows in the strip beside it: the credit shortens to "© OSM" and a tap shows it in full
            Text(
                "© OSM ⓘ",
                Modifier.align(Alignment.BottomEnd).padding(bottom = creditLift).background(KohraColors.CreditBack)
                    .clickable { creditOpen = true }.padding(horizontal = 6.dp, vertical = 4.dp),
                color = KohraColors.CreditText,
                fontSize = 10.sp,
            )
        } else {
            Text(
                MapStyle.credit(controller.satellite),
                Modifier.align(Alignment.BottomEnd).padding(bottom = creditLift).background(KohraColors.CreditBack).padding(horizontal = 6.dp, vertical = 2.dp),
                color = KohraColors.CreditText,
                fontSize = 10.sp,
            )
        }
        if (creditOpen) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { creditOpen = false },
                confirmButton = { androidx.compose.material3.TextButton(onClick = { creditOpen = false }) { Text("Close") } },
                title = { Text("Map credits") },
                text = { Text(MapStyle.credit(controller.satellite)) },
            )
        }
    }
}

/** Where the dot and the camera are gliding to; read and written on the main thread only. */
private class MapAnim {
    var has = false; var goal = false; var full = true
    var fromLat = 0.0; var fromLon = 0.0; var toLat = 0.0; var toLon = 0.0; var curLat = 0.0; var curLon = 0.0
    var t0 = 0L; var durMs = 1_000L
    var zoom = 15.0; var tilt = 0.0; var bearing = 0.0; var padTop = 0.0
}

private val ROAD_LAYERS = arrayOf("road_motorway", "road_motorway_link", "road_primary", "road_secondary", "road_minor", "road_service")

/** The road lines the map has drawn in the current view (nothing is asked of any server): used to keep the vehicle and the fog on the road. */
/** At a line end where several roads meet, the road ahead carries on only through a join that is nearly straight; a lone road is always followed. */
private const val HIGHWAY_TURN_DEG = 40.0

private val HIGHWAY_LAYERS = arrayOf("road_motorway", "road_motorway_link", "road_primary")

private fun roadKey(line: List<HazardGuidance.Point>): String = line.first().let { a -> line.last().let { b -> "%.6f,%.6f,%.6f,%.6f,%d".format(a.lat, a.lon, b.lat, b.lon, line.size) } }

/** For each road line: is it from a highway layer (the same lines are read again from only those layers and matched by their ends). */
private val MAIN_LAYERS = arrayOf("road_motorway", "road_primary")

/**
 * On a main carriageway, the road lines the path is built from are the main carriageways only: slip roads, crossovers, service roads and cross streets
 * are left out, so the yellow cannot wander onto them. Returns the lines and the phone's match among them (or the originals when the phone is not on one).
 */
private fun mainOnly(roads: List<List<HazardGuidance.Point>>, main: BooleanArray, snap: RoadSnap.Snap): Pair<List<List<HazardGuidance.Point>>, RoadSnap.Snap> {
    if (main.size != roads.size || snap.road !in roads.indices || !main[snap.road]) return roads to snap
    val sub = roads.filterIndexed { i, _ -> main[i] }
    val s2 = RoadSnap.snap(sub, snap.point, snap.bearingDeg, maxOffsetM = 20.0, maxTurnDeg = 40.0) ?: return roads to snap
    return sub to s2
}

private fun highwayFlags(m: MapLibreMap, view: MapView, lines: List<List<HazardGuidance.Point>>, layers: Array<String>): BooleanArray {
    if (view.width == 0 || view.height == 0 || lines.isEmpty()) return BooleanArray(lines.size)
    val keys = HashSet<String>()
    for (f in m.queryRenderedFeatures(RectF(0f, 0f, view.width.toFloat(), view.height.toFloat()), *layers)) {
        when (val g = f.geometry()) {
            is LineString -> keys.add(roadKey(g.coordinates().map { HazardGuidance.Point(it.latitude(), it.longitude()) }))
            is MultiLineString -> g.coordinates().forEach { line -> if (line.isNotEmpty()) keys.add(roadKey(line.map { HazardGuidance.Point(it.latitude(), it.longitude()) })) }
            else -> {}
        }
    }
    return BooleanArray(lines.size) { lines[it].size >= 2 && roadKey(lines[it]) in keys }
}

private fun queryRoads(m: MapLibreMap, view: MapView): List<List<HazardGuidance.Point>> {
    if (view.width == 0 || view.height == 0) return emptyList()
    val out = ArrayList<List<HazardGuidance.Point>>()
    for (f in m.queryRenderedFeatures(RectF(0f, 0f, view.width.toFloat(), view.height.toFloat()), *ROAD_LAYERS)) {
        when (val g = f.geometry()) {
            is LineString -> out.add(g.coordinates().map { HazardGuidance.Point(it.latitude(), it.longitude()) })
            is MultiLineString -> g.coordinates().forEach { line -> out.add(line.map { HazardGuidance.Point(it.latitude(), it.longitude()) }) }
            else -> {}
        }
    }
    return out
}
