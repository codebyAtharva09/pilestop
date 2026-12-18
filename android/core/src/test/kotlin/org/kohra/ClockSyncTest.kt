package org.kohra

import org.kohra.time.ClockSync
import org.kohra.time.ClockSync.Sample
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ClockSyncTest {
    @Test fun `offset from a symmetric exchange`() {
        // phone clock is 500 ms behind the server; 100 ms each way
        val s = Sample(t1 = 1_000, t2 = 1_600, t3 = 1_600, t4 = 1_200)
        assertEquals(200, s.roundTripMs)
        assertEquals(500, s.offsetMs)
    }

    @Test fun `offsetFrom picks the sample with the lowest round-trip time`() {
        val fast = Sample(1_000, 1_540, 1_540, 1_100)       // rtt 100, offset 490
        val slow = Sample(2_000, 2_900, 2_900, 2_800)       // rtt 800, offset 500 +- big error
        assertEquals(490, ClockSync.offsetFrom(listOf(slow, fast, slow)))
    }

    @Test fun `server processing time is not counted as network delay`() {
        val s = Sample(t1 = 0, t2 = 50, t3 = 60, t4 = 30)
        assertEquals(20, s.roundTripMs)
    }

    @Test fun `no samples means no offset`() {
        assertNull(ClockSync.offsetFrom(emptyList()))
    }

    @Test fun `a negative offset rounds toward minus infinity consistently`() {
        assertEquals(-42, Sample(1_000, 958, 958, 1_000).offsetMs)
    }
}
