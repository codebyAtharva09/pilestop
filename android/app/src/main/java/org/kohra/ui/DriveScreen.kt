package org.kohra.ui

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberStandardBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.kohra.FogDriveService
import org.kohra.FogDriveState
import org.kohra.Prefs
import org.kohra.geo.LimitedDetail
import org.kohra.geo.MapStyle
import org.kohra.geo.RoadAhead
import org.kohra.nav.Corridors
import org.kohra.nav.FogCoverage
import org.kohra.nav.NavSession
import org.kohra.nav.Place
import org.kohra.nav.Places
import org.kohra.nav.RouteCallouts
import org.kohra.nav.RoutePrefs
import uniffi.ferrostar.Route
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Destination search, place pins and route planning are hidden: the app is about fog alerts, and the search bar was hiding that. The
 * navigation code is kept and untouched (it is simply not reachable); set this to true to bring the search bar and place taps back.
 */
const val DESTINATION_NAVIGATION = false

/** The map states. The full-screen fog warning (Hazard Warning) draws over any of them. */
private enum class Mode { EXPLORE, NEARBY, PLACE, PLAN, NAVIGATE }

/**
 * The app's one main screen, map first: the full-screen map with floating controls and Material 3 bottom sheets.
 *  - Explore: search, nearby categories, place pins, compass / 2D-3D / layers / recenter, and the Fog Drive sheet.
 *  - Route planning: from / stops / to, route choices on the map and in the sheet, preferences, fog coverage.
 *  - Active navigation: [NavPane], full screen.
 *  - Hazard warning: the full-screen alert for 20 s, then the hazard stays on the map and in navigation.
 * Search, route set-up, place details and map settings are offered only when parked ([UiRules.parked]); while
 * moving they are hidden and the map, status and warnings remain. Location is read only while Fog Drive is on.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DriveScreen(ctx: Context, prefs: Prefs, appearance: Appearance = Appearance.DEFAULT, onAppearance: (Appearance) -> Unit = {}) {
    val running by FogDriveState.running.collectAsState()
    val connected by FogDriveState.connected.collectAsState()
    val replay by FogDriveState.replay.collectAsState()
    val speedRaw by FogDriveState.speedKmh.collectAsState()
    val speedKnown by FogDriveState.speedKnown.collectAsState()
    val accRaw by FogDriveState.accM.collectAsState()
    val sosState by FogDriveState.sos.collectAsState()
    val clockStatus by FogDriveState.clock.collectAsState()
    val permissionOn by FogDriveState.permissionGranted.collectAsState()
    val locationOn by FogDriveState.locationEnabled.collectAsState()
    val lastFixAt by FogDriveState.lastFixAtMs.collectAsState()
    val audioStatus by FogDriveState.audio.collectAsState()
    val lastConnected by FogDriveState.lastConnectedMs.collectAsState()
    val offset by FogDriveState.clockOffsetMs.collectAsState()
    val realFog by FogDriveState.corridorFog.collectAsState()
    val areaFog by FogDriveState.areaFog.collectAsState()
    val fogAheadRes by FogDriveState.fogAhead.collectAsState()
    val weatherPreview by FogDriveState.weatherPreview.collectAsState()
    val shown by FogDriveState.alert.collectAsState()
    val message by FogDriveState.message.collectAsState()
    val positionRaw by FogDriveState.position.collectAsState()
    val ahead by FogDriveState.ahead.collectAsState()
    val lastConfirmed by FogDriveState.lastConfirmed.collectAsState()
    val lastPossible by FogDriveState.lastPossible.collectAsState()
    val position = positionRaw.takeIf { running }          // privacy: nothing of the location once Fog Drive is off

    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(500) } }
    // GPS as of now, so a fix that stopped arriving is "lost" within 5 s; the stale speed and accuracy are then not shown (FE-06, FE-07)
    val gpsStatus = remember(now, running, permissionOn, locationOn, lastFixAt, accRaw) { FogDriveState.gpsStatus(now) }
    val gpsLive = org.kohra.reliability.GpsHealth.live(gpsStatus)
    val speed = if (gpsLive && speedKnown) speedRaw else 0f
    val acc = if (gpsLive) accRaw else null
    val speedUsable = gpsLive && speedKnown
    // keep the screen on while Fog Drive runs, so the warning can be seen without a touch (FE-14)
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(running) { view.keepScreenOn = running; onDispose { view.keepScreenOn = false } }

    // parked or moving, steadied over the last few fixes; always parked while Fog Drive is off (no speed then)
    var parked by remember { mutableStateOf(true) }
    var speeds by remember { mutableStateOf<List<Float>>(emptyList()) }
    LaunchedEffect(positionRaw, running) {
        if (!running) { parked = true; speeds = emptyList(); return@LaunchedEffect }
        // a fix with no speed says nothing about moving or parked: it is left out of the steadying
        if (speedUsable) {
            speeds = (speeds + speed).takeLast(UiRules.PARKED_FIXES)
            parked = UiRules.parkedAfter(parked, speeds)
        }
    }
    // a finished replay sets speed to 0 and sends no further fix, so the hysteresis above would never see it stop
    LaunchedEffect(replay, speed, running) {
        if (running && replay && speed == 0f) { speeds = List(UiRules.PARKED_FIXES) { 0f }; parked = true }
    }
    val controller = remember { MapController() }
    var mode by remember { mutableStateOf(Mode.EXPLORE) }
    var search by remember { mutableStateOf<SearchTarget?>(null) }
    var locationOffDialog by remember { mutableStateOf(false) }
    var showLayers by remember { mutableStateOf(false) }
    var recent by remember { mutableStateOf(prefs.recent) }
    var saved by remember { mutableStateOf(prefs.saved) }

    // explore
    var place by remember { mutableStateOf<Place?>(null) }
    var category by remember { mutableStateOf<Places.Category?>(null) }
    var nearby by remember { mutableStateOf<List<Place>>(emptyList()) }
    var nearbyFrom by remember { mutableStateOf<RoadAhead.Point?>(null) }
    var nearbyBusy by remember { mutableStateOf(false) }
    var nearbyError by remember { mutableStateOf<String?>(null) }

    // route planning
    var origin by remember { mutableStateOf<Place?>(null) }        // null = the driver's own position
    var destination by remember { mutableStateOf<Place?>(null) }
    var stops by remember { mutableStateOf<List<Place>>(emptyList()) }
    var routePrefs by remember { mutableStateOf(RoutePrefs()) }
    var routes by remember { mutableStateOf<List<Route>>(emptyList()) }
    var infos by remember { mutableStateOf<List<RouteInfo>>(emptyList()) }
    var selected by remember { mutableIntStateOf(0) }
    var routing by remember { mutableStateOf(false) }
    var routeError by remember { mutableStateOf<String?>(null) }

    // Ferrostar fixes its request options when made: a new session when the preferences change (parked, not navigating)
    val session = remember(routePrefs) { NavSession(ctx, routePrefs) }
    DisposableEffect(session) { onDispose { session.close() } }

    val corridorLines = remember {
        (ctx.assets.list("corridors") ?: emptyArray())
            .filter { it.endsWith(".geojson") && !it.endsWith(".exclusions.geojson") }
            .associate { it.removeSuffix(".geojson") to Corridors.lines(ctx.assets.open("corridors/$it").bufferedReader().use { r -> r.readText() }) }
    }

    // the hazard shown on the map and in navigation, after the full-screen warning (UiRules.mapHazard)
    val hazard = UiRules.mapHazard(lastConfirmed?.shownAtMs, lastPossible?.shownAtMs, now)

    // the fog messages every weather screen reads: the real ones, or (debug builds, asked for) a labelled SYNTHETIC stale pair
    val syntheticFog = remember(weatherPreview) {
        when (weatherPreview) {
            org.kohra.WeatherPreview.STALE -> syntheticStaleFog(System.currentTimeMillis())
            org.kohra.WeatherPreview.HIGH -> syntheticHighFog(System.currentTimeMillis())
            org.kohra.WeatherPreview.LOW -> syntheticLowFog(System.currentTimeMillis())
            else -> emptyMap()      // NONE: pretend nothing has been received; OFF: not used
        }
    }
    val previewing = weatherPreview != org.kohra.WeatherPreview.OFF
    val corridorFog = if (previewing) syntheticFog else realFog
    // a preview stands for a connected app with these messages (or none): the link's own state would say "unavailable" for every preview
    val linkUp = connected || previewing
    val weatherZone = remember { java.time.ZoneId.systemDefault() }
    val here = remember(position, corridorLines) { FogCoverage.at(position, corridorLines) }
    val navRoute = if (mode == Mode.NAVIGATE) infos.getOrNull(selected) else null
    val coverageFog = org.kohra.weather.CoverageFog.resolve(
        on = here.on, routeUsed = navRoute?.coverage?.filter { it.metres >= org.kohra.weather.RouteReadiness.MIN_STRETCH_M }?.map { it.corridorId }.orEmpty(),
        near = here.near + (navRoute?.near ?: emptySet()), hasRoute = navRoute != null, hasPosition = position != null,
        running = running, connected = linkUp, fog = corridorFog, nowMs = now, zone = weatherZone, replay = replay, synthetic = previewing,
        area = if (previewing) null else areaFog,
    )
    // where the weather points go: the backend's own sample point (the middle one) of each corridor file
    val fogAnchors = remember {
        (ctx.assets.list("corridors") ?: emptyArray())
            .filter { it.endsWith(".geojson") && !it.endsWith(".exclusions.geojson") }
            .mapNotNull { f ->
                org.kohra.weather.WeatherMap.samplePoints(ctx.assets.open("corridors/$f").bufferedReader().use { r -> r.readText() })
                    .getOrNull(1)?.let { f.removeSuffix(".geojson") to it }
            }.toMap()
    }
    val weatherJson = remember(corridorFog, now / 30_000) {
        org.kohra.weather.WeatherMap.geoJson(org.kohra.weather.WeatherMap.points(fogAnchors, corridorFog, now, weatherZone))
    }
    // decorative weather graphics only while parked and with no hazard on the screen: the warning comes first
    val decorate = org.kohra.weather.FogWeather.decorationsAllowed(moving = !parked, hazard = hazard)
    // the alert carries a distance RANGE (a bucket), not a position: no countdown, no marker, no single figure (FE-10)
    val hazardText = when {
        hazard != UiRules.MapHazard.CONFIRMED -> null
        else -> lastConfirmed?.alert?.distanceBucketM?.let { org.kohra.reliability.AlertDistance.card(it) } ?: "Stopped vehicles ahead"
    }
    val hazardSynthetic = (if (hazard == UiRules.MapHazard.CONFIRMED) lastConfirmed else lastPossible)?.synthetic == true
    // live guidance: the alert says where the vehicles are stopped, so the distance counts down and a recommended speed comes down with it.
    // It stays for the life of an incident (15 min), not the 2 minutes of the plain card, and goes once the vehicles are behind the driver.
    val visibilityNow = (corridorFog[here.on] ?: areaFog)?.takeIf { now - it.receivedAtMs < 2 * 3_600_000L }?.visibilityM
    // GPS does not always give a heading (a phone moving slowly, or a simulated position): then the direction is worked out from where
    // the phone was 15 m or more ago, so that vehicles already passed are recognised
    var trail by remember { mutableStateOf<org.kohra.weather.HazardGuidance.Point?>(null) }
    var derivedHeading by remember { mutableStateOf<Double?>(null) }
    var trailAtMs by remember { mutableStateOf(0L) }
    var derivedSpeedKmh by remember { mutableStateOf(0f) }
    LaunchedEffect(position) {
        val p = position?.let { org.kohra.weather.HazardGuidance.Point(it.lat, it.lon) } ?: return@LaunchedEffect
        val t = trail
        val at = System.currentTimeMillis()
        if (t == null) { trail = p; trailAtMs = at }
        else if (org.kohra.weather.HazardGuidance.haversineM(t, p) >= 15.0) {
            derivedHeading = org.kohra.weather.HazardGuidance.bearing(t, p)
            if (trailAtMs > 0 && at > trailAtMs) derivedSpeedKmh = (org.kohra.weather.HazardGuidance.haversineM(t, p) / ((at - trailAtMs) / 1000.0) * 3.6).toFloat().coerceAtMost(250f)
            trail = p; trailAtMs = at
        }
    }
    // for the map only (the arrow and the turning view): the speed the phone reports, or when it reports none, the speed worked out from the last
    // positions. The warnings and the recommended speed still use only a speed the phone really reported.
    val mapSpeed = if (speedUsable) speed else if (now - trailAtMs < 6_000) derivedSpeedKmh else 0f
    val guidanceSynthetic = lastConfirmed?.synthetic == true
    // fog on the way ahead: the nearest foggy stretch in the forecast at 5-20 km ahead, its distance counted down from where it was asked
    // fog is for highways only: on a road the map says is not a highway, no fog banner, voice or yellow (unknown counts as a highway, not as a reason to hide)
    val onHighway by FogDriveState.onHighway.collectAsState()
    val fogAheadNow = fogAheadRes?.takeIf { running && onHighway != false && !org.kohra.net.FogAhead.isStale(it, now) }
    val nearestFogAhead = fogAheadNow?.let { r -> org.kohra.net.FogAhead.nearestFog(r)?.let { f -> r to f } }
    val fogAheadGeoJson = remember(fogAheadNow) { fogAheadNow?.let { org.kohra.net.FogAhead.yellowGeoJson(it) } ?: org.kohra.geo.MapStyle.EMPTY }
    // the foggy stretches counted from the phone: drawn on the road by the map, and they say how far the fog is (none left once driven through)
    val fogStretches = if (fogAheadNow != null && position != null) org.kohra.net.FogAhead.stretchesFrom(fogAheadNow, org.kohra.weather.HazardGuidance.Point(position!!.lat, position!!.lon)) else emptyList()
    // for the map: the same stretches with the part already driven kept, so the yellow stays as the car drives through the fog
    val fogStretchesMap = if (fogAheadNow != null && position != null) org.kohra.net.FogAhead.stretchesWithBehind(fogAheadNow, org.kohra.weather.HazardGuidance.Point(position!!.lat, position!!.lon)) else emptyList()
    // the closest the driver has come to this alert's vehicle: a bend can point the straight line at the vehicle away from the heading, and only a distance
    // that grows again means the vehicle was passed
    val closestToHazard = remember(lastConfirmed?.alert?.alertId) { doubleArrayOf(Double.MAX_VALUE) }
    val guidance = lastConfirmed?.takeIf { now - it.shownAtMs < 15 * 60_000L && it.alert.hazardLat != null && it.alert.hazardLon != null }?.let { a ->
        position?.let { p ->
            val here = org.kohra.weather.HazardGuidance.Point(p.lat, p.lon)
            val hz = org.kohra.weather.HazardGuidance.Point(a.alert.hazardLat!!, a.alert.hazardLon!!)
            val dNow = org.kohra.weather.HazardGuidance.haversineM(here, hz)
            val closest = closestToHazard[0].takeIf { it != Double.MAX_VALUE }
            if (dNow < closestToHazard[0]) closestToHazard[0] = dNow
            // fog on the way: the first foggy stretch that starts before the vehicle (the driver is in it, or drives into it)
            val fogOnWay = fogStretches.firstOrNull { it.fromM <= dNow }?.level
            org.kohra.weather.HazardGuidance.compute(
                here, FogDriveState.headingDeg?.toDouble() ?: derivedHeading, if (speedUsable) speed.toDouble() else null, hz, visibilityNow, closest, fogOnWay,
            )
        }
    }
    // the stopped vehicle as a red dot on the map, only where its position is known (live guidance); a bare distance range never draws a place (FE-10)
    val hazardDot = if (guidance != null) lastConfirmed?.alert?.let { a ->
        if (a.hazardLat != null && a.hazardLon != null) org.kohra.geo.RoadAhead.Ahead(org.kohra.geo.RoadAhead.Point(a.hazardLat!!, a.hazardLon!!), emptyList()) else null
    } else null
    // said in the status sheet too, so its regional fog risk never reads as "all clear" while the road ahead is foggy
    val fogAheadText = fogStretches.firstOrNull()?.let { st ->
        if (st.fromM <= 30) "In fog now: ${st.level.label}, forecast, not measured on the road"
        else "Fog ahead in ${org.kohra.net.FogAhead.distanceText(st.fromM)}: ${st.level.label}, forecast, not measured on the road"
    }
    // a new fog alert (fog appears ahead, or gets denser): the map zooms out for 5 s to show it
    var voiceLang by remember { mutableStateOf(prefs.voiceLang) }
    var fogSeenLevel by remember { mutableStateOf<org.kohra.weather.FogLevel?>(null) }
    var overviewKey by remember { mutableStateOf(0L) }
    var overviewTo by remember { mutableStateOf<RoadAhead.Point?>(null) }
    val fogLevelNow = fogStretches.firstOrNull()?.level
    LaunchedEffect(fogLevelNow) {
        val before = fogSeenLevel; fogSeenLevel = fogLevelNow
        val r = fogAheadNow
        if (fogLevelNow != null && r != null && (before == null || fogLevelNow.ordinal < before.ordinal)) {
            if (running) FogDriveState.speak(listOf(org.kohra.alert.VoicePlan.fogLevel(fogLevelNow)))   // "Dense fog ahead"
            val st = org.kohra.net.FogAhead.stretches(r).firstOrNull() ?: return@LaunchedEffect
            val far = org.kohra.net.FogAhead.destination(r.origin, r.headingDeg, minOf(st.toM, 15_000).toDouble())
            overviewTo = RoadAhead.Point(far.lat, far.lon); overviewKey = System.currentTimeMillis()
        }
    }
    // spoken advice (the service plays the clips in the chosen language). Said only while Fog Drive runs.
    // inside the foggy stretch: once, when the vehicle reaches its start
    val inFogNow = fogStretches.firstOrNull()?.let { it.fromM <= 30 } == true
    // once per fog, not on every forecast refresh (each refresh counts the distance again from the car, so it "reaches" the fog again): at most every 5 min
    var careAt by remember { mutableStateOf(0L) }
    LaunchedEffect(inFogNow) {
        if (running && inFogNow && System.currentTimeMillis() - careAt > 5 * 60_000L) { careAt = System.currentTimeMillis(); FogDriveState.speak(listOf(org.kohra.alert.VoicePlan.FOG_CARE)) }
    }
    // the stopped vehicle's distance by milestones (2 km ... 50 m, each once, only at the real distance), then STOP at the vehicle
    val announced = remember { mutableSetOf<Int>() }
    var stopSaid by remember { mutableStateOf(false) }
    val lastMilestoneAt = remember { longArrayOf(0L) }
    LaunchedEffect(lastConfirmed?.alert?.alertId) { announced.clear(); stopSaid = false }
    val gDist = guidance?.distanceM
    LaunchedEffect(gDist, guidance?.stop) {
        val g = guidance ?: return@LaunchedEffect
        if (!running) return@LaunchedEffect
        if (g.stop) { if (!stopSaid) { stopSaid = true; FogDriveState.speak(listOf(org.kohra.alert.VoicePlan.STOP_NOW), urgent = true) }; return@LaunchedEffect }
        // "Stop now" was the last word about this vehicle: nothing more is said, not even a distance when the car passes it
        if (stopSaid) return@LaunchedEffect
        val m = org.kohra.alert.VoicePlan.milestoneDue(g.distanceM, announced) ?: return@LaunchedEffect
        announced.add(m); announced.addAll(org.kohra.alert.VoicePlan.MILESTONES.filter { it > m })
        val tNow = System.currentTimeMillis()
        FogDriveState.speak(org.kohra.alert.VoicePlan.liveWarning(m, false, g.tooFast, withOpener = tNow - lastMilestoneAt[0] > 12_000L), urgent = true)
        lastMilestoneAt[0] = tNow
    }
    // the satellite signal: said when it is lost and when it is back
    var wasLive by remember { mutableStateOf<Boolean?>(null) }
    var everLive by remember { mutableStateOf(false) }
    LaunchedEffect(gpsLive, running) {
        if (!running) { wasLive = null; return@LaunchedEffect }
        val before = wasLive; wasLive = gpsLive
        if (gpsLive) { if (before == false && !everLive) { everLive = true; return@LaunchedEffect }; everLive = true }   // the first fix of a drive is not "GPS back"
        if (before == true && !gpsLive) FogDriveState.speak(listOf(org.kohra.alert.VoicePlan.GPS_LOST))
        if (before == false && gpsLive) FogDriveState.speak(listOf(org.kohra.alert.VoicePlan.GPS_BACK))
    }
    // fog evidence for a POSSIBLE warning: only from a current forecast for the corridor this phone is on, labelled a forecast, never a cause
    val possibleEvidence = org.kohra.reliability.PossibleEvidence.line(
        coverageFog.corridorId?.takeIf { coverageFog.scope == org.kohra.weather.CoverageFog.Scope.CURRENT }
            ?.let { org.kohra.weather.FogWeather.build(it, corridorFog[it], now, weatherZone, replay) },
        previewAlert = hazardSynthetic || shown?.synthetic == true,
    )
    // over a corridor the base map does not draw: say so, and keep the camera flatter
    val limitedDetail = LimitedDetail.applies(position, corridorLines)
    // the full-screen warning: a confirmed one stays only while the voice is speaking (at least 3 s so it never flashes, at most 20 s); a soft one 4 s
    val speaking by FogDriveState.speaking.collectAsState()
    fun warningPageOn(a: FogDriveState.AlertShown?): Boolean {
        a ?: return false
        val age = now - a.shownAtMs
        return if (a.alert.level == "CONFIRMED") age < 20_000 && (age < 3_000 || speaking) else age < 4_000
    }
    val alertOnScreen = warningPageOn(shown)

    fun send(action: String?, vararg extras: Pair<String, String>) {
        val i = Intent(ctx, FogDriveService::class.java).also { if (action != null) it.action = action; extras.forEach { (k, v) -> it.putExtra(k, v) } }
        ContextCompat.startForegroundService(ctx, i)
    }
    // FE-08: Start is refused with a reason when the location permission is off, instead of starting a service that cannot run
    fun startFogDrive() {
        if (ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            FogDriveState.setLocationEnv(false, true)
            FogDriveState.setMessage("Location permission is off: Fog Drive cannot start. Allow location in the app's settings.", persistent = true)
        } else if (!(ctx.getSystemService(android.content.Context.LOCATION_SERVICE) as android.location.LocationManager).isLocationEnabled) {
            // the phone's Location switch is off: ask the driver to turn it on instead of starting a drive that can never get a fix
            FogDriveState.setLocationEnv(true, false)
            locationOffDialog = true
        } else {
            FogDriveState.setMessage(null)
            send(null)
        }
    }
    fun addRecent(p: Place) { recent = Places.remember(recent, p); prefs.recent = recent }
    fun near(): RoadAhead.Point? = position ?: controller.centre()
    fun dp(v: Int) = with(density) { v.dp.roundToPx() }

    fun openPlace(p: Place) {
        place = p
        mode = Mode.PLACE
        controller.show(RoadAhead.Point(p.lat, p.lon))
    }
    fun plan(to: Place) {
        destination = to
        origin = null
        stops = emptyList()
        routes = emptyList(); infos = emptyList(); routeError = null
        mode = Mode.PLAN
    }
    fun backToExplore() {
        if (mode == Mode.NAVIGATE) controller.follow = true     // back from navigation: the map follows the driver again
        mode = Mode.EXPLORE
        place = null; category = null; nearby = emptyList()
        destination = null; stops = emptyList(); origin = null
        routes = emptyList(); infos = emptyList(); routeError = null
    }

    // nearby places for the picked category, around the driver or the map centre
    LaunchedEffect(category) {
        val c = category ?: return@LaunchedEffect
        val centre = near() ?: return@LaunchedEffect
        mode = Mode.NEARBY
        nearbyFrom = centre
        nearbyBusy = true; nearbyError = null; nearby = emptyList()
        try {
            nearby = NavSession.nearby(c, centre)
                .sortedBy { straightM(centre, RoadAhead.Point(it.lat, it.lon)) }
            if (nearby.isNotEmpty()) {
                val pts = nearby.map { RoadAhead.Point(it.lat, it.lon) } + centre
                controller.fit(pts, dp(48), dp(160), dp(80), dp(320))
            }
        } catch (e: Exception) {
            nearbyError = "Search failed: check the connection"
        } finally {
            nearbyBusy = false
        }
    }

    // routes, whenever the trip or the preferences change; from the driver's position only while Fog Drive has one
    val hasFix = position != null
    LaunchedEffect(mode == Mode.PLAN, destination, origin, stops, session, hasFix) {
        if (mode != Mode.PLAN) return@LaunchedEffect
        val to = destination ?: return@LaunchedEffect
        routes = emptyList(); infos = emptyList(); selected = 0
        if (origin?.let { Places.same(it, to) } == true) { routeError = "The start and the destination are the same place."; return@LaunchedEffect }
        val from = origin?.let { session.at(it) } ?: session.here()
        if (from == null) {
            routeError = if (!running) "Start Fog Drive to plan from your location, or tap From to choose a starting point." else null
            return@LaunchedEffect
        }
        routing = true; routeError = null
        try {
            val got = session.routes(from, stops, to)
            if (got.isEmpty()) { routeError = "No route found"; return@LaunchedEffect }
            routes = got
            infos = withContext(Dispatchers.Default) {
                got.map { r ->
                    val line = r.geometry.map { RoadAhead.Point(it.lat, it.lng) }
                    RouteInfo(
                        lines = line,
                        distanceM = r.distance,
                        durationS = r.steps.sumOf { it.duration },
                        via = UiRules.viaText(r.steps.map { it.roadName to it.distance }),
                        coverage = FogCoverage.along(line, corridorLines),
                        near = FogCoverage.passesNear(line, corridorLines),
                    )
                }
            }
            controller.fit(infos.flatMap { it.lines }, dp(48), dp(250), dp(48), dp(330))
        } catch (e: Exception) {
            routeError = "Could not get a route: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            routing = false
        }
    }

    // the route time callouts: placed once per route set and selection, off the main thread (long routes)
    var routeLabels by remember { mutableStateOf<List<Triple<RoadAhead.Point, String, Boolean>>>(emptyList()) }
    LaunchedEffect(infos, selected) {
        val lines = infos.map { it.lines }
        val sel = infos.getOrNull(selected)?.durationS
        routeLabels = withContext(Dispatchers.Default) {
            val placed = mutableListOf<RoadAhead.Point>()
            // the picked route first, so the others keep clear of its bubble
            (listOf(selected) + infos.indices.filter { it != selected }).filter { it in infos.indices }.mapNotNull { i ->
                val at = RouteCallouts.anchor(lines, i, selected, placed) ?: return@mapNotNull null
                placed += at
                Triple(at, RouteCallouts.label(infos[i].durationS, sel ?: infos[i].durationS, i == selected) { UiRules.durationText(it) }, i == selected)
            }
        }
    }

    // a navigation that Ferrostar ended (arrival) is closed by the driver from NavPane; back closes sheets and modes
    BackHandler(enabled = search != null || mode != Mode.EXPLORE && mode != Mode.NAVIGATE) {
        when {
            search != null -> search = null
            mode == Mode.PLAN && place != null -> { mode = Mode.PLACE; routes = emptyList(); infos = emptyList() }
            else -> backToExplore()
        }
    }
    // moving: no search panel, no layer settings
    LaunchedEffect(parked) { if (!parked) { search = null; showLayers = false } }

    Box(Modifier.fillMaxSize()) {
        if (mode == Mode.NAVIGATE) {
            NavPane(
                session = session, alertOnScreen = alertOnScreen, hazard = hazard, hazardText = hazardText, ahead = ahead,
                speedKmh = speed, accuracyM = acc, running = running, connected = connected, fog = coverageFog,
                replay = replay, limitedDetail = limitedDetail, gpsStatus = gpsStatus, speedKnown = speedUsable, hazardEvidence = possibleEvidence, hazardSynthetic = hazardSynthetic,
                onExit = { backToExplore() },
            )
        } else {
            val sheetState = rememberStandardBottomSheetState(initialValue = SheetValue.PartiallyExpanded, skipHiddenState = true)
            val scaffold = rememberBottomSheetScaffoldState(bottomSheetState = sheetState)
            LaunchedEffect(mode) { runCatching { sheetState.partialExpand() } }
            // once the vehicle moves, an expanded sheet folds back so it never covers the map the driver is following
            LaunchedEffect(parked) { if (!parked) runCatching { sheetState.partialExpand() } }
            // a full-width sheet (a phone) covers the whole map once it is up, so the map credit moves into the sheet's own bottom edge
            val sheetTopDp = runCatching { sheetState.requireOffset() }.getOrNull()?.let { with(density) { it.toDp() } }
            val fullWidthSheet = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp <= 640
            val creditInSheet = fullWidthSheet && sheetTopDp != null && sheetTopDp < CREDIT_COMPACT_BELOW
            var creditDialog by remember { mutableStateOf(false) }
            val peek = when (mode) {
                Mode.EXPLORE -> 158.dp
                Mode.NEARBY -> 290.dp
                Mode.PLACE -> 220.dp
                else -> 250.dp
            }

            BottomSheetScaffold(
                scaffoldState = scaffold,
                sheetPeekHeight = peek + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                sheetContainerColor = KohraColors.Card,
                sheetContentColor = KohraColors.Text,
                sheetDragHandle = { BottomSheetDefaults.DragHandle(color = KohraColors.TextMuted) },
                containerColor = KohraColors.Background,
                sheetContent = {
                    // keep the sheet clear of the system bars and the gesture-navigation bar
                    Box(Modifier.navigationBarsPadding()) {
                    Box(Modifier.padding(bottom = if (creditInSheet) 30.dp else 0.dp)) {
                    when (mode) {
                        Mode.EXPLORE, Mode.NAVIGATE -> FogDriveSheet(
                            running, replay, speed, acc, connected, coverageFog, message,
                            UiRules.offlineBanner(connected, lastConnected, now), offset, parked,
                            onStartStop = { if (running) send(FogDriveService.ACTION_STOP) else startFogDrive() },
                            onSos = { send(FogDriveService.ACTION_SOS) },
                            onWarningPreview = { confirmed ->
                                // debug sheet only (its button is offered only in a debuggable build)
                                val t = System.currentTimeMillis()
                                // with a position fix, the preview places the stopped vehicles 2 km ahead of the phone along its heading, so the live
                                // distance and recommended speed can be tried by moving (a simulated position, or a replay)
                                val here = FogDriveState.position.value
                                val hd = Math.toRadians(FogDriveState.headingDeg?.toDouble() ?: derivedHeading ?: 0.0)
                                // on the road: 2 km along the road the map has matched the phone to (or as far as it is known, at least 150 m); else straight ahead
                                val road = FogDriveState.roadAhead
                                val onRoad = if (here != null && road.size >= 2 && org.kohra.geo.RoadSnap.length(road) >= 150.0)
                                    org.kohra.geo.RoadSnap.slice(road, minOf(2000.0, org.kohra.geo.RoadSnap.length(road) - 1.0), org.kohra.geo.RoadSnap.length(road)).firstOrNull() else null
                                val hLat = onRoad?.lat ?: here?.let { it.lat + 2000.0 * Math.cos(hd) / 111_195.0 }
                                val hLon = onRoad?.lon ?: here?.let { it.lon + 2000.0 * Math.sin(hd) / (111_195.0 * Math.cos(Math.toRadians(it.lat))) }
                                FogDriveState.showAlert(FogDriveState.AlertShown(
                                    org.kohra.net.Alert("synthetic-$t", "synthetic", if (confirmed) "CONFIRMED" else "POSSIBLE", 2000, "preview", t, t, t, t, t + 30_000, replay = true,
                                        hazardLat = hLat.takeIf { confirmed }, hazardLon = hLon.takeIf { confirmed }), t, synthetic = true,
                                ))
                            },
                            onSosPreview = { FogDriveState.setSos(it) },
                            gps = gpsStatus, speedKnown = speedUsable, sos = sosState, clockWarning = org.kohra.reliability.ClockHealth.warning(clockStatus),
                            vehicleType = prefs.vehicleType.takeIf { !running }, onVehicle = { prefs.vehicleType = it }, audio = audioStatus, fogAheadText = fogAheadText,
                            onReplay = { send(FogDriveService.ACTION_TEST_REPLAY, FogDriveService.EXTRA_TRACE to it) },
                            corridorFog = corridorFog, nowMs = now, decorate = decorate,
                            preview = weatherPreview, onPreview = { FogDriveState.setWeatherPreview(it) },
                            onTestRoute = { kind ->
                                // debug builds only (the button is offered only there). The route is the Delhi-Mumbai corridor's own
                                // drawn line from the vehicle's nearest point on (or from 1.2 km before its start, for "approach"), with
                                // no router call. "On the corridor" also plays the labelled replay trace, which runs along that line.
                                val id = "dme-nuh"
                                val line = corridorLines[id]?.firstOrNull()
                                val here = position
                                if (line == null || here == null) { routeError = "No position or corridor"; return@FogDriveSheet }
                                val approach = kind != "corridor"
                                val at = if (approach) 0 else line.indices.minByOrNull { i -> (line[i].lat - here.lat).let { a -> a * a } + (line[i].lon - here.lon).let { a -> a * a } } ?: 0
                                val r = when (kind) {
                                    "long" -> org.kohra.nav.TestRoute.build(line, at, 39_000.0, org.kohra.nav.TestRoute.LONG_TRIP_S)
                                    "approach" -> org.kohra.nav.TestRoute.build(line, at, 1_200.0)
                                    else -> org.kohra.nav.TestRoute.build(line, at)
                                }
                                if (r == null) { routeError = "No test route"; return@FogDriveSheet }
                                routes = listOf(r); selected = 0
                                val pts = r.geometry.map { RoadAhead.Point(it.lat, it.lng) }
                                infos = listOf(RouteInfo(pts, r.distance, r.steps.sumOf { it.duration }, null, FogCoverage.along(pts, corridorLines), FogCoverage.passesNear(pts, corridorLines)))
                                val err = session.start(r)
                                if (err == null) {
                                    if (kind == "corridor") send(FogDriveService.ACTION_TEST_REPLAY, FogDriveService.EXTRA_TRACE to "dme-nuh/B_approach")
                                    mode = Mode.NAVIGATE
                                } else routeError = err
                            },
                        )
                        Mode.NEARBY -> NearbySheet(
                            category ?: Places.Category.FUEL, fromYou = position != null, busy = nearbyBusy, error = nearbyError,
                            results = nearby.map { it to straightM(nearbyFrom ?: RoadAhead.Point(it.lat, it.lon), RoadAhead.Point(it.lat, it.lon)) },
                            onPick = { addRecent(it); openPlace(it) },
                            onClose = { backToExplore() },
                        )
                        Mode.PLACE -> place?.let { p ->
                            PlaceSheet(
                                p, position?.let { straightM(it, RoadAhead.Point(p.lat, p.lon)) }, saved.any { Places.same(it, p) }, parked,
                                onDirections = { addRecent(p); plan(p) },
                                onToggleSave = {
                                    saved = if (saved.any { Places.same(it, p) }) saved.filterNot { Places.same(it, p) } else Places.remember(saved, p, 20)
                                    prefs.saved = saved
                                },
                                onClose = { backToExplore() },
                            )
                        }
                        Mode.PLAN -> {
                            val startState = when {
                                origin != null -> StartState.CUSTOM_ORIGIN
                                !running -> StartState.NEED_FOG_DRIVE
                                position == null -> StartState.WAITING_GPS
                                else -> StartState.READY
                            }
                            PlanSheet(
                                infos, selected, routing, routeError, stops.isNotEmpty(),
                                routePrefs.avoidTolls, routePrefs.avoidHighways, editable = parked,
                                corridorFog = corridorFog, nowMs = now, startState = startState, arrivalPossible = origin == null,
                                running = running, connected = connected, accuracyM = acc, replay = replay,
                                onSelect = { selected = it },
                                onAvoidTolls = { routePrefs = routePrefs.copy(avoidTolls = it) },
                                onAvoidHighways = { routePrefs = routePrefs.copy(avoidHighways = it) },
                                onStart = {
                                    routes.getOrNull(selected)?.let { r ->
                                        val err = session.start(r)
                                        if (err == null) { destination?.let { addRecent(it) }; mode = Mode.NAVIGATE } else routeError = err
                                    }
                                },
                                onStartFogDrive = { startFogDrive() },
                                onUseMyLocation = { origin = null },
                            )
                        }
                    }
                    }
                    if (creditInSheet) {
                        androidx.compose.material3.Text(
                            "© OSM ⓘ",
                            Modifier.align(Alignment.BottomEnd).clickable { creditDialog = true }.padding(horizontal = 14.dp, vertical = 8.dp),
                            color = KohraColors.TextMuted, fontSize = 11.sp,
                        )
                    }
                    if (locationOffDialog) {
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { locationOffDialog = false },
                            title = { androidx.compose.material3.Text("Turn on location") },
                            text = { androidx.compose.material3.Text("Fog Drive needs the phone's Location switched on to follow your position. It is used only while Fog Drive is on.") },
                            confirmButton = {
                                androidx.compose.material3.TextButton(onClick = {
                                    locationOffDialog = false
                                    runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                }) { androidx.compose.material3.Text("Open location settings") }
                            },
                            dismissButton = { androidx.compose.material3.TextButton(onClick = { locationOffDialog = false }) { androidx.compose.material3.Text("Not now") } },
                        )
                    }
                    if (creditDialog) {
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { creditDialog = false },
                            confirmButton = { androidx.compose.material3.TextButton(onClick = { creditDialog = false }) { androidx.compose.material3.Text("Close") } },
                            title = { androidx.compose.material3.Text("Map credits") },
                            text = { androidx.compose.material3.Text(MapStyle.credit(controller.satellite)) },
                        )
                    }
                    }
                },
            ) { _ ->
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val wide = maxWidth > maxHeight
                    val pins: List<Pair<RoadAhead.Point, String>> = when (mode) {
                        Mode.PLACE -> listOfNotNull(place?.let { RoadAhead.Point(it.lat, it.lon) to "dest" })
                        Mode.NEARBY -> nearby.map { RoadAhead.Point(it.lat, it.lon) to (category?.pin ?: MapStyle.PIN_STOP) }
                        Mode.PLAN -> listOfNotNull(origin?.let { RoadAhead.Point(it.lat, it.lon) to "start" }) +
                            stops.map { RoadAhead.Point(it.lat, it.lon) to "stop" } +
                            listOfNotNull(destination?.let { RoadAhead.Point(it.lat, it.lon) to "dest" })
                        else -> emptyList()
                    }
                    MapPane(
                        controller = controller, position = position, ahead = hazardDot ?: ahead, speedKmh = mapSpeed, accuracyM = acc,
                        headingDeg = FogDriveState.headingDeg ?: derivedHeading?.toFloat(), remainingM = null, limitedDetail = limitedDetail,
                        routeLines = if (mode == Mode.PLAN) infos.map { it.lines } else emptyList(), selectedRoute = selected,
                        routeLabels = if (mode != Mode.PLAN) emptyList() else routeLabels,
                        pins = pins, tapsEnabled = DESTINATION_NAVIGATION && parked && search == null,
                        onTap = { lat, lon ->
                            if (mode != Mode.PLAN) {
                                val pin = Place("Dropped pin", "Finding the address…", lat, lon)
                                openPlace(pin)
                                scope.launch {
                                    val named = NavSession.pin(lat, lon)
                                    if (place === pin) place = named
                                }
                            }
                        },
                        onRouteTap = { if (mode == Mode.PLAN) selected = it },
                        modifier = Modifier.fillMaxSize(),
                        weather = weatherJson,
                        fogAhead = fogAheadGeoJson, fogStretches = fogStretchesMap, overviewKey = overviewKey, overviewTo = overviewTo,
                        // the required map credit rides on the top edge of the sheet, peeking or dragged up, so it is never
                        // under the sheet or the gesture bar
                        creditLift = run {
                            val top = runCatching { sheetState.requireOffset() }.getOrNull()
                            val bar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                            val lift = if (top != null) with(density) { (constraints.maxHeight - top).coerceAtLeast(0f).toDp() } else peek + bar
                            // a sheet dragged up that far would carry the full credit under the controls and the search bar, and the sheet
                            // is narrower than the screen so it would also be half under the sheet: the short credit takes the free corner
                            if (maxHeight - lift < CREDIT_COMPACT_BELOW) (if (fullWidthSheet) 0.dp else bar + 4.dp) else lift
                        },
                        creditCompact = !fullWidthSheet && sheetTopDp != null && sheetTopDp < CREDIT_COMPACT_BELOW,
                    )

                    // floating controls, clear of the status bar and cut-outs
                    Column(
                        Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp)
                            .then(if (wide) Modifier.widthIn(max = 520.dp) else Modifier.fillMaxWidth()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (DESTINATION_NAVIGATION && parked && mode != Mode.PLAN) {
                            SearchBar(onOpen = { search = SearchTarget.DEST })
                            CategoryChips(category, onPick = { c -> if (c == null) backToExplore() else category = c })
                        }
                        if (mode == Mode.PLAN) destination?.let { d ->
                            PlanHeader(
                                origin, stops, d, editable = parked, canSwap = origin != null || position != null,
                                onBack = { if (place != null) { mode = Mode.PLACE; routes = emptyList(); infos = emptyList() } else backToExplore() },
                                onOrigin = { search = SearchTarget.ORIGIN },
                                onDestination = { search = SearchTarget.DEST },
                                onAddStop = { search = SearchTarget.STOP },
                                onRemoveStop = { i -> stops = stops.filterIndexed { k, _ -> k != i } },
                                onSwap = {
                                    val from = origin ?: position?.let { Place("Your location", "", it.lat, it.lon) }
                                    if (from != null) {
                                        origin = if (d.name == "Your location" && position != null) null else d
                                        destination = from
                                        stops = stops.reversed()
                                    }
                                },
                            )
                        }
                        val st0 = fogStretches.firstOrNull()
                        // one card at a time, so the screen stays clean: a stopped vehicle first (the most serious), then the fog meter, then the short
                        // "drive carefully" once inside the fog. A change of card fades and slides, and the numbers inside change in place
                        val card = when {
                            guidance != null -> 3
                            st0 != null && nearestFogAhead != null -> if (st0.fromM <= 30) 2 else 1
                            else -> 0
                        }
                        androidx.compose.animation.AnimatedContent(
                            targetState = card,
                            transitionSpec = {
                                (fadeIn(androidx.compose.animation.core.tween(220)) + androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(260)) { it / 3 })
                                    .togetherWith(fadeOut(androidx.compose.animation.core.tween(160)))
                            },
                            label = "alert-card",
                        ) { c ->
                            when {
                                c == 3 && guidance != null ->
                                    GuidanceCard(guidance, if (speedUsable) speed.toInt() else null, org.kohra.weather.FogLevel.of(visibilityNow)?.let { "${it.label} (forecast, about ${visibilityNow} m)" }, Modifier.fillMaxWidth().padding(end = 64.dp), synthetic = guidanceSynthetic)
                                c == 2 -> FogCareCard(isDarkTheme, Modifier.fillMaxWidth().padding(end = 64.dp, bottom = 6.dp))
                                c == 1 && st0 != null && nearestFogAhead != null ->
                                    FogAheadCard(st0.level, org.kohra.net.FogAhead.distanceText(st0.fromM), nearestFogAhead.second.visibilityM, isDarkTheme, Modifier.fillMaxWidth().padding(end = 64.dp, bottom = 6.dp))
                                else -> Spacer(Modifier.height(0.dp))
                            }
                        }
                        if (guidance != null) {
                        } else if (!(hazard == UiRules.MapHazard.CONFIRMED && lastConfirmed?.alert?.hazardLat != null)) AnimatedVisibility(hazard != UiRules.MapHazard.NONE, enter = fadeIn(), exit = fadeOut()) {
                            // (an alert that says where the vehicles are stopped is shown only as live guidance: once they are passed or far off,
                            //  the old range text would be wrong, so nothing is shown)
                            HazardCard(hazard, hazardText, Modifier.fillMaxWidth(), evidence = possibleEvidence, synthetic = hazardSynthetic)
                        }
                    }

                    // map controls on the right
                    Column(
                        Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing)
                            .padding(top = if (parked || mode == Mode.PLAN) (if (wide) 12.dp else 140.dp) else 12.dp, end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.End,
                    ) {
                        if (kotlin.math.abs(controller.bearing) > 1.0) Compass(controller.bearing) { controller.northUp() }
                        if (parked) {
                            MapTextButton(if (controller.threeD) "2D" else "3D", "Switch between flat and 3D view") { controller.toggle3d() }
                            MapButton({ showLayers = true }, "Map layers") { LayersGlyph() }
                        }
                        if (position != null && !controller.follow) {
                            MapIconButton(Icons.Filled.LocationOn, "Recenter on my position", { controller.recenter() }, tint = KohraColors.Route)
                        }
                    }
                }
            }
        }

        // the search panel covers the screen (parked only)
        search?.let { target ->
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                SearchPanel(
                    target, near = near(), myLocation = position, saved = saved, recent = recent,
                    onClearRecent = { recent = emptyList(); prefs.recent = emptyList() },
                    onPick = { p ->
                        search = null
                        when (target) {
                            SearchTarget.DEST -> if (p != null) {
                                addRecent(p)
                                if (mode == Mode.PLAN) destination = p else openPlace(p)
                            }
                            SearchTarget.ORIGIN -> { origin = p; p?.let { addRecent(it) } }
                            SearchTarget.STOP -> if (p != null) { stops = stops + p; addRecent(p) }
                        }
                    },
                    onClose = { search = null },
                )
            }
        }

        if (showLayers) {
            val layersState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(onDismissRequest = { showLayers = false }, sheetState = layersState, containerColor = KohraColors.Card, contentColor = KohraColors.Text) {
                LayersSheetContent(
                    controller,
                    hazardLine = when (hazard) {
                        UiRules.MapHazard.CONFIRMED -> "Warning shown: ${hazardText ?: "stopped vehicles ahead"}. No position is drawn."
                        UiRules.MapHazard.POSSIBLE -> "Caution only: no position to show"
                        UiRules.MapHazard.NONE -> "A warning card appears here when one arrives. It gives a distance range, never a place"
                    },
                    corridorIds = corridorLines.keys.sorted(), corridorFog = corridorFog, nowMs = now, running = running, connected = linkUp,
                    appearance = appearance, canChangeAppearance = Appearance.canChangeByHand(parked, mode == Mode.NAVIGATE),
                    onAppearance = onAppearance,
                    voiceLang = voiceLang, onVoiceLang = { voiceLang = it; prefs.voiceLang = it },
                    replay = replay, decorate = decorate,
                    weatherControls = org.kohra.weather.FogWeather.controlsAvailable(parked, mode == Mode.NAVIGATE),
                )
            }
        }

        // the base map has no road data under this corridor: the dashed line is an approximate drawing, and the screen says so
        if (limitedDetail && !parked && mode != Mode.NAVIGATE) {
            LimitedDetailNotice(Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 8.dp))
        }

        // Hazard warning: full screen for 20 s, over everything (the sound has already played).
        // It takes every touch (nothing under it can be pressed through it, FE-12), scrolls and adapts to a short or narrow screen (FE-13),
        // and is announced to a screen reader as an assertive live region (FE-21). The distance is the alert's RANGE, never one figure (FE-10).
        shown?.takeIf { warningPageOn(it) }?.let { s ->
            val confirmed = s.alert.level == "CONFIRMED"
            val bucket = s.alert.distanceBucketM
            // an alert that says exactly where the vehicles stopped: the warning shows the live distance and recommended speed, not the old range
            val live = guidance?.takeIf { confirmed && s.alert.hazardLat != null }
            val conf = androidx.compose.ui.platform.LocalConfiguration.current
            val landscape = conf.screenWidthDp > conf.screenHeightDp
            val spoken = if (live != null) "Warning. Stopped vehicle ${org.kohra.weather.HazardGuidance.distanceText(live.distanceM)}. " + (if (live.stop) "Stop now." else "Recommended speed ${live.recommendedKmh} kilometres per hour.") else if (confirmed) "Careful. ${org.kohra.reliability.AlertDistance.sentence(bucket)}. Reduce speed." else "Careful. Traffic ahead may be slow."
            val sink = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            Column(
                Modifier.fillMaxSize()
                    .background(if (confirmed) AlertColors.Danger else AlertColors.CautionDeep)
                    .clickable(interactionSource = sink, indication = null, onClick = {})
                    .semantics(mergeDescendants = true) {
                        liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Assertive
                        contentDescription = spoken
                    }
                    .verticalScroll(rememberScrollState())
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(if (landscape) 16.dp else 28.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (s.synthetic) Text("SYNTHETIC PREVIEW: not a real warning", Modifier.padding(bottom = 10.dp).background(AlertColors.Caution, RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 5.dp), color = AlertColors.CautionInk, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                Box(Modifier.size(if (landscape) 56.dp else 112.dp).background(Color.White.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
                    Text("!", fontSize = if (landscape) 36.sp else 72.sp, lineHeight = if (landscape) 40.sp else 76.sp, color = Color.White, fontWeight = FontWeight.Bold)
                }
                Text("CAREFUL", Modifier.padding(top = if (landscape) 8.dp else 20.dp), fontSize = if (landscape) 24.sp else 30.sp, lineHeight = 36.sp, color = Color.White, fontWeight = FontWeight.Bold, letterSpacing = 8.sp, textAlign = TextAlign.Center)
                if (confirmed) {
                    val big = if (live != null) org.kohra.weather.HazardGuidance.distanceText(live.distanceM).removeSuffix(" ahead") else org.kohra.reliability.AlertDistance.big(bucket)
                    Text(
                        big, Modifier.padding(top = 8.dp),
                        fontSize = when { landscape -> 44.sp; big.length <= 7 -> 80.sp; else -> 48.sp },
                        lineHeight = when { landscape -> 50.sp; big.length <= 7 -> 88.sp; else -> 56.sp },
                        color = Color.White, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    )
                    Text(if (live != null) "Warning! Stopped vehicle " + org.kohra.weather.HazardGuidance.distanceText(live.distanceM) else org.kohra.reliability.AlertDistance.sentence(bucket), fontSize = if (landscape) 18.sp else 24.sp, lineHeight = if (landscape) 24.sp else 32.sp, color = Color.White.copy(alpha = 0.92f), textAlign = TextAlign.Center)
                    Text(
                        if (live == null) "Reduce speed" else if (live.stop) "STOP" else "Recommended speed ${live.recommendedKmh} km/h", Modifier.padding(top = if (landscape) 12.dp else 28.dp).background(Color.White, RoundedCornerShape(50)).padding(horizontal = 32.dp, vertical = 14.dp),
                        fontSize = if (landscape) 22.sp else 28.sp, lineHeight = 34.sp, color = AlertColors.Danger, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    )
                } else {
                    Text("Traffic ahead may be slow", Modifier.padding(top = 16.dp), fontSize = if (landscape) 24.sp else 32.sp, lineHeight = 40.sp, color = Color.White, textAlign = TextAlign.Center)
                    // one stop, not confirmed: no place and no distance. Fog evidence only from a current forecast, said as a forecast, never as the cause
                    possibleEvidence?.let { Text(it, Modifier.padding(top = 12.dp), fontSize = 16.sp, lineHeight = 22.sp, color = Color.White.copy(alpha = 0.9f), textAlign = TextAlign.Center) }
                }
            }
        }
    }
}

/** Three stacked sheets: the usual "layers" sign, drawn so no extra icon set is needed. */
@Composable
private fun LayersGlyph() {
    val top = KohraColors.Text; val under = KohraColors.TextMuted
    androidx.compose.foundation.Canvas(Modifier.size(24.dp)) {
        val w = size.width; val h = size.height
        for ((k, y) in listOf(0.62f, 0.45f, 0.28f).withIndex()) {
            val p = androidx.compose.ui.graphics.Path().apply {
                moveTo(w * 0.5f, h * (y - 0.16f)); lineTo(w * 0.92f, h * y); lineTo(w * 0.5f, h * (y + 0.16f)); lineTo(w * 0.08f, h * y); close()
            }
            drawPath(p, if (k == 2) top else under)
        }
    }
}

