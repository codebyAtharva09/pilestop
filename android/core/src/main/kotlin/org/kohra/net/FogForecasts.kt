package org.kohra.net

/**
 * The latest forecast of each road, shown as one line: the foggier road wins (a road whose fog gate is
 * armed first, then the lower visibility), so the text does not depend on which message arrived last.
 */
class FogForecasts {
    private data class Forecast(val armed: Boolean, val visibilityM: Int)

    private val byCorridor = mutableMapOf<String, Forecast>()

    @Synchronized
    fun update(corridorId: String, armed: Boolean, visibilityM: Int): String {
        byCorridor[corridorId] = Forecast(armed, visibilityM)
        val worst = byCorridor.values.sortedWith(compareByDescending<Forecast> { it.armed }.thenBy { it.visibilityM }).first()
        return if (worst.armed) "Fog risk HIGH (Open-Meteo, ${worst.visibilityM} m)" else "Fog risk low (forecast ${worst.visibilityM} m)"
    }
}
