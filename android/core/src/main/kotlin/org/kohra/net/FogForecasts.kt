package org.kohra.net

import org.json.JSONObject
import java.time.OffsetDateTime

/** What the nearest airport measured, from the fog message ("observed"). */
data class AirportReading(val station: String, val visibilityM: Int, val observedAt: String? = null)

/**
 * The latest fog message for one corridor, as received (fields of the existing fog message, unchanged):
 * the gate state, the forecast visibility, the hour the forecast is for ([validAt], ISO-8601 with offset),
 * the nearest airport's reading when there is one (and when it was observed, a field of the same message), and when this
 * phone received it.
 */
data class CorridorFog(
    val armed: Boolean, val visibilityM: Int, val validAt: String, val airport: AirportReading?, val receivedAtMs: Long,
    /** True only for a preview made inside the app for testing (never for a message from AWS); the screens label it. */
    val synthetic: Boolean = false,
    /** The model forecast on its own (null if unknown). [visibilityM] is the lowest of this and the airport's reading. */
    val forecastVisibilityM: Int? = null,
)

/** One fog message as the phone understands it. Timestamps are ISO-8601 text, parsed (and refused if malformed) by [FogForecasts]. */
data class FogMessage(
    val armed: Boolean,
    val unavailable: Boolean = false,
    val forecastVisibilityM: Int? = null,
    val airport: AirportReading? = null,
    val validAt: String? = null,
    val issuedAt: String? = null,
) {
    companion object {
        /**
         * A fog message as a per-corridor reading (the screens' model). Null when there is no visibility: that is not a forecast of 0 m, so it
         * is neither shown as dense fog nor as clear (UNAVAILABLE messages give null). The armed flag is kept as received but never decides the
         * risk (FE-01). Never throws (FE-27).
         */
        fun parse(json: String, receivedAtMs: Long): CorridorFog? = runCatching {
            val j = JSONObject(json)
            if (!j.has("visibilityM") || j.isNull("visibilityM")) return null
            val msg = fromJson(json) ?: return null
            if (msg.unavailable) return null
            CorridorFog(j.optBoolean("armed"), j.getInt("visibilityM"), j.optString("validAt"), msg.airport, receivedAtMs, forecastVisibilityM = msg.forecastVisibilityM)
        }.getOrNull()

        /**
         * Reads a retained fog message, new or old. The new format (19 Dec) has `status`, `forecastVisibilityM` and `issuedAt`.
         * The 18 Dec format has none of them: there `visibilityM` was the lowest of the forecast and the airport, so when an
         * airport reading is present the forecast alone is unknown (null), never guessed. An old message is NOT upgraded to
         * current by being readable: it has no `issuedAt`, so only its `validAt` limits its age (see [FogForecasts]).
         * Null if the text is not a JSON object.
         */
        fun fromJson(json: String): FogMessage? {
            val j = runCatching { JSONObject(json) }.getOrNull() ?: return null
            val airport = j.optJSONObject("observed")?.takeIf { it.has("visibilityM") && !it.isNull("visibilityM") }
                ?.let { AirportReading(it.optString("station"), it.optInt("visibilityM"), it.optString("observedAt").ifEmpty { null }) }?.takeIf { it.station.isNotEmpty() }
            val forecast = when {
                j.has("forecastVisibilityM") -> if (j.isNull("forecastVisibilityM")) null else j.optInt("forecastVisibilityM")
                j.isNull("visibilityM") || !j.has("visibilityM") || airport != null -> null
                else -> j.optInt("visibilityM")
            }
            return FogMessage(
                // the server's "armed" is only its suggestion to turn Fog Drive on (winter mornings); the RISK is the visibility itself, at any hour
                armed = j.optBoolean("armed") || (forecast != null && forecast < 1000) || (airport != null && airport.visibilityM < 1000), unavailable = j.optString("status") == "UNAVAILABLE", forecastVisibilityM = forecast, airport = airport,
                validAt = j.optString("validAt").takeIf { it.isNotEmpty() }, issuedAt = j.optString("issuedAt").takeIf { it.isNotEmpty() },
            )
        }
    }
}

