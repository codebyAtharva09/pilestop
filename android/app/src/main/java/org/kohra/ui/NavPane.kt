package org.kohra.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.maplibre.compose.camera.MapViewCamera
import com.maplibre.compose.camera.models.CameraPadding
import com.maplibre.compose.symbols.Circle
import com.maplibre.compose.symbols.Polyline
import com.stadiamaps.ferrostar.composeui.runtime.KeepScreenOnDisposableEffect
import com.stadiamaps.ferrostar.maplibreui.routeline.RouteOverlayBuilder
import com.stadiamaps.ferrostar.maplibreui.views.DynamicallyOrientingNavigationView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.kohra.geo.MapStyle
import org.kohra.geo.RoadAhead
import org.kohra.nav.NavSession
import org.kohra.nav.Place
import org.kohra.nav.Places
import org.maplibre.android.geometry.LatLng

/**
 * Turn-by-turn navigation in place of the map, on the same dark map. Ferrostar keeps its tilted, heading-up camera
 * with the vehicle low on the screen. Fog warnings keep working on top of it:
 *  - the full-screen alert in DriveScreen draws over this, and the spoken directions go quiet while it is on screen;
 *  - a CONFIRMED hazard's path and approximate place are drawn on the navigation map itself, and the hazard card
 *    (with the distance counting down, or the amber caution) stays on screen after the full-screen alert has gone.
 * The route is blue and the hazard red, so they are never confused. Search and route choice happen while parked.
 */
@Composable
fun NavPane(
    running: Boolean,
    alertOnScreen: Boolean,
    ahead: RoadAhead.Ahead?,
    hazardCard: @Composable (Modifier) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember { NavSession(context) }
    DisposableEffect(session) {
        session.voice.start()
        onDispose { session.close() }
    }
    KeepScreenOnDisposableEffect()
    LaunchedEffect(alertOnScreen) { session.voice.setMuted(alertOnScreen) }

    val ui by session.viewModel.navigationUiState.collectAsState()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Place>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(query) {
        if (query.trim().length < Places.MIN_QUERY) { results = emptyList(); return@LaunchedEffect }
        delay(600)   // wait for a pause in typing
        busy = true
        status = null
        try {
            results = session.search(query)
            if (results.isEmpty()) status = "No place found"
        } catch (e: Exception) {
            status = "Search failed: check the connection"
        } finally {
            busy = false
        }
    }

    // the route: a dark-blue outline under a bright-blue line, rounded at joins and ends
    val routeLine = remember {
        RouteOverlayBuilder { state ->
            val points = state.routeGeometry?.map { LatLng(it.lat, it.lng) }
            if (points != null && points.size >= 2) {
                Polyline(points = points, color = "#0B2A4F", lineWidth = 13f, lineCap = "round", lineJoin = "round")
                Polyline(points = points, color = MapStyle.ROUTE_BLUE, lineWidth = 8f, lineCap = "round", lineJoin = "round")
            }
        }
    }

    BoxWithConstraints(modifier) {
        // Ferrostar's default camera pads by a share of the whole screen, which pushes the vehicle off the bottom
        // of this pane (it is only part of the screen). Pad by the pane's own height instead, like the plain map.
        val paneHeightPx = with(LocalDensity.current) { maxHeight.roundToPx() }
        val navCamera = remember(paneHeightPx) {
            MapViewCamera.TrackingUserLocationWithBearing(
                zoom = UiRules.DRIVE_ZOOM,
                pitch = UiRules.DRIVE_PITCH,
                padding = CameraPadding(0.0, UiRules.drivingTopPaddingPx(paneHeightPx), 0.0, 0.0),
            )
        }
        DynamicallyOrientingNavigationView(
            modifier = Modifier.fillMaxSize(),
            styleUrl = NavSession.MAP_STYLE,
            navigationCamera = navCamera,
            viewModel = session.viewModel,
            routeOverlayBuilder = routeLine,
            onTapExit = { session.stop() },
            mapContent = { _ ->
                // a CONFIRMED hazard on the navigation map, the same as on the plain map; drawn after the route
                ahead?.let { a ->
                    val path = a.path.map { LatLng(it.lat, it.lon) }
                    if (path.size >= 2) {
                        Polyline(points = path, color = MapStyle.CASING, lineWidth = 13f, lineCap = "round", lineJoin = "round")
                        Polyline(points = path, color = MapStyle.HAZARD_RED, lineWidth = 8f, lineCap = "round", lineJoin = "round")
                    }
                    val stop = LatLng(a.stop.lat, a.stop.lon)
                    Circle(center = stop, radius = 26f, color = MapStyle.HAZARD_RED, opacity = 0.22f)
                    Circle(center = stop, radius = 11f, color = MapStyle.HAZARD_DEEP, borderColor = "#FFFFFF", borderWidth = 3f)
                }
            },
        )

        if (ui.isNavigating()) {
            // under Ferrostar's instruction banner, clear of its buttons on the right and of the vehicle, which
            // Ferrostar keeps in the lower part of the map
            hazardCard(Modifier.align(Alignment.TopStart).padding(start = 12.dp, end = 76.dp, top = 112.dp))
        } else {
            Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    tonalElevation = 4.dp,
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                label = { Text("Where to? (set before driving)") },
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { /* the search already runs while typing */ }),
                            )
                            Button(onClick = onClose) { Text("Back to map") }
                        }
                        when {
                            !running -> Text("Start Fog Drive first: navigation uses its GPS.", color = MaterialTheme.colorScheme.error)
                            busy -> Text("Searching…")
                            status != null -> Text(status!!, color = MaterialTheme.colorScheme.error)
                        }
                        LazyColumn(Modifier.heightIn(max = 220.dp)) {
                            items(results) { place ->
                                Column(
                                    Modifier.fillMaxWidth()
                                        .clickable(enabled = running) {
                                            scope.launch {
                                                status = "Finding route…"
                                                status = session.go(place)
                                                if (status == null) { query = ""; results = emptyList() }
                                            }
                                        }
                                        .padding(vertical = 10.dp),
                                ) {
                                    Text(place.name, style = MaterialTheme.typography.titleMedium)
                                    if (place.detail.isNotBlank()) Text(place.detail, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                hazardCard(Modifier.align(Alignment.CenterHorizontally))
            }
        }
    }
}
