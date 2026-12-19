package org.kohra.alert

import org.kohra.net.Alert
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A full warning on screen and speaking must not be cut off or repainted amber by a caution about another stop. */
class AlertPriorityTest {
    private val t0 = 1_797_700_000_000
    private fun alert(id: String, incident: String, level: String, at: Long) =
        Alert(alertId = id, incidentId = incident, level = level, distanceBucketM = 1000, clipId = "x", t0 = at, t1 = at, t2 = at, t3 = at, expiresAt = at + 30_000, replay = false)

    @Test fun `a caution from another incident is dropped while a confirmed warning is showing`() {
        val h = AlertHandler()
        assertTrue(h.shouldPlay(alert("a", "one", "CONFIRMED", t0), t0))
        assertTrue(h.wouldCutOffWarning(alert("b", "two", "POSSIBLE", t0 + 5_000), t0 + 5_000))
    }

    @Test fun `the same caution plays once the warning has left the screen`() {
        val h = AlertHandler()
        h.shouldPlay(alert("a", "one", "CONFIRMED", t0), t0)
        assertFalse(h.wouldCutOffWarning(alert("b", "two", "POSSIBLE", t0 + 21_000), t0 + 21_000))
    }

    @Test fun `a second confirmed warning still plays at once`() {
        val h = AlertHandler()
        h.shouldPlay(alert("a", "one", "CONFIRMED", t0), t0)
        assertFalse(h.wouldCutOffWarning(alert("c", "three", "CONFIRMED", t0 + 2_000), t0 + 2_000))
    }
}
