package org.kohra

/**
 * The driver's own fog report ("Report fog here"). It is a claim by a person, not a measurement. It keeps the place where it
 * was made, so it cannot travel with the phone, and it is sent with the position for [WINDOW_MS], then dropped.
 */
object FogReport {
    const val WINDOW_MS = 30 * 60_000L
    data class Report(val atMs: Long, val lat: Double, val lon: Double)

    @Volatile private var report: Report? = null

    fun mark(nowMs: Long, lat: Double, lon: Double) { report = Report(nowMs, lat, lon) }
    fun clear() { report = null }
    fun active(nowMs: Long): Report? = report?.takeIf { nowMs - it.atMs in -60_000..WINDOW_MS }
}
