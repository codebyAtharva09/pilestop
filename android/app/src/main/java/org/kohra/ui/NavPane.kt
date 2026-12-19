package org.kohra.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import org.kohra.VoiceAudit
import org.kohra.nav.MuteAudit
import org.kohra.nav.NavVoicePolicy
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maplibre.compose.camera.MapViewCamera
import com.maplibre.compose.camera.models.CameraPadding
import com.maplibre.compose.symbols.Circle
import com.maplibre.compose.symbols.Polyline
import com.maplibre.compose.symbols.Symbol
import org.kohra.R
import org.kohra.nav.ManeuverArrow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.graphics.Brush
import com.stadiamaps.ferrostar.composeui.config.NavigationViewComponentBuilder
import com.stadiamaps.ferrostar.composeui.config.VisualNavigationViewConfig
import com.stadiamaps.ferrostar.composeui.config.withCustomOverlayView
import com.stadiamaps.ferrostar.composeui.config.withInstructionsView
import com.stadiamaps.ferrostar.composeui.config.withProgressView
import com.stadiamaps.ferrostar.composeui.config.withStreetNameView
import com.stadiamaps.ferrostar.composeui.runtime.KeepScreenOnDisposableEffect
import com.stadiamaps.ferrostar.composeui.views.components.speedlimit.SignageStyle
import com.stadiamaps.ferrostar.maplibreui.routeline.RouteOverlayBuilder
import com.stadiamaps.ferrostar.maplibreui.views.DynamicallyOrientingNavigationView
import org.kohra.geo.MapStyle
import org.kohra.geo.RoadAhead
import org.kohra.nav.NavSession
import org.maplibre.android.geometry.LatLng

/**
 * Active navigation, full screen on the same dark map: Ferrostar's tilted, heading-up camera with the vehicle low
 * on the screen, its turn card (maneuver icon, distance to the turn, instruction), road name and trip progress
 * (remaining distance, remaining time and arrival time), spoken directions, and automatic re-routing when the
 * vehicle leaves the route. Its zoom buttons are hidden: nothing here asks to be touched while driving.
 *
 * Added on top: the current speed and compact Fog Drive, GPS, network and fog risk indicators. Fog warnings come
 * first: the full-screen alert (DriveScreen) draws over all of this and silences the spoken directions while it is
 * on screen; afterwards a CONFIRMED hazard's red path and approximate place stay on the navigation map, and the
 * hazard card covers the turn card, with the next turn repeated in one line beneath it.
 */
