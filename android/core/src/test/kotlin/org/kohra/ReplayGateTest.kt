package org.kohra

import org.json.JSONObject
import org.kohra.detect.StopConfig
import org.kohra.detect.StopDetector
import org.kohra.detect.StopEvent
import org.kohra.model.Fix
import org.kohra.net.Messages
import org.kohra.net.Publisher
import org.kohra.net.TelemetryGate
import org.kohra.net.Topics
import org.kohra.replay.ReplaySource
import org.kohra.replay.Scheduler
import org.kohra.replaytx.ReplayGate
import org.kohra.replaytx.ReplayGate.CloseReason
import org.kohra.replaytx.ReplayGate.Kind
import org.kohra.replaytx.ReplayGate.Refusal
import org.kohra.replaytx.ReplayRun
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The fail-closed, replay-only publisher, verified entirely offline (plan section 3.3). The only transport anywhere in these
 * tests is an in-memory recorder: nothing here can reach a socket, AWS or any other network.
 */
class ReplayGateTest {
    private val device = "ap-south-1:test-device"
    private val runId = "replay-T001-A"
    private val csv = File(TestFixtures.dataDir, "traces/dme-nuh/A_stop.csv").readText()
    private val start = 1_000_000L

    /** Records what would have been sent. Can be told to fail. */
    private class Recorder : ReplayGate.Transport {
        val sent = java.util.Collections.synchronizedList(mutableListOf<Triple<String, String, Int>>())
        @Volatile var failWith: RuntimeException? = null
        override fun send(topic: String, json: String, qos: Int) {
            failWith?.let { throw it }
            sent += Triple(topic, json, qos)
        }
    }

    private class ManualScheduler : Scheduler {
        private val tasks = mutableListOf<Pair<Long, Runnable>>()
        override fun schedule(delayMs: Long, task: Runnable) { tasks += delayMs to task }
        /** Runs the tasks in time order; [limit] stops after that many (to leave a run half done). */
        fun runAll(limit: Int = Int.MAX_VALUE) { tasks.sortedBy { it.first }.take(limit).forEach { it.second.run() } }
        val size get() = tasks.size
    }

    private var now = start
    private val rec = Recorder()
    private var link: ReplayGate.Transport? = rec
    private fun gate() = ReplayGate({ now }, { link })

    private val fixes: List<Fix> = ReplaySource(csv, { now }).fixesFrom(start)
    private val points = fixes.map { it.lat to it.lon }.toSet()
    private fun lease(
        budgets: Map<Kind, Int> = mapOf(Kind.POSITION to 200, Kind.STOP to 3, Kind.ACK to 2), expires: Long = start + 3_600_000, sos: Boolean = false,
    ) = ReplayGate.ReplayLease(runId, "dme-nuh/A_stop", device, budgets, points, expires, sos)

    private fun position(i: Int = 5, replay: Boolean = true, id: String = device, f: Fix = fixes[i], recent: List<Fix> = fixes.take(i)) =
        Messages.position(f, recent, id, true, "CAR", replay)
    private fun stopJson(replay: Boolean = true, type: String = "STOP") = when (type) {
        "SOS" -> Messages.sos(fixes[20], fixes.take(10), device, fixes[20].ts, replay)
        else -> Messages.stop(StopEvent("DROP_4S", fixes[20], fixes.take(10)), device, fixes[20].ts, replay)
    }
    private val posTopic = Topics.position(device)
    private val stopTopic = Topics.stop(device)

    // ---------------------------------------------------------------- closed by default

    @Test fun `a new gate is closed, sends nothing, and refuses a live message`() {
        val g = gate()
        assertEquals(ReplayGate.State.CLOSED, g.state); assertNull(g.closeReason)
        g.live.publish(posTopic, position(), 0)
        assertEquals(0, rec.sent.size); assertEquals(1, g.refused); assertEquals(0, g.sent)
        assertEquals(1, g.refusals()[Refusal.LIVE_ORIGIN])
    }

    @Test fun `without a lease nothing can be sent because the only publisher comes from open`() {
        val g = gate()
        assertNull(g.open(lease(), clockSynced = false), "no clock sync: no lease")
        assertEquals(ReplayGate.State.CLOSED, g.state)
        assertNull(gate().open(lease(expires = now - 1)), "a lease that has already expired never opens")
        assertEquals(0, rec.sent.size)
    }

