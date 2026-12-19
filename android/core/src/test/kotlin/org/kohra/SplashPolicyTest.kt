package org.kohra

import org.kohra.ui.SplashPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SplashPolicyTest {
    @Test fun `plays only on a fresh launch`() {
        assertTrue(SplashPolicy.playAtLaunch(freshLaunch = true, hazardActive = false))
        assertFalse(SplashPolicy.playAtLaunch(freshLaunch = false, hazardActive = false))   // rotation, process restore, warm start
    }
    @Test fun `an active hazard warning bypasses the splash`() {
        assertFalse(SplashPolicy.playAtLaunch(true, hazardActive = true))
        assertTrue(SplashPolicy.mustEndNow(hazardActive = true, failed = false, stopped = false))
    }
    @Test fun `failure or leaving the screen ends it at once`() {
        assertTrue(SplashPolicy.mustEndNow(false, failed = true, stopped = false))
        assertTrue(SplashPolicy.mustEndNow(false, false, stopped = true))
        assertFalse(SplashPolicy.mustEndNow(false, false, false))
    }
    @Test fun `a late first frame skips the splash`() {
        assertFalse(SplashPolicy.firstFrameLate(1_499, false))
        assertTrue(SplashPolicy.firstFrameLate(1_500, false))
        assertFalse(SplashPolicy.firstFrameLate(3_000, true))
    }
    @Test fun `the waits are bounded and shorter than the video`() {
        assertEquals(4_000L, SplashPolicy.VIDEO_MS)
        assertTrue(SplashPolicy.FIRST_FRAME_DEADLINE_MS < SplashPolicy.VIDEO_MS)
        assertTrue(SplashPolicy.HARD_CAP_MS > SplashPolicy.VIDEO_MS)
    }
}
