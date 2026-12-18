package org.kohra

import org.json.JSONObject
import org.kohra.TestFixtures.fix
import org.kohra.TestFixtures.fixes
import org.kohra.TestFixtures.sharedJson
import org.kohra.TestFixtures.repeat
import org.kohra.detect.StopEvent
import org.kohra.net.Alert
import org.kohra.net.Messages
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MessagesTest {
    private val device = "ap-south-1:11111111-2222-3333-4444-555555555555"
    private fun keys(j: JSONObject): Set<String> = j.keySet()

    private val recent = fixes(repeat(70f, 8))
    private val alert = Alert.parse(TestFixtures.sharedText("fixtures/alert.json"))

    @Test fun `position has exactly the fields of the shared fixture`() {
        val m = JSONObject(Messages.position(recent.last(), recent, device, true, "BUS", false, corridorHint = "dme-nuh"))
        assertEquals(keys(sharedJson("fixtures/position.json")), keys(m))
    }

    @Test fun `position expiresAt is ts_1000 plus 300 and recent has at most 5 items`() {
        val f = fix(ts = 1_766_030_400_123)
        val m = JSONObject(Messages.position(f, recent, device, true, "CAR", false))
        assertEquals(1_766_030_400L + 300, m.getLong("expiresAt"))
        assertEquals(5, m.getJSONArray("recent").length())
        assertEquals(1_766_030_400_123, m.getLong("ts"))
    }

    @Test fun `position geohash5 is computed in the builder`() {
        val m = JSONObject(Messages.position(fix(), recent, device, true, "CAR", false))
        assertEquals(5, m.getString("geohash5").length)
    }

    @Test fun `a missing heading is an explicit null`() {
        val m = JSONObject(Messages.position(fix(heading = null), emptyList(), device, false, "CAR", true))
        assertTrue(m.isNull("headingDeg"))
        assertTrue(m.has("headingDeg"))
        assertTrue(m.getBoolean("replay"))
    }

    @Test fun `stop has exactly the fields of the shared fixture`() {
        val f = recent.last()
        val m = JSONObject(Messages.stop(StopEvent("DROP_4S", f, recent), device, 1_766_030_401_000, false))
        assertEquals(keys(sharedJson("fixtures/stop.json")), keys(m))
        assertEquals("STOP", m.getString("type"))
        assertEquals("DROP_4S", m.getString("rule"))
    }

    @Test fun `a stop trace has at most 10 fixes`() {
        val long = fixes(repeat(70f, 30))
        val m = JSONObject(Messages.stop(StopEvent("HOLD_10S", long.last(), long), device, 1L, false))
        assertEquals(10, m.getJSONArray("trace").length())
    }

    @Test fun `SOS is a stop message of type SOS without a rule`() {
        val m = JSONObject(Messages.sos(recent.last(), recent, device, 5L, false))
        assertEquals("SOS", m.getString("type"))
        assertTrue(!m.has("rule"))
    }

    @Test fun `ack has exactly the fields of the shared fixture`() {
        val m = JSONObject(Messages.ack(alert, device, 1_766_030_401_890, -42, "4G", "T017"))
        assertEquals(keys(sharedJson("fixtures/ack.json")), keys(m))
        assertEquals(-42, m.getLong("clockOffsetMs"))
    }

    @Test fun `ack without a clock offset serialises clockOffsetMs as null`() {
        val text = Messages.ack(alert, device, 1_766_030_401_890, null, "4G", null)
        assertTrue(text.contains("\"clockOffsetMs\":null"), text)
        assertTrue(JSONObject(text).isNull("trialId"))
    }

    @Test fun `ack copies t0 to t3 from the alert and takes t4 as given`() {
        val m = JSONObject(Messages.ack(alert, device, 99, 0, "4G", "T1"))
        assertEquals(listOf(alert.t0, alert.t1, alert.t2, alert.t3, 99L), listOf("t0", "t1", "t2", "t3", "t4").map { m.getLong(it) })
    }

    @Test fun `the alert fixture parses`() {
        assertEquals("CONFIRMED", alert.level)
        assertEquals(1000, alert.distanceBucketM)
        assertEquals(alert.t3 + 30_000, alert.expiresAt)
        assertEquals(false, alert.replay)
    }
}