    @Test fun `an open gate sends a valid replay position and counts it`() {
        val g = gate(); val pub = g.open(lease())!!
        assertEquals(ReplayGate.State.OPEN, g.state)
        pub.publish(posTopic, position(), 0)
        assertEquals(1, rec.sent.size); assertEquals(1, g.sent); assertEquals(1, g.sentOf(Kind.POSITION)); assertEquals(0, g.refused)
        assertEquals(0, rec.sent.single().third, "QoS is passed through unchanged")
    }

    // ---------------------------------------------------------------- live origin

    @Test fun `a live-origin message is refused even with a lease open, and closes the gate`() {
        val g = gate(); val pub = g.open(lease())!!
        g.live.publish(posTopic, position(), 0)
        assertEquals(ReplayGate.State.CLOSED, g.state); assertEquals(CloseReason.LIVE_ORIGIN_MESSAGE, g.closeReason)
        pub.publish(posTopic, position(), 0)
        assertEquals(0, rec.sent.size, "after it closes, even the replay publisher sends nothing")
    }

    @Test fun `a live location fix reaching the replay side closes the gate`() {
        val g = gate(); val pub = g.open(lease())!!
        pub.publish(posTopic, position(1), 0)
        g.liveFixSeen()
        assertEquals(CloseReason.LIVE_FIX_SEEN, g.closeReason)
        pub.publish(posTopic, position(2), 0)
        assertEquals(1, rec.sent.size)
    }

    @Test fun `closing one gate does not affect another, and a closed gate's publisher is refused`() {
        val a = gate(); val b = gate()
        val pubA = a.open(lease())!!; b.open(lease())!!
        a.end(CloseReason.CANCELLED)
        pubA.publish(posTopic, position(), 0)
        assertEquals(0, rec.sent.size); assertEquals(1, a.refusals()[Refusal.NOT_OPEN])
        assertEquals(ReplayGate.State.OPEN, b.state, "an unrelated gate is not affected")
    }

    // ---------------------------------------------------------------- content checks, each closes

    private fun refusedAndClosed(why: Refusal, send: (Publisher) -> Unit) {
        val g = gate(); val pub = g.open(lease())!!
        send(pub)
        assertEquals(0, rec.sent.size, "$why: nothing sent")
        assertEquals(1, g.refusals()[why], "$why: refused for that reason")
        assertEquals(ReplayGate.State.CLOSED, g.state, "$why: and the gate closes")
        assertEquals(CloseReason.REFUSED_MESSAGE, g.closeReason)
        pub.publish(posTopic, position(), 0)                 // a good message afterwards is still refused
        assertEquals(0, rec.sent.size)
    }

    @Test fun `replay false is refused and closes`() = refusedAndClosed(Refusal.NOT_REPLAY) { it.publish(posTopic, position(replay = false), 0) }

    @Test fun `a missing replay flag is refused and closes`() = refusedAndClosed(Refusal.NOT_REPLAY) {
        it.publish(posTopic, JSONObject(position()).also { j -> j.remove("replay") }.toString(), 0)
    }

    @Test fun `another device id in the message is refused and closes`() = refusedAndClosed(Refusal.WRONG_DEVICE) {
        it.publish(posTopic, position(id = "ap-south-1:someone-else"), 0)
    }

    @Test fun `another device's topic is refused and closes`() = refusedAndClosed(Refusal.WRONG_TOPIC) {
        it.publish(Topics.position("ap-south-1:someone-else"), position(), 0)
    }

    @Test fun `a control topic is refused and closes`() = refusedAndClosed(Refusal.WRONG_TOPIC) { it.publish(Topics.control(device), position(), 0) }

    @Test fun `an alert topic is refused and closes`() = refusedAndClosed(Refusal.WRONG_TOPIC) { it.publish(Topics.alert(device), position(), 0) }

    @Test fun `unreadable JSON is refused and closes`() = refusedAndClosed(Refusal.UNREADABLE) { it.publish(posTopic, "{not json", 0) }

    @Test fun `an SOS when the lease does not allow one is refused and closes`() = refusedAndClosed(Refusal.SOS_NOT_LEASED) {
        it.publish(stopTopic, stopJson(type = "SOS"), 1)
    }

    @Test fun `a stop-topic message of an unknown type is refused and closes`() = refusedAndClosed(Refusal.WRONG_KIND) {
        it.publish(stopTopic, JSONObject(stopJson()).put("type", "PANIC").toString(), 1)
    }

