package org.kohra

import org.kohra.geo.LimitedDetail
import org.kohra.geo.RoadAhead
import org.kohra.location.LocationGuard
import org.kohra.nav.MuteAudit
import org.kohra.nav.NavVoicePolicy
import org.kohra.nav.Corridors
import org.kohra.ui.UiRules
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Phase 2.7: adaptive tilt, the limited-detail notice, the location-source guard and the navigation voice policy. */
class PhaseTwoSevenTest {
    @Test fun `tilt is flatter in town, steeper on a fast road, flatter at a turn and over thin map detail`() {
        val town = UiRules.drivePitch(30f, null, false)
        val fast = UiRules.drivePitch(90f, null, false)
        assertTrue(town in 45.0..50.0, "city $town"); assertTrue(fast in 50.0..60.0, "highway $fast")
        assertTrue(UiRules.drivePitch(60f, null, false) in town..fast, "rises with speed")
        assertTrue(UiRules.drivePitch(90f, 120.0, false) in 40.0..45.0, "at a turn")
        assertEquals(fast, UiRules.drivePitch(90f, 900.0, false), "a far turn changes nothing")
        assertTrue(UiRules.drivePitch(90f, null, true) <= 40.0, "thin map detail")
        assertTrue(UiRules.drivePitch(90f, null, true) >= 30.0)
    }

    @Test fun `the tilt never jumps between neighbouring speeds or distances`() {
        var last = UiRules.drivePitch(0f, null, false)
        for (v in 1..120) { val p = UiRules.drivePitch(v.toFloat(), null, false); assertTrue(Math.abs(p - last) <= 1.0, "speed $v"); last = p }
        last = UiRules.drivePitch(90f, 1000.0, false)
        for (m in 999 downTo 0 step 10) { val p = UiRules.drivePitch(90f, m.toDouble(), false); assertTrue(Math.abs(p - last) <= 1.0, "at $m m"); last = p }
    }

    @Test fun `the limited-detail notice applies on the DME-Nuh corridor only`() {
        val lines = mapOf("dme-nuh" to Corridors.lines(File(TestFixtures.dataDir, "corridors/dme-nuh.geojson").readText()))
        val on = lines.getValue("dme-nuh").first().let { it[it.size / 2] }
        assertTrue(LimitedDetail.applies(on, lines))
        assertFalse(LimitedDetail.applies(RoadAhead.Point(28.4956, 77.0882), lines), "Gurugram is not on it")
        assertFalse(LimitedDetail.applies(null, lines))
        assertTrue("approximate" in LimitedDetail.NOTICE.lowercase() && "limited map detail" in LimitedDetail.NOTICE.lowercase())
    }

    @Test fun `a release run takes every fix, a test run never a real one`() {
        val release = LocationGuard(simulatedOnly = false, latch = false)
        assertTrue(release.accept(false, false)); assertTrue(release.accept(true, false))
        val strict = LocationGuard(simulatedOnly = true, latch = true)
        assertFalse(strict.accept(false, false), "a real fix is dropped even before any test fix"); assertTrue(strict.accept(true, false))
        val latch = LocationGuard(simulatedOnly = false, latch = true)
        assertTrue(latch.accept(false, false), "before any test fix there is nothing to compare with")
        assertTrue(latch.accept(true, false)); assertFalse(latch.accept(false, false), "after a test fix a real one is dropped")
        assertEquals(1, latch.dropped)
    }

    @Test fun `no live fix is taken while a replay plays`() {
        for (g in listOf(LocationGuard(false, false), LocationGuard(true, true), LocationGuard(false, true))) {
            assertFalse(g.accept(true, true)); assertFalse(g.accept(false, true))
        }
    }

    @Test fun `an alert quiets the voice and the driver's own choice is put back`() {
        val unmuted = NavVoicePolicy()
        assertNull(unmuted.onAlert(false, false), "no alert: leave the mute state alone")
        assertEquals(true, unmuted.onAlert(true, false)); assertEquals(false, unmuted.onAlert(false, true), "back to unmuted")
        val muted = NavVoicePolicy()
        assertEquals(true, muted.onAlert(true, true)); assertEquals(true, muted.onAlert(false, true), "a driver who muted stays muted")
        assertNull(muted.onAlert(false, true), "and nothing more is changed")
    }

    @Test fun `a mute change is told apart by what came just before it`() {
        val a = MuteAudit()
        assertEquals(MuteAudit.Cause.DRIVER_INPUT, a.record(true, 10_000, 9_500, alertOnScreen = false, restoring = false))
        assertEquals(MuteAudit.Cause.UNEXPLAINED, a.record(true, 60_000, 9_500, alertOnScreen = false, restoring = false))
        assertEquals(MuteAudit.Cause.ALERT, a.record(true, 70_000, 9_500, alertOnScreen = true, restoring = false))
        assertEquals(MuteAudit.Cause.ALERT_ENDED, a.record(false, 95_000, 9_500, alertOnScreen = false, restoring = true))
        repeat(20) { a.record(true, 100_000L + it, 0, false, false) }
        assertEquals(8, a.entries.size, "only the latest are kept")
    }
}
