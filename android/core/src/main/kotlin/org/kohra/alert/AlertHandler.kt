package org.kohra.alert

import org.kohra.net.Alert

/**
 * Decides whether and what to play for an incoming alert. Pure logic; the Android side plays the clip.
 *
 *  - An alert received late (after expiresAt = t3 + 30 s) is stale and must never play: the vehicle
 *    may be past the stop by then, and a late warning could cause harsh braking.
 *  - The same alertId arriving twice (MQTT QoS 1 redelivery) plays once.
 *  - A replay alert only plays on a phone in replay mode, and a real alert never plays on a phone in
 *    replay mode, so a test can never warn a real driver and the reverse.
 */
class AlertHandler(private val inReplayMode: () -> Boolean = { false }) {
    private val seen = LinkedHashSet<String>()

    fun shouldPlay(a: Alert, nowMs: Long): Boolean {
        if (nowMs > a.expiresAt) return false
        if (a.replay != inReplayMode()) return false
        return seen.add(a.alertId).also { if (seen.size > 200) seen.remove(seen.first()) }
    }

    /**
     * Raw clip name: possible_chime, or confirmed_500 / _1000 / _2000 / _3000 by distance bucket, with "_hi" added for
     * the Hindi voice. English is the default and the fallback for any other value. The chime has no language.
     */
    fun clipFor(a: Alert, voice: String = "en"): String =
        if (a.level == "POSSIBLE") "possible_chime"
        else "confirmed_${nearestBucket(a.distanceBucketM)}" + if (voice == "hi") "_hi" else ""

    /** Only CONFIRMED gets a voice; a single unconfirmed stop is a chime only. */
    fun hasVoice(a: Alert): Boolean = a.level == "CONFIRMED"

    private fun nearestBucket(m: Int): Int = BUCKETS.minByOrNull { Math.abs(it - m) }!!

    companion object {
        val BUCKETS = listOf(500, 1000, 2000, 3000)
        val CLIPS = listOf("possible_chime") + BUCKETS.map { "confirmed_$it" } + BUCKETS.map { "confirmed_${it}_hi" }
    }
}