    @Test fun `a replay stop with replay false is refused and closes`() = refusedAndClosed(Refusal.NOT_REPLAY) { it.publish(stopTopic, stopJson(replay = false), 1) }

    @Test fun `an ack that does not name this run is refused and closes`() = refusedAndClosed(Refusal.WRONG_RUN) {
        it.publish(Topics.ack(device), JSONObject().put("deviceId", device).put("trialId", "someone-elses-run").toString(), 1)
    }

    @Test fun `an SOS passes only when the lease allows it`() {
        val g = gate(); val pub = g.open(lease(budgets = mapOf(Kind.SOS to 1), sos = true))!!
        pub.publish(stopTopic, stopJson(type = "SOS"), 1)
        assertEquals(1, rec.sent.size); assertEquals(1, g.sentOf(Kind.SOS))
    }

    // ---------------------------------------------------------------- source provenance: accidental live location

    @Test fun `a position that is not a point of the approved trace is refused and closes`() = refusedAndClosed(Refusal.POSITION_NOT_IN_TRACE) {
        val other = Fix(fixes[5].ts, 28.495586, 77.088241, 5f, 0f, null, 0)        // a simulated Gurugram point: not on the trace
        it.publish(posTopic, position(f = other), 0)
    }

    @Test fun `a recent fix that is not part of the trace is refused too`() = refusedAndClosed(Refusal.POSITION_NOT_IN_TRACE) {
        val stray = Fix(fixes[3].ts, 28.0, 77.0, 5f, 0f, null, 0)
        it.publish(posTopic, position(i = 5, recent = listOf(fixes[4], stray)), 0)
    }

    @Test fun `every message of a full run's positions passes the trace check`() {
        val g = gate(); val pub = g.open(lease(budgets = mapOf(Kind.POSITION to 500)))!!
        val recent = ArrayDeque<Fix>()
        for (f in fixes) {
            pub.publish(posTopic, Messages.position(f, recent.toList().takeLast(5), device, true, "CAR", true), 0)
            recent.addLast(f)
        }
        assertEquals(fixes.size, rec.sent.size); assertEquals(0, g.refused); assertEquals(ReplayGate.State.OPEN, g.state)
    }

    // ---------------------------------------------------------------- budget

    @Test fun `one message past a kind's budget is refused and closes the gate`() {
        val g = gate(); val pub = g.open(lease(budgets = mapOf(Kind.POSITION to 3, Kind.STOP to 1)))!!
        repeat(3) { pub.publish(posTopic, position(it + 1), 0) }
        assertEquals(3, rec.sent.size); assertEquals(ReplayGate.State.OPEN, g.state)
        pub.publish(posTopic, position(4), 0)
        assertEquals(3, rec.sent.size); assertEquals(CloseReason.BUDGET_EXCEEDED, g.closeReason)
        pub.publish(stopTopic, stopJson(), 1)
        assertEquals(3, rec.sent.size, "closed for good: the stop's own unused budget does not reopen it")
    }

    @Test fun `each kind has its own budget`() {
        val g = gate(); val pub = g.open(lease(budgets = mapOf(Kind.POSITION to 2, Kind.STOP to 1)))!!
        pub.publish(posTopic, position(1), 0); pub.publish(posTopic, position(2), 0)
        pub.publish(stopTopic, stopJson(), 1)                        // positions are used up, the stop still has its own
        assertEquals(3, rec.sent.size); assertEquals(1, g.sentOf(Kind.STOP)); assertEquals(ReplayGate.State.OPEN, g.state)
        pub.publish(stopTopic, stopJson(), 1)
        assertEquals(CloseReason.BUDGET_EXCEEDED, g.closeReason); assertEquals(3, rec.sent.size)
    }

    @Test fun `a kind with no budget at all is refused and closes`() {
        val g = gate(); val pub = g.open(lease(budgets = mapOf(Kind.POSITION to 5)))!!
        pub.publish(stopTopic, stopJson(), 1)
        assertEquals(0, rec.sent.size); assertEquals(CloseReason.BUDGET_EXCEEDED, g.closeReason)
    }

    // ---------------------------------------------------------------- the ways it closes

