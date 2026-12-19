package org.kohra.net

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
)
