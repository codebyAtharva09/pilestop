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

    const val OUTSIDE_TEXT = "Outside monitored coverage"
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
    data class Status(val kind: Kind, val corridorId: String?, val text: String, val short: String, val detail: String?, val tone: Tone)

    /**
     * [on] the corridor the position is matched to; [routeUsed] the corridors the chosen route runs on (at least 100 m);
     * [near] the corridors the route or the position only passes near. [hasRoute] / [hasPosition] say what is known at all.
     */
    fun resolve(
        on: String?, routeUsed: List<String>, near: Set<String>, hasRoute: Boolean, hasPosition: Boolean,
        running: Boolean, connected: Boolean, fog: Map<String, CorridorFog>, nowMs: Long, zone: ZoneId, replay: Boolean = false,
        synthetic: Boolean = false,
    ): Status {
        val s = resolveReal(on, routeUsed, near, hasRoute, hasPosition, running, connected, fog, nowMs, zone, replay)
        // a debug preview is always said to be one, whatever state it shows
        return if (synthetic) s.copy(detail = listOfNotNull("SYNTHETIC PREVIEW", s.detail).joinToString(" · ")) else s
    }

    private fun resolveReal(
        on: String?, routeUsed: List<String>, near: Set<String>, hasRoute: Boolean, hasPosition: Boolean,
        running: Boolean, connected: Boolean, fog: Map<String, CorridorFog>, nowMs: Long, zone: ZoneId, replay: Boolean,
    ): Status {
        val corridor = on ?: FogWeather.primary(routeUsed, fog)
        if (corridor != null) return forCorridor(corridor, onRoute = on == null, running, connected, fog[corridor], nowMs, zone, replay)
        if (near.isNotEmpty()) {
            val names = near.sorted().joinToString(" and ") { Corridors.name(it) }
            return Status(Kind.UNCERTAIN, null, UNCERTAIN_TEXT, "Match uncertain", "Close to the $names: its drawn shape is approximate, so the road cannot be matched", Tone.NEUTRAL)
        }
        if (!hasRoute && !hasPosition) {
            return if (!running) Status(Kind.UNAVAILABLE, null, UNAVAILABLE_TEXT, "Unavailable", "Fog Drive is off", Tone.NEUTRAL)
            else Status(Kind.UNCERTAIN, null, UNCERTAIN_TEXT, "Match uncertain", "Waiting for a position fix", Tone.NEUTRAL)
        }
        return Status(Kind.OUTSIDE, null, OUTSIDE_TEXT, "Outside coverage", "Fog warnings cover two expressways only", Tone.NEUTRAL)
    }

    private fun forCorridor(id: String, onRoute: Boolean, running: Boolean, connected: Boolean, fog: CorridorFog?, nowMs: Long, zone: ZoneId, replay: Boolean): Status {
        val name = Corridors.name(id)
        val where = if (onRoute) "On your route: $name" else name
        if (fog == null) {
            return if (running && connected) Status(Kind.NOT_RECEIVED, id, NOT_RECEIVED_TEXT, "Not yet received", where, Tone.NEUTRAL)
            else Status(Kind.UNAVAILABLE, id, UNAVAILABLE_TEXT, "Unavailable", "$where. ${if (!running) "Fog Drive is off" else "Not connected"}", Tone.NEUTRAL)
        }
        val m = FogWeather.build(id, fog, nowMs, zone, replay)
        return when {
            m.state == FogWeather.State.STALE ->
                if (m.risk == FogWeather.Risk.HIGH) Status(Kind.STALE, id, "$STALE_TEXT (was HIGH)", "Stale, was HIGH", where, Tone.WARN)
                else Status(Kind.STALE, id, STALE_TEXT, "Stale", where, Tone.NEUTRAL)
            m.risk == FogWeather.Risk.HIGH -> Status(Kind.HIGH, id, HIGH_TEXT, "High risk", where, Tone.WARN)
            else -> Status(Kind.LOW, id, LOW_TEXT, "Low risk", where, Tone.GOOD)
        }
    }
}