/** Straight-line (great-circle) distance in metres: shown as such, never as a driving distance. */
private fun straightM(a: RoadAhead.Point, b: RoadAhead.Point): Double {
    val r = 6_371_000.0
    val dLat = Math.toRadians(b.lat - a.lat)
    val dLon = Math.toRadians(b.lon - a.lon)
    val h = sin(dLat / 2) * sin(dLat / 2) + cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * r * atan2(sqrt(h), sqrt(1 - h))
}


/** Debug-only preview data, labelled SYNTHETIC wherever it shows: a stale forecast for each corridor (one that was HIGH). Never sent anywhere. */
private fun syntheticStaleFog(nowMs: Long): Map<String, org.kohra.net.CorridorFog> {
    val ist = java.time.ZoneOffset.ofHoursMinutes(5, 30)
    val old = java.time.OffsetDateTime.ofInstant(java.time.Instant.ofEpochMilli(nowMs - 5 * 3_600_000L), ist)
        .truncatedTo(java.time.temporal.ChronoUnit.HOURS).toString()
    val received = nowMs - 5 * 3_600_000L
    return mapOf(
        "dme-nuh" to org.kohra.net.CorridorFog(true, 400, old, null, received, synthetic = true),
        "yew-mathura" to org.kohra.net.CorridorFog(false, 3200, old, null, received, synthetic = true),
    )
}

