package org.kohra.net

import org.json.JSONObject

/** Parsing of cloud-to-phone messages other than alerts (the fog message itself is [FogMessage], in FogForecasts.kt). A malformed message gives null; it never throws (FE-27). */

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
