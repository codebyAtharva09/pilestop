package org.kohra.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import org.kohra.geo.MapStyle

/**
 * The vehicle indicator, drawn in code so no sprite sheet or image file is needed: a blue chevron pointing up
 * (north; the map turns it to the heading) with a white edge, and a blue dot for when the heading is not reliable.
 * Blue keeps the vehicle apart from the red hazard marker.
 */
object MapIcons {
    private const val BLUE = 0xFF2F80ED.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val SHADOW = 0x66000000

    fun chevron(ctx: Context): Bitmap {
        val d = ctx.resources.displayMetrics.density
        val size = (46 * d).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val s = size.toFloat()
        val arrow = Path().apply {
            moveTo(s * 0.5f, s * 0.08f)          // tip
            lineTo(s * 0.86f, s * 0.88f)
            lineTo(s * 0.5f, s * 0.68f)          // notch
            lineTo(s * 0.14f, s * 0.88f)
            close()
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.ROUND }
        c.save(); c.translate(0f, 1.5f * d)
        c.drawPath(arrow, paint.apply { style = Paint.Style.FILL; color = SHADOW })
        c.restore()
        c.drawPath(arrow, paint.apply { style = Paint.Style.FILL; color = BLUE })
        c.drawPath(arrow, paint.apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * d; color = WHITE })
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

    /** Adds both images to a freshly loaded style (a style change drops them). */
    fun addTo(style: org.maplibre.android.maps.Style, ctx: Context) {
        style.addImage(MapStyle.ICON_CHEVRON, chevron(ctx))
        style.addImage(MapStyle.ICON_DOT, dot(ctx))
    }
}
