package com.example.tvbrowser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URL
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

class MainActivity : Activity() {

    companion object {
        var UAS = listOf(
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36",
            "Mozilla/5.0 (Linux; Android 13; Pixel Tablet) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36",
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
        )
        val UA_NAMES = listOf("Desktop", "Tablet", "Phone")
        val CURSOR_COLORS = intArrayOf(
            0xFFFFFFFF.toInt(), 0xFFFFD54A.toInt(), 0xFF6EE7A8.toInt(), 0xFFFF8A7A.toInt()
        )
        const val HOME = "tvb:home"
        const val LAUNCHER_PKG = "ge.avma.launcher"
        const val LAUNCHER_REPO = "amachitadze/avma-tv-launcher"
        const val LAUNCHER_CERT = "2afa1f3a81c84eb18f12d080608b60b18d1ef1c2219d1320186a96c1a6087c70"
        const val START_BASE = "https://tvb.local/"
        const val PICK_FILE = 77
        const val MAX_TABS = 3
    }

    private lateinit var screenFrame: FrameLayout
    private lateinit var guide: OverscanGuide
    private var webField = false
    @Volatile private var mediaOn = false
    private var startLang = ""
    @Volatile private var pageHost: String? = null
    @Volatile private var pageUrl: String = ""
    private val io: ExecutorService = Executors.newFixedThreadPool(2)
    private val busy = AtomicBoolean(false)
    private var progToast: Toast? = null
    private lateinit var resumeBox: LinearLayout
    private lateinit var resumeText: TextView
    private var pendingResume: Watch? = null
    private var resumeVisible = false
    private lateinit var root: FrameLayout
    private lateinit var content: FrameLayout
    private lateinit var toolbar: LinearLayout
    private lateinit var web: WebView
    private class Tab(val web: WebView) { var pending: String? = null; var url = "" }
    private val tabs = ArrayList<Tab>()
    private var tabsPanel: LinearLayout? = null
    private lateinit var tabsBtn: View
    private lateinit var cursor: CursorView
    private lateinit var urlBox: EditText
    private lateinit var modeBtn: ImageButton
    private lateinit var uaBtn: ImageButton
    private var overlayScroll: ScrollView? = null
    private lateinit var promptBox: LinearLayout
    private lateinit var store: Store
    private val handler = Handler(Looper.getMainLooper())

    private var mouseMode = true
    private var uaMode = 0
    private var curX = 0f
    private var curY = 0f
    private var longPressed = false
    private var customView: View? = null
    private var customCb: WebChromeClient.CustomViewCallback? = null
    private var chrome: WebChromeClient? = null
    private var overlay: View? = null
    private var dialog: Dialog? = null
    private var server: RemoteServer? = null
    private var connectStatus: TextView? = null
    private var dismissedUrl: String? = null
    private var pseudoFull = false
    private var promptVisible = false
    private var startShown = false
    private var dAx = 0f
    private var dAy = 0f

    private val hidePrompt = Runnable { showPrompt(false) }
    private val hideGuide = Runnable { guide.visibility = View.GONE }

    private fun showGuide(show: Boolean) {
        handler.removeCallbacks(hideGuide)
        if (show) {
            guide.inset = store.overscan10 / 10f
            guide.visibility = View.VISIBLE
            guide.invalidate()
            handler.postDelayed(hideGuide, 3500)
        } else {
            guide.visibility = View.GONE
        }
    }
    private val hideBar = Runnable {
        if (!autoHide() || customView != null || overlay != null || dialog != null || urlBox.hasFocus() || tabsPanel != null) return@Runnable
        if (toolbar.hasFocus()) web.requestFocus()
        toolbar.visibility = View.GONE
    }

    private fun autoHide() = store.autohide && mouseMode
    private fun dp(x: Float) = Ui.dp(this, x)
    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()
    private fun tbBottom() = dp(104f).toFloat()

    override fun attachBaseContext(base: Context) {
        val lang = base.getSharedPreferences("tvb", MODE_PRIVATE).getString("lang", "") ?: ""
        if (lang.isEmpty()) { super.attachBaseContext(base); return }
        val loc = Locale(lang)
        Locale.setDefault(loc)
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocale(loc)
        super.attachBaseContext(base.createConfigurationContext(cfg))
    }

    // ------------------------------------------------------------ UI
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        store = Store(this)
        matchUserAgents()
        if (store.lastVersion != BuildConfig.VERSION_CODE) {
            store.lastVersion = BuildConfig.VERSION_CODE
        }
        mouseMode = store.mouse
        uaMode = store.ua
        startLang = store.lang
        AdBlock.load(this)

