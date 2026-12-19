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
import kotlin.math.PI
import kotlin.math.sin

/**
 * Plays an alert: a soft two-tone chime, then (for CONFIRMED) one generic cached voice clip (no distance is spoken), on the alarm
 * stream so it is audible with the screen off, with transient audio focus and a volume ramp from
 * 0.3 to 1.0 over 1 s (a sudden blast could itself cause harsh braking).
 *
 * `onStarted` is called the moment the first sound starts: that instant is t4 in the latency report.
 * The clip is res/raw/confirmed_generic (interim offline-made WAV; scripts/render_clips.py renders the Polly version). A missing clip
 * degrades to the chime alone; it never means silence.
 */
class AlertPlayer(private val ctx: Context) {
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val main = Handler(Looper.getMainLooper())
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
    private var focus: AudioFocusRequest? = null
    private var chimeNow: AudioTrack? = null
    private var clipNow: MediaPlayer? = null

    fun play(clipName: String, withVoice: Boolean, onStarted: () -> Unit) {
        stopCurrent()          // one sound at a time: an earlier play's pending steps must not release this one's focus
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(attrs).setAcceptsDelayedFocusGain(false).build()
        focus = req
        audio.requestAudioFocus(req)

        val chime = chimeTrack()
        chimeNow = chime
        chime.setVolume(0.3f)
        chime.play()
        onStarted()                                                  // t4: the first sound has started
        ramp(1_000) { chime.setVolume(it) }
        main.postDelayed({
            runCatching { chime.stop(); chime.release() }
            chimeNow = null
            if (withVoice) playClip(clipName) else abandon()
        }, CHIME_MS + 50L)
    }

    private fun playClip(name: String) {
        val id = ctx.resources.getIdentifier(name, "raw", ctx.packageName)
        if (id == 0) { abandon(); return }                           // clip not rendered yet: chime only
        val mp = MediaPlayer.create(ctx, id, attrs, audio.generateAudioSessionId()) ?: run { abandon(); return }
        mp.setVolume(0.3f, 0.3f)
        clipNow = mp
        mp.setOnCompletionListener { it.release(); clipNow = null; abandon() }
        mp.start()
        ramp(1_000) { mp.setVolume(it, it) }
    }

    /** Silence what an earlier alert is still doing. Called on the same thread as [play]'s delayed steps or before them. */
    private fun stopCurrent() {
        main.removeCallbacksAndMessages(null)
        chimeNow?.let { runCatching { it.stop(); it.release() } }
        chimeNow = null
        clipNow?.let { runCatching { it.stop(); it.release() } }
        clipNow = null
        abandon()
    }

    private fun abandon() { focus?.let { audio.abandonAudioFocusRequest(it) }; focus = null }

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
