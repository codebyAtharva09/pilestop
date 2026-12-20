package org.kohra.detect

import org.json.JSONObject

/** Thresholds of the stop rule (TRD 7.3). The values live in shared/config/defaults.json. */
data class StopConfig(
    val preSpeedKmh: Double = 50.0,
    val preHoldS: Double = 10.0,
    val dropToKmh: Double = 10.0,
    val dropWithinS: Double = 4.0,
    val holdFromKmh: Double = 40.0,
    val holdToKmh: Double = 5.0,
    val holdS: Double = 10.0,
    val maxAccM: Double = 30.0,
    val maxFixAgeS: Double = 10.0,
    val consecutiveGoodFixes: Int = 2,
    val exclusionRadiusM: Double = 150.0,
    val cooldownS: Double = 120.0,
    /** How many slow fixes in a row a drop needs: one glitched speed reading (80, 0, 80) must not count as a stop. Not in the shared file (the backend does not use it). */
    val slowFixesNeeded: Int = 2,
) {
    companion object {
        /** Reads the shared defaults.json; keys that are missing keep the built-in default. */
        fun fromJson(text: String): StopConfig {
            val j = JSONObject(text)
            val d = StopConfig()
            fun num(k: String, def: Double) = if (j.has(k)) j.getDouble(k) else def
            return StopConfig(
                preSpeedKmh = num("preSpeedKmh", d.preSpeedKmh),
                preHoldS = num("preHoldS", d.preHoldS),
                dropToKmh = num("dropToKmh", d.dropToKmh),
                dropWithinS = num("dropWithinS", d.dropWithinS),
                holdFromKmh = num("holdFromKmh", d.holdFromKmh),
                holdToKmh = num("holdToKmh", d.holdToKmh),
                holdS = num("holdS", d.holdS),
                maxAccM = num("maxAccM", d.maxAccM),
                maxFixAgeS = num("maxFixAgeS", d.maxFixAgeS),
                consecutiveGoodFixes = if (j.has("consecutiveGoodFixes")) j.getInt("consecutiveGoodFixes") else d.consecutiveGoodFixes,
                exclusionRadiusM = num("exclusionRadiusM", d.exclusionRadiusM),
                cooldownS = num("cooldownS", d.cooldownS),
                slowFixesNeeded = d.slowFixesNeeded,
            )
        }
    }
}
