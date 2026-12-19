package org.kohra.location

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import org.kohra.model.Fix

/**
 * Real GPS through the fused provider, high accuracy, one fix per second.
 * `offsetMs` is the ClockSync offset: network time = phone clock + offset, and every fix is stamped
 * with network time. Below 5 km/h the GPS heading is unreliable, so it is reported as null and the
 * backend works the heading out from recent fixes.
 */
class FusedSource(
    context: Context,
    private val offsetMs: () -> Long,
    private val guard: LocationGuard = LocationGuard(simulatedOnly = false, latch = false),
    private val replaying: () -> Boolean = { false },
) : LocationSource {
    private val client = LocationServices.getFusedLocationProviderClient(context)
    private var callback: LocationCallback? = null
    private var lastSpeedKmh = 0f

    @SuppressLint("MissingPermission") // the setup screen asks for the permission before Fog Drive can start
    override fun start(onFix: (Fix) -> Unit) {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1_000L)
            .setMinUpdateIntervalMillis(1_000L).build()
        val cb = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                for (l in result.locations) {
                    // a test run must not take a real fix (every fix is published); a release run takes all of them
                    val test = if (Build.VERSION.SDK_INT >= 31) l.isMock else @Suppress("DEPRECATION") l.isFromMockProvider
                    if (!guard.accept(test, replaying())) { org.kohra.LocationAudit.dropped = guard.dropped; continue }
                    org.kohra.LocationAudit.used++
                    // no speed from the provider is UNKNOWN, not 0: the stop rule and SOS must not read it as "stopped" (FE-06)
                    val speedKnown = l.hasSpeed()
                    val speedKmh = if (speedKnown) l.speed * 3.6f else 0f
                    val ageMs = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000
                    onFix(
                        Fix(
                            ts = l.time + offsetMs(), lat = l.latitude, lon = l.longitude,
                            accM = if (l.hasAccuracy()) l.accuracy else 999f, speedKmh = speedKmh,
                            headingDeg = if (l.hasBearing() && speedKmh >= 5f) l.bearing else null,
                            fixAgeMs = ageMs, speedKnown = speedKnown,
                        ),
                    )
                }
            }
        }
        callback = cb
        client.requestLocationUpdates(request, cb, Looper.getMainLooper())
    }

    override fun stop() {
        callback?.let { client.removeLocationUpdates(it) }
        callback = null
    }
}
