package org.kohra

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.kohra.net.AreaFog

class AreaFogTest {
    // 2026-12-20 01:05 IST
    private val now = java.time.ZonedDateTime.of(2026, 12, 20, 1, 5, 0, 0, java.time.ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()

    @Test fun `a position leaves the phone only as the centre of a 25 km grid cell`() {
        val c = AreaFog.cellOf(26.84737, 80.94912)
        assertEquals(26.875, c.lat, 1e-9); assertEquals(80.875, c.lon, 1e-9)
        // two positions in the same cell send the same request, so the request does not show where in the cell the driver is
        assertEquals(AreaFog.url(AreaFog.cellOf(26.76, 80.76)), AreaFog.url(AreaFog.cellOf(26.99, 80.99)))
        assertTrue("latitude=26.875" in AreaFog.url(c) && "longitude=80.875" in AreaFog.url(c))
    }

    @Test fun `the hour containing now is read`() {
        val json = """{"hourly":{"time":["2026-12-20T00:00","2026-12-20T01:00","2026-12-20T02:00"],"visibility":[5000.0,180.0,90.0]}}"""
        val f = assertNotNull(AreaFog.parse(json, now))
        assertEquals(180, f.visibilityM); assertTrue(f.armed); assertNull(f.airport)
        assertTrue(f.validAt.startsWith("2026-12-20T01:00"), f.validAt)
    }

    @Test fun `anything unreadable is no reading, never clear`() {
        assertNull(AreaFog.parse("not json", now))
        assertNull(AreaFog.parse("""{"hourly":{"time":["2026-12-19T01:00"],"visibility":[5000.0]}}""", now), "the hour is not in the answer")
        assertNull(AreaFog.parse("""{"hourly":{"time":["2026-12-20T01:00"],"visibility":[null]}}""", now), "a null visibility")
        assertNull(AreaFog.parse("""{"hourly":{"time":["2026-12-20T01:00"],"visibility":[-5]}}""", now), "a negative visibility")
        assertNull(AreaFog.parse("{}", now))
    }

    @Test fun `a reading is reused only in the same cell and for 15 minutes`() {
        val a = AreaFog.cellOf(26.84, 80.94); val far = AreaFog.cellOf(28.6, 77.2)
        assertTrue(AreaFog.fresh(a, now, a, now + 14 * 60_000))
        assertFalse(AreaFog.fresh(a, now, a, now + 16 * 60_000))
        assertFalse(AreaFog.fresh(a, now, far, now + 60_000))
        assertFalse(AreaFog.fresh(null, null, a, now))
    }
}
