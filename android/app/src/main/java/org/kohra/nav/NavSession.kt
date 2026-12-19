package org.kohra.nav

import android.content.Context
import com.stadiamaps.ferrostar.core.AndroidTtsObserver
import com.stadiamaps.ferrostar.core.DefaultNavigationViewModel
import com.stadiamaps.ferrostar.core.FerrostarCore
import com.stadiamaps.ferrostar.core.http.OkHttpClientProvider.Companion.toOkHttpClientProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.kohra.FogDriveState
import org.kohra.geo.MapStyle
import uniffi.ferrostar.CourseFiltering
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.NavigationControllerConfig
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteDeviationTracking
import uniffi.ferrostar.SpecialAdvanceConditions
import uniffi.ferrostar.StepAdvanceMode
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointAdvanceMode
import uniffi.ferrostar.WaypointKind
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.Instant

/**
 * Routing and turn-by-turn navigation: Ferrostar on the open-source Valhalla router. Ferrostar fixes the request
 * options when it is created, so the screen makes a new session when the route preferences change (only while
 * parked and not navigating). When the vehicle leaves the route, Ferrostar asks Valhalla for a new one by itself
 * (no deviation handler is set, which in Ferrostar 0.38 means "get new routes").
 */
class NavSession(context: Context, val prefs: RoutePrefs) {
    companion object {
        // Public OpenStreetMap-hosted Valhalla: free, no key, fair-use. Swap for a router we host before real traffic.
        const val ROUTER = "https://valhalla1.openstreetmap.de/route"
        const val MAP_STYLE = "asset://${MapStyle.NAV_ASSET}"   // the Drive screen's street map with fewer labels
        private const val USER_AGENT = "KohraAlert/0.1 (hackathon prototype)"

        private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.setRequestProperty("User-Agent", USER_AGENT)
                conn.connectTimeout = 8_000
                conn.readTimeout = 8_000
                conn.inputStream.bufferedReader().readText()
            } finally {
                conn.disconnect()
            }
        }

        /** Destination autocomplete near [near] (the driver, or the map centre when Fog Drive is off). */
        suspend fun search(query: String, near: org.kohra.geo.RoadAhead.Point?): List<Place> =
            Places.parse(get(Places.searchUrl(query, near?.lat, near?.lon)))

        suspend fun nearby(category: Places.Category, centre: org.kohra.geo.RoadAhead.Point): List<Place> =
            Places.nearest(Places.parse(get(Places.nearbyUrl(category, centre.lat, centre.lon))), centre.lat, centre.lon)

        /** A dropped pin, named by its address when Photon finds one. */
        suspend fun pin(lat: Double, lon: Double): Place =
            Places.pin(lat, lon, runCatching { get(Places.reverseUrl(lat, lon)) }.getOrNull())
    }

    val locations = FogLocationProvider()

    val core: FerrostarCore = FerrostarCore(
        valhallaEndpointURL = URL(ROUTER),
        profile = "auto",
        httpClient = OkHttpClient.Builder().callTimeout(Duration.ofSeconds(20)).build().toOkHttpClientProvider(),
        locationProvider = locations,
        navigationControllerConfig = NavigationControllerConfig(
            WaypointAdvanceMode.WaypointWithinRange(100.0),
            StepAdvanceMode.RelativeLineStringDistance(
                minimumHorizontalAccuracy = 25U,
                specialAdvanceConditions = SpecialAdvanceConditions.MinimumDistanceFromCurrentStepLine(10U),
            ),
            RouteDeviationTracking.StaticThreshold(15U, 50.0),
            CourseFiltering.SNAP_TO_ROUTE,
        ),
        options = prefs.valhallaOptions(),
    )

    val voice = AndroidTtsObserver(context.applicationContext).also { core.spokenInstructionObserver = it }
    val viewModel = DefaultNavigationViewModel(core)
    private var voiceStarted = false

    /** The driver's position, from Fog Drive (null while Fog Drive is off or before the first fix). */
    fun here(): UserLocation? = locations.lastLocation

    /** A chosen start point as a router origin (route preview only: guidance always starts from the driver). */
    fun at(p: Place): UserLocation = UserLocation(GeographicCoordinate(p.lat, p.lon), 10.0, null, Instant.now(), null)

    /** Routes from [from] through [stops] to [to]: the router's choices, best first (more than one only when it gave them). */
    suspend fun routes(from: UserLocation, stops: List<Place>, to: Place): List<Route> = withContext(Dispatchers.IO) {
        val waypoints = (stops + to).map { Waypoint(coordinate = GeographicCoordinate(it.lat, it.lon), kind = WaypointKind.BREAK) }
        core.getRoutes(from, waypoints)
    }

    /** Start guidance on [route]. Returns an error message, or null on success. */
    fun start(route: Route): String? {
        if (FogDriveState.position.value == null) return "Waiting for GPS"
        return try {
            if (!voiceStarted) { voice.start(); voiceStarted = true }
            core.startNavigation(route)
            null
        } catch (e: Exception) {
            "Could not start: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    fun stop() = core.stopNavigation()

    fun close() {
        core.stopNavigation()
        voice.shutdown()
    }
}
