package org.kohra.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import org.kohra.R
import org.kohra.geo.MapStyle
import org.maplibre.android.maps.ImageContent
import org.maplibre.android.maps.ImageStretches

/**
 * The map's own images, drawn in code (no sprite sheet): the vehicle seen from above (nose up; the map turns it
 * to the heading), a dot for when the heading is not reliable, the red hazard sign, and the rounded bubbles behind
 * the route times. Blue is the vehicle and the route, red only the hazard.
 */
object MapIcons {
    private const val BLUE = 0xFF2F80ED.toInt()
    private const val BLUE_LIGHT = 0xFF5BA0FF.toInt()
    private const val BLUE_DEEP = 0xFF1B5BB8.toInt()
    private const val GLASS = 0xFF0E1C2A.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val SHADOW = 0x8C000000.toInt()

    /** A clean top-down car, nose up: blue body with a light front, dark glass, white outline and a soft shadow. */
    fun car(ctx: Context): Bitmap {
        val d = ctx.resources.displayMetrics.density
        val w = (34 * d).toInt(); val h = (54 * d).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val body = RectF(w * 0.18f, h * 0.06f, w * 0.82f, h * 0.94f)
        val r = w * 0.22f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // shadow
        c.drawRoundRect(RectF(body.left, body.top + 2 * d, body.right, body.bottom + 2 * d), r, r,
            p.apply { color = SHADOW; maskFilter = BlurMaskFilter(3.5f * d, BlurMaskFilter.Blur.NORMAL) })
        p.maskFilter = null
        // body, lighter at the nose
        p.shader = LinearGradient(0f, body.top, 0f, body.bottom, BLUE_LIGHT, BLUE_DEEP, Shader.TileMode.CLAMP)
        c.drawRoundRect(body, r, r, p)
        p.shader = null
        // windscreen and rear window
        val glass = Path().apply {
            moveTo(body.left + w * 0.07f, body.top + h * 0.30f)
            quadTo(w / 2f, body.top + h * 0.21f, body.right - w * 0.07f, body.top + h * 0.30f)
            lineTo(body.right - w * 0.11f, body.top + h * 0.43f)
            lineTo(body.left + w * 0.11f, body.top + h * 0.43f)
            close()
        }
        c.drawPath(glass, p.apply { color = GLASS })
        c.drawRoundRect(RectF(body.left + w * 0.12f, body.bottom - h * 0.20f, body.right - w * 0.12f, body.bottom - h * 0.10f),
            3 * d, 3 * d, p.apply { color = GLASS })
        // roof highlight and headlights
        c.drawRoundRect(RectF(body.left + w * 0.12f, body.top + h * 0.45f, body.right - w * 0.12f, body.bottom - h * 0.24f),
            4 * d, 4 * d, p.apply { color = BLUE })
        p.color = WHITE
        c.drawCircle(body.left + w * 0.12f, body.top + h * 0.05f, 1.8f * d, p)
        c.drawCircle(body.right - w * 0.12f, body.top + h * 0.05f, 1.8f * d, p)
        // outline
        c.drawRoundRect(body, r, r, p.apply { style = Paint.Style.STROKE; strokeWidth = 2f * d; color = WHITE })
        return bmp
    }

    fun dot(ctx: Context): Bitmap {
        val d = ctx.resources.displayMetrics.density
        val size = (24 * d).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = size / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawCircle(r, r, r - 1f, paint.apply { color = WHITE })
        c.drawCircle(r, r, r - 3.5f * d, paint.apply { color = BLUE })
        return bmp
    }

    /** The red warning sign (res/drawable-nodpi/kohra_hazard.png, the same image the navigation map uses). */
    fun hazard(ctx: Context): Bitmap {
        val raw = BitmapFactory.decodeResource(ctx.resources, R.drawable.kohra_hazard)
        val d = ctx.resources.displayMetrics.density
        val w = (40 * d).toInt()
        return Bitmap.createScaledBitmap(raw, w, w * raw.height / raw.width, true)
    }

    /** A rounded bubble that stretches around its text (icon-text-fit), only its middle stretching. */
    private fun bubble(ctx: Context, fill: Int, edge: Int): Bitmap {
        val d = ctx.resources.displayMetrics.density
        val s = (36 * d).toInt()
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val rect = RectF(1.5f * d, 1.5f * d, s - 1.5f * d, s - 1.5f * d)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawRoundRect(rect, 12 * d, 12 * d, p.apply { color = fill })
        c.drawRoundRect(rect, 12 * d, 12 * d, p.apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * d; color = edge })
        return bmp
    }

    /** Adds every image to a freshly loaded style (a style change drops them). */
    fun addTo(style: org.maplibre.android.maps.Style, ctx: Context) {
        style.addImage(MapStyle.ICON_CHEVRON, car(ctx))
        style.addImage(MapStyle.ICON_DOT, dot(ctx))
        style.addImage(MapStyle.ICON_HAZARD, hazard(ctx))
        val d = ctx.resources.displayMetrics.density
        val s = 36 * d
        val stretch = listOf(ImageStretches(13 * d, s - 13 * d))
        val content = ImageContent(10 * d, 8 * d, s - 10 * d, s - 8 * d)
        style.addImage(MapStyle.ICON_CALLOUT, bubble(ctx, 0xF0141F28.toInt(), 0xFF5C7388.toInt()), false, stretch, stretch, content)
        style.addImage(MapStyle.ICON_CALLOUT_SEL, bubble(ctx, 0xFF2F80ED.toInt(), 0xFFFFFFFF.toInt()), false, stretch, stretch, content)
    }
}