@Composable
fun NavPane(
    session: NavSession,
    alertOnScreen: Boolean,
    hazard: UiRules.MapHazard,
    hazardText: String?,
    hazardCause: String? = null,
    ahead: RoadAhead.Ahead?,
    speedKmh: Float,
    accuracyM: Float?,
    running: Boolean,
    connected: Boolean,
    fog: org.kohra.weather.CoverageFog.Status,
    replay: Boolean = false,
    limitedDetail: Boolean = false,
    gpsStatus: org.kohra.reliability.GpsHealth.Status? = null,
    speedKnown: Boolean = true,
    hazardEvidence: String? = null,
    hazardSynthetic: Boolean = false,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KeepScreenOnDisposableEffect()
    // the navigation voice is held quiet while an alert is on screen, then put back as the driver had it (never forced on)
    val voicePolicy = remember { NavVoicePolicy() }
    val alertNow by rememberUpdatedState(alertOnScreen)
    LaunchedEffect(alertOnScreen) {
        voicePolicy.onAlert(alertOnScreen, session.voice.muteState.value)?.let { wanted ->
            VoiceAudit.restoring = !alertOnScreen
            session.voice.setMuted(wanted)
        }
    }
    // every change of the mute state is recorded with its cause. One with no touch or key press before it and no alert
    // on screen has no known cause (see VoiceAudit); the voice is put back, since only a tap should silence directions
    LaunchedEffect(session) {
        var last = session.voice.muteState.value
        session.voice.muteState.collect { muted ->
            if (muted == last) return@collect
            last = muted
            val cause = VoiceAudit.audit.record(muted, android.os.SystemClock.uptimeMillis(), VoiceAudit.lastInputMs, alertNow, VoiceAudit.restoring)
            VoiceAudit.restoring = false
            if (muted && cause == MuteAudit.Cause.UNEXPLAINED) session.voice.setMuted(false)
        }
    }

    val ui by session.viewModel.navigationUiState.collectAsState()
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val mapInsets = remember { mutableStateOf(insets) }
    LaunchedEffect(insets) { mapInsets.value = insets }

    // the appearance in force: the navigation map, the route colours and the scrim follow it. A change (System default
    // following the phone's day/night) swaps only the map style: the route, the camera and the guidance carry on
    val dark = isDarkTheme
    val overlay = MapStyle.overlay(dark)
    // the route: a dark-blue outline under a bright-blue line, rounded at joins and ends
    val routeLine = remember(dark) {
        RouteOverlayBuilder { state ->
            val points = state.routeGeometry?.map { LatLng(it.lat, it.lng) }
            if (points != null && points.size >= 2) {
                Polyline(points = points, color = overlay.routeEdge, lineWidth = 19f, lineCap = "round", lineJoin = "round")
                Polyline(points = points, color = overlay.routeBlue, lineWidth = 12f, lineCap = "round", lineJoin = "round")
            }
            // the arrow at the next turn, on the road itself, from the route's own step geometry
            val steps = state.remainingSteps
            val toTurn = state.progress?.distanceToNextManeuver
            if (steps != null && steps.size >= 2 && toTurn != null && toTurn < ARROW_FROM_M) {
                val pts = { s: uniffi.ferrostar.RouteStep -> s.geometry.map { RoadAhead.Point(it.lat, it.lng) } }
                ManeuverArrow.build(pts(steps[0]), pts(steps[1]))?.let { a ->
                    val shaft = a.shaft.map { LatLng(it.lat, it.lon) }
                    val head = a.head.map { LatLng(it.lat, it.lon) }
                    Polyline(points = shaft, color = overlay.routeEdge, lineWidth = 17f, lineCap = "round", lineJoin = "round")
                    Polyline(points = head, color = overlay.routeEdge, lineWidth = 17f, lineCap = "round", lineJoin = "round")
                    Polyline(points = shaft, color = "#FFFFFF", lineWidth = 10f, lineCap = "round", lineJoin = "round")
                    Polyline(points = head, color = "#FFFFFF", lineWidth = 10f, lineCap = "round", lineJoin = "round")
                }
            }
        }
    }
    val config = remember {
        VisualNavigationViewConfig(showMute = true, showZoom = false, showRecenter = true, speedLimitStyle = SignageStyle.ViennaConvention)
    }
    // our own compact turn card and labelled trip bar. Ferrostar's current-road label is left out: it names the road
    // of the current step and lags behind at junctions and flyovers, so the turn card's own text is the only road name
    val views = remember {
        NavigationViewComponentBuilder.Default()
            .withInstructionsView { modifier, state -> TurnCard(modifier, state) }
            .withProgressView { modifier, state, onEnd -> TripBar(modifier, state) { onEnd?.invoke() } }
            .withStreetNameView { _, _, _ -> }
            .withCustomOverlayView { _ -> HorizonHaze(Modifier.align(Alignment.TopCenter)) }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        // Ferrostar's default camera pads by a share of the screen; pad by this view's own height instead
        val heightPx = with(LocalDensity.current) { maxHeight.roundToPx() }
        // the immersive camera: tilted to DRIVE_PITCH, closer when slow, wider at speed, closer near a turn, and wide
        // enough to keep a confirmed hazard on screen; zoom moves in 0.25 steps so it does not pump on every fix
        val hazardM = ahead?.let { a -> ui.location?.let { RoadAhead.remainingM(a, RoadAhead.Point(it.coordinates.lat, it.coordinates.lng)) } }
        val zoom = Math.round(UiRules.immersiveZoom(speedKmh, hazardM, ui.progress?.distanceToNextManeuver) * 4) / 4.0
        // adaptive tilt: flatter in town, at a turn and over thin map detail, steeper on a fast road (whole degrees)
        val pitch = UiRules.drivePitch(speedKmh, ui.progress?.distanceToNextManeuver, limitedDetail)
        fun tracking(z: Double, p: Double) = MapViewCamera.TrackingUserLocationWithBearing(
            zoom = z,
            pitch = p,
            padding = CameraPadding(0.0, UiRules.drivingTopPaddingPx(heightPx), 0.0, 0.0),
        )
        val navCamera = remember(heightPx) { tracking(UiRules.DRIVE_ZOOM, UiRules.CITY_PITCH) }
        val camera = remember { mutableStateOf(navCamera) }
        // only while the camera is following: after the driver pans, Ferrostar's recenter brings it back
        LaunchedEffect(zoom, pitch, heightPx) {
            if (camera.value.state is com.maplibre.compose.camera.CameraState.TrackingUserLocationWithBearing) camera.value = tracking(zoom, pitch)
        }
        // Ferrostar reads its style once, when its map is created, so a change of appearance mid-navigation builds the
        // map again under the new style. Everything that matters is held outside it (the session's route and progress,
        // the camera state, the hazard), so guidance, position and Fog Drive carry on and nothing is drawn twice
        key(dark) {
        DynamicallyOrientingNavigationView(
            modifier = Modifier.fillMaxSize(),
            styleUrl = "asset://" + MapStyle.baseAsset(dark, nav = true),
            camera = camera,
            navigationCamera = navCamera,
            viewModel = session.viewModel,
            config = config,
            views = views,
            mapViewInsets = mapInsets,
            routeOverlayBuilder = routeLine,
            onTapExit = { session.stop(); onExit() },
            mapContent = { _ ->
                // a CONFIRMED hazard on the navigation map, the same as on the plain map; drawn after the route
                ahead?.let { a ->
                    val path = a.path.map { LatLng(it.lat, it.lon) }
                    if (path.size >= 2) {
                        Polyline(points = path, color = MapStyle.HAZARD_CASING, lineWidth = 19f, lineCap = "round", lineJoin = "round")
                        Polyline(points = path, color = MapStyle.HAZARD_RED, lineWidth = 12f, lineCap = "round", lineJoin = "round")
                    }
                    // approximate place: a soft red area and the warning sign standing on it (never a pin-point)
                    val stop = LatLng(a.stop.lat, a.stop.lon)
                    Circle(center = stop, radius = 34f, color = MapStyle.HAZARD_RED, opacity = 0.20f)
                    Symbol(center = stop, size = 1.0f, color = "#FFFFFF", imageId = R.drawable.kohra_hazard, zIndex = 10, imageAnchor = "bottom")
                }
            },
        )
        }

        // speed and the compact indicators, on the left, left of the route line (which runs up the middle) and clear of the turn
        // card and the trip bar. Moving, it is compact and the notices are one short line each; none is wider than the dashboard
        val compact = speedKnown && UiRules.navCompact(speedKmh)
        val dashWidth = UiRules.navDashboardWidthDp(maxWidth.value.toInt())
        Column(
            Modifier.align(Alignment.CenterStart).windowInsetsPadding(WindowInsets.safeDrawing).padding(start = 12.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            NavDashboard(speedKmh, running, accuracyM, connected, fog, dashWidth, replay, gpsStatus = gpsStatus, speedKnown = speedKnown)
            if (limitedDetail) LimitedDetailNotice(Modifier.width(dashWidth.dp), compact)
            if (ui.routeDeviation is uniffi.ferrostar.RouteDeviation.OffRoute) Chip("Off route: new route…", KohraColors.Warn, Modifier.width(dashWidth.dp))
        }

        // fog warnings before directions: the hazard card covers the turn card, the next turn stays in one line
        if (hazard != UiRules.MapHazard.NONE) {
            Column(
                Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp).widthIn(max = 640.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                HazardCard(hazard, hazardText, Modifier.fillMaxWidth(), cause = hazardCause, evidence = hazardEvidence, synthetic = hazardSynthetic)
                ui.visualInstruction?.let { v ->
                    val dist = ui.progress?.distanceToNextManeuver?.let { UiRules.distanceText(it) }
                    Surface(shape = RoundedCornerShape(14.dp), color = KohraColors.MapChip, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            listOfNotNull(dist, v.primaryContent.text).joinToString(" · "),
                            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // arrived, or guidance ended by Ferrostar: say so and offer the way back
        if (!ui.isNavigating()) {
            Surface(
                Modifier.align(Alignment.Center).padding(24.dp).widthIn(max = 420.dp),
                shape = RoundedCornerShape(24.dp), color = KohraColors.Card, tonalElevation = 6.dp,
            ) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Navigation ended", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("Fog Drive keeps running until you stop it.", color = KohraColors.TextMuted)
                    Button(onClick = { session.stop(); onExit() }, modifier = Modifier.fillMaxWidth()) { Text("Back to map") }
                }
            }
        }
    }
}

/** The turn arrow is drawn once the turn is this close (metres). */
private const val ARROW_FROM_M = 600.0

/**
 * A thin scrim under the status bar, so the far end of the tilted map (which is tiny and noisy there) fades into the
 * night behind the clock and icons. It stays above the turn card only by its first few pixels, and clear of the buttons.
 */
@Composable
private fun HorizonHaze(modifier: Modifier) {
    Box(
        modifier.fillMaxWidth().fillMaxHeight(0.045f).background(
            Brush.verticalGradient(listOf(KohraColors.StatusScrim, Color.Transparent)),
        ),
    )
}

@Composable
private fun Chip(text: String, colour: Color, modifier: Modifier = Modifier) {
    Text(
        text, modifier.background(KohraColors.MapChip, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 5.dp),
        color = colour, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

/**
 * Compact readiness: green when ready, amber for caution (weak GPS, offline, fog risk high), grey when unknown or
 * off. Red is kept for confirmed hazards only.
 */
@Composable
fun Indicators(
    running: Boolean, accuracyM: Float?, connected: Boolean, fogTone: org.kohra.weather.CoverageFog.Tone, vertical: Boolean, modifier: Modifier = Modifier,
    gpsStatus: org.kohra.reliability.GpsHealth.Status? = null,
) {
    // a problem is named in words as well as coloured (FE-21): "GPS lost", "Network off", never colour alone
    val gpsWord = when (gpsStatus) {
        org.kohra.reliability.GpsHealth.Status.LOST -> "GPS lost"
        org.kohra.reliability.GpsHealth.Status.LOCATION_OFF -> "GPS off"
        org.kohra.reliability.GpsHealth.Status.PERMISSION_REVOKED -> "GPS no permission"
        org.kohra.reliability.GpsHealth.Status.WEAK -> "GPS weak"
        else -> "GPS"
    }
    val gpsLive = gpsStatus == null || org.kohra.reliability.GpsHealth.live(gpsStatus)
    val items = listOf(
        (if (running) "Fog Drive" else "Fog Drive off") to if (running) KohraColors.Good else KohraColors.TextMuted,
        gpsWord to if (running && !gpsLive) KohraColors.Warn else when (UiRules.gpsLevel(if (running) accuracyM else null)) {
            UiRules.Level.GOOD -> KohraColors.Good
            UiRules.Level.CAUTION, UiRules.Level.BAD -> KohraColors.Warn
            null -> KohraColors.TextMuted
        },
        (if (running && !connected) "Network off" else "Network") to when { !running -> KohraColors.TextMuted; connected -> KohraColors.Good; else -> KohraColors.Warn },
        "Fog forecast" to when (fogTone) { org.kohra.weather.CoverageFog.Tone.NEUTRAL -> KohraColors.TextMuted; org.kohra.weather.CoverageFog.Tone.WARN -> KohraColors.Warn; org.kohra.weather.CoverageFog.Tone.GOOD -> KohraColors.Good },
    )
    val content: @Composable () -> Unit = {
        items.forEach { (label, colour) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(9.dp).background(colour, CircleShape))
                Text(label, fontSize = 12.sp, color = KohraColors.Text, maxLines = 1, softWrap = false)   // one line at 360 dp too
            }
        }
    }
    Surface(modifier, shape = RoundedCornerShape(14.dp), color = KohraColors.MapChip) {
        if (vertical) Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
        else Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}
