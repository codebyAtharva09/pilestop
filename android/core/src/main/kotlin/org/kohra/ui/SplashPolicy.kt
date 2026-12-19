package org.kohra.ui

/**
 * When the animated launch splash may play, and when it must give way. Pure rules (the Android side plays the video).
 * The splash is branding only: it must never delay or hide a hazard warning, and a broken video must never block the app.
 */
object SplashPolicy {
    /** The video is 4 s. */
    const val VIDEO_MS = 4_000L
    /** No first video frame by now: skip the splash rather than make the driver wait. */
    const val FIRST_FRAME_DEADLINE_MS = 1_500L
    /** Hard stop whatever happens (video 4 s plus slack). */
    const val HARD_CAP_MS = 5_000L
    const val FADE_OUT_MS = 250

    /** Only on a fresh launch (no saved instance state), and never while a hazard warning is showing. */
    fun playAtLaunch(freshLaunch: Boolean, hazardActive: Boolean) = freshLaunch && !hazardActive

    /** True while the splash must end at once: a warning arrived, the video failed, or the app left the screen. */
    fun mustEndNow(hazardActive: Boolean, failed: Boolean, stopped: Boolean) = hazardActive || failed || stopped

    /** Skip when the first frame has not appeared in time. */
    fun firstFrameLate(elapsedMs: Long, firstFrameShown: Boolean) = !firstFrameShown && elapsedMs >= FIRST_FRAME_DEADLINE_MS
}
