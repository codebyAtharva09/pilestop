package org.kohra

import org.kohra.replay.ReplayController
import org.kohra.replay.ReplaySource
import org.kohra.replay.Scheduler
import org.kohra.model.Fix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReplayTest {
    private val csv = """
        tOffsetMs,lat,lon,accM,speedKmh,headingDeg
        0,28.1000,77.0000,5,75,182
        1000,28.0991,77.0000,5,75,
        2000,28.0982,77.0000,6.5,74.2,181.5
    """.trimIndent()

    @Test fun `a 3-row CSV gives 3 fixes with ts equal to start plus offset`() {
        val fixes = ReplaySource(csv, { 0L }).fixesFrom(1_000_000)
        assertEquals(listOf(1_000_000L, 1_001_000L, 1_002_000L), fixes.map { it.ts })
    }

    @Test fun `headingDeg is null when the cell is empty`() {
        val f = ReplaySource(csv, { 0L }).fixesFrom(0)
        assertEquals(182f, f[0].headingDeg)
        assertNull(f[1].headingDeg)
        assertEquals(181.5f, f[2].headingDeg)
    }

    @Test fun `replayed fixes are fresh and carry the trace values`() {
        val f = ReplaySource(csv, { 0L }).fixesFrom(0)[2]
        assertEquals(0L, f.fixAgeMs)
        assertEquals(6.5f, f.accM)
        assertEquals(74.2f, f.speedKmh)
    }

    @Test fun `a malformed row is rejected loudly`() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) {
            ReplaySource("tOffsetMs,lat\n0,28.1", { 0L }).fixesFrom(0)
        }
    }

    @Test fun `start schedules each fix at its offset and stop cancels the rest`() {
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        val src = ReplaySource(csv, { 500L }, Scheduler { d, t -> scheduled += d to t })
        val got = mutableListOf<Fix>()
        src.start { got += it }
        assertEquals(listOf(0L, 1000L, 2000L), scheduled.map { it.first })      // start = clock() = 500, ts = 500 + offset
        scheduled[0].second.run()
        src.stop()
        scheduled[1].second.run()
        assertEquals(1, got.size)
    }

    @Test fun `the end is reported once, after the last fix, and not after stop`() {
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        var ends = 0
        val src = ReplaySource(csv, { 0L }, Scheduler { d, t -> scheduled += d to t })
        src.startAt(0, onEnd = { ends++ }) {}
        assertEquals(listOf(0L, 1000L, 2000L, 3000L), scheduled.map { it.first })
        scheduled.last().second.run()
        assertEquals(1, ends)
        src.stop()
        scheduled.last().second.run()
        assertEquals(1, ends)
    }

    @Test fun `startAt in the future delays the first fix`() {
        val scheduled = mutableListOf<Long>()
        val src = ReplaySource(csv, { 10_000L }, Scheduler { d, _ -> scheduled += d })
        src.startAt(15_000) {}
        assertEquals(listOf(5000L, 6000L, 7000L), scheduled)
    }

    @Test fun `delayMs corrects the start time by the clock offset`() {
        assertEquals(1_050L, ReplayController.delayMs(10_000, 9_000, -50))
    }

    @Test fun `a start time already in the past gives zero`() {
        assertEquals(0L, ReplayController.delayMs(10_000, 20_000, 0))
    }

    @Test fun `no clock offset refuses the trial`() {
        assertNull(ReplayController.delayMs(10_000, 9_000, null))
    }

    @Test fun `positive offset means the phone clock is behind`() {
        assertTrue(ReplayController.delayMs(10_000, 9_000, 500)!! == 500L)
    }
}
