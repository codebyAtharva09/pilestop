package org.kohra

import org.json.JSONObject
import org.kohra.TestFixtures.fixes
import org.kohra.TestFixtures.repeat
import org.kohra.detect.Exclusions
import org.kohra.detect.StopConfig
import org.kohra.detect.StopDetector
import org.kohra.net.Publisher
import org.kohra.net.Topics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PipelineTest {
    private class Recorder : Publisher {
        val sent = mutableListOf<Triple<String, JSONObject, Int>>()
        override fun publish(topic: String, json: String, qos: Int) { sent += Triple(topic, JSONObject(json), qos) }
    }

    private val device = "ap-south-1:dev"
    private fun pipeline(rec: Recorder, replay: Boolean = false, excl: Exclusions? = null) = Pipeline(
        device, "BUS", rec, StopDetector(StopConfig()) { la, lo -> excl?.isExcluded(la, lo) ?: false }, { replay },
    )

    private val hardStop = repeat(75f, 13) + listOf(40f, 20f, 8f)

    @Test fun `every fix publishes one position at QoS 0 on the basic-ingest topic`() {
        val rec = Recorder()
        val p = pipeline(rec)
        fixes(repeat(70f, 3)).forEach(p::onFix)
        assertEquals(3, rec.sent.size)
        assertTrue(rec.sent.all { it.first == "\$aws/rules/kohra_pos/v1/$device" && it.third == 0 })
    }

    @Test fun `position carries at most 5 earlier fixes`() {
        val rec = Recorder()
        val p = pipeline(rec)
        fixes(repeat(70f, 12)).forEach(p::onFix)
        assertEquals(5, rec.sent.last().second.getJSONArray("recent").length())
    }

    @Test fun `a hard stop publishes exactly one stop event at QoS 1`() {
        val rec = Recorder()
        val p = pipeline(rec)
        fixes(hardStop + repeat(0f, 20)).forEach(p::onFix)
        val stops = rec.sent.filter { it.first == Topics.stop(device) }
        assertEquals(1, stops.size)
        assertEquals(1, stops[0].third)
        assertEquals("DROP_4S", stops[0].second.getString("rule"))
        assertEquals(1, p.stopsPublished)
    }

    @Test fun `replay mode marks every message`() {
        val rec = Recorder()
        val p = pipeline(rec, replay = true)
        fixes(hardStop).forEach(p::onFix)
        assertTrue(rec.sent.all { it.second.getBoolean("replay") })
    }

    @Test fun `a stop in an exclusion zone publishes no stop event`() {
        val geo = """{"features":[{"type":"Feature","properties":{"kind":"toll"},"geometry":{"type":"Point","coordinates":[77.0034,28.1012]}}]}"""
        val rec = Recorder()
        val p = pipeline(rec, excl = Exclusions.fromGeoJson(geo))
        fixes(hardStop).forEach(p::onFix)
        assertEquals(0, rec.sent.count { it.first == Topics.stop(device) })
    }

    @Test fun `SOS is refused while moving and sent when stopped`() {
        val rec = Recorder()
        val p = pipeline(rec)
        assertFalse(p.sos())                                   // no fix yet
        fixes(repeat(60f, 3)).forEach(p::onFix)
        assertFalse(p.sos())
        fixes(repeat(0f, 3), startTs = TestFixtures.T0 + 10_000).forEach(p::onFix)
        assertTrue(p.sos())
        val sos = rec.sent.last()
        assertEquals("SOS", sos.second.getString("type"))
        assertEquals(1, sos.third)
    }

    @Test fun `topics follow the TRD`() {
        assertEquals("kohra/alert/x", Topics.alert("x"))
        assertEquals("kohra/control/x", Topics.control("x"))
        assertEquals("\$aws/rules/kohra_ack/v1/x", Topics.ack("x"))
        assertEquals("kohra/fog/dme-nuh", Topics.fog("dme-nuh"))
    }

    @Test fun `exclusion check uses 150 m`() {
        val geo = """{"features":[{"type":"Feature","properties":{"kind":"toll"},"geometry":{"type":"Point","coordinates":[77.0,28.0]}}]}"""
        val e = Exclusions.fromGeoJson(geo)
        assertTrue(e.isExcluded(28.0010, 77.0))      // about 111 m
        assertFalse(e.isExcluded(28.0020, 77.0))     // about 222 m
    }
}
