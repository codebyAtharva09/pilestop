package org.kohra

import org.kohra.detect.StopConfig
import org.kohra.detect.StopDetector
import org.kohra.model.Fix
import java.io.File
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The detection envelope of the stop rule, measured on synthetic 1 Hz speed profiles (not on a road).
 * This does not tune anything: it runs the CURRENT thresholds (docs/DETECTION_ENVELOPE.md) and pins down what they do and
 * do not detect, so that a later change to a threshold shows up here as a changed row, on purpose.
 *
 * A profile: 30 s at `v0`, then a straight-line braking to 0 over `brakeS` seconds, then 15 s at rest. Optional smoothing
 * models a location provider that filters speed (first-order lag with time constant `tauS`, like the Android emulator's fused
 * provider). This is an illustrative model, not the measured behaviour of any device: on the emulator a 3 s stop took about 8 s to
 * show as stopped, but a sharp stop was passed through unchanged. The speed is what the detector sees; positions are not used by the rule.
 */
class StopEnvelopeTest {
    private fun fixes(v0: Double, brakeS: Int, tauS: Double = 0.0): List<Fix> {
        val raw = buildList {
            repeat(30) { add(v0) }
            for (k in 1..brakeS) add(v0 * (1.0 - k.toDouble() / brakeS))
            repeat(15) { add(0.0) }
        }
        val a = if (tauS <= 0) 1.0 else 1.0 - exp(-1.0 / tauS)
        var s = raw.first()
        return raw.mapIndexed { i, v -> s += a * (v - s); Fix(1_000_000L + i * 1000L, 28.0, 77.0, 5f, s.toFloat(), 0f, 300) }
    }

    /** The rule that fired first, or null. */
    private fun detect(v0: Double, brakeS: Int, tauS: Double = 0.0): String? {
        val d = StopDetector(StopConfig()) { _, _ -> false }
        for (f in fixes(v0, brakeS, tauS)) d.onFix(f)?.let { return it.rule }
        return null
    }

    private fun nameOf(r: String?) = r ?: "no"

    @Test fun `a sudden stop from motorway speed is detected, at every speed from 60 to 120 km per h`() {
        for (v0 in listOf(60.0, 75.0, 100.0, 120.0)) for (brake in listOf(1, 2, 3, 4)) {
            assertEquals("DROP_4S", detect(v0, brake), "v0=$v0 brake=${brake}s")
        }
    }

    @Test fun `gentle braking over 15 seconds or more is not a stop, so it cannot raise a false alert`() {
        for (v0 in listOf(60.0, 75.0, 100.0, 120.0)) for (brake in listOf(15, 20, 30)) {
            assertEquals(null, detect(v0, brake), "v0=$v0 brake=${brake}s must not fire")
        }
    }

    @Test fun `the boundary for 75 km per h is between a 6 and an 8 second stop`() {
        // 75 km/h = 20.8 m/s: 6 s is 3.5 m/s2 (hard braking), 8 s is 2.6 m/s2 (firm but ordinary). The rule looks at the LAST
        // four seconds (from the last fix at 50 km/h or more down to 10 km/h or less), so the edge is ragged at 1 Hz sampling.
        val result = (1..10).associateWith { nameOf(detect(75.0, it)) }
        for (k in 1..6) assertEquals("DROP_4S", result[k], "$k s")
        for (k in 8..10) assertEquals("no", result[k], "$k s")
    }

    @Test fun `moderately firm braking from high speed does fire, which is why one stop is only a chime`() {
        // measured, and stated plainly in docs/DETECTION_ENVELOPE.md: 100 km/h to 0 over 8 to 10 s fires. That is why a single
        // stop only plays a soft chime and the spoken warning needs a second stop or an SOS.
        assertEquals("DROP_4S", detect(100.0, 8))
        assertEquals("DROP_4S", detect(100.0, 10))
    }

    @Test fun `a speed signal smoothed over a few seconds hides stops that were sharp`() {
        // Illustrative: if a provider lags the speed by a time constant of 3 s, even a sharp stop is not detected, at any speed.
        for (v0 in listOf(75.0, 100.0)) assertEquals(null, detect(v0, 3, tauS = 3.0), "v0=$v0 smoothed with tau 3 s")
        // Light smoothing (tau 1 s) still detects a sharp stop.
        for (v0 in listOf(75.0, 100.0)) assertEquals("DROP_4S", detect(v0, 1, tauS = 1.0), "v0=$v0 smoothed with tau 1 s")
    }

    @Test fun `write the measured envelope as a table (docs slash DETECTION_ENVELOPE dot md is copied from it)`() {
        val speeds = listOf(60.0, 75.0, 100.0, 120.0)
        val sb = StringBuilder()
        fun table(title: String, tau: Double) {
            sb.appendLine("### $title\n")
            sb.appendLine("| Time to stop | " + speeds.joinToString(" | ") { "from ${it.toInt()} km/h" } + " |")
            sb.appendLine("|---|" + speeds.joinToString("|") { "---" } + "|")
            for (brake in listOf(1, 2, 3, 4, 5, 6, 8, 10, 15, 20)) {
                val cells = speeds.joinToString(" | ") { v0 -> detect(v0, brake, tau)?.let { "**$it**" } ?: "no" }
                val decel = speeds.joinToString("/") { String.format("%.1f", it / 3.6 / brake) }
                sb.appendLine("| ${brake} s (decel $decel m/s2) | $cells |")
            }
            sb.appendLine()
        }
        table("Speed as reported, no smoothing", 0.0)
        table("Speed smoothed by the location provider, time constant 1 s", 1.0)
        table("Speed smoothed, time constant 3 s", 3.0)
        File("build").mkdirs()
        File("build/envelope.md").writeText(sb.toString())
        assertTrue(File("build/envelope.md").length() > 0)
    }
}
