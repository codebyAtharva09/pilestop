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
     * Clip name: possible_chime, or one generic spoken clip (VoicePlan.WARN_STOPPED, in the chosen language) for every CONFIRMED distance bucket.
     * The bucket is a coarse range (the backend's wire clipId still says confirmed_NNN), so no clip may state a
     * point distance such as "500 metres": that is more precision than the backend has.
     */
    fun clipFor(a: Alert): String = if (a.level == "POSSIBLE") "possible_chime" else GENERIC_CLIP

    /**
     * A soft chime (no voice) must never cut off a red warning that is still speaking: it would take the audio focus and end it early.
     * A new confirmed warning is let through (it is the same or a more serious message).
     */
    fun wouldCutOffWarning(a: Alert, voiceActive: Boolean): Boolean = voiceActive && !hasVoice(a)

    /** Only CONFIRMED gets a voice; a single unconfirmed stop is a chime only. */
    fun hasVoice(a: Alert): Boolean = a.level == "CONFIRMED"

    companion object {
        const val GENERIC_CLIP = VoicePlan.WARN_STOPPED
        val CLIPS = listOf("possible_chime", GENERIC_CLIP)
    }
}
