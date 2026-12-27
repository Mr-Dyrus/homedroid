package dev.homedroid

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * Smoked material without a live backdrop: an opaque fill, hairline edge and static top rim.
 * Geometry is cached on bounds changes. No bitmaps, blur, shaders, layers, timers or draw-time
 * allocations; a server phone pays only for the ordinary view draw when it is invalidated.
 * Each view owns its drawable, so alpha/bounds never leak between recycled controls.
 */
class SmokeDrawable(color: Int, private val radius: Float, edge: Int, rim: Int, width: Float) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = edge; style = Paint.Style.STROKE; strokeWidth = width.coerceAtLeast(1f)
    }
    private val light = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = rim; style = Paint.Style.STROKE; strokeWidth = width.coerceAtLeast(1f)
        strokeCap = Paint.Cap.ROUND
    }
    private val rect = RectF()
    private val crest = Path()
    private val fillAlpha = fill.alpha
    private val edgeAlpha = outline.alpha
    private val rimAlpha = light.alpha
    private var opacity = 255

    override fun onBoundsChange(bounds: Rect) {
        val inset = outline.strokeWidth / 2f
        rect.set(bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset)
        val r = radius.coerceAtMost(minOf(rect.width(), rect.height()) / 2f).coerceAtLeast(0f)
        crest.rewind()
        crest.moveTo(rect.left + r, rect.top)
        crest.lineTo(rect.right - r, rect.top)
    }

    override fun draw(canvas: Canvas) {
        if (rect.isEmpty) return
        canvas.drawRoundRect(rect, radius, radius, fill)
        canvas.drawRoundRect(rect, radius, radius, outline)
        canvas.drawPath(crest, light)
    }

    override fun setAlpha(alpha: Int) {
        opacity = alpha.coerceIn(0, 255)
        fill.alpha = fillAlpha * opacity / 255
        outline.alpha = edgeAlpha * opacity / 255
        light.alpha = rimAlpha * opacity / 255
        invalidateSelf()
    }
    override fun getAlpha() = opacity
    override fun setColorFilter(colorFilter: ColorFilter?) {
        fill.colorFilter = colorFilter; outline.colorFilter = colorFilter; light.colorFilter = colorFilter
        invalidateSelf()
    }
    @Deprecated("Required by Drawable")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
