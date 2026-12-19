package org.kohra.location

/**
 * Decides which location fixes Fog Drive may use. Every fix is published as a position message, so a test run
 * (Android test providers, or the app's own replay) must never mix in a real fix from the fused provider's own sources.
 *
 *  - [simulatedOnly]: a debug-build setting; only fixes flagged as coming from a test provider are used, so with no
 *    test provider running there is no location at all rather than the real one.
 *  - [latch] (debug builds): once a flagged fix has been seen, unflagged ones are dropped for the rest of the run.
 *  - while a replay is playing, live fixes are always dropped ([replaying]).
 *
 * A normal (release) run uses neither setting, and every fix passes: nothing changes for real driving.
 */
class LocationGuard(private val simulatedOnly: Boolean, private val latch: Boolean) {
    private var sawTestFix = false
    var dropped = 0
        private set

    fun accept(isTestProvider: Boolean, replaying: Boolean): Boolean {
        val ok = when {
            replaying -> false
            simulatedOnly -> isTestProvider
            isTestProvider -> { if (latch) sawTestFix = true; true }
            latch && sawTestFix -> false
            else -> true
        }
        if (!ok) dropped++
        return ok
    }
}
