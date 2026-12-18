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
import androidx.compose.runtime.remember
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
import com.stadiamaps.ferrostar.composeui.config.VisualNavigationViewConfig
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
    ahead: RoadAhead.Ahead?,
    speedKmh: Float,
    accuracyM: Float?,
    running: Boolean,
    connected: Boolean,
    fogHigh: Boolean?,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KeepScreenOnDisposableEffect()
    LaunchedEffect(alertOnScreen) { session.voice.setMuted(alertOnScreen) }

    val ui by session.viewModel.navigationUiState.collectAsState()
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val mapInsets = remember { mutableStateOf(insets) }
    LaunchedEffect(insets) { mapInsets.value = insets }

    // the route: a dark-blue outline under a bright-blue line, rounded at joins and ends
    val routeLine = remember {
        RouteOverlayBuilder { state ->
            val points = state.routeGeometry?.map { LatLng(it.lat, it.lng) }
            if (points != null && points.size >= 2) {
                Polyline(points = points, color = MapStyle.ROUTE_EDGE, lineWidth = 19f, lineCap = "round", lineJoin = "round")
                Polyline(points = points, color = MapStyle.ROUTE_BLUE, lineWidth = 12f, lineCap = "round", lineJoin = "round")
            }
            // the arrow at the next turn, on the road itself, from the route's own step geometry
            val steps = state.remainingSteps
            val toTurn = state.progress?.distanceToNextManeuver
            if (steps != null && steps.size >= 2 && toTurn != null && toTurn < ARROW_FROM_M) {
                val pts = { s: uniffi.ferrostar.RouteStep -> s.geometry.map { RoadAhead.Point(it.lat, it.lng) } }
                ManeuverArrow.build(pts(steps[0]), pts(steps[1]))?.let { a ->
                    val shaft = a.shaft.map { LatLng(it.lat, it.lon) }
                    val head = a.head.map { LatLng(it.lat, it.lon) }
                    Polyline(points = shaft, color = MapStyle.ROUTE_EDGE, lineWidth = 17f, lineCap = "round", lineJoin = "round")
                    Polyline(points = head, color = MapStyle.ROUTE_EDGE, lineWidth = 17f, lineCap = "round", lineJoin = "round")
                    Polyline(points = shaft, color = "#FFFFFF", lineWidth = 10f, lineCap = "round", lineJoin = "round")
                    Polyline(points = head, color = "#FFFFFF", lineWidth = 10f, lineCap = "round", lineJoin = "round")
                }
            }
        }
    }
    val config = remember {
        VisualNavigationViewConfig(showMute = true, showZoom = false, showRecenter = true, speedLimitStyle = SignageStyle.ViennaConvention)
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        // Ferrostar's default camera pads by a share of the screen; pad by this view's own height instead
        val heightPx = with(LocalDensity.current) { maxHeight.roundToPx() }
        // the immersive camera: tilted to DRIVE_PITCH, closer when slow, wider at speed, closer near a turn, and wide
        // enough to keep a confirmed hazard on screen; zoom moves in 0.25 steps so it does not pump on every fix
        val hazardM = ahead?.let { a -> ui.location?.let { RoadAhead.remainingM(a, RoadAhead.Point(it.coordinates.lat, it.coordinates.lng)) } }
        val zoom = Math.round(UiRules.immersiveZoom(speedKmh, hazardM, ui.progress?.distanceToNextManeuver) * 4) / 4.0
        fun tracking(z: Double) = MapViewCamera.TrackingUserLocationWithBearing(
            zoom = z,
            pitch = UiRules.DRIVE_PITCH,
            padding = CameraPadding(0.0, UiRules.drivingTopPaddingPx(heightPx), 0.0, 0.0),
        )
        val navCamera = remember(heightPx) { tracking(UiRules.DRIVE_ZOOM) }
        val camera = remember { mutableStateOf(navCamera) }
        // only while the camera is following: after the driver pans, Ferrostar's recenter brings it back
        LaunchedEffect(zoom, heightPx) {
            if (camera.value.state is com.maplibre.compose.camera.CameraState.TrackingUserLocationWithBearing) camera.value = tracking(zoom)
        }
        DynamicallyOrientingNavigationView(
            modifier = Modifier.fillMaxSize(),
            styleUrl = NavSession.MAP_STYLE,
            camera = camera,
            navigationCamera = navCamera,
            viewModel = session.viewModel,
            config = config,
            mapViewInsets = mapInsets,
            routeOverlayBuilder = routeLine,
            onTapExit = { session.stop(); onExit() },
            mapContent = { _ ->
                // a CONFIRMED hazard on the navigation map, the same as on the plain map; drawn after the route
                ahead?.let { a ->
                    val path = a.path.map { LatLng(it.lat, it.lon) }
                    if (path.size >= 2) {
                        Polyline(points = path, color = MapStyle.CASING, lineWidth = 19f, lineCap = "round", lineJoin = "round")
                        Polyline(points = path, color = MapStyle.HAZARD_RED, lineWidth = 12f, lineCap = "round", lineJoin = "round")
                    }
                    // approximate place: a soft red area and the warning sign standing on it (never a pin-point)
                    val stop = LatLng(a.stop.lat, a.stop.lon)
                    Circle(center = stop, radius = 34f, color = MapStyle.HAZARD_RED, opacity = 0.20f)
                    Symbol(center = stop, size = 1.0f, color = "#FFFFFF", imageId = R.drawable.kohra_hazard, zIndex = 10, imageAnchor = "bottom")
                }
            },
        )

        // speed and the compact indicators, on the left, clear of the turn card and the trip bar
        Column(
            Modifier.align(Alignment.CenterStart).windowInsetsPadding(WindowInsets.safeDrawing).padding(start = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SpeedBadge(speedKmh)
            Indicators(running, accuracyM, connected, fogHigh, vertical = true)
            if (ui.routeDeviation is uniffi.ferrostar.RouteDeviation.OffRoute) Chip("Off route: finding a new route…", KohraColors.Warn)
        }

        // fog warnings before directions: the hazard card covers the turn card, the next turn stays in one line
        if (hazard != UiRules.MapHazard.NONE) {
            Column(
                Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp).widthIn(max = 640.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                HazardCard(hazard, hazardText, Modifier.fillMaxWidth())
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

@Composable
fun SpeedBadge(speedKmh: Float, modifier: Modifier = Modifier) {
    Box(
        modifier.size(72.dp).background(KohraColors.MapChip, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${speedKmh.toInt()}", fontSize = 26.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, color = KohraColors.Text)
            Text("km/h", fontSize = 11.sp, lineHeight = 12.sp, color = KohraColors.TextMuted)
        }
    }
}

@Composable
private fun Chip(text: String, colour: Color) {
    Text(
        text, Modifier.background(KohraColors.MapChip, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 6.dp),
        color = colour, fontSize = 13.sp,
    )
}

/**
 * Compact readiness: green when ready, amber for caution (weak GPS, offline, fog risk high), grey when unknown or
 * off. Red is kept for confirmed hazards only.
 */
@Composable
fun Indicators(running: Boolean, accuracyM: Float?, connected: Boolean, fogHigh: Boolean?, vertical: Boolean, modifier: Modifier = Modifier) {
    val items = listOf(
        "Fog Drive" to if (running) KohraColors.Good else KohraColors.TextMuted,
        "GPS" to when (UiRules.gpsLevel(if (running) accuracyM else null)) {
            UiRules.Level.GOOD -> KohraColors.Good
            UiRules.Level.CAUTION, UiRules.Level.BAD -> KohraColors.Warn
            null -> KohraColors.TextMuted
        },
        "Network" to when { !running -> KohraColors.TextMuted; connected -> KohraColors.Good; else -> KohraColors.Warn },
        "Fog" to when (fogHigh) { null -> KohraColors.TextMuted; true -> KohraColors.Warn; false -> KohraColors.Good },
    )
    val content: @Composable () -> Unit = {
        items.forEach { (label, colour) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(9.dp).background(colour, CircleShape))
                Text(label, fontSize = 12.sp, color = KohraColors.Text)
            }
        }
    }
    Surface(modifier, shape = RoundedCornerShape(14.dp), color = KohraColors.MapChip) {
        if (vertical) Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
        else Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { content() }
    }
}
