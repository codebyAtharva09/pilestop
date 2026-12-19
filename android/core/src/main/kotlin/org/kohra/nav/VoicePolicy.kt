package org.kohra.nav

/**
 * The navigation voice during a hazard alert. The alert's own sound is played separately (AlertPlayer) and never
 * depends on the navigation voice; this only keeps the turn instructions quiet while the alert is on screen, and then
 * puts back what the driver had chosen: a driver who muted the voice stays muted, and one who did not is not left muted.
 */
class NavVoicePolicy {
    private var before: Boolean? = null

    /** The mute state to set when the alert state changes, or null to leave it alone. */
    fun onAlert(alertOnScreen: Boolean, mutedNow: Boolean): Boolean? =
        if (alertOnScreen) {
            if (before == null) before = mutedNow
            true
        } else {
            val b = before
            before = null
            b                                   // null when there was no alert: no change (never a forced unmute)
        }
}

/**
 * A short record of every change of the navigation voice's mute state and what was going on at the time, for the
 * debug section: a change with no touch or key press just before it and no alert on screen has no known cause.
 */
class MuteAudit(private val keep: Int = 8) {
    enum class Cause { DRIVER_INPUT, ALERT, ALERT_ENDED, UNEXPLAINED }
    data class Entry(val atMs: Long, val muted: Boolean, val cause: Cause)

    private val log = ArrayDeque<Entry>()
    val entries: List<Entry> get() = log.toList()

    /** Input within this long before the change counts as the driver's own tap. */
    fun record(muted: Boolean, nowMs: Long, lastInputMs: Long, alertOnScreen: Boolean, restoring: Boolean): Cause {
        val cause = when {
            alertOnScreen -> Cause.ALERT
            restoring -> Cause.ALERT_ENDED
            nowMs - lastInputMs <= INPUT_WINDOW_MS -> Cause.DRIVER_INPUT
            else -> Cause.UNEXPLAINED
        }
        log.addLast(Entry(nowMs, muted, cause))
        while (log.size > keep) log.removeFirst()
        return cause
    }

    companion object { const val INPUT_WINDOW_MS = 1_500L }
}
