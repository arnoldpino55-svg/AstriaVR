package dev.astriavr.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** The Cardboard pointer: a white dot at the center of each eye plus the gaze-click progress ring. */
class GazeOverlay(context: Context) : View(context) {
    var settings = RenderSettings()
        set(value) { field = value; invalidate() }
    var progress = 0f
        set(value) { if (field != value) { field = value; invalidate() } }
    var hovering = false
        set(value) { if (field != value) { field = value; invalidate() } }
    var ringColor = 0xFF00F0FF.toInt()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arc = RectF()

    init { isClickable = false; isFocusable = false }

    /** Center of each eye's picture in view pixels. */
    fun eyeCenters(): List<Pair<Float, Float>> {
        if (width <= 0 || height <= 0) return emptyList()
        if (settings.phoneMode) return listOf(width / 2f to height / 2f)
        val layout = settings.opticalLayout(width, height)
        val cy = layout.y + layout.eyeHeight / 2f
        return listOf(layout.leftX + layout.eyeWidth / 2f to cy, layout.rightX + layout.eyeWidth / 2f to cy)
    }

    override fun onDraw(canvas: Canvas) {
        val density = resources.displayMetrics.density
        for ((x, y) in eyeCenters()) {
            paint.style = Paint.Style.FILL
            paint.color = 0x99000000.toInt(); canvas.drawCircle(x, y, (if (hovering) 4.5f else 3.5f) * density, paint)
            paint.color = if (hovering) ringColor else 0xFFFFFFFF.toInt()
            canvas.drawCircle(x, y, (if (hovering) 3.2f else 2.4f) * density, paint)
            if (progress > 0f) {
                val r = 9f * density
                arc.set(x - r, y - r, x + r, y + r)
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 2.2f * density
                paint.color = 0x55FFFFFF; canvas.drawCircle(x, y, r, paint)
                paint.color = ringColor; canvas.drawArc(arc, -90f, 360f * progress, false, paint)
            }
        }
    }
}
