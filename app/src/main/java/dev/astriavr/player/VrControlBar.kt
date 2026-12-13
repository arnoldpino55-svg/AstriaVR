package dev.astriavr.player

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import kotlin.math.abs

/**
 * Player controls usable with the head pointer while in the glasses. The bar is fixed in the room,
 * a little below the screen, and drawn into both eyes; looking down (or pressing any button) shows
 * it, it hides by itself. Looking at a button for the gaze time, or pressing the trigger, uses it.
 */
class VrControlBar(context: Context, private val tracker: HeadTracker, private val settings: () -> RenderSettings,
    private val isPlaying: () -> Boolean, private val speedText: () -> String, private val onAction: (Int) -> Unit) : View(context) {

    private val pose = FloatArray(2)
    private val gaze = GazeClick(GazeClick.DEFAULT_DWELL_MS)
    private val tilt = GazeClick.TiltBack()
    private var running = false
    private var shown = false
    private var anchorYaw = 0f
    private var lastInterest = 0L
    var hovered = -1
        private set
    private var progress = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }

    init { isClickable = false; isFocusable = false }

    fun start() {
        gaze.setDwell(VrSettingsLoader.dwellMs(context)); gaze.reset(); tilt.disarm()
        if (!running) { running = true; post(loop) }
    }
    fun stop() { running = false; removeCallbacks(loop) }

    fun show() {
        HeadPose.read(tracker, pose)
        if (!shown) anchorYaw = pose[0]
        shown = true; lastInterest = SystemClock.uptimeMillis(); invalidate()
    }
    fun hide() { shown = false; hovered = -1; gaze.reset(); invalidate() }
    val barVisible get() = shown

    /** Trigger / A while a button is under the pointer. */
    fun clickHovered(): Boolean {
        if (!shown || hovered < 0) return false
        val id = hovered; gaze.reset(); lastInterest = SystemClock.uptimeMillis(); onAction(id); invalidate(); return true
    }

    private fun buttonYaw(i: Int) = anchorYaw + (i - (COUNT - 1) / 2f) * SPACING

    private val loop = object : Runnable {
        override fun run() {
            if (!running) return
            val now = SystemClock.uptimeMillis()
            HeadPose.read(tracker, pose)
            if (tilt.update(pose[1], now)) { onAction(ACTION_MENU); return }
            if (!shown && pose[1] < SHOW_BELOW) show()
            var over = -1
            if (shown) {
                for (i in 0 until COUNT) if (abs(HeadPose.delta(pose[0], buttonYaw(i))) < SPACING / 2f && abs(pose[1] - PITCH) < 4.5f) over = i
                if (over >= 0 || pose[1] < SHOW_BELOW + 6f) lastInterest = now
                if (now - lastInterest > HIDE_AFTER_MS) hide()
            }
            if (over != hovered) hovered = over
            val clicked = if (shown) gaze.update(over, now) else -1
            progress = if (shown) gaze.progress(now) else 0f
            if (clicked >= 0) { lastInterest = now; onAction(clicked) }
            if (shown) invalidate()
            postDelayed(this, 33)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (!shown || width == 0) return
        val s = settings()
        val centers: List<Pair<Float, Float>>
        val eyeWidth: Float
        if (s.phoneMode) { centers = listOf(width / 2f to height / 2f); eyeWidth = width.toFloat() }
        else {
            val layout = s.opticalLayout(width, height)
            val cy = layout.y + layout.eyeHeight / 2f
            centers = listOf(layout.leftX + layout.eyeWidth / 2f to cy, layout.rightX + layout.eyeWidth / 2f to cy)
            eyeWidth = layout.eyeWidth.toFloat()
        }
        val ppd = eyeWidth / (if (s.phoneMode) s.phoneFovDegrees else s.fovDegrees).coerceAtLeast(30)
        for ((cx, cy) in centers) {
            canvas.save()
            if (!s.phoneMode) { val l = s.opticalLayout(width, height); canvas.clipRect(cx - l.eyeWidth / 2f, cy - l.eyeHeight / 2f, cx + l.eyeWidth / 2f, cy + l.eyeHeight / 2f) }
            val y = cy - (PITCH - pose[1]) * ppd
            val r = 3.6f * ppd
            val left = cx + HeadPose.delta(buttonYaw(0), pose[0]) * ppd - r * 1.3f
            val right = cx + HeadPose.delta(buttonYaw(COUNT - 1), pose[0]) * ppd + r * 1.3f
            paint.style = Paint.Style.FILL; paint.maskFilter = null; paint.color = 0xCC0A0A14.toInt()
            canvas.drawRoundRect(RectF(left, y - r * 1.35f, right, y + r * 1.35f), r, r, paint)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = ppd * .25f; paint.color = 0x9900F0FF.toInt()
            canvas.drawRoundRect(RectF(left, y - r * 1.35f, right, y + r * 1.35f), r, r, paint)
            for (i in 0 until COUNT) {
                val x = cx + HeadPose.delta(buttonYaw(i), pose[0]) * ppd
                val on = hovered == i
                val color = COLORS[i % COLORS.size]
                val rr = if (on) r * 1.18f else r
                if (on) {
                    paint.style = Paint.Style.FILL; paint.color = (color and 0x00FFFFFF) or 0x40000000; canvas.drawCircle(x, y, rr, paint)
                    paint.style = Paint.Style.STROKE; paint.strokeWidth = ppd * .9f; paint.maskFilter = BlurMaskFilter(ppd * 1.2f, BlurMaskFilter.Blur.NORMAL)
                    paint.color = color; canvas.drawCircle(x, y, rr, paint); paint.maskFilter = null
                }
                paint.style = Paint.Style.STROKE; paint.strokeWidth = ppd * .3f; paint.color = if (on) color else 0x88FFFFFF.toInt()
                canvas.drawCircle(x, y, rr, paint)
                drawSymbol(canvas, i, x, y, rr * .5f, if (on) color else Color.WHITE)
                if (on) {
                    text.textSize = 2.2f * ppd; text.color = color
                    canvas.drawText(label(i), x, y - rr - 1.6f * ppd, text)
                }
            }
            // pointer + gaze ring
            paint.style = Paint.Style.FILL; paint.color = 0x99000000.toInt(); canvas.drawCircle(cx, cy, ppd * .7f, paint)
            paint.color = if (hovered >= 0) COLORS[hovered % COLORS.size] else Color.WHITE; canvas.drawCircle(cx, cy, ppd * .5f, paint)
            if (progress > 0f) {
                val pr = ppd * 1.8f
                paint.style = Paint.Style.STROKE; paint.strokeWidth = ppd * .35f; paint.color = 0x55FFFFFF
                canvas.drawCircle(cx, cy, pr, paint)
                paint.color = COLORS[hovered.coerceAtLeast(0) % COLORS.size]
                canvas.drawArc(RectF(cx - pr, cy - pr, cx + pr, cy + pr), -90f, 360f * progress, false, paint)
            }
            canvas.restore()
        }
    }

    private fun label(i: Int) = when (i) {
        ACTION_PREVIOUS -> AppText.PREVIOUS.text()
        ACTION_REWIND -> "-10 s"
        ACTION_PLAY -> if (isPlaying()) AppText.PAUSE.text() else AppText.PLAY.text()
        ACTION_FORWARD -> "+10 s"
        ACTION_NEXT -> AppText.NEXT.text()
        ACTION_SPEED -> speedText()
        ACTION_OPTICS -> AppText.OPTICS.text()
        else -> AppText.VRM_MENU.text()
    }

    private fun drawSymbol(c: Canvas, i: Int, x: Float, y: Float, r: Float, color: Int) {
        paint.style = Paint.Style.FILL; paint.color = color; paint.maskFilter = null
        fun tri(cx: Float, dir: Float, size: Float) {
            val p = Path(); p.moveTo(cx - size * .5f * dir, y - size * .6f); p.lineTo(cx + size * .6f * dir, y); p.lineTo(cx - size * .5f * dir, y + size * .6f); p.close(); c.drawPath(p, paint)
        }
        when (i) {
            ACTION_PREVIOUS -> { tri(x + r * .1f, -1f, r); c.drawRect(x - r * .75f, y - r * .6f, x - r * .5f, y + r * .6f, paint) }
            ACTION_NEXT -> { tri(x - r * .1f, 1f, r); c.drawRect(x + r * .5f, y - r * .6f, x + r * .75f, y + r * .6f, paint) }
            ACTION_REWIND -> { tri(x + r * .3f, -1f, r * .8f); tri(x - r * .35f, -1f, r * .8f) }
            ACTION_FORWARD -> { tri(x - r * .3f, 1f, r * .8f); tri(x + r * .35f, 1f, r * .8f) }
            ACTION_PLAY -> if (isPlaying()) { c.drawRect(x - r * .5f, y - r * .6f, x - r * .15f, y + r * .6f, paint); c.drawRect(x + r * .15f, y - r * .6f, x + r * .5f, y + r * .6f, paint) }
                else tri(x + r * .1f, 1f, r * 1.2f)
            ACTION_SPEED -> { text.textSize = r * 1.1f; text.color = color; val fm = text.fontMetrics; c.drawText(speedText(), x, y - (fm.ascent + fm.descent) / 2f, text) }
            ACTION_OPTICS -> { // eye-glasses symbol
                paint.style = Paint.Style.STROKE; paint.strokeWidth = r * .18f
                c.drawCircle(x - r * .45f, y, r * .38f, paint); c.drawCircle(x + r * .45f, y, r * .38f, paint)
                c.drawLine(x - r * .07f, y, x + r * .07f, y, paint)
            }
            else -> { // home: grid of 4 squares
                val q = r * .38f; val g = r * .12f
                for (dx in intArrayOf(-1, 1)) for (dy in intArrayOf(-1, 1))
                    c.drawRoundRect(RectF(x + dx * g + (if (dx < 0) -q else 0f), y + dy * g + (if (dy < 0) -q else 0f), x + dx * g + (if (dx < 0) 0f else q), y + dy * g + (if (dy < 0) 0f else q)), q * .25f, q * .25f, paint)
            }
        }
    }

    companion object {
        const val ACTION_PREVIOUS = 0; const val ACTION_REWIND = 1; const val ACTION_PLAY = 2; const val ACTION_FORWARD = 3
        const val ACTION_NEXT = 4; const val ACTION_SPEED = 5; const val ACTION_OPTICS = 6; const val ACTION_MENU = 7
        private const val COUNT = 8
        private const val SPACING = 9f
        private const val PITCH = -27f
        private const val SHOW_BELOW = -20f
        private const val HIDE_AFTER_MS = 4000L
        private val COLORS = intArrayOf(VrMenuActivity.CYAN, VrMenuActivity.VIOLET, VrMenuActivity.LIME, VrMenuActivity.VIOLET,
            VrMenuActivity.CYAN, VrMenuActivity.ORANGE, VrMenuActivity.MAGENTA, VrMenuActivity.LIME)
    }
}
