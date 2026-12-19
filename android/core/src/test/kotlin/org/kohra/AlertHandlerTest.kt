package org.kohra

import org.kohra.alert.AlertHandler
import org.kohra.net.Alert
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AlertHandlerTest {
    private val base = Alert("a1", "i1", "CONFIRMED", 1000, "confirmed_1000", 100, 110, 120, 130, 130 + 30_000)

    @Test fun `CONFIRMED plays the generic spoken warning, never a point distance`() {
        assertEquals("confirmed_generic", AlertHandler().clipFor(base))
    }

    @Test fun `every bucket maps to the same generic clip`() {
        val h = AlertHandler()
        for (b in listOf(500, 1000, 2000, 3000)) assertEquals("confirmed_generic", h.clipFor(base.copy(distanceBucketM = b)))
    }

    @Test fun `POSSIBLE is the chime only`() {
        val p = base.copy(level = "POSSIBLE", clipId = "possible_chime")
        val h = AlertHandler()
        assertEquals("possible_chime", h.clipFor(p))
        assertFalse(h.hasVoice(p))
        assertTrue(h.hasVoice(base))
    }

    @Test fun `an unexpected bucket still gets the generic clip`() {
        assertEquals("confirmed_generic", AlertHandler().clipFor(base.copy(distanceBucketM = 1200)))
        assertEquals("confirmed_generic", AlertHandler().clipFor(base.copy(distanceBucketM = 9000)))
    }

    @Test fun `an alert received after expiresAt never plays (lost connection while driving)`() {
        val h = AlertHandler()
        assertFalse(h.shouldPlay(base, base.expiresAt + 1))
        assertTrue(h.shouldPlay(base, base.expiresAt))
    }

    @Test fun `a legitimate update plays even though a repeat of the earlier alertId does not`() {
        val h = AlertHandler()
        val possible = base.copy(alertId = "p1", level = "POSSIBLE", clipId = "possible_chime")
        val confirmed = base.copy(alertId = "c1", level = "CONFIRMED")
        assertTrue(h.shouldPlay(possible, 200))                 // the chime
        assertFalse(h.shouldPlay(possible, 210))                // a retry of the same chime: silent
        assertTrue(h.shouldPlay(confirmed, 220))                // the upgrade has a new alertId: it plays
        assertFalse(h.shouldPlay(confirmed, 230))               // and its own repeat does not
    }

    @Test fun `a late POSSIBLE chime after the CONFIRMED warning is dropped, and another incident is unaffected`() {
        val h = AlertHandler()
        assertTrue(h.shouldPlay(base.copy(alertId = "c1", incidentId = "i1", level = "CONFIRMED"), 200))
        assertFalse(h.shouldPlay(base.copy(alertId = "p-late", incidentId = "i1", level = "POSSIBLE", clipId = "possible_chime"), 210))
        assertTrue(h.shouldPlay(base.copy(alertId = "p-other", incidentId = "i2", level = "POSSIBLE", clipId = "possible_chime"), 220))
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
        assertEquals(listOf("possible_chime", "confirmed_generic", "confirmed_500", "confirmed_1000", "confirmed_2000", "confirmed_3000", "confirmed_500_hi", "confirmed_1000_hi", "confirmed_2000_hi", "confirmed_3000_hi"), AlertHandler.CLIPS)
    }

    @Test fun `the Hindi voice uses its own clips, and the chime has no language`() {
        val h = AlertHandler()
        for (b in listOf(500, 1000, 2000, 3000)) {
            assertEquals("confirmed_$b", h.clipFor(base.copy(distanceBucketM = b), pointDistance = true))                       // English is the default
            assertEquals("confirmed_$b", h.clipFor(base.copy(distanceBucketM = b), "en", pointDistance = true))
            assertEquals("confirmed_${b}_hi", h.clipFor(base.copy(distanceBucketM = b), "hi", pointDistance = true))
        }
        assertEquals("possible_chime", h.clipFor(base.copy(level = "POSSIBLE"), "hi"))
        assertEquals("confirmed_2000", h.clipFor(base.copy(distanceBucketM = 2000), "anything else", pointDistance = true))    // an unknown language falls back to English
    }

    @Test fun `every clip the app can ask for is listed, in both languages`() {
        for (b in AlertHandler.BUCKETS) {
            assertEquals(true, "confirmed_$b" in AlertHandler.CLIPS)
            assertEquals(true, "confirmed_${b}_hi" in AlertHandler.CLIPS)
        }
    }
}
