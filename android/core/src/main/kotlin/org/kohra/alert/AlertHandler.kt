package org.kohra.alert

import org.kohra.net.Alert

/**
 * Decides whether and what to play for an incoming alert. Pure logic; the Android side plays the clip.
 *
 *  - An alert received late (after expiresAt = t3 + 30 s) is stale and must never play: the vehicle
 *    may be past the stop by then, and a late warning could cause harsh braking.
 *  - The same alertId arriving twice (MQTT QoS 1 redelivery, or the server retrying a publish) plays once. Only a repeat of the
 *    same alertId is suppressed: a legitimate update has a NEW alertId (the POSSIBLE chime is followed by the CONFIRMED voice
 *    for the same incident) and always plays.
 *  - A late POSSIBLE chime for an incident whose CONFIRMED warning has already played is dropped: it must never sound like a downgrade.
 *  - A replay alert only plays on a phone in replay mode, and a real alert never plays on a phone in
 *    replay mode, so a test can never warn a real driver and the reverse.
 */
class AlertHandler(private val inReplayMode: () -> Boolean = { false }) {
    private val seen = LinkedHashSet<String>()
    private val confirmedIncidents = LinkedHashSet<String>()
    private var confirmedPlayedAtMs: Long? = null

    fun shouldPlay(a: Alert, nowMs: Long): Boolean {
        if (nowMs > a.expiresAt) return false
        if (a.replay != inReplayMode()) return false
        if (a.level == "POSSIBLE" && a.incidentId in confirmedIncidents) return false
        val first = seen.add(a.alertId).also { if (seen.size > 200) seen.remove(seen.first()) }
        if (first && a.level == "CONFIRMED") confirmedPlayedAtMs = nowMs
        if (first && a.level == "CONFIRMED") confirmedIncidents.add(a.incidentId).also { if (confirmedIncidents.size > 50) confirmedIncidents.remove(confirmedIncidents.first()) }
        return first
    }

    /** A caution about another stop must not cut off a warning that is still speaking, or repaint it amber. */
    fun wouldCutOffWarning(a: Alert, nowMs: Long): Boolean =
        a.level == "POSSIBLE" && confirmedPlayedAtMs?.let { nowMs - it < CONFIRMED_HOLD_MS } == true

    /**
     * Raw clip name. POSSIBLE is the chime. CONFIRMED is one generic spoken warning that states no distance (FE-10: the backend's
     * bucket is a coarse range, so a clip that says "500 metres" claims more precision than exists). The distance-bucket clips
     * (confirmed_500 / _1000 / _2000 / _3000, and "_hi" for the Hindi voice) are kept and selected only when [pointDistance] is true,
     * which the app does not do ([POINT_DISTANCE_CLIPS] is false) until the team decides to accept that wording.
     */
    fun clipFor(a: Alert, voice: String = "en", pointDistance: Boolean = POINT_DISTANCE_CLIPS): String = when {
        a.level == "POSSIBLE" -> "possible_chime"
        !pointDistance -> GENERIC_CLIP
        else -> "confirmed_${nearestBucket(a.distanceBucketM)}" + if (voice == "hi") "_hi" else ""
    }

    /** Only CONFIRMED gets a voice; a single unconfirmed stop is a chime only. */
    fun hasVoice(a: Alert): Boolean = a.level == "CONFIRMED"

    private fun nearestBucket(m: Int): Int = BUCKETS.minByOrNull { Math.abs(it - m) }!!

    companion object {
        /** As long as the full-screen warning stays up. */
        const val CONFIRMED_HOLD_MS = 20_000L
        const val GENERIC_CLIP = "confirmed_generic"
        /** Decision pending: the main branch's Polly clips say a point distance; the Phase 3C finding FE-10 says they must not. */
        const val POINT_DISTANCE_CLIPS = false
        val BUCKETS = listOf(500, 1000, 2000, 3000)
        val CLIPS = listOf("possible_chime", GENERIC_CLIP) + BUCKETS.map { "confirmed_$it" } + BUCKETS.map { "confirmed_${it}_hi" }
    }
}
