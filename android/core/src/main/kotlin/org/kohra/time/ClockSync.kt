package org.kohra.time

/**
 * Minimal SNTP offset estimation. Both phones sync at the start of Fog Drive and every 10 minutes,
 * so a timestamp is comparable between them. Network time = phone clock + offset.
 */
object ClockSync {
    /** One SNTP exchange: t1 request sent, t2 server received, t3 server replied, t4 reply received. */
    data class Sample(val t1: Long, val t2: Long, val t3: Long, val t4: Long) {
        val roundTripMs: Long get() = (t4 - t1) - (t3 - t2)
        val offsetMs: Long get() = Math.floorDiv((t2 - t1) + (t3 - t4), 2L)
    }

    /**
     * The offset from the sample with the lowest round-trip time: the least-delayed exchange is the
     * most trustworthy. Null when there are no samples (time sync failed): the trial is then
     * excluded from the latency report instead of reporting a wrong number.
     */
    fun offsetFrom(samples: List<Sample>): Long? = samples.minByOrNull { it.roundTripMs }?.offsetMs
}
