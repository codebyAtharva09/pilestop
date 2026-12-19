package org.kohra.reliability

import org.kohra.Pipeline
import org.kohra.net.Delivery

/**
 * Sends one SOS and reports what really happened (FE-04). The message is rebuilt for every attempt from the freshest fix, so it is refused
 * the moment the vehicle moves or the GPS goes stale. It retries while it can for [windowMs], then says NOT SENT. It never says anyone received a warning.
 */
class SosSender(
    private val prepare: () -> Pipeline.SosPrep,
    private val send: (topic: String, json: String) -> Delivery,
    private val report: (SosUi.State) -> Unit,
    private val nowMs: () -> Long,
    private val sleep: (Long) -> Unit,
    private val windowMs: Long = 20_000L,
    private val pauseMs: Long = 2_000L,
) {
    /** Blocking: run it off the main thread. Returns the final state; [cancelled] stops it without a final report. */
    fun run(cancelled: () -> Boolean): SosUi.State? {
        val deadline = nowMs() + windowMs
        var attempt = 0
        var last = Delivery.NO_LINK
        while (!cancelled() && nowMs() < deadline) {
            when (val p = prepare()) {
                is Pipeline.SosPrep.Refused -> return SosUi.refused(p.reason).also(report)
                is Pipeline.SosPrep.Ready -> {
                    attempt++
                    report(SosUi.sending(attempt))
                    last = send(p.topic, p.json)
                    when (last) {
                        Delivery.BROKER_ACKED -> return SosUi.sent(acked = true).also(report)
                        Delivery.HANDED_OFF -> return SosUi.sent(acked = false).also(report)
                        Delivery.WITHHELD -> return SosUi.refused(SosUi.Refusal.TELEMETRY_OFF).also(report)
                        else -> { var left = pauseMs; while (left > 0 && !cancelled()) { val s = minOf(left, 250L); sleep(s); left -= s } }
                    }
                }
            }
        }
        if (cancelled()) return null
        val why = if (last == Delivery.NO_LINK) "no connection to the Kohra server" else "the server did not confirm receipt"
        return SosUi.notSent(why).also(report)
    }
}
