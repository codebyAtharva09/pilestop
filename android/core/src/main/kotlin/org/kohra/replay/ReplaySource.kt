package org.kohra.replay

import org.kohra.location.LocationSource
import org.kohra.model.Fix
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** Runs [task] after [delayMs]. Swappable so tests run instantly. */
fun interface Scheduler {
    fun schedule(delayMs: Long, task: Runnable)
}

class ExecutorScheduler(
    private val exec: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "kohra-replay").apply { isDaemon = true } },
) : Scheduler {
    override fun schedule(delayMs: Long, task: Runnable) { exec.schedule(task, delayMs, TimeUnit.MILLISECONDS) }
    fun shutdown() { exec.shutdownNow() }
}

/**
 * Feeds a recorded or synthetic trace into the same pipeline as real GPS (TRD 7.6). CSV columns:
 * tOffsetMs,lat,lon,accM,speedKmh,headingDeg (headingDeg may be empty). A fix is emitted at
 * start + tOffsetMs on the given clock, which is network time (phone clock plus ClockSync offset).
 */
class ReplaySource(
    private val csv: String,
    private val clock: () -> Long,
    private val scheduler: Scheduler = ExecutorScheduler(),
) : LocationSource {
    @Volatile private var running = false

    /** The fixes of the trace for a given start time (pure; used by start() and by the tests). */
    fun fixesFrom(startMs: Long): List<Fix> = csv.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("tOffsetMs") }
        .map { line ->
            val c = line.split(',').map { it.trim() }
            require(c.size >= 5) { "bad trace row: $line" }
            Fix(
                ts = startMs + c[0].toLong(), lat = c[1].toDouble(), lon = c[2].toDouble(),
                accM = c[3].toFloat(), speedKmh = c[4].toFloat(),
                headingDeg = c.getOrNull(5)?.takeIf { it.isNotEmpty() }?.toFloat(),
                fixAgeMs = 0,
            )
        }.toList()

    override fun start(onFix: (Fix) -> Unit) = startAt(clock(), onFix = onFix)

    /**
     * Start at a given network-time instant (a START_REPLAY command carries one so both phones start together).
     * [onEnd] runs one second after the last fix, so the screen can say the drive is over instead of freezing.
     */
    fun startAt(startMs: Long, onEnd: (() -> Unit)? = null, onFix: (Fix) -> Unit) {
        running = true
        val fixes = fixesFrom(startMs)
        for (f in fixes) {
            scheduler.schedule(maxOf(0L, f.ts - clock())) { if (running) onFix(f) }
        }
        val last = fixes.lastOrNull()
        if (onEnd != null && last != null) { scheduler.schedule(maxOf(0L, last.ts + 1_000 - clock())) { if (running) onEnd() } }
    }

    override fun stop() { running = false }
}
