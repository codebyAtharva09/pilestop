package org.kohra.weather

import java.time.ZoneId
import org.kohra.nav.Corridors
import org.kohra.net.CorridorFog

/**
 * The one fog statement for "where I am or where my route goes", worked out from the corridor the vehicle is matched to
 * (or the corridors the chosen route runs on) and that corridor's own message. It replaces the old worst-of-every-corridor
 * line, which could show a low risk for a road the driver was not on. Seven states, each worded differently:
 *
 *  - LOW / HIGH: a live forecast for the matched corridor
 *  - STALE: that forecast is old (never reassurance; a stale HIGH still says it was high)
 *  - NOT_RECEIVED: Fog Drive is on and connected but nothing has arrived yet for that corridor
 *  - UNAVAILABLE: no forecast can be had now (Fog Drive off, or not connected) and none was received
 *  - UNCERTAIN: near a corridor whose drawn line is approximate (or no position yet): which road this is cannot be told
 *  - OUTSIDE: neither on nor near a monitored corridor, and the route does not use one
 *
 * Missing or doubtful information is never shown as "low".
 */
object CoverageFog {
    enum class Kind { LOW, HIGH, OUTSIDE, UNAVAILABLE, STALE, UNCERTAIN, NOT_RECEIVED }
    enum class Tone { GOOD, WARN, NEUTRAL }
    /**
     * Which corridor a statement is about, so the screen can say it: [CURRENT] the one the vehicle is matched to right now,
     * [UPCOMING] one the chosen route will reach (the vehicle is not on it yet), [NONE] no corridor.
     */
    enum class Scope { CURRENT, UPCOMING, NONE }

    /** FE-19: the map's "covered" and the warning service's "eligible" are different tests with different tolerances. */
    const val ELIGIBILITY_NOTE =
        "Map coverage is not warning eligibility. The map counts a position within about 60 m of an approximate drawn line; " +
            "the warning service uses a phone's position only when it matches the road within about 12 m with enough confidence, so a position shown as covered may still not be warned."
    const val OUTSIDE_TEXT = "Outside monitored coverage"   // no longer produced: every road has an area forecast
    const val UNAVAILABLE_TEXT = "Forecast unavailable"
    const val NOT_RECEIVED_TEXT = "Forecast not yet received"
    const val STALE_TEXT = "Forecast stale"
    const val UNCERTAIN_TEXT = "Corridor match uncertain"
    const val LOW_TEXT = "Low regional fog risk"
    const val HIGH_TEXT = "High regional fog risk"

    /**
     * [text] is the full statement; [short] fits a narrow slot ("Low risk"); [detail] says which corridor or why, or is null;
     * [corridorId] is the corridor the statement is about, when there is one.
     */
    data class Status(
        val kind: Kind, val corridorId: String?, val text: String, val short: String, val detail: String?, val tone: Tone,
        val scope: Scope = Scope.NONE,
        /** A second, later corridor of the chosen route, while the vehicle is on another one: shown apart and named "upcoming". */
        val upcoming: Status? = null,
        /** True for the debug preview: the screen must say so, in whatever room it has. */
        val synthetic: Boolean = false,
    )

    const val CURRENT_PREFIX = "Current corridor"
    const val UPCOMING_PREFIX = "Upcoming corridor"

    /**
     * [on] the corridor the position is matched to; [routeUsed] the corridors the chosen route runs on (at least 100 m);
     * [near] the corridors the route or the position only passes near. [hasRoute] / [hasPosition] say what is known at all.
     */
    fun resolve(
        on: String?, routeUsed: List<String>, near: Set<String>, hasRoute: Boolean, hasPosition: Boolean,
        running: Boolean, connected: Boolean, fog: Map<String, CorridorFog>, nowMs: Long, zone: ZoneId, replay: Boolean = false,
        synthetic: Boolean = false, area: CorridorFog? = null,
    ): Status {
        val s = resolveReal(on, routeUsed, near, hasRoute, hasPosition, running, connected, fog, nowMs, zone, replay, area)
        // a debug preview is always said to be one, whatever state it shows
        return if (synthetic) s.asPreview().copy(upcoming = s.upcoming?.asPreview()) else s
    }

    private fun Status.asPreview() = copy(detail = listOfNotNull("SYNTHETIC PREVIEW", detail).joinToString(" · "), synthetic = true)

