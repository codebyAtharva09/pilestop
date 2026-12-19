package org.kohra.alert

import org.kohra.FogReport
import org.kohra.net.AirportReading
import org.kohra.net.Alert
import org.kohra.net.CorridorFog
import org.kohra.net.FogMessage
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FogEvidenceTest {
    private val now = Instant.parse("2026-12-19T01:00:00Z").toEpochMilli()
    private fun iso(agoMin: Long) = Instant.ofEpochMilli(now - agoMin * 60_000).toString().replace("Z", "+00:00")
    private fun fog(forecast: Int?, airport: Int? = null, observedAgoMin: Long? = 20, receivedAgoMin: Long = 5) = CorridorFog(
        false, forecast ?: airport ?: 5000, iso(10), airport?.let { AirportReading("VIDP", it, observedAgoMin?.let(::iso)) },
        now - receivedAgoMin * 60_000, forecastVisibilityM = forecast,
    )
    private fun state(f: CorridorFog?, drivers: Int = 0) = FogEvidence.assess(f, drivers, now)

    @Test fun `each source alone keeps its own name`() {
        assertEquals(FogState.FORECAST, state(fog(400)))
        assertEquals(FogState.AIRPORT_OBSERVED, state(fog(5000, airport = 300)))
        assertEquals(FogState.DRIVER_REPORTED, state(fog(5000), drivers = 1))
        assertEquals(FogState.DRIVER_REPORTED, state(null, drivers = 1))
    }

    @Test fun `two signals or two vehicles are corroboration`() {
        assertEquals(FogState.CORROBORATED, state(fog(400, airport = 300)))
        assertEquals(FogState.CORROBORATED, state(fog(400), drivers = 1))
        assertEquals(FogState.CORROBORATED, state(null, drivers = 2))
    }

    @Test fun `no data is unknown, clear data is no evidence`() {
        assertEquals(FogState.UNKNOWN, state(null))
        assertEquals(FogState.NO_CURRENT_EVIDENCE, state(fog(5000)))
    }

    @Test fun `old or undated readings are never evidence`() {
        assertEquals(FogState.UNKNOWN, state(fog(400, receivedAgoMin = 90)))
        assertEquals(FogState.UNKNOWN, state(fog(null, airport = 300, observedAgoMin = 150)))
        assertEquals(FogState.UNKNOWN, state(fog(null, airport = 300, observedAgoMin = null)))
    }

    @Test fun `no sentence claims why the vehicles stopped, and a preview says so`() {
        FogState.values().forEach { assertFalse(FogEvidence.text(it).contains("because", ignoreCase = true)) }
        assertTrue(FogEvidence.text(FogState.AIRPORT_OBSERVED, "Delhi airport").contains("about 55 km"))
        assertTrue(FogEvidence.text(FogState.FORECAST, synthetic = true).startsWith("TEST PREVIEW"))
    }

    @Test fun `the parser keeps the observation time and never invents a zero visibility`() {
        val m = FogMessage.fromJson("""{"armed":true,"visibilityM":300,"forecastVisibilityM":900,"observed":{"station":"VIDP","visibilityM":300,"observedAt":"2026-12-19T00:30:00.000Z"}}""")!!
        assertEquals("2026-12-19T00:30:00.000Z", m.airport?.observedAt)
        assertNull(FogMessage.fromJson("""{"armed":false,"observed":{"station":"VIDP"}}""")!!.airport)
    }

    @Test fun `a fog report remembers where it was made and lasts 30 minutes`() {
        FogReport.clear()
        assertNull(FogReport.active(now))
        FogReport.mark(now, 28.1, 77.0)
        assertEquals(FogReport.Report(now, 28.1, 77.0), FogReport.active(now + 60_000))
        assertNull(FogReport.active(now + FogReport.WINDOW_MS + 1))
        FogReport.clear()
    }

    @Test fun `the alert carries how many vehicles reported fog`() {
        val j = """{"alertId":"a","incidentId":"i","level":"CONFIRMED","distanceBucketM":1000,"clipId":"c","t0":1,"t1":2,"t2":3,"t3":4,"expiresAt":5,"fogReports":2}"""
        assertEquals(2, Alert.parse(j).fogReports)
        assertEquals(0, Alert.parse(j.replace(""","fogReports":2""", "")).fogReports)
    }
}
