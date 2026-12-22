package dev.corebuilds.line

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private val pairServer = PairServer()
    private var pairPermissionRequestPending = false
    val importer by lazy { Importer(filesDir) }

    private companion object {
        const val REQUEST_LOCAL_NETWORK = 37
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hideSystemUi()
        noteGameLink(intent)

        webView = WebView(this).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            isFocusable = true
            isFocusableInTouchMode = true
            webViewClient = LineWebClient(this@MainActivity)
            webChromeClient = WebChromeClient()
        }
        configure(webView.settings)
        webView.addJavascriptInterface(LineBridge(this), "CoreLineNative")
        setContentView(webView)
        webView.requestFocus()
        setKeepAwake(true)

        val tv = isTelevision()
        val query = buildString {
            append("native=1")
            if (tv) append("&tv=1")
        }
        webView.loadUrl("https://${LineWebClient.HOST}/index.html?$query")

        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) { handleBack() }
        }
    }

    fun startPair(): String = synchronized(pairServer) {
        if (android.os.Build.VERSION.SDK_INT >= 37 &&
            checkSelfPermission(android.Manifest.permission.ACCESS_LOCAL_NETWORK) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            synchronized(this) {
                if (!pairPermissionRequestPending) {
                    pairPermissionRequestPending = true
                    runOnUiThread {
                        requestPermissions(
                            arrayOf(android.Manifest.permission.ACCESS_LOCAL_NETWORK),
                            REQUEST_LOCAL_NETWORK,
                        )
                    }
                }
            }
            return@synchronized JSONObject()
                .put("ok", false)
                .put("error", "Allow local network access, then select Add from phone again.")
                .toString()
        }
        try {
            pairServer.start().toString()
        } catch (err: Exception) {
            JSONObject()
                .put("ok", false)
                .put("error", err.message ?: "could not start pair server")
                .toString()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_LOCAL_NETWORK) {
            synchronized(this) { pairPermissionRequestPending = false }
        }
    }

    fun stopPair() {
        synchronized(pairServer) { pairServer.stop() }
    }

    /** A game link (coreline://game, from the launcher's Home feed) waiting for the page; taken once. */
    @Volatile private var pendingGame: String? = null

    private fun noteGameLink(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "coreline" && data.host == "game") pendingGame = data.toString().take(1000)
    }

    /** Already running (singleTask): the page opens the game now; at start it asks for the link itself. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        noteGameLink(intent)
        if (pendingGame != null && ::webView.isInitialized) {
            webView.evaluateJavascript("globalThis.coreLineOpenGame && globalThis.coreLineOpenGame()", null)
        }
    }

    fun takePendingGame(): String {
        val link = pendingGame ?: return ""
        pendingGame = null
        return link
    }

    fun takeInbox(): String {
        val feed = synchronized(pairServer) { pairServer.takeInbox() } ?: return ""
        return JSONObject()
            .put("url", feed.url)
            .put("label", feed.label)
            .toString()
    }

    fun setKeepAwake(on: Boolean) {
        runOnUiThread {
            if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    /**
     * Enumerate installed, launchable apps for the "Watch apps" picker.
     * Returns a JSON array [{pkg, label}] (LEANBACK_LAUNCHER first so TV apps
     * sort naturally; deduped; self excluded). Needs the <queries> MAIN/
     * LAUNCHER + LEANBACK_LAUNCHER block in the manifest on Android 11+.
     */
    @Suppress("DEPRECATION")
    fun listLaunchableApps(): String {
        return try {
            val pm = packageManager
            val seen = LinkedHashMap<String, String>()
            val intents = listOf(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER),
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            )
            for (intent in intents) {
                val resolved = pm.queryIntentActivities(intent, 0)
                for (ri in resolved) {
                    val pkg = ri.activityInfo?.packageName ?: continue
                    if (pkg == packageName) continue
                    val label = ri.loadLabel(pm)?.toString()?.take(48) ?: pkg
                    seen.putIfAbsent(pkg, label)
                }
            }
            val arr = JSONArray()
            for ((pkg, label) in seen) {
                arr.put(JSONObject().put("pkg", pkg).put("label", label))
            }
            arr.toString()
        } catch (err: Exception) {
            "[]"
        }
    }

    /** Launch an installed app by package id (Leanback launch intent first). */
    fun openApp(packageName: String): Boolean {
        return try {
            var intent = packageManager.getLeanbackLaunchIntentForPackage(packageName)
                ?: packageManager.getLaunchIntentForPackage(packageName)
            if (intent == null) return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            startActivity(intent)
            true
        } catch (err: Exception) {
            false
        }
    }

    /**
     * Hand a playlist stream URL to an external player (TiviMate, VLC, …).
     * Core Line never plays video itself — this is a pure handoff. Tries the
     * HLS mime first for better player targeting, then a generic video type.
     */
    fun openStream(url: String): Boolean {
        if (url.isBlank()) return false
        val path = url.substringBefore('?').lowercase()
        val mimes = if (path.endsWith(".m3u8") || path.endsWith(".m3u")) {
            listOf("application/vnd.apple.mpegurl", "video/*")
        } else {
            listOf("video/*", "application/vnd.apple.mpegurl")
        }
        for (mime in mimes) {
            try {
                val intent = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(Uri.parse(url), mime)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
                return true
            } catch (err: Exception) {
                // no activity for this mime — try the next
            }
        }
        return false
    }

    /** Current app version ("1.2.0") for the in-app Updates panel. */
    fun getVersion(): String = dev.corebuilds.line.BuildConfig.VERSION_NAME

    fun getVersionCode(): Int = dev.corebuilds.line.BuildConfig.VERSION_CODE

    /** Download + hand off a newer APK to the system installer (async). */
    fun installUpdate(url: String): Boolean = UpdateManager.downloadAndInstall(this, url)

    fun installUpdateVerified(url: String, sha256: String, versionCode: Int): Boolean =
        UpdateManager.downloadAndInstall(this, url, versionCode, sha256)

    /** Open a URL in whatever app handles it (usually the browser). */
    fun openUrl(url: String): Boolean {
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            true
        } catch (err: Exception) {
            false
        }
    }

    /** True when the OS has granted "display over other apps". */
    fun canDrawOverlays(): Boolean = android.provider.Settings.canDrawOverlays(this)

    /** Is the floating ticker strip currently up? */
    fun overlayActive(): Boolean = OverlayService.tickerRunning

    /**
     * Overlay platform status for the JS bridge. Returns one of:
     * - "supported"       — overlay works (phone, tablet, or Android TV with permission)
     * - "unsupported"     — Fire TV blocks SYSTEM_ALERT_WINDOW at the OS level
     * - "needs_permission" — Android TV, but the user hasn't granted overlay permission yet
     */
    fun overlayPlatform(): String {
        if (isFireTv()) return "unsupported"
        if (!android.provider.Settings.canDrawOverlays(this)) {
            if (isTelevision()) return "needs_permission"
            return "needs_permission" // phone/tablet also needs permission
        }
        return "supported"
    }

    /** Open the system overlay-permission screen for this app. */
    fun openOverlaySettings(): Boolean {
        return try {
            val intent = Intent(
                android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            true
        } catch (err: Exception) {
            false
        }
    }

    /**
     * Start the floating ticker. Works on phone, tablet, and Android TV
     * where Display over other apps can be granted. Returns false on Fire TV,
     * which does not support overlay windows. Position comes from the
     * saved ticker setting ([OverlayPrefs], written by [setOverlayEdge]),
     * default bottom.
     *
     * This runs on the JavaBridge thread, not the UI thread, so it must not
     * touch [webView]. It used to read the edge with `evaluateJavascript`,
     * which Android refuses off the UI thread ("A WebView method was called
     * on thread 'JavaBridge'"): the call threw before the service was ever
     * started, and the ticker never came up.
     */
    fun startOverlay(): Boolean {
        if (isFireTv()) return false
        if (!android.provider.Settings.canDrawOverlays(this)) {
            openOverlaySettings()
            return false
        }
        // Android 13+: ask for notifications so the "tap to stop" control shows.
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
        }
        OverlayService.startTicker(this, OverlayPrefs(this).tickerPosition)
        return true
    }

    /**
     * Remember the ticker's edge and move it if it is up. The drawer calls
     * this before [startOverlay] and whenever the position changes, so the
     * native side never has to read the WebView's localStorage for it.
     */
    fun setOverlayEdge(edge: String) {
        val clean = if (edge == "top") "top" else "bottom"
        OverlayPrefs(this).tickerPosition = clean
        OverlayService.setEdge(clean)
    }

    /** Stop the floating ticker. The VPN dot, if it is on, keeps running. */
    fun stopOverlay(): Boolean {
        OverlayService.stopTicker(this)
        return true
    }

    // ---- Scoreboard bug ---------------------------------------------------

    /** Is the scoreboard bug on screen? */
    fun scoreBugActive(): Boolean = OverlayService.scoresRunning

    /**
     * Put the scoreboard bug at the top of the screen. Same gate as the ticker
     * and the dot: false on Fire TV, and false — after opening the system
     * "Display over other apps" screen — when the permission is missing. The
     * config comes from the drawer (`scoreBugConfig` in lib/scorebug.mjs).
     */
    fun startScoreBug(config: String): Boolean {
        if (isFireTv()) return false
        if (!android.provider.Settings.canDrawOverlays(this)) {
            openOverlaySettings()
            return false
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
        }
        OverlayService.startScores(this, ScoreBugConfig.fromJson(config) ?: ScoreBugConfig.DEFAULT)
        return true
    }

    /** Move or dim a running bug without reloading it. */
    fun setScoreBugConfig(config: String): Boolean {
        val parsed = ScoreBugConfig.fromJson(config) ?: return false
        OverlayService.applyScoreConfig(parsed)
        return true
    }

    fun stopScoreBug(): Boolean {
        OverlayService.stopScores(this)
        return true
    }

    // ---- VPN status dot ---------------------------------------------------

    /**
     * Live VPN state as JSON: `{tunnelUp, covering, validated, transport, state}`.
     * The dot draws `state`; the settings pane shows the rest.
     */
    fun vpnStatus(): String = VpnState.read(this).toJson()

    /** Is the VPN dot on screen? */
    fun vpnDotActive(): Boolean = OverlayService.dotRunning

    /**
     * Same platform gate as the ticker: Fire TV blocks overlay windows at the
     * OS level, so the dot cannot be offered there either.
     */
    fun vpnDotPlatform(): String = overlayPlatform()

    /**
     * Turn the VPN dot on. Returns false — and sends the viewer to the system
     * "Display over other apps" screen — when the overlay permission is
     * missing, exactly as the ticker does. The config payload comes from the
     * settings drawer so the native side never has to read the WebView's
     * localStorage for it.
     */
    fun startVpnDot(config: String): Boolean {
        if (isFireTv()) return false
        if (!android.provider.Settings.canDrawOverlays(this)) {
            openOverlaySettings()
            return false
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
        }
        val parsed = DotConfig.fromJson(config) ?: DotConfig.DEFAULT
        OverlayPrefs(this).writeDotConfig(parsed)
        OverlayService.startDot(this, parsed)
        return true
    }

    /** Re-shape a running dot without dropping the window (corner, opacity, blink). */
    fun setVpnDotConfig(config: String): Boolean {
        val parsed = DotConfig.fromJson(config) ?: return false
        OverlayPrefs(this).writeDotConfig(parsed)
        OverlayService.applyDotConfig(parsed)
        return true
    }

    fun stopVpnDot(): Boolean {
        OverlayService.stopDot(this)
        return true
    }

    // Framework fallback for pre-33 devices; API 33+ is handled by the
    // registered OnBackInvokedCallback in onCreate.
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        handleBack()
    }

    /**
     * Back closes the page's top layer first (search, setup, game detail, the
     * settings drawer: `coreLineBack` in app.js), then backgrounds the app.
     * The drawer check stays for a page too old to define `coreLineBack`.
     * Uses the modern OnBackInvokedDispatcher on API 33+ (registered in
     * onCreate) and falls back to the deprecated callback below it.
     */
    private fun handleBack() {
        webView.evaluateJavascript(
            """
            (function(){
              if (typeof window.coreLineBack === 'function') return window.coreLineBack();
              var d = document.getElementById('drawer');
              if (d && !d.hidden) { d.hidden = true; return 'closed'; }
              return 'exit';
            })()
            """.trimIndent(),
        ) { result ->
            if (result.contains("exit")) {
                moveTaskToBack(true)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemUi()
        webView.onResume()
        OverlayService.parkScores(true)
    }

    override fun onPause() {
        OverlayService.parkScores(false)
        webView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        stopPair()
        importer.shutdown()
        webView.removeJavascriptInterface("CoreLineNative")
        webView.destroy()
        super.onDestroy()
    }

    private fun configure(settings: WebSettings) {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.setSupportZoom(false)
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            settings.safeBrowsingEnabled = false
        }
    }

    private fun isTelevision(): Boolean {
        val pm = packageManager
        return pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
            || pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION)
            || isFireTv()
    }

    /**
     * Fire TV devices block SYSTEM_ALERT_WINDOW at the OS level — overlay
     * windows cannot be shown regardless of permission settings.
     */
    private fun isFireTv(): Boolean {
        return packageManager.hasSystemFeature("amazon.hardware.fire_tv")
    }

    @Suppress("DEPRECATION")
    private fun hideSystemUi() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
    }
}
