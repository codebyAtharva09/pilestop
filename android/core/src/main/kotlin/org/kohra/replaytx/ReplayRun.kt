package org.kohra.replaytx

import org.kohra.Pipeline
import org.kohra.detect.StopDetector
import org.kohra.model.Fix
import org.kohra.net.Publisher
import org.kohra.replay.ReplaySource
import org.kohra.replay.Scheduler

/**
 * One replay-only transmit run, wired the way the plan's section 3.2 describes, offline. It builds its OWN pipeline whose only
 * publisher is the one a [ReplayGate] hands out for one lease, and feeds it only from a [ReplaySource] over the approved trace.
 * It is never given a location source: a live fix cannot reach it, because nothing connects them. (If a live fix is ever
 * pushed at [onLiveFix] anyway, the gate closes.)
 *
 * The lease's approved points are read from the same trace CSV that is replayed, so what may leave is exactly what the trace
 * contains and nothing else. A trace that cannot be read never opens the gate.
 */
class ReplayRun(
    private val gate: ReplayGate,
    private val clock: () -> Long,
    private val scheduler: Scheduler,
) {
    @Volatile private var source: ReplaySource? = null
    @Volatile private var pipeline: Pipeline? = null

    /**
     * Starts the run. Returns true when the gate opened and the replay was scheduled. A false return means nothing will be sent:
     * the trace was unreadable, or the gate refused the lease (used before, expired, no clock sync).
     */
    fun start(
        runId: String, traceId: String, csv: String, deviceId: String, vehicleType: String,
        budgets: Map<ReplayGate.Kind, Int>, ttlMs: Long, startAtMs: Long, clockSynced: Boolean,
        detector: () -> StopDetector, allowSos: Boolean = false,
    ): Boolean {
        val src = ReplaySource(csv, clock, scheduler)
        val fixes: List<Fix> = try { src.fixesFrom(startAtMs) } catch (e: Exception) { gate.end(ReplayGate.CloseReason.REPLAY_FAILED); return false }
        if (fixes.isEmpty()) { gate.end(ReplayGate.CloseReason.REPLAY_FAILED); return false }
        val lease = ReplayGate.ReplayLease(
            runId, traceId, deviceId, budgets, fixes.map { it.lat to it.lon }.toSet(), clock() + ttlMs, allowSos,
        )
        val out: Publisher = gate.open(lease, clockSynced) ?: return false
        // the run's own pipeline: replay flag always true, its only publisher is this lease's
        val p = Pipeline(deviceId, vehicleType, out, detector(), isReplay = { true })
        pipeline = p; source = src
        src.startAt(startAtMs, onEnd = { gate.end(ReplayGate.CloseReason.REPLAY_END) }) { f -> p.onFix(f) }
        return true
    }

    /** Stop (the driver, Fog Drive off). Closes the gate and stops the trace. */
    fun cancel() { source?.stop(); gate.end(ReplayGate.CloseReason.CANCELLED) }

    /** The service is going away. */
    fun serviceDestroyed() { source?.stop(); gate.end(ReplayGate.CloseReason.SERVICE_DESTROYED) }

    /** The clock sync was lost: a replay trial can no longer be timed. */
    fun clockSyncLost() { source?.stop(); gate.end(ReplayGate.CloseReason.CLOCK_SYNC_LOST) }

    /** A live fix reached this side. It is not used; the gate closes. */
    fun onLiveFix(@Suppress("UNUSED_PARAMETER") fix: Fix) { source?.stop(); gate.liveFixSeen() }

    /** The run's SOS, only if the lease allows one (the pipeline asks the detector's own rule: parked). */
    fun sos(): Boolean = pipeline?.sos() ?: false
}
