package org.kohra.nav

import com.stadiamaps.ferrostar.core.LocationProvider
import com.stadiamaps.ferrostar.core.LocationUpdateListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.kohra.FogDriveState
import uniffi.ferrostar.CourseOverGround
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.Heading
import uniffi.ferrostar.Speed
import uniffi.ferrostar.UserLocation
import java.time.Instant
import java.util.concurrent.Executor

/**
 * Feeds navigation from the fixes Fog Drive already collects, so there is one GPS stream and a replayed
 * trace drives the navigation too. Nothing is produced while Fog Drive is off.
 */
class FogLocationProvider : LocationProvider {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs = mutableMapOf<LocationUpdateListener, Job>()

    override val lastLocation: UserLocation? get() = current()
    override val lastHeading: Heading? = null

    private fun current(): UserLocation? {
        val p = FogDriveState.position.value ?: return null
        val speedMs = FogDriveState.speedKmh.value / 3.6
        val course = FogDriveState.headingDeg?.takeIf { FogDriveState.speedKmh.value >= 5f }
        return UserLocation(
            GeographicCoordinate(p.lat, p.lon),
            (FogDriveState.accM.value ?: 50f).toDouble(),
            course?.let { CourseOverGround(it.toInt().coerceIn(0, 359).toUShort(), null) },
            Instant.now(),
            Speed(speedMs, null),
        )
    }

    override fun addListener(listener: LocationUpdateListener, executor: Executor) {
        if (jobs.containsKey(listener)) return
        jobs[listener] = scope.launch {
            FogDriveState.position.filterNotNull().collect {
                current()?.let { loc -> executor.execute { listener.onLocationUpdated(loc) } }
            }
        }
    }

    override fun removeListener(listener: LocationUpdateListener) {
        jobs.remove(listener)?.cancel()
    }
}
