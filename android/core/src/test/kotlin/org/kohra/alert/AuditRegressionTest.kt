package org.kohra.alert

import org.json.JSONObject
import org.kohra.Pipeline
import org.kohra.detect.StopConfig
import org.kohra.detect.StopDetector
import org.kohra.model.Fix
import org.kohra.net.FogMessage
import org.kohra.net.Publisher
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AuditRegressionTest {
    @Test fun `dense fog is high risk even when the server's morning gate is closed`() {
        val m = FogMessage.fromJson("""{"armed":false,"forecastVisibilityM":50,"visibilityM":50,"validAt":"2026-12-19T09:00:00+05:30"}""")!!
        assertTrue(m.armed)
        assertEquals(false, FogMessage.fromJson("""{"armed":false,"forecastVisibilityM":1000,"visibilityM":1000}""")!!.armed)
    }

    @Test fun `an SOS after standing still carries the last moving heading`() {
        val sent = mutableListOf<Pair<String, String>>()
        val out = object : Publisher { override fun publish(topic: String, json: String, qos: Int) { sent += topic to json } }
        val p = Pipeline("d", "CAR", out, StopDetector(StopConfig()) { _, _ -> false }, { false })
        p.onFix(Fix(1_000, 28.1, 77.0, 8f, 40f, 12f, 100))
        repeat(12) { p.onFix(Fix(2_000L + it * 1000, 28.1001, 77.0, 8f, 0f, null, 100)) }
        assertTrue(p.sos())
        val trace = JSONObject(sent.last().second).getJSONArray("trace")
        for (i in 0 until trace.length()) assertEquals(12.0, trace.getJSONObject(i).getDouble("headingDeg"))
    }
}
