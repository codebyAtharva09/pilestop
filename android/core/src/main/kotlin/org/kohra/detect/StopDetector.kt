package org.kohra.detect

import org.kohra.model.Fix

data class StopEvent(val rule: String, val fix: Fix, val trace: List<Fix>)

/**
 * Applies the stop rule to each fix (TRD 7.3):
 *
 *  - DROP_4S : speed was at least [StopConfig.preSpeedKmh] for the previous [StopConfig.preHoldS]
 *              seconds, then fell to [StopConfig.dropToKmh] or less within [StopConfig.dropWithinS].
 *  - HOLD_10S: speed fell from [StopConfig.holdFromKmh] or more to [StopConfig.holdToKmh] or less
 *              and stayed there for [StopConfig.holdS] seconds.
 *
 * Both need good GPS (accuracy and age OK on the last N fixes), a fix outside the exclusion zones
 * (toll plaza, fuel station, rest area), and no earlier stop event within the cooldown.
 * One slow-down is never a stop on its own: ordinary braking for traffic does not fire.
 */
class StopDetector(
    private val cfg: StopConfig,
    private val isExcluded: (Double, Double) -> Boolean,
) {
    private val history = ArrayDeque<Fix>()
    private var lastEventTs: Long? = null

    fun onFix(f: Fix): StopEvent? {
        // a fix with no speed says nothing about whether the vehicle is moving: it is left out, so it can neither start nor complete a stop (FE-06)
        if (!f.speedKnown) return null
        history.addLast(f)
        val keepMs = ((cfg.preHoldS + cfg.dropWithinS + cfg.holdS + 5) * 1000).toLong()
        while (history.size > 1 && f.ts - history.first().ts > keepMs) history.removeFirst()

        if (!goodGps()) return null
        if (isExcluded(f.lat, f.lon)) return null
        lastEventTs?.let { if (f.ts - it < cfg.cooldownS * 1000) return null }

        val rule = when {
            dropRule(f) -> "DROP_4S"
            holdRule(f) -> "HOLD_10S"
            else -> return null
        }
        lastEventTs = f.ts
        return StopEvent(rule, f, history.toList().takeLast(10))
    }

    private fun goodGps(): Boolean {
        val last = history.toList().takeLast(cfg.consecutiveGoodFixes)
        return last.size == cfg.consecutiveGoodFixes &&
            last.all { it.accM <= cfg.maxAccM && it.fixAgeMs <= cfg.maxFixAgeS * 1000 }
    }

    /** Fast for at least preHoldS, then at or below dropToKmh within dropWithinS of the last fast fix. */
    private fun dropRule(f: Fix): Boolean {
        if (f.speedKmh > cfg.dropToKmh) return false
        val fixes = history.toList()
        val lastFastIdx = fixes.indexOfLast { it.speedKmh >= cfg.preSpeedKmh }
        if (lastFastIdx < 0) return false
        val lastFast = fixes[lastFastIdx]
        // the slow reading must hold for [slowFixesNeeded] fixes in a row: a single glitched speed is not a stop. The 4 s window counts to the
        // first of them, so the extra fix does not use up the time a real stop has
        var firstSlow = fixes.size - 1
        while (firstSlow > 0 && fixes[firstSlow - 1].speedKmh <= cfg.dropToKmh) firstSlow--
        if (fixes.size - firstSlow != cfg.slowFixesNeeded) return false   // exactly the Nth slow fix: it fires once, not again later in the same stop
        if (fixes[firstSlow].ts - lastFast.ts > cfg.dropWithinS * 1000) return false
        var i = lastFastIdx
        while (i > 0 && fixes[i - 1].speedKmh >= cfg.preSpeedKmh) i--
        return lastFast.ts - fixes[i].ts >= cfg.preHoldS * 1000
    }

    /** Was moving at holdFromKmh or more just before, and has now been at holdToKmh or less for holdS. */
    private fun holdRule(f: Fix): Boolean {
        if (f.speedKmh > cfg.holdToKmh) return false
        val fixes = history.toList()
        var i = fixes.size - 1
        while (i > 0 && fixes[i - 1].speedKmh <= cfg.holdToKmh) i--
        val slowStart = fixes[i]
        if (f.ts - slowStart.ts < cfg.holdS * 1000) return false
        val before = fixes.subList(0, i).lastOrNull() ?: return false
        return before.speedKmh >= cfg.holdFromKmh && slowStart.ts - before.ts <= cfg.dropWithinS * 1000
    }
}
