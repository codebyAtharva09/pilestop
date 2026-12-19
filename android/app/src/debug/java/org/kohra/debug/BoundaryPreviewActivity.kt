package org.kohra.debug

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import org.kohra.geo.MapStyle
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

/**
 * DEBUG BUILDS ONLY. Shows the app's map style at a fixed camera, so the boundary styles can be checked on a device without
 * Fog Drive, the location provider or any GPS (none is requested, started or read here). Nothing is sent anywhere except the
 * map tile requests the map itself makes.
 *
 *   adb shell am start -n org.kohra.alert/org.kohra.debug.BoundaryPreviewActivity --ef lat 34.2 --ef lon 77.5 --ef zoom 5.6 \
 *       --ef pitch 0 --es mode street|satellite --ez dark true|false
 */
class BoundaryPreviewActivity : Activity() {
    private var view: MapView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        MapLibre.getInstance(this)
        val lat = intent.getFloatExtra("lat", 22f).toDouble()
        val lon = intent.getFloatExtra("lon", 81f).toDouble()
        val zoom = intent.getFloatExtra("zoom", 3.6f).toDouble()
        val pitch = intent.getFloatExtra("pitch", 0f).toDouble()
        val satellite = intent.getStringExtra("mode") == "satellite"
        val dark = intent.getBooleanExtra("dark", false)
        val base = assets.open(MapStyle.baseAsset(dark, nav = false)).bufferedReader().use { it.readText() }
        val v = MapView(this)
        view = v
        setContentView(v)
        v.onCreate(savedInstanceState)
        v.getMapAsync { m ->
            m.uiSettings.isCompassEnabled = false
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.isAttributionEnabled = false
            m.cameraPosition = CameraPosition.Builder().target(LatLng(lat, lon)).zoom(zoom).tilt(pitch).build()
            m.setStyle(Style.Builder().fromJson(MapStyle.json(satellite, base, dark)))
        }
    }

    override fun onStart() { super.onStart(); view?.onStart() }
    override fun onResume() { super.onResume(); view?.onResume() }
    override fun onPause() { view?.onPause(); super.onPause() }
    override fun onStop() { view?.onStop(); super.onStop() }
    override fun onLowMemory() { super.onLowMemory(); view?.onLowMemory() }
    override fun onDestroy() { view?.onDestroy(); super.onDestroy() }
}
