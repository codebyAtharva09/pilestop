package org.kohra.replay

/** Starts replay trials on command (kohra/control/{deviceId}, START_REPLAY). */
object ReplayController {
    /**
     * How long to wait before starting, in ms, so two phones start together.
     * `startAtMs` is in network time; network time now = phone clock + offset.
     * Returns null when there is no clock offset: without a time sync the trial cannot be measured,
     * so it is refused instead of producing a wrong latency number.
     */
    fun delayMs(startAtMs: Long, nowMs: Long, offsetMs: Long?): Long? {
        if (offsetMs == null) return null
        return maxOf(0L, startAtMs - (nowMs + offsetMs))
    }
}
