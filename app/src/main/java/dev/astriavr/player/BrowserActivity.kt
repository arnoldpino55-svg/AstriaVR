package dev.astriavr.player

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.BlurMaskFilter
import android.graphics.Path
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * In-app web browser. Phone mode is a normal WebView with address bar, favorites, history and a
 * video detector. "Ver en las gafas" draws the same WebView into the VR renderer as a flat cinema
 * screen (the video texture is fed by a Canvas instead of the decoder) with a controller pointer.
 * A picked video is returned to MainActivity, which plays it with the captured HTTP headers.
 */
class BrowserActivity : Activity() {
    data class Detected(val url: String, val referer: String, val title: String, val mime: String?)

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("astriavr-browser", MODE_PRIVATE) }
    private lateinit var root: FrameLayout
    private lateinit var phoneUi: LinearLayout
    private lateinit var toolbar: LinearLayout
    private lateinit var address: EditText
    private lateinit var progress: ProgressBar
    private lateinit var webHolder: FrameLayout
    private lateinit var web: WebView
    private lateinit var favoriteButton: Button
    private lateinit var videosButton: Button
    private var fullscreenView: View? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    private val detected = LinkedHashMap<String, Detected>()

    // VR mode
    private var vrMode = false
    private var vrView: VrView? = null
    private var tracker: HeadTracker? = null
    private var vrSurface: Surface? = null
    private var mapping = ControllerMapping()
    private var cursorX = W / 2f
    private var cursorY = H / 2f
    private var stickX = 0f
    private var stickY = 0f
    private var hatX = 0f
    private var hatY = 0f
    private var keyX = 0
    private var keyY = 0
    private var triggerHeld = false
    private var keyboardOpen = false
    private var videoPanelOpen = false
    private var keyboardText = ""
    private var menuDownAt = 0L
    private var menuLongDone = false
    private var lastLoop = 0L
    private var lastDraw = 0L
    private var drawCost = 30L
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    // Opened from the VR home: start in VR, leaving VR returns to the home. Head pointer + gaze click.
    private var startedInVr = false
    private var lastManualMove = 0L
    private val headPose = FloatArray(2)
    private var dwellMs = GazeClick.DEFAULT_DWELL_MS
    private var dwellX = -1000f
    private var dwellY = -1000f
    private var dwellSince = 0L
    private var dwellFired = true
    private var dwellProgress = 0f
    private val tiltBack = GazeClick.TiltBack()

    companion object {
        const val EXTRA_TITLE = "title"
        const val EXTRA_START_VR = "start_vr"
        const val EXTRA_URL = "url"
        const val EXTRA_EDIT_HOME = "edit_home"
        /** The VR browser picture: a 180° room (13 px per degree) with the page as an 80° × 45° screen in front. */
        private const val PPD = 13f
        private const val TW = 2340
        private const val TH = 2340
        private const val SCREEN_HALF_W = 40f
        private const val SCREEN_HALF_H = 22.5f
        private val OPTIC_LABELS = arrayOf(AppText.OPTICS_CINEMA, AppText.OPTICS_STEREO_H, AppText.OPTICS_STEREO_V,
            AppText.OPTICS_STEREO_H_180, AppText.OPTICS_STEREO_V_180, AppText.OPTICS_SPHERICAL, AppText.WEB_OPTIC_360_TB, AppText.OPTICS_FISHEYE_H)
        /** Name of an optic, with its "Óptica" menu number when it has one. */
        fun opticLabel(projection: Int, layout: Int): String {
            val i = BrowserOptics.choiceIndex(projection, layout)
            val name = if (i >= 0) OPTIC_LABELS[i].text() else projection.toString()
            val mode = OpticsModes.index(projection, layout)
            return if (mode >= 0) (mode + 1).toString() + " · " + name else name
        }
        const val HOME = "https://www.google.com/"
        const val W = 1280
        const val H = 720
        const val BAR = 84
        const val KB_TOP = 330
        private const val MAX_HISTORY = 200
        private val VIDEO_EXTENSIONS = listOf(".mp4", ".webm", ".mkv", ".m3u8", ".mpd", ".mov", ".m4v")
        private val CLICK_KEYS = setOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_R2, KeyEvent.KEYCODE_BUTTON_L1,
            KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE)
        private val BACK_KEYS = setOf(KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE)
        private val SCROLL_UP_KEYS = setOf(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_PAGE_UP)
        private val SCROLL_DOWN_KEYS = setOf(KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_PAGE_DOWN)
        private val MENU_KEYS = setOf(KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_BUTTON_SELECT)

        /** URL from what was typed: full address, bare domain, or Google search. */
        fun toUrl(input: String): String {
            val text = input.trim()
            if (text.isEmpty()) return HOME
            if (text.startsWith("http://", true) || text.startsWith("https://", true) || text.startsWith("about:")) return text
            val looksLikeHost = !text.contains(' ') && text.contains('.') && !text.endsWith('.')
            return if (looksLikeHost) "https://" + text
                else "https://www.google.com/search?q=" + URLEncoder.encode(text, "UTF-8")
        }

        fun isVideoUrl(url: String): Boolean {
            val lower = url.lowercase()
            if (!lower.startsWith("http")) return false
            val path = Uri.parse(url).path?.lowercase() ?: lower
            return VIDEO_EXTENSIONS.any { path.endsWith(it) } || lower.contains(".m3u8") || lower.contains(".mpd")
        }
    }

    private fun dp(value: Int) = UiStyle.dp(this, value)

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        AppLanguage.load(this)
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        mapping = ControllerMapping.parse(getSharedPreferences("astriavr-settings", MODE_PRIVATE).getString("controller_mapping_v2", null))
        root = FrameLayout(this).apply { setBackgroundColor(UiStyle.BACKGROUND) }
        phoneUi = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(6), dp(4)); setBackgroundColor(UiStyle.MODAL)
        }
        fun tool(label: String, description: String, action: () -> Unit) = button(label, action).also {
            it.contentDescription = description; toolbar.addView(it, LinearLayout.LayoutParams(-2, dp(40)).apply { marginEnd = dp(4) })
        }
        tool("←", AppText.WEB_BACK.text()) { if (web.canGoBack()) web.goBack() }
        tool("→", AppText.WEB_FORWARD.text()) { if (web.canGoForward()) web.goForward() }
        tool("⟳", AppText.WEB_RELOAD.text()) { web.reload() }
        tool("⌂", AppText.WEB_HOME.text()) { load(BrowserPrefs.home(this)) }
        address = EditText(this).apply {
            hint = AppText.WEB_ADDRESS_HINT.text(); isSingleLine = true
            setTextColor(UiStyle.TEXT); setHintTextColor(UiStyle.MUTED); setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            background = UiStyle.shape(this@BrowserActivity, UiStyle.SURFACE, 12); setPadding(dp(10), 0, dp(10), 0)
            setSelectAllOnFocus(true)
            setOnEditorActionListener { _, action, event ->
                if (action == EditorInfo.IME_ACTION_GO || event?.keyCode == KeyEvent.KEYCODE_ENTER) { load(toUrl(text.toString())); true } else false
            }
        }
        toolbar.addView(address, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(4) })
        tool(AppText.WEB_GO.text(), AppText.WEB_GO.text()) { load(toUrl(address.text.toString())) }
        favoriteButton = tool("☆", AppText.WEB_ADD_FAVORITE.text()) { toggleFavorite() }
        videosButton = tool(AppText.WEB_DETECTED_VIDEOS.text(0), AppText.WEB_DETECTED_VIDEOS.text(0)) { showDetected() }
        tool(AppText.WEB_VIEW_IN_GLASSES.text(), AppText.WEB_VIEW_IN_GLASSES.text()) { enterVr() }
        tool("☰", AppText.WEB_MENU.text()) { showMenu() }
        phoneUi.addView(toolbar, LinearLayout.LayoutParams(-1, -2))
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progressTintList = android.content.res.ColorStateList.valueOf(UiStyle.ACCENT)
        }
        phoneUi.addView(progress, LinearLayout.LayoutParams(-1, dp(3)))
        webHolder = FrameLayout(this)
        web = WebView(this)
        webHolder.addView(web, FrameLayout.LayoutParams(-1, -1))
        phoneUi.addView(webHolder, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(phoneUi, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        setupWeb()
        startedInVr = intent.getBooleanExtra(EXTRA_START_VR, false)
        load(savedInstanceState?.getString("url") ?: intent.getStringExtra(EXTRA_URL)
            ?: (if (startedInVr) BrowserPrefs.home(this) else prefs.getString("last_url", null) ?: BrowserPrefs.home(this)))
        if (startedInVr) root.post {
            if (isFinishing) return@post
            enterVr()
            if (intent.getBooleanExtra(EXTRA_EDIT_HOME, false) && savedInstanceState == null) openKeyboard(true)
        }
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); setTextColor(UiStyle.TEXT)
        minWidth = dp(40); minimumWidth = dp(40); minHeight = 0; minimumHeight = 0
        setPadding(dp(8), 0, dp(8), 0); stateListAnimator = null; elevation = 0f; backgroundTintList = null
        background = UiStyle.ripple(this@BrowserActivity, UiStyle.RAISED, 10)
        setOnClickListener { action() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWeb() {
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            javaScriptCanOpenWindowsAutomatically = false
        }
        web.addJavascriptInterface(DetectBridge(), "CineVRDetect")
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (url.scheme == "http" || url.scheme == "https" || url.scheme == "about" || url.scheme == "data") return false
                try {
                    val intent = if (url.scheme == "intent") Intent.parseUri(url.toString(), Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, url)
                    intent.addCategory(Intent.CATEGORY_BROWSABLE); intent.component = null; intent.selector = null
                    startActivity(intent)
                } catch (_: Exception) {
                    Toast.makeText(this@BrowserActivity, AppText.WEB_CANNOT_OPEN_APP.text(), Toast.LENGTH_SHORT).show()
                }
                return true
            }
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (url != currentPage) { currentPage = url; detected.clear(); toastItem = null; toastUntil = 0L; updateVideosButton() }
                injectHook()
                address.setText(url); updateFavoriteButton()
            }
            override fun onPageFinished(view: WebView, url: String) {
                address.setText(url); updateFavoriteButton()
                prefs.edit().putString("last_url", url).apply()
                addHistory(view.title ?: url, url)
                injectHook()
                scanPage()
            }
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url.toString()
                if (isVideoUrl(url)) {
                    val referer = request.requestHeaders["Referer"] ?: request.requestHeaders["referer"]
                    handler.post { addDetected(url, referer, WebHeaders.guessMime(url)) }
                }
                return null
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.progress = newProgress
                progress.visibility = if (newProgress >= 100) View.INVISIBLE else View.VISIBLE
            }
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (fullscreenView != null) { callback.onCustomViewHidden(); return }
                fullscreenView = view; fullscreenCallback = callback
                root.addView(view, FrameLayout.LayoutParams(-1, -1))
                phoneUi.visibility = View.GONE
            }
            override fun onHideCustomView() { hideFullscreen() }
            override fun onReceivedIcon(view: WebView, icon: Bitmap) {
                val url = view.url ?: return
                val copy = runCatching { icon.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return
                iconCache.remove(BrowserPrefs.host(url))
                Thread { BrowserPrefs.saveIcon(this@BrowserActivity, url, copy) }.start()
            }
        }
        web.setDownloadListener { url, _, _, mimetype, _ ->
            if (mimetype?.startsWith("video/") == true || isVideoUrl(url) || mimetype == "application/vnd.apple.mpegurl" || mimetype == "application/x-mpegurl") {
                addDetected(url, web.url, mimetype?.takeIf { !it.startsWith("video/") })
                val item = detected[url] ?: return@setDownloadListener
                AlertDialog.Builder(this).setMessage(AppText.WEB_DOWNLOAD_PROMPT.text())
                    .setPositiveButton(AppText.WEB_OPEN_IN_VR.text()) { _, _ -> play(item) }
                    .setNegativeButton(AppText.CANCEL.text(), null).show()
            }
        }
        web.setOnLongClickListener {
            val hit = web.hitTestResult
            val url = hit.extra
            if ((hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE || hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) && url != null && url.startsWith("http")) {
                AlertDialog.Builder(this).setTitle(url)
                    .setItems(arrayOf(AppText.WEB_OPEN_IN_VR.text(), AppText.WEB_OPEN_LINK.text())) { _, which ->
                        if (which == 0) play(Detected(url, web.url ?: url, url.substringAfterLast('/').substringBefore('?'), WebHeaders.guessMime(url)))
                        else load(url)
                    }.show()
                true
            } else false
        }
        handler.postDelayed(scanLoop, 2500)
    }

    private var currentPage: String? = null

    private val scanLoop = object : Runnable {
        override fun run() { if (!isFinishing) { scanPage(); handler.postDelayed(this, 2500) } }
    }

    /** <video> / <source> / data-src addresses the page set directly (blob: streams cannot be opened outside the page). */
    private fun scanPage() {
        val js = """(function(){var r=[];var m=/\.(mp4|webm|mkv|m3u8|mpd|mov|m4v)(\?|#|$)/i;
document.querySelectorAll('video,video source,audio source,source[src]').forEach(function(v){var s=v.currentSrc||v.src;if(s&&s.indexOf('blob:')!=0)r.push(s)});
['data-src','data-video','data-video-src','data-hls','data-mp4'].forEach(function(a){document.querySelectorAll('['+a+']').forEach(function(e){var s=e.getAttribute(a);if(s&&m.test(s)){try{r.push(new URL(s,location.href).href)}catch(x){}}})});
return JSON.stringify(r.slice(0,80))})()"""
        injectHook()
        runCatching {
            web.evaluateJavascript(js) { result ->
                val list = runCatching { JSONArray(JSONArray("[" + result + "]").getString(0)) }.getOrNull() ?: return@evaluateJavascript
                for (i in 0 until list.length()) {
                    val url = list.optString(i)
                    if (url.startsWith("http")) addDetected(url, web.url, WebHeaders.guessMime(url))
                }
            }
        }
    }

    /** Hooks fetch / XMLHttpRequest (HLS / DASH / MP4 requests) and the page's own video "play" events. */
    private fun injectHook() {
        val js = """(function(){if(window.__cinevr)return;window.__cinevr=1;
var m=/\.m3u8|\.mpd|\.mp4(\?|#|$)/i;
function R(u,k){try{if(!u)return;u=String(u);if(u.indexOf('blob:')==0&&k!='playing')return;if(u.indexOf('blob:')!=0)u=new URL(u,location.href).href;CineVRDetect.report(u,k)}catch(e){}}
var F=window.fetch;if(F){window.fetch=function(i){try{var u=(typeof i=='string')?i:(i&&i.url);if(u&&m.test(u))R(u,'xhr')}catch(e){}return F.apply(this,arguments)}}
var O=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(me,u){try{if(u&&m.test(String(u)))R(u,'xhr')}catch(e){}return O.apply(this,arguments)};
document.addEventListener('play',function(e){var v=e.target;if(v&&v.tagName=='VIDEO')R(v.currentSrc||v.src||'','playing')},true)})()"""
        runCatching { web.evaluateJavascript(js, null) }
    }

    private inner class DetectBridge {
        @JavascriptInterface
        fun report(url: String?, kind: String?) {
            val address = url ?: return
            handler.post { if (!isDestroyed) onReported(address, kind ?: "") }
        }
    }

    private fun onReported(url: String, kind: String) {
        if (kind == "playing") {
            if (url.startsWith("http") && url != web.url) addDetected(url, web.url, WebHeaders.guessMime(url))
            val item = detected[url] ?: detected.values.lastOrNull { val m = WebHeaders.guessMime(it.url) ?: it.mime
                m == androidx.media3.common.MimeTypes.APPLICATION_M3U8 || m == androidx.media3.common.MimeTypes.APPLICATION_MPD } ?: detected.values.lastOrNull()
            if (vrMode) { toastItem = item; toastUntil = SystemClock.uptimeMillis() + 12000 }
        } else if (url.startsWith("http")) addDetected(url, web.url, WebHeaders.guessMime(url))
    }

    private fun addDetected(url: String, referer: String?, mime: String?) {
        if (detected.containsKey(url) || detected.size >= 100) return
        val page = web.url ?: url
        detected[url] = Detected(url, referer ?: page, web.title ?: page, mime)
        updateVideosButton()
    }

    private fun updateVideosButton() {
        videosButton.text = AppText.WEB_DETECTED_VIDEOS.text(detected.size)
        videosButton.setTextColor(if (detected.isEmpty()) UiStyle.MUTED else UiStyle.ACCENT)
    }

    private fun label(item: Detected): String {
        val name = Uri.parse(item.url).lastPathSegment ?: item.url
        val kind = when (WebHeaders.guessMime(item.url) ?: item.mime) {
            androidx.media3.common.MimeTypes.APPLICATION_M3U8 -> "HLS"
            androidx.media3.common.MimeTypes.APPLICATION_MPD -> "DASH"
            else -> name.substringAfterLast('.', "video").take(5).uppercase()
        }
        return "[" + kind + "] " + name.take(70)
    }

    private fun showDetected() {
        val items = detected.values.toList().asReversed()
        if (items.isEmpty()) { Toast.makeText(this, AppText.WEB_NO_VIDEOS.text(), Toast.LENGTH_LONG).show(); return }
        AlertDialog.Builder(this).setTitle(AppText.WEB_DETECTED_VIDEOS.text(items.size))
            .setItems(items.map { label(it) }.toTypedArray()) { _, which -> play(items[which]) }
            .setNegativeButton(AppText.CANCEL.text(), null).show()
    }

    /**
     * Hands the video to the player with Referer, User-Agent and cookies of this page, and the optic
     * guessed from its address / title (or the one the user picked). From the VR home the player opens
     * on top of the browser, so leaving the player comes back to this same page.
     */
    private fun play(item: Detected, chosen: IntArray? = null) {
        if (chosen == null && BrowserPrefs.askOptics(this)) {
            if (vrMode) { opticItem = item; videoPanelOpen = false; favPanelOpen = false; keyboardOpen = false } else phoneOpticDialog(item)
            return
        }
        val headers = LinkedHashMap<String, String>()
        headers["Referer"] = item.referer
        headers["User-Agent"] = web.settings.userAgentString
        CookieManager.getInstance().getCookie(item.url)?.takeIf { it.isNotEmpty() }?.let { headers["Cookie"] = it }
        WebHeaders.save(this, item.url, headers, item.mime ?: WebHeaders.guessMime(item.url))
        val title = (item.title.takeIf { it.isNotBlank() && !it.startsWith("http") } ?: Uri.parse(item.url).lastPathSegment ?: AppText.WEB_LINK.text())
        val optic = chosen ?: BrowserOptics.pick(item.url, item.title, web.title, Uri.parse(item.url).lastPathSegment)
        val uri = Uri.parse(item.url)
        toastItem = null; opticItem = null
        if (vrMode && startedInVr) {
            runCatching { web.evaluateJavascript("document.querySelectorAll('video').forEach(function(v){try{v.pause()}catch(e){}})", null) }
            startActivity(Intent(this, MainActivity::class.java).setData(uri).putExtra(VrMenuActivity.EXTRA_VR_MENU, true)
                .putExtra(VrMenuActivity.EXTRA_TITLE, title).putExtra(VrMenuActivity.EXTRA_PROJECTION, optic[0])
                .putExtra(VrMenuActivity.EXTRA_LAYOUT, optic[1]).putExtra(VrMenuActivity.EXTRA_FORCE_OPTIC, chosen != null))
            return
        }
        setResult(RESULT_OK, Intent().setData(uri).putExtra(EXTRA_TITLE, title).putExtra(VrMenuActivity.EXTRA_PROJECTION, optic[0])
            .putExtra(VrMenuActivity.EXTRA_LAYOUT, optic[1]).putExtra(VrMenuActivity.EXTRA_FORCE_OPTIC, chosen != null))
        finish()
    }

    private fun phoneOpticDialog(item: Detected) {
        val auto = BrowserOptics.pick(item.url, item.title, web.title, Uri.parse(item.url).lastPathSegment)
        val labels = listOf(AppText.WEB_OPTIC_AUTO.text(opticLabel(auto[0], auto[1]))) + BrowserOptics.CHOICES.map { opticLabel(it[0], it[1]) }
        AlertDialog.Builder(this).setTitle(AppText.WEB_CHOOSE_OPTICS.text())
            .setItems(labels.toTypedArray()) { _, which -> play(item, if (which == 0) auto.copyOf() else BrowserOptics.CHOICES[which - 1].copyOf()) }
            .setNegativeButton(AppText.CANCEL.text(), null).show()
    }

    private fun load(url: String) {
        web.loadUrl(url)
        address.setText(url)
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(address.windowToken, 0)
        address.clearFocus(); web.requestFocus()
    }

    // ---------- favorites / history ----------
    private fun readList(key: String): MutableList<Pair<String, String>> {
        val array = runCatching { JSONArray(prefs.getString(key, "[]")) }.getOrDefault(JSONArray())
        val out = mutableListOf<Pair<String, String>>()
        for (i in 0 until array.length()) array.optJSONObject(i)?.let { out.add(it.optString("t") to it.optString("u")) }
        return out
    }
    private fun writeList(key: String, list: List<Pair<String, String>>) {
        val array = JSONArray()
        for ((t, u) in list) array.put(JSONObject().put("t", t).put("u", u))
        prefs.edit().putString(key, array.toString()).apply()
    }
    private fun addHistory(title: String, url: String) {
        if (!url.startsWith("http")) return
        val list = readList("history")
        list.removeAll { it.second == url }
        list.add(0, title to url)
        writeList("history", list.take(MAX_HISTORY))
    }
    private fun isFavorite(url: String?) = url != null && readList("favorites").any { it.second == url }
    private fun updateFavoriteButton() {
        val fav = isFavorite(web.url)
        favoriteButton.text = if (fav) "★" else "☆"
        favoriteButton.contentDescription = if (fav) AppText.WEB_REMOVE_FAVORITE.text() else AppText.WEB_ADD_FAVORITE.text()
    }
    private fun useCurrentAsHome() {
        val url = web.url?.takeIf { it.startsWith("http") } ?: return
        BrowserPrefs.setHome(this, url)
        if (vrMode) flash(AppText.WEB_HOME_SAVED.text()) else Toast.makeText(this, AppText.WEB_HOME_SAVED.text(), Toast.LENGTH_SHORT).show()
    }

    private fun toggleFavorite() {
        val url = web.url ?: return
        val list = readList("favorites")
        if (list.any { it.second == url }) {
            list.removeAll { it.second == url }
            if (vrMode) flash(AppText.WEB_FAVORITE_REMOVED.text()) else Toast.makeText(this, AppText.WEB_FAVORITE_REMOVED.text(), Toast.LENGTH_SHORT).show()
        } else {
            list.add(0, (web.title ?: url) to url)
            if (vrMode) flash(AppText.WEB_FAVORITE_ADDED.text()) else Toast.makeText(this, AppText.WEB_FAVORITE_ADDED.text(), Toast.LENGTH_SHORT).show()
        }
        writeList("favorites", list); updateFavoriteButton()
    }
    private fun showMenu() {
        AlertDialog.Builder(this).setItems(arrayOf(AppText.WEB_FAVORITES.text(), AppText.WEB_HISTORY.text(),
            AppText.WEB_DETECTED_VIDEOS.text(detected.size), AppText.WEB_VIEW_IN_GLASSES.text(), AppText.WEB_USE_CURRENT_PAGE.text())) { _, which ->
            when (which) { 0 -> showFavorites(); 1 -> showHistory(); 2 -> showDetected(); 3 -> enterVr(); else -> useCurrentAsHome() }
        }.show()
    }
    private fun showFavorites() {
        val list = readList("favorites")
        if (list.isEmpty()) { Toast.makeText(this, AppText.WEB_NO_FAVORITES.text(), Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this).setTitle(AppText.WEB_FAVORITES.text())
            .setItems(list.map { it.first.take(60) + "\n" + it.second.take(80) }.toTypedArray()) { _, which ->
                val (title, url) = list[which]
                AlertDialog.Builder(this).setTitle(title)
                    .setItems(arrayOf(AppText.WEB_OPEN.text(), AppText.WEB_REMOVE_FAVORITE.text())) { _, action ->
                        if (action == 0) load(url)
                        else { writeList("favorites", readList("favorites").filter { it.second != url }); updateFavoriteButton() }
                    }.show()
            }.setNegativeButton(AppText.CANCEL.text(), null).show()
    }
    private fun showHistory() {
        val list = readList("history")
        if (list.isEmpty()) { Toast.makeText(this, AppText.WEB_NO_HISTORY.text(), Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this).setTitle(AppText.WEB_HISTORY.text())
            .setItems(list.map { it.first.take(60) + "\n" + it.second.take(80) }.toTypedArray()) { _, which -> load(list[which].second) }
            .setNeutralButton(AppText.WEB_CLEAR_HISTORY.text()) { _, _ -> writeList("history", emptyList()) }
            .setNegativeButton(AppText.CANCEL.text(), null).show()
    }

    private fun hideFullscreen() {
        val view = fullscreenView ?: return
        root.removeView(view)
        fullscreenView = null
        fullscreenCallback?.onCustomViewHidden(); fullscreenCallback = null
        phoneUi.visibility = View.VISIBLE
    }

    // ---------- VR mode ----------
    private fun loadVrSettings(): RenderSettings = VrSettingsLoader.load(this, 180, 2, TW, TH)

    private fun enterVr() {
        if (vrMode) return
        hideFullscreen()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(address.windowToken, 0)
        vrMode = true
        val headTracker = tracker ?: HeadTracker(this) { @Suppress("DEPRECATION") windowManager.defaultDisplay.rotation }.also { tracker = it }
        headTracker.setGyroEnabled(true)
        val view = vrView ?: VrView(this, headTracker).also { created ->
            vrView = created
            created.dragEnabled = false
            created.onTap = { click() }
            created.onOutput = { output -> if (vrMode && created.vrRenderer.output === output) attachSurface(output) }
            created.onOutputRetired = { retired -> if (vrSurface === retired.surface) vrSurface = null; retired.release() }
            root.addView(created, FrameLayout.LayoutParams(-1, -1))
        }
        view.vrRenderer.settings = loadVrSettings()
        view.vrRenderer.videoWidth = TW
        view.vrRenderer.videoHeight = TH
        if (room == null && !roomPainting) {
            roomPainting = true
            Thread {
                val painted = runCatching { paintRoom() }.getOrNull()
                handler.post { roomPainting = false; if (isDestroyed) painted?.recycle() else { room = painted; fullDraws = 4 } }
            }.start()
        }
        toolbar.visibility = View.GONE; progress.visibility = View.GONE
        web.layoutParams = FrameLayout.LayoutParams(W, H - BAR, Gravity.TOP or Gravity.START)
        view.visibility = View.VISIBLE
        view.onResume()
        view.vrRenderer.output?.let { attachSurface(it) }
        headTracker.start(); headTracker.recenter()
        cursorX = W / 2f; cursorY = H / 2f
        dwellMs = VrSettingsLoader.dwellMs(this); dwellFired = true; tiltBack.disarm()
        lastManualMove = 0L
        keyboardOpen = false; videoPanelOpen = false
        Toast.makeText(this, AppText.WEB_VR_HELP.text(), Toast.LENGTH_LONG).show()
        lastLoop = SystemClock.uptimeMillis()
        handler.removeCallbacks(vrLoop); handler.post(vrLoop)
    }

    private fun attachSurface(output: VideoOutput) {
        output.texture.setDefaultBufferSize(TW, TH)
        fullDraws = 4
        vrSurface = output.surface
    }

    private fun exitVr() {
        if (!vrMode) return
        vrMode = false
        handler.removeCallbacks(vrLoop)
        vrSurface = null
        vrView?.let { view ->
            view.queueEvent { view.vrRenderer.releaseOnGlThread() }
            view.onPause()
            view.visibility = View.GONE
        }
        tracker?.stop()
        web.layoutParams = FrameLayout.LayoutParams(-1, -1)
        toolbar.visibility = View.VISIBLE; progress.visibility = View.VISIBLE
        if (startedInVr && !isFinishing) finish()
    }

    private val vrLoop = object : Runnable {
        override fun run() {
            if (!vrMode) return
            val now = SystemClock.uptimeMillis()
            val dt = ((now - lastLoop) / 1000f).coerceIn(0f, .1f)
            lastLoop = now
            moveCursor(dt)
            headCursor(now)
            if (menuDownAt > 0 && !menuLongDone && now - menuDownAt >= 700) { menuLongDone = true; recenter() }
            if (now - lastDraw >= max(33L, drawCost + 10)) { lastDraw = now; drawFrame(); drawCost = SystemClock.uptimeMillis() - now }
            handler.postDelayed(this, 16)
        }
    }

    /**
     * With no joystick use for 2.5 s the pointer follows the head over the page screen (80° × 45° in
     * front); holding it still clicks (gaze click). Tilting the viewer up is "back".
     */
    private fun headCursor(now: Long) {
        val headTracker = tracker ?: return
        HeadPose.read(headTracker, headPose)
        if (tiltBack.update(headPose[1], now)) { vrBack(); return }
        if (now - lastManualMove >= 2500) {
            val yaw = headPose[0]; val pitch = headPose[1]
            gazeOnScreen = abs(yaw) <= SCREEN_HALF_W + 1.5f && abs(pitch) <= SCREEN_HALF_H + 1.5f
            cursorX = ((yaw + SCREEN_HALF_W) / (2 * SCREEN_HALF_W) * W).coerceIn(0f, W - 1f)
            cursorY = ((SCREEN_HALF_H - pitch) / (2 * SCREEN_HALF_H) * H).coerceIn(0f, H - 1f)
        } else gazeOnScreen = true
        if (dwellMs <= 0 || !gazeOnScreen) { dwellProgress = 0f; if (!gazeOnScreen) dwellFired = true; return }
        val moved = Math.hypot((cursorX - dwellX).toDouble(), (cursorY - dwellY).toDouble())
        if (moved > (if (dwellFired) 40.0 else 14.0)) { dwellX = cursorX; dwellY = cursorY; dwellSince = now; dwellFired = false }
        if (dwellFired) { dwellProgress = 0f; return }
        dwellProgress = ((now - dwellSince) / dwellMs.toFloat()).coerceIn(0f, 1f)
        if (dwellProgress >= 1f) { dwellFired = true; dwellProgress = 0f; click() }
    }

    private fun recenter() {
        tracker?.recenter(); cursorX = W / 2f; cursorY = H / 2f
    }

    private fun moveCursor(dt: Float) {
        fun dead(v: Float) = if (abs(v) < .2f) 0f else (v - Math.signum(v) * .2f) / .8f
        var dx = dead(stickX) + hatX + keyX
        var dy = dead(stickY) + hatY + keyY
        dx = dx.coerceIn(-1f, 1f); dy = dy.coerceIn(-1f, 1f)
        if (dx == 0f && dy == 0f) return
        lastManualMove = SystemClock.uptimeMillis()
        val speed = 650f
        cursorX = (cursorX + dx * speed * dt).coerceIn(0f, W - 1f)
        val nextY = cursorY + dy * speed * dt
        // Pushing past the top or bottom edge scrolls the page.
        if (!keyboardOpen && !videoPanelOpen && !favPanelOpen && opticItem == null && ((nextY > H - 1 && dy > 0) || (nextY < BAR && cursorY <= BAR && dy < 0 && nextY < 0))) {
            web.scrollBy(0, (dy * 900 * dt).toInt())
        }
        cursorY = nextY.coerceIn(0f, H - 1f)
    }

    // ---------- VR drawing (neon room + page screen) ----------
    private var room: Bitmap? = null
    private var roomPainting = false
    private var fullDraws = 0
    private var pageBitmap: Bitmap? = null
    private var gazeOnScreen = true
    private var toastItem: Detected? = null
    private var toastUntil = 0L
    private var opticItem: Detected? = null
    private var favPanelOpen = false
    private var favPage = 0
    private var pinMode = false
    private var keyboardHome = false
    private var flashText: String? = null
    private var flashUntil = 0L
    private val iconCache = HashMap<String, Bitmap?>()
    private val filterPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val screenRect = RectF((90f - SCREEN_HALF_W) * PPD, (90f - SCREEN_HALF_H) * PPD, (90f + SCREEN_HALF_W) * PPD, (90f + SCREEN_HALF_H) * PPD)

    private fun flash(message: String) { flashText = message; flashUntil = SystemClock.uptimeMillis() + 2500 }

    /** The 180° neon room with a glowing frame where the page screen sits. */
    private fun paintRoom(): Bitmap {
        val bmp = NeonRoom.paint(TW, TH, PPD, 180f, 62f)
        val c = Canvas(bmp)
        val frame = RectF(screenRect.left - 10f, screenRect.top - 10f, screenRect.right + 10f, screenRect.bottom + 10f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.BLACK }
        c.drawRect(frame, p)
        NeonRoom.neon(c, Path().apply { addRoundRect(frame, 14f, 14f, Path.Direction.CW) }, NeonRoom.CYAN, 4f)
        return bmp
    }

    private fun drawFrame() {
        val surface = vrSurface ?: return
        val page = pageBitmap ?: Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888).also { pageBitmap = it }
        val pc = Canvas(page)
        try {
            pc.drawColor(Color.WHITE)
            pc.save(); pc.translate(0f, BAR.toFloat())
            pc.clipRect(0, 0, W, H - BAR)
            web.draw(pc)
            pc.restore()
            drawBar(pc)
            if (keyboardOpen) drawKeyboard(pc)
            if (videoPanelOpen) drawVideoPanel(pc)
            if (favPanelOpen) drawFavPanel(pc)
            if (opticItem != null) drawOpticPanel(pc)
            drawToast(pc)
            drawFlash(pc)
            if (gazeOnScreen) drawCursor(pc)
        } catch (_: Exception) {}
        val requested = Rect(screenRect.left.toInt() - 2, screenRect.top.toInt() - 2, screenRect.right.toInt() + 2, screenRect.bottom.toInt() + 2)
        val dirty = Rect(requested)
        val canvas = try { surface.lockCanvas(if (fullDraws > 0) null else dirty) } catch (_: Exception) { return } ?: return
        try {
            if (fullDraws > 0 || dirty.width() > requested.width() || dirty.height() > requested.height()) {
                val bg = room
                if (bg != null) canvas.drawBitmap(bg, 0f, 0f, null) else canvas.drawColor(Color.BLACK)
                if (fullDraws > 0) fullDraws--
            }
            canvas.drawBitmap(page, null, screenRect, filterPaint)
        } catch (_: Exception) {
        } finally {
            runCatching { surface.unlockCanvasAndPost(canvas) }
        }
    }

    private data class Hit(val rect: RectF, val label: String, val color: Int = NeonRoom.CYAN, val action: () -> Unit)

    private fun exitLabel() = if (startedInVr) AppText.VRM_MENU.text() else AppText.WEB_EXIT_VR.text()

    private fun barButtons(): List<Hit> {
        val list = mutableListOf<Hit>()
        var x = 0f
        fun add(width: Float, label: String, color: Int, action: () -> Unit) { list.add(Hit(RectF(x + 4, 8f, x + width - 4, BAR - 8f), label, color, action)); x += width }
        add(84f, "◀", NeonRoom.CYAN) { if (web.canGoBack()) web.goBack() }
        add(84f, "▶", NeonRoom.CYAN) { if (web.canGoForward()) web.goForward() }
        add(84f, "⟳", NeonRoom.CYAN) { web.reload() }
        add(84f, "⌂", NeonRoom.LIME) { load(BrowserPrefs.home(this)) }
        add(330f, BrowserPrefs.host(web.url ?: ""), NeonRoom.VIOLET) { openKeyboard(false) }
        add(84f, if (isFavorite(web.url)) "★" else "☆", NeonRoom.ORANGE) { toggleFavorite() }
        add(180f, AppText.WEB_FAVORITES.text(), NeonRoom.MAGENTA) { favPanelOpen = !favPanelOpen; videoPanelOpen = false; keyboardOpen = false; opticItem = null }
        add(190f, AppText.WEB_DETECTED_VIDEOS.text(detected.size), NeonRoom.LIME) { videoPanelOpen = !videoPanelOpen; keyboardOpen = false; favPanelOpen = false; opticItem = null }
        add(W - x, exitLabel(), NeonRoom.VIOLET) { exitVr() }
        return list
    }

    private fun hovered(rect: RectF) = gazeOnScreen && rect.contains(cursorX, cursorY)

    private fun drawButton(canvas: Canvas, hit: Hit, size: Float) {
        val hover = hovered(hit.rect)
        val color = hit.color
        paint.style = Paint.Style.FILL; paint.maskFilter = null
        paint.color = if (hover) (color and 0x00FFFFFF) or 0x45000000 else 0xF00A0A14.toInt()
        canvas.drawRoundRect(hit.rect, 14f, 14f, paint)
        paint.style = Paint.Style.STROKE
        if (hover) {
            paint.maskFilter = BlurMaskFilter(10f, BlurMaskFilter.Blur.NORMAL); paint.strokeWidth = 9f; paint.color = color
            canvas.drawRoundRect(hit.rect, 14f, 14f, paint); paint.maskFilter = null
        }
        paint.strokeWidth = if (hover) 4f else 2f
        paint.color = if (hover) color else (color and 0x00FFFFFF) or 0x99000000.toInt()
        canvas.drawRoundRect(hit.rect, 14f, 14f, paint)
        paint.style = Paint.Style.FILL
        paint.color = if (hover) color else Color.WHITE; paint.textSize = size; paint.textAlign = Paint.Align.CENTER
        var text = hit.label
        while (text.length > 3 && paint.measureText(text) > hit.rect.width() - 16) text = text.dropLast(2)
        if (text != hit.label) text = text.dropLast(1) + "…"
        canvas.drawText(text, hit.rect.centerX(), hit.rect.centerY() + size * .35f, paint)
    }

    private fun panelBackground(canvas: Canvas, rect: RectF, color: Int) {
        paint.style = Paint.Style.FILL; paint.maskFilter = null; paint.color = 0xF2050509.toInt()
        canvas.drawRoundRect(rect, 20f, 20f, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 3f; paint.color = color
        canvas.drawRoundRect(rect, 20f, 20f, paint)
        paint.style = Paint.Style.FILL
    }

    private fun drawBar(canvas: Canvas) {
        paint.style = Paint.Style.FILL; paint.maskFilter = null; paint.color = 0xFF05050A.toInt()
        canvas.drawRect(0f, 0f, W.toFloat(), BAR.toFloat(), paint)
        paint.color = NeonRoom.MAGENTA; canvas.drawRect(0f, BAR - 3f, W.toFloat(), BAR.toFloat(), paint)
        for (hit in barButtons()) drawButton(canvas, hit, if (hit.label.length <= 2) 36f else 26f)
    }

    private val keyRows = listOf("1234567890", "qwertyuiop", "asdfghjklñ", "zxcvbnm.-/")

    private fun keyboardKeys(): List<Hit> {
        val list = mutableListOf<Hit>()
        val rowHeight = 62f
        var y = KB_TOP + 70f
        for (row in keyRows) {
            val width = W / row.length.toFloat()
            row.forEachIndexed { i, c -> list.add(Hit(RectF(i * width + 3, y, (i + 1) * width - 3, y + rowHeight - 6), c.toString()) { keyboardText += c }) }
            y += rowHeight
        }
        val specials = listOf<Triple<String, Int, () -> Unit>>(
            Triple("⌫", NeonRoom.ORANGE) { keyboardText = keyboardText.dropLast(1) },
            Triple(AppText.WEB_SPACE.text(), NeonRoom.CYAN) { keyboardText += " " },
            Triple(".com", NeonRoom.CYAN) { keyboardText += ".com" },
            Triple(":", NeonRoom.CYAN) { keyboardText += ":" },
            Triple(AppText.WEB_GO.text(), NeonRoom.LIME) { submitKeyboard() },
            Triple(AppText.WEB_CLOSE.text(), NeonRoom.VIOLET) { keyboardOpen = false; keyboardHome = false })
        val weights = floatArrayOf(1f, 2.4f, 1.2f, .7f, 1.3f, 1.4f)
        val unit = W / weights.sum()
        var x = 0f
        specials.forEachIndexed { i, (label, color, action) ->
            val w = unit * weights[i]
            list.add(Hit(RectF(x + 3, y, x + w - 3, H - 4f), label, color, action)); x += w
        }
        return list
    }

    private fun submitKeyboard() {
        keyboardOpen = false
        val url = toUrl(keyboardText)
        if (keyboardHome) {
            keyboardHome = false
            BrowserPrefs.setHome(this, url)
            flash(AppText.WEB_HOME_SAVED.text())
        }
        load(url)
    }

    private fun openKeyboard(home: Boolean) {
        keyboardHome = home
        keyboardText = if (home) BrowserPrefs.home(this) else web.url ?: ""
        keyboardOpen = true; videoPanelOpen = false; favPanelOpen = false; opticItem = null
    }

    private fun drawKeyboard(canvas: Canvas) {
        panelBackground(canvas, RectF(0f, KB_TOP.toFloat(), W.toFloat(), H.toFloat()), if (keyboardHome) NeonRoom.LIME else NeonRoom.CYAN)
        if (keyboardHome) {
            paint.color = NeonRoom.LIME; paint.textSize = 24f; paint.textAlign = Paint.Align.CENTER
            canvas.drawText(AppText.WEB_EDIT_HOME_HINT.text(), W / 2f, KB_TOP - 14f, paint)
        }
        paint.color = 0xFF14141F.toInt()
        canvas.drawRoundRect(RectF(8f, KB_TOP + 8f, W - 8f, KB_TOP + 62f), 10f, 10f, paint)
        paint.color = Color.WHITE; paint.textSize = 26f; paint.textAlign = Paint.Align.LEFT
        var shown = keyboardText + "▏"
        while (shown.length > 1 && paint.measureText(shown) > W - 40) shown = shown.drop(1)
        canvas.drawText(shown, 20f, KB_TOP + 44f, paint)
        for (hit in keyboardKeys()) drawButton(canvas, hit, 26f)
    }

    private fun videoRows(): List<Hit> {
        val items = detected.values.toList().asReversed().take(7)
        val list = mutableListOf<Hit>()
        var y = BAR + 20f
        for ((i, item) in items.withIndex()) {
            list.add(Hit(RectF(140f, y, W - 140f, y + 64f), label(item), if (i % 2 == 0) NeonRoom.CYAN else NeonRoom.MAGENTA) { videoPanelOpen = false; play(item) }); y += 72f
        }
        list.add(Hit(RectF(140f, y, W - 140f, y + 64f), if (items.isEmpty()) AppText.WEB_CLOSE.text() + " · " + AppText.WEB_DETECTED_VIDEOS.text(0) else AppText.WEB_CLOSE.text(), NeonRoom.VIOLET) { videoPanelOpen = false })
        return list
    }

    private fun drawVideoPanel(canvas: Canvas) {
        val rows = videoRows()
        panelBackground(canvas, RectF(120f, BAR + 6f, W - 120f, rows.last().rect.bottom + 14f), NeonRoom.LIME)
        for (hit in rows) drawButton(canvas, hit, 24f)
    }

    // Favorites: a grid of neon tiles (4 × 2 per page) with the page icon, title and host.
    private val favTileColors = intArrayOf(NeonRoom.CYAN, NeonRoom.MAGENTA, NeonRoom.LIME, NeonRoom.ORANGE, NeonRoom.VIOLET)

    private fun favHits(): List<Hit> {
        val list = mutableListOf<Hit>()
        val favorites = readList("favorites")
        val pages = max(1, (favorites.size + 7) / 8)
        favPage = favPage.coerceIn(0, pages - 1)
        val tileW = (W - 80f - 3 * 20f) / 4f; val tileH = 200f
        for (slot in 0 until 8) {
            val index = favPage * 8 + slot
            val (title, url) = favorites.getOrNull(index) ?: break
            val x = 40f + (slot % 4) * (tileW + 20f); val y = BAR + 24f + (slot / 4) * (tileH + 20f)
            list.add(Hit(RectF(x, y, x + tileW, y + tileH), title.ifBlank { url }, favTileColors[index % favTileColors.size]) {
                if (pinMode) {
                    val count = BrowserPrefs.togglePin(this, title.ifBlank { BrowserPrefs.host(url) }, url)
                    flash(when { count < 0 -> AppText.WEB_PIN_FULL.text(); BrowserPrefs.isPinned(this, url) -> AppText.WEB_PINNED.text(count); else -> AppText.WEB_UNPINNED.text() })
                } else { favPanelOpen = false; load(url) }
            })
        }
        val y = BAR + 24f + 2 * (tileH + 20f) + 6f
        val buttons = listOf<Triple<String, Int, () -> Unit>>(
            Triple(AppText.PREVIOUS.text(), NeonRoom.CYAN) { favPage = max(0, favPage - 1) },
            Triple(AppText.NEXT.text(), NeonRoom.CYAN) { favPage = min(pages - 1, favPage + 1) },
            Triple(if (pinMode) AppText.WEB_PIN_MODE_ON.text() else AppText.WEB_PIN_MODE.text(), NeonRoom.ORANGE) { pinMode = !pinMode },
            Triple(AppText.WEB_USE_CURRENT_PAGE.text(), NeonRoom.LIME) { useCurrentAsHome() },
            Triple(AppText.WEB_CLOSE.text(), NeonRoom.VIOLET) { favPanelOpen = false; pinMode = false })
        val weights = floatArrayOf(1f, 1f, 1.9f, 1.9f, .9f)
        val unit = (W - 80f) / weights.sum()
        var x = 40f
        buttons.forEachIndexed { i, (label, color, action) ->
            val w = unit * weights[i]
            list.add(Hit(RectF(x + 4, y, x + w - 4, min(H - 6f, y + 66f)), label, color, action)); x += w
        }
        return list
    }

    private fun favIcon(url: String): Bitmap? {
        val host = BrowserPrefs.host(url)
        if (!iconCache.containsKey(host)) iconCache[host] = BrowserPrefs.icon(this, url)
        return iconCache[host]
    }

    private fun drawFavPanel(canvas: Canvas) {
        val hits = favHits()
        panelBackground(canvas, RectF(20f, BAR + 8f, W - 20f, H - 2f), NeonRoom.MAGENTA)
        val favorites = readList("favorites")
        if (favorites.isEmpty()) {
            paint.color = Color.WHITE; paint.textSize = 30f; paint.textAlign = Paint.Align.CENTER
            canvas.drawText(AppText.WEB_NO_FAVORITES.text(), W / 2f, BAR + 200f, paint)
        }
        val tiles = hits.size - 5
        for ((i, hit) in hits.withIndex()) {
            if (i >= tiles) { drawButton(canvas, hit, 24f); continue }
            drawButton(canvas, hit.copy(label = ""), 10f)
            val url = favorites[favPage * 8 + i].second
            val r = hit.rect
            val icon = favIcon(url)
            val cx = r.centerX(); val cy = r.top + 62f
            if (icon != null) canvas.drawBitmap(icon, null, RectF(cx - 32f, cy - 32f, cx + 32f, cy + 32f), filterPaint)
            else {
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 3f; paint.color = hit.color
                canvas.drawCircle(cx, cy, 34f, paint); paint.style = Paint.Style.FILL
                paint.textSize = 36f; paint.textAlign = Paint.Align.CENTER
                canvas.drawText(BrowserPrefs.host(url).take(1).uppercase(), cx, cy + 13f, paint)
            }
            if (BrowserPrefs.isPinned(this, url)) {
                paint.color = NeonRoom.ORANGE; paint.textSize = 28f; paint.textAlign = Paint.Align.RIGHT
                canvas.drawText("📌", r.right - 12f, r.top + 36f, paint)
            }
            paint.color = if (hovered(r)) hit.color else Color.WHITE; paint.textSize = 24f; paint.textAlign = Paint.Align.CENTER
            canvas.drawText(ellipsize(hit.label, r.width() - 24f), cx, r.top + 135f, paint)
            paint.color = 0xFF9A9AB8.toInt(); paint.textSize = 19f
            canvas.drawText(ellipsize(BrowserPrefs.host(url), r.width() - 24f), cx, r.top + 170f, paint)
        }
    }

    private fun ellipsize(text: String, width: Float): String {
        if (paint.measureText(text) <= width) return text
        var t = text
        while (t.length > 1 && paint.measureText(t + "…") > width) t = t.dropLast(1)
        return t + "…"
    }

    // Optic chooser shown before playing when "Preguntar óptica" is on.
    private fun opticHits(): List<Hit> {
        val item = opticItem ?: return emptyList()
        val auto = BrowserOptics.pick(item.url, item.title, web.title, Uri.parse(item.url).lastPathSegment)
        val list = mutableListOf<Hit>()
        list.add(Hit(RectF(80f, BAR + 76f, W - 80f, BAR + 140f), AppText.WEB_OPTIC_AUTO.text(opticLabel(auto[0], auto[1])), NeonRoom.LIME) { play(item, auto.copyOf()) })
        val colW = (W - 160f - 20f) / 2f
        BrowserOptics.CHOICES.forEachIndexed { i, choice ->
            val x = 80f + (i % 2) * (colW + 20f); val y = BAR + 156f + (i / 2) * 78f
            list.add(Hit(RectF(x, y, x + colW, y + 66f), opticLabel(choice[0], choice[1]), favTileColors[i % favTileColors.size]) { play(item, choice.copyOf()) })
        }
        list.add(Hit(RectF(W / 2f - 160f, H - 76f, W / 2f + 160f, H - 12f), AppText.CANCEL.text(), NeonRoom.VIOLET) { opticItem = null })
        return list
    }

    private fun drawOpticPanel(canvas: Canvas) {
        panelBackground(canvas, RectF(50f, BAR + 8f, W - 50f, H - 4f), NeonRoom.CYAN)
        paint.color = NeonRoom.CYAN; paint.textSize = 30f; paint.textAlign = Paint.Align.CENTER
        canvas.drawText(AppText.WEB_CHOOSE_OPTICS.text(), W / 2f, BAR + 54f, paint)
        for (hit in opticHits()) drawButton(canvas, hit, 24f)
    }

    // "Video detectado" toast when the page starts a video inline (it shows black in the glasses).
    private fun toastHit(): Hit? {
        if (SystemClock.uptimeMillis() > toastUntil || opticItem != null) return null
        return Hit(RectF(200f, BAR + 14f, W - 200f, BAR + 92f), AppText.WEB_VIDEO_TOAST.text(), NeonRoom.MAGENTA) {
            val item = toastItem
            toastUntil = 0L
            if (item != null) play(item) else { videoPanelOpen = true; favPanelOpen = false; keyboardOpen = false }
        }
    }

    private fun drawToast(canvas: Canvas) {
        val hit = toastHit() ?: return
        paint.style = Paint.Style.FILL; paint.color = 0xF0100010.toInt()
        canvas.drawRoundRect(hit.rect, 39f, 39f, paint)
        paint.style = Paint.Style.STROKE; paint.maskFilter = BlurMaskFilter(14f, BlurMaskFilter.Blur.NORMAL)
        paint.strokeWidth = 10f; paint.color = NeonRoom.MAGENTA; canvas.drawRoundRect(hit.rect, 39f, 39f, paint)
        paint.maskFilter = null; paint.strokeWidth = if (hovered(hit.rect)) 5f else 3f; canvas.drawRoundRect(hit.rect, 39f, 39f, paint)
        paint.style = Paint.Style.FILL; paint.color = Color.WHITE; paint.textSize = 28f; paint.textAlign = Paint.Align.CENTER
        canvas.drawText(ellipsize(hit.label, hit.rect.width() - 40f), hit.rect.centerX(), hit.rect.centerY() + 10f, paint)
    }

    private fun drawFlash(canvas: Canvas) {
        val text = flashText ?: return
        if (SystemClock.uptimeMillis() > flashUntil) { flashText = null; return }
        paint.textSize = 28f; paint.textAlign = Paint.Align.CENTER
        val w = min(W - 80f, paint.measureText(text) + 60f)
        val r = RectF(W / 2f - w / 2f, H - 90f, W / 2f + w / 2f, H - 30f)
        paint.style = Paint.Style.FILL; paint.color = 0xF0050509.toInt(); canvas.drawRoundRect(r, 30f, 30f, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 3f; paint.color = NeonRoom.LIME; canvas.drawRoundRect(r, 30f, 30f, paint)
        paint.style = Paint.Style.FILL; paint.color = Color.WHITE
        canvas.drawText(ellipsize(text, w - 30f), r.centerX(), r.centerY() + 10f, paint)
    }

    private fun drawCursor(canvas: Canvas) {
        paint.style = Paint.Style.FILL; paint.maskFilter = null; paint.color = 0x88000000.toInt()
        canvas.drawCircle(cursorX, cursorY, 15f, paint)
        paint.color = if (triggerHeld) NeonRoom.CYAN else Color.WHITE
        canvas.drawCircle(cursorX, cursorY, 11f, paint)
        paint.color = 0xFF05050A.toInt()
        canvas.drawCircle(cursorX, cursorY, 4f, paint)
        if (dwellProgress > 0f) {
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 5f; paint.color = 0x55FFFFFF
            canvas.drawCircle(cursorX, cursorY, 24f, paint)
            paint.color = NeonRoom.CYAN
            canvas.drawArc(RectF(cursorX - 24f, cursorY - 24f, cursorX + 24f, cursorY + 24f), -90f, 360f * dwellProgress, false, paint)
            paint.style = Paint.Style.FILL
        }
    }

    /** Click at the pointer: VR panels first, then the page itself through synthetic touches. */
    private fun click() {
        if (!vrMode) return
        val hits = when {
            opticItem != null -> opticHits()
            favPanelOpen && cursorY >= BAR -> favHits()
            videoPanelOpen && cursorY >= BAR -> videoRows()
            keyboardOpen && cursorY >= KB_TOP -> keyboardKeys()
            cursorY < BAR -> barButtons()
            else -> null
        }
        if (hits != null) { hits.firstOrNull { it.rect.contains(cursorX, cursorY) }?.action?.invoke(); return }
        toastHit()?.let { if (it.rect.contains(cursorX, cursorY)) { it.action(); return } }
        if (keyboardOpen) { keyboardOpen = false; keyboardHome = false; return }
        val x = cursorX; val y = cursorY - BAR
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, x, y, down)
        handler.postDelayed({ touch(MotionEvent.ACTION_UP, x, y, down) }, 60)
    }

    private fun touch(action: Int, x: Float, y: Float, downTime: Long) {
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        web.dispatchTouchEvent(event)
        event.recycle()
    }

    /** A short finger swipe at the pointer, so scrollable boxes inside the page move too. */
    private fun swipe(direction: Int) {
        val x = cursorX.coerceIn(20f, W - 20f)
        val startY = if (direction > 0) (H - BAR) * .75f else (H - BAR) * .25f
        val distance = (H - BAR) * .5f * -direction
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, x, startY, down)
        for (i in 1..8) handler.postDelayed({ touch(MotionEvent.ACTION_MOVE, x, startY + distance * i / 8f, down) }, i * 16L)
        handler.postDelayed({ touch(MotionEvent.ACTION_UP, x, startY + distance, down) }, 9 * 16L)
    }

    private fun vrBack() {
        when {
            opticItem != null -> opticItem = null
            favPanelOpen -> favPanelOpen = false
            videoPanelOpen -> videoPanelOpen = false
            keyboardOpen -> { keyboardOpen = false; keyboardHome = false }
            web.canGoBack() -> web.goBack()
            else -> exitVr()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!vrMode) return super.dispatchKeyEvent(event)
        val code = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        val fresh = down && event.repeatCount == 0
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> { keyX = if (down) -1 else 0; return true }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { keyX = if (down) 1 else 0; return true }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_MEDIA_NEXT -> { keyY = if (down) -1 else 0; return true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { keyY = if (down) 1 else 0; return true }
        }
        if (code in CLICK_KEYS) { triggerHeld = down; if (fresh) click(); return true }
        if (code in BACK_KEYS) { if (fresh) vrBack(); return true }
        if (code in SCROLL_UP_KEYS) { if (fresh) swipe(-1); return true }
        if (code in SCROLL_DOWN_KEYS) { if (fresh) swipe(1); return true }
        if (code in MENU_KEYS) {
            if (fresh) { menuDownAt = SystemClock.uptimeMillis(); menuLongDone = false }
            else if (event.action == KeyEvent.ACTION_UP) {
                if (!menuLongDone) { if (keyboardOpen) keyboardOpen = false else openKeyboard(false) }
                menuDownAt = 0
            }
            return true
        }
        if (mapping.actionFor(code) == GamepadState.Action.RECENTER) { if (fresh) recenter(); return true }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (!vrMode || !event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.actionMasked != MotionEvent.ACTION_MOVE)
            return super.dispatchGenericMotionEvent(event)
        stickX = event.getAxisValue(MotionEvent.AXIS_X)
        stickY = event.getAxisValue(MotionEvent.AXIS_Y)
        hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        val trigger = max(max(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_RTRIGGER)),
            max(event.getAxisValue(MotionEvent.AXIS_BRAKE), event.getAxisValue(MotionEvent.AXIS_GAS)))
        if (!triggerHeld && trigger >= .55f) { triggerHeld = true; click() }
        else if (triggerHeld && trigger <= .25f && min(trigger, 1f) >= 0f) triggerHeld = false
        return true
    }

    @Deprecated("Back handling for the in-app browser")
    override fun onBackPressed() {
        when {
            vrMode -> vrBack()
            fullscreenView != null -> hideFullscreen()
            web.canGoBack() -> web.goBack()
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.url?.let { outState.putString("url", it) }
    }

    override fun onPause() {
        web.onPause()
        if (vrMode) { vrView?.onPause(); tracker?.stop(); handler.removeCallbacks(vrLoop) }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
        if (vrMode) { vrView?.onResume(); tracker?.start(); lastLoop = SystemClock.uptimeMillis(); handler.post(vrLoop) }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        tracker?.stop()
        (web.parent as? FrameLayout)?.removeView(web)
        web.destroy()
        super.onDestroy()
    }
}
