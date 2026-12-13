package dev.astriavr.player

import android.content.Context

/** The user's saved VR calibration (IPD, lenses, screen size) for screens outside MainActivity. */
object VrSettingsLoader {
    fun load(context: Context, projection: Int, layout: Int, width: Int, height: Int): RenderSettings {
        val p = context.getSharedPreferences("astriavr-settings", Context.MODE_PRIVATE)
        val phoneCorrection = p.getInt("phone_rect_compensation_v2", 60)
        var s = RenderSettings(Optics.stepIpd(p.getFloat("ipd", 6.5f), 0), 2, p.getBoolean("swap", false),
            Optics.clampFov(p.getInt("fov_8deg", 88)), eyeDiameterCm = Optics.diameter(p.getFloat("eye_diameter", 5f)),
            phoneMode = p.getBoolean("phone_mode", false),
            phoneFovDegrees = Optics.clampPhoneFov(p.getInt("phone_fov", 90)),
            phoneFillScreen = p.getBoolean("phone_fill_screen", false),
            phoneElliptical = p.getBoolean("phone_elliptical", false),
            phoneWideCorrection = ((phoneCorrection.coerceIn(0, 100) + 2) / 5) * 5)
        if (p.getBoolean("screen_detected", false) || p.getBoolean("screen_custom", false)) {
            val w = p.getFloat("screen_width_cm", 0f).toDouble(); val h = p.getFloat("screen_height_cm", 0f).toDouble()
            if (Optics.fits(4f, w, h) && w >= h && w <= 50 && h <= 35) s = s.copy(screenWidthCm = w, screenHeightCm = h)
        }
        s = s.fitScreen()
        val d = s.eyeDiameterCm
        val band = if (d <= 5f) "band_4_to_5" else if (d <= 6f) "band_5_2_to_6" else "band_6_2_to_7"
        val compensation = context.getSharedPreferences("lens-compensation-by-band", Context.MODE_PRIVATE).getInt(band, if (d <= 6f) 50 else 0)
        s = s.copy(edgeCorrection = ((compensation.coerceIn(0, 100) + 2) / 5) * 5)
        val selection = VideoProjection.resolve(projection, layout, -1, -1, "", width, height, 1f)
        return s.copy(projectionDegrees = selection.degrees, layout = selection.layout, sourceProjection = selection.projection)
    }

    /** Saved IPD one step up/down, within what the lens circle allows. Returns the new value. */
    fun stepIpd(context: Context, steps: Int): Float {
        val p = context.getSharedPreferences("astriavr-settings", Context.MODE_PRIVATE)
        val current = load(context, 0, 2, 1, 1)
        val next = current.stepIpd(steps).ipdCm
        p.edit().putFloat("ipd", next).apply()
        return next
    }

    fun dwellMs(context: Context): Long =
        context.getSharedPreferences("astriavr-settings", Context.MODE_PRIVATE).getLong("gaze_dwell_ms", GazeClick.DEFAULT_DWELL_MS)
    fun setDwellMs(context: Context, ms: Long) =
        context.getSharedPreferences("astriavr-settings", Context.MODE_PRIVATE).edit().putLong("gaze_dwell_ms", ms).apply()
}
