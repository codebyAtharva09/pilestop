package org.kohra.ui

import org.kohra.nav.Corridors
import org.kohra.nav.FogCoverage
import org.kohra.net.CorridorFog
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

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

    /** The explore view's tilt: a long forward view without MapLibre 11.13.5's 60-degree maximum, where the horizon shows. */
    const val EXPLORE_PITCH = 58.0

    // Adaptive driving tilt (candidates tuned on the device): flatter in town and at a turn, steeper on a fast road,
    // flatter again where the map has little to show
    const val CITY_PITCH = 48.0
    const val HIGHWAY_PITCH = 56.0
    const val TURN_PITCH = 42.0
    const val LIMITED_DETAIL_PITCH = 38.0
    const val CITY_BELOW_KMH = 45f
    const val HIGHWAY_FROM_KMH = 70f
    const val TURN_WITHIN_M = 200.0
    const val TURN_EASE_M = 400.0

    /**
     * The driving camera's tilt: [CITY_PITCH] up to 45 km/h rising to [HIGHWAY_PITCH] at 70 km/h; eases down to
     * [TURN_PITCH] within [TURN_WITHIN_M] of a turn so the junction can be read; never above [LIMITED_DETAIL_PITCH]
     * over a corridor the base map does not draw. Whole degrees, so it does not creep.
     */
    fun drivePitch(speedKmh: Float, maneuverM: Double?, limitedDetail: Boolean): Double {
        val t = ((speedKmh - CITY_BELOW_KMH) / (HIGHWAY_FROM_KMH - CITY_BELOW_KMH)).toDouble().coerceIn(0.0, 1.0)
        var pitch = CITY_PITCH + (HIGHWAY_PITCH - CITY_PITCH) * t
        if (maneuverM != null && maneuverM < TURN_EASE_M) {
            val near = ((TURN_EASE_M - maneuverM) / (TURN_EASE_M - TURN_WITHIN_M)).coerceIn(0.0, 1.0)
            pitch = pitch + (minOf(pitch, TURN_PITCH) - pitch) * near
        }
        if (limitedDetail) pitch = minOf(pitch, LIMITED_DETAIL_PITCH)
        return Math.round(pitch).toDouble()
    }
    const val DRIVE_ZOOM = 16.0
    const val OVERVIEW_ZOOM = 14.5

    /**
     * Top padding of the driving camera, as a share of the map's own height: the camera centre then sits halfway
     * through the rest, so the vehicle is at 0.5 + 0.46 / 2 = 73 % of the way down, leaving most of the view for the
     * road ahead.
     */
    const val VEHICLE_LOW_FRACTION = 0.46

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

    /**
     * The immersive driving zoom: closer when slow (17 at 20 km/h or less) and further out at speed (15.5 at
     * 110 km/h or more), closer again within 250 m of a turn, and never so close that a confirmed hazard ahead
     * leaves the screen ([drivingZoom]).
     */
    fun immersiveZoom(speedKmh: Float, hazardRemainingM: Int?, maneuverM: Double?): Double {
        val s = speedKmh.toDouble().coerceIn(20.0, 110.0)
        // 17 when crawling, about 16.3 at 75 km/h (an expressway's roads stay wide enough to read), 15.8 at 110+
        var z = 17.0 - (s - 20.0) / 90.0 * 1.2
        if (maneuverM != null && maneuverM < 250.0) z = maxOf(z, 16.6)
        if (hazardRemainingM != null) z = minOf(z, drivingZoom(hazardRemainingM))
        return z.coerceIn(13.5, 17.0)
    }

    private fun norm(d: Double): Double = ((d % 360.0) + 360.0) % 360.0

    // ------------------------------------------------------------------ explore, route planning, navigation

    /**
     * Search, route set-up, place details and map settings are offered only when the vehicle is (nearly) still,
     * the same threshold as SOS. While moving the screen shows the map, the status and any warning only.
     */
    const val PARKED_BELOW_KMH = 5f
    fun parked(speedKmh: Float): Boolean = speedKmh < PARKED_BELOW_KMH

    /**
     * Parked or moving for the screen, from the last few fixes' speeds: it changes only when [PARKED_FIXES] fixes in a
     * row agree, so a single jump in the reported speed (seen indoors: 0 → 88 km/h for one fix) does not make the
     * controls vanish and come back. SOS keeps its own instant check ([sosEnabled]).
     */
    const val PARKED_FIXES = 3
    fun parkedAfter(wasParked: Boolean, recentSpeedsKmh: List<Float>): Boolean {
        val last = recentSpeedsKmh.takeLast(PARKED_FIXES)
        if (last.size < PARKED_FIXES) return wasParked
        return when {
            last.all { parked(it) } -> true
            last.none { parked(it) } -> false
            else -> wasParked
        }
    }

    /** The router's own travel-time estimate (no live traffic) as "1 h 05 min", "45 min" or "Under 1 min". */
    fun durationText(seconds: Double): String {
        val min = (seconds / 60.0).roundToInt()
        return when {
            seconds < 30 -> "Under 1 min"
            min < 60 -> "$min min"
            else -> String.format(Locale.ROOT, "%d h %02d min", min / 60, min % 60)
        }
    }

    /** A route length: "850 m", "30.7 km", "142 km". */
    fun distanceText(metres: Double): String = when {
        metres < 1_000 -> "${((metres / 10).roundToInt() * 10).coerceAtLeast(10)} m"
        metres < 100_000 -> String.format(Locale.ROOT, "%.1f km", metres / 1_000)
        else -> "${(metres / 1_000).roundToInt()} km"
    }

    /** Arrival clock time if the trip takes [seconds] from [nowMs], in [zone] ("14:35"). */
    fun arrivalText(nowMs: Long, seconds: Double, zone: ZoneId): String {
        val at = Instant.ofEpochMilli(nowMs + (seconds * 1_000).toLong()).atZone(zone)
        val days = java.time.temporal.ChronoUnit.DAYS.between(Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate(), at.toLocalDate())
        val time = at.format(DateTimeFormatter.ofPattern("HH:mm"))
        return when (days) { 0L -> time; 1L -> "$time tomorrow"; else -> "$time in $days days" }
    }

    /** The trip bar's arrival: "14:35", and "14:35 +1" the next day, "14:35 +2" two days on: short enough to sit beside two other figures. */
    fun arrivalShort(nowMs: Long, seconds: Double, zone: ZoneId): String {
        val at = Instant.ofEpochMilli(nowMs + (seconds * 1_000).toLong()).atZone(zone)
        val days = java.time.temporal.ChronoUnit.DAYS.between(Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate(), at.toLocalDate())
        val time = at.format(DateTimeFormatter.ofPattern("HH:mm"))
        return if (days <= 0L) time else "$time +$days"
    }

    /** At or above this speed the navigation dashboard shows only what a driver can take in at a glance. */
    const val NAV_COMPACT_FROM_KMH = 5f

    /** True while the vehicle is moving: the navigation dashboard drops its detail lines, the notices shrink to one line. */
    fun navCompact(speedKmh: Float): Boolean = speedKmh >= NAV_COMPACT_FROM_KMH

    /**
     * How wide the navigation dashboard may be: it stays left of the route line, which runs up the middle of the screen in
     * the heading-up camera, with a margin each side. 140 dp is the least that holds the speed and one status line.
     */
    fun navDashboardWidthDp(screenWidthDp: Int): Int = (screenWidthDp / 2 - 24).coerceIn(140, 176)

    /**
     * Labels for route choices, from the routes' own numbers: "Fastest" on the shortest time and "Shortest" on the
     * shortest distance, only when there is more than one route to compare. Ties go to the first route.
     */
    fun routeTags(durationsS: List<Double>, distancesM: List<Double>): List<List<String>> {
        if (durationsS.size < 2) return durationsS.map { emptyList() }
        val fastest = durationsS.indices.minByOrNull { durationsS[it] }
        val shortest = distancesM.indices.minByOrNull { distancesM[it] }
        return durationsS.indices.map { i -> listOfNotNull("Fastest".takeIf { i == fastest }, "Shortest".takeIf { i == shortest }) }
    }

    /** "via NH 48": the road the route spends the most distance on, from its steps; null when no step names a road. */
    fun viaText(steps: List<Pair<String?, Double>>): String? =
        steps.filter { !it.first.isNullOrBlank() }.groupBy { it.first!!.trim() }
            .maxByOrNull { (_, s) -> s.sumOf { it.second } }?.key?.let { "via $it" }

    /**
     * What fog warnings cover on a route, measured by [FogCoverage]: one line per corridor used, then what the rest
     * of the route gets. No percentage and nothing guessed: under 100 m on a corridor counts as not using it.
     */
    fun coverageLines(stretches: List<FogCoverage.Stretch>, routeM: Double, passesNear: Set<String> = emptySet()): List<String> {
        val used = stretches.filter { it.metres >= 100 }
        val nearOnly = passesNear - used.map { it.corridorId }.toSet()
        val approx = nearOnly.sorted().map {
            "Passes the ${Corridors.name(it)} stretch. Its map shape in this prototype is approximate, so how much of the route is covered is not measured."
        }
        if (used.isEmpty()) return approx.ifEmpty { listOf("Outside monitored coverage: this route does not use a supported expressway.") }
        val lines = used.map { "Fog warnings on ${distanceText(it.metres)} of this route: ${Corridors.name(it.corridorId)}" }
        val rest = routeM - used.sumOf { it.metres }
        return (if (rest >= 1_000) lines + "The other ${distanceText(rest)} is outside monitored coverage." else lines) + approx
    }

    /** The fog risk line for one corridor, from its latest fog message; says where the number comes from. */
    fun fogRiskText(fog: CorridorFog?): String = when {
        fog == null -> "Forecast not yet received (it arrives once Fog Drive is on and connected)"
        fog.armed && fog.airport != null && fog.airport.visibilityM < 1000 ->
            "Fog risk HIGH: airport ${fog.airport.station} sees ${fog.airport.visibilityM} m"
        fog.armed -> "Fog risk HIGH: forecast visibility ${fog.visibilityM} m"
        fog.airport != null -> "Fog risk low: airport ${fog.airport.station} sees ${fog.airport.visibilityM} m"
        else -> "Fog risk low: forecast visibility ${fog.visibilityM} m"
    }

    /** "Forecast for 22:00 · received 12 min ago" (the forecast hour in [zone]; the raw text if it does not parse). */
    fun forecastFreshness(fog: CorridorFog, nowMs: Long, zone: ZoneId): String {
        val hour = runCatching { OffsetDateTime.parse(fog.validAt).atZoneSameInstant(zone).format(DateTimeFormatter.ofPattern("HH:mm")) }
            .getOrElse { fog.validAt }
        val ago = ((nowMs - fog.receivedAtMs) / 60_000).coerceAtLeast(0)
        val received = when {
            ago < 1 -> "received just now"
            ago < 60 -> "received $ago min ago"
            else -> "received ${ago / 60} h ago"
        }
        return "Forecast for $hour · $received"
    }

    /** GPS level for the compact indicators: null when there is no fix yet. */
    enum class Level { GOOD, CAUTION, BAD }
    fun gpsLevel(accuracyM: Float?): Level? = when {
        accuracyM == null -> null
        accuracyM <= 30f -> Level.GOOD
        else -> Level.CAUTION        // over 30 m alerts are paused (see the GPS card)
    }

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
