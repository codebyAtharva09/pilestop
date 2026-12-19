package org.kohra.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.core.content.ContextCompat
import org.kohra.R
import org.kohra.geo.MapStyle
import org.maplibre.android.maps.ImageContent
import org.maplibre.android.maps.ImageStretches

/**
 * The map's own images, drawn in code (no sprite sheet): the vehicle seen from above (nose up; the map turns it
 * to the heading), a dot for when the heading is not reliable, the red hazard sign, the rounded bubbles behind the
 * route times, and one pin per kind of place. Blue is the vehicle and the route, red only the hazard; the place pins
 * are light, so they read apart from both and show what they are by their symbol.
 */
object MapIcons {
    private const val BLUE = 0xFF438BFF.toInt()
    private const val WHITE = 0xFFF1F5F9.toInt()
    private const val INK = 0xFF0B111A.toInt()
    /** The pins on the light map: dark slate with a white symbol, so they stand out on white roads and warm land. */
    private const val SLATE = 0xFF263545.toInt()
    private const val BLUE_DAY = 0xFF2B6EF2.toInt()

    /** The vehicle, from res/drawable/kohra_car_icon.xml (the same artwork the navigation marker uses). */
    fun car(ctx: Context): Bitmap {
        val d = ctx.resources.displayMetrics.density
        val drawable = ContextCompat.getDrawable(ctx, R.drawable.kohra_car_icon)!!
        val w = (38 * d).toInt(); val h = (61 * d).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, w, h)
        drawable.draw(Canvas(bmp))
        return bmp
    }

    fun dot(ctx: Context, dark: Boolean = true): Bitmap {
        val d = ctx.resources.displayMetrics.density
        val size = (24 * d).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = size / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        if (!dark) c.drawCircle(r, r, r, paint.apply { color = SLATE })
        c.drawCircle(r, r, r - 1f * d, paint.apply { color = if (dark) WHITE else 0xFFFFFFFF.toInt() })
        c.drawCircle(r, r, r - 3.5f * d, paint.apply { color = if (dark) BLUE else BLUE_DAY })
        return bmp
    }

    /** The red warning sign (res/drawable-nodpi/kohra_hazard.png, the same image the navigation map uses). */
    fun hazard(ctx: Context): Bitmap {
        val d = ctx.resources.displayMetrics.density
        val size = (30 * d).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = size / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawCircle(r, r, r, paint.apply { color = 0xFFFFFFFF.toInt() })
        c.drawCircle(r, r, r - 3f * d, paint.apply { color = 0xFFD32F2F.toInt() })
        return bmp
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

    // ---- place pins

    /** A teardrop pin, tip at the bottom centre, with its symbol on a round badge. [kind] is a MapStyle.PIN_* kind. */
    fun pin(ctx: Context, kind: String, dark: Boolean = true): Bitmap {
        val d = ctx.resources.displayMetrics.density
        val w = (38 * d).toInt(); val h = (48 * d).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val dest = kind == MapStyle.PIN_DEST
        val fill = if (dest) (if (dark) BLUE else BLUE_DAY) else if (dark) WHITE else SLATE
        val ink = if (dest || !dark) WHITE else INK
        val edge = if (dark) (if (dest) WHITE else INK) else WHITE
        val cx = w / 2f; val r = 15f * d; val cy = r + 3f * d
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val drop = Path().apply {
            addCircle(cx, cy, r, Path.Direction.CW)
            moveTo(cx - r * 0.74f, cy + r * 0.68f); lineTo(cx, h - 2f * d); lineTo(cx + r * 0.74f, cy + r * 0.68f); close()
        }
        c.drawPath(drop, p.apply { color = if (dark) 0x66000000 else 0x55263545; maskFilter = null; style = Paint.Style.FILL_AND_STROKE; strokeWidth = 4f * d })
        c.drawPath(drop, p.apply { color = fill; style = Paint.Style.FILL; strokeWidth = 0f })
        c.drawPath(drop, p.apply { color = edge; style = Paint.Style.STROKE; strokeWidth = 1.4f * d })
        glyph(c, kind, cx, cy, d, ink, fill)
        return bmp
    }

    /** A small ring for the start and a dark disc for a stop on the way; they sit on the point itself. */
    fun mark(ctx: Context, start: Boolean, dark: Boolean = true): Bitmap {
        val d = ctx.resources.displayMetrics.density
        val s = (22 * d).toInt()
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = s / 2f
        c.drawCircle(r, r, r - 1f * d, p.apply { color = if (dark) WHITE else SLATE })
        c.drawCircle(r, r, r - 4f * d, p.apply { color = if (start) (if (dark) BLUE else BLUE_DAY) else if (dark) INK else WHITE })
        return bmp
    }

    /** The symbol for a kind of place, centred on ([cx], [cy]); [d] is the screen density. */
    private fun glyph(c: Canvas, kind: String, cx: Float, cy: Float, d: Float, ink: Int, badge: Int) {
        val u = d                       // one unit = 1 dp; each symbol fits about 16 x 16 units
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink; style = Paint.Style.STROKE; strokeWidth = 1.7f * u; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        when (kind) {
            MapStyle.PIN_FUEL -> {
                c.drawRoundRect(RectF(cx - 6f * u, cy - 7f * u, cx + 2.5f * u, cy + 7f * u), 1.6f * u, 1.6f * u, p)
                c.drawRect(RectF(cx - 4.2f * u, cy - 5.2f * u, cx + 0.7f * u, cy - 0.6f * u), p.apply { color = badge })
                p.color = ink
                val hose = Path().apply {
                    moveTo(cx + 2.5f * u, cy - 3f * u); lineTo(cx + 5.2f * u, cy - 3f * u)
                    lineTo(cx + 5.2f * u, cy + 3.2f * u); lineTo(cx + 7f * u, cy + 3.2f * u)
                }
                c.drawPath(hose, line)
                c.drawLine(cx - 7.2f * u, cy + 7f * u, cx + 3.7f * u, cy + 7f * u, line)
            }
            MapStyle.PIN_HOSPITAL -> {
                c.drawRoundRect(RectF(cx - 7f * u, cy - 2.4f * u, cx + 7f * u, cy + 2.4f * u), 1f * u, 1f * u, p)
                c.drawRoundRect(RectF(cx - 2.4f * u, cy - 7f * u, cx + 2.4f * u, cy + 7f * u), 1f * u, 1f * u, p)
            }
            MapStyle.PIN_REST -> {
                c.drawRoundRect(RectF(cx - 6f * u, cy - 2f * u, cx + 3f * u, cy + 6.5f * u), 2f * u, 2f * u, p)
                c.drawArc(RectF(cx + 0.6f * u, cy - 0.6f * u, cx + 7.4f * u, cy + 4.6f * u), -90f, 180f, false, line)
                val steam = Path().apply {
                    moveTo(cx - 3.8f * u, cy - 3.2f * u); quadTo(cx - 2.6f * u, cy - 4.8f * u, cx - 3.8f * u, cy - 6.6f * u)
                    moveTo(cx - 0.4f * u, cy - 3.2f * u); quadTo(cx + 0.8f * u, cy - 4.8f * u, cx - 0.4f * u, cy - 6.6f * u)
                }
                c.drawPath(steam, line.apply { strokeWidth = 1.3f * u })
            }
            MapStyle.PIN_FOOD -> {
                // fork on the left, knife on the right
                val fx = cx - 3.6f * u
                c.drawLine(fx, cy - 1f * u, fx, cy + 7.5f * u, line)
                for (dx in floatArrayOf(-2.6f, 0f, 2.6f)) c.drawLine(fx + dx * u, cy - 7.5f * u, fx + dx * u, cy - 1.4f * u, line.apply { strokeWidth = 1.3f * u })
                c.drawArc(RectF(fx - 2.6f * u, cy - 4.6f * u, fx + 2.6f * u, cy + 1f * u), 0f, 180f, false, line)
                line.strokeWidth = 1.7f * u
                val kx = cx + 4f * u
                c.drawRoundRect(RectF(kx - 1.5f * u, cy - 7.5f * u, kx + 1.6f * u, cy + 1.4f * u), 1.4f * u, 1.4f * u, p)
                c.drawLine(kx, cy + 1f * u, kx, cy + 7.5f * u, line)
            }
            MapStyle.PIN_DEST -> {
                c.drawLine(cx - 4.2f * u, cy - 7f * u, cx - 4.2f * u, cy + 7.5f * u, line)
                val flag = Path().apply {
                    moveTo(cx - 3.4f * u, cy - 6.6f * u); lineTo(cx + 6.6f * u, cy - 3f * u); lineTo(cx - 3.4f * u, cy + 1f * u); close()
                }
                c.drawPath(flag, p)
            }
            else -> c.drawCircle(cx, cy, 4f * u, p)
        }
    }

    /** Adds every image to a freshly loaded style (a style change drops them). */
    fun addTo(style: org.maplibre.android.maps.Style, ctx: Context, dark: Boolean = true) {
        style.addImage(MapStyle.ICON_CHEVRON, car(ctx))
        style.addImage(MapStyle.ICON_DOT, dot(ctx, dark))
        style.addImage(MapStyle.ICON_HAZARD, hazard(ctx))
        for (kind in MapStyle.PIN_KINDS) style.addImage(MapStyle.ICON_PIN + kind, pin(ctx, kind, dark))
        style.addImage(MapStyle.ICON_PIN + MapStyle.PIN_START, mark(ctx, start = true, dark = dark))
        style.addImage(MapStyle.ICON_PIN + MapStyle.PIN_STOP, mark(ctx, start = false, dark = dark))
        val d = ctx.resources.displayMetrics.density
        val s = 36 * d
        val stretch = listOf(ImageStretches(13 * d, s - 13 * d))
        val content = ImageContent(10 * d, 8 * d, s - 10 * d, s - 8 * d)
        val plain = if (dark) bubble(ctx, 0xF0202B36.toInt(), 0xFF626E7B.toInt()) else bubble(ctx, 0xF5FFFFFF.toInt(), 0xFF9A9386.toInt())
        style.addImage(MapStyle.ICON_CALLOUT, plain, false, stretch, stretch, content)
        style.addImage(MapStyle.ICON_CALLOUT_SEL, bubble(ctx, if (dark) BLUE else BLUE_DAY, 0xFFFFFFFF.toInt()), false, stretch, stretch, content)
    }
}
