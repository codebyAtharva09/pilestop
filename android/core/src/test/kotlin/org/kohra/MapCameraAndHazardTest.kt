package org.kohra

import org.kohra.ui.UiRules
import org.kohra.ui.UiRules.MapHazard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The rules behind the map camera and the hazard card (pure, no Android). */
class MapCameraAndHazardTest {

    // ---------------------------------------------------------------- hazard card

    @Test fun `a confirmed hazard wins over a caution, and both leave the map after two minutes`() {
        val now = 1_000_000L
        assertEquals(MapHazard.CONFIRMED, UiRules.mapHazard(now - 5_000, now - 1_000, now))
        assertEquals(MapHazard.POSSIBLE, UiRules.mapHazard(null, now - 1_000, now))
        assertEquals(MapHazard.POSSIBLE, UiRules.mapHazard(now - 130_000, now - 1_000, now), "an expired confirmation does not hide a new caution")
        assertEquals(MapHazard.NONE, UiRules.mapHazard(now - 120_000, now - 121_000, now))
        assertEquals(MapHazard.NONE, UiRules.mapHazard(null, null, now))
    }

    @Test fun `the distance on the card is always approximate and counts down`() {
        assertEquals("About 1.6 km ahead", UiRules.hazardDistance(1_640))
        assertEquals("About 2.0 km ahead", UiRules.hazardDistance(2_000))
        assertEquals("About 600 m ahead", UiRules.hazardDistance(580))
        assertEquals("Very close", UiRules.hazardDistance(60))
        assertEquals("Approximate position shown", UiRules.hazardDistance(null))
        for (m in listOf(60, 580, 1_640, 3_000)) assertFalse(UiRules.hazardDistance(m).contains(Regex("\\d+ m ahead$")) && !UiRules.hazardDistance(m).startsWith("About"))
    }

    // ---------------------------------------------------------------- camera

    @Test fun `the map tilts when driving and flattens when parked, without flicker in between`() {
        assertTrue(UiRules.drivingView(false, 40f))
        assertFalse(UiRules.drivingView(true, 2f))
        assertTrue(UiRules.drivingView(true, 8f), "crawling keeps the driving view")
        assertFalse(UiRules.drivingView(false, 8f), "crawling keeps the overview")
        assertTrue(UiRules.EXPLORE_PITCH in 55.0..60.0, "the explore view: long, within MapLibre 11.13.5's 60° limit")
    }

    @Test fun `the heading is trusted only while moving with good GPS`() {
        assertTrue(UiRules.headingReliable(90f, 60f, 8f))
        assertFalse(UiRules.headingReliable(null, 60f, 8f))
        assertFalse(UiRules.headingReliable(90f, 4f, 8f), "standing still: the course is noise")
        assertFalse(UiRules.headingReliable(90f, 60f, 45f), "poor GPS")
        assertFalse(UiRules.headingReliable(90f, 60f, null))
    }

    @Test fun `the bearing turns the short way round, part of the way, and ignores small wobble`() {
        assertEquals(350.0, UiRules.smoothBearing(null, 350.0))
        val next = UiRules.smoothBearing(350.0, 10.0)                    // 20 degrees clockwise through north
        assertEquals(358.0, next, 1e-9)                                  // 40 % of the way, not 136 degrees the long way
        assertEquals(100.0, UiRules.smoothBearing(100.0, 102.0), "under the 3 degree deadband: no change")
        assertEquals(40.0, UiRules.smoothBearing(0.0, 100.0), 1e-9)
        var b = 0.0
        repeat(20) { b = UiRules.smoothBearing(b, 90.0) }
        assertTrue(b in 87.0..90.0, "settles on a steady heading: $b")
    }

    @Test fun `the vehicle sits low in the map's own height, never the screen's`() {
        assertEquals(506.0, UiRules.drivingTopPaddingPx(1_100), 1e-9)     // vehicle at 73 % of a 1,100 px map
        assertEquals(0.0, UiRules.drivingTopPaddingPx(0))
        assertEquals(0.0, UiRules.drivingTopPaddingPx(-5), "a map not laid out yet gets no padding")
    }

    @Test fun `the driving view zooms out to keep a confirmed hazard on screen`() {
        assertEquals(16.0, UiRules.drivingZoom(null))
        assertEquals(16.0, UiRules.drivingZoom(300))
        assertEquals(15.0, UiRules.drivingZoom(800), 1e-9)
        assertEquals(14.0, UiRules.drivingZoom(1_600), 1e-9)
        assertEquals(13.5, UiRules.drivingZoom(3_000), 1e-9)
        assertTrue(UiRules.drivingZoom(2_000) < UiRules.drivingZoom(1_000), "further away: wider view")
    }
}
