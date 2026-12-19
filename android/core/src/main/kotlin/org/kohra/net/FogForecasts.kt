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

/**
 * The latest fog state of each road, shown as one line: the foggier road wins (a road whose gate is armed first,
 * then the lower visibility), so the text does not depend on which message arrived last. The line says where the
 * number comes from: a real airport measurement, or the Open-Meteo forecast.
 */
class FogForecasts {
    private data class State(val armed: Boolean, val visibilityM: Int, val airport: AirportReading?)

    private val byCorridor = mutableMapOf<String, State>()

    @Synchronized
    fun update(corridorId: String, armed: Boolean, visibilityM: Int, airport: AirportReading? = null): String {
        byCorridor[corridorId] = State(armed, visibilityM, airport)
        val worst = byCorridor.values.sortedWith(compareByDescending<State> { it.armed }.thenBy { it.visibilityM }).first()
        val a = worst.airport
        return when {
            worst.armed && a != null && a.visibilityM < 1000 -> "Fog risk HIGH: airport ${a.station} sees ${a.visibilityM} m"
            worst.armed -> "Fog risk HIGH (forecast ${worst.visibilityM} m)"
            a != null -> "Fog risk low (airport ${a.station} sees ${a.visibilityM} m)"
            else -> "Fog risk low (forecast ${worst.visibilityM} m)"
        }
    }
}