/** Debug-only preview data, labelled SYNTHETIC wherever it shows: a fresh HIGH-risk forecast for one corridor and a fresh low one for the other. */
private fun syntheticHighFog(nowMs: Long): Map<String, org.kohra.net.CorridorFog> {
    val ist = java.time.ZoneOffset.ofHoursMinutes(5, 30)
    val hour = java.time.OffsetDateTime.ofInstant(java.time.Instant.ofEpochMilli(nowMs), ist).truncatedTo(java.time.temporal.ChronoUnit.HOURS).toString()
    return mapOf(
        "dme-nuh" to org.kohra.net.CorridorFog(true, 400, hour, null, nowMs - 60_000L, synthetic = true),
        "yew-mathura" to org.kohra.net.CorridorFog(false, 3200, hour, null, nowMs - 60_000L, synthetic = true),
    )
}

/** Debug-only preview data, labelled SYNTHETIC: a fresh low-risk forecast for both corridors, so a low state can be reviewed with no network. */
private fun syntheticLowFog(nowMs: Long): Map<String, org.kohra.net.CorridorFog> {
    val ist = java.time.ZoneOffset.ofHoursMinutes(5, 30)
    val hour = java.time.OffsetDateTime.ofInstant(java.time.Instant.ofEpochMilli(nowMs), ist).truncatedTo(java.time.temporal.ChronoUnit.HOURS).toString()
    return mapOf(
        "dme-nuh" to org.kohra.net.CorridorFog(false, 3000, hour, null, nowMs - 60_000L, synthetic = true),
        "yew-mathura" to org.kohra.net.CorridorFog(false, 3200, hour, null, nowMs - 60_000L, synthetic = true),
    )
}

/** A sheet whose top edge is higher than this (measured from the top of the screen) shows the short map credit. */
private val CREDIT_COMPACT_BELOW = 340.dp
