package org.kohra.replaytx

import org.json.JSONObject
import org.kohra.net.Publisher
import org.kohra.net.Topics
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The fail-closed, replay-only outbound gate (designed in the AWS verification plan, section 3.2). It exists so that a
 * replayed trace could one day be sent to a test environment WITHOUT ever switching on the all-or-nothing telemetry
 * switch that real GPS also goes through. It is built and tested here offline only: nothing in the app uses it, and the
 * only transports in this repository are in-memory recorders. Nothing here can open a socket.
 *
 * How it stays safe, each point enforced in code and tested:
 *  1. **Closed by default.** A new gate is closed. It opens only for one [ReplayLease] (a run id, one approved trace, the
 *     device's own id, a message budget per kind, an absolute expiry) and never remembers one: a lease lives in memory, is
 *     used once, and a new gate (after a restart) starts closed.
 *  2. **Replay origin, by construction.** Messages reach the transport only through the one [Publisher] that [open]
 *     returns, bound to that lease's private token. The publisher [live] refuses everything, and any message from it while
 *     the lease is open closes the gate. Live location has no path in: [liveFixSeen] closes the gate too.
 *  3. **Every message is read before it goes.** Its topic must be this device's own position / stop / ack topic, its JSON
 *     must say `replay:true` and carry this device's id, and every position it carries must be a point of the approved
 *     trace (so a real or any other position cannot leave even if something upstream were mis-wired). Anything else is
 *     refused AND closes the gate.
 *  4. **Budget.** Each kind has its own count; one more than declared is refused and closes the gate.
 *  5. **Closes on** replay end, failure, cancel, service destroyed, clock sync lost, expiry, a live fix, a refused message,
 *     a gate or transport exception. After closing it stays closed until a new gate and lease.
 *  6. **Ambiguity closes.** No transport, unreadable JSON, an unknown topic: nothing is sent. A missing link while open drops the
 *     message (counted, never queued, so a reconnect cannot replay old traffic) but does not consume budget.
 *
 * Thread-safe: every decision is made under one lock, so concurrent senders can never exceed a budget.
 */
class ReplayGate(private val clock: () -> Long, private val transport: () -> Transport?) {
    /** What a message is, for budgeting. */
    enum class Kind { POSITION, STOP, SOS, ACK }

    enum class State { CLOSED, OPEN }

    enum class CloseReason {
        REPLAY_END, REPLAY_FAILED, CANCELLED, SERVICE_DESTROYED, CLOCK_SYNC_LOST, EXPIRED, LIVE_FIX_SEEN, LIVE_ORIGIN_MESSAGE,
        BUDGET_EXCEEDED, REFUSED_MESSAGE, GATE_ERROR, TRANSPORT_ERROR,
    }

    /** Why a message was not sent. */
    enum class Refusal {
        NOT_OPEN, LIVE_ORIGIN, WRONG_TOKEN, UNREADABLE, WRONG_TOPIC, NOT_REPLAY, WRONG_DEVICE, WRONG_KIND, SOS_NOT_LEASED,
        POSITION_NOT_IN_TRACE, BUDGET_EXCEEDED, EXPIRED, WRONG_RUN,
    }

    /** What the gate sends through. Production would wrap an MQTT connection; here only recorders implement it. */
    fun interface Transport { fun send(topic: String, json: String, qos: Int) }

    /**
     * The one permission to transmit. [budgets] is the number of messages per kind (a kind not listed has none). [approvedPoints]
     * are the (lat, lon) pairs of the one approved trace: positions in a message must be among them. [allowSos] must be set for a
     * SOS to pass at all.
     */
    class ReplayLease(
        val runId: String,
        val traceId: String,
        val deviceId: String,
        val budgets: Map<Kind, Int>,
        val approvedPoints: Set<Pair<Double, Double>>,
        val expiresAtMs: Long,
        val allowSos: Boolean = false,
    ) {
        init {
            require(runId.isNotBlank() && traceId.isNotBlank() && deviceId.isNotBlank()) { "a lease needs a run, a trace and a device" }
            require(budgets.isNotEmpty() && budgets.values.all { it >= 0 }) { "a lease needs a budget" }
            require(approvedPoints.isNotEmpty()) { "a lease needs the approved trace's points" }
        }
    }

    private val lock = Any()
    private var lease: ReplayLease? = null
    private var token: Any? = null
    private val used = mutableMapOf<Kind, Int>()
    private val refusedBy = mutableMapOf<Refusal, Int>()
    private var closed: CloseReason? = null
    private val everOpened = AtomicBoolean(false)

    /** Messages that went to the transport. */
    var sent = 0; private set
    /** Messages refused. */
    var refused = 0; private set
    /** Messages dropped because there was no link at the moment (not refused, not queued, no budget used). */
    var dropped = 0; private set

    val state: State get() = synchronized(lock) { expire(); if (lease != null && closed == null) State.OPEN else State.CLOSED }
    val closeReason: CloseReason? get() = synchronized(lock) { expire(); closed }

    private fun expire() { val l = lease; if (l != null && closed == null && clock() >= l.expiresAtMs) closeNow(CloseReason.EXPIRED) }
    fun sentOf(kind: Kind): Int = synchronized(lock) { used[kind] ?: 0 }
    fun refusals(): Map<Refusal, Int> = synchronized(lock) { refusedBy.toMap() }

    /** The publisher for LIVE messages: it never sends. A message through it while the gate is open closes the gate. */
    val live: Publisher = publisher { _, _, _ -> synchronized(lock) { refuse(Refusal.LIVE_ORIGIN, closeIfOpen = CloseReason.LIVE_ORIGIN_MESSAGE) } }

    /**
     * Opens the gate for [lease] and returns the one publisher that may send under it. Refused (null) if the gate was ever opened
     * before (a lease is used once), if the lease has already expired, or if [clockSynced] is false.
     */
    fun open(lease: ReplayLease, clockSynced: Boolean = true): Publisher? = synchronized(lock) {
        if (everOpened.get() || closed != null) return null
        if (!clockSynced || clock() >= lease.expiresAtMs) return null
        everOpened.set(true)
        this.lease = lease
        val mine = Any()
        token = mine
        publisher { topic, json, qos -> publishAs(mine, topic, json, qos) }
    }

    private fun publisher(f: (String, String, Int) -> Unit): Publisher = object : Publisher {
        override fun publish(topic: String, json: String, qos: Int) = f(topic, json, qos)
    }

    /** A live location fix reached the replay side: closes the gate. (The replay side must only ever see replayed fixes.) */
    fun liveFixSeen() = synchronized(lock) { closeNow(CloseReason.LIVE_FIX_SEEN) }

    /** Replay end, failure, cancel, service destroyed, clock sync lost: closes the gate for good. */
    fun end(reason: CloseReason) = synchronized(lock) { closeNow(reason) }

    private fun closeNow(reason: CloseReason) {
        if (closed == null) { closed = reason; token = null }
    }

    private fun refuse(why: Refusal, closeIfOpen: CloseReason? = null) {
        refused++
        refusedBy[why] = (refusedBy[why] ?: 0) + 1
        if (closeIfOpen != null && lease != null) closeNow(closeIfOpen)
    }

    private fun publishAs(who: Any, topic: String, json: String, qos: Int) {
        // every decision under the lock; the send itself after it, so a slow transport never holds other senders
        val out: Transport? = synchronized(lock) {
            try {
                expire()
                val l = lease
                if (l == null || closed != null) { refuse(Refusal.NOT_OPEN); return@synchronized null }
                if (who !== token) { refuse(Refusal.WRONG_TOKEN, CloseReason.REFUSED_MESSAGE); return@synchronized null }
                val kind = classify(l, topic, json) ?: return@synchronized null
                val limit = l.budgets[kind] ?: 0
                if ((used[kind] ?: 0) >= limit) { refuse(Refusal.BUDGET_EXCEEDED, CloseReason.BUDGET_EXCEEDED); return@synchronized null }
                val t = transport()
                if (t == null) { dropped++; return@synchronized null }        // no link: dropped, never queued, no budget used
                used[kind] = (used[kind] ?: 0) + 1
                sent++
                t
            } catch (e: Exception) {
                refused++
                closeNow(CloseReason.GATE_ERROR)
                null
            }
        }
        if (out != null) try { out.send(topic, json, qos) } catch (e: Exception) { synchronized(lock) { closeNow(CloseReason.TRANSPORT_ERROR) } }
    }

    /** The kind of a valid message, or null (after refusing it, closing the gate) for anything this lease does not allow. */
    private fun classify(l: ReplayLease, topic: String, json: String): Kind? {
        fun bad(why: Refusal): Kind? { refuse(why, CloseReason.REFUSED_MESSAGE); return null }
        val j = try { JSONObject(json) } catch (e: Exception) { return bad(Refusal.UNREADABLE) }
        val kind: Kind = when (topic) {
            Topics.position(l.deviceId) -> Kind.POSITION
            Topics.stop(l.deviceId) -> when (j.optString("type")) {
                "STOP" -> Kind.STOP
                "SOS" -> { if (!l.allowSos) return bad(Refusal.SOS_NOT_LEASED); Kind.SOS }
                else -> return bad(Refusal.WRONG_KIND)
            }
            Topics.ack(l.deviceId) -> Kind.ACK
            else -> return bad(Refusal.WRONG_TOPIC)       // any other topic, including another device's, control and alert topics
        }
        if (j.optString("deviceId") != l.deviceId) return bad(Refusal.WRONG_DEVICE)
        if (kind == Kind.ACK) {
            // an acknowledgement has no position and no replay flag; it must name this run
            if (j.optString("trialId") != l.runId) return bad(Refusal.WRONG_RUN)
            return kind
        }
        if (!j.has("replay") || j.optBoolean("replay", false) != true) return bad(Refusal.NOT_REPLAY)
        if (!j.has("lat") || !j.has("lon")) return bad(Refusal.UNREADABLE)
        if (!inTrace(l, j.getDouble("lat"), j.getDouble("lon"))) return bad(Refusal.POSITION_NOT_IN_TRACE)
        // the recent fixes a message carries are positions too: each must be a point of the trace
        for (key in listOf("recent", "trace")) {
            val arr = j.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) {
                val f = arr.optJSONObject(i) ?: return bad(Refusal.UNREADABLE)
                if (!inTrace(l, f.optDouble("lat", Double.NaN), f.optDouble("lon", Double.NaN))) return bad(Refusal.POSITION_NOT_IN_TRACE)
            }
        }
        return kind
    }

    private fun inTrace(l: ReplayLease, lat: Double, lon: Double): Boolean =
        !lat.isNaN() && !lon.isNaN() && Pair(lat, lon) in l.approvedPoints
}
