package dev.astriavr.player

import kotlin.math.asin
import kotlin.math.atan2

/** Yaw (right +) and pitch (up +) in degrees of where the viewer looks, same convention as the 360 shader. */
object HeadPose {
    private val matrix = FloatArray(9)
    fun read(tracker: HeadTracker, out: FloatArray) {
        synchronized(matrix) {
            tracker.copyPose(matrix)
            val fx = -matrix[6]; val fy = -matrix[7]; val fz = -matrix[8]
            out[0] = Math.toDegrees(atan2(fx.toDouble(), (-fz).toDouble())).toFloat()
            out[1] = Math.toDegrees(asin(fy.coerceIn(-1f, 1f).toDouble())).toFloat()
        }
    }
    /** Smallest signed difference a - b in degrees (-180..180). */
    fun delta(a: Float, b: Float): Float { var d = (a - b) % 360f; if (d > 180f) d -= 360f; if (d < -180f) d += 360f; return d }
}
