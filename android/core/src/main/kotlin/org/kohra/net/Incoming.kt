package org.kohra.net

import org.json.JSONObject

/** Parsing of cloud-to-phone messages other than alerts. A malformed message gives null; it never throws (FE-27). */
object FogMessage {
    /**
     * A fog message as the phone shows it. Null when there is no visibility: that is not a forecast of 0 m, so it is neither shown as dense fog
     * nor as clear. The armed flag is kept as received but never decides the risk (FE-01).
     */
    fun parse(json: String, receivedAtMs: Long): CorridorFog? = runCatching {
        val j = JSONObject(json)
        if (!j.has("visibilityM") || j.isNull("visibilityM")) return null
        val airport = j.optJSONObject("observed")
            ?.let { AirportReading(it.optString("station"), it.optInt("visibilityM"), it.optString("observedAt").ifEmpty { null }) }
            ?.takeIf { it.station.isNotEmpty() }
        CorridorFog(j.optBoolean("armed"), j.getInt("visibilityM"), j.optString("validAt"), airport, receivedAtMs)
    }.getOrNull()
}

/** The latest fog message per corridor: a message for a corridor replaces that corridor's earlier one and leaves the other corridors alone. */
object CorridorFogs {
    fun replace(current: Map<String, CorridorFog>, corridorId: String, fog: CorridorFog): Map<String, CorridorFog> = current + (corridorId to fog)
}

data class ReplayCommand(val trialId: String, val traceId: String, val startAtMs: Long)

object ControlMessage {
    /** The START_REPLAY command, or null for anything else, including malformed or incomplete messages. */
    fun parseReplay(json: String): ReplayCommand? = runCatching {
        val j = JSONObject(json)
        if (j.optString("cmd") != "START_REPLAY") return null
        ReplayCommand(j.getString("trialId"), j.getString("traceId"), j.getLong("startAtMs"))
    }.getOrNull()
}
