package org.kohra.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.text.font.FontWeight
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
 * The world map (street, or satellite) with the vehicle's position, the supported corridors and, after a
 * warning, the stretch up to the stopped vehicle. It follows the position by itself so nothing needs a
 * touch while driving; dragging it pauses following until "My position" is pressed.
 */
@Composable
fun MapPane(position: RoadAhead.Point?, ahead: RoadAhead.Ahead?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var satellite by remember { mutableStateOf(false) }
    var follow by remember { mutableStateOf(true) }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var centred by remember { mutableStateOf(false) }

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
            m.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) follow = false
            }
            map = m
        }
    }

    LaunchedEffect(map, satellite) {
        val m = map ?: return@LaunchedEffect
        style = null
        val base = context.assets.open(MapStyle.BASE_ASSET).bufferedReader().use { it.readText() }
        m.setStyle(Style.Builder().fromJson(MapStyle.json(satellite, base))) { s ->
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

    LaunchedEffect(style, position, follow) {
        val s = style ?: return@LaunchedEffect
        val p = position ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>(MapStyle.SRC_ME)?.setGeoJson(MapStyle.point(p.lat, p.lon))
        val m = map ?: return@LaunchedEffect
        if (follow) {
            if (!centred) {
                m.cameraPosition = CameraPosition.Builder().target(LatLng(p.lat, p.lon)).zoom(14.5).build()
                centred = true
            } else {
                m.easeCamera(CameraUpdateFactory.newLatLng(LatLng(p.lat, p.lon)), 900)
            }
        }
    }

    LaunchedEffect(style, ahead) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>(MapStyle.SRC_STOP)
            ?.setGeoJson(ahead?.let { MapStyle.point(it.stop.lat, it.stop.lon) } ?: MapStyle.EMPTY)
        s.getSourceAs<GeoJsonSource>(MapStyle.SRC_AHEAD)
            ?.setGeoJson(ahead?.let { MapStyle.path(it.path) } ?: MapStyle.EMPTY)
    }

    Box(modifier) {
        AndroidView(factory = { view })
        Row(Modifier.align(Alignment.TopStart).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val chip = ButtonDefaults.buttonColors(containerColor = Color(0xD90A131A), contentColor = Color(0xFFEAF1F5))
            val pad = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
            Button(onClick = { satellite = !satellite }, colors = chip, contentPadding = pad) { Text(if (satellite) "Street map" else "Satellite", fontSize = 13.sp) }
            Button(onClick = { follow = true; centred = false }, colors = chip, contentPadding = pad) { Text("My position", fontSize = 13.sp) }
        }
        if (ahead != null) {
            Text(
                UiRules.aheadLabel(position?.let { RoadAhead.remainingM(ahead, it) }),   // counts down as you approach
                Modifier.align(Alignment.TopCenter).padding(top = 60.dp).background(Color(0xFFB3261E), RoundedCornerShape(8.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(
            MapStyle.credit(satellite),
            Modifier.align(Alignment.BottomEnd).background(Color(0xAA000000)).padding(horizontal = 6.dp, vertical = 2.dp),
            color = Color.White,
            fontSize = 10.sp,
        )
    }
}
