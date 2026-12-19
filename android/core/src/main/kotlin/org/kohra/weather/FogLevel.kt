package org.kohra.weather

/**
 * Three fog levels for a visibility in metres, as the app words them. These cut-offs are the project owner's choice
 * (2026-12-20), not an official IMD scale: High below 200 m, Medium 200 to 500 m, Low 500 to 1000 m. At 1000 m or more there is
 * no fog level (the app says so, and never calls missing data "clear").
 */
enum class FogLevel(val label: String, val speedCapKmh: Int) {
    HIGH("High fog", 40), MEDIUM("Medium fog", 60), LOW("Low fog", 80);

    companion object {
        const val HIGH_BELOW_M = 200
        const val MEDIUM_BELOW_M = 500
        const val LOW_BELOW_M = 1000

        /** The level for a visibility, or null when there is no fog (1000 m or more) or the visibility is unknown. */
        fun of(visibilityM: Int?): FogLevel? = when {
            visibilityM == null || visibilityM < 0 -> null
            visibilityM < HIGH_BELOW_M -> HIGH
            visibilityM < MEDIUM_BELOW_M -> MEDIUM
            visibilityM < LOW_BELOW_M -> LOW
            else -> null
        }
    }
}
