package dev.astriavr.player

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import kotlin.math.atan
import kotlin.math.min

/**
 * The neon room shared by the VR home and the VR browser: pure black, Tron grid floor, synthwave
 * sun, wireframe mountains and floating shapes, painted on an equirectangular picture
 * (spanDegrees wide centred on "forward", 180° tall, ppd pixels per degree).
 */
object NeonRoom {
    const val CYAN = 0xFF00F0FF.toInt(); const val MAGENTA = 0xFFFF2BD6.toInt(); const val LIME = 0xFF7CFF3A.toInt()
    const val VIOLET = 0xFF9D4DFF.toInt(); const val ORANGE = 0xFFFF8A1F.toInt()

    fun paint(width: Int, height: Int, ppd: Float, spanDegrees: Float, sunYaw: Float): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val half = spanDegrees / 2f
        fun ex(yaw: Float) = ((yaw + half) * ppd).coerceIn(0f, width.toFloat())
        fun ey(pitch: Float) = ((90f - pitch) * ppd).coerceIn(0f, height.toFloat())
        c.drawColor(Color.BLACK)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val random = java.util.Random(7)
        p.style = Paint.Style.FILL
        repeat((420 * spanDegrees / 360f).toInt()) {
            val yaw = random.nextFloat() * spanDegrees - half; val pitch = 3f + random.nextFloat() * 80f
            p.color = if (random.nextBoolean()) 0x557B4DFF else 0x4400F0FF
            c.drawCircle(ex(yaw), ey(pitch), (1.5f + random.nextFloat() * 2.5f) * ppd / 10f, p)
        }
        p.shader = LinearGradient(0f, ey(6f), 0f, ey(-3f), intArrayOf(0x00FF2BD6, 0x66FF2BD6, 0x00FF2BD6), floatArrayOf(0f, .62f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, ey(6f), width.toFloat(), ey(-3f), p); p.shader = null
        if (sunYaw > -half && sunYaw < half) {
            val sx = ex(sunYaw); val sy = ey(4f); val sr = 13f * ppd
            p.shader = LinearGradient(0f, sy - sr, 0f, sy, intArrayOf(0xFFFFB000.toInt(), MAGENTA), null, Shader.TileMode.CLAMP)
            c.save(); c.clipRect(sx - sr, sy - sr, sx + sr, ey(0f))
            val sun = Path().apply { addCircle(sx, sy, sr, Path.Direction.CW) }
            var stripeY = sy - sr * .25f; var gap = 0.6f * ppd
            while (stripeY < sy) { sun.addRect(sx - sr, stripeY, sx + sr, stripeY + gap, Path.Direction.CCW); stripeY += gap * 3.2f; gap += 0.3f * ppd }
            sun.fillType = Path.FillType.EVEN_ODD
            p.maskFilter = BlurMaskFilter(3f * ppd, BlurMaskFilter.Blur.SOLID); c.drawPath(sun, p); p.maskFilter = null
            c.restore(); p.shader = null
        }
        val line = ppd / 10f
        fun mountains(color: Int, seed: Long, mountainHeight: Float) {
            val r = java.util.Random(seed); val path = Path(); var yaw = -half
            path.moveTo(ex(yaw), ey(0f))
            while (yaw < half) { yaw += 4f + r.nextFloat() * 6f; path.lineTo(ex(min(yaw, half)), ey(if (r.nextInt(3) == 0) 0.4f else r.nextFloat() * mountainHeight)) }
            neon(c, path, color, 3f * line)
        }
        mountains(0xFF7B2BFF.toInt(), 3, 7f)
        mountains(0xFFB026FF.toInt(), 11, 4f)
        val eye = 1.6
        for (d in doubleArrayOf(1.2, 1.7, 2.3, 3.0, 4.0, 5.3, 7.0, 9.5, 13.0, 18.0, 26.0, 40.0)) {
            val pitch = -Math.toDegrees(atan(eye / d)).toFloat()
            val alpha = (255 * (0.35 + 0.65 * min(1.0, 3.0 / d))).toInt().coerceIn(60, 255)
            neon(c, Path().apply { moveTo(0f, ey(pitch)); lineTo(width.toFloat(), ey(pitch)) }, (alpha shl 24) or 0x00F0FF, 3f * line)
        }
        var ray = -half
        while (ray <= half) {
            neon(c, Path().apply { moveTo(ex(ray), ey(-Math.toDegrees(atan(eye / 45.0)).toFloat())); lineTo(ex(ray), height.toFloat()) }, 0xCC00F0FF.toInt(), 2.5f * line)
            ray += 10f
        }
        neon(c, Path().apply { moveTo(0f, ey(0f)); lineTo(width.toFloat(), ey(0f)) }, MAGENTA, 4f * line)
        data class Shape(val yaw: Float, val pitch: Float, val kind: Int, val color: Int, val size: Float)
        val shapes = listOf(
            Shape(-62f, 26f, 0, MAGENTA, 5f), Shape(58f, 30f, 1, LIME, 4.5f), Shape(-35f, 44f, 2, ORANGE, 3.5f),
            Shape(30f, 48f, 3, VIOLET, 4f), Shape(80f, 18f, 0, CYAN, 6f), Shape(-82f, 15f, 1, ORANGE, 5f),
            Shape(140f, 34f, 2, MAGENTA, 6f), Shape(-120f, 40f, 3, LIME, 4f), Shape(175f, 20f, 1, VIOLET, 5f),
            Shape(0f, 55f, 2, CYAN, 3f), Shape(72f, 52f, 3, ORANGE, 3f), Shape(-75f, 58f, 0, VIOLET, 3.5f))
        for (s in shapes) {
            if (s.yaw <= -half || s.yaw >= half) continue
            val x = ex(s.yaw); val y = ey(s.pitch); val r = s.size * ppd / 2f
            val path = Path()
            when (s.kind) {
                0 -> { path.moveTo(x, y - r); path.lineTo(x + r * .87f, y + r * .5f); path.lineTo(x - r * .87f, y + r * .5f); path.close() }
                1 -> { path.moveTo(x, y - r); path.lineTo(x + r * .7f, y); path.lineTo(x, y + r); path.lineTo(x - r * .7f, y); path.close() }
                2 -> path.addCircle(x, y, r * .8f, Path.Direction.CW)
                else -> { path.addRect(x - r * .6f, y - r * .6f, x + r * .6f, y + r * .6f, Path.Direction.CW); path.moveTo(x - r * .6f, y - r * .6f); path.lineTo(x - r * .2f, y - r); path.lineTo(x + r, y - r); path.lineTo(x + r * .6f, y - r * .6f); path.moveTo(x + r, y - r); path.lineTo(x + r, y + r * .2f); path.lineTo(x + r * .6f, y + r * .6f) }
            }
            neon(c, path, s.color, 3.5f * line)
        }
        return bmp
    }

    fun neon(c: Canvas, path: Path, color: Int, width: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        val alpha = Color.alpha(color)
        p.maskFilter = BlurMaskFilter(width * 4f, BlurMaskFilter.Blur.NORMAL); p.strokeWidth = width * 3f
        p.color = (color and 0x00FFFFFF) or ((alpha * 2 / 3) shl 24); c.drawPath(path, p)
        p.maskFilter = null; p.strokeWidth = width; p.color = color; c.drawPath(path, p)
    }
}
