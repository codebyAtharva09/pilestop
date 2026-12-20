package org.kohra.alert

import org.kohra.weather.FogLevel

/**
 * What the app says, as lists of clip names (res/raw holds one file per name and language: `warn_stopped_en`, `warn_stopped_hi`, ...).
 *
 * Distances are spoken only from a LIVE distance worked out on the phone from the hazard's position (see HazardGuidance): never from the
 * backend's coarse distance range, which stays unspoken (the generic [WARN_STOPPED] clip says no distance).
 */
object VoicePlan {
    const val WARN_STOPPED = "warn_stopped"
    const val WARN_STOPPED_DIST = "warn_stopped_dist"
    const val STOP_NOW = "stop_now"
    const val SLOW_DOWN = "slow_down"
    const val FOG_CARE = "fog_care"
    const val GPS_LOST = "gps_lost"
    const val GPS_BACK = "gps_back"
    const val LANG_EN = "en"
    const val LANG_HI = "hi"

    /** Distances (metres) that have a clip, farthest first. */
    val MILESTONES = listOf(2000, 1000, 500, 300, 150, 100, 50)
    const val MIN_WINDOW_M = 60.0

    fun milestoneClip(m: Int): String = when (m) {
        2000 -> "d_2km"; 1000 -> "d_1km"; 500 -> "d_500"; 300 -> "d_300"; 150 -> "d_150"; 100 -> "d_100"; else -> "d_50"
    }

    /**
     * The milestone to announce now, or null: the nearest one at or beyond the driver, not said yet, when the driver is at it or inside it by
     * at most 15 % (never less than [MIN_WINDOW_M] m, as a fast driver passes a short window between two fixes). So "five hundred metres ahead"
     * is never said at 700 m, and "three hundred" is still said at 250 m if no fix fell closer to it.
     */
    fun milestoneDue(distanceM: Int, announced: Set<Int>): Int? =
        MILESTONES.filter { it >= distanceM }.minOrNull()?.takeIf { it !in announced && distanceM >= it - maxOf(it * 0.15, MIN_WINDOW_M) }

    /** "Warning. Stopped vehicle" + "five hundred metres ahead", then "Stop now" at the vehicle or "Slow down" when over the advised speed. */
    fun liveWarning(milestone: Int, stop: Boolean, tooFast: Boolean, withOpener: Boolean = true): List<String> = buildList {
        // a fast driver is given the next distance before the last one has finished: then only the distance is said, not the opening words again
        if (withOpener) add(WARN_STOPPED_DIST)
        add(milestoneClip(milestone))
        if (stop) add(STOP_NOW) else if (tooFast) add(SLOW_DOWN)
    }

    fun fogLevel(level: FogLevel): String = when (level) { FogLevel.HIGH -> "fog_high"; FogLevel.MEDIUM -> "fog_medium"; FogLevel.LOW -> "fog_low" }

    /** The raw resource name for a clip: the app speaks Hindi only, whatever [lang] says. */
    fun resource(clip: String, @Suppress("UNUSED_PARAMETER") lang: String = LANG_HI): String = "${clip}_$LANG_HI"

    /** Every clip name the app can ask for (the raw folder must hold each in Hindi). */
    val ALL_CLIPS: List<String> = listOf(WARN_STOPPED, WARN_STOPPED_DIST, STOP_NOW, SLOW_DOWN, "rec_speed", "kmph", FOG_CARE, GPS_LOST, GPS_BACK, "km_ahead", "soft_slow") +
        MILESTONES.map(::milestoneClip) + FogLevel.values().map(::fogLevel)
}
