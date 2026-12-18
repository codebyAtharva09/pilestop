package org.kohra

import org.kohra.alert.AlertHandler
import org.kohra.net.Alert
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AlertHandlerTest {
    private val base = Alert("a1", "i1", "CONFIRMED", 1000, "confirmed_1000", 100, 110, 120, 130, 130 + 30_000)

    @Test fun `CONFIRMED with bucket 1000 plays confirmed_1000`() {
        assertEquals("confirmed_1000", AlertHandler().clipFor(base))
    }

    @Test fun `every bucket maps to its clip`() {
        val h = AlertHandler()
        for (b in listOf(500, 1000, 2000, 3000)) assertEquals("confirmed_$b", h.clipFor(base.copy(distanceBucketM = b)))
    }

    @Test fun `POSSIBLE is the chime only`() {
        val p = base.copy(level = "POSSIBLE", clipId = "possible_chime")
        val h = AlertHandler()
        assertEquals("possible_chime", h.clipFor(p))
        assertFalse(h.hasVoice(p))
        assertTrue(h.hasVoice(base))
    }

    @Test fun `an unexpected bucket falls back to the nearest clip we have`() {
        assertEquals("confirmed_1000", AlertHandler().clipFor(base.copy(distanceBucketM = 1200)))
        assertEquals("confirmed_3000", AlertHandler().clipFor(base.copy(distanceBucketM = 9000)))
    }

    @Test fun `an alert received after expiresAt never plays (lost connection while driving)`() {
        val h = AlertHandler()
        assertFalse(h.shouldPlay(base, base.expiresAt + 1))
        assertTrue(h.shouldPlay(base, base.expiresAt))
    }

    @Test fun `a stale alert does not use up its id`() {
        val h = AlertHandler()
        h.shouldPlay(base, base.expiresAt + 5)
        assertTrue(h.shouldPlay(base, base.expiresAt - 5))
    }

    @Test fun `the same alertId received twice plays once`() {
        val h = AlertHandler()
        assertTrue(h.shouldPlay(base, 200))
        assertFalse(h.shouldPlay(base, 201))
    }

    @Test fun `a replay alert never plays on a real-mode phone and the reverse`() {
        var replayMode = false
        val h = AlertHandler { replayMode }
        assertFalse(h.shouldPlay(base.copy(alertId = "r1", replay = true), 200))
        replayMode = true
        assertFalse(h.shouldPlay(base.copy(alertId = "r2", replay = false), 200))
        assertTrue(h.shouldPlay(base.copy(alertId = "r3", replay = true), 200))
    }

    @Test fun `the clip list matches the Polly script`() {
        assertEquals(listOf("possible_chime", "confirmed_500", "confirmed_1000", "confirmed_2000", "confirmed_3000", "confirmed_500_hi", "confirmed_1000_hi", "confirmed_2000_hi", "confirmed_3000_hi"), AlertHandler.CLIPS)
    }

    @Test fun `the Hindi voice uses its own clips, and the chime has no language`() {
        val h = AlertHandler()
        for (b in listOf(500, 1000, 2000, 3000)) {
            assertEquals("confirmed_$b", h.clipFor(base.copy(distanceBucketM = b)))                       // English is the default
            assertEquals("confirmed_$b", h.clipFor(base.copy(distanceBucketM = b), "en"))
            assertEquals("confirmed_${b}_hi", h.clipFor(base.copy(distanceBucketM = b), "hi"))
        }
        assertEquals("possible_chime", h.clipFor(base.copy(level = "POSSIBLE"), "hi"))
        assertEquals("confirmed_2000", h.clipFor(base.copy(distanceBucketM = 2000), "anything else"))    // an unknown language falls back to English
    }

    @Test fun `every clip the app can ask for is listed, in both languages`() {
        for (b in AlertHandler.BUCKETS) {
            assertEquals(true, "confirmed_$b" in AlertHandler.CLIPS)
            assertEquals(true, "confirmed_${b}_hi" in AlertHandler.CLIPS)
        }
    }
}