/**
 * The latest fog state of each road, shown as one line. Freshness contract (matches lambdas/fog-gate):
 *  - a message is CURRENT only if its `issuedAt` (when present) is under [maxAgeMs] old and its `validAt` (start of the forecast
 *    hour) is not in the future and under [maxValidAgeMs] old. Why those numbers: the server re-publishes every 15 minutes, so 45 minutes
 *    is three missed runs; `validAt` is the START of the forecast hour, so a healthy message can be up to an hour old by that clock,
 *    and 75 minutes is that hour plus one missed run. A message from the 18 Dec format has no `issuedAt`, so only the 75-minute
 *    `validAt` limit applies to it. A retained message from before the phone connected is checked the same way, so an old "HIGH"
 *    is never shown as if it were today's;
 *  - a missing or malformed timestamp makes the message stale, never current;
 *  - an UNAVAILABLE message (the server could read neither forecast nor airport) is shown as unknown, never as low risk;
 *  - the line is recomputed with the clock ([text]), so a state that stops being refreshed turns stale on its own.
 * Among current roads the foggier one wins (armed first, then lower visibility). The line says where the number comes from:
 * an airport measurement, or the Open-Meteo forecast, and says plainly when the forecast is missing.
 */
class FogForecasts(private val maxAgeMs: Long = 45 * 60_000L, private val maxValidAgeMs: Long = 75 * 60_000L) {
    private enum class Freshness { CURRENT, STALE, UNAVAILABLE }

    private data class State(val msg: FogMessage, val assumeCurrent: Boolean = false)

    private val byCorridor = mutableMapOf<String, State>()

    /** Record a message and return the line to show (see [text]). */
    @Synchronized
    fun receive(corridorId: String, msg: FogMessage, nowMs: Long): String? {
        byCorridor[corridorId] = State(msg)
        return text(nowMs)
    }

    /** Older entry point (tests, replay): a reading that is current by definition. */
    @Synchronized
    fun update(corridorId: String, armed: Boolean, visibilityM: Int, airport: AirportReading? = null): String {
        byCorridor[corridorId] = State(FogMessage(armed = armed, forecastVisibilityM = visibilityM, airport = airport), assumeCurrent = true)
        return text(0L)!!
    }

    /** True only for a message that [receive] would show as current at `nowMs`: not unavailable, not stale, timestamps readable. */
    fun isCurrent(msg: FogMessage, nowMs: Long): Boolean = freshness(msg, nowMs) == Freshness.CURRENT

    /** The line for the clock reading `nowMs`, or null if no message has ever arrived. */
    @Synchronized
    fun text(nowMs: Long): String? {
        if (byCorridor.isEmpty()) return null
        val classified = byCorridor.values.map { it to (if (it.assumeCurrent) Freshness.CURRENT else freshness(it.msg, nowMs)) }
        val current = classified.filter { it.second == Freshness.CURRENT }.map { it.first.msg }
        if (current.isEmpty()) {
            return if (classified.all { it.second == Freshness.UNAVAILABLE }) "Fog status unavailable: no forecast or airport report"
            else "Fog data is out of date: check conditions yourself"
        }
        val worst = current.sortedWith(compareByDescending<FogMessage> { it.armed }.thenBy { it.forecastVisibilityM ?: it.airport?.visibilityM ?: Int.MAX_VALUE }).first()
        val a = worst.airport
        val forecast = worst.forecastVisibilityM
        return when {
            worst.armed && a != null && a.visibilityM < 1000 -> "Fog risk HIGH: airport ${a.station} sees ${a.visibilityM} m"
            worst.armed && forecast != null -> "Fog risk HIGH (forecast $forecast m)"
            worst.armed -> "Fog risk HIGH (no forecast)"
            a != null && forecast == null -> "Fog risk low (airport ${a.station} sees ${a.visibilityM} m; no forecast)"
            a != null -> "Fog risk low (airport ${a.station} sees ${a.visibilityM} m)"
            forecast != null -> "Fog risk low (forecast $forecast m)"
            else -> "Fog status unavailable: no forecast or airport report"
        }
    }

    private fun freshness(m: FogMessage, nowMs: Long): Freshness {
        if (m.unavailable) return Freshness.UNAVAILABLE
        val validAt = parse(m.validAt) ?: return Freshness.STALE            // missing or malformed: not current
        if (validAt > nowMs + FUTURE_SLACK_MS || nowMs - validAt > maxValidAgeMs) return Freshness.STALE
        if (m.issuedAt != null) {
            val issued = parse(m.issuedAt) ?: return Freshness.STALE
            if (issued > nowMs + FUTURE_SLACK_MS || nowMs - issued > maxAgeMs) return Freshness.STALE
        }
        return Freshness.CURRENT
    }

    private fun parse(iso: String?): Long? = iso?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }

    private companion object { const val FUTURE_SLACK_MS = 10 * 60_000L }
}