        root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        content = FrameLayout(this)
        web = newWebView()
        tabs.add(Tab(web))
        cursor = CursorView(this)
        toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.rect(this@MainActivity, Ui.SURF, 42f, Ui.LINE, 1f)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
        }

        urlBox = Ui.field(this, getString(R.string.url_hint)).apply {
            px(14f)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setOnEditorActionListener { _, id, ev ->
                if (id == EditorInfo.IME_ACTION_GO || ev?.keyCode == KeyEvent.KEYCODE_ENTER) {
                    go(text.toString()); true
                } else false
            }
        }
        modeBtn = Ui.icon(this, R.drawable.ic_mouse, getString(R.string.mode), true) { mouseMode = !mouseMode; applyMode(); web.requestFocus() }
        uaBtn = Ui.icon(this, R.drawable.ic_desktop, getString(R.string.site_version)) { uaMode = (uaMode + 1) % 3; store.ua = uaMode; applyUa(true); web.requestFocus() }

        fun add(v: View, w: Int = dp(52f)) {
            toolbar.addView(v, LinearLayout.LayoutParams(w, dp(52f)).apply { marginStart = dp(3f); marginEnd = dp(3f) })
        }
        add(Ui.icon(this, R.drawable.ic_back, getString(R.string.back)) { if (web.canGoBack()) web.goBack(); web.requestFocus() })
        add(Ui.icon(this, R.drawable.ic_forward, getString(R.string.forward)) { if (web.canGoForward()) web.goForward(); web.requestFocus() })
        add(Ui.icon(this, R.drawable.ic_reload, getString(R.string.reload)) { web.reload(); web.requestFocus() })
        add(Ui.icon(this, R.drawable.ic_home, getString(R.string.home)) { open(HOME); web.requestFocus() })
        toolbar.addView(urlBox, LinearLayout.LayoutParams(0, dp(52f), 1f).apply { marginStart = dp(3f); marginEnd = dp(3f) })
        add(Ui.icon(this, R.drawable.ic_go, getString(R.string.go), true) { go(urlBox.text.toString()) })
        tabsBtn = Ui.icon(this, R.drawable.ic_tabs, getString(R.string.tabs)) { showTabs() }
        add(tabsBtn)
        add(Ui.icon(this, R.drawable.ic_bookmark, getString(R.string.bookmarks)) { showBookmarks() })
        add(Ui.icon(this, R.drawable.ic_history, getString(R.string.history)) { showHistory() })
        add(Ui.icon(this, R.drawable.ic_folder, getString(R.string.files)) { showFiles() })
        add(Ui.icon(this, R.drawable.ic_qr, getString(R.string.phone)) { showConnect() })
        add(uaBtn)
        add(modeBtn)
        add(Ui.icon(this, R.drawable.ic_settings, getString(R.string.settings)) { showSettings() })

        promptBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            background = Ui.rect(this@MainActivity, Ui.SURF, 28f, Ui.ACC, 2f)
            setPadding(dp(20f), dp(14f), dp(20f), dp(14f))
            addView(TextView(this@MainActivity).apply {
                text = getString(R.string.video_found); setTextColor(Ui.TEXT); px(15f)
            })
            addView(Ui.button(this@MainActivity, getString(R.string.play_fullscreen), true, 15f) { goFullscreen() },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(46f)).apply { marginStart = dp(18f) })
            addView(Ui.button(this@MainActivity, getString(R.string.no), false, 15f) { dismissPrompt() },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(46f)).apply { marginStart = dp(8f) })
        }

        content.addView(web, FrameLayout.LayoutParams(-1, -1))
        resumeText = TextView(this).apply { setTextColor(Ui.TEXT); px(15f) }
        resumeBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            background = Ui.rect(this@MainActivity, Ui.SURF, 28f, Ui.ACC, 2f)
            setPadding(dp(20f), dp(14f), dp(20f), dp(14f))
            addView(resumeText)
            addView(Ui.button(this@MainActivity, getString(R.string.resume_btn), true, 15f) { doResume() },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(46f)).apply { marginStart = dp(18f) })
            addView(Ui.button(this@MainActivity, getString(R.string.from_start), false, 15f) { dismissResume() },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(46f)).apply { marginStart = dp(8f) })
        }
        content.addView(resumeBox, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(28f), dp(28f)) })
        content.addView(promptBox, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(28f), dp(28f)) })
        root.addView(content, FrameLayout.LayoutParams(-1, -1))
        root.addView(toolbar, FrameLayout.LayoutParams(-1, -2).apply { setMargins(dp(6f), dp(14f), dp(6f), 0) })
        root.addView(cursor, FrameLayout.LayoutParams(-1, -1))
        screenFrame = FrameLayout(this).apply {
            setBackgroundColor(Ui.BG)
            addView(root, FrameLayout.LayoutParams(-1, -1))
            guide = OverscanGuide(this@MainActivity)
            guide.visibility = View.GONE
            addView(guide, FrameLayout.LayoutParams(-1, -1))
        }
        setContentView(screenFrame)
        screenFrame.viewTreeObserver.addOnGlobalFocusChangeListener { _, nf ->
            if (nf is EditText) server?.broadcast("ti 1") else if (!webField) server?.broadcast("ti 0")
        }

        applyUa(false)
        applyMode()
        applyPrefs()
        root.post {
            curX = cursor.width / 2f
            curY = cursor.height / 2f
            updateCursor()
        }
        if (!restoreSession()) open(store.home)
    }

    // ------------------------------------------------------------ web
    /** The page script may only speak about the page that is currently open. */
    private fun sameDoc(url: String): Boolean {
        val base = url.substringBefore('#')
        val cur = pageUrl.substringBefore('#')
        if (base.isEmpty() || base.length > 2000) return false
        if (base == cur) return true
        val u = Uri.parse(base)
        val sc = u.scheme
        if (sc != "http" && sc != "https") return false
        val h = u.host?.removePrefix("www.") ?: return false
        return h == pageHost
    }

    inner class Bridge(private val w: WebView) {
        @JavascriptInterface fun video(f: Boolean) { if (w !== web) return; runOnUiThread { showPrompt(f) } }
        @JavascriptInterface fun field(f: Boolean) { if (w !== web) return; runOnUiThread { webField = f; server?.broadcast(if (f) "ti 1" else "ti 0") } }
        @JavascriptInterface fun progress(url: String, title: String, t: Double, d: Double) {
            if (w !== web || !sameDoc(url) || t.isNaN() || d.isNaN() || t < 0 || d <= 0 || d > 86400.0 * 3) return
            store.saveProgress(url, title.take(200), t.toInt(), d.toInt())
        }
        @JavascriptInterface fun state(paused: Int, t: Int, d: Int, rate: Double) {
            if (w !== web || !mediaOn || paused !in -1..1 || t < 0 || d < 0 || rate.isNaN() || rate <= 0 || rate > 16) return
            server?.broadcast("ms $paused $t $d $rate")
        }
        @JavascriptInterface fun pseudo(f: Boolean) { if (w !== web) return; runOnUiThread { pseudoFull = f; if (f) showPrompt(false) } }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWeb(web: WebView) {
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            // local files are opened only by the app itself (Files screen); web pages cannot reach them
            allowFileAccess = true
            allowContentAccess = true
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
        }
        try {
            if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST))
                androidx.webkit.WebSettingsCompat.setRequestedWithHeaderOriginAllowList(web.settings, emptySet())
        } catch (_: Exception) {}
        web.addJavascriptInterface(Bridge(web), "TVB")
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.setDownloadListener { url, ua, cd, mime, _ -> startDownload(url, ua, cd, mime) }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val s = r.url.scheme ?: return false
                if (s == "tvb") {
                    // only our own start page may use this scheme
                    if (urlOf(v).startsWith(START_BASE) && r.url.host == "add") showAddSite()
                    if (urlOf(v).startsWith(START_BASE) && r.url.host == "launcher") installLauncher()
                    return true
                }
                val pu = urlOf(v)
                if ((s == "file" || s == "content") && !(pu.startsWith("file:") || pu.startsWith("content:"))) return true
                if (store.blockMode >= 1 && Build.VERSION.SDK_INT >= 24 && !r.hasGesture() &&
                    !store.isAllowed(hostOf(v)) && r.url.host?.let { AdBlock.isBlocked(it) } == true) {
                    AdBlock.blocked++
                    return true
                }
                return s !in listOf("http", "https", "about", "data", "blob", "file", "content")
            }
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                val sc = r.url.scheme
                val pu = urlOf(v)
                if ((sc == "file" || sc == "content") && !(pu.startsWith("file:") || pu.startsWith("content:"))) {
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                if (store.blockMode >= 2 && !r.isForMainFrame) {
                    val h = r.url.host
                    val ph = hostOf(v)
                    val related = ph != null && h != null && (h == ph || h.endsWith(".$ph") || ph.endsWith(".$h"))
                    if (h != null && !related && !store.isAllowed(ph) && AdBlock.isBlocked(h)) {
                        AdBlock.blocked++
                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                }
                return null
            }
            override fun onPageCommitVisible(v: WebView, url: String) { if (v === web) injectBlock(v) }
            override fun onPageStarted(v: WebView, url: String, favicon: Bitmap?) {
                tabOf(v)?.url = url
                if (v !== web) return
                pageUrl = url
                dismissedUrl = null
                pseudoFull = false
                startShown = false
                pendingResume = null
                pageHost = if (url.startsWith(START_BASE)) null else Uri.parse(url).host?.removePrefix("www.")
                showPrompt(false)
            }
            override fun onPageFinished(v: WebView, url: String) {
                tabOf(v)?.url = url
                v.evaluateJavascript(Js.FIELD, null)
                if (v !== web) {
                    if (!url.startsWith(START_BASE)) v.evaluateJavascript(Js.INIT, null)
                    return
                }
                if (url.startsWith(START_BASE)) {
                    startShown = true
                    if (!urlBox.hasFocus()) urlBox.setText("")
                    return
                }
                if (!urlBox.hasFocus()) urlBox.setText(url)
                store.addHistory(v.title ?: url, url)
                injectBlock(v)
                pendingResume = store.watchFor(url)
                v.evaluateJavascript(Js.INIT, null)
            }
        }
        val cc = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                // a window the user asked for opens in a new tab, a scripted one is a popup
                if (!isUserGesture && store.blockMode >= 1 && !store.isAllowed(hostOf(view))) { AdBlock.blocked++; return false }
                val temp = WebView(this@MainActivity)
                temp.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                        val u = r.url.toString()
                        v.destroy()
                        if (isUserGesture) { if (!newTab(u)) view.loadUrl(u) } else view.loadUrl(u)
                        return true
                    }
                }
                (resultMsg.obj as WebView.WebViewTransport).webView = temp
                resultMsg.sendToTarget()
                return true
            }
            override fun onShowCustomView(view: View, cb: CustomViewCallback) {
                customView = view
                customCb = cb
                screenFrame.addView(view, FrameLayout.LayoutParams(-1, -1))
                content.visibility = View.GONE
                toolbar.visibility = View.GONE
                cursor.visibility = View.GONE
                showPrompt(false)
            }
            override fun onHideCustomView() {
                customView?.let { screenFrame.removeView(it) }
                customView = null
                customCb?.onCustomViewHidden()
                customCb = null
                content.visibility = View.VISIBLE
                toolbar.visibility = if (autoHide()) View.GONE else View.VISIBLE
                applyMode()
            }
        }
        chrome = cc
        web.webChromeClient = cc
    }

    /** Claim the Chrome version that this WebView really is, so sites (e.g. Cloudflare) see a consistent browser. */
    private fun matchUserAgents() {
        try {
            val v = Regex("Chrome/([0-9.]+)").find(WebSettings.getDefaultUserAgent(this))?.groupValues?.get(1) ?: return
            UAS = UAS.map { it.replace(Regex("Chrome/[0-9.]+"), "Chrome/" + v) }
        } catch (_: Exception) {}
    }

    private fun newWebView(): WebView {
        val w = WebView(this)
        w.setBackgroundColor(Ui.BG)
        setupWeb(w)
        applyUaTo(w)
        w.settings.textZoom = store.zoom
        return w
    }

    private fun tabOf(v: WebView) = tabs.firstOrNull { it.web === v }
    /** The address of a tab; data pages (start page) report about:blank, so the last seen address is used. */
    private fun tabUrl(t: Tab): String {
        val w = t.web.url
        return if (!w.isNullOrEmpty() && w != "about:blank") w else t.url.ifEmpty { t.pending ?: "" }
    }
    private fun urlOf(v: WebView): String = if (v === web) pageUrl else (tabOf(v)?.let { tabUrl(it) } ?: "")
    private fun hostOf(v: WebView): String? {
        if (v === web) return pageHost
        val u = urlOf(v)
        return if (u.isEmpty() || u.startsWith(START_BASE)) null else Uri.parse(u).host?.removePrefix("www.")
    }
    private fun curTab() = tabs.indexOfFirst { it.web === web }

    private fun newTab(url: String?): Boolean {
        if (tabs.size >= MAX_TABS) { toast(getString(R.string.tabs_max)); return false }
        tabs.add(Tab(newWebView()))
        switchTo(tabs.size - 1)
        if (url == null) open(HOME) else go(url)
        return true
    }

    private fun loadPending(t: Tab) {
        val u = t.pending ?: return
        t.pending = null
        t.web.loadUrl(normUrl(u))
    }

    /** Makes [t] the visible tab; the previous one must already be detached. */
    private fun activate(t: Tab) {
        web = t.web
        content.addView(web, 0, FrameLayout.LayoutParams(-1, -1))
        web.onResume()
        pageUrl = tabUrl(t)
        pageHost = if (pageUrl.isEmpty() || pageUrl.startsWith(START_BASE)) null else Uri.parse(pageUrl).host?.removePrefix("www.")
        startShown = pageUrl.startsWith(START_BASE)
        dismissedUrl = null
        pseudoFull = false
        pendingResume = null
        if (!urlBox.hasFocus()) urlBox.setText(if (startShown) "" else pageUrl)
        showPrompt(false)
        if (pageUrl.isNotEmpty() && !startShown) {
            injectBlock(web)
            web.evaluateJavascript(Js.FIELD, null)
            web.evaluateJavascript(Js.INIT, null)
        }
        loadPending(t)
        web.requestFocus()
    }

    private fun switchTo(i: Int) {
        if (i !in tabs.indices) return
        if (tabs[i].web === web) { web.requestFocus(); return }
        web.onPause()
        content.removeView(web)
        activate(tabs[i])
    }

    private fun closeTab(i: Int) {
        if (i !in tabs.indices) return
        if (tabs.size == 1) { open(HOME); return }
        val t = tabs.removeAt(i)
        if (t.web === web) {
            content.removeView(t.web)
            t.web.destroy()
            activate(tabs[i.coerceAtMost(tabs.size - 1)])
        } else {
            t.web.destroy()
        }
    }

    private fun hideTabsPanel() {
        tabsPanel?.let { root.removeView(it) }
        tabsPanel = null
    }

    private fun clickableAt(v: View, x: Float, y: Float): View? {
        if (v.visibility != View.VISIBLE || !hit(v, x, y)) return null
        if (v is ViewGroup) for (i in v.childCount - 1 downTo 0) clickableAt(v.getChildAt(i), x, y)?.let { return it }
        return if (v.isClickable) v else null
    }

    /** The open tabs as cards that drop down under the toolbar (at most [MAX_TABS]). */
    private fun showTabs() {
        if (tabsPanel != null) { hideTabsPanel(); return }
        toolbar.visibility = View.VISIBLE
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = Ui.rect(this@MainActivity, Ui.BG, 30f, Ui.LINE, 1f)
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
        }
        val here = curTab()
        tabs.forEachIndexed { i, t ->
            val u = if (i == here) pageUrl else tabUrl(t)
            val start = u.isEmpty() || u.startsWith(START_BASE)
            val host = if (start) "" else (Uri.parse(u).host ?: u)
            val title = if (start) getString(R.string.home) else (t.web.title?.ifBlank { null } ?: host)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Ui.rect(this@MainActivity, Ui.SURF, 22f, if (i == here) Ui.ACC else Ui.LINE, if (i == here) 3f else 1f)
                setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            }
            val ob = Ui.button(this, title + (if (start || title == host) "" else "\n" + host), i == here, 15f) {
                hideTabsPanel(); switchTo(i)
            }
            ob.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            ob.maxLines = 2
            ob.ellipsize = android.text.TextUtils.TruncateAt.END
            ob.setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
            card.addView(ob, LinearLayout.LayoutParams(-1, dp(76f)))
            card.addView(Ui.button(this, getString(R.string.tab_close), false, 14f) {
                closeTab(i); hideTabsPanel(); showTabs()
            }, LinearLayout.LayoutParams(-1, dp(46f)).apply { topMargin = dp(8f) })
            panel.addView(card, LinearLayout.LayoutParams(dp(300f), -2).apply { if (i > 0) marginStart = dp(12f) })
        }
        if (tabs.size < MAX_TABS) {
            panel.addView(Ui.button(this, "+  " + getString(R.string.new_tab), false, 16f) {
                hideTabsPanel(); newTab(null)
            }, LinearLayout.LayoutParams(dp(200f), -1).apply { marginStart = dp(12f) })
        }
        tabsPanel = panel
        root.addView(panel, root.indexOfChild(cursor), FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(96f) })
        if (!mouseMode) panel.post { (panel.getChildAt(here.coerceAtLeast(0)) as? ViewGroup)?.getChildAt(0)?.requestFocus() }
    }

    private fun saveSession() {
        val here = curTab()
        val urls = ArrayList<String>()
        var cur = 0
        tabs.forEachIndexed { i, t ->
            val u = if (i == here) pageUrl else tabUrl(t)
            if (u.startsWith("http") && !u.startsWith(START_BASE)) {
                if (i == here) cur = urls.size
                urls.add(u)
            }
        }
        store.session = org.json.JSONObject().put("c", cur).put("u", org.json.JSONArray(urls)).toString()
    }

    private fun restoreSession(): Boolean {
        if (!store.restore) return false
        return try {
            val o = org.json.JSONObject(store.session)
            val a = o.getJSONArray("u")
            if (a.length() == 0) return false
            val cur = o.optInt("c", 0).coerceIn(0, a.length() - 1)
            for (i in 0 until minOf(a.length(), MAX_TABS)) {
                val u = a.getString(i)
                if (i == 0) tabs[0].pending = u else tabs.add(Tab(newWebView()).also { it.pending = u })
            }
            if (cur == 0) loadPending(tabs[0]) else switchTo(cur.coerceAtMost(tabs.size - 1))
            true
        } catch (e: Exception) { false }
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun startHtml(): String {
        val tiles = store.bookmarks().take(11).joinToString("") { (t, u) ->
            val l = (t.trim().firstOrNull() ?: '•').uppercaseChar()
            "<a class=t href=\"${esc(u)}\"><i>$l</i>${esc(t.take(22))}</a>"
        }
        val offer = if (launcherInstalled()) "" else
            "<a class=\"t add\" href=\"tvb://launcher\"><i>⌂</i>${getString(R.string.install_launcher)}</a>"
        val watch = store.watch().take(6)
        val cont = if (watch.isEmpty()) "" else
            "<h2>${getString(R.string.continue_watching)}</h2><div class=\"g\">" + watch.joinToString("") { w ->
                val pct = if (w.dur > 0) (w.pos * 100 / w.dur).coerceIn(0, 100) else 0
                "<a class=\"t w\" href=\"${esc(w.url)}\"><i>▶</i>${esc(w.title.ifBlank { w.url }.take(40))}<b><u style=\"width:$pct%\"></u></b></a>"
            } + "</div>"
        return """<!doctype html><html lang="${getString(R.string.lang_code)}"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><style>
body{margin:0;min-height:100vh;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:4vw;background:#0E1116;color:#F2F4F8;font-family:sans-serif}
h1{margin:0;font-size:3.2vw}
form{width:50vw}
input{width:100%;box-sizing:border-box;height:5vw;border-radius:2.5vw;border:.15vw solid #262C36;background:#171B22;color:#F2F4F8;padding:0 2.2vw;font-size:1.8vw}
input:focus{outline:.25vw solid #6EA8FF}
.g{display:flex;flex-wrap:wrap;gap:1.6vw;justify-content:center;max-width:80vw}
.t{text-align:center;width:14vw;height:12vw;box-sizing:border-box;border-radius:2vw;background:#171B22;border:.15vw solid #262C36;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:1.1vw;color:#F2F4F8;text-decoration:none;font-size:1.6vw;font-weight:600}
.t:focus{outline:.3vw solid #6EA8FF;background:#222833}
.t i{width:5.4vw;height:5.4vw;border-radius:50%;background:#243049;color:#6EA8FF;display:flex;align-items:center;justify-content:center;font-style:normal;font-size:2.4vw;font-weight:700}
.t b{display:block;width:80%;height:.5vw;background:#262C36;border-radius:.3vw;overflow:hidden}.t b u{display:block;height:100%;background:#6EA8FF}
h2{margin:0;font-size:1.8vw;color:#9AA4B2;font-weight:600}.w{width:20vw;font-size:1.3vw;text-align:center}
.add{border-style:dashed;color:#9AA4B2}.add i{background:transparent;border:.15vw dashed #3A4352;color:#9AA4B2}
</style></head><body><h1>${getString(R.string.start_title)}</h1>
<form action="https://www.google.com/search" method="get"><input name="q" placeholder="${getString(R.string.search_hint)}" autocomplete="off"></form>
$cont<div class="g">$tiles<a class="t add" href="tvb://add"><i>+</i>${getString(R.string.add)}</a>$offer</div></body></html>"""
    }

    private fun open(url: String) {
        if (url == HOME) {
            urlBox.setText("")
            web.loadDataWithBaseURL(START_BASE, startHtml(), "text/html", "utf-8", null)
        } else {
            go(url)
        }
    }

    private fun normUrl(input: String): String {
        val s = input.trim()
        return when {
            s.startsWith("http://") || s.startsWith("https://") || s.startsWith("file:") -> s
            s.contains(" ") || !s.contains(".") -> "https://www.google.com/search?q=" + Uri.encode(s)
            else -> "https://$s"
        }
    }

    private fun go(input: String) {
        if (input.isBlank()) return
        web.loadUrl(normUrl(input))
        web.requestFocus()
    }

    private fun injectBlock(v: WebView) {
        if (store.isAllowed(pageHost)) return
        if (store.blockMode >= 1) v.evaluateJavascript(Js.POPUPS, null)
        if (store.blockMode >= 2) v.evaluateJavascript(Js.COSMETIC, null)
    }

    private fun applyUaTo(w: WebView) {
        w.settings.apply {
            userAgentString = UAS[uaMode]
            useWideViewPort = uaMode == 0
            loadWithOverviewMode = uaMode == 0
        }
    }

    private fun applyUa(reload: Boolean) {
        tabs.forEach { applyUaTo(it.web) }
        uaBtn.setImageResource(listOf(R.drawable.ic_desktop, R.drawable.ic_tablet, R.drawable.ic_mobile)[uaMode])
        if (reload) web.reload()
    }

    private fun applyMode() {
        cursor.visibility = if (mouseMode && customView == null) View.VISIBLE else View.GONE
        modeBtn.setImageResource(if (mouseMode) R.drawable.ic_mouse else R.drawable.ic_dpad)
        store.mouse = mouseMode
        applyPrefs()
        if (overlay == null && dialog == null) web.requestFocus()
    }

    private fun applyPrefs() {
        cursor.style(store.cursorSize, CURSOR_COLORS[store.cursorColor.coerceIn(0, CURSOR_COLORS.size - 1)])
        tabs.forEach { it.web.settings.textZoom = store.zoom }
        val dm = resources.displayMetrics
        val ox = (dm.widthPixels * store.overscan10 / 1000f).toInt()
        val oy = (dm.heightPixels * store.overscan10 / 1000f).toInt()
        root.setPadding(ox, oy, ox, oy)
        val lp = content.layoutParams as FrameLayout.LayoutParams
        lp.topMargin = if (autoHide()) 0 else tbBottom().toInt()
        content.layoutParams = lp
        if (!autoHide()) toolbar.visibility = View.VISIBLE
        scheduleHide()
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hideBar)
        if (autoHide()) handler.postDelayed(hideBar, 5000)
    }

    private fun showBar(focus: Boolean) {
        if (customView != null) return
        toolbar.visibility = View.VISIBLE
        scheduleHide()
        if (focus) toolbar.post { toolbar.getChildAt(0).requestFocus() }
    }

    // ------------------------------------------------------------ downloads and files
    private fun downloadDir(): File {
        val d = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(filesDir, "Download")
        d.mkdirs()
        return d
    }

    /** One reusable toast, so progress updates do not pile up. */
    private fun progress(m: String) {
        runOnUiThread {
            progToast?.cancel()
            progToast = Toast.makeText(this, m, Toast.LENGTH_SHORT).also { it.show() }
        }
    }

    private fun startDownload(url: String, ua: String?, cd: String?, mime: String?) {
        if (!url.startsWith("http")) { toast(getString(R.string.dl_unsupported)); return }
        val name = File(URLUtil.guessFileName(url, cd, mime)).name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "download" }
        toast(getString(R.string.dl_started, name))
        io.execute {
            var part: File? = null
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.setRequestProperty("User-Agent", ua ?: UAS[0])
                CookieManager.getInstance().getCookie(url)?.let { c.setRequestProperty("Cookie", it) }
                c.instanceFollowRedirects = true
                c.connectTimeout = 15000
                c.readTimeout = 30000
                var f = File(downloadDir(), name)
                var i = 1
                while (f.exists()) { f = File(downloadDir(), "($i) $name"); i++ }
                val tmp = File(f.path + ".part").also { part = it }
                val total = c.contentLengthLong
                var done = 0L
                var shown = -1
                c.inputStream.use { inp ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (total > 0) {
                                val p = (done * 100 / total).toInt()
                                if (p / 10 != shown / 10) { shown = p; progress(getString(R.string.dl_progress, name, p)) }
                            }
                        }
                    }
                }
                c.disconnect()
                if (!tmp.renameTo(f)) throw java.io.IOException("rename")
                val fn = f.name
                runOnUiThread { toast(getString(R.string.dl_done, fn)) }
            } catch (e: Exception) {
                part?.delete()
                runOnUiThread { toast(getString(R.string.dl_failed)) }
            }
        }
    }

    private fun showFiles() {
        showOverlay(FilesUi.build(this, downloadDir(), { f -> openFile(f) }, { pickFile() }, { closeOverlay() }))
    }

    private fun openFile(f: File) {
        val ext = f.extension.lowercase()
        val ok = ext in listOf("html", "htm", "txt", "jpg", "jpeg", "png", "gif", "webp", "svg",
            "mp4", "webm", "m4v", "mov", "mkv", "mp3", "m4a", "ogg", "wav")
        if (!ok) { toast(getString(R.string.file_unsupported, ext)); return }
        closeOverlay()
        web.loadUrl(Uri.fromFile(f).toString())
        web.requestFocus()
    }

    private fun pickFile() {
        try {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            startActivityForResult(i, PICK_FILE)
        } catch (e: Exception) {
            toast(getString(R.string.pick_unavailable))
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == PICK_FILE && res == RESULT_OK) {
            val u = data?.data ?: return
            closeOverlay()
            web.loadUrl(u.toString())
            web.requestFocus()
        }
    }

    // ------------------------------------------------------------ video prompt / fullscreen
    private fun fmtTime(sec: Int): String {
        val h = sec / 3600
        val mi = sec % 3600 / 60
        val s = sec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, mi, s) else "%d:%02d".format(mi, s)
    }

    private fun showPrompt(show: Boolean) {
        handler.removeCallbacks(hidePrompt)
        if (show) {
            if (dismissedUrl != null && dismissedUrl == web.url) return
            if (customView != null || overlay != null || pseudoFull) return
            val pr = pendingResume
            if (pr != null) {
                resumeText.text = getString(R.string.resume_from, fmtTime(pr.pos))
                promptBox.visibility = View.GONE
                promptVisible = false
                resumeBox.visibility = View.VISIBLE
                resumeVisible = true
            } else {
                resumeBox.visibility = View.GONE
                resumeVisible = false
                promptBox.visibility = View.VISIBLE
                promptVisible = true
            }
            handler.postDelayed(hidePrompt, 20000)
        } else {
            promptBox.visibility = View.GONE
            promptVisible = false
            resumeBox.visibility = View.GONE
            resumeVisible = false
        }
    }

    private fun doResume() {
        val pr = pendingResume ?: return
        pendingResume = null
        web.evaluateJavascript("window.__tvbSeek&&window.__tvbSeek(${pr.pos})", null)
        showPrompt(false)
        handler.postDelayed({ showPrompt(true) }, 900)
        web.requestFocus()
    }

    private fun dismissResume() {
        pendingResume = null
        showPrompt(false)
        handler.postDelayed({ showPrompt(true) }, 300)
        web.requestFocus()
    }

    private fun dismissPrompt() {
        dismissedUrl = web.url
        showPrompt(false)
        web.requestFocus()
    }

    private fun touchAt(x: Float, y: Float, after: (() -> Unit)? = null) {
        val t = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0)
        web.dispatchTouchEvent(down)
        down.recycle()
        web.postDelayed({
            val up = MotionEvent.obtain(t, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0)
            web.dispatchTouchEvent(up)
            up.recycle()
            if (after != null) web.postDelayed({ after() }, 120)
        }, 60)
    }

    private fun goFullscreen() {
        showPrompt(false)
        if (customView != null) { chrome?.onHideCustomView(); return }
        if (pseudoFull) { web.evaluateJavascript("window.__tvbExit&&window.__tvbExit()", null); return }
        // a real touch gives the page the "user gesture" browsers require for fullscreen
        touchAt(2f, 2f) { web.evaluateJavascript("window.__tvbFull&&window.__tvbFull()", null) }
    }

    private fun togglePlay() { web.evaluateJavascript(Js.TOGGLE, null) }
    private fun seek(sec: Int) { web.evaluateJavascript(Js.SEEK.replace("__D__", sec.toString()), null) }

    // ------------------------------------------------------------ mouse cursor
    private fun updateCursor() { cursor.cx = curX; cursor.cy = curY; cursor.invalidate() }

    private fun hover() {
        val t = SystemClock.uptimeMillis()
        val ev = MotionEvent.obtain(t, t, MotionEvent.ACTION_HOVER_MOVE, (curX - (content.left - cursor.left)), (curY - (content.top - cursor.top)), 0)
        ev.source = InputDevice.SOURCE_MOUSE
        web.dispatchGenericMotionEvent(ev)
        ev.recycle()
    }

    private fun moveBy(dx: Float, dy: Float, toolbarOnTop: Boolean) {
        val w = cursor.width.toFloat()
        val h = cursor.height.toFloat()
        val edge = 2f * resources.displayMetrics.density
        val sv = overlayScroll
        val amt = (abs(dy) * 1.5f).toInt()
        if (dy > 0 && curY >= h - 1 - edge) { if (sv != null) sv.scrollBy(0, amt) else web.scrollBy(0, amt) }
        if (dy < 0 && curY <= edge) {
            val sy = if (sv != null) sv.scrollY else web.scrollY
            if (sy > 0) { if (sv != null) sv.scrollBy(0, -amt) else web.scrollBy(0, -amt) }
            else if (overlay == null) {
                if (toolbarOnTop) { showBar(true); return }
                else if (autoHide()) showBar(false)
            }
        }
        curX = (curX + dx).coerceIn(0f, w - 1)
        curY = (curY + dy).coerceIn(0f, h - 1)
        updateCursor()
        hover()
        if (autoHide() && overlay == null && dy > 0 && toolbar.visibility == View.VISIBLE) hideBar.run()
    }

    private fun hit(v: View, x: Float, y: Float): Boolean {
        val rl = IntArray(2)
        cursor.getLocationOnScreen(rl)
        val l = IntArray(2)
        v.getLocationOnScreen(l)
        val sx = rl[0] + x
        val sy = rl[1] + y
        return sx >= l[0] && sx <= l[0] + v.width && sy >= l[1] && sy <= l[1] + v.height
    }

    private fun promptButtonAt(x: Float, y: Float): Button? {
        val box = if (resumeVisible) resumeBox else if (promptVisible) promptBox else return null
        for (i in 0 until box.childCount) {
            val v = box.getChildAt(i)
            if (v is Button && hit(v, x, y)) return v
        }
        return null
    }

    private fun toolbarViewAt(x: Float, y: Float): View? {
        if (toolbar.visibility != View.VISIBLE) return null
        for (i in 0 until toolbar.childCount) {
            val v = toolbar.getChildAt(i)
            if (hit(v, x, y)) return v
        }
        return null
    }

    private fun touchOn(v: View, x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0)
        v.dispatchTouchEvent(down)
        down.recycle()
        v.postDelayed({
            val up = MotionEvent.obtain(t, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0)
            v.dispatchTouchEvent(up)
            up.recycle()
        }, 60)
    }

    private fun click() {
        val ov = overlay
        if (ov != null) { touchOn(ov, curX, curY); return }
        val tp = tabsPanel
        if (tp != null) {
            val cv = clickableAt(tp, curX, curY)
            if (cv != null) { cv.performClick(); return }
            val onTabsBtn = toolbarViewAt(curX, curY) === tabsBtn
            hideTabsPanel()
            if (onTabsBtn) return
        }
        val b = promptButtonAt(curX, curY)
        if (b != null) { b.performClick(); return }
        val tv = toolbarViewAt(curX, curY)
        if (tv != null) {
            if (tv is EditText) { showBar(false); tv.requestFocus() } else tv.performClick()
            return
        }
        if (autoHide() && toolbar.visibility == View.VISIBLE) hideBar.run()
        touchAt((curX - (content.left - cursor.left)), (curY - (content.top - cursor.top)))
    }

    private fun focusDir(code: Int): Int? = when (code) {
        KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
        KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT
        else -> null
    }

    /** Sends a key as if it came from the TV remote. Arrow keys also move the focus, which the system
     *  normally does only for real key presses. */
    private fun pressKey(code: Int) {
        val t = SystemClock.uptimeMillis()
        val down = KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0)
        val up = KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0)
        val handled = dispatchKeyEvent(down)
        dispatchKeyEvent(up)
        val dir = focusDir(code)
        if (!handled && dir != null) {
            val f = currentFocus
            if (f != null) {
                val n = f.focusSearch(dir)
                if (n != null) n.requestFocus(dir)
            } else {
                (overlay ?: web).requestFocus()
            }
        }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) scheduleHide()
        val k = e.keyCode
        if (k == KeyEvent.KEYCODE_MENU && e.action == KeyEvent.ACTION_DOWN && overlay == null) { showBar(true); return true }
        when (k) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) togglePlay()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (e.action == KeyEvent.ACTION_DOWN) seek(if (k == KeyEvent.KEYCODE_MEDIA_REWIND) -10 else 10)
                return true
            }
        }
        if (customView != null) {
            val media = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER ||
                k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || k == KeyEvent.KEYCODE_MEDIA_PLAY || k == KeyEvent.KEYCODE_MEDIA_PAUSE
            if (media || k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (e.action == KeyEvent.ACTION_DOWN) {
                    if (media) { if (e.repeatCount == 0) togglePlay() }
                    else seek(if (k == KeyEvent.KEYCODE_DPAD_LEFT) -10 else 10)
                }
                return true
            }
            return super.dispatchKeyEvent(e)
        }
        if (mouseMode && toolbar.hasFocus() && k == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (e.action == KeyEvent.ACTION_DOWN) { web.requestFocus(); hideBar.run() }
            return true
        }
        if (!mouseMode || toolbar.hasFocus() || promptBox.hasFocus() || resumeBox.hasFocus()) return super.dispatchKeyEvent(e)
        val d = resources.displayMetrics.density
        when (k) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (e.action == KeyEvent.ACTION_DOWN) {
                    val step = (4f + store.speed * 1.5f + min(e.repeatCount, 25) * (0.5f + store.accel * 0.25f)) * d
                    var dx = 0f
                    var dy = 0f
                    when (k) {
                        KeyEvent.KEYCODE_DPAD_UP -> dy = -step
                        KeyEvent.KEYCODE_DPAD_DOWN -> dy = step
                        KeyEvent.KEYCODE_DPAD_LEFT -> dx = -step
                        else -> dx = step
                    }
                    moveBy(dx, dy, true)
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (e.action == KeyEvent.ACTION_DOWN && e.isLongPress) {
                    longPressed = true
                    if (overlay == null) showBar(true)
                } else if (e.action == KeyEvent.ACTION_UP) {
                    if (!longPressed) click()
                    longPressed = false
                }
                return true
            }
        }
        return super.dispatchKeyEvent(e)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            overlay != null -> closeOverlay()
            tabsPanel != null -> hideTabsPanel()
            customView != null -> chrome?.onHideCustomView()
            mouseMode && toolbar.hasFocus() -> { web.requestFocus(); hideBar.run() }
            pseudoFull -> web.evaluateJavascript("window.__tvbExit&&window.__tvbExit()", null)
            web.canGoBack() -> web.goBack()
            tabs.size > 1 -> closeTab(curTab())
            else -> super.onBackPressed()
        }
    }

    // ------------------------------------------------------------ phone remote
    private fun localIp(): String? {
        try {
            for (ni in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp || ni.isLoopback) continue
                for (a in Collections.list(ni.inetAddresses)) {
                    if (a is Inet4Address && !a.isLoopbackAddress && a.isSiteLocalAddress) return a.hostAddress
                }
            }
        } catch (_: Exception) {}
        return null
    }

    private fun ensureServer(): RemoteServer {
        val s = server ?: RemoteServer(
            { msg -> runOnUiThread { onRemote(msg) } },
            { n -> runOnUiThread { connectStatus?.let { it.text = if (n > 0) getString(R.string.phone_connected_dot) else getString(R.string.waiting_phone) } } },
            { RemotePage.render(this) }
        )
        server = s
        return s
    }

    private fun showConnect() {
        val srv = ensureServer()
        val ok = srv.start()
        val ip = localIp()
        val url = if (ok && ip != null) "http://$ip:${srv.port}/?k=${srv.token}" else null
        val (view, status) = ConnectUi.build(this, url, { closeOverlay() }, {
            srv.stop(); server = null; closeOverlay(); toast(getString(R.string.phone_disconnected))
        })
        connectStatus = status
        showOverlay(view)
    }

    private fun focusOwner(): View? = dialog?.currentFocus ?: currentFocus

    private fun keyTo(v: View, code: Int) {
        val t = SystemClock.uptimeMillis()
        v.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        v.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
    }

    private fun typeText(t: String) {
        val f = focusOwner()
        if (f is EditText) {
            val s = f.selectionStart.coerceAtLeast(0)
            val e = f.selectionEnd.coerceAtLeast(0)
            f.text.replace(min(s, e), maxOf(s, e), t)
            return
        }
        web.evaluateJavascript(Js.TYPE.replace("__T__", JSONObject.quote(t)), null)
    }

    private fun plainMouse() = mouseMode && customView == null && overlay == null && dialog == null

    private fun onRemote(m: String) {
        val p = m.split(" ", limit = 3)
        try {
            when (p[0]) {
                "m" -> {
                    val dx = p[1].toFloat()
                    val dy = p[2].toFloat()
                    if (!mouseMode || customView != null) return
                    val mag = hypot(dx, dy)
                    val boost = 1f + store.accel / 10f * min(mag / 20f, 2f)
                    val f = 0.6f * store.speed * boost
                    moveBy(dx * f, dy * f, false)
                }
                "c" -> if (mouseMode && customView == null) click() else pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
                "s" -> { val sd = (p[1].toFloat() * store.scrollSpeed * 0.5f).toInt(); val sv = overlayScroll; if (sv != null) sv.scrollBy(0, sd) else web.scrollBy(0, sd) }
                "d" -> pressKey(
                    when (p[1]) {
                        "l" -> KeyEvent.KEYCODE_DPAD_LEFT
                        "r" -> KeyEvent.KEYCODE_DPAD_RIGHT
                        "up" -> KeyEvent.KEYCODE_DPAD_UP
                        else -> KeyEvent.KEYCODE_DPAD_DOWN
                    }
                )
                "k" -> when (p[1]) {
                    "back" -> onBackPressed()
                    "reload" -> web.reload()
                    "full" -> goFullscreen()
                    "ok" -> if (mouseMode && customView == null) click() else pressKey(KeyEvent.KEYCODE_DPAD_CENTER)
                }
                "a" -> when (p[1]) {
                    "back" -> onBackPressed()
                    "fwd" -> if (web.canGoForward()) web.goForward()
                    "reload" -> web.reload()
                    "home" -> open(HOME)
                    "bm" -> showBookmarks()
                    "hist" -> showHistory()
                    "url" -> { showBar(false); urlBox.requestFocus() }
                    "set" -> showSettings()
                    "files" -> showFiles()
                    "ua" -> { uaMode = (uaMode + 1) % 3; store.ua = uaMode; applyUa(true) }
                    "full" -> goFullscreen()
                }
                "v" -> volume(p[1])
                "media" -> { mediaOn = p[1] == "1" }
                "p" -> when (p[1]) {
                    "toggle" -> togglePlay()
                    "seek" -> seek(p[2].toInt())
                    "seekto" -> web.evaluateJavascript(Js.SEEKTO.replace("__F__", p[2].toFloat().toString()), null)
                    "rate" -> web.evaluateJavascript(Js.RATE.replace("__D__", p[2].toInt().toString()), null)
                    "full" -> goFullscreen()
                }
                "t" -> typeText(m.substring(2))
                "b" -> keyTo(focusOwner() ?: web, KeyEvent.KEYCODE_DEL)
                "e" -> keyTo(focusOwner() ?: web, KeyEvent.KEYCODE_ENTER)
                "mode" -> { mouseMode = p[1] == "0"; applyMode() }
            }
        } catch (_: Exception) {}
    }

    // ------------------------------------------------------------ overlays and dialogs
    private fun blockFocus(b: Boolean) {
        val m = if (b) ViewGroup.FOCUS_BLOCK_DESCENDANTS else ViewGroup.FOCUS_BEFORE_DESCENDANTS
        content.descendantFocusability = m
        toolbar.descendantFocusability = m
    }

    private fun findScroll(v: View): ScrollView? {
        if (v is ScrollView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) { val r = findScroll(v.getChildAt(i)); if (r != null) return r }
        return null
    }

    private fun showOverlay(v: View) {
        hideTabsPanel()
        overlay?.let { root.removeView(it) }
        overlay = v
        root.addView(v, FrameLayout.LayoutParams(-1, -1))
        blockFocus(true)
        overlayScroll = findScroll(v)
        cursor.bringToFront()
        showPrompt(false)
        v.requestFocus()
    }

    private fun closeOverlay() {
        overlay?.let { root.removeView(it) }
        overlay = null
        overlayScroll = null
        showGuide(false)
        connectStatus = null
        blockFocus(false)
        applyMode()
    }

    private fun track(d: AlertDialog) {
        dialog = d
        d.setOnDismissListener { if (dialog === d) dialog = null }
        d.show()
    }

    private fun showSettings() {
        val a = SettingsUi.Actions(
            onMode = { mouseMode = store.mouse; applyMode() },
            onUa = { uaMode = store.ua; applyUa(true) },
            onPrefs = { applyPrefs() },
            openSync = { showSync() },
            clearHistory = { store.clearHistory(); toast(getString(R.string.history_cleared)) },
            clearCookies = { CookieManager.getInstance().removeAllCookies(null); web.clearCache(true); toast(getString(R.string.cookies_cleared)) },
            onUpdate = { checkUpdate() },
            onLauncher = { installLauncher() },
            launcherInstalled = launcherInstalled(),
            onGuide = { showGuide(it) },
            host = { pageHost },
            onClearWatch = { store.clearWatch(); toast(getString(R.string.watch_cleared)) },
            onFilters = { updateFilters() },
            onLang = { recreate() }
        )
        showOverlay(SettingsUi.build(this, store, a) { closeOverlay() })
    }

    private fun onSettingsSynced() {
        mouseMode = store.mouse
        uaMode = store.ua
        applyUa(false)
        applyMode()
        if (store.lang != startLang) recreate()
    }

    private fun showSync() {
        showOverlay(SyncUi.build(this, store, { onSettingsSynced() }) { closeOverlay() })
    }

    private fun showAddSite() {
        showOverlay(AddSiteUi.build(this, { n, u -> addSite(n, u) }) { closeOverlay() })
    }

    private fun addSite(name: String, address: String) {
        if (address.isBlank()) { toast(getString(R.string.address_empty)); return }
        val url = normUrl(address)
        val title = name.ifBlank { Uri.parse(url).host?.removePrefix("www.") ?: url }
        store.addBookmark(title, url)
        toast(getString(R.string.added_named, title))
        closeOverlay()
        if (startShown) open(HOME)
    }

    private fun showBookmarks() {
        showOverlay(ListUi.build(this, getString(R.string.bookmarks), store.bookmarks(),
            { u -> closeOverlay(); go(u) },
            { u -> store.removeBookmark(u); showBookmarks(); if (startShown) open(HOME) },
            listOf(
                getString(R.string.add_this_page) to {
                    val u = web.url
                    if (u != null && !u.startsWith(START_BASE)) {
                        store.addBookmark(web.title ?: u, u); toast(getString(R.string.bookmark_added)); showBookmarks()
                    }
                },
                getString(R.string.new_site) to { showAddSite() }
            )) { closeOverlay() })
    }

    private fun showHistory() {
        showOverlay(ListUi.build(this, getString(R.string.history), store.history(),
            { u -> closeOverlay(); go(u) }, null,
            listOf(getString(R.string.clear) to { store.clearHistory(); showHistory() })) { closeOverlay() })
    }

    // ------------------------------------------------------------ volume and updates
    private fun updateFilters() {
        toast(getString(R.string.checking))
        Thread {
            val n = AdBlock.update(this)
            runOnUiThread { toast(if (n >= 0) getString(R.string.filters_updated, n) else getString(R.string.filters_failed)) }
        }.start()
    }

    private fun volume(a: String) {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        try {
            if (am.isVolumeFixed) { toast(getString(R.string.volume_fixed)); return }
            val st = AudioManager.STREAM_MUSIC
            val before = am.getStreamVolume(st)
            when (a) {
                "up" -> am.adjustStreamVolume(st, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                "dn" -> am.adjustStreamVolume(st, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                else -> if (Build.VERSION.SDK_INT >= 23) {
                    am.adjustStreamVolume(st, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
                }
            }
            if (a == "mute") return
            val atLimit = (a == "up" && before >= am.getStreamMaxVolume(st)) || (a == "dn" && before <= 0)
            if (!atLimit && am.getStreamVolume(st) == before) {
                // some devices (e.g. Fire TV) ignore stream changes: try the media volume key instead
                val key = if (a == "up") KeyEvent.KEYCODE_VOLUME_UP else KeyEvent.KEYCODE_VOLUME_DOWN
                try {
                    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
                } catch (_: Exception) {}
                handler.postDelayed({
                    if (am.getStreamVolume(st) == before) toast(getString(R.string.volume_fixed))
                }, 400)
            }
        } catch (_: Exception) {}
    }

    private fun launcherInstalled(): Boolean = try {
        packageManager.getPackageInfo(LAUNCHER_PKG, 0); true
    } catch (e: Exception) { false }

    /** Offers the companion app: downloads the latest AVMA Launcher, checks name and signing key, hands it to the installer. */
    private fun installLauncher() {
        if (launcherInstalled()) { toast(getString(R.string.launcher_installed)); return }
        if (!busy.compareAndSet(false, true)) return
        toast(getString(R.string.checking))
        io.execute {
            try {
                val rel = Updater.latest(LAUNCHER_REPO)
                if (rel == null) { runOnUiThread { toast(getString(R.string.update_no_apk)) }; return@execute }
                val f = File(downloadDir(), "launcher.apk")
                val ok = Updater.download(rel, f) { p -> progress(getString(R.string.dl_progress, rel.tag, p)) }
                if (!ok || !Updater.trustedCompanion(this, f, LAUNCHER_PKG, LAUNCHER_CERT)) {
                    f.delete()
                    runOnUiThread { toast(getString(R.string.update_untrusted)) }
                    return@execute
                }
                runOnUiThread { installApk(f) }
            } catch (e: Updater.HttpError) {
                runOnUiThread { toast(getString(R.string.update_not_found, e.code)) }
            } catch (e: Exception) {
                runOnUiThread { toast(getString(R.string.update_failed)) }
            } finally {
                busy.set(false)
            }
        }
    }

    private fun checkUpdate() {
        val repo = BuildConfig.UPDATE_REPO
        if (repo.isBlank()) { toast(getString(R.string.update_url_missing)); return }
        if (!busy.compareAndSet(false, true)) return
        toast(getString(R.string.checking))
        io.execute {
            try {
                val rel = Updater.latest(repo)
                if (rel == null) { runOnUiThread { toast(getString(R.string.update_no_apk)) }; return@execute }
                if (!Updater.isNewer(rel.tag, BuildConfig.VERSION_NAME)) {
                    runOnUiThread { toast(getString(R.string.up_to_date)) }
                    return@execute
                }
                progress(getString(R.string.update_found, rel.tag.removePrefix("v")))
                val f = File(downloadDir(), "update.apk")
                val ok = Updater.download(rel, f) { p -> progress(getString(R.string.dl_progress, rel.tag, p)) }
                if (!ok || !Updater.trusted(this, f)) {
                    f.delete()
                    runOnUiThread { toast(getString(R.string.update_untrusted)) }
                    return@execute
                }
                runOnUiThread { installApk(f) }
            } catch (e: Updater.HttpError) {
                runOnUiThread { toast(getString(R.string.update_not_found, e.code)) }
            } catch (e: Exception) {
                runOnUiThread { toast(getString(R.string.update_failed)) }
            } finally {
                busy.set(false)
            }
        }
    }

    private fun installApk(f: File) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
                toast(getString(R.string.allow_unknown))
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                return
            }
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
            val i = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
        } catch (e: Exception) {
            toast(getString(R.string.install_failed))
        }
    }

    override fun onPause() {
        super.onPause()
        web.onPause()
        saveSession()
    }
    override fun onResume() { super.onResume(); web.onResume() }
    override fun onDestroy() {
        server?.stop()
        handler.removeCallbacksAndMessages(null)
        io.shutdownNow()
        tabs.forEach { try { it.web.destroy() } catch (_: Exception) {} }
        super.onDestroy()
    }
}
