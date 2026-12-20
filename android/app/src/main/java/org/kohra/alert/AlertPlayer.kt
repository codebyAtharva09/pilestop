package org.kohra.alert

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import org.kohra.alert.VoicePlan
import kotlin.math.PI
import kotlin.math.sin

/**
 * Plays an alert: a soft two-tone chime, then (for CONFIRMED) the spoken clips, on the alarm stream so it is audible with the
 * screen off, with transient audio focus and a volume ramp from 0.3 to 1.0 over 1 s (a sudden blast could itself cause harsh braking).
 * The clips are res/raw/<name>_en and <name>_hi (see VoicePlan); a clip missing in the chosen language falls back to English, and a
 * clip missing in both degrades to the chime alone; it never means silence.
 *
 * [speak] is the quieter second path for advice that is not an alarm (fog ahead, "drive carefully", distance milestones, GPS lost): no chime,
 * navigation-guidance audio that lowers other sound instead of stopping it. It never talks over a warning, and a warning cuts it off.
 *
 * `onStarted` is called the moment the first sound starts: that instant is t4 in the latency report.
 */
class AlertPlayer(private val ctx: Context) {
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val main = Handler(Looper.getMainLooper())
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
    private val guideAttrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private var focus: AudioFocusRequest? = null
    private var guideFocus: AudioFocusRequest? = null
    private var warning: Chain? = null
    private var advice: Chain? = null
    /** True from the start of a confirmed warning until its voice ends: a soft chime or advice must wait (see AlertHandler.wouldCutOffWarning). */
    @Volatile var voiceActive = false
        private set

    /** Told true when a spoken clip starts and false when the last one of its run ends (the red warning page stays only while this is true). */
    @Volatile var onSpeaking: ((Boolean) -> Unit)? = null

    /** [clips] are VoicePlan clip names, said in [lang] ("en" or "hi") after the chime when [withVoice]. */
    fun play(clips: List<String>, withVoice: Boolean, lang: String, onStarted: () -> Unit) {
        if (withVoice) { voiceActive = true; main.post { stopAdvice() } }
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(attrs).setAcceptsDelayedFocusGain(false).build()
        focus = req
        audio.requestAudioFocus(req)

        val chime = chimeTrack()
        chime.setVolume(0.3f)
        chime.play()
        onStarted()                                                  // t4: the first sound has started
        ramp(1_000) { chime.setVolume(it) }
        main.postDelayed({
            runCatching { chime.stop(); chime.release() }
            val ids = if (withVoice) resolve(clips, lang) else emptyList()
            if (ids.isEmpty()) abandon()                              // no clip (or none wanted): the chime was the warning
            else Chain(ids, attrs, rampUp = true) { abandon() }.also { warning = it }.next()
        }, CHIME_MS + 50L)
    }

    /** Advice in the driver's language; skipped while a warning is speaking. Safe to call from any thread. */
    fun speak(clips: List<String>, lang: String, urgent: Boolean = false): Boolean = main.post {
        if (voiceActive) return@post
        val ids = resolve(clips, lang)
        if (ids.isEmpty()) return@post
        // something is being said: this one waits its turn (the latest waiting one is kept), it is not lost
        if (!urgent && advice != null) { pendingAdvice = clips to lang; return@post }
        stopAdvice()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(guideAttrs).setAcceptsDelayedFocusGain(false).build()
        guideFocus = req
        audio.requestAudioFocus(req)
        var self: Chain? = null
        self = Chain(ids, guideAttrs, rampUp = false) {
            // finished: it is no longer "being said", and whatever waited is said now
            if (advice === self) advice = null
            releaseGuideFocus()
            pendingAdvice?.let { (c, l) -> pendingAdvice = null; speak(c, l) }
        }
        advice = self
        self.next()
    }
    private var pendingAdvice: Pair<List<String>, String>? = null

    private fun stopAdvice() { advice?.cancel(); advice = null; pendingAdvice = null; releaseGuideFocus() }
    private fun releaseGuideFocus() { guideFocus?.let { audio.abandonAudioFocusRequest(it) }; guideFocus = null }

    private fun resolve(clips: List<String>, lang: String): List<Int> = clips.mapNotNull { c ->
        listOf(VoicePlan.resource(c, lang)).firstNotNullOfOrNull { n ->
            ctx.resources.getIdentifier(n, "raw", ctx.packageName).takeIf { it != 0 }
        }
    }

    /** The clips one after another, each starting when the last ends. */
    private inner class Chain(val ids: List<Int>, val a: AudioAttributes, val rampUp: Boolean, val onDone: () -> Unit) {
        private var i = 0
        private var mp: MediaPlayer? = null
        private var cancelled = false
        fun next() {
            if (cancelled) return
            if (i == 0) onSpeaking?.invoke(true)
            if (i >= ids.size) { onSpeaking?.invoke(false); onDone(); return }
            val first = i == 0
            runCatching { android.util.Log.d("KohraVoice", "play " + ctx.resources.getResourceEntryName(ids[i])) }   // clip name only
            val m = MediaPlayer.create(ctx, ids[i++], a, audio.generateAudioSessionId()) ?: run { next(); return }
            mp = m
            m.setOnCompletionListener { it.release(); mp = null; next() }
            if (rampUp && first) { m.setVolume(0.3f, 0.3f); m.start(); ramp(1_000) { v -> runCatching { m.setVolume(v, v) } } } else m.start()
        }
        fun cancel() { cancelled = true; runCatching { mp?.stop(); mp?.release() }; mp = null }
    }

    private fun abandon() { voiceActive = false; warning = null; focus?.let { audio.abandonAudioFocusRequest(it) }; focus = null }

    private fun ramp(durationMs: Long, set: (Float) -> Unit) {
        val steps = 10
        for (i in 1..steps) main.postDelayed({ runCatching { set(0.3f + 0.7f * i / steps) } }, durationMs * i / steps)
    }

    /** Two 125 ms tones (880 Hz then 660 Hz), 250 ms in total, synthesised in memory. */
    private fun chimeTrack(): AudioTrack {
        val rate = 44_100
        val tone = { hz: Double, ms: Int ->
            ShortArray(rate * ms / 1000) { i ->
                val env = minOf(1.0, minOf(i, rate * ms / 1000 - i) / (rate * 0.01))   // 10 ms fade in/out
                (sin(2 * PI * hz * i / rate) * env * 0.5 * Short.MAX_VALUE).toInt().toShort()
            }
        }
        val pcm = tone(880.0, 125) + tone(660.0, 125)
        return AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(pcm.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build().also { it.write(pcm, 0, pcm.size) }
    }

    private companion object { const val CHIME_MS = 250L }
}