    @Test fun `replay end, failure, cancel, service destroyed and lost clock sync each close it for good`() {
        for (why in listOf(CloseReason.REPLAY_END, CloseReason.REPLAY_FAILED, CloseReason.CANCELLED, CloseReason.SERVICE_DESTROYED, CloseReason.CLOCK_SYNC_LOST)) {
            rec.sent.clear()
            val g = gate(); val pub = g.open(lease())!!
            pub.publish(posTopic, position(1), 0)
            g.end(why)
            assertEquals(ReplayGate.State.CLOSED, g.state); assertEquals(why, g.closeReason)
            pub.publish(posTopic, position(2), 0)
            assertEquals(1, rec.sent.size, "$why: nothing after it closed")
            g.end(CloseReason.CANCELLED); assertEquals(why, g.closeReason, "the first reason stays")
        }
    }

    @Test fun `an expired lease closes the gate, even when nothing is sent`() {
        val g = gate(); val pub = g.open(lease(expires = start + 5_000))!!
        pub.publish(posTopic, position(1), 0)
        now = start + 5_000
        assertEquals(ReplayGate.State.CLOSED, g.state); assertEquals(CloseReason.EXPIRED, g.closeReason)
        pub.publish(posTopic, position(2), 0)
        assertEquals(1, rec.sent.size)
    }

    @Test fun `a transport that throws closes the gate`() {
        val g = gate(); val pub = g.open(lease())!!
        rec.failWith = RuntimeException("socket gone")
        pub.publish(posTopic, position(1), 0)                         // does not propagate
        assertEquals(CloseReason.TRANSPORT_ERROR, g.closeReason)
        rec.failWith = null
        pub.publish(posTopic, position(2), 0)
        assertEquals(0, rec.sent.size)
    }

    @Test fun `an exception inside the gate itself closes it and never opens it`() {
        var boom = false
        val g = ReplayGate({ if (boom) throw IllegalStateException("clock failed") else now }, { link })
        val pub = g.open(lease())!!
        boom = true
        pub.publish(posTopic, position(1), 0)
        assertEquals(CloseReason.GATE_ERROR, g.closeReason)
        boom = false
        pub.publish(posTopic, position(2), 0)
        assertEquals(0, rec.sent.size)
    }

    @Test fun `a lease is used once, and a new gate after a restart starts closed`() {
        val g = gate(); val pub = g.open(lease())!!
        g.end(CloseReason.REPLAY_END)
        assertNull(g.open(lease()), "a closed gate does not reopen for a new lease")
        pub.publish(posTopic, position(1), 0)
        assertEquals(0, rec.sent.size)
        val g2 = gate(); assertNotNull(g2.open(lease())); assertNull(g2.open(lease()), "a second open on an open gate is refused")
        // a restart is a new object: it starts closed, with no memory of any lease, and shares no state with the old one
        val fresh = gate()
        assertEquals(ReplayGate.State.CLOSED, fresh.state); assertNull(fresh.closeReason); assertEquals(0, fresh.sent)
        assertEquals(ReplayGate.State.OPEN, g2.state)
    }

    @Test fun `a gate that was ended before it ever opened can never open`() {
        val g = gate(); g.end(CloseReason.SERVICE_DESTROYED)
        assertNull(g.open(lease()))
    }

    // ---------------------------------------------------------------- reconnect

    @Test fun `with no link a message is dropped, never queued, and costs no budget, and after reconnect only new messages flow`() {
        val g = gate(); val pub = g.open(lease(budgets = mapOf(Kind.POSITION to 2)))!!
        link = null
        pub.publish(posTopic, position(1), 0); pub.publish(posTopic, position(2), 0); pub.publish(posTopic, position(3), 0)
        assertEquals(3, g.dropped); assertEquals(0, g.sent); assertEquals(0, rec.sent.size); assertEquals(ReplayGate.State.OPEN, g.state)
        val second = Recorder(); link = second                            // a reconnect: a new transport object
        pub.publish(posTopic, position(4), 0)
        assertEquals(1, second.sent.size, "only the new message goes out")
        assertEquals(0, rec.sent.size, "nothing queued earlier is replayed on the old or the new link")
        pub.publish(posTopic, position(5), 0); pub.publish(posTopic, position(6), 0)
        assertEquals(2, second.sent.size); assertEquals(CloseReason.BUDGET_EXCEEDED, g.closeReason, "the budget still counts only what was sent")
    }

