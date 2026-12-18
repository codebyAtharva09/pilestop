package org.kohra.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource

/**
 * The map: "Kohra night" (dark vector) or satellite, with the supported corridors, the vehicle and, after a
 * CONFIRMED warning, the stretch up to the approximate place of the stopped vehicles.
 *
 * The camera follows by itself, so nothing needs a touch while driving:
 *  - parked or crawling: a flat, north-up overview;
 *  - driving: tilted 50°, turned to a smoothed heading (only when the heading is reliable), the vehicle low on the
 *    screen so more road ahead is visible, zoomed out enough to keep a confirmed hazard in view.
 * Dragging the map pauses following until "My position" is pressed. The style is loaded once (again only when
 * the base map is switched); each GPS fix only updates two small GeoJSON sources and eases the camera.
 *
 * [hazardCard] draws the hazard card at the top (shared with navigation, so both look the same).
 */
@Composable
fun MapPane(
    position: RoadAhead.Point?,
    ahead: RoadAhead.Ahead?,
    speedKmh: Float,
    accuracyM: Float?,
    headingDeg: Float?,
    remainingM: Int?,
    hazardCard: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var satellite by remember { mutableStateOf(false) }
    var follow by remember { mutableStateOf(true) }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var centred by remember { mutableStateOf(false) }
    var driving by remember { mutableStateOf(false) }
    var bearing by remember { mutableStateOf<Double?>(null) }

    val view = remember {
        MapLibre.getInstance(context)
        // texture mode so that the full-screen warning draws on top of the map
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
            view.onDestroy()
        }
    }

    LaunchedEffect(view) {
        view.getMapAsync { m ->
            m.cameraPosition = CameraPosition.Builder().target(LatLng(22.5, 79.0)).zoom(3.6).build()
            m.uiSettings.isCompassEnabled = false            // the map turns with the vehicle; no extra control
            m.uiSettings.isAttributionEnabled = false        // credited by our own label below
            m.uiSettings.isLogoEnabled = false
            m.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) follow = false
            }
            map = m
        }
    }

    // the style: loaded once, and again only when the base map is switched
    LaunchedEffect(map, satellite) {
        val m = map ?: return@LaunchedEffect
        style = null
        val base = context.assets.open(MapStyle.BASE_ASSET).bufferedReader().use { it.readText() }
        m.setStyle(Style.Builder().fromJson(MapStyle.json(satellite, base))) { s ->
            MapIcons.addTo(s, context)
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

    // each fix: the vehicle, its GPS circle, and the camera
    LaunchedEffect(style, position, follow) {
        val s = style ?: return@LaunchedEffect
        val p = position ?: return@LaunchedEffect
        val reliable = UiRules.headingReliable(headingDeg, speedKmh, accuracyM)
        if (reliable) bearing = UiRules.smoothBearing(bearing, headingDeg!!.toDouble())
        s.getSourceAs<GeoJsonSource>(MapStyle.SRC_ME)?.setGeoJson(MapStyle.vehicle(p.lat, p.lon, if (reliable) bearing else null))
        s.getSourceAs<GeoJsonSource>(MapStyle.SRC_ACCURACY)?.setGeoJson(
            accuracyM?.let { MapStyle.accuracy(p.lat, p.lon, it) } ?: MapStyle.EMPTY,
        )

        val m = map ?: return@LaunchedEffect
        if (!follow) return@LaunchedEffect
        driving = UiRules.drivingView(driving, speedKmh)
        val target = if (driving) {
            CameraPosition.Builder().target(LatLng(p.lat, p.lon))
                .zoom(UiRules.drivingZoom(remainingM))
                .tilt(UiRules.DRIVE_PITCH)
                .bearing(bearing ?: m.cameraPosition.bearing)
                .padding(0.0, UiRules.drivingTopPaddingPx(view.height), 0.0, 0.0)   // the vehicle sits low: more road ahead
                .build()
        } else {
            CameraPosition.Builder().target(LatLng(p.lat, p.lon))
                .zoom(UiRules.OVERVIEW_ZOOM).tilt(0.0).bearing(0.0).padding(0.0, 0.0, 0.0, 0.0)
                .build()
        }
        if (!centred) {
            m.cameraPosition = target
            centred = true
        } else {
            m.easeCamera(CameraUpdateFactory.newCameraPosition(target), 1_000)
        }
    }

    // a CONFIRMED hazard: the path and the approximate place; nothing for POSSIBLE (ahead is null then)
    LaunchedEffect(style, ahead) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>(MapStyle.SRC_STOP)
            ?.setGeoJson(ahead?.let { MapStyle.point(it.stop.lat, it.stop.lon) } ?: MapStyle.EMPTY)
        s.getSourceAs<GeoJsonSource>(MapStyle.SRC_AHEAD)
            ?.setGeoJson(ahead?.let { MapStyle.path(it.path) } ?: MapStyle.EMPTY)
    }

    Box(modifier) {
        AndroidView(factory = { view })

        hazardCard(Modifier.align(Alignment.TopCenter).padding(top = 10.dp, start = 10.dp, end = 10.dp))

        // controls for when parked (or after the map was dragged); hidden in the driving view
        if (!driving || !follow) {
            Row(Modifier.align(Alignment.BottomStart).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val chip = ButtonDefaults.buttonColors(containerColor = KohraColors.MapChip, contentColor = KohraColors.Text)
                val pad = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                Button(onClick = { satellite = !satellite }, colors = chip, contentPadding = pad) { Text(if (satellite) "Dark map" else "Satellite", fontSize = 13.sp) }
                if (!follow) {
                    Button(onClick = { follow = true; centred = false }, colors = chip, contentPadding = pad) { Text("My position", fontSize = 13.sp) }
                }
            }
        }
        Text(
            MapStyle.credit(satellite),
            Modifier.align(Alignment.BottomEnd).background(Color(0xAA000000)).padding(horizontal = 6.dp, vertical = 2.dp),
            color = Color.White,
            fontSize = 10.sp,
        )
    }
}
