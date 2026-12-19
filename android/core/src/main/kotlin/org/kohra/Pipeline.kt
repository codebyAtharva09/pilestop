package org.kohra

import org.kohra.detect.StopDetector
import org.kohra.model.Fix
import org.kohra.net.Messages
import org.kohra.net.Publisher
import org.kohra.net.Topics
import org.kohra.reliability.GpsHealth
import org.kohra.reliability.SosUi
import org.kohra.ui.UiRules

/**
 * Fix in, messages out: the same pipeline for real GPS and for a replayed trace.
 * Publishes a position for every fix (1 Hz, with the last 5 fixes), runs the stop rule, and
 * publishes a stop event when it fires. Every message carries `replay`, so a replay can never be
 * mistaken for a real vehicle (and the reverse) anywhere downstream.
 */
class Pipeline(
    private val deviceId: String,
    private val vehicleType: String,
    private val publisher: Publisher,
    private val detector: StopDetector,
    private val isReplay: () -> Boolean,
    private val isFogDrive: () -> Boolean = { true },
    private val corridorHint: () -> String? = { null },
) {
    private val recent = ArrayDeque<Fix>()
    var lastFix: Fix? = null
        private set
    var stopsPublished = 0
        private set

    /** A parked phone has no GPS heading, and the server cannot tell which carriageway it is on without one. */
    private var movingHeading: Float? = null

    fun onFix(raw: Fix) {
        if (raw.headingDeg != null) movingHeading = raw.headingDeg
        val f = if (raw.headingDeg == null) raw.copy(headingDeg = movingHeading) else raw
        lastFix = f
        // no speed reading: nothing is published for this fix and it takes no part in stop detection. Publishing 0 km/h would tell the
        // cloud the vehicle stopped; the next fix with a speed carries on as usual (FE-06)
        if (!f.speedKnown) return
        recent.addLast(f)
        while (recent.size > 10) recent.removeFirst()

        publisher.publish(
            Topics.position(deviceId),
            Messages.position(f, recent.toList().dropLast(1), deviceId, isFogDrive(), vehicleType, isReplay(), corridorHint = corridorHint(), fogReport = FogReport.active(f.ts)),
            qos = 0,
        )
        detector.onFix(f)?.let { ev ->
            publisher.publish(Topics.stop(deviceId), Messages.stop(ev, deviceId, ev.fix.ts, isReplay()), qos = 1)
            stopsPublished++
        }
    }

    sealed interface SosPrep {
        data class Ready(val topic: String, val json: String) : SosPrep
        data class Refused(val reason: SosUi.Refusal) : SosPrep
    }

    /**
     * SOS from the driver screen. Needs a fix that is fresh ([nowMs] is network time, like [Fix.ts]) with a KNOWN speed under 5 km/h.
     * Building the message does not send it: the caller sends it and reports the result (FE-04).
     */
    fun prepareSos(nowMs: Long): SosPrep {
        val f = lastFix ?: return SosPrep.Refused(SosUi.Refusal.NO_FIX)
        if (nowMs - f.ts > GpsHealth.LOST_AFTER_MS) return SosPrep.Refused(SosUi.Refusal.GPS_STALE)
        if (!f.speedKnown) return SosPrep.Refused(SosUi.Refusal.SPEED_UNKNOWN)
        if (!UiRules.sosEnabled(f.speedKmh)) return SosPrep.Refused(SosUi.Refusal.MOVING)
        return SosPrep.Ready(Topics.stop(deviceId), Messages.sos(f, recent.toList(), deviceId, f.ts, isReplay()))
    }

    /**
     * "Report fog here": accepted only with a fresh, accurate fix with a KNOWN speed that shows the vehicle stopped. The service also
     * requires a supported road. Returns false if refused.
     */
    fun reportFog(nowMs: Long): Boolean {
        val f = lastFix ?: return false
        if (nowMs - f.ts > 10_000 || f.accM > 30f || !f.speedKnown || !UiRules.sosEnabled(f.speedKmh)) return false
        FogReport.mark(f.ts, f.lat, f.lon)
        return true
    }

    /** Fire-and-forget form (the offline replay run and older callers): publishes at once and says only whether it was built. */
    fun sos(nowMs: Long = lastFix?.ts ?: 0L): Boolean {
        val p = prepareSos(nowMs) as? SosPrep.Ready ?: return false
        publisher.publish(p.topic, p.json, qos = 1)
        return true
    }
}