    @Test fun `a closed gate stays closed through a reconnect`() {
        val g = gate(); val pub = g.open(lease())!!
        g.end(CloseReason.CANCELLED)
        val again = Recorder(); link = again
        pub.publish(posTopic, position(), 0)
        assertEquals(0, again.sent.size)
    }

    // ---------------------------------------------------------------- concurrency

    @Test fun `concurrent senders never exceed the budget`() {
        val g = gate(); val pub = g.open(lease(budgets = mapOf(Kind.POSITION to 100)))!!
        val pool = Executors.newFixedThreadPool(8)
        val go = CountDownLatch(1); val done = CountDownLatch(8); val failures = AtomicInteger()
        repeat(8) { t ->
            pool.execute {
                try { go.await(); repeat(60) { i -> pub.publish(posTopic, position(1 + (t * 7 + i) % 40), 0) } }
                catch (e: Throwable) { failures.incrementAndGet() } finally { done.countDown() }
            }
        }
        go.countDown(); assertTrue(done.await(30, TimeUnit.SECONDS)); pool.shutdownNow()
        assertEquals(0, failures.get())
        assertEquals(100, rec.sent.size, "exactly the budget went out, never one more")
        assertEquals(100, g.sent); assertEquals(CloseReason.BUDGET_EXCEEDED, g.closeReason)
        assertTrue(g.refused >= 1)
    }

    @Test fun `a close that races with senders is final and nothing is sent once it has happened`() {
        val g = gate(); val pub = g.open(lease(budgets = mapOf(Kind.POSITION to 100_000)))!!
        val pool = Executors.newFixedThreadPool(5)
        val go = CountDownLatch(1); val done = CountDownLatch(5)
        repeat(4) { pool.execute { go.await(); repeat(2000) { i -> pub.publish(posTopic, position(1 + i % 40), 0) }; done.countDown() } }
        pool.execute { go.await(); Thread.sleep(2); g.end(CloseReason.CANCELLED); done.countDown() }
        go.countDown(); assertTrue(done.await(60, TimeUnit.SECONDS)); pool.shutdownNow()
        val atClose = rec.sent.size
        pub.publish(posTopic, position(), 0)
        assertEquals(atClose, rec.sent.size); assertEquals(CloseReason.CANCELLED, g.closeReason)
    }

    // ---------------------------------------------------------------- the run, wired as the plan describes

    private fun newRun(g: ReplayGate, sched: ManualScheduler) = ReplayRun(g, { now }, sched)
    private fun detector() = StopDetector(StopConfig()) { _, _ -> false }
    private fun startRun(run: ReplayRun, budgets: Map<Kind, Int>, synced: Boolean = true, csvText: String = csv) =
        run.start(runId, "dme-nuh/A_stop", csvText, device, "CAR", budgets, 3_600_000, start, synced, ::detector)

    /** The exact message counts of this trace, found by running it through a recording pipeline with no gate at all. */
    private fun dryRunCounts(): Pair<Int, Int> {
        val out = mutableListOf<Pair<String, String>>()
        val rec = object : Publisher { override fun publish(topic: String, json: String, qos: Int) { out += topic to json } }
        val p = Pipeline(device, "CAR", rec, detector(), isReplay = { true })
        fixes.forEach(p::onFix)
        return out.count { it.first == posTopic } to out.count { it.first == stopTopic }
    }

    @Test fun `a full replay run publishes exactly the budgeted counts, then closes at replay end`() {
        val (positions, stops) = dryRunCounts()
        assertEquals(fixes.size, positions); assertEquals(1, stops, "A_stop makes one stop")
        val g = gate(); val sched = ManualScheduler(); val run = newRun(g, sched)
        assertTrue(startRun(run, mapOf(Kind.POSITION to positions, Kind.STOP to stops)))
        sched.runAll()
        assertEquals(positions, g.sentOf(Kind.POSITION)); assertEquals(stops, g.sentOf(Kind.STOP))
        assertEquals(positions + stops, rec.sent.size); assertEquals(0, g.refused)
        assertEquals(CloseReason.REPLAY_END, g.closeReason); assertEquals(ReplayGate.State.CLOSED, g.state)
        // every message was addressed to this device's own topics and is marked replay
        assertTrue(rec.sent.all { (t, j, _) -> (t == posTopic || t == stopTopic) && JSONObject(j).getBoolean("replay") })
        // the exact message list, for reading (written under build/, not part of the repository)
        val dump = File("build/replay-gate-dry-run.txt")
        dump.parentFile.mkdirs()
        dump.writeText(
            "Dry run of trace dme-nuh/A_stop through ReplayGate with an in-memory recorder (no network).\n" +
                "device $device, run $runId, budgets POSITION=$positions STOP=$stops\n" +
                "sent ${rec.sent.size} (positions ${g.sentOf(Kind.POSITION)}, stops ${g.sentOf(Kind.STOP)}), refused ${g.refused}, dropped ${g.dropped}, closed: ${g.closeReason}\n\n" +
                rec.sent.joinToString("\n") { (t, j, q) -> "QoS$q $t " + JSONObject(j).let { m -> "type=${m.optString("type", "POSITION")} replay=${m.getBoolean("replay")} ts=${m.optLong("ts", m.optLong("t0"))} lat=${m.getDouble("lat")} lon=${m.getDouble("lon")}" } },
        )
    }

