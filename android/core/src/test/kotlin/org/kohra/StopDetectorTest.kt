package org.kohra

import org.kohra.TestFixtures.fixes
import org.kohra.TestFixtures.repeat
import org.kohra.detect.StopConfig
import org.kohra.detect.StopDetector
import org.kohra.detect.StopEvent
import org.kohra.model.Fix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class StopDetectorTest {
    private fun run(fs: List<Fix>, excluded: Boolean = false): List<Pair<Int, StopEvent>> {
        val d = StopDetector(StopConfig()) { _, _ -> excluded }
        return fs.mapIndexedNotNull { i, f -> d.onFix(f)?.let { i to it } }
    }

    // 75 km/h for 12 s, then a hard stop
    private val hardStop = repeat(75f, 13) + listOf(40f, 20f, 8f, 8f)   // two slow fixes: one alone is not a stop

    @Test fun `75 km_h for 12 s then 8 km_h within 3 s fires DROP_4S`() {
        val ev = run(fixes(hardStop))
        assertEquals(1, ev.size)
        assertEquals(16, ev[0].first)   // the second slow fix
        assertEquals("DROP_4S", ev[0].second.rule)
        assertEquals(8f, ev[0].second.fix.speedKmh)
    }

    @Test fun `one glitched speed of 0 between 80 km_h fixes does not fire`() {
        assertEquals(emptyList(), run(fixes(repeat(80f, 13) + listOf(0f) + repeat(80f, 5))))
    }

    @Test fun `a real hard stop still fires, one fix later`() {
        val ev = run(fixes(repeat(80f, 13) + listOf(30f, 0f, 0f)))
        assertEquals(1, ev.size)
        assertEquals(15, ev[0].first)
    }

    @Test fun `the event carries the last 10 fixes as the trace`() {
        val e = run(fixes(hardStop)).single().second
        assertEquals(10, e.trace.size)
        assertEquals(e.fix, e.trace.last())
    }

    @Test fun `normal slowing for traffic from 80 to 40 over 20 s does not fire`() {
        val slowing = (0..20).map { 80f - it * 2f }
        assertEquals(emptyList(), run(fixes(slowing)))
    }

    @Test fun `a toll queue creeping at 20 km_h and stopping does not fire`() {
        val queue = repeat(30f, 15) + repeat(15f, 10) + repeat(0f, 20) + repeat(10f, 5) + repeat(0f, 20)
        assertEquals(emptyList(), run(fixes(queue)))
    }

    @Test fun `45 km_h then 3 km_h held for 10 s fires HOLD_10S at the tenth second`() {
        val speeds = repeat(45f, 3) + repeat(3f, 11)           // slow from index 3; 10 s later is index 13
        val ev = run(fixes(speeds))
        assertEquals(1, ev.size)
        assertEquals(13, ev[0].first)
        assertEquals("HOLD_10S", ev[0].second.rule)
    }

    @Test fun `HOLD_10S does not fire one second early`() {
        assertEquals(emptyList(), run(fixes(repeat(45f, 3) + repeat(3f, 10))))
    }

    @Test fun `a hard stop inside an exclusion zone does not fire`() {
        assertEquals(emptyList(), run(fixes(hardStop), excluded = true))
    }

    @Test fun `a hard stop where one of the last 2 fixes has 45 m accuracy does not fire`() {
        val fs = fixes(hardStop).toMutableList()
        fs[15] = fs[14].copy(accM = 45f)
        assertEquals(emptyList(), run(fs))
    }

    @Test fun `a GPS jump with poor accuracy is ignored`() {
        // 75 km/h, then one wild fix (speed 0, accuracy 80), then 75 km/h again
        val fs = fixes(repeat(75f, 20)).toMutableList()
        fs[15] = fs[15].copy(speedKmh = 0f, accM = 80f)
        fs[16] = fs[16].copy(speedKmh = 0f, accM = 80f)
        assertEquals(emptyList(), run(fs))
    }

    @Test fun `a stale fix older than 10 s does not count`() {
        val fs = fixes(hardStop).map { it.copy(fixAgeMs = 12_000) }
        assertEquals(emptyList(), run(fs))
    }

    @Test fun `a second hard stop 60 s after the first is held back by the cooldown`() {
        // first stop at index 15, 75 km/h again, second hard stop about 60 s later
        val speeds = hardStop + repeat(75f, 45) + listOf(40f, 20f, 8f, 8f)
        val ev = run(fixes(speeds))
        assertEquals(1, ev.size)
    }

    @Test fun `a second hard stop after the cooldown fires again`() {
        val speeds = hardStop + repeat(75f, 130) + listOf(40f, 20f, 8f, 8f)
        assertEquals(2, run(fixes(speeds)).size)
    }

    @Test fun `75 km_h held for only 6 s then a stop does not fire (pre-hold)`() {
        val speeds = repeat(75f, 7) + listOf(40f, 20f, 8f)
        assertEquals(emptyList(), run(fixes(speeds)))
    }

    @Test fun `speed under the pre-speed never fires DROP_4S`() {
        assertEquals(emptyList(), run(fixes(repeat(45f, 20) + listOf(20f, 8f, 8f))))
    }

    @Test fun `staying stopped does not fire again`() {
        assertEquals(1, run(fixes(hardStop + repeat(0f, 30))).size)
    }

    @Test fun `config reads the shared defaults file`() {
        val cfg = StopConfig.fromJson(TestFixtures.sharedText("config/defaults.json"))
        assertEquals(StopConfig(), cfg)
        assertNotNull(cfg)
        assertNull(StopDetector(cfg) { _, _ -> false }.onFix(TestFixtures.fix()))
    }
}
