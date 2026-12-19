package org.kohra.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay
import org.kohra.R
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** Brand navy (#0A131A): the same colour as the system splash and the launcher icon background. */
val SplashNavy = Color(0xFF0A131A)
private val Mint = Color(0xFF4BE0A5)
private val Amber = Color(0xFFFFC857)

/** The app starts composing at this point of the animation, when the picture is completely still (logo and wordmark fully shown), so its work cannot make the motion stutter. */
private const val APP_READY_MS = 3_100L

/**
 * The 4 s launch animation, drawn in code (no video file, no decoder: it starts on the first frame and is sharp at any size):
 * fog on a night road, an amber beacon with rings, the road edges lighting up in mint, then the K logo and wordmark.
 * It is a stylised version of the original video sequence. Plays once; calls [onFinished] when done, or when the app leaves
 * the screen. [onFirstFrame] tells the caller it may now compose the app. The caller ends it at once for a hazard warning.
 */
@Composable
fun LaunchSplash(onFirstFrame: () -> Unit, onFinished: () -> Unit) {
    val finished by rememberUpdatedState(onFinished)
    val appReady by rememberUpdatedState(onFirstFrame)
    val k = ImageBitmap.imageResource(R.drawable.splash_k)
    val word = ImageBitmap.imageResource(R.drawable.splash_wordmark)
    var ms by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        val start = androidx.compose.runtime.withFrameNanos { it }
        var told = false
        while (true) {
            val now = androidx.compose.runtime.withFrameNanos { it }
            ms = (now - start) / 1_000_000
            if (!told && ms >= APP_READY_MS) { told = true; appReady() }
            if (ms >= SplashPolicy.VIDEO_MS) break
        }
        finished()
    }
    LaunchedEffect(Unit) { delay(SplashPolicy.HARD_CAP_MS); finished() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { finished() }

    Canvas(
        Modifier.fillMaxSize().background(SplashNavy)
            .pointerInput(Unit) { detectTapGestures { } },   // keep touches off the app underneath until the splash ends
    ) { splashScene(ms, k, word) }
}

private fun seg(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)
private fun ease(x: Float) = x * x * (3 - 2 * x)

private fun DrawScope.splashScene(ms: Long, k: ImageBitmap, word: ImageBitmap) {
    val t = ms / 1000f
    // the scene keeps the original 9:16 shape, centred, on navy
    val fw = min(size.width, size.height * 9f / 16f)
    val fh = fw * 16f / 9f
    translate((size.width - fw) / 2f, (size.height - fh) / 2f) {
        clipRect(0f, 0f, fw, fh) { frame(t, fw, fh, k, word) }
    }
}

private fun DrawScope.frame(t: Float, w: Float, h: Float, k: ImageBitmap, word: ImageBitmap) {
    val a = ease(seg(t, 0f, 0.45f)) * (1f - ease(seg(t, 2.2f, 2.9f)))   // the scene fades in, then out to navy behind the logo
    val v = Offset(w / 2f, h * 0.47f)                                   // vanishing point
    val c = Offset(w / 2f, h * 0.46f)                                   // beacon

    // night sky and ground
    drawRect(Brush.verticalGradient(listOf(Color(0xFF04090F), Color(0xFF111C26), Color(0xFF060B11)), startY = 0f, endY = h), alpha = a)

    // road
    val road = Path().apply { moveTo(v.x, v.y); lineTo(-w * 0.3f, h); lineTo(w * 1.3f, h); close() }
    drawPath(road, Brush.verticalGradient(listOf(Color(0xFF1A2631), Color(0xFF0A1118)), startY = v.y, endY = h), alpha = a * 0.95f)
    for (side in listOf(-1f, 1f)) {   // faint guard rails
        drawLine(Color(0xFF8FA2AF), v, Offset(w / 2f + side * w * 0.95f, h * 0.86f), strokeWidth = 2f, alpha = a * 0.22f)
    }

    // mint road edges light up from the horizon towards the viewer
    val g = ease(seg(t, 1.0f, 2.1f))
    if (g > 0f) for (side in listOf(-1f, 1f)) {
        val end = Offset(w / 2f + side * w * 0.52f, h)
        val tip = Offset(v.x + (end.x - v.x) * g, v.y + (end.y - v.y) * g)
        for ((wid, al) in listOf(0.075f to 0.10f, 0.035f to 0.20f, 0.012f to 0.95f)) {
            val half = w * wid * g / 2f
            val p = Path().apply { moveTo(v.x, v.y); lineTo(tip.x - half, tip.y); lineTo(tip.x + half, tip.y); close() }
            drawPath(p, lerp(Mint, Color.White, if (wid < 0.02f) 0.35f else 0f), alpha = a * al)
        }
    }

    // centre dashes flowing towards the viewer
    val dashIn = ease(seg(t, 0.2f, 0.9f))
    val dashCol = lerp(Color(0xFFC9D3DA), Mint, ease(seg(t, 1.2f, 2.0f)))
    for (i in 0 until 9) {
        val s = ((i / 9f) + t * 0.33f) % 1f
        val q = s * s
        val y = v.y + (h - v.y) * q
        drawRect(dashCol, Offset(w / 2f - (w * 0.012f * q + 1f) / 2f, y), Size(w * 0.012f * q + 1f, h * 0.10f * q + 2f), alpha = a * dashIn * (0.25f + 0.65f * q))
    }

    // beacon: glow, core, expanding rings
    val o = ease(seg(t, 0.3f, 1.0f)) * (1f - ease(seg(t, 1.8f, 2.5f)) * 0.85f)
    if (o > 0f) {
        val pulse = 1f + 0.06f * sin(t * 2f * PI.toFloat() * 1.5f)
        drawCircle(Brush.radialGradient(listOf(Amber.copy(alpha = 0.55f), Amber.copy(alpha = 0.16f), Color.Transparent), center = c, radius = w * 0.4f * o * pulse), radius = w * 0.4f * o * pulse, center = c, alpha = a)
        drawCircle(Color(0xFFFFE9B8), radius = w * 0.02f * pulse, center = c, alpha = a * o)
        for (j in 0 until 3) {
            val age = ((t - 0.5f - j * 0.45f) / 1.7f)
            if (age in 0f..1f) drawCircle(Amber, radius = w * (0.06f + 0.44f * ease(age)), center = c, alpha = a * (1f - age) * 0.8f, style = Stroke(width = 2.5f + 2f * (1f - age)))
        }
    }

    // drifting fog banks
    val fog = listOf(
        floatArrayOf(0.15f, 0.44f, 0.34f, 0.7f, 0.0f), floatArrayOf(0.85f, 0.43f, 0.36f, 0.5f, 1.6f), floatArrayOf(0.5f, 0.50f, 0.42f, 0.4f, 3.1f),
        floatArrayOf(0.2f, 0.78f, 0.40f, 0.55f, 2.0f), floatArrayOf(0.78f, 0.86f, 0.46f, 0.45f, 4.0f), floatArrayOf(0.45f, 0.95f, 0.50f, 0.35f, 5.2f),
        floatArrayOf(0.05f, 0.30f, 0.30f, 0.6f, 0.7f),
    )
    for (f in fog) {
        val x = w * f[0] + sin(t * f[3] + f[4]) * w * 0.09f
        val y = h * f[1] + sin(t * f[3] * 0.7f + f[4]) * h * 0.012f
        val r = w * f[2]
        drawCircle(Brush.radialGradient(listOf(Color(0xFFB9C6D0).copy(alpha = 0.20f), Color(0xFF8FA2AF).copy(alpha = 0.07f), Color.Transparent), center = Offset(x, y), radius = r), radius = r, center = Offset(x, y), alpha = a)
    }

    // logo
    val lk = ease(seg(t, 1.5f, 2.4f))
    if (lk > 0f) {
        val kw = w * 0.58f
        val kh = kw * k.height / k.width
        val sc = 0.9f + 0.1f * lk
        val cy = h * 0.43f
        drawCircle(Brush.radialGradient(listOf(Mint.copy(alpha = 0.22f * lk), Color.Transparent), center = Offset(w / 2f, cy), radius = kw * 0.75f), radius = kw * 0.75f, center = Offset(w / 2f, cy))
        drawImage(k, dstOffset = IntOffset((w / 2f - kw * sc / 2f).toInt(), (cy - kh * sc / 2f).toInt()), dstSize = IntSize((kw * sc).toInt(), (kh * sc).toInt()), alpha = lk, filterQuality = FilterQuality.High)
        val wa = ease(seg(t, 2.4f, 3.0f))
        if (wa > 0f) {
            val ww = w * 0.66f
            val wh = ww * word.height / word.width
            val wy = h * 0.43f + kh / 2f + h * 0.05f + (1f - wa) * h * 0.012f
            drawImage(word, dstOffset = IntOffset((w / 2f - ww / 2f).toInt(), wy.toInt()), dstSize = IntSize(ww.toInt(), wh.toInt()), alpha = wa, filterQuality = FilterQuality.High)
        }
    }
}
