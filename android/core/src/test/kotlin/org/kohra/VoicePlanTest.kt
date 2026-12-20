package org.kohra

import org.kohra.alert.VoicePlan
import org.kohra.weather.FogLevel
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoicePlanTest {
    @Test fun `a milestone is announced once, near it, never at the wrong distance`() {
        assertNull(VoicePlan.milestoneDue(700, emptySet()), "700 m is between 1 km and 500 m")
        assertEquals(500, VoicePlan.milestoneDue(480, emptySet()))
        assertNull(VoicePlan.milestoneDue(480, setOf(500)), "already said")
        assertEquals(300, VoicePlan.milestoneDue(290, setOf(2000, 1000, 500)))
        assertNull(VoicePlan.milestoneDue(400, emptySet()), "400 m is 20 % under 500 m: no clip says that")
    }

    @Test fun `a milestone stepped over between two fixes is still said, once, at the nearest clip`() {
        assertEquals(300, VoicePlan.milestoneDue(250, setOf(2000, 1000, 500)), "a fast driver can pass the 15 % window")
        assertEquals(50, VoicePlan.milestoneDue(45, setOf(2000, 1000, 500, 300, 150, 100)))
        assertNull(VoicePlan.milestoneDue(250, setOf(2000, 1000, 500, 300)), "300 already said: not 150 at 250 m")
        assertNull(VoicePlan.milestoneDue(150, setOf(2000, 1000, 500, 300, 150)))
        assertEquals(100, VoicePlan.milestoneDue(90, setOf(2000, 1000, 500, 300, 150)))
    }

    @Test fun `a live warning says the stopped vehicle and the distance, then stop or slow down`() {
        assertEquals(listOf("warn_stopped_dist", "d_500"), VoicePlan.liveWarning(500, stop = false, tooFast = false))
        assertEquals(listOf("warn_stopped_dist", "d_300", "slow_down"), VoicePlan.liveWarning(300, stop = false, tooFast = true))
        assertEquals(listOf("warn_stopped_dist", "d_50", "stop_now"), VoicePlan.liveWarning(50, stop = true, tooFast = true))
    }

    @Test fun `fog levels and languages map to clip names`() {
        assertEquals("fog_high", VoicePlan.fogLevel(FogLevel.HIGH))
        assertEquals("warn_stopped_hi", VoicePlan.resource("warn_stopped", "hi"))
        assertEquals("warn_stopped_hi", VoicePlan.resource("warn_stopped", "en"))
        assertEquals("warn_stopped_hi", VoicePlan.resource("warn_stopped", "anything else"))
    }

    @Test fun `every clip exists in Hindi in the raw folder, and no English clip is left`() {
        val raw = File(appMainDir, "res/raw")
        val have = raw.listFiles()!!.map { it.nameWithoutExtension }.toSet()
        for (c in VoicePlan.ALL_CLIPS) assertTrue(VoicePlan.resource(c) in have, "missing ${VoicePlan.resource(c)}")
        assertTrue(have.none { it.endsWith("_en") }, "an English clip is still in res/raw")
    }

    @Test fun `close milestones skip the opening words`() {
        assertEquals(listOf("d_150"), VoicePlan.liveWarning(150, stop = false, tooFast = false, withOpener = false))
        assertEquals(listOf("d_100", "slow_down"), VoicePlan.liveWarning(100, stop = false, tooFast = true, withOpener = false))
    }
}
