package org.kohra.nav

import android.content.Context
import com.stadiamaps.ferrostar.core.AndroidTtsObserver
import com.stadiamaps.ferrostar.core.DefaultNavigationViewModel
import com.stadiamaps.ferrostar.core.FerrostarCore
import com.stadiamaps.ferrostar.core.http.OkHttpClientProvider.Companion.toOkHttpClientProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.kohra.geo.MapStyle
import org.kohra.FogDriveState
import uniffi.ferrostar.CourseFiltering
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.NavigationControllerConfig
import uniffi.ferrostar.RouteDeviationTracking
import uniffi.ferrostar.SpecialAdvanceConditions
import uniffi.ferrostar.StepAdvanceMode
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointAdvanceMode
import uniffi.ferrostar.WaypointKind
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration

/** Turn-by-turn navigation (Ferrostar on the open-source Valhalla router) for one visit to the Drive screen. */
class NavSession(context: Context) {
    companion object {
        // Public OpenStreetMap-hosted Valhalla: free, no key, fair-use. Swap for a router we host before real traffic.
        const val ROUTER = "https://valhalla1.openstreetmap.de/route"
        const val MAP_STYLE = "asset://${MapStyle.BASE_ASSET}"   // the same street map as the Drive screen
        private const val USER_AGENT = "KohraAlert/0.1 (hackathon prototype)"
    }

    val locations = FogLocationProvider()

    val core: FerrostarCore = FerrostarCore(
        valhallaEndpointURL = URL(ROUTER),
        profile = "auto",
        httpClient = OkHttpClient.Builder().callTimeout(Duration.ofSeconds(15)).build().toOkHttpClientProvider(),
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
        options = mapOf("units" to "kilometers", "directions_options" to mapOf("language" to "en-US")),
    )

    val voice = AndroidTtsObserver(context.applicationContext).also { core.spokenInstructionObserver = it }
    val viewModel = DefaultNavigationViewModel(core)

    suspend fun search(query: String): List<Place> = withContext(Dispatchers.IO) {
        val here = FogDriveState.position.value
        val conn = URL(Places.searchUrl(query, here?.lat, here?.lon)).openConnection() as HttpURLConnection
        try {
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.connectTimeout = 8_000
            conn.readTimeout = 8_000
            Places.parse(conn.inputStream.bufferedReader().readText())
        } finally {
            conn.disconnect()
        }
    }

    /** Route from the current position to [to] and start guidance. Returns an error message, or null on success. */
    suspend fun go(to: Place): String? {
        val from = locations.lastLocation ?: return "Waiting for GPS"
        return try {
            val routes = withContext(Dispatchers.IO) {
                core.getRoutes(from, listOf(Waypoint(coordinate = GeographicCoordinate(to.lat, to.lon), kind = WaypointKind.BREAK)))
            }
            val route = routes.firstOrNull() ?: return "No route found"
            core.startNavigation(route)
            null
        } catch (e: Exception) {
            "Could not get a route: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    fun stop() = core.stopNavigation()

    fun close() {
        core.stopNavigation()
        voice.shutdown()
    }
}
