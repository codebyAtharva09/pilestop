package org.kohra.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.floor
import kotlin.math.pow

/**
 * Procedural fractal-noise mist, made once per appearance and cached: seamless (periodic) value noise summed over five
 * octaves, turned into a translucent cool-grey texture. Nothing is drawn per frame beyond placing the cached bitmaps.
 */
object FogNoise {
    private val cache = HashMap<String, Bitmap>()

    @Synchronized
    fun bitmap(dark: Boolean, seed: Int, w: Int = 256, h: Int = 128): Bitmap =
        cache.getOrPut("$dark/$seed/$w/$h") { make(dark, seed, w, h) }

    private fun hash(x: Int, y: Int, seed: Int): Float {
        var n = x * 374761393 + y * 668265263 + seed * 1442695041
        n = (n xor (n ushr 13)) * 1274126177
        n = n xor (n ushr 16)
        return (n and 0xFFFFFF) / 16777215f
    }

    private fun smooth(t: Float) = t * t * (3 - 2 * t)

    /** Value noise on a lattice of [cx] by [cy] cells that wraps, so the texture tiles without a seam. */
    private fun noise(u: Float, v: Float, cx: Int, cy: Int, seed: Int): Float {
        val x = u * cx
        val y = v * cy
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val fx = smooth(x - x0)
        val fy = smooth(y - y0)
        fun at(i: Int, j: Int) = hash(Math.floorMod(i, cx), Math.floorMod(j, cy), seed)
        val a = at(x0, y0) + (at(x0 + 1, y0) - at(x0, y0)) * fx
        val b = at(x0, y0 + 1) + (at(x0 + 1, y0 + 1) - at(x0, y0 + 1)) * fx
        return a + (b - a) * fy
    }

    private fun make(dark: Boolean, seed: Int, w: Int, h: Int): Bitmap {
        // cool silver-blue on the dark ground, cool slate on the light one
        val r = if (dark) 0xCB else 0x5B
        val g = if (dark) 0xD7 else 0x6B
        val b = if (dark) 0xE5 else 0x80
        val maxAlpha = if (dark) 0.95f else 0.80f
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var sum = 0f
            var amp = 0.5f
            var total = 0f
            var cells = 3
            for (o in 0 until 5) {
                sum += noise(x / w.toFloat(), y / h.toFloat(), cells, maxOf(2, cells / 2), seed + o * 31) * amp
                total += amp
                amp *= 0.5f
                cells *= 2
            }
            val n = sum / total                                     // 0..1, mostly near the middle
            val t = ((n - 0.30f) / 0.36f).coerceIn(0f, 1f)           // keep the clouds, clear the gaps between them
            val a = (smooth(t).pow(1.15f) * maxAlpha * 255).toInt()
            px[y * w + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }
}

/**
 * The weather card's illustration: a calm cool sky, three layers of feathered mist, denser as the risk is higher. It is a
 * picture, not a map: it shows no place and no extent. It drifts slowly only when [animate] is true (parked, no hazard on the
 * screen); otherwise it is a still frame.
 */
@Composable
fun FogAtmosphere(density: Float, animate: Boolean, modifier: Modifier = Modifier, dark: Boolean = isDarkTheme, fadeTo: Color = KohraColors.Card) {
    val layers: List<ImageBitmap> = remember(dark) { listOf(11, 29, 47).map { FogNoise.bitmap(dark, it).asImageBitmap() } }
    val phase = if (animate) {
        rememberInfiniteTransition(label = "fog").animateFloat(
            0f, 1f, infiniteRepeatable(tween(90_000, easing = LinearEasing), RepeatMode.Restart), label = "drift",
        ).value
    } else 0.22f
    val sky = if (dark) listOf(Color(0xFF0F1620), Color(0xFF2A3B50)) else listOf(Color(0xFFB9C6D3), Color(0xFFE3E8ED))
    Canvas(
        modifier
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithContent {
                drawContent()
                // soft edges: the mist thins towards the bottom (into the card) and towards the sides
                drawRect(
                    Brush.verticalGradient(0f to Color.Black, 0.38f to Color.Black, 0.92f to Color.Transparent, 1f to Color.Transparent),
                    blendMode = BlendMode.DstIn,
                )
                drawRect(
                    Brush.horizontalGradient(0f to Color.Transparent, 0.05f to Color.Black, 0.95f to Color.Black, 1f to Color.Transparent),
                    blendMode = BlendMode.DstIn,
                )
            },
    ) {
        drawRect(Brush.verticalGradient(sky))
        val d = density.coerceIn(0f, 1f)
        // (width in canvas widths, height in canvas heights, speed, alpha, vertical offset)
        val spec = listOf(
            floatArrayOf(1.8f, 1.1f, 1.0f, 0.80f, -0.05f),
            floatArrayOf(1.3f, 0.9f, -0.65f, 0.95f, 0.10f),
            floatArrayOf(2.6f, 1.3f, 0.35f, 0.60f, -0.15f),
        )
        spec.forEachIndexed { i, s ->
            val tileW = (size.width * s[0]).toInt().coerceAtLeast(1)
            val tileH = (size.height * s[1]).toInt().coerceAtLeast(1)
            val shift = ((phase * s[2] * tileW) % tileW + tileW) % tileW
            var x = -shift.toInt()
            while (x < size.width) {
                drawImage(
                    layers[i], dstOffset = IntOffset(x, (size.height * s[4]).toInt()), dstSize = IntSize(tileW, tileH),
                    alpha = (s[3] * d).coerceIn(0f, 1f), filterQuality = FilterQuality.High,
                )
                x += tileW
            }
        }
    }
}
