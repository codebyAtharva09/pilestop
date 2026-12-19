package org.kohra.alert

import org.kohra.net.CorridorFog
import java.time.OffsetDateTime

/**
 * What a stopped-vehicle warning may say about fog. The stop and the fog are separate facts: a stop never proves fog, and
 * fog never proves why a vehicle stopped, so none of these sentences names a cause.
 */
enum class FogState { UNKNOWN, NO_CURRENT_EVIDENCE, FORECAST, AIRPORT_OBSERVED, DRIVER_REPORTED, CORROBORATED }

object FogEvidence {
    private const val LIMIT_M = 1000
    private const val RECEIVED_MAX_MS = 45 * 60_000L
    private const val FORECAST_HOUR_MAX_MS = 75 * 60_000L
    private const val OBSERVATION_MAX_MS = 2 * 3_600_000L
    private const val FUTURE_SLACK_MS = 10 * 60_000L
    /** Both corridors are 51 to 62 km from their airport (measured on the corridor files). */
    const val AIRPORT_DISTANCE_KM = 55

    /**
     * [fog] is the message for the corridor the driver is ON (null if off a supported road or nothing was received), never
     * another corridor's. [driverReports] is the number of distinct vehicles near the stop that reported fog (from the alert).
     * Old readings are ignored here even if they were current when they arrived.
     */
    fun assess(fog: CorridorFog?, driverReports: Int, nowMs: Long): FogState {
        val received = fog != null && nowMs - fog.receivedAtMs <= RECEIVED_MAX_MS
        val forecast = fog?.takeIf { received && within(it.validAt, nowMs, FORECAST_HOUR_MAX_MS) }?.forecastVisibilityM
        val observed = fog?.airport?.takeIf { received && within(it.observedAt, nowMs, OBSERVATION_MAX_MS) }?.visibilityM
        val forecastFog = forecast != null && forecast < LIMIT_M
        val airportFog = observed != null && observed < LIMIT_M
        val signals = listOf(forecastFog, airportFog, driverReports > 0).count { it }
        return when {
            signals >= 2 || driverReports >= 2 -> FogState.CORROBORATED
            driverReports == 1 -> FogState.DRIVER_REPORTED
            airportFog -> FogState.AIRPORT_OBSERVED
            forecastFog -> FogState.FORECAST
            forecast != null || observed != null -> FogState.NO_CURRENT_EVIDENCE
            else -> FogState.UNKNOWN
        }
    }

    /** The sentence under "Vehicles stopped ahead". [synthetic] marks an in-app preview so it can never pass as weather. */
    fun text(state: FogState, airportName: String? = null, synthetic: Boolean = false): String {
        val advice = "Slow down and increase your following distance."
        val line = when (state) {
            FogState.UNKNOWN -> "Fog conditions unknown."
            FogState.NO_CURRENT_EVIDENCE -> "No current fog evidence here. Why they stopped is not known."
            FogState.FORECAST -> "Fog is forecast for this area. $advice"
            FogState.AIRPORT_OBSERVED -> "${airportName ?: "The nearest airport"}, about $AIRPORT_DISTANCE_KM km away, reports low visibility. $advice"
            FogState.DRIVER_REPORTED -> "A driver has reported fog near the stop. $advice"
            FogState.CORROBORATED -> "Several signals point to fog near this stretch. $advice"
        }
        return if (synthetic) "TEST PREVIEW, not real weather: $line" else line
    }

    /**
     * The line for a supported road when no vehicle has stopped: fog evidence alone is an advisory, never a hazard.
     * Driver reports are only known from alerts, so none are counted here.
     */
    fun advisory(fog: CorridorFog?, nowMs: Long, airportName: String? = null): String {
        val line = when (assess(fog, 0, nowMs)) {
            FogState.UNKNOWN, FogState.DRIVER_REPORTED -> "Fog on this road: unknown."
            FogState.NO_CURRENT_EVIDENCE -> "No fog in the latest forecast or airport report."
            FogState.FORECAST -> "Fog advisory: fog is forecast for this road. Slow down."
            FogState.AIRPORT_OBSERVED ->
                "Fog advisory: ${airportName ?: "the nearest airport"}, about $AIRPORT_DISTANCE_KM km away, reports low visibility. Slow down."
            FogState.CORROBORATED -> "Fog advisory: forecast and airport both show low visibility. Slow down."
        }
        return if (fog?.synthetic == true) "TEST PREVIEW, not real weather: $line" else line
    }

    private fun within(iso: String?, nowMs: Long, maxAgeMs: Long): Boolean {
        val at = iso?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: return false
        return nowMs - at <= maxAgeMs && at - nowMs <= FUTURE_SLACK_MS
    }
}
