package org.kohra.alert

import org.kohra.net.AirportReading
import org.kohra.net.CorridorFog
import org.kohra.ui.UiRules
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Fog with no stopped vehicle: the home screen gives an advisory, and never calls missing or old data clear. */
class FogAdvisoryTest {
    private val now = Instant.parse("2026-12-20T01:00:00Z").toEpochMilli()
    private fun iso(agoMin: Long) = Instant.ofEpochMilli(now - agoMin * 60_000).toString().replace("Z", "+00:00")
    private fun fog(forecast: Int, airport: Int? = null, receivedAgoMin: Long = 5, synthetic: Boolean = false) = CorridorFog(
        false, forecast, iso(10), airport?.let { AirportReading("VIDP", it, iso(20)) }, now - receivedAgoMin * 60_000,
        synthetic = synthetic, forecastVisibilityM = forecast,
    )

    @Test fun `forecast fog is advised as a forecast`() {
        assertEquals("Fog advisory: fog is forecast for this road. Slow down.", FogEvidence.advisory(fog(400), now))
    }

    @Test fun `airport fog names the airport and how far it is`() {
        val s = FogEvidence.advisory(fog(5000, airport = 300), now, airportName = "Delhi airport")
        assertEquals("Fog advisory: Delhi airport, about 55 km away, reports low visibility. Slow down.", s)
    }

    @Test fun `nothing received or too old is unknown, never clear`() {
        assertEquals("Fog on this road: unknown.", FogEvidence.advisory(null, now))
        assertEquals("Fog on this road: unknown.", FogEvidence.advisory(fog(400, receivedAgoMin = 90), now))
    }

    @Test fun `clear readings are not a promise of a clear road`() {
        val s = FogEvidence.advisory(fog(5000), now)
        assertEquals("No fog in the latest forecast or airport report.", s)
        assertFalse(s.contains("clear", ignoreCase = true))
    }

    @Test fun `a preview is labelled`() {
        assertTrue(FogEvidence.advisory(fog(400, synthetic = true), now).startsWith("TEST PREVIEW"))
    }

    @Test fun `a fix older than ten seconds means GPS is lost`() {
        assertFalse(UiRules.gpsLost(now - 9_000, now))
        assertTrue(UiRules.gpsLost(now - 11_000, now))
        assertTrue(UiRules.gpsLost(0, now))
    }
}