    @Test fun `a run whose budget is one short closes at that point, having sent exactly the budget`() {
        val (positions, _) = dryRunCounts()
        val g = gate(); val sched = ManualScheduler(); val run = newRun(g, sched)
        assertTrue(startRun(run, mapOf(Kind.POSITION to positions - 1, Kind.STOP to 1)))
        sched.runAll()
        assertEquals(positions - 1, g.sentOf(Kind.POSITION)); assertEquals(CloseReason.BUDGET_EXCEEDED, g.closeReason)
        assertEquals(positions - 1 + g.sentOf(Kind.STOP), rec.sent.size)
    }

    @Test fun `an unreadable trace never opens the gate`() {
        val g = gate(); val sched = ManualScheduler(); val run = newRun(g, sched)
        assertFalse(startRun(run, mapOf(Kind.POSITION to 10), csvText = "tOffsetMs,lat,lon\n0,notanumber"))
        assertEquals(ReplayGate.State.CLOSED, g.state); assertEquals(CloseReason.REPLAY_FAILED, g.closeReason)
        val empty = gate()
        assertFalse(startRun(newRun(empty, sched), mapOf(Kind.POSITION to 10), csvText = "tOffsetMs,lat,lon,accM,speedKmh,headingDeg\n"))
        assertEquals(CloseReason.REPLAY_FAILED, empty.closeReason)
        assertEquals(0, rec.sent.size)
    }

    @Test fun `no clock sync means no run`() {
        val g = gate(); val sched = ManualScheduler()
        assertFalse(startRun(newRun(g, sched), mapOf(Kind.POSITION to 10), synced = false))
        assertEquals(ReplayGate.State.CLOSED, g.state); assertEquals(0, sched.size, "nothing was even scheduled")
    }

    @Test fun `cancelling mid-run stops the fixes and closes the gate`() {
        val g = gate(); val sched = ManualScheduler(); val run = newRun(g, sched)
        assertTrue(startRun(run, mapOf(Kind.POSITION to 500, Kind.STOP to 5)))
        sched.runAll(limit = 10)                                         // ten fixes in
        val before = rec.sent.size
        run.cancel()
        sched.runAll()                                                    // the rest are still scheduled, but the source is stopped
        assertEquals(before, rec.sent.size); assertEquals(CloseReason.CANCELLED, g.closeReason)
    }

    @Test fun `service destroyed and clock sync lost mid-run each close it`() {
        val cases: List<Pair<(ReplayRun) -> Unit, CloseReason>> = listOf(
            Pair({ r: ReplayRun -> r.serviceDestroyed() }, CloseReason.SERVICE_DESTROYED),
            Pair({ r: ReplayRun -> r.clockSyncLost() }, CloseReason.CLOCK_SYNC_LOST),
        )
        for ((act, why) in cases) {
            rec.sent.clear()
            val g = gate(); val sched = ManualScheduler(); val run = newRun(g, sched)
            startRun(run, mapOf(Kind.POSITION to 500, Kind.STOP to 5)); sched.runAll(limit = 5)
            val before = rec.sent.size; act(run); sched.runAll()
            assertEquals(before, rec.sent.size); assertEquals(why, g.closeReason)
        }
    }

