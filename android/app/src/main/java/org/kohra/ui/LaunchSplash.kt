package org.kohra.ui

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay
import org.kohra.R

/** Brand navy (#0A131A): the same colour as the system splash and the launcher icon background. */
val SplashNavy = Color(0xFF0A131A)

/**
 * The splash video player. [preload] is called from Activity.onCreate, so the decoder is prepared while the first frame is
 * still being laid out; playback starts the moment the TextureView's surface exists (the earliest it can). Main thread only.
 * Plain MediaPlayer, muted, no looping, no audio focus request: alert audio and navigation voice are untouched.
 */
object SplashPlayer {
    private var mp: MediaPlayer? = null
    private var prepared = false
    private var started = false
    private var surface: Surface? = null
    var onFirstFrame: (() -> Unit)? = null
    var onDone: (() -> Unit)? = null
    val hasPlayer get() = mp != null

    fun preload(context: Context) {
        release()
        try {
            val p = MediaPlayer()
            mp = p
            context.resources.openRawResourceFd(R.raw.kohra_splash).use { p.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            p.setVolume(0f, 0f)
            p.isLooping = false
            p.setOnPreparedListener { prepared = true; startIfReady() }
            p.setOnInfoListener { _, what, _ -> if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) onFirstFrame?.invoke(); false }
            p.setOnCompletionListener { onDone?.invoke() }
            p.setOnErrorListener { _, _, _ -> onDone?.invoke(); true }
            p.prepareAsync()
        } catch (_: Exception) { release() }
    }

    fun attach(s: Surface) { surface = s; mp?.setSurface(s); startIfReady() }

    private fun startIfReady() {
        val p = mp ?: return
        if (prepared && surface != null && !started) { started = true; runCatching { p.start() } }
    }

    fun release() {
        mp?.let { runCatching { it.setOnCompletionListener(null); it.setOnErrorListener(null); it.setOnInfoListener(null); it.stop() }; runCatching { it.release() } }
        mp = null; prepared = false; started = false
        surface?.let { runCatching { it.release() } }; surface = null
        onFirstFrame = null; onDone = null
    }
}

/**
 * The 4 s animated launch splash (res/raw/kohra_splash.mp4, bundled so it works offline): played once, muted, in its own
 * 9:16 shape on brand navy. Calls [onFinished] (idempotent for the caller) when playback ends, fails, is late to start, or the
 * app leaves the screen: it never makes anyone wait. [onFirstFrame] lets the caller start composing the app.
 */
@Composable
fun LaunchSplash(onFirstFrame: () -> Unit, onFinished: () -> Unit) {
    val finished by rememberUpdatedState(onFinished)
    val firstFrameCb by rememberUpdatedState(onFirstFrame)
    var shown by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { delay(SplashPolicy.FIRST_FRAME_DEADLINE_MS); if (!shown) finished() }   // no first frame in time: skip
    LaunchedEffect(Unit) { delay(SplashPolicy.HARD_CAP_MS); finished() }                           // never longer than this
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { finished() }                                   // left the screen: do not keep playing
    DisposableEffect(Unit) { onDispose { SplashPlayer.release() } }

    Box(
        Modifier.fillMaxSize().background(SplashNavy)
            .pointerInput(Unit) { detectTapGestures { } },   // the app underneath is already composing: keep touches off it until the splash ends
        contentAlignment = Alignment.Center,
    ) {
        AndroidView(
            modifier = Modifier.aspectRatio(720f / 1280f).graphicsLayer { alpha = if (shown) 1f else 0f },
            factory = { ctx ->
                TextureView(ctx).apply {
                    isOpaque = true
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                            if (!SplashPlayer.hasPlayer) { finished(); return }
                            SplashPlayer.onFirstFrame = { shown = true; firstFrameCb() }
                            SplashPlayer.onDone = { finished() }
                            SplashPlayer.attach(Surface(st))
                        }
                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { SplashPlayer.release(); return true }
                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                    }
                }
            },
        )
    }
}
