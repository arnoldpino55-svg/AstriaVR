package dev.astriavr.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import java.util.concurrent.Executors
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * CineVR home: a Cardboard style menu that is always in VR. The whole room (neon grid floor, the
 * panel, its icons) is painted on a 360° picture that the existing VR renderer shows world-locked,
 * so the user's lens calibration applies. A head-driven dot selects (look for the dwell time or
 * press the trigger) and tilting the viewer up goes back.
 */
class VrMenuActivity : Activity() {
    private enum class Screen { MENU, TUTORIAL, VIDEOS, SETTINGS, PHOTO }
    private class Hit(val id: Int, val rect: RectF, val color: Int)

    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var vrView: VrView
    private lateinit var overlay: GazeOverlay
    private lateinit var tracker: HeadTracker
    private lateinit var store: PlaylistStore
    private lateinit var covers: CoverRepository
    private var output: VideoOutput? = null
    private var background: Bitmap? = null
    private var photo: Bitmap? = null
    private var screen = Screen.MENU
    private var tutorialPage = 0
    private var hits = ArrayList<Hit>()
    private var hovered = -1
    private var dirty = true
    private var running = false
    private var flash: String? = null
    private var flashUntil = 0L
    private val pose = FloatArray(2)
    private val gaze = GazeClick(GazeClick.DEFAULT_DWELL_MS)
    private val tilt = GazeClick.TiltBack()
    private var videos: List<PlaylistStore.Entry> = emptyList()
    private var videoPage = 0
    private val thumbs = HashMap<Long, Bitmap?>()
    private val thumbOwner = Any()
    private var triggerDown = false
    private var menuDownAt = 0L

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }

    private val prefs by lazy { getSharedPreferences("astriavr-settings", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLanguage.load(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        store = PlaylistStore(this)
        covers = CoverRepository(this, store)
        tracker = HeadTracker(this) { @Suppress("DEPRECATION") windowManager.defaultDisplay.rotation }
        tracker.setGyroEnabled(true)
        vrView = VrView(this, tracker)
        vrView.dragEnabled = false
        vrView.onOutput = { out -> output = out; out.texture.setDefaultBufferSize(TW, TH); dirty = true }
        vrView.onOutputRetired = { output = null }
        vrView.onTap = { click(hovered) }
        overlay = GazeOverlay(this)
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        root.addView(vrView, FrameLayout.LayoutParams(-1, -1))
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        val gear = UiStyle.icon(this, "settings", AppText.SETTINGS.text(), 0x33000000) { phoneDialog() }
        gear.alpha = .55f
        root.addView(gear, FrameLayout.LayoutParams(UiStyle.dp(this, 36), UiStyle.dp(this, 36), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = UiStyle.dp(this@VrMenuActivity, 4) })
        setContentView(root)
        hideSystemBars()
        applySettings()
        gaze.setDwell(VrSettingsLoader.dwellMs(this))
        io.execute { val bg = paintBackground(); handler.post { background = bg; dirty = true } }
        if (!prefs.getBoolean("vr_tutorial_done", false)) { screen = Screen.TUTORIAL; tutorialPage = 0 }
        handler.postDelayed({ tracker.recenter() }, 400)
    }

    private fun applySettings() {
        val s = VrSettingsLoader.load(this, 360, 2, TW, TH)
        vrView.vrRenderer.settings = s
        vrView.vrRenderer.videoWidth = TW; vrView.vrRenderer.videoHeight = TH
        overlay.settings = s
    }

    override fun onResume() {
        super.onResume()
        AppLanguage.load(this)
        hideSystemBars()
        applySettings()
        gaze.setDwell(VrSettingsLoader.dwellMs(this)); gaze.reset()
        tilt.disarm()
        vrView.onResume()
        tracker.setGyroEnabled(true)
        tracker.start()
        if (screen == Screen.VIDEOS) loadVideos()
        dirty = true
        running = true
        handler.removeCallbacks(loop); handler.post(loop)
    }

    override fun onPause() {
        running = false
        handler.removeCallbacks(loop)
        tracker.stop()
        vrView.queueEvent { vrView.vrRenderer.releaseOnGlThread() }
        vrView.onPause()
        output = null
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        covers.cancel(thumbOwner)
        covers.close { store.closeWhenIdle() }
        io.shutdown()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) hideSystemBars() }

    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let { it.hide(WindowInsets.Type.systemBars()); it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE }
        } else window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    // ---------- loop ----------
    private val loop = object : Runnable {
        override fun run() {
            if (!running) return
            val now = System.currentTimeMillis()
            HeadPose.read(tracker, pose)
            if (tilt.update(pose[1], now)) back(true)
            val gx = ex(pose[0]); val gy = ey(pose[1])
            var over = -1; var color = CYAN
            for (h in hits) if (h.rect.contains(gx, gy)) { over = h.id; color = h.color; break }
            if (over != hovered) { hovered = over; dirty = true }
            val clicked = gaze.update(over, now)
            overlay.hovering = over >= 0; overlay.ringColor = color
            overlay.progress = gaze.progress(now)
            if (flash != null && now > flashUntil) { flash = null; dirty = true }
            if (clicked >= 0) click(clicked)
            if (dirty) render()
            handler.postDelayed(this, 33)
        }
    }

    private fun render() {
        val out = output ?: return
        val canvas = try { out.surface.lockCanvas(null) } catch (_: Exception) { return } ?: return
        try {
            dirty = false
            hits = ArrayList()
            val bg = if (screen == Screen.PHOTO) photo else background
            if (bg != null) canvas.drawBitmap(bg, null, RectF(0f, 0f, TW.toFloat(), TH.toFloat()), null) else canvas.drawColor(Color.BLACK)
            when (screen) {
                Screen.MENU -> drawMenu(canvas)
                Screen.TUTORIAL -> drawTutorial(canvas)
                Screen.VIDEOS -> drawVideos(canvas)
                Screen.SETTINGS -> drawSettings(canvas)
                Screen.PHOTO -> button(canvas, ID_BACK, 0f, -38f, 18f, 6f, AppText.VRM_BACK.text(), CYAN)
            }
            flash?.let { glowText(canvas, it, 0f, 22f, 5f, LIME) }
        } finally { try { out.surface.unlockCanvasAndPost(canvas) } catch (_: Exception) {} }
    }

    // ---------- actions ----------
    private fun click(id: Int) {
        if (id < 0) return
        gaze.reset()
        when (id) {
            ID_HELP -> { screen = Screen.TUTORIAL; tutorialPage = 0 }
            ID_MEDIA -> { screen = Screen.VIDEOS; videoPage = 0; loadVideos() }
            ID_WEB -> startActivityForResult(Intent(this, BrowserActivity::class.java).putExtra(BrowserActivity.EXTRA_START_VR, true), REQ_BROWSER)
            ID_PHOTOS -> pickPhoto()
            ID_SETTINGS -> screen = Screen.SETTINGS
            ID_BACK -> back(false)
            ID_NEXT_TUTORIAL -> { tutorialPage = 1; tilt.disarm() }
            ID_SKIP -> finishTutorial(false)
            ID_PAGE_PREV -> videoPage = max(0, videoPage - 1)
            ID_PAGE_NEXT -> videoPage = min(pages() - 1, videoPage + 1)
            ID_ADD -> { toastFlash(AppText.VRM_PICK_HINT.text()); startActivity(phoneIntent().putExtra(EXTRA_OPEN, "playlist")) }
            ID_DWELL -> { val next = GazeClick.nextDwell(gaze.dwell()); gaze.setDwell(next); VrSettingsLoader.setDwellMs(this, next) }
            ID_PROFILE -> cycleProfile()
            ID_IPD_DOWN, ID_IPD_UP -> { VrSettingsLoader.stepIpd(this, if (id == ID_IPD_UP) 1 else -1); applySettings() }
            ID_CALIBRATE -> { toastFlash(AppText.VRM_PICK_HINT.text()); startActivity(phoneIntent().putExtra(EXTRA_OPEN, "settings")) }
            ID_PHONE -> startActivity(phoneIntent())
            else -> if (id >= ID_VIDEO) videos.getOrNull(id - ID_VIDEO)?.let { play(Uri.parse(it.uri), it.name, null) }
        }
        dirty = true
    }

    /** Tilt up or B. In the tutorial's second page this completes it. */
    private fun back(fromTilt: Boolean) {
        gaze.reset()
        when (screen) {
            Screen.TUTORIAL -> if (tutorialPage == 1) finishTutorial(fromTilt) else if (!fromTilt) finishTutorial(false)
            Screen.MENU -> {}
            Screen.PHOTO -> { photo?.recycle(); photo = null; screen = Screen.MENU }
            else -> screen = Screen.MENU
        }
        dirty = true
    }

    private fun finishTutorial(success: Boolean) {
        prefs.edit().putBoolean("vr_tutorial_done", true).apply()
        screen = Screen.MENU
        if (success) toastFlash(AppText.VRM_WELL_DONE.text())
        dirty = true
    }

    private fun toastFlash(message: String) { flash = message; flashUntil = System.currentTimeMillis() + 2500; dirty = true }

    private fun phoneIntent() = Intent(this, MainActivity::class.java)

    private fun play(uri: Uri, title: String?, projection: Int?) {
        val intent = Intent(this, MainActivity::class.java).setData(uri).putExtra(EXTRA_VR_MENU, true)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (title != null) intent.putExtra(EXTRA_TITLE, title)
        if (projection != null) intent.putExtra(EXTRA_PROJECTION, projection)
        startActivity(intent)
    }

    private fun cycleProfile() {
        val mapping = ControllerMapping.parse(prefs.getString("controller_mapping_v2", null))
        val all = ControllerMapping.Profile.values()
        mapping.selectProfile(all[(mapping.profile().ordinal + 1) % all.size])
        prefs.edit().putString("controller_mapping_v2", mapping.serialize()).apply()
    }

    private fun currentProfile(): ControllerMapping.Profile = ControllerMapping.parse(prefs.getString("controller_mapping_v2", null)).profile()

    private fun loadVideos() {
        store.queryAsync("") { result ->
            val cursor = result.getOrNull() ?: return@queryAsync
            val list = ArrayList<PlaylistStore.Entry>()
            cursor.use { while (it.moveToNext()) list += PlaylistStore.read(it) }
            videos = list
            videoPage = videoPage.coerceIn(0, max(0, pages() - 1))
            dirty = true
        }
    }

    private fun pages() = max(1, (videos.size + PER_PAGE - 1) / PER_PAGE)

    private fun thumb(entry: PlaylistStore.Entry): Bitmap? {
        if (thumbs.containsKey(entry.id)) return thumbs[entry.id]
        covers.cached(entry)?.let { thumbs[entry.id] = it; return it }
        thumbs[entry.id] = null
        covers.load(entry, thumbOwner) { bitmap, e -> thumbs[e.id] = bitmap; dirty = true }
        return null
    }

    private fun pickPhoto() {
        toastFlash(AppText.VRM_PICK_HINT.text())
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        try { startActivityForResult(intent, REQ_PHOTO) } catch (_: Exception) {}
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        if (requestCode == REQ_BROWSER) { play(uri, data.getStringExtra("title"), null); return }
        if (requestCode != REQ_PHOTO) return
        try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        val mime = contentResolver.getType(uri) ?: ""
        if (mime.startsWith("video/")) { play(uri, null, 360); return }
        io.execute {
            val bitmap = runCatching { decodePhoto(uri) }.getOrNull()
            handler.post {
                if (bitmap == null) { toastFlash(AppText.VRM_PHOTO_ERROR.text()); return@post }
                photo?.recycle(); photo = bitmap; screen = Screen.PHOTO; tilt.disarm(); dirty = true
            }
        }
    }

    private fun decodePhoto(uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= TW) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val out = Bitmap.createBitmap(TW, TH, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(decoded, null, RectF(0f, 0f, TW.toFloat(), TH.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        decoded.recycle()
        return out
    }

    private fun phoneDialog() {
        val items = arrayOf(AppText.VRM_PHONE_MODE.text(), AppText.VRM_INSTRUCTIONS.text(), AppText.RECENTER.text())
        AlertDialog.Builder(this).setTitle("CineVR").setItems(items) { _, which ->
            when (which) {
                0 -> startActivity(phoneIntent())
                1 -> { screen = Screen.TUTORIAL; tutorialPage = 0; dirty = true }
                else -> tracker.recenter()
            }
        }.setNegativeButton(AppText.CANCEL.text(), null).show()
    }

    // ---------- input ----------
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) return super.dispatchKeyEvent(event)
        val isClick = code in CLICK_KEYS; val isBack = code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE
        val isMenu = code == KeyEvent.KEYCODE_BUTTON_START || code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_BUTTON_SELECT
        if (!isClick && !isBack && !isMenu) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) { if (event.repeatCount == 0 && isMenu) menuDownAt = event.eventTime; return true }
        if (event.action != KeyEvent.ACTION_UP) return true
        when {
            isClick -> click(hovered)
            isMenu -> tracker.recenter()
            code == KeyEvent.KEYCODE_BACK && screen == Screen.MENU -> finish()
            else -> back(false)
        }
        return true
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_JOYSTICK) && event.action == MotionEvent.ACTION_MOVE) {
            val t = max(max(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_LTRIGGER)),
                max(event.getAxisValue(MotionEvent.AXIS_GAS), event.getAxisValue(MotionEvent.AXIS_BRAKE)))
            if (t > .6f && !triggerDown) { triggerDown = true; click(hovered) } else if (t < .3f) triggerDown = false
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    // ---------- screens ----------
    private fun drawMenu(c: Canvas) {
        glowText(c, "CineVR", 0f, 17f, 6f, MAGENTA)
        panel(c, 0f, -2f, 78f, 24f, CYAN)
        val icons = listOf(ID_HELP to "help", ID_MEDIA to "media", ID_WEB to "web", ID_PHOTOS to "photos", ID_SETTINGS to "settings")
        val labels = mapOf(ID_HELP to AppText.VRM_INSTRUCTIONS.text(), ID_MEDIA to AppText.VRM_MULTIMEDIA.text(), ID_WEB to AppText.WEB_BROWSER.text(),
            ID_PHOTOS to AppText.VRM_PHOTOS.text(), ID_SETTINGS to AppText.SETTINGS.text())
        for ((i, pair) in icons.withIndex()) {
            val (id, kind) = pair
            val yaw = -30f + i * 15f
            val color = ICON_COLORS[i]
            val on = hovered == id
            val size = if (on) 10f else 8f
            hits += Hit(id, rect(yaw, 1f, 12f, 14f), color)
            if (on) { paint.style = Paint.Style.FILL; paint.color = (color and 0x00FFFFFF) or 0x30000000; c.drawRoundRect(rect(yaw, 1f, 12f, 13f), 30f, 30f, paint) }
            drawIcon(c, kind, ex(yaw), ey(1f), size * PPD / 2f, if (on) color else Color.WHITE, on)
            if (on) glowText(c, labels[id] ?: "", yaw, -9.5f, 2.6f, color)
        }
        glowText(c, AppText.VRM_TAP_HINT.text(), 0f, -19f, 1.7f, 0xFF8A8AA8.toInt(), glow = false)
    }

    private fun drawTutorial(c: Canvas) {
        panel(c, 0f, 0f, 74f, 32f, LIME)
        if (tutorialPage == 0) {
            // a drawn button with a pointer and ring on it
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 6f; paint.color = MAGENTA
            c.drawRoundRect(rect(0f, 8f, 12f, 7f), 20f, 20f, paint)
            paint.style = Paint.Style.FILL; paint.color = Color.WHITE; c.drawCircle(ex(0f), ey(8f), 8f, paint)
            paint.style = Paint.Style.STROKE; paint.color = CYAN; paint.strokeWidth = 5f
            c.drawArc(RectF(ex(0f) - 26f, ey(8f) - 26f, ex(0f) + 26f, ey(8f) + 26f), -90f, 250f, false, paint)
            wrapText(c, AppText.VRM_TUTORIAL_1.text(), 0f, -0.5f, 66f, 3f)
            button(c, ID_NEXT_TUTORIAL, 9f, -10.5f, 16f, 5.5f, AppText.NEXT.text(), LIME)
            button(c, ID_SKIP, -9f, -10.5f, 16f, 5.5f, AppText.VRM_SKIP.text(), VIOLET)
        } else {
            val x = ex(0f); val top = ey(13f); val bottom = ey(4f)
            val arrow = Path().apply { moveTo(x, top); lineTo(x - 50f, top + 50f); moveTo(x, top); lineTo(x + 50f, top + 50f); moveTo(x, top); lineTo(x, bottom) }
            glowPath(c, arrow, LIME, 8f)
            wrapText(c, AppText.VRM_TUTORIAL_2.text(), 0f, -0.5f, 66f, 3f)
            button(c, ID_SKIP, 0f, -10.5f, 16f, 5.5f, AppText.VRM_SKIP.text(), VIOLET)
        }
    }

    private fun drawVideos(c: Canvas) {
        glowText(c, AppText.VRM_MY_VIDEOS.text(), 0f, 19f, 4.5f, MAGENTA)
        if (videos.isEmpty()) {
            panel(c, 0f, 3f, 64f, 16f, MAGENTA)
            wrapText(c, AppText.VRM_EMPTY_LIST.text(), 0f, 4f, 58f, 2.6f)
        } else {
            glowText(c, AppText.VRM_PAGE.text(videoPage + 1, pages()), 0f, 14.5f, 2f, 0xFFB8B8D0.toInt(), glow = false)
            val start = videoPage * PER_PAGE
            for (slot in 0 until PER_PAGE) {
                val index = start + slot
                val entry = videos.getOrNull(index) ?: break
                val yaw = -72f + slot * 24f
                val id = ID_VIDEO + index
                val on = hovered == id
                val color = ICON_COLORS[slot % ICON_COLORS.size]
                val r = rect(yaw, 2f, if (on) 23f else 21f, if (on) 19f else 17f)
                hits += Hit(id, rect(yaw, 2f, 22f, 18f), color)
                paint.style = Paint.Style.FILL; paint.color = 0xD0101018.toInt(); c.drawRoundRect(r, 16f, 16f, paint)
                val image = RectF(r.left + 8f, r.top + 8f, r.right - 8f, r.top + (r.height() * .68f))
                val bmp = thumb(entry)
                if (bmp != null && !bmp.isRecycled) c.drawBitmap(bmp, null, fitCenterCrop(bmp, image), Paint(Paint.FILTER_BITMAP_FLAG))
                else { paint.color = 0xFF1C1C2A.toInt(); c.drawRect(image, paint); drawIcon(c, "media", image.centerX(), image.centerY(), 30f, 0xFF55557A.toInt(), false) }
                outline(c, r, if (on) color else 0x66FFFFFF, if (on) 6f else 2f, on)
                text.textSize = 1.7f * PPD; text.color = if (on) color else Color.WHITE
                val title = TextUtils.ellipsize(entry.name, android.text.TextPaint(text), r.width() - 20f, TextUtils.TruncateAt.END).toString()
                c.drawText(title, r.centerX(), r.bottom - 0.12f * r.height(), text)
            }
            if (pages() > 1) {
                button(c, ID_PAGE_PREV, -36f, -16f, 18f, 5.5f, AppText.PREVIOUS.text(), CYAN)
                button(c, ID_PAGE_NEXT, 12f, -16f, 18f, 5.5f, AppText.NEXT.text(), CYAN)
            }
        }
        button(c, ID_BACK, -12f, -16f, 18f, 5.5f, AppText.VRM_BACK.text(), VIOLET)
        button(c, ID_ADD, if (videos.isEmpty()) 14f else 42f, -16f, 28f, 5.5f, AppText.VRM_ADD_VIDEOS.text(), ORANGE)
    }

    private fun drawSettings(c: Canvas) {
        glowText(c, AppText.SETTINGS.text() + " VR", 0f, 23f, 4f, VIOLET)
        panel(c, 0f, -1f, 66f, 42f, VIOLET)
        val dwell = gaze.dwell()
        val dwellText = if (dwell <= 0) AppText.VRM_GAZE_OFF.text() else AppText.VRM_SECONDS.text(trimSeconds(dwell))
        button(c, ID_DWELL, 0f, 14f, 56f, 6f, AppText.VRM_GAZE_CLICK.text(dwellText), CYAN)
        button(c, ID_PROFILE, 0f, 6.5f, 56f, 6f, AppText.VRM_PROFILE.text(currentProfile().title.text()), MAGENTA)
        button(c, ID_IPD_DOWN, -23f, -1f, 10f, 6f, "−", LIME)
        val ipd = VrSettingsLoader.load(this, 360, 2, TW, TH).ipdCm
        glowText(c, AppText.VRM_IPD.text(String.format(java.util.Locale.US, "%.1f", ipd)), 0f, -2f, 2.3f, Color.WHITE, glow = false)
        button(c, ID_IPD_UP, 23f, -1f, 10f, 6f, "+", LIME)
        button(c, ID_CALIBRATE, 0f, -8.5f, 56f, 6f, AppText.VRM_CALIBRATE.text(), ORANGE)
        button(c, ID_PHONE, 0f, -16f, 56f, 6f, AppText.VRM_PHONE_MODE.text(), CYAN)
        button(c, ID_BACK, 0f, -26f, 20f, 6f, AppText.VRM_BACK.text(), VIOLET)
    }

    private fun trimSeconds(ms: Long): String = if (ms % 1000 == 0L) (ms / 1000).toString() else String.format(java.util.Locale.US, "%.1f", ms / 1000f)

    // ---------- drawing helpers ----------
    private fun ex(yaw: Float) = ((yaw + 180f) * PPD).coerceIn(0f, TW.toFloat())
    private fun ey(pitch: Float) = ((90f - pitch) * PPD).coerceIn(0f, TH.toFloat())
    private fun rect(yaw: Float, pitch: Float, w: Float, h: Float) = RectF(ex(yaw - w / 2), ey(pitch + h / 2), ex(yaw + w / 2), ey(pitch - h / 2))

    private fun panel(c: Canvas, yaw: Float, pitch: Float, w: Float, h: Float, color: Int) {
        val r = rect(yaw, pitch, w, h)
        paint.style = Paint.Style.FILL; paint.maskFilter = null; paint.color = 0xC80A0A14.toInt()
        c.drawRoundRect(r, 40f, 40f, paint)
        outline(c, r, color, 3f, true)
    }

    private fun outline(c: Canvas, r: RectF, color: Int, width: Float, glow: Boolean) {
        paint.style = Paint.Style.STROKE
        if (glow) {
            paint.maskFilter = BlurMaskFilter(width * 4f, BlurMaskFilter.Blur.NORMAL); paint.strokeWidth = width * 3f
            paint.color = (color and 0x00FFFFFF) or 0x99000000.toInt(); c.drawRoundRect(r, 40f, 40f, paint)
            paint.maskFilter = null
        }
        paint.strokeWidth = width; paint.color = color; c.drawRoundRect(r, 40f, 40f, paint)
    }

    private fun button(c: Canvas, id: Int, yaw: Float, pitch: Float, w: Float, h: Float, label: String, color: Int) {
        val on = hovered == id
        val r = rect(yaw, pitch, if (on) w * 1.08f else w, if (on) h * 1.12f else h)
        hits += Hit(id, rect(yaw, pitch, w, h), color)
        paint.style = Paint.Style.FILL; paint.maskFilter = null
        paint.color = if (on) (color and 0x00FFFFFF) or 0x40000000 else 0xE0141420.toInt()
        c.drawRoundRect(r, 40f, 40f, paint)
        outline(c, r, if (on) color else (color and 0x00FFFFFF) or 0x80000000.toInt(), if (on) 5f else 2.5f, on)
        text.textSize = min(h * .5f, 2.6f) * PPD; text.color = if (on) color else Color.WHITE
        val fm = text.fontMetrics
        c.drawText(label, r.centerX(), r.centerY() - (fm.ascent + fm.descent) / 2f, text)
    }

    private fun glowText(c: Canvas, s: String, yaw: Float, pitch: Float, sizeDeg: Float, color: Int, glow: Boolean = true) {
        text.textSize = sizeDeg * PPD
        val fm = text.fontMetrics
        val y = ey(pitch) - (fm.ascent + fm.descent) / 2f
        if (glow) {
            text.maskFilter = BlurMaskFilter(sizeDeg * 3f, BlurMaskFilter.Blur.NORMAL); text.color = color
            c.drawText(s, ex(yaw), y, text); text.maskFilter = null
        }
        text.color = if (glow) blend(color, Color.WHITE) else color
        c.drawText(s, ex(yaw), y, text)
    }

    private fun wrapText(c: Canvas, s: String, yaw: Float, pitch: Float, widthDeg: Float, sizeDeg: Float) {
        text.textSize = sizeDeg * PPD; text.color = Color.WHITE
        val lines = ArrayList<String>(); var line = ""
        for (word in s.split(" ")) {
            val tryLine = if (line.isEmpty()) word else "$line $word"
            if (text.measureText(tryLine) > widthDeg * PPD && line.isNotEmpty()) { lines += line; line = word } else line = tryLine
        }
        if (line.isNotEmpty()) lines += line
        val lineH = sizeDeg * 1.35f
        val top = pitch + (lines.size - 1) * lineH / 2f
        for ((i, l) in lines.withIndex()) glowText(c, l, yaw, top - i * lineH, sizeDeg, Color.WHITE, glow = false)
    }

    private fun glowPath(c: Canvas, path: Path, color: Int, width: Float) {
        paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND; paint.strokeJoin = Paint.Join.ROUND
        paint.maskFilter = BlurMaskFilter(width * 2.5f, BlurMaskFilter.Blur.NORMAL); paint.strokeWidth = width * 2.4f
        paint.color = (color and 0x00FFFFFF) or 0xAA000000.toInt(); c.drawPath(path, paint)
        paint.maskFilter = null; paint.strokeWidth = width; paint.color = color; c.drawPath(path, paint)
        paint.strokeWidth = width * .35f; paint.color = blend(color, Color.WHITE); c.drawPath(path, paint)
    }

    private fun drawIcon(c: Canvas, kind: String, x: Float, y: Float, r: Float, color: Int, glow: Boolean) {
        val p = Path()
        val w = r * .13f
        when (kind) {
            "help" -> {
                p.addArc(RectF(x - r * .42f, y - r * .78f, x + r * .42f, y + r * .02f), 200f, 250f)
                p.moveTo(x + r * .02f, y + r * .02f); p.lineTo(x, y + r * .32f)
            }
            "media" -> { // clapperboard
                p.addRect(RectF(x - r * .7f, y - r * .2f, x + r * .7f, y + r * .65f), Path.Direction.CW)
                p.moveTo(x - r * .7f, y - r * .32f); p.lineTo(x + r * .72f, y - r * .7f)
                p.moveTo(x - r * .3f, y - r * .43f); p.lineTo(x - r * .12f, y - r * .2f)
                p.moveTo(x + r * .1f, y - r * .55f); p.lineTo(x + r * .28f, y - r * .3f)
                p.moveTo(x - r * .7f, y - r * .32f); p.lineTo(x - r * .7f, y - r * .2f)
            }
            "web" -> {
                p.addCircle(x, y, r * .7f, Path.Direction.CW)
                p.addOval(RectF(x - r * .3f, y - r * .7f, x + r * .3f, y + r * .7f), Path.Direction.CW)
                p.moveTo(x - r * .7f, y); p.lineTo(x + r * .7f, y)
                p.moveTo(x - r * .6f, y - r * .35f); p.lineTo(x + r * .6f, y - r * .35f)
                p.moveTo(x - r * .6f, y + r * .35f); p.lineTo(x + r * .6f, y + r * .35f)
            }
            "photos" -> { // a 360 ring around a mountain photo
                p.addRoundRect(RectF(x - r * .62f, y - r * .45f, x + r * .62f, y + r * .45f), r * .1f, r * .1f, Path.Direction.CW)
                p.moveTo(x - r * .5f, y + r * .33f); p.lineTo(x - r * .15f, y - r * .05f); p.lineTo(x + r * .05f, y + r * .15f)
                p.lineTo(x + r * .25f, y - r * .12f); p.lineTo(x + r * .5f, y + r * .33f)
                p.addCircle(x + r * .3f, y - r * .25f, r * .07f, Path.Direction.CW)
                p.addArc(RectF(x - r * .9f, y - r * .25f, x + r * .9f, y + r * .9f), 20f, 140f)
            }
            else -> { // gear
                val teeth = 8
                for (i in 0 until teeth) {
                    val a = Math.toRadians(i * 360.0 / teeth)
                    p.moveTo(x + (r * .5f * cos(a)).toFloat(), y + (r * .5f * sin(a)).toFloat())
                    p.lineTo(x + (r * .75f * cos(a)).toFloat(), y + (r * .75f * sin(a)).toFloat())
                }
                p.addCircle(x, y, r * .5f, Path.Direction.CW)
                p.addCircle(x, y, r * .2f, Path.Direction.CW)
            }
        }
        if (glow) glowPath(c, p, color, w) else {
            paint.maskFilter = null; paint.style = Paint.Style.STROKE; paint.strokeCap = Paint.Cap.ROUND; paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = w; paint.color = color; c.drawPath(p, paint)
        }
        if (kind == "help") { paint.style = Paint.Style.FILL; paint.maskFilter = null; paint.color = color; c.drawCircle(x, y + r * .55f, w * .8f, paint) }
    }

    private fun fitCenterCrop(b: Bitmap, box: RectF): RectF {
        val scale = max(box.width() / b.width, box.height() / b.height)
        val w = b.width * scale; val h = b.height * scale
        // clip by drawing into the box: keep center, then clamp to box (slight stretch only when extreme)
        return RectF(box.centerX() - min(w, box.width()) / 2, box.centerY() - min(h, box.height()) / 2, box.centerX() + min(w, box.width()) / 2, box.centerY() + min(h, box.height()) / 2)
    }

    private fun blend(a: Int, b: Int): Int = Color.rgb((Color.red(a) + Color.red(b)) / 2, (Color.green(a) + Color.green(b)) / 2, (Color.blue(a) + Color.blue(b)) / 2)

    /** The neon room: black, Tron grid floor, synthwave sun, wireframe mountains, floating shapes. Painted once. */
    private fun paintBackground(): Bitmap {
        val bmp = Bitmap.createBitmap(TW, TH, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.BLACK)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // stars
        val random = java.util.Random(7)
        p.style = Paint.Style.FILL
        repeat(420) {
            val yaw = random.nextFloat() * 360f - 180f; val pitch = 3f + random.nextFloat() * 80f
            p.color = if (random.nextBoolean()) 0x557B4DFF else 0x4400F0FF
            c.drawCircle(ex(yaw), ey(pitch), 1.5f + random.nextFloat() * 2.5f, p)
        }
        // horizon glow
        p.shader = android.graphics.LinearGradient(0f, ey(6f), 0f, ey(-3f), intArrayOf(0x00FF2BD6, 0x66FF2BD6, 0x00FF2BD6), floatArrayOf(0f, .62f, 1f), android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, ey(6f), TW.toFloat(), ey(-3f), p); p.shader = null
        // synthwave sun behind the user (left-back) with stripes
        val sx = ex(-150f); val sy = ey(4f); val sr = 13f * PPD
        p.shader = android.graphics.LinearGradient(0f, sy - sr, 0f, sy, intArrayOf(0xFFFFB000.toInt(), 0xFFFF2BD6.toInt()), null, android.graphics.Shader.TileMode.CLAMP)
        c.save(); c.clipRect(sx - sr, sy - sr, sx + sr, ey(0f))
        val sun = Path().apply { addCircle(sx, sy, sr, Path.Direction.CW) }
        var stripeY = sy - sr * .25f; var gap = 6f
        while (stripeY < sy) { sun.addRect(sx - sr, stripeY, sx + sr, stripeY + gap, Path.Direction.CCW); stripeY += gap * 3.2f; gap += 3f }
        sun.fillType = Path.FillType.EVEN_ODD
        p.maskFilter = BlurMaskFilter(30f, BlurMaskFilter.Blur.SOLID); c.drawPath(sun, p); p.maskFilter = null
        c.restore(); p.shader = null
        // wireframe mountains along the horizon
        fun mountains(color: Int, seed: Long, height: Float) {
            val r = java.util.Random(seed); val path = Path(); var yaw = -180f
            path.moveTo(ex(yaw), ey(0f))
            while (yaw < 180f) { yaw += 4f + r.nextFloat() * 6f; path.lineTo(ex(min(yaw, 180f)), ey(if (r.nextInt(3) == 0) 0.4f else r.nextFloat() * height)) }
            neon(c, path, color, 3f)
        }
        mountains(0xFF7B2BFF.toInt(), 3, 7f)
        mountains(0xFFB026FF.toInt(), 11, 4f)
        // grid floor: rings at fixed distances become horizontal lines, rays become vertical lines
        val eye = 1.6
        for (d in doubleArrayOf(1.2, 1.7, 2.3, 3.0, 4.0, 5.3, 7.0, 9.5, 13.0, 18.0, 26.0, 40.0)) {
            val pitch = -Math.toDegrees(atan(eye / d)).toFloat()
            val alpha = (255 * (0.35 + 0.65 * min(1.0, 3.0 / d))).toInt().coerceIn(60, 255)
            val path = Path().apply { moveTo(0f, ey(pitch)); lineTo(TW.toFloat(), ey(pitch)) }
            neon(c, path, (alpha shl 24) or 0x00F0FF, 3f)
        }
        var ray = -180f
        while (ray <= 180f) {
            val path = Path().apply { moveTo(ex(ray), ey(-Math.toDegrees(atan(eye / 45.0)).toFloat())); lineTo(ex(ray), TH.toFloat()) }
            neon(c, path, 0xCC00F0FF.toInt(), 2.5f)
            ray += 10f
        }
        neon(c, Path().apply { moveTo(0f, ey(0f)); lineTo(TW.toFloat(), ey(0f)) }, 0xFFFF2BD6.toInt(), 4f)
        // floating neon shapes, away from the menu panel
        data class Shape(val yaw: Float, val pitch: Float, val kind: Int, val color: Int, val size: Float)
        val shapes = listOf(
            Shape(-62f, 26f, 0, MAGENTA, 5f), Shape(58f, 30f, 1, LIME, 4.5f), Shape(-35f, 44f, 2, ORANGE, 3.5f),
            Shape(30f, 48f, 3, VIOLET, 4f), Shape(95f, 18f, 0, CYAN, 6f), Shape(-100f, 15f, 1, ORANGE, 5f),
            Shape(140f, 34f, 2, MAGENTA, 6f), Shape(-120f, 40f, 3, LIME, 4f), Shape(175f, 20f, 1, VIOLET, 5f),
            Shape(0f, 55f, 2, CYAN, 3f), Shape(78f, 52f, 3, ORANGE, 3f), Shape(-80f, 58f, 0, VIOLET, 3.5f))
        for (s in shapes) {
            val x = ex(s.yaw); val y = ey(s.pitch); val r = s.size * PPD / 2f
            val path = Path()
            when (s.kind) {
                0 -> { path.moveTo(x, y - r); path.lineTo(x + r * .87f, y + r * .5f); path.lineTo(x - r * .87f, y + r * .5f); path.close() }
                1 -> { path.moveTo(x, y - r); path.lineTo(x + r * .7f, y); path.lineTo(x, y + r); path.lineTo(x - r * .7f, y); path.close() }
                2 -> path.addCircle(x, y, r * .8f, Path.Direction.CW)
                else -> { path.addRect(x - r * .6f, y - r * .6f, x + r * .6f, y + r * .6f, Path.Direction.CW); path.moveTo(x - r * .6f, y - r * .6f); path.lineTo(x - r * .2f, y - r); path.lineTo(x + r, y - r); path.lineTo(x + r * .6f, y - r * .6f); path.moveTo(x + r, y - r); path.lineTo(x + r, y + r * .2f); path.lineTo(x + r * .6f, y + r * .6f) }
            }
            neon(c, path, s.color, 3.5f)
        }
        return bmp
    }

    private fun neon(c: Canvas, path: Path, color: Int, width: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        val alpha = Color.alpha(color)
        p.maskFilter = BlurMaskFilter(width * 4f, BlurMaskFilter.Blur.NORMAL); p.strokeWidth = width * 3f
        p.color = (color and 0x00FFFFFF) or ((alpha * 2 / 3) shl 24); c.drawPath(path, p)
        p.maskFilter = null; p.strokeWidth = width; p.color = color; c.drawPath(path, p)
    }

    companion object {
        const val EXTRA_VR_MENU = "cinevr.vr_menu"
        const val EXTRA_TITLE = "cinevr.title"
        const val EXTRA_PROJECTION = "cinevr.projection"
        const val EXTRA_OPEN = "cinevr.open"
        private const val TW = 3600; private const val TH = 1800; private const val PPD = 10f
        private const val PER_PAGE = 7
        private const val REQ_PHOTO = 31; private const val REQ_BROWSER = 32
        private const val ID_HELP = 1; private const val ID_MEDIA = 2; private const val ID_WEB = 3; private const val ID_PHOTOS = 4; private const val ID_SETTINGS = 5
        private const val ID_BACK = 10; private const val ID_NEXT_TUTORIAL = 11; private const val ID_SKIP = 12
        private const val ID_PAGE_PREV = 13; private const val ID_PAGE_NEXT = 14; private const val ID_ADD = 15
        private const val ID_DWELL = 20; private const val ID_PROFILE = 21; private const val ID_IPD_DOWN = 22; private const val ID_IPD_UP = 23
        private const val ID_CALIBRATE = 24; private const val ID_PHONE = 25
        private const val ID_VIDEO = 1000
        const val CYAN = 0xFF00F0FF.toInt(); const val MAGENTA = 0xFFFF2BD6.toInt(); const val LIME = 0xFF7CFF3A.toInt()
        const val VIOLET = 0xFF9D4DFF.toInt(); const val ORANGE = 0xFFFF8A1F.toInt()
        private val ICON_COLORS = intArrayOf(LIME, MAGENTA, CYAN, ORANGE, VIOLET)
        val CLICK_KEYS = setOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_R2, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_L2,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y)
    }
}
