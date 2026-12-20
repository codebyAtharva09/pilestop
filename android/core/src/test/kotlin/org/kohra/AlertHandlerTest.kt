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

    @Test fun `a soft chime may not cut off a warning that is still speaking`() {
        val h = AlertHandler()
        val soft = base.copy(level = "POSSIBLE", clipId = "possible_chime")
        assertTrue(h.wouldCutOffWarning(soft, voiceActive = true))
        assertFalse(h.wouldCutOffWarning(soft, voiceActive = false))
        assertFalse(h.wouldCutOffWarning(base, voiceActive = true))   // a confirmed warning is let through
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

    @Test fun `the clip list matches the clip script and the files in res raw`() {
        assertEquals(listOf("possible_chime", "confirmed_generic"), AlertHandler.CLIPS)
    }
}
