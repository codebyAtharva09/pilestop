package org.kohra.ui

import kotlin.math.abs
import kotlin.math.ln

/** Small rules behind the screens, kept free of Android so they are unit-tested. */
object UiRules {
    /** SOS is only enabled when the vehicle has stopped (under 5 km/h), so nobody presses it while driving. */
    fun sosEnabled(speedKmh: Float): Boolean = speedKmh < 5.0f

    /** The map's banner while a warning is shown. Rounded and worded "about": the alert carries a distance bucket. */
    fun aheadLabel(remainingM: Int?): String = when {
        remainingM == null -> "Stopped vehicles about here"
        remainingM < 100 -> "Stopped vehicles very close"
        remainingM < 950 -> "Stopped vehicles about ${(remainingM + 50) / 100 * 100} m ahead"
        else -> "Stopped vehicles about ${String.format(java.util.Locale.US, "%.1f", remainingM / 1000.0)} km ahead"
    }

    // ------------------------------------------------------------------ hazard card

    /** Which hazard the map shows. POSSIBLE never has a place or a distance: one stop is not confirmed. */
    enum class MapHazard { NONE, POSSIBLE, CONFIRMED }

    /** How long a hazard stays on the map after its alert, in ms (the full-screen warning is 20 s of it). */
    const val HAZARD_ON_MAP_MS = 120_000L

    /**
     * A confirmed marker wins over a caution; either one disappears [HAZARD_ON_MAP_MS] after it was shown.
     * [confirmedAtMs] and [possibleAtMs] are when each was last received, or null.
     */
    fun mapHazard(confirmedAtMs: Long?, possibleAtMs: Long?, nowMs: Long): MapHazard = when {
        confirmedAtMs != null && nowMs - confirmedAtMs < HAZARD_ON_MAP_MS -> MapHazard.CONFIRMED
        possibleAtMs != null && nowMs - possibleAtMs < HAZARD_ON_MAP_MS -> MapHazard.POSSIBLE
        else -> MapHazard.NONE
    }

    /** The distance line on the hazard card: always "about", rounded like [aheadLabel]. */
    fun hazardDistance(remainingM: Int?): String = when {
        remainingM == null -> "Approximate position shown"
        remainingM < 100 -> "Very close"
        remainingM < 950 -> "About ${(remainingM + 50) / 100 * 100} m ahead"
        else -> "About ${String.format(java.util.Locale.US, "%.1f", remainingM / 1000.0)} km ahead"
    }

    // ------------------------------------------------------------------ map camera

    /** Speeds (km/h) at which the map tilts into driving view, and back to the flat overview. The gap stops flicker. */
    const val DRIVE_VIEW_FROM_KMH = 12f
    const val OVERVIEW_BELOW_KMH = 6f

    const val DRIVE_PITCH = 50.0
    const val DRIVE_ZOOM = 16.0
    const val OVERVIEW_ZOOM = 14.5

    /**
     * Top padding of the driving camera, as a share of the map's own height: the vehicle then sits at 65 % of the
     * way down, leaving most of the view for the road ahead and staying clear of navigation's bottom bar.
     */
    const val VEHICLE_LOW_FRACTION = 0.30

    /** The top camera padding in pixels for a map [mapHeightPx] tall (never the whole screen's height). */
    fun drivingTopPaddingPx(mapHeightPx: Int): Double = mapHeightPx.coerceAtLeast(0) * VEHICLE_LOW_FRACTION

    /** Driving view or overview, with hysteresis: a vehicle crawling at 8-10 km/h keeps whichever view it had. */
    fun drivingView(wasDriving: Boolean, speedKmh: Float): Boolean = when {
        speedKmh >= DRIVE_VIEW_FROM_KMH -> true
        speedKmh < OVERVIEW_BELOW_KMH -> false
        else -> wasDriving
    }

    /**
     * A heading is trusted only while moving with usable GPS: below 10 km/h or with accuracy worse than 30 m the
     * GPS course swings around, and turning the map with it would make the driver dizzy.
     */
    fun headingReliable(headingDeg: Float?, speedKmh: Float, accuracyM: Float?): Boolean =
        headingDeg != null && speedKmh >= 10f && accuracyM != null && accuracyM <= 30f

    /**
     * The camera bearing after a new heading: moves part of the way ([factor]) along the shorter way round, and
     * ignores changes under [deadbandDeg] so GPS noise does not make the map tremble. Result in 0..360.
     */
    fun smoothBearing(previous: Double?, heading: Double, factor: Double = 0.4, deadbandDeg: Double = 3.0): Double {
        val target = norm(heading)
        if (previous == null) return target
        val diff = ((target - previous + 540.0) % 360.0) - 180.0      // -180..180, shorter way round
        if (abs(diff) < deadbandDeg) return norm(previous)
        return norm(previous + diff * factor)
    }

    /**
     * The zoom that keeps a hazard [remainingM] ahead on screen in the tilted driving view: the default 16 when it is
     * close, one level out each time the distance doubles beyond 400 m, never wider than 13.5.
     */
    fun drivingZoom(remainingM: Int?): Double {
        if (remainingM == null || remainingM <= 400) return DRIVE_ZOOM
        val z = DRIVE_ZOOM - ln(remainingM / 400.0) / ln(2.0)
        return z.coerceIn(13.5, DRIVE_ZOOM)
    }

    private fun norm(d: Double): Double = ((d % 360.0) + 360.0) % 360.0

    // ------------------------------------------------------------------ status

    /**
     * Show "Offline: you will not get alerts" when MQTT has been down for more than 5 s (or never connected).
     * Never while connected: the connection time alone says nothing about how long ago it was last up.
     */
    fun offlineBanner(connected: Boolean, lastConnectedMs: Long?, nowMs: Long): Boolean =
        !connected && (lastConnectedMs == null || nowMs - lastConnectedMs > 5_000)

    /**
     * Brand-specific battery steps. Indian OEM battery managers (Xiaomi, Vivo, Oppo, Realme, Samsung)
     * kill foreground services unless the user whitelists the app by hand.
     */
    fun batteryStepsFor(manufacturer: String): List<String> = when (manufacturer.trim().lowercase()) {
        "xiaomi", "redmi", "poco" -> listOf(
            "Security > Manage apps > Kohra Alert > Autostart: ON",
            "App info > Battery saver > No restrictions",
            "Open recent apps and lock Kohra Alert (pull down on its card)",
        )
        "samsung" -> listOf(
            "Settings > Battery > Background usage limits: remove Kohra Alert from Sleeping apps",
            "App info > Battery > Unrestricted (not just 'Not optimized')",
            "Open recent apps and lock Kohra Alert",
        )
        "vivo", "iqoo" -> listOf(
            "Settings > Battery > Background power consumption: allow Kohra Alert",
            "iManager > App manager > Autostart: ON",
            "Open recent apps and lock Kohra Alert",
        )
        "oppo", "realme", "oneplus" -> listOf(
            "App info > Battery usage > Allow background activity",
            "Settings > Battery > App battery management: Don't optimise",
            "Auto-launch: ON, then lock Kohra Alert in recent apps",
        )
        else -> listOf(
            "Allow auto-start for Kohra Alert if your phone has that setting",
            "Set battery use for Kohra Alert to Unrestricted / No restrictions",
            "Lock the app in recent apps and turn off power-saving modes while driving",
        )
    }
}