    @Test fun `a live fix pushed at the run closes the gate and stops the replay`() {
        val g = gate(); val sched = ManualScheduler(); val run = newRun(g, sched)
        startRun(run, mapOf(Kind.POSITION to 500, Kind.STOP to 5)); sched.runAll(limit = 4)
        val before = rec.sent.size
        run.onLiveFix(Fix(now, 28.495586, 77.088241, 5f, 0f, null, 0))
        sched.runAll()
        assertEquals(before, rec.sent.size); assertEquals(CloseReason.LIVE_FIX_SEEN, g.closeReason)
        assertTrue(rec.sent.none { (_, j, _) -> "28.495586" in j }, "the live position never left")
    }

    @Test fun `the run's SOS needs the lease to allow it`() {
        val g = gate(); val sched = ManualScheduler(); val run = newRun(g, sched)
        // A_stop ends standing still, so an SOS is possible by the app's own rule, but this lease does not allow one
        startRun(run, mapOf(Kind.POSITION to 500, Kind.STOP to 5, Kind.SOS to 1)); sched.runAll()
        run.sos()
        assertTrue(rec.sent.none { (_, j, _) -> JSONObject(j).optString("type") == "SOS" })
    }

    // ---------------------------------------------------------------- telemetry withholding is untouched

    @Test fun `with a lease open the live telemetry gate still withholds everything, and the replay run never touches it`() {
        val liveTarget = Recorder(); var withholdReads = 0
        val live = TelemetryGate({ withholdReads++; true }, { object : Publisher { override fun publish(topic: String, json: String, qos: Int) { liveTarget.send(topic, json, qos) } } })
        val (positions, stops) = dryRunCounts()
        val g = gate(); val sched = ManualScheduler(); val run = newRun(g, sched)
        startRun(run, mapOf(Kind.POSITION to positions, Kind.STOP to stops))
        // real-GPS-style traffic through the live pipeline while the lease is open: all withheld
        val livePipeline = Pipeline(device, "CAR", live, detector(), isReplay = { false })
        TestFixtures.fixes(TestFixtures.repeat(75f, 13) + listOf(40f, 20f, 8f)).forEach(livePipeline::onFix)
        sched.runAll()
        assertEquals(0, liveTarget.sent.size, "nothing live was sent"); assertEquals(0, live.sent)
        assertTrue(live.withheld >= 16); assertTrue(withholdReads >= 16, "the live gate consulted its withholding switch for every message")
        assertEquals(positions + stops, rec.sent.size, "the replay run sent only its own budget")
        assertTrue(rec.sent.none { (_, j, _) -> "28.1012" in j }, "no live fix's position is in anything the replay path sent")
    }

    // ---------------------------------------------------------------- synthetic preview cannot trigger telemetry or incidents

    private fun appSources(): List<File> = appMainDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    @Test fun `the synthetic weather preview exists only in the display code and never reaches publishing or the service`() {
        val previewWords = listOf("WeatherPreview", "syntheticStaleFog", "syntheticHighFog", "syntheticLowFog")
        val files = appSources()
        assertTrue(files.size > 20, "the app sources were found")
        val users = files.filter { f -> previewWords.any { it in f.readText() } }.map { it.name }.toSet()
        assertEquals(setOf("DriveScreen.kt", "FogDriveState.kt", "Sheets.kt"), users, "only these files mention the preview")
        // none of them publishes, builds an outgoing message, or builds a pipeline
        for (name in users) {
            val text = files.first { it.name == name }.readText()
            for (word in listOf("publish(", "Messages.position", "Messages.stop", "Messages.sos", "Messages.ack", "Pipeline(", "TelemetryGate")) {
                assertFalse(word in text, "$name must not contain $word")
            }
        }
        // the service that owns the pipeline and every transmit path never reads the preview
        val service = files.first { it.name == "FogDriveService.kt" }.readText()
        assertFalse("WeatherPreview" in service || "setWeatherPreview" in service, "FogDriveService does not know the preview exists")
    }

    @Test fun `no outgoing message is built from a forecast, and the debug test route calls no router or publisher`() {
        val builder = File(TestFixtures.dataDir.parentFile, "android/core/src/main/kotlin/org/kohra/net/Messages.kt").readText()
        assertFalse("CorridorFog" in builder || "synthetic" in builder.lowercase(), "no outgoing message is built from a forecast")
        val route = appSources().first { it.name == "TestRoute.kt" }.readText()
        assertFalse("publish(" in route || "OkHttp" in route || "URL(" in route, "the test route calls nothing")
    }
}