    private fun resolveReal(
        on: String?, routeUsed: List<String>, near: Set<String>, hasRoute: Boolean, hasPosition: Boolean,
        running: Boolean, connected: Boolean, fog: Map<String, CorridorFog>, nowMs: Long, zone: ZoneId, replay: Boolean,
        area: CorridorFog? = null,
    ): Status {
        val corridor = on ?: FogWeather.primary(routeUsed, fog)
        if (corridor != null) {
            val here = forCorridor(corridor, if (on == null) Scope.UPCOMING else Scope.CURRENT, running, connected, fog[corridor], nowMs, zone, replay)
            // on one corridor with the route going on to another: the later one is named "upcoming" and never replaces the current one
            val later = if (on != null) FogWeather.primary(routeUsed.filter { it != on }, fog) ?: routeUsed.firstOrNull { it != on } else null
            return if (later == null) here
            else here.copy(upcoming = forCorridor(later, Scope.UPCOMING, running, connected, fog[later], nowMs, zone, replay))
        }
        if (near.isNotEmpty()) {
            val names = near.sorted().joinToString(" and ") { Corridors.name(it) }
            return Status(Kind.UNCERTAIN, null, UNCERTAIN_TEXT, "Match uncertain", "Close to the $names: its drawn shape is approximate, so the road cannot be matched", Tone.NEUTRAL)
        }
        if (!hasRoute && !hasPosition) {
            return if (!running) Status(Kind.UNAVAILABLE, null, UNAVAILABLE_TEXT, "Unavailable", "Fog Drive is off", Tone.NEUTRAL)
            else Status(Kind.UNCERTAIN, null, UNCERTAIN_TEXT, "Match uncertain", "Waiting for a position fix", Tone.NEUTRAL)
        }
        // no corridor file here: any other road is still covered, by the forecast for the driver's own area (see AreaFog)
        return areaStatus(area, hasPosition, running, nowMs, zone, replay)
    }

    const val AREA_DETAIL = "Forecast for your area (about 25 km), not this exact road"

    private fun areaStatus(area: CorridorFog?, hasPosition: Boolean, running: Boolean, nowMs: Long, zone: ZoneId, replay: Boolean): Status {
        if (!running) return Status(Kind.UNAVAILABLE, null, UNAVAILABLE_TEXT, "Unavailable", "Fog Drive is off", Tone.NEUTRAL)
        if (area == null) return Status(Kind.NOT_RECEIVED, null, NOT_RECEIVED_TEXT, "Not yet received", if (hasPosition) "Asking for your area's forecast" else "Waiting for a position fix", Tone.NEUTRAL)
        val m = FogWeather.build(AREA_ID, area, nowMs, zone, replay)
        return when {
            m.state == FogWeather.State.STALE ->
                if (m.risk == FogWeather.Risk.HIGH) Status(Kind.STALE, null, "$STALE_TEXT (was HIGH)", "Stale, was HIGH", AREA_DETAIL, Tone.WARN)
                else Status(Kind.STALE, null, STALE_TEXT, "Stale", AREA_DETAIL, Tone.NEUTRAL)
            m.risk == FogWeather.Risk.HIGH -> Status(Kind.HIGH, null, HIGH_TEXT, "High risk", AREA_DETAIL, Tone.WARN)
            m.risk == FogWeather.Risk.LOW -> Status(Kind.LOW, null, LOW_TEXT, "Low risk", AREA_DETAIL, Tone.GOOD)
            else -> Status(Kind.UNAVAILABLE, null, UNAVAILABLE_TEXT, "Unavailable", AREA_DETAIL, Tone.NEUTRAL)
        }
    }

    /** The id the area forecast goes by in [FogWeather.build] (it is not a corridor). */
    const val AREA_ID = "area"

    private fun forCorridor(id: String, scope: Scope, running: Boolean, connected: Boolean, fog: CorridorFog?, nowMs: Long, zone: ZoneId, replay: Boolean): Status {
        val name = Corridors.name(id)
        val where = "${if (scope == Scope.UPCOMING) UPCOMING_PREFIX else CURRENT_PREFIX}: $name"
        if (fog == null) {
            return if (running && connected) Status(Kind.NOT_RECEIVED, id, NOT_RECEIVED_TEXT, "Not yet received", where, Tone.NEUTRAL, scope)
            else Status(Kind.UNAVAILABLE, id, UNAVAILABLE_TEXT, "Unavailable", "$where. ${if (!running) "Fog Drive is off" else "Not connected"}", Tone.NEUTRAL, scope)
        }
        val m = FogWeather.build(id, fog, nowMs, zone, replay)
        return when {
            m.state == FogWeather.State.STALE ->
                if (m.risk == FogWeather.Risk.HIGH) Status(Kind.STALE, id, "$STALE_TEXT (was HIGH)", "Stale, was HIGH", where, Tone.WARN, scope)
                else Status(Kind.STALE, id, STALE_TEXT, "Stale", where, Tone.NEUTRAL, scope)
            m.risk == FogWeather.Risk.HIGH -> Status(Kind.HIGH, id, HIGH_TEXT, "High risk", where, Tone.WARN, scope)
            else -> Status(Kind.LOW, id, LOW_TEXT, "Low risk", where, Tone.GOOD, scope)
        }
    }
}
