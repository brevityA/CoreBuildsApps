package tv.corebuilds.launcher

import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.util.Locale
import kotlin.math.roundToInt
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * The HOME screen (0.2): a background that follows the focused app, a top bar
 * with the clock and Customise, an info area naming the focused app, and
 * shelves below it: Favourites (ordered, with an Add card), Recently opened,
 * and All apps as a grid. Every arrow is decided here, not by Android's
 * geometric focus search: Left/Right walk a row and stop at its ends, Up/Down
 * change row to the nearest card, Up from the first row reaches Customise.
 */
class LauncherActivity : Activity() {

    /** A shelf as the remote sees it: its cards in order, and the view the scroll lines up. */
    private class NavRow(val kind: RowKind, val anchor: View, val cards: MutableList<FocusCard>, val scroller: HorizontalScrollView?)

    private val appLoader = java.util.concurrent.ThreadPoolExecutor(1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS, java.util.concurrent.LinkedBlockingQueue())

    /** True while a catalog scan, cache write or artwork job is queued or running (tests wait on it). */
    internal val loaderBusy get() = appLoader.activeCount > 0 || appLoader.queue.isNotEmpty()

    private var apps = emptyList<LaunchableApp>()
    private var state = HomeState(emptyList(), emptySet(), emptyList(), HomeSettings())
    private var packs = emptyList<IconPackInfo>()
    private var activePack: IconPackInfo? = null
    private var renderedKey: String? = null
    private var loaded = false
    private var scanning = false
    private var rescanRequested = false
    private var userInteracted = false
    private var resetArmed = false
    private var speedUpArmed = false
    /** The app whose artwork a pack browser or the image picker is choosing, across the round trip. */
    private var pendingArtApp: String? = null
        set(value) {
            field = value
            // The card whose options opened the browser: focus goes back to it with the new art,
            // not to Home's first card (a widget can take focus while Core is in the background).
            if (value != null) artFrom = lastCard
        }
    private var artFrom: Pair<RowKind, String?>? = null

    private lateinit var backdrop: BackdropView
    private lateinit var topBar: LinearLayout
    private lateinit var clockColumn: LinearLayout
    private lateinit var clockTime: TextView
    private lateinit var clockDate: TextView
    private lateinit var weatherText: TextView
    private lateinit var brandRow: LinearLayout
    private lateinit var topCentre: LinearLayout
    /** The wordmark, the right-hand column and the status capsule: moved about when the top bar changes place. */
    private lateinit var topBrand: LinearLayout
    private lateinit var brandMark: CoreMark
    private lateinit var brandText: TextView
    /** The wallpaper colour the logo is tinted with, or null for Core's own colours. */
    private var brandTint: Int? = null
    private lateinit var topRight: LinearLayout
    private lateinit var topCapsule: View
    /** Free widgets float here, over the rows and under Customise. */
    private lateinit var widgetLayer: FrameLayout
    private lateinit var hubBackdrop: HubBackdrop

    /** A placement in progress: a widget, the top bar or a row's height, moved with the arrows; OK keeps it, Back puts it back. */
    private sealed class Placing {
        class Widget(val card: WidgetCard, val start: WidgetSpot, var spot: WidgetSpot, var resizing: Boolean = false) : Placing()
        class Bar(val start: TopBarPlace, var place: TopBarPlace) : Placing()
        class RowGap(val kind: RowKind, val start: Int, var gap: Int) : Placing()
    }
    private var placing: Placing? = null
    private lateinit var statusCapsule: LinearLayout
    private var weatherShown: Weather? = null
    private lateinit var nowText: TextView
    private lateinit var statusIcons: StatusIcons
    private lateinit var motion: MotionView
    private val ticker = android.os.Handler(android.os.Looper.getMainLooper())
    private var lastSlideAt = 0L
    private var nowPlaying: NowPlaying? = null
    private lateinit var customiseButton: View
    private lateinit var quickButton: View
    private lateinit var searchButton: View
    private lateinit var profileButton: ProfileButton
    private lateinit var quick: QuickSettings
    private lateinit var setup: SetupScreen
    private lateinit var updatePrompt: UpdatePrompt
    private lateinit var searchSheet: SearchSheet
    private lateinit var liveGuide: LiveGuide
    private lateinit var stackTray: StackTray
    private lateinit var folderOverlay: FolderOverlay
    private lateinit var glanceText: TextView
    private var glanceTick = 0
    /** A card with a double-press shortcut waits this long for the second press. */
    private var pendingTap: Pair<String, Runnable>? = null
    private lateinit var infoBox: LinearLayout
    private lateinit var watchHero: WatchHero
    private lateinit var infoEyebrow: TextView
    private lateinit var infoTitle: TextView
    private lateinit var infoMeta: TextView
    private lateinit var shelves: ScrollView
    private lateinit var shelvesContent: LinearLayout
    private lateinit var panel: SidePanel

    private val navRows = ArrayList<NavRow>()
    private var lastCard: Pair<RowKind, String?>? = null
    private var moving: AppCard? = null
    /** A whole row being carried up or down Home (Move row). */
    private var movingRow: RowKind? = null
    /** A new version found while a system dialog had the screen. */
    private var pendingPrompt: Updates.Offer? = null
    /** The update on offer, for the glance line. */
    private var glanceOffer: Updates.Offer? = null
    private var moveHint: TextView? = null
    private var movingOrder: MutableList<String>? = null
    private var receiverRegistered = false

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // An app was installed, removed or updated while Home was showing.
            refreshApps()
        }
    }

    /** Debuggable builds only: StrictMode and trace sections. Beta and release builds pay for neither. */
    private val debugBuild by lazy { (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 }

    /** This activity's own first-frame section: two Homes alive at once (a recreate) must not share one. */
    private val traceCookie get() = System.identityHashCode(this)
    private var firstFrameTraced = false

    private inline fun <T> traced(name: String, block: () -> T): T {
        if (!debugBuild) return block()
        android.os.Trace.beginSection(name)
        try { return block() } finally { android.os.Trace.endSection() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            // Disk and network on the main thread show in logcat under StrictMode (P8). Log only: never a crash.
            android.os.StrictMode.setThreadPolicy(android.os.StrictMode.ThreadPolicy.Builder()
                .detectDiskReads().detectDiskWrites().detectNetwork().penaltyLog().build())
            android.os.Trace.beginAsyncSection("Core.firstFrame", traceCookie)
            firstFrameTraced = true
        }
        super.onCreate(savedInstanceState)
        createdAt = android.os.SystemClock.elapsedRealtime()
        pendingArtApp = savedInstanceState?.getString(STATE_PENDING_ART_APP)
        // A widget waiting on Android's permission or its setup screen when Android closed Core.
        pendingWidget = savedInstanceState?.getInt(STATE_PENDING_WIDGET, -1) ?: -1
        // How much this TV can take decides the costly effects, so it comes before anything is drawn.
        android.util.Log.i("CorePerf", "tier ${Performance.apply(this)} (${Performance.mode(this)}, hardware ${Performance.detect(this)})")
        perfWatch = Performance.Watch(this) { renderedKey = null; applySettings(state.settings); toast(getString(R.string.perf_stepped)) }
        // Fonts, text colours and surfaces are read as views are made, so they are set first.
        LauncherPreferences.readSettings(this).let { saved ->
            applyStyle(saved.style); builtStyle = styleKey(saved.style)
            BrandFocus.on = saved.style.colourTheme == ColourTheme.BRAND && saved.accent == AccentMode.CORE
            // Views take the accent as they are made: set it before Home is built, not after.
            when (saved.accent) {
                AccentMode.CORE -> Accent.reset()
                AccentMode.CUSTOM -> Accent.custom(saved.style.accentColor, saved.style.gradient)
                else -> Unit
            }
        }
        android.util.Log.i("CoreStart", "style at ${since()}ms")
        val home = traced("Core.buildHome") { buildHome() }
        android.util.Log.i("CoreStart", "built at ${since()}ms")
        setContentView(home)
        // Not while the screen is being made: on a busy TV Android can take seconds to answer.
        runLocal {
            CoreRefresh.schedule(applicationContext)
            CoreRefresh.scheduleHold(applicationContext)
        }
        fadeFrom?.let { shot ->
            fadeFrom = null
            val cover = android.widget.ImageView(this).apply { setImageBitmap(shot); scaleType = android.widget.ImageView.ScaleType.FIT_XY }
            (home as FrameLayout).addView(cover, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            cover.animate().alpha(0f).setStartDelay(Motion.ms(120)).setDuration(Motion.ms(420)).setInterpolator(Motion.EASE)
                .withEndAction { home.removeView(cover); shot.recycle() }.start()
        }
        maybePlayIntro(home as FrameLayout, savedInstanceState, intent?.getIntExtra(EXTRA_SETUP_STEP, -1) ?: -1)
        enterImmersiveMode()
        registerHomeBackHandler()
        showInfoText(getString(R.string.info_scanning_title), getString(R.string.info_scanning_meta), eyebrow = "")
        customiseButton.requestFocus()
        traced("Core.bindCachedApps") { showCachedHome() }
        val setupAt = intent?.getIntExtra(EXTRA_SETUP_STEP, -1) ?: -1
        intent?.removeExtra(EXTRA_SETUP_STEP)
        if (setupAt >= 0 || !Setup.done(this)) {
            // Known now, opened once Home is laid out: Home behind it is not drawn meanwhile.
            setupDue = true
            setup.post {
                if (setupAt >= 0) openSetup(setupAt, focusSelected = true) else if (!Setup.done(this)) openSetup()
                setupDue = false
                (home as? HomeRoot)?.prepareSoon()
            }
        }
        else if (!Setup.seenNew(this)) setup.post { if (!Setup.seenNew(this) && !setup.isOpen) openWhatsNew() }
        android.util.Log.i("CoreStart", "created at ${since()}ms")
        // One line when the first frame is drawn, then the listener goes.
        window.decorView.viewTreeObserver.addOnDrawListener(object : android.view.ViewTreeObserver.OnDrawListener {
            override fun onDraw() {
                android.util.Log.i("CoreStart", "first frame at ${since()}ms")
                if (firstFrameTraced) { firstFrameTraced = false; android.os.Trace.endAsyncSection("Core.firstFrame", traceCookie) }
                val observer = window.decorView.viewTreeObserver
                window.decorView.post { if (observer.isAlive) observer.removeOnDrawListener(this) }
            }
        })
        if (intent?.getBooleanExtra(EXTRA_OPEN_CUSTOMISE, false) == true) customiseButton.post { openCustomiseAt(intent) }
        if (intent?.getBooleanExtra(EXTRA_OPEN_SWITCHER, false) == true) { intent.removeExtra(EXTRA_OPEN_SWITCHER); customiseButton.post { openSwitcher() } }
        if (intent?.getBooleanExtra(EXTRA_OPEN_LIVE, false) == true) { intent.removeExtra(EXTRA_OPEN_LIVE); customiseButton.post { openLiveGuide() } }
        intent?.getStringExtra(LiveReminders.EXTRA_PLAY)?.let { id -> intent.removeExtra(LiveReminders.EXTRA_PLAY); customiseButton.post { playLive(id) } }
        if (intent?.getBooleanExtra(RepairNotice.EXTRA_OPEN_STATUS, false) == true) customiseButton.post { openPanel { statusPage() } }
    }

    /** Lays out the 960 x 540dp design on this screen's real pixels: 720p, 1080p and 4K look the same. */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        applyOverrideConfiguration(Screen.override(newBase))
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // A new output (another resolution) needs a new scale: rebuild at it.
        if (Screen.stale(this)) { recreate(); return }
        if (!loaded) return
        applySettings(state.settings)
        renderedKey = null
        refreshApps()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersiveMode()
        if (hasFocus) pendingPrompt?.let { offer -> window.decorView.postDelayed({ if (pendingPrompt === offer) promptUpdate(offer) }, 400) }
    }

    override fun onResume() {
        super.onResume()
        paused = false
        // Back from an app, or it never came up: Home is uncovered again.
        dropCover()
        android.util.Log.i("CoreStart", "resume at ${since()}ms")
        // Core is in front again: whatever the repair notice was about has been seen.
        RepairNotice.clear(this)
        LiveReminders.onDue = { r -> showReminder(r); true }
        pairOnResume()
        // What the adb commands look like now: one turned off in the TV's settings since the last
        // look leaves Core's record, so the repair after a restart does not put it back.
        localLoader.execute { try { AdbCommands.note(applicationContext) } catch (_: RuntimeException) { } }
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            }
            // Package broadcasts come from the system, so the receiver need not be exported.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(packageReceiver, filter, RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(packageReceiver, filter)
            }
            receiverRegistered = true
        }
        // Back from an app the rows rise first; the reloads start once that has played,
        // so the TV's CPU is not shared between the animation and three loaders.
        ticker.removeCallbacks(resumeLoads)
        if (returningFromApp) ticker.postDelayed(resumeLoads, RESUME_LOADS_DELAY_MS) else resumeLoads.run()
        // Back from an app with nothing playing: free memory a little later, once Home has settled.
        ticker.removeCallbacks(tidyAfterApp)
        if (returningFromApp) ticker.postDelayed(tidyAfterApp, IdleTidy.AFTER_APP_MS)
        armIdleTidy()
        if (!screenReceiverOn) {
            val f = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_DREAMING_STARTED); addAction(Intent.ACTION_SCREEN_ON) }
            // Sent only by the system; not exported.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) registerReceiver(screenGone, f, RECEIVER_NOT_EXPORTED)
            else registerReceiver(screenGone, f)
            screenReceiverOn = true
        }
        Updates.listener = { if (panel.isOpen) panel.refresh() }
        CoreApps.listener = { if (panel.isOpen) panel.refresh() }
        AppUpdates.listener = { if (panel.isOpen) panel.refresh() }
        if (!pluginReceiverOn) {
            // Sent by plugin apps, so exported; it only ever drops a cached list.
            val f = IntentFilter(WallpaperPlugins.ACTION_UPDATED)
            registerPluginReceiver(f)
            pluginReceiverOn = true
        }
        // Core Keys switched off by a force-stop, or listed but crashed: with the user's grant, Core puts it back.
        HomeHold.checkAsync(this, "home", shownAt = System.currentTimeMillis(), poke = ::pokeKeys) { runOnUiThread { if (panel.isOpen) panel.refresh() } }
        // Core Keys idle for a day steps aside (other apps' accessibility work stops); with work again it comes back.
        runLocal { if (KeysPark.check(applicationContext)) runOnUiThread { if (panel.isOpen) panel.refresh() } }
        getSharedPreferences(Bridge.NOW_PLAYING, MODE_PRIVATE).registerOnSharedPreferenceChangeListener(nowPlayingChanged)
        if (::statusIcons.isInitialized) statusIcons.start()
        if (::setup.isInitialized && setup.isOpen) setup.refresh()
        showUpdatedNotes()
        Updates.checkQuietly(this) { offer -> promptUpdate(offer) }
        AppUpdates.checkQuietly(this)
        if (state.settings.backdrop == Backdrop.MOTION && !Performance.light) motion.resume()
        perfWatch.start()
        backdrop.startDrift()
        if (returningFromApp) {
            returningFromApp = false
            riseRows(gentle = true)
        }
        lastSlideAt = lastSlideAt.takeIf { it > 0 } ?: System.currentTimeMillis()
        ticker.removeCallbacks(tick)
        ticker.post(tick)
        widgetsMinute = -1L
        lastKeyAt = SystemClock.uptimeMillis()
        ticker.removeCallbacks(widgetTick)
        ticker.post(widgetTick)
        android.util.Log.i("CoreStart", "resumed at ${since()}ms")
    }

    private val resumeLoads = Runnable {
        if (isFinishing || isDestroyed) return@Runnable
        refreshApps(onReturn = true)
        loadWatchNext()
        loadChannels()
    }

    /** Every 20 seconds while Home is in front: now playing, weather when stale, the slideshow when due. */
    private val tick: Runnable = object : Runnable {
        override fun run() {
            refreshWidgets()
            glanceTick++
            updateGlance()
            if (homeStage != null && loaded) renderStage()
            val s = state.settings
            if (s.slideshow > 0 && s.backdrop == Backdrop.WALLPAPER && System.currentTimeMillis() - lastSlideAt >= s.slideshow * 60_000L) {
                lastSlideAt = System.currentTimeMillis()
                val plugin = WallpaperPlugins.selected(this@LauncherActivity)
                if (plugin != null) pluginSlide(plugin) else nextSlide()
            }
            ticker.postDelayed(this, 20_000)
        }
    }

    /**
     * The widgets' clock, stats and the rest while Home is in front. Once a second only while a
     * Stats widget is on screen (its RAM and network figures move every second); otherwise on
     * the minute, which is all a clock or Up next shows. Now playing has its own listener, and
     * scores are read at most once a minute anyway. Ticking every second for a clock kept the
     * main thread busy around 3% of a core on an idle Home.
     */
    private val widgetTick: Runnable = object : Runnable {
        override fun run() {
            val cards = if (state.settings.showWidgets) navRows.firstOrNull { it.kind == RowKind.WIDGETS }?.cards?.filterIsInstance<WidgetCard>().orEmpty() else emptyList()
            // Widgets not shown (another layout, or the row hidden) are filled when they next are: a key
            // press runs this again. Shown but not laid out yet counts as on screen, so a Stats
            // widget never waits a minute after Home opens.
            val shown = cards.filter { it.isShown }
            val onScreen = shown.filter { it.width == 0 || it.getLocalVisibleRect(widgetRect) }
            // Between minutes only the Stats widget changes: the clock, Up next and the rest are rebuilt
            // when the minute turns, or right after a key press.
            val now = System.currentTimeMillis()
            val minute = now / 60_000L
            updateHomeWidgets(if (minute != widgetsMinute) shown else shown.filter { IdleTicks.perSecond(it.widget) })
            widgetsMinute = minute
            // Home is in front: the leagues that are due are read (nothing when none is, or scores are off).
            Scores.refresh(this@LauncherActivity)
            ticker.postDelayed(this, IdleTicks.next(onScreen.map { it.widget }, now, SystemClock.uptimeMillis() - lastKeyAt))
        }
    }
    /** The minute the widgets were last all rebuilt in; -1 rebuilds them all on the next tick. */
    private var widgetsMinute = -1L
    /** When a key was last pressed (or Home came back), uptime: the Stats widget slows a while after. */
    private var lastKeyAt = SystemClock.uptimeMillis()
    private val widgetRect = android.graphics.Rect()



    /** The add-on published a new Now playing: show it without waiting for the tick. */
    private val nowPlayingChanged = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refreshWidgets() }

    override fun onStart() {
        super.onStart()
        if (::widgetHost.isInitialized) try { widgetHost.startListening() } catch (_: RuntimeException) {}
    }

    private lateinit var widgetHost: android.appwidget.AppWidgetHost
    private lateinit var androidWidgets: AndroidWidgetLayer
    /** The widget id waiting for Android's permission or the widget's own setup screen. */
    private var pendingWidget = -1

    private fun showAndroidWidgets() {
        if (::androidWidgets.isInitialized) androidWidgets.show(AndroidWidgets.placed(this), resources.displayMetrics.widthPixels)
    }

    /** Add one: bind it (asking Android the first time), then its setup screen if it has one. */
    private fun addAndroidWidget(info: android.appwidget.AppWidgetProviderInfo) {
        val id = try { widgetHost.allocateAppWidgetId() } catch (_: RuntimeException) { toast(getString(R.string.awidget_failed)); return }
        pendingWidget = id
        if (android.appwidget.AppWidgetManager.getInstance(this).bindAppWidgetIdIfAllowed(id, info.provider)) { configureWidget(id); return }
        try {
            startActivityForResult(Intent(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider), REQUEST_WIDGET_BIND)
        } catch (_: android.content.ActivityNotFoundException) {
            // Some TVs leave out Android's "Allow widgets" screen: nothing a launcher can do there.
            dropPendingWidget()
            longToast(getString(R.string.awidget_no_bind))
        }
    }

    private fun configureWidget(id: Int) {
        val info = AndroidWidgets.info(this, id)
        if (info?.configure != null) {
            try { widgetHost.startAppWidgetConfigureActivityForResult(this, id, 0, REQUEST_WIDGET_CONFIGURE, null); return }
            catch (_: Exception) { /* No setup screen after all: place it as it is. */ }
        }
        placeWidget(id)
    }

    private fun placeWidget(id: Int) {
        pendingWidget = -1
        val list = AndroidWidgets.placed(this)
        val taken = list.map { it.place }.toSet()
        val place = AndroidWidgets.Place.entries.firstOrNull { it !in taken } ?: AndroidWidgets.Place.CENTRE
        AndroidWidgets.save(this, list + AndroidWidgets.Placed(id, place, AndroidWidgets.Size.MEDIUM))
        showAndroidWidgets()
        toast(getString(R.string.awidget_added))
        if (panel.isOpen) panel.refresh()
    }

    private fun dropPendingWidget() {
        if (pendingWidget >= 0) try { widgetHost.deleteAppWidgetId(pendingWidget) } catch (_: RuntimeException) {}
        pendingWidget = -1
    }

    private fun androidWidgetItems(): List<PanelItem> {
        val section = getString(R.string.awidget_section)
        val placed = AndroidWidgets.placed(this)
        return placed.mapIndexed { i, p ->
            val label = AndroidWidgets.info(this, p.id)?.loadLabel(packageManager) ?: getString(R.string.awidget_gone)
            PanelItem(label, value = awidgetPlaceLabel(p.place), kind = ItemKind.NAV, section = section.takeIf { i == 0 }) { panel.push { androidWidgetPage(p.id) } }
        } + PanelItem(getString(R.string.awidget_add), meta = getString(R.string.awidget_add_meta), kind = ItemKind.NAV,
            section = section.takeIf { placed.isEmpty() }) { panel.push { androidWidgetPickPage() } }
    }

    private fun androidWidgetPickPage(): PanelPage {
        val list = AndroidWidgets.providers(this)
        val items = list.map { info ->
            val app = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(info.provider.packageName, 0)).toString() } catch (_: Exception) { info.provider.packageName }
            PanelItem(info.loadLabel(packageManager), meta = app) { panel.back(); addAndroidWidget(info) }
        }
        return page(getString(R.string.awidget_add), items, body = getString(if (items.isEmpty()) R.string.awidget_none else R.string.awidget_add_body))
    }

    private fun androidWidgetPage(id: Int): PanelPage {
        val p = AndroidWidgets.placed(this).firstOrNull { it.id == id } ?: return page(getString(R.string.awidget_gone), emptyList())
        fun update(change: (AndroidWidgets.Placed) -> AndroidWidgets.Placed) {
            AndroidWidgets.save(this, AndroidWidgets.placed(this).map { if (it.id == id) change(it) else it })
            showAndroidWidgets()
        }
        val label = AndroidWidgets.info(this, id)?.loadLabel(packageManager) ?: getString(R.string.awidget_gone)
        return page(label, listOf(
            cycle(getString(R.string.awidget_place), AndroidWidgets.Place.entries, p.place, ::awidgetPlaceLabel) { v -> update { it.copy(place = v) } },
            cycle(getString(R.string.awidget_size), AndroidWidgets.Size.entries, p.size, ::awidgetSizeLabel) { v -> update { it.copy(size = v) } },
            PanelItem(getString(R.string.awidget_remove)) {
                try { widgetHost.deleteAppWidgetId(id) } catch (_: RuntimeException) {}
                AndroidWidgets.save(this, AndroidWidgets.placed(this).filter { it.id != id })
                showAndroidWidgets()
                panel.back()
            },
        ))
    }

    private fun awidgetPlaceLabel(p: AndroidWidgets.Place) = getString(when (p) {
        AndroidWidgets.Place.TOP_LEFT -> R.string.awidget_top_left
        AndroidWidgets.Place.TOP_RIGHT -> R.string.awidget_top_right
        AndroidWidgets.Place.BOTTOM_LEFT -> R.string.awidget_bottom_left
        AndroidWidgets.Place.BOTTOM_RIGHT -> R.string.awidget_bottom_right
        AndroidWidgets.Place.CENTRE -> R.string.awidget_centre
    })

    private fun awidgetSizeLabel(s: AndroidWidgets.Size) = getString(when (s) {
        AndroidWidgets.Size.SMALL -> R.string.awidget_small
        AndroidWidgets.Size.MEDIUM -> R.string.awidget_medium
        AndroidWidgets.Size.LARGE -> R.string.awidget_large
    })

    override fun onStop() {
        dropCover()
        if (::widgetHost.isInitialized) try { widgetHost.stopListening() } catch (_: RuntimeException) {}
        // Home has left: Customise and the PIN lock page ask for the PIN again.
        AppLock.unlocked = false
        if (::motion.isInitialized) motion.suspend()
        super.onStop()
    }

    override fun onPause() {
        paused = true
        LiveReminders.onDue = null
        Updates.listener = null
        CoreApps.listener = null
        AppUpdates.listener = null
        getSharedPreferences(Bridge.NOW_PLAYING, MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(nowPlayingChanged)
        if (::statusIcons.isInitialized) statusIcons.stop()
        Bridge.publishAccent(this)
        // Leaving mid-move keeps the order as it stands, like pressing OK.
        finishMove()
        ticker.removeCallbacks(tick)
        ticker.removeCallbacks(widgetTick)
        ticker.removeCallbacks(resumeLoads)
        ticker.removeCallbacks(idleTidyCheck)
        ticker.removeCallbacks(tidyAfterApp)
        if (::motion.isInitialized) motion.pause()
        if (::backdrop.isInitialized) backdrop.stopDrift()
        if (::perfWatch.isInitialized) perfWatch.stop()
        stopLearning()
        if (receiverRegistered) {
            unregisterReceiver(packageReceiver)
            receiverRegistered = false
        }
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingArtApp?.let { outState.putString(STATE_PENDING_ART_APP, it) }
        if (pendingWidget >= 0) outState.putInt(STATE_PENDING_WIDGET, pendingWidget)
    }

    /**
     * Android asks for memory back. The poster cache shrinks (half when Home is hidden, all of it
     * when memory runs low or Core is in the background) except what cards on Home still show,
     * so coming back redraws nothing; app card art stays, being what Home is made of.
     */
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val before = WatchNext.artCache.size()
        val shown = navRows.flatMap { it.cards }.filterIsInstance<WatchCard>()
            .mapNotNull { card -> card.item.art?.let { uri -> card.showArt?.let { uri to it } } }.toMap()
        if (!WatchNext.trim(level, shown)) return
        if (level >= TRIM_MEMORY_RUNNING_LOW && level != TRIM_MEMORY_UI_HIDDEN) LiveGuide.Logos.trim()
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            android.util.Log.d("CorePerf", "trim $level: posters ${before / 1024} KB -> ${WatchNext.artCache.size() / 1024} KB, ${shown.size} kept on cards")
        }
    }

    override fun onDestroy() {
        rescanRequested = false
        // A settings read under way would go on building Customise pages for this closed screen.
        dropSettingIndex()
        if (pluginReceiverOn) { try { unregisterReceiver(pluginUpdated) } catch (_: IllegalArgumentException) { }; pluginReceiverOn = false }
        if (screenReceiverOn) { try { unregisterReceiver(screenGone) } catch (_: IllegalArgumentException) { }; screenReceiverOn = false }
        AppFeeds.stop(this, feedObserver)
        feedObserver = null
        LiveTv.listeners -= liveChanged
        Scores.listeners -= scoresChanged
        // Let any queued preference write finish; never start new work.
        appLoader.shutdown()
        netLoader.shutdown()
        localLoader.shutdown()
        artLoader.shutdownNow()
        window.decorView.viewTreeObserver.takeIf { it.isAlive }?.removeOnGlobalFocusChangeListener(focusListener)
        super.onDestroy()
    }

    /** Home pressed while Home is showing: close what is open and go back to the first card. */
    public override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) goToTop()
        if (intent.getBooleanExtra(EXTRA_OPEN_CUSTOMISE, false)) openCustomiseAt(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_SWITCHER, false)) { intent.removeExtra(EXTRA_OPEN_SWITCHER); openSwitcher() }
        if (intent.getBooleanExtra(EXTRA_OPEN_LIVE, false)) { intent.removeExtra(EXTRA_OPEN_LIVE); openLiveGuide() }
        intent.getStringExtra(LiveReminders.EXTRA_PLAY)?.let { id -> intent.removeExtra(LiveReminders.EXTRA_PLAY); playLive(id) }
        if (intent.getBooleanExtra(RepairNotice.EXTRA_OPEN_STATUS, false)) openPanel { statusPage() }
    }

    // ---------------------------------------------------------------- back

    private fun registerHomeBackHandler() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        onBackInvokedDispatcher.registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            OnBackInvokedCallback { handleBack() },
        )
    }

    @SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        // Android 11 and 12 still deliver Back here; newer versions use the callback above.
        handleBack()
    }

    /** Back never leaves Home: it closes a panel, ends a move, or returns to the first card. */
    internal fun handleBack() {
        when {
            updatePrompt.isOpen -> updatePrompt.back()
            ::searchSheet.isInitialized && searchSheet.isOpen -> searchSheet.close()
            ::liveGuide.isInitialized && liveGuide.isOpen -> liveGuide.back()
            ::stackTray.isInitialized && stackTray.isOpen -> stackTray.close()
            setup.isOpen -> setup.back()
            quick.isOpen -> quick.close()
            panel.isOpen -> panel.back()
            placing != null -> finishPlacing(save = false)
            movingRow != null -> finishRowMove()
            moving != null -> finishMove()
            else -> goToTop()
        }
    }

    private fun goToTop() {
        if (quick.isOpen) quick.close()
        if (panel.isOpen) panel.close()
        finishMove()
        // Home (or Back) on a layout of Core's own: back to its sources.
        homeStage?.let { st ->
            if (rowsPage) showRowsPage(false, focusEntry = true) else st.entry()?.requestFocus()
            return
        }
        val first = navRows.firstOrNull()?.cards?.firstOrNull()
        animateScroll(shelves, "scrollY", 0)
        navRows.firstOrNull()?.scroller?.let { animateScroll(it, "scrollX", 0) }
        (first ?: customiseButton).requestFocus()
    }

    // ---------------------------------------------------------------- layout

    private var intro: BootIntro? = null

    /**
     * The start-up intro: once per process, on a real start (not a recreate),
     * not before first-run setup, not with animations off or the setting off.
     * Home is not drawn under it, so only the intro is painted; it comes in as the intro fades ([FirstDraw]).
     */
    private fun maybePlayIntro(root: FrameLayout, saved: Bundle?, setupAt: Int) {
        val skip = when {
            saved != null -> "recreated"
            BootIntro.played -> "already played"
            Motion.off -> "animations off in Core"
            !android.animation.ValueAnimator.areAnimatorsEnabled() -> "animations off on the TV"
            setupAt >= 0 || !Setup.done(this) -> "setup"
            !LauncherPreferences.readSettings(this).bootIntro -> "setting off"
            else -> null
        }
        BootIntro.played = true
        android.util.Log.i("CoreStart", "intro ${skip?.let { "skipped: $it" } ?: "playing"}")
        if (skip != null) return
        val view = BootIntro(this).apply {
            onReveal = {
                android.util.Log.i("CoreStart", "intro reveal at ${since()}ms")
                (root as? HomeRoot)?.prepareSoon()
                if (navRows.isNotEmpty()) riseRows(gentle = false)
            }
            onDone = { intro = null; android.util.Log.i("CoreStart", "intro done at ${since()}ms") }
        }
        intro = view
        root.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        view.playOnFirstFrame()
    }

    /** First-run setup is about to open. */
    private var setupDue = false

    /** What the first draw after a start brings in, and in what order ([FirstDraw]). */
    private fun firstScene(): FirstDraw.Scene {
        val stage = homeStage
        val home = listOf(
            FirstDraw.Part("background", listOf(motion, backdrop, androidWidgets)),
            FirstDraw.Part("brand", listOf(topBar, topBrand)),
            FirstDraw.Part("status", listOf(topRight, topCentre, glanceText)),
        ) + listOfNotNull(stage?.let { FirstDraw.Part("layout", listOf(it)) }) + stage?.parts().orEmpty() + listOf(
            FirstDraw.Part("headline", listOf(infoBox)),
            FirstDraw.Part("widgets", listOf(widgetLayer)),
            FirstDraw.Part("rows", listOf(shelves)),
        )
        return when {
            // The start-up intro covers the whole screen, and so does first-run setup once it is open.
            intro?.isPlaying == true || setupDue -> FirstDraw.Scene(emptyList(), behind = home.flatMap { it.views })
            setup.isOpen -> FirstDraw.Scene(setup.parts(), behind = home.flatMap { it.views })
            // Over only once the apps are in: their layout is most of what there is to draw.
            else -> FirstDraw.Scene(home.mapNotNull { p -> p.views.filter { it.visibility == View.VISIBLE }.takeIf { it.isNotEmpty() }?.let { FirstDraw.Part(p.key, it) } }, home = loaded)
        }
    }

    private fun buildHome(): View {
        val root = HomeRoot(this)
        root.setBackgroundColor(CardArtFactory.VOID)
        if (!FirstDraw.done) root.firstDraw = FirstDraw(::firstScene)
        motion = MotionView(this)
        root.addView(motion, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        backdrop = BackdropView(this).apply { drift = Motion.full && Performance.drift }
        root.addView(backdrop, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        // Other apps' Android widgets, over the background and under everything else.
        widgetHost = AndroidWidgets.host(this)
        androidWidgets = AndroidWidgetLayer(this, widgetHost)
        root.addView(androidWidgets, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        showAndroidWidgets()

        // The root keeps clipping its children: the shelves must stay inside their own scroll area.
        topBar = LinearLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        // Left: the wordmark. Centre: Monet's status capsule (time, date, two round buttons).
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }.also { brandRow = it }
        // The Core mark, still: its motion lives in the start-up intro (BootIntro).
        brand.addView(CoreMark(this).also { brandMark = it }, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(10) })
        // The configurator's wordmark: serif, "Builds" in signal cyan.
        brand.addView(text(brandWordmark(null), 21f, getColor(R.color.cb_text)).apply {
            typeface = Voice.display
            letterSpacing = -0.02f
        }.also { brandText = it })
        topBar.addView(brand, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topBrand = brand
        // Three columns: the wordmark and the status capsule take equal shares, so whatever sits
        // in the middle slot (the weather, when it is set to Centre) is centred on the screen.
        topCentre = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topBar.addView(topCentre, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val capsule = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(20), dp(6), dp(7), dp(6))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(30).toFloat()
                setColor(0xD911161B.toInt())
                setStroke(dp(1), getColor(R.color.cb_line))
            }
            elevation = dp(6).toFloat()
        }.also { statusCapsule = it }
        clockColumn = LinearLayout(this).apply {
            tag = CLOCK_TAG
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        clockColumn.addView(CoreClock(this, "h:mm", "HH:mm").also { clockTime = it }.apply {
            isSingleLine = true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            setTextColor(getColor(R.color.cb_text))
            typeface = Type.outfit(context, 600)
            includeFontPadding = false
            rollOnChange(this)
        })
        // The locale's own date pattern costs ICU's start-up on the main thread: use the one saved last time
        // (or a plain one), and work out the real one in the background.
        val datePrefs = getSharedPreferences(LauncherPreferences.FILE, MODE_PRIVATE)
        val dateKey = "date_pattern_" + Locale.getDefault().toLanguageTag()
        clockColumn.addView(CoreClock(this, datePrefs.getString(dateKey, null) ?: "EEE d MMM").also { clockDate = it }.apply {
            runNet {
                val best = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEdMMM")
                if (best != datePrefs.getString(dateKey, null)) {
                    datePrefs.edit().putString(dateKey, best).apply()
                    runOnUiThread { (clockDate as? CoreClock)?.setPatterns(best) }
                }
            }
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(getColor(R.color.cb_text2))
            typeface = Voice.mono
            letterSpacing = 0.08f
            includeFontPadding = false
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(10); bottomMargin = dp(3)
        })
        // Now playing, from the active media session: a quiet line before the time.
        nowText = text("", 12f, getColor(R.color.cb_text2), weight = 500, maxLines = 1).apply {
            maxWidth = dp(220)
            ellipsize = android.text.TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        // The capsule is at most the right half of the bar. When its words don't fit (a long date,
        // a long title, big text), the weighted ones give way, Now playing first, then the date,
        // so the Search, Quick settings and Customise buttons always stay on screen.
        capsule.addView(nowText, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 3f).apply {
            marginEnd = dp(14)
        })
        // Network and Bluetooth, before the time as on a phone's status bar.
        // A rebuilt home must not leave the last one's listeners registered.
        val wasListening = ::statusIcons.isInitialized && statusIcons.listening
        if (::statusIcons.isInitialized) statusIcons.stop()
        statusIcons = StatusIcons(this).also { if (wasListening) it.start() }
        statusIcons.onNetwork = { openSystemPage(Settings.ACTION_WIFI_SETTINGS) }
        statusIcons.onBluetooth = { openSystemPage(Settings.ACTION_BLUETOOTH_SETTINGS) }
        // Held, either one opens the top bar's own settings, as every Home element does.
        listOf(statusIcons.networkButton, statusIcons.bluetoothButton).forEach { b -> b.setOnLongClickListener { openCustomise(); panel.push { topBarPage() }; true } }
        statusIcons.onFocus = { title, meta -> showInfoText(title, meta, eyebrow = "") }
        capsule.addView(statusIcons, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(14)
        })
        capsule.addView(clockColumn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(14)
        })
        weatherText = text("", 14f, getColor(R.color.cb_text), weight = 600, maxLines = 1).apply { visibility = View.GONE }
        capsule.addView(weatherText, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(14)
        })
        profileButton = ProfileButton(this).apply {
            setOnClickListener { openProfiles() }
            // Hold OK: Customise › Profiles, to add, rename or lock one.
            setOnLongClickListener { openCustomise(); panel.push { profilesPage() }; true }
            setOnFocusChangeListener { _, focused ->
                focusChanged(focused)
                if (focused) Profiles.active(this@LauncherActivity)?.let { showInfoText(it.name, getString(R.string.profile_info_meta), eyebrow = "") }
            }
        }
        capsule.addView(profileButton, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(8) })
        updateProfileButton()
        searchButton = circleButton(R.drawable.set_search, getString(R.string.search_description)).apply {
            setOnClickListener { openCoreSearch() }
            setOnLongClickListener { openSearch(voice = true); true }
            val paintFocus = onFocusChangeListener
            setOnFocusChangeListener { view, focused ->
                paintFocus?.onFocusChange(view, focused)
                if (focused) showInfoText(getString(R.string.search_title), getString(R.string.search_meta), eyebrow = "")
            }
        }
        capsule.addView(searchButton, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(8) })
        quickButton = circleButton(R.drawable.qs_settings, getString(R.string.qs_button_description)).apply {
            setOnClickListener { openQuickSettings() }
            // Hold OK: straight to Quick settings' own customisation.
            setOnLongClickListener { openCustomise(); panel.push { qsPage() }; true }
            val paintFocus = onFocusChangeListener
            setOnFocusChangeListener { view, focused ->
                paintFocus?.onFocusChange(view, focused)
                if (focused) showInfoText(getString(R.string.qs_title), getString(R.string.qs_info_meta), eyebrow = "")
            }
        }
        capsule.addView(quickButton, LinearLayout.LayoutParams(dp(40), dp(40)))
        customiseButton = circleButton(R.drawable.ic_customise, getString(R.string.customise_description)).apply {
            setOnClickListener { openCustomise() }
            setOnLongClickListener { openScreenPage(null); true }
            val paintFocus = onFocusChangeListener
            setOnFocusChangeListener { view, focused ->
                paintFocus?.onFocusChange(view, focused)
                if (focused) showInfoText(getString(R.string.info_customise_title), getString(R.string.info_customise_meta), eyebrow = "")
            }
        }
        capsule.addView(customiseButton, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(8) })
        // Status top right, as on Google TV and Projectivy; the wordmark keeps the left.
        val right = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            clipChildren = false
            clipToPadding = false
        }
        right.addView(capsule, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        topRight = right
        topCapsule = capsule
        topBar.addView(right, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(topBar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(TOP_BAR_DP)).apply {
            leftMargin = sidePx(); rightMargin = sidePx(); topMargin = dp(SAFE_Y)
        })
        // The glance line: one quiet mono line under the status capsule.
        glanceText = text("", 12f, getColor(R.color.cb_text2), weight = 500, maxLines = 1).apply {
            tag = GLANCE_TAG
            typeface = Voice.mono
            letterSpacing = 0.04f
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxWidth = dp(460)
            // START, not END: with letter spacing an end-aligned ellipsized line was shifted
            // left and lost its first letter ("ontinue"). The view itself sits at the right.
            gravity = Gravity.START
            visibility = View.GONE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        root.addView(glanceText, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
            rightMargin = sidePx() + dp(18); topMargin = dp(SAFE_Y) + dp(TOP_BAR_DP) + dp(2)
        })

        // The info area sits on the shelves' top edge and grows upward, so a
        // two-line name never pushes the shelves around.
        val info = LinearLayout(this).also { infoBox = it }.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        infoEyebrow = tagChip()
        infoTitle = text("", TITLE_MAX_SP, getColor(R.color.cb_text), weight = 700, maxLines = 2).apply {
            typeface = Voice.display
            letterSpacing = -0.035f
            setLineSpacing(0f, 0.95f)
        }
        infoMeta = text("", 15f, getColor(R.color.cb_text2), weight = 400)
        // The configurator's header: a mono tag chip, the serif name, one sans meta line.
        info.addView(infoEyebrow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        info.addView(infoTitle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })
        info.addView(infoMeta, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
        // Core Signal's rail: one mono line in place of the large name — diamond, name, detail, a fading rule.
        railBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        railBox.addView(ImageView(this).apply {
            setImageDrawable(Diamonds.drawable(this@LauncherActivity))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            railDiamond = this
        }, LinearLayout.LayoutParams(dp(11), dp(11)).apply { marginEnd = dp(12) })
        railName = text("", 15f, getColor(R.color.cb_text), weight = 700, tracking = 0.1f).apply {
            typeface = android.graphics.Typeface.create(Voice.mono, android.graphics.Typeface.BOLD)
            isAllCaps = true
        }
        railBox.addView(railName)
        // Detail and hints wrap to a second line before anything is cut; the rule takes what is left.
        railMeta = text("", 12f, getColor(R.color.cb_text2), maxLines = 2, tracking = 0.12f).apply {
            typeface = Voice.mono
            isAllCaps = true
        }
        railBox.addView(railMeta, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(16) })
        railLine = View(this)
        railBox.addView(railLine, LinearLayout.LayoutParams(0, dp(1), 1f).apply { marginStart = dp(18) })
        info.addView(railBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        root.addView(info, FrameLayout.LayoutParams(dp(INFO_WIDTH_DP), dp(SHELVES_TOP_DP - INFO_TOP_DP - 8)).apply {
            leftMargin = sidePx(); topMargin = dp(INFO_TOP_DP)
        })

        shelvesContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            // The fade band sits above the first row, so a row's title is never faded.
            setPadding(0, dp(FADE_DP), 0, dp(40))
        }
        shelves = object : ScrollView(this) {
            // Edge fade Off drops the top fade; Fade at the bottom off drops the bottom one.
            override fun getTopFadingEdgeStrength() = if (state.settings.edgeFade == EdgeFade.OFF) 0f else super.getTopFadingEdgeStrength()
            override fun getBottomFadingEdgeStrength() = if (state.settings.fadeBottom) super.getBottomFadingEdgeStrength() else 0f
        }.apply {
            isVerticalScrollBarEnabled = false
            // A row scrolled half under the info area fades out instead of ending in a hard cut.
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(FADE_DP))
            overScrollMode = View.OVER_SCROLL_NEVER
            // Clip at the shelves' top: a row scrolled past it must not keep drawing under the
            // headline (the first row's glow has the fade band above it, inside the bounds).
            clipChildren = true
            isFocusable = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            addView(shelvesContent, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
            setOnScrollChangeListener { _, _, _, _, _ -> updateChrome() }
            // New rows, or rows that changed size, get their fade worked out once they have a place.
            shelvesContent.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
                updateChrome()
                // Locked to the bottom: rows added or taken away move the whole stack.
                if (state.settings.rowsPlace == RowsPlace.BOTTOM && bottom - top != oldBottom - oldTop) shelves.post { applyLayout(state.settings) }
                fitSplit()
            }
        }
        root.addView(shelves, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply {
            topMargin = dp(SHELVES_TOP_DP)
        })
        widgetLayer = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
        hubBackdrop = HubBackdrop(this)
        widgetLayer.addView(hubBackdrop, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(widgetLayer, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        panel = SidePanel(this).apply {
            around = { label, action -> recorded(label, action) }
            returnFocus = { (if (::folderOverlay.isInitialized && folderOverlay.isOpen) folderOverlay.focusTarget() else null) ?: stageEntry() ?: cardFor(lastCard) ?: navRows.firstOrNull()?.cards?.firstOrNull() ?: customiseButton }
            onPop = { endPreview(); stopLearning() }
            onPage = { page -> spotlight(spotFor(page)) }
            onItemFocus = { item -> if (staged) showCaption(item.title) }
            onOpened = { if (::perfWatch.isInitialized) perfWatch.paused = true; if (state.settings.livePreview) stage(true) else recede(true); hideHero() }
            onClosed = {
                // Customise may have changed what its pages hold: search reads them afresh next time.
                dropSettingIndex()
                if (::perfWatch.isInitialized) perfWatch.paused = false
                stage(false)
                recede(false)
                endPreview()
                stopLearning()
                carrying = null
                carryingTile = null
                backdrop.preview = null
                previewKey = null
                resetArmed = false
                speedUpArmed = false
                showAllCustomise = false
                shelves.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                topBar.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                // A remap or the Home button just set up brings a resting Core Keys back.
                runLocal { KeysPark.check(applicationContext) }
            }
        }
        // A rebuilt home must not leave the last one's registration behind on the window.
        window.decorView.viewTreeObserver.takeIf { it.isAlive }?.removeOnGlobalFocusChangeListener(focusListener)
        root.viewTreeObserver.addOnGlobalFocusChangeListener(focusListener)
        // Over the shelves, under the panel: the Continue Watching hero.
        watchHero = WatchHero(this)
        root.addView(watchHero, root.indexOfChild(panel), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(200)))
        root.addView(panel, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        quick = QuickSettings(this).apply {
            returnFocus = { quickButton.takeIf { quickOpenedFromButton } ?: cardFor(lastCard) ?: navRows.firstOrNull()?.cards?.firstOrNull() ?: quickButton }
            onClosed = {
                shelves.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                topBar.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            }
            onCustomise = { openCustomise() }
            onSwitcher = { openSwitcher() }
        }
        root.addView(quick, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setup = SetupScreen(this) { setupFinished() }
        root.addView(setup, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        updatePrompt = UpdatePrompt(this)
        root.addView(updatePrompt, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        searchSheet = SearchSheet(this).apply {
            source = { searchSource() }
            settings = { settingRows() }
            warmSettings = { warmSettingRows() }
            artFor = { pkg -> apps.firstOrNull { it.packageName == pkg }?.art }
            onRun = { runSearchResult(it) }
            onClosed = {
                // A read that stopped at a failed page is not kept past this search.
                if (settingIndexPartial) dropSettingIndex()
                shelves.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                topBar.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                searchButton.requestFocus()
            }
        }
        root.addView(searchSheet, root.indexOfChild(updatePrompt), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        liveGuide = LiveGuide(this).apply {
            onPlay = { ch -> if (!LiveTv.play(this@LauncherActivity, ch)) toast(getString(R.string.live_no_player)) }
            onCatchUp = { ch, p -> if (!LiveTv.playCatchUp(this@LauncherActivity, ch, p)) toast(getString(R.string.live_no_player)) }
            onSearch = { current, done -> askLiveText(R.string.live_search_title, R.string.live_search_meta, current, secret = false, plain = true, done = done) }
            onAskPin = { then -> askPin(message = getString(R.string.live_locked_pin), then = then) }
            onSettings = { close(); openLiveSettings() }
            onClosed = {
                hiddenUnderGuide.forEach { it.visibility = View.VISIBLE }
                hiddenUnderGuide = emptyList()
                loadChannels()
                shelves.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                topBar.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                (stageEntry() ?: cardFor(lastCard) ?: navRows.firstOrNull()?.cards?.firstOrNull() ?: customiseButton).requestFocus()
            }
        }
        LiveTv.listeners += liveChanged
        Scores.listeners += scoresChanged
        // Reminders set before Core last stopped: time them again.
        LiveReminders.arm(this)
        root.addView(liveGuide, root.indexOfChild(updatePrompt), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        stackTray = StackTray(this).apply { onLaunch = { launchApp(it) } }
        folderOverlay = FolderOverlay(this).apply {
            onLaunch = { launchApp(it) }
            onOptions = { app, folder -> openFolderAppOptions(app, folder) }
            // Home can't take focus while a folder is open: a redraw behind it would pull focus out.
            onOpened = {
                shelves.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                topBar.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            }
            onClosed = { noOrigin ->
                shelves.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                topBar.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                // Opened from a list (the layouts' All apps), there is no card to go back to.
                if (noOrigin) (stageEntry() ?: cardFor(lastCard) ?: navRows.firstOrNull()?.cards?.firstOrNull() ?: customiseButton).requestFocus()
            }
        }
        // Under the options panel, so holding OK on an app inside shows its options on top.
        root.addView(folderOverlay, root.indexOfChild(panel), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(stackTray, root.indexOfChild(updatePrompt), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        buildMoveHint(root)
        return root
    }

    // ---------------------------------------------------------------- catalog

    /**
     * Kept so it can be taken off again: a rebuild (a theme change, say) hands
     * this window to the next instance of this activity, and a listener left on
     * its view tree would keep this whole instance alive.
     */
    private val focusListener = android.view.ViewTreeObserver.OnGlobalFocusChangeListener { _, _ -> updateChrome() }

    private lateinit var perfWatch: Performance.Watch

    /** When this activity was made, for the start-up timings logged under "CoreStart". */
    private var createdAt = 0L
    private fun since() = android.os.SystemClock.elapsedRealtime() - createdAt

    /** Loads one catalog snapshot and coalesces refreshes requested while it is running. */
    /** Android's package-change counter at the last full scan, and the art settings it used. */
    @Volatile private var scannedSequence = -1
    @Volatile private var scannedKey: String? = null

    /** Whether any package was installed, updated or removed since [sequence], and the counter now. */
    private fun packagesChangedSince(sequence: Int): Pair<Boolean, Int> = try {
        val changed = packageManager.getChangedPackages(sequence.coerceAtLeast(0))
        when {
            sequence < 0 -> true to (changed?.sequenceNumber ?: 0)
            changed == null -> false to sequence
            else -> changed.packageNames.isNotEmpty() to changed.sequenceNumber
        }
    } catch (_: RuntimeException) {
        true to sequence
    }

    /**
     * Reads the apps again. [onReturn] is the plain return to Home: it may keep
     * the last list when Android's counter says no package changed. Everything
     * else (an install broadcast, a settings change, a failed launch) reads all.
     */
    private fun refreshApps(onReturn: Boolean = false) {
        if (isFinishing || isDestroyed) {
            rescanRequested = false
            return
        }
        if (scanning) {
            rescanRequested = true
            return
        }
        scanning = true
        val previous = apps
        val thumbBanner = dp(32)
        val thumbIcon = dp(24)
        try {
            appLoader.execute {
                val settings = LauncherPreferences.readSettings(applicationContext)
                val spec = artSpec(settings)
                val installedPacks = IconPacks.installed(applicationContext)
                val chosenPack = IconPacks.forLook(IconPacks.resolve(settings.artwork, installedPacks), installedPacks, spec.iconsOnly)
                val pack = chosenPack?.let { IconPacks.load(applicationContext, it.packageName) }
                val customArt = LauncherPreferences.readCustomArt(applicationContext)
                val names = AppTweaks.names(applicationContext)
                // Most returns to Home change nothing: no app installed, updated or removed
                // (Android's own counter says so) and the same art settings. Then the last
                // list stands, and only the settings snapshot below is read again.
                val scanKey = "$spec:${pack?.packageName}:${customArt.hashCode()}:${names.hashCode()}"
                val (packagesChanged, sequence) = packagesChangedSince(scannedSequence)
                val reuse = onReturn && !packagesChanged && scanKey == scannedKey && previous.isNotEmpty()
                val loadedApps = if (reuse) previous
                    else traced("Core.scanApps") { LauncherAppCatalog.load(applicationContext, spec.copy(source = pack?.packageName ?: "app"), pack, customArt, names) }
                scannedSequence = sequence
                scannedKey = scanKey
                val snapshot = LauncherPreferences.snapshot(applicationContext, loadedApps.map { it.packageName })
                val homeKey = loadedApps.joinToString("|") { it.renderKey }.hashCode()
                val scanned = since()
                runOnUiThread {
                    scanning = false
                    if (isFinishing || isDestroyed) {
                        rescanRequested = false
                        return@runOnUiThread
                    }
                    apps = loadedApps
                    packs = installedPacks
                    activePack = chosenPack.takeIf { pack != null }
                    state = snapshot
                    loaded = true
                    applySettings(snapshot.settings)
                    val key = renderKey()
                    val rebuilt = key != renderedKey
                    if (rebuilt) {
                        renderedKey = key
                        traced("Core.bindApps") { renderShelves() }
                    }
                    android.util.Log.i("CoreStart", "scan ${loadedApps.size} apps (${if (reuse) "reused" else "read"}) at ${scanned}ms, ${if (rebuilt) "rebuilt" else "unchanged"} at ${since()}ms")
                    if (panel.isOpen) panel.refresh()
                    if (homeKey != savedHomeKey) {
                        savedHomeKey = homeKey
                        try { appLoader.execute { HomeCache.save(applicationContext, loadedApps) } } catch (_: RejectedExecutionException) { }
                    }
                    // Render this snapshot before starting the one coalesced follow-up.
                    if (rescanRequested) {
                        rescanRequested = false
                        if (!isFinishing && !isDestroyed) refreshApps()
                    }
                }
                // After Home has the list: the small art the Customise lists show, made here
                // rather than on the UI thread when a list opens (each one is kept).
                for (app in loadedApps) app.art.thumbnail(if (app.art.banner != null) thumbBanner else thumbIcon)
            }
        } catch (_: RejectedExecutionException) {
            // onDestroy shuts down the executor; never leave a pending refresh behind.
            scanning = false
            rescanRequested = false
        }
    }

    /** Paints the last home from disk while the first scan runs, so a cold start is never empty. */
    private fun showCachedHome() {
        try {
            appLoader.execute {
                val cached = HomeCache.load(applicationContext)
                android.util.Log.i("CoreStart", "cache ${cached.size} apps read at ${since()}ms")
                if (cached.isEmpty()) return@execute
                // The scan queued behind this reuses the art of every app that has not changed.
                LauncherAppCatalog.seed(cached)
                val snapshot = LauncherPreferences.snapshot(applicationContext, cached.map { it.packageName })
                runOnUiThread {
                    if (loaded || isFinishing || isDestroyed) return@runOnUiThread
                    apps = cached
                    state = snapshot
                    loaded = true
                    applySettings(snapshot.settings)
                    renderedKey = renderKey()
                    renderShelves()
                    // A panel opened before the apps were known (the App switcher from a remote button) fills in now.
                    if (panel.isOpen) panel.refresh()
                    android.util.Log.i("CoreStart", "cache drawn at ${since()}ms")
                }
            }
        } catch (_: RejectedExecutionException) {
        }
    }

    private var savedHomeKey = 0

    /** [packages] in [order]; ties and never-opened apps keep their place. */
    private fun ordered(packages: List<String>, order: AppOrder, custom: List<String>): List<String> {
        val usage = state.usage
        return when (order) {
            AppOrder.CUSTOM -> {
                val placed = custom.filter { it in packages.toSet() }
                placed + packages.filterNot { it in placed.toSet() }
            }
            AppOrder.LAST_USED -> packages.sortedByDescending { usage[it]?.lastMs ?: 0L }
            AppOrder.MOST_USED -> packages.sortedWith(compareByDescending<String> { usage[it]?.count ?: 0 }.thenByDescending { usage[it]?.lastMs ?: 0L })
            // What you open at this time of day first; a tie (or a new app) falls back to last used.
            AppOrder.FOR_NOW -> {
                val part = DayPart.now()
                packages.sortedWith(compareByDescending<String> { usage[it]?.at(part) ?: 0 }.thenByDescending { usage[it]?.lastMs ?: 0L })
            }
            AppOrder.NAME -> {
                val labels = apps.associate { it.packageName to it.label }
                packages.sortedBy { (labels[it] ?: it).lowercase(Locale.getDefault()) }
            }
        }
    }

    private fun favouritesShown(): List<String> = ordered(state.favourites, state.settings.favOrder, state.favourites)

    private fun allAppsShown(): List<LaunchableApp> {
        val byPackage = apps.associateBy { it.packageName }
        val visible = apps.filterNot { it.packageName in state.hidden || (state.settings.hideSystem && it.utility) }.map { it.packageName }
        return ordered(visible, state.settings.appsOrder, state.appsOrder).mapNotNull { byPackage[it] }
    }

    /** All apps without the apps in a folder: those show inside their folder's card instead. */
    private fun looseApps(): List<LaunchableApp> = allAppsShown().filter { Folders.of(this, it.packageName) == null }

    /** The folder cards' contents for a row key: a folder redraws when its name, apps or art change. */
    private fun foldersKey(): String = Folders.all(this).joinToString(";") { f ->
        f.id + "/" + f.name + "/" + folderApps(f).joinToString(",") { it.renderKey } + "/" + state.customArt[Folders.key(f)]?.stored().orEmpty()
    }

    /** A folder's apps that show: installed, not hidden, in the folder's order. */
    private fun folderApps(folder: Folder): List<LaunchableApp> {
        val byPackage = apps.associateBy { it.packageName }
        return folder.members.filter { it !in state.hidden }.mapNotNull { byPackage[it] }
    }

    private fun renderKey(): String = buildString {
        append(foldersKey()).append('|')
        apps.forEach { append(it.renderKey).append('|') }
        append(favouritesShown()).append(state.recents).append(state.hidden.sorted())
        append(allAppsShown().joinToString(",") { it.packageName })
        val s = state.settings
        append(s.cardSize).append(s.showRecents).append(s.rowOrder).append(s.showInputs)
        append(s.showAllApps).append(s.showFavourites).append(s.allAppsGrid).append(s.gridPanel).append(s.rowSpacing).append(s.showContinue).append(s.showNames)
        append(s.cardOpacity).append(s.iconPlate).append(s.theme).append(s.style)
        append(s.sideMargin).append(s.rowsAlign).append(resources.configuration.screenWidthDp).append('x').append(resources.configuration.screenHeightDp)
        append(s.hiddenWatchApps.sorted())
        append(s.showWidgets).append(s.widgets).append(s.widgetPlace).append(s.rowGaps).append(s.radioApp).append(s.widgetStyles).append(s.hubLook)
        watchingShown.forEach { append(it.id).append(':').append(it.positionMs).append(',') }
        channels.forEach { ch -> append('#').append(ch.id); ch.items.forEach { append(it.hashCode()).append(',') } }
    }

    /** Card and icon pixel sizes for the chosen card size, from this screen's width. */
    private fun artSpec(settings: HomeSettings): ArtSpec {
        val (w, h) = cardSizeDp(settings.cardSize, settings.sideMargin)
        // Art is made no sharper than 1080p's 2 px per dp: a 4K screen scales it up, which a card
        // seen from the sofa never shows, and every app's art costs a quarter of the memory.
        val px = minOf(resources.displayMetrics.density, ART_MAX_DENSITY)
        fun art(v: Float) = (v * px).roundToInt().coerceAtLeast(1)
        // Banners are rounded in the bitmap, so they take the look's own corner; Line draws icons only.
        val look = Look.of(settings.theme).withShape(settings.style.cardShape)
        return ArtSpec(art(w), art(h), art(h * 0.42f), source = "", cornerRadius = look.radiusDp * px, iconsOnly = look.icons)
    }

    private fun cardSizeDp(size: CardSize, side: Int = state.settings.sideMargin): Pair<Float, Float> =
        cardSizeDp(size.perRow, side)

    private fun cardSizeDp(perRow: Int, side: Int = state.settings.sideMargin): Pair<Float, Float> {
        // Cards divide whatever width this screen has, so they keep their shape on any output.
        val usable = resources.configuration.screenWidthDp - sideDp(side) * 2
        val gap = gapDp(perRow)
        val width = (usable - gap * (perRow - 1)).toFloat() / perRow
        return width to width * 9f / 16f
    }

    // Google TV's card gap is 20dp; six or more to a row keep a tighter one.
    private fun gapDp(size: CardSize): Int = gapDp(size.perRow)

    private fun gapDp(perRow: Int): Int = if (perRow >= 6) 16 else 20

    /** Cards across the screen for [kind] with [count] cards: its own size, the global one, or Fit (all of them, 3 to 8). */
    private fun perRow(kind: RowKind, count: Int): Int = when (state.settings.style.row(kind).size) {
        RowSize.AUTO -> state.settings.cardSize.perRow
        RowSize.COMPACT -> CardSize.COMPACT.perRow
        RowSize.STANDARD -> CardSize.STANDARD.perRow
        RowSize.LARGE -> CardSize.LARGE.perRow
        RowSize.FIT -> count.coerceIn(3, 8)
    }

    /** All apps grid columns; Fit packs seven to a row so more of the grid is on screen. */
    private fun allAppsPerRow(): Int =
        if (state.settings.style.row(RowKind.ALL_APPS).size == RowSize.FIT) 7 else perRow(RowKind.ALL_APPS, 0)

    private fun plateFor(kind: RowKind): IconPlate = when (state.settings.style.row(kind).plate) {
        RowPlate.AUTO -> state.settings.iconPlate
        RowPlate.SOLID -> IconPlate.SOLID
        RowPlate.GLASS -> IconPlate.GLASS
        RowPlate.NONE -> IconPlate.NONE
        RowPlate.LOGO -> IconPlate.LOGO
    }

    /** The side margin in dp on this screen: a share of its width, never under 24dp. */
    private fun sideDp(percent: Int = state.settings.sideMargin): Int =
        (resources.configuration.screenWidthDp * percent / 100f).toInt().coerceAtLeast(24)

    private fun sidePx(): Int = dp(sideDp())

    /**
     * Places the headline and the rows from the settings, as shares of this
     * screen, so a bigger or smaller output keeps the same proportions.
     */
    private fun applyLayout(settings: HomeSettings) {
        updateGlance(settings)
        if (!::shelves.isInitialized) return
        val screenH = resources.configuration.screenHeightDp
        val barBottom = settings.topBarPlace.bottom
        // The band the top bar takes: above everything, or (moved to the bottom) under the rows.
        val barTop = if (barBottom) 0 else TOP_BAR_DP
        val barFoot = if (barBottom) SAFE_Y + TOP_BAR_DP else 0
        val infoTopBar = SAFE_Y + barTop + 8
        // Fill: the rows start under the top bar (the fade band tucks under it). Bottom: the rows
        // end at the screen's bottom edge, measured, and climb no higher than Fill would put them.
        val fillTop = SAFE_Y + barTop + 8 - FADE_DP
        val placed = when (settings.rowsPlace) {
            RowsPlace.HEADLINE -> (screenH * settings.rowsTop / 100f).toInt()
            RowsPlace.FILL, RowsPlace.SPLIT -> fillTop
            RowsPlace.BOTTOM -> {
                val content = (shelvesContent.height / resources.displayMetrics.density).toInt()
                if (content <= 0) (screenH * settings.rowsTop / 100f).toInt() else (screenH - barFoot - content).coerceIn(fillTop, screenH - 80)
            }
        }
        // Widgets above the rows: the rows start under the lowest one, so no widget covers a row.
        // The hub sits under the top bar with the headline between it and the rows, so the rows
        // also leave the headline its room.
        val floor = widgetFloorDp(settings)
        val hub = floor > 0 && settings.widgetPlace == WidgetPlace.HUB
        // Under the hub the headline starts below its hairline (drawn 12 dp under the widgets).
        val infoTop = if (hub) floor + HUB_LINE_CLEAR_DP else infoTopBar
        val top = when {
            hub -> maxOf(placed, floor + (if (settings.showHeadline) HUB_LINE_CLEAR_DP + HUB_INFO_DP + 8 else WIDGET_CLEAR_DP + 16))
            floor > 0 -> maxOf(placed, floor + WIDGET_CLEAR_DP)
            else -> placed
        }
        val infoH = top - infoTop - 8
        val infoW = headlineWidthDp(settings, top)
        (shelves.layoutParams as FrameLayout.LayoutParams).let {
            if (it.topMargin != dp(top) || it.bottomMargin != dp(barFoot)) { it.topMargin = dp(top); it.bottomMargin = dp(barFoot); shelves.layoutParams = it }
        }
        (infoBox.layoutParams as FrameLayout.LayoutParams).let {
            it.topMargin = dp(infoTop)
            it.height = dp(infoH.coerceAtLeast(1))
            it.width = dp(infoW.coerceAtLeast(1))
            val side = dp(sideDp(settings.sideMargin))
            it.gravity = Gravity.TOP or when (settings.rowsAlign) {
                RowsAlign.LEFT -> Gravity.START
                RowsAlign.CENTRE -> Gravity.CENTER_HORIZONTAL
                RowsAlign.RIGHT -> Gravity.END
            }
            it.leftMargin = if (settings.rowsAlign == RowsAlign.LEFT) side else 0
            it.rightMargin = if (settings.rowsAlign == RowsAlign.RIGHT) side else 0
            infoBox.layoutParams = it
        }
        val textGravity = when (settings.rowsAlign) {
            RowsAlign.LEFT -> Gravity.START
            RowsAlign.CENTRE -> Gravity.CENTER_HORIZONTAL
            RowsAlign.RIGHT -> Gravity.END
        }
        infoBox.gravity = Gravity.BOTTOM or textGravity
        infoTitle.gravity = textGravity
        infoMeta.gravity = textGravity
        // Rows pushed too high leave no room for the name: it steps aside rather than overlap.
        // So does a headline squeezed narrow by free widgets beside it.
        // Under the hub the headline is compact: no chip, one line; elsewhere it keeps its full room.
        hubHeadline = hub
        infoTitle.maxLines = if (hub) 1 else 2
        infoTitle.ellipsize = if (hub) android.text.TextUtils.TruncateAt.END else null
        if (hub) infoEyebrow.visibility = View.GONE
        (infoTitle.layoutParams as LinearLayout.LayoutParams).let { lp -> val m = if (hub) 0 else dp(10); if (lp.topMargin != m) { lp.topMargin = m; infoTitle.layoutParams = lp } }
        // Core Signal: the rail stands in for chip, name and meta, and runs the full width of the rows.
        val rail = Look.current.rail
        railBox.visibility = if (rail) View.VISIBLE else View.GONE
        infoTitle.visibility = if (rail) View.GONE else View.VISIBLE
        infoMeta.visibility = if (rail) View.GONE else View.VISIBLE
        if (rail) {
            infoEyebrow.visibility = View.GONE
            railLine.background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Accent.withAlpha(Accent.primary, 0x8C), Accent.withAlpha(Accent.primary, 0)))
            if (infoW >= INFO_WIDTH_DP) (infoBox.layoutParams as FrameLayout.LayoutParams).let {
                val side = dp(sideDp(settings.sideMargin))
                it.width = FrameLayout.LayoutParams.MATCH_PARENT
                it.leftMargin = side
                it.rightMargin = side
                infoBox.layoutParams = it
            }
        }
        val headlineOn = settings.showHeadline && infoH >= (if (hub) HUB_INFO_DP else MIN_INFO_DP) && infoW >= MIN_INFO_W_DP
        // Control Room, Now Line and Hive carry their own headline.
        infoBox.visibility = if (!headlineOn || homeStage != null && !rowsPage) View.GONE else View.VISIBLE
        (topBar.layoutParams as FrameLayout.LayoutParams).let {
            it.leftMargin = dp(sideDp(settings.sideMargin)); it.rightMargin = it.leftMargin
            it.gravity = if (barBottom) Gravity.BOTTOM else Gravity.TOP
            it.topMargin = if (barBottom) 0 else dp(SAFE_Y)
            it.bottomMargin = if (barBottom) dp(SAFE_Y) else 0
            topBar.layoutParams = it
        }
        placeCapsule(settings.topBarPlace.align)
        (glanceText.layoutParams as FrameLayout.LayoutParams).let {
            it.gravity = (if (barBottom) Gravity.BOTTOM else Gravity.TOP) or Gravity.END
            it.topMargin = if (barBottom) 0 else dp(SAFE_Y) + dp(TOP_BAR_DP) + dp(2)
            it.bottomMargin = if (barBottom) dp(SAFE_Y) + dp(TOP_BAR_DP) + dp(2) else 0
            glanceText.layoutParams = it
        }
    }

    /**
     * The status capsule along the top bar: Right (the wordmark keeps the left), Centre (in the
     * middle slot, with the weather when that is centred too) or Left (the wordmark moves right).
     */
    /**
     * The headline's width: its usual width, narrowed so it stops short of any free widget
     * level with its text (the band just above the rows, [rowsTop] in dp). Centred, any such widget takes it all.
     */
    private fun headlineWidthDp(s: HomeSettings, rowsTop: Int): Int {
        if (!s.showWidgets || s.widgetPlace != WidgetPlace.FREE || s.widgets.isEmpty()) return INFO_WIDTH_DP
        val screenW = resources.configuration.screenWidthDp
        val screenH = resources.configuration.screenHeightDp
        val textDp = ((if (::infoBox.isInitialized) (0 until infoBox.childCount).sumOf { infoBox.getChildAt(it).height } else 0) /
            resources.displayMetrics.density).toInt().coerceAtLeast(HEADLINE_TEXT_DP)
        val bandTop = rowsTop - 8 - textDp
        val moving = placing as? Placing.Widget
        val beside = s.widgets.map { kind -> if (moving != null && moving.card.widget == kind) moving.spot else spotOf(kind) }
            .filter { sp -> sp.y * screenH / 1000 + WidgetSpot.BASE_H * sp.scale / 100 > bandTop && sp.y * screenH / 1000 < rowsTop }
        if (beside.isEmpty()) return INFO_WIDTH_DP
        val side = sideDp(s.sideMargin)
        val gap = 24
        return when (s.rowsAlign) {
            RowsAlign.LEFT -> minOf(INFO_WIDTH_DP, beside.minOf { it.x * screenW / 1000 } - side - gap)
            RowsAlign.RIGHT -> minOf(INFO_WIDTH_DP, screenW - side - gap - beside.maxOf { it.x * screenW / 1000 + WidgetSpot.BASE_W * it.scale / 100 })
            RowsAlign.CENTRE -> 0
        }
    }

    /** How far down (dp) the widgets reach, the one being moved where it is now; 0 when none are shown. */
    private fun widgetFloorDp(s: HomeSettings): Int {
        if (!s.showWidgets || s.widgets.isEmpty()) return 0
        val moving = placing as? Placing.Widget
        val spots = s.widgets.map { kind -> if (moving != null && moving.card.widget == kind) moving.spot else spotOf(kind) }
        // Hub widgets keep the full base height, whatever their width.
        if (s.widgetPlace == WidgetPlace.HUB) return spots.maxOf { it.y * resources.configuration.screenHeightDp / 1000 } + Placement.HUB_H
        return Placement.floorDp(spots, resources.configuration.screenHeightDp)
    }

    private fun placeCapsule(align: RowsAlign) {
        if (!::topCapsule.isInitialized) return
        val wantParent = if (align == RowsAlign.CENTRE) topCentre else topRight
        if (topCapsule.parent !== wantParent) {
            (topCapsule.parent as? ViewGroup)?.removeView(topCapsule)
            wantParent.addView(topCapsule, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        topRight.gravity = Gravity.CENTER_VERTICAL or if (align == RowsAlign.LEFT) Gravity.START else Gravity.END
        topBrand.gravity = Gravity.CENTER_VERTICAL or if (align == RowsAlign.LEFT) Gravity.END else Gravity.START
        // Left: the capsule's column goes first and the wordmark last.
        val leftFirst = align == RowsAlign.LEFT
        if ((topBar.indexOfChild(topRight) == 0) != leftFirst) {
            topBar.removeView(topRight); topBar.removeView(topBrand)
            if (leftFirst) { topBar.addView(topRight, 0); topBar.addView(topBrand) } else { topBar.addView(topBrand, 0); topBar.addView(topRight) }
        }
    }

    /** What was baked into the views at build time: changing any of it rebuilds the activity. */
    private var builtStyle: String? = null

    private lateinit var railBox: LinearLayout
    private lateinit var railName: TextView
    private lateinit var railMeta: TextView
    private lateinit var railLine: View

    private fun styleKey(s: StyleSettings) = listOf(s.headlineFont, s.bodyFont, s.textScale, s.textTone, s.surface, s.highContrast, s.colourTheme,
        // The font files only matter while a custom font is chosen: no disk read on the main thread otherwise.
        s.headlineFont == FontChoice.CUSTOM && Fonts.hasFile(this, FontRole.HEADLINE),
        s.bodyFont == FontChoice.CUSTOM && Fonts.hasFile(this, FontRole.BODY), fontImports).joinToString()

    /** Imported font files since start, so a new file of the same choice still rebuilds. */
    private var fontImports = 0

    private fun applyStyle(s: StyleSettings) {
        Motion.level = Performance.motion(s.motion)
        Motion.feel = s.feel
        Motion.launch = s.launch
        if (::backdrop.isInitialized) backdrop.drift = Motion.full && Performance.drift
        Fonts.use(this, s.headlineFont, s.bodyFont)
        val before = Palette.highContrast
        val boldBefore = Palette.boldFocus
        Palette.use(s.surface, s.textTone, s.highContrast, s.boldFocus)
        Accent.useTheme(s.colourTheme.primary, s.colourTheme.secondary)
        Diamonds.style = s.diamonds
        if (before != s.highContrast) Accent.refresh()
        if (boldBefore != s.boldFocus && ::shelvesContent.isInitialized) { window.currentFocus?.invalidate(); shelvesContent.invalidate() }
    }

    private fun applySettings(settings: HomeSettings) {
        applyStyle(settings.style)
        BrandFocus.on = settings.style.colourTheme == ColourTheme.BRAND && settings.accent == AccentMode.CORE
        if (builtStyle != null && builtStyle != styleKey(settings.style)) {
            // Type and text colours are in every view already made: rebuild, keeping Customise open.
            builtStyle = styleKey(settings.style)
            val reopen = ::panel.isInitialized && panel.isOpen
            // Only first-run setup comes back at its step; Make it yours never rebuilds Home (it changes no type).
            val setupAt = if (::setup.isInitialized && setup.isOpen && yoursBefore == null && !whatsNewOpen) setup.index else -1
            // Where Customise was, so it comes back on the same page instead of its first one.
            val route = if (reopen) panel.route() else null
            window.decorView.post {
                if (reopen) intent.putExtra(EXTRA_OPEN_CUSTOMISE, true)
                // The old look, held for a moment over the new one so the change fades in.
                if (!Motion.off) fadeFrom = snapshot()
                route?.let { (path, names) -> intent.putExtra(EXTRA_PANEL_PATH, path); intent.putExtra(EXTRA_PANEL_TITLES, names) }
                // Setup carries on at the same step (a new look rebuilds Home under it).
                intent.putExtra(EXTRA_SETUP_STEP, setupAt)
                recreate()
            }
        }
        Look.current = Look.of(settings.theme).withShape(settings.style.cardShape).withFeel(settings.style.feel)
        previewFrame?.look = themeLabel(settings.theme)
        // Before the layouts draw: their tiles read both.
        FocusCard.restOpacity = settings.cardOpacity / 100f
        HomeStage.plate = settings.iconPlate
        applyLayout(settings)
        applyHomeLayout(settings)
        if (::infoTitle.isInitialized) {
            // A headline font the user chose wins over the theme's own.
            val serif = Look.current.serif || settings.style.headlineFont != FontChoice.CORE_SERIF
            infoTitle.typeface = if (serif) Voice.display else Type.outfit(this, 700)
            infoTitle.letterSpacing = if (serif) -0.035f else -0.02f
        }
        if (::backdrop.isInitialized) backdrop.invalidate()
        // Light: the Core Motion video gives way to the still Core Builds backdrop.
        val motionOn = settings.backdrop == Backdrop.MOTION && !Performance.light
        backdrop.mode = if (settings.backdrop == Backdrop.MOTION && !motionOn) Backdrop.CORE_BUILDS else settings.backdrop
        backdrop.dim = settings.dim
        backdrop.honeycomb = settings.honeycomb
        InputPreview.on = settings.inputPreview
        if (settings.backdrop == Backdrop.WALLPAPER && backdrop.wallpaper == null) loadWallpaper()
        clockColumn.visibility = if (settings.showClock && !clockOnHome(settings)) View.VISIBLE else View.GONE
        searchButton.visibility = if (settings.showSearch) View.VISIBLE else View.GONE
        backdrop.blur = Performance.blur(settings.wallBlur)
        // The fading edge draws every row into an offscreen buffer on every scroll frame; the rows
        // already fade by their own alpha, so only a fast GPU gets the softer edge on top.
        shelves.isVerticalFadingEdgeEnabled = Performance.richEffects
        // The opaque backdrop covers the window: its theme background was one more full-screen fill per frame.
        window.setBackgroundDrawable(null)
        motion.play(if (motionOn) CoreMotion.path(this) else null)
        applyClockStyle(settings.clockStyle)
        placeWeather(settings.weatherPlace)
        weatherShown?.let { showWeather(it) }
        if (!settings.weather || clockOnHome(settings)) weatherText.visibility = View.GONE
        if (!settings.nowPlaying) nowText.visibility = View.GONE
        statusIcons.showNetwork = settings.statusNetwork
        statusIcons.showBluetooth = settings.statusBluetooth
        applyAccent()
    }

    private fun applyClockStyle(style: ClockStyle) {
        when (style) {
            ClockStyle.CAPSULE -> { clockTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f); clockDate.visibility = View.VISIBLE }
            ClockStyle.LARGE -> { clockTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 32f); clockDate.visibility = View.VISIBLE }
            ClockStyle.MINIMAL -> { clockTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f); clockDate.visibility = View.GONE }
        }
    }

    // ---------------------------------------------------------------- accent

    private var accentSource: Any? = null

    /** Core's cyan, or the colour of the wallpaper; the focused-app mode follows focus in [updateInfo]. */
    /** "Core Builds" with "Builds" in a gradient: Core's cyan to blue, or the wallpaper's colour. */
    private fun brandWordmark(tint: Int?): CharSequence = android.text.SpannableString(getString(R.string.brand_name)).apply {
        val split = indexOf(' ').takeIf { it > 0 } ?: length
        val (from, to) = if (tint == null) getColor(R.color.cb_cyan) to CB_BLUE else BrandTint.light(tint) to tint
        setSpan(GradientSpan(from, to), split, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    /**
     * The top bar's logo: hidden, in Core's colours, or (Adaptive) tinted from the wallpaper or
     * Core Motion scene behind it. A soft shadow keeps the words readable over a bright picture.
     */
    private fun applyBrand() {
        if (!::brandMark.isInitialized) return
        val s = state.settings
        brandMark.visibility = if (s.brandMark == BrandMark.OFF) View.GONE else View.VISIBLE
        brandText.visibility = brandMark.visibility
        val source: Any? = if (s.brandMark != BrandMark.ADAPTIVE) null else when (s.backdrop) {
            Backdrop.WALLPAPER -> backdrop.wallpaper
            Backdrop.MOTION -> CoreMotion.currentKey(this)
            else -> null
        }
        if (source == null) { showBrandTint(null); brandSource = null; return }
        if (source == brandSource) return
        brandSource = source
        runNet {
            val bitmap = (source as? Bitmap) ?: (source as? String)?.let { key ->
                java.io.File(cacheDir, "motion_thumbs/$key.jpg").takeIf { it.isFile }?.let { android.graphics.BitmapFactory.decodeFile(it.path) }
            }
            val colour = bitmap?.let { Accent.dominant(it) }?.let { BrandTint.readable(it) }
            runOnUiThread { if (brandSource === source) showBrandTint(colour) }
        }
    }

    private var brandSource: Any? = null

    private fun showBrandTint(colour: Int?) {
        brandMark.tint = colour
        if (colour == brandTint && brandText.text.isNotEmpty()) return
        brandTint = colour
        brandText.text = brandWordmark(colour)
        if (colour == null) brandText.setShadowLayer(0f, 0f, 0f, 0) else brandText.setShadowLayer(dp(6).toFloat(), 0f, dp(1).toFloat(), 0x99000000.toInt())
    }

    private fun applyAccent() {
        // The logo follows the same wallpaper or scene as the accent.
        applyBrand()
        when (state.settings.accent) {
            AccentMode.CORE -> setAccent(null)
            AccentMode.CUSTOM -> {
                val before = Accent.generation
                accentSource = null
                Accent.custom(state.settings.style.accentColor, state.settings.style.gradient)
                if (Accent.generation != before) { window.currentFocus?.invalidate(); shelvesContent.invalidate() }
            }
            AccentMode.APP -> Unit
            AccentMode.WALLPAPER -> {
                val source: Any? = when (state.settings.backdrop) {
                    Backdrop.WALLPAPER -> backdrop.wallpaper
                    Backdrop.MOTION -> CoreMotion.currentKey(this)
                    else -> null
                }
                if (source == null) { setAccent(null); return }
                if (source == accentSource) return
                accentSource = source
                runNet {
                    val bitmap = (source as? Bitmap) ?: (source as? String)?.let { key ->
                        java.io.File(cacheDir, "motion_thumbs/$key.jpg").takeIf { it.isFile }?.let { android.graphics.BitmapFactory.decodeFile(it.path) }
                    }
                    val colour = bitmap?.let { Accent.dominant(it) }
                    runOnUiThread { if (accentSource === source) setAccent(colour) }
                }
            }
        }
    }

    private fun setAccent(colour: Int?) {
        val before = Accent.generation
        if (colour == null) { Accent.reset(); accentSource = null } else Accent.from(colour)
        if (Accent.generation != before) {
            window.currentFocus?.invalidate()
            shelvesContent.invalidate()
        }
    }

    // ---------------------------------------------------------------- Home layouts (0.8)

    /** Control Room, Now Line or Hive in place of the rows; null while Home is Rows. */
    private var homeStage: HomeStage? = null

    /**
     * Control Room, Now Line or Hive with Rows below the layout on: true while the second page,
     * the rows laid out as Rows, is up. Down off the bottom of the layout brings it in; Up off
     * the first row, Back or Home take it away again.
     */
    private var rowsPage = false
    /** The layout's tile focus left from, for Up off the first row to come back to. */
    private var rowsPageFrom: java.lang.ref.WeakReference<View>? = null

    /** The rows a layout's second page has: every row but the widget layer. */
    private fun pageRows() = navRows.filter { it.anchor !== widgetLayer && it.cards.isNotEmpty() }

    /** Whether Down off the bottom of the layout has rows to go to. */
    private fun rowsBelowOn() = homeStage != null && state.settings.rowsBelow && pageRows().isNotEmpty()

    /** The layout's own focus, or null while its rows are up: focus then belongs to the rows. */
    private fun stageEntry(): View? = homeStage?.takeIf { !rowsPage }?.entry()

    /**
     * Slides the layout up and its rows in ([on]), or back. [from]: the tile Down left, so Up off
     * the first row returns to it; [focusEntry]: back to the layout's first source (Back, Home).
     */
    private fun showRowsPage(on: Boolean, from: View? = null, focusEntry: Boolean = false) {
        val st = homeStage ?: run { rowsPage = false; return }
        if (on == rowsPage) return
        if (on && !rowsBelowOn()) return
        rowsPage = on
        val root = panel.parent as? ViewGroup
        val h = (root?.height?.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels).toFloat()
        val layers = listOf(shelves, widgetLayer)
        val instant = Motion.off || root?.isLaidOut != true
        val ms = Motion.ms(Motion.SHEET_MS + 60)
        if (on) {
            rowsPageFrom = from?.let { java.lang.ref.WeakReference(it) }
            shelves.scrollY = 0
            layers.forEach { it.visibility = View.VISIBLE }
            // The info area follows applyLayout(): shown on this page as on Rows.
            applyLayout(state.settings)
            // The info area does not slide: it runs fades of its own (updateInfo), which would
            // cut a slide short and leave it off the screen. It fades in with the card's details.
            val pageLayers = layers
            infoBox.translationY = 0f
            if (instant) {
                pageLayers.forEach { it.translationY = 0f }
                st.translationY = -h
                st.visibility = View.INVISIBLE
            } else {
                pageLayers.forEach { it.translationY = h; it.animate().translationY(0f).setDuration(ms).setInterpolator(Motion.EASE).start() }
                st.animate().translationY(-h).setDuration(ms).setInterpolator(Motion.EASE)
                    .withEndAction { if (rowsPage) st.visibility = View.INVISIBLE }.start()
            }
            // The rows were GONE until now, so they have no positions yet: the card under the tile
            // Down left is chosen once they are laid out (before the first frame of the slide).
            val focusRows = {
                if (rowsPage) (pageRows().firstOrNull()?.let { row -> from?.let { nearest(row, it) } ?: row.cards.firstOrNull() } ?: customiseButton).requestFocus()
            }
            if (shelves.isLaidOut && !shelves.isLayoutRequested) focusRows()
            else shelves.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    shelves.viewTreeObserver.removeOnPreDrawListener(this)
                    focusRows()
                    return true
                }
            })
        } else {
            st.visibility = View.VISIBLE
            val back = rowsPageFrom?.get()?.takeIf { !focusEntry && it.isAttachedToWindow && st.isAncestorOf(it) } ?: st.entry()
            rowsPageFrom = null
            back?.requestFocus()
            infoBox.visibility = View.GONE
            val pageLayers = layers
            fun hide() {
                if (rowsPage) return
                pageLayers.forEach { it.translationY = 0f }
                applyHomeLayout(state.settings)
                applyLayout(state.settings)
            }
            if (instant) { st.translationY = 0f; hide() }
            else {
                st.animate().translationY(0f).setDuration(ms).setInterpolator(Motion.EASE).start()
                pageLayers.forEach { it.animate().translationY(h).setDuration(ms).setInterpolator(Motion.EASE).start() }
                st.postDelayed({ hide() }, ms)
            }
        }
    }

    private fun ViewGroup.isAncestorOf(v: View): Boolean {
        var p = v.parent
        while (p != null) { if (p === this) return true; p = p.parent }
        return false
    }
    private var stageKey: String? = null

    private val stageHost = object : StageHost {
        override fun openSource(source: StageSource) {
            when {
                source.app != null -> launchApp(source.app)
                source.input != null -> openInput(source.input)
                source.allApps -> openPanel { allAppsPage() }
            }
        }

        override fun sourceOptions(source: StageSource) {
            source.app?.let { openAppOptions(it, RowKind.FAVOURITES) }
        }

        override fun openProgram(program: StageProgram) {
            val item = program.item
            when {
                item != null -> openWatch(item)
                program.packageName != null -> apps.firstOrNull { it.packageName == program.packageName }?.let { launchApp(it) }
            }
        }

        override fun sourceFocused(source: StageSource) {
            backdrop.show(source.app?.art)
        }

        override fun widgetClicked(kind: WidgetKind) = this@LauncherActivity.widgetClicked(kind)

        override fun widgetHeld(kind: WidgetKind) {
            if (kind == WidgetKind.SCORES) openPanel { scoresPage() }
        }

        override fun programFor(source: StageSource): StageProgram? {
            val pkg = source.app?.packageName ?: return null
            val now = System.currentTimeMillis()
            nowPlaying?.takeIf { it.packageName == pkg }?.let { np ->
                return StageProgram(source.label, np.title, np.subtitle.orEmpty(), live = np.playing, packageName = pkg)
            }
            channels.flatMap { it.items }.firstOrNull { it.packageName == pkg && it.live }?.let { return program(it, now) }
            watching.firstOrNull { it.packageName == pkg }?.let { return program(it, now) }
            return null
        }

        override val topInset: Int get() = dp(SAFE_Y + TOP_BAR_DP + 14)
        override val sideInset: Int get() = sidePx()
    }

    /** A Watch Next or feed entry as a programme: its app, title, episode or start time, progress. */
    private fun program(item: WatchItem, now: Long): StageProgram {
        val app = apps.firstOrNull { it.packageName == item.packageName }?.label
        val meta = when {
            item.live -> getString(R.string.widget_live)
            item.startMs > now -> AppFeeds.whenText(this, item.startMs, now)
            else -> item.shortLine()
        }
        return StageProgram(
            eyebrow = app ?: getString(R.string.row_continue),
            title = item.title,
            meta = meta,
            live = item.live,
            progress = if (item.durationMs > 0 && !item.live) item.progress else -1f,
            timeMs = when {
                item.startMs > 0 -> item.startMs
                item.engagedMs > 0 -> item.engagedMs
                else -> now - 3_600_000L
            },
            packageName = item.packageName,
            item = item,
            art = WatchNext.cachedArt(item),
            mark = apps.firstOrNull { it.packageName == item.packageName }?.art,
        )
    }

    /** Puts the chosen layout in place of the rows, or takes it away for Rows. */
    private fun applyHomeLayout(settings: HomeSettings) {
        if (!::shelves.isInitialized) return
        val want = settings.homeLayout
        if (homeStage?.layout != want.takeIf { it != HomeLayout.ROWS }) {
            val root = panel.parent as ViewGroup
            homeStage?.let { root.removeView(it) }
            stageKey = null
            rowsPage = false
            rowsPageFrom = null
            listOf(shelves, widgetLayer, infoBox).forEach { it.animate().cancel(); it.translationY = 0f }
            homeStage = HomeStage.create(this, want, stageHost)?.also {
                root.addView(it, root.indexOfChild(widgetLayer) + 1,
                    FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
            if (loaded) renderStage(focus = !panel.isOpen)
        }
        // Rows below turned off, or no rows left to show: back to the layout.
        if (rowsPage && !rowsBelowOn()) {
            rowsPage = false
            homeStage?.let { it.animate().cancel(); it.translationY = 0f; it.visibility = View.VISIBLE }
            listOf(shelves, widgetLayer, infoBox).forEach { it.animate().cancel(); it.translationY = 0f }
            stageEntry()?.let { if (!panel.isOpen) it.requestFocus() }
        }
        val rows = homeStage == null || rowsPage
        val shown = if (rows) View.VISIBLE else View.GONE
        shelves.visibility = shown
        if (!rows) infoBox.visibility = shown
        widgetLayer.visibility = shown
        if (!rows) glanceText.visibility = View.GONE
    }

    /** What the layout shows, from the same apps, inputs, Watch Next and feeds the rows use. */
    private fun stageModel(): StageModel {
        val now = System.currentTimeMillis()
        val s = state.settings
        val byPackage = apps.associateBy { it.packageName }
        // With no favourites yet (a new TV without Core's apps), the first apps A to Z stand in.
        val favourites = favouritesShown().mapNotNull { byPackage[it] }.filterNot { it.packageName in state.hidden }
            .ifEmpty { allAppsShown().take(8) }
        val sources = ArrayList<StageSource>()
        favourites.forEach { sources += StageSource(it.packageName, it.label, it.art, app = it) }
        if (s.showInputs) {
            val ports = try { TvInputs.hdmi(this) } catch (_: RuntimeException) { emptyList() }
            ports.forEach { sources += StageSource("in:" + it.id, TvInputs.cecDevice(it) ?: it.label, null, input = it) }
        }
        sources += StageSource("all", getString(R.string.stage_all_apps), null, allApps = true)
        val past = watching.filter { it.started }.sortedByDescending { it.engagedMs }.take(4).map { program(it, now) }
        val next = Widgets.upcoming(channels, now, 4).map { program(it, now) }
        val np = nowPlaying
        val onNow = np?.let { StageProgram(apps.firstOrNull { a -> a.packageName == it.packageName }?.label ?: getString(R.string.widget_now_playing),
            it.title, it.subtitle.orEmpty(), live = it.playing, packageName = it.packageName) }
            ?: next.firstOrNull { it.live }
        // The apps opened from Home in the last day, newest first: what Now Line and the Preview
        // column show when no app offers Continue watching or Up next.
        val opened = state.usage.entries.filter { (_, u) -> u.lastMs in (now - 24 * 3_600_000L)..now }
            .sortedByDescending { it.value.lastMs }
            .mapNotNull { (pkg, u) -> byPackage[pkg]?.let { a -> StageProgram(getString(R.string.stage_opened), a.label,
                if (now - u.lastMs < 60_000L) getString(R.string.stage_just_now)
                else android.text.format.DateUtils.getRelativeTimeSpanString(u.lastMs, now, android.text.format.DateUtils.MINUTE_IN_MILLIS).toString(),
                live = false, timeMs = u.lastMs, packageName = pkg, mark = a.art) } }
            .take(4)
        return StageModel(
            sources = sources,
            now = onNow,
            past = past,
            next = next.filterNot { it === onNow },
            clock = Widgets.clock(this, if (s.weather) WeatherStore.cached(this) else null, if (s.weather) WeatherStore.outlook(this) else null, s.tempUnit, now),
            stats = Widgets.stats(this, DeviceStats.latest(this)),
            upNext = Widgets.upNext(this, Widgets.upcoming(channels, now), now),
            scores = if (Scores.enabled(this) && s.showWidgets && WidgetKind.SCORES in s.widgets) Widgets.scores(this, true, Scores.all(this), now) else null,
            nowMs = now,
            opened = opened,
        )
    }

    /** Builds the layout again when what it shows has changed; [focus] puts focus on it if nothing else has it. */
    private fun renderStage(focus: Boolean = false) {
        val st = homeStage ?: return
        val m = stageModel()
        // The clock's minute is left out: the cells carry it but a rebuild each minute would jolt the focus.
        val key = listOf(m.sources.joinToString { it.key + it.app?.renderKey },
            m.now?.title, m.past.joinToString { it.title + it.progress }, m.next.joinToString { it.title + it.timeMs + it.live },
            m.opened.joinToString { it.packageName + it.timeMs }, m.scores != null,
            state.settings.iconPlate, state.settings.cardOpacity).joinToString("|")
        if (key != stageKey) {
            stageKey = key
            st.bind(m)
        } else st.tick(m)
        val current = window.currentFocus
        if (!rowsPage && (focus || current == null || !current.isShown || current is FocusCard)) {
            if (!panel.isOpen && !setup.isOpen) st.entry()?.requestFocus()
        }
    }

    /** Every app A to Z, for the layouts' All apps source. */
    /** The layouts' All apps: folders first (OK opens one), then the apps not in a folder. */
    private fun allAppsPage(): PanelPage = page(getString(R.string.stage_all_apps), Folders.all(this).map { f ->
        val shown = folderApps(f)
        PanelItem(f.name, value = resources.getQuantityString(R.plurals.folder_count, shown.size, shown.size), kind = ItemKind.NAV,
            art = shown.firstOrNull()?.art) {
            panel.close()
            folderOverlay.open(f, shown, plateFor(RowKind.ALL_APPS), null)
        }
    } + looseApps().map { app ->
        PanelItem(app.label, art = app.art) { panel.close(); launchApp(app) }
    })

    /** Customise › Layout › Home layout: the four layouts, each with what it is. */
    private fun homeLayoutPage(): PanelPage {
        val current = state.settings.homeLayout
        return page(getString(R.string.home_layout), HomeLayout.entries.map { l ->
            PanelItem(homeLayoutLabel(l), meta = homeLayoutMeta(l), selected = l == current) {
                updateSettings { it.copy(homeLayout = l) }
                panel.refresh()
            }
        } + toggle(getString(R.string.setting_rows_below), state.settings.rowsBelow, getString(R.string.setting_rows_below_meta),
            default = HomeSettings().rowsBelow) { v -> updateSettings { it.copy(rowsBelow = v) } })
    }

    private fun homeLayoutMeta(l: HomeLayout): String = getString(when (l) {
        HomeLayout.ROWS -> R.string.layout_rows_meta
        HomeLayout.CONTROL_ROOM -> R.string.layout_control_room_meta
        HomeLayout.NOW_LINE -> R.string.layout_now_line_meta
        HomeLayout.HIVE -> R.string.layout_hive_meta
    })

    private fun homeLayoutLabel(l: HomeLayout): String = getString(when (l) {
        HomeLayout.ROWS -> R.string.layout_rows
        HomeLayout.CONTROL_ROOM -> R.string.layout_control_room
        HomeLayout.NOW_LINE -> R.string.layout_now_line
        HomeLayout.HIVE -> R.string.layout_hive
    })

    // ---------------------------------------------------------------- top bar widgets

    private var weatherLoading = false
    private var weatherFailures = 0
    private var weatherRetryAt = 0L

    private fun refreshWidgets() {
        val s = state.settings
        if (s.nowPlaying) {
            val now = NowPlayingReader.current(this)
            nowPlaying = now
            nowText.text = now?.let { (if (it.playing) "\u25B6  " else "\u2759\u2759  ") + listOfNotNull(it.title, it.subtitle).joinToString(" \u00B7 ") }.orEmpty()
            nowText.visibility = if (now != null) View.VISIBLE else View.GONE
        }
        if (s.weather) {
            WeatherStore.cached(this)?.let { showWeather(it) }
            val now = android.os.SystemClock.elapsedRealtime()
            if (!WeatherStore.fresh(this) && !weatherLoading && now >= weatherRetryAt && Build.FINGERPRINT != "robolectric") {
                weatherLoading = true
                runNet {
                    val w = WeatherStore.load(applicationContext, state.settings.weatherLocation)
                    runOnUiThread {
                        weatherLoading = false
                        // Offline: wait 1, then 5, then 30 minutes between tries, not one every tick.
                        if (w == null) {
                            weatherRetryAt = android.os.SystemClock.elapsedRealtime() + WEATHER_BACKOFF_MS[weatherFailures.coerceAtMost(WEATHER_BACKOFF_MS.lastIndex)]
                            weatherFailures++
                        } else { weatherFailures = 0; weatherRetryAt = 0L }
                        if (w != null && state.settings.weather) showWeather(w)
                        // The Weather location row names the place once it is found.
                        if (panel.isOpen) panel.refresh()
                    }
                }
            }
        }
    }

    private fun showWeather(w: Weather) {
        weatherShown = w
        val unit = state.settings.tempUnit
        // The bare degree sign while the unit follows the region; a chosen unit is spelled out.
        val sign = if (unit == TempUnit.AUTO) "°" else w.shortUnit(unit)
        weatherText.text = "${w.symbol()} ${w.degrees(unit)}$sign".trim()
        weatherText.contentDescription = getString(if (w.fahrenheit(unit)) R.string.weather_description_f else R.string.weather_description_c, w.degrees(unit), w.label(this))
        weatherText.visibility = if (clockOnHome()) View.GONE else View.VISIBLE
    }

    private var weatherPlaced: WeatherPlace? = null

    /** True while the headline sits compact under the widget hub. */
    private var hubHeadline = false

    /** The Clock widget on Home already shows the time, date and weather: the top bar leaves them out. */
    private fun clockOnHome(s: HomeSettings = state.settings) = s.showWidgets && WidgetKind.CLOCK in s.widgets
    private fun widgetsOnHome(s: HomeSettings = state.settings) = s.showWidgets && s.widgets.isNotEmpty()

    /**
     * Left: after the wordmark. Centre: its own small capsule in the middle of the top bar.
     * Right: inside the status capsule, before the two round buttons (the default).
     */
    private fun placeWeather(place: WeatherPlace) {
        if (weatherPlaced == place) return
        weatherPlaced = place
        (weatherText.parent as? ViewGroup)?.removeView(weatherText)
        weatherText.background = null
        weatherText.setPadding(0, 0, 0, 0)
        weatherText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        val wrap = LinearLayout.LayoutParams.WRAP_CONTENT
        when (place) {
            WeatherPlace.LEFT -> {
                weatherText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                brandRow.addView(weatherText, LinearLayout.LayoutParams(wrap, wrap).apply { marginStart = dp(18) })
            }
            WeatherPlace.CENTRE -> {
                weatherText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                weatherText.setPadding(dp(18), dp(10), dp(18), dp(10))
                weatherText.background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(30).toFloat()
                    setColor(0xD911161B.toInt())
                    setStroke(dp(1), getColor(R.color.cb_line))
                }
                topCentre.addView(weatherText, LinearLayout.LayoutParams(wrap, wrap))
            }
            WeatherPlace.RIGHT -> {
                statusCapsule.addView(weatherText, statusCapsule.indexOfChild(searchButton).coerceAtLeast(0),
                    LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = dp(14) })
            }
        }
    }

    // ---------------------------------------------------------------- slideshow

    /** The next Core Builds wallpaper after the one on screen, in the feed's order. */
    private fun nextSlide() {
        runNet {
            val list = catalog ?: WallpaperStore.catalog(applicationContext).also { catalog = it }
            if (list.isEmpty()) return@runNet
            val at = list.indexOfFirst { it.key == WallpaperStore.currentKey(applicationContext) }
            val next = list[(at + 1) % list.size]
            val bitmap = WallpaperStore.importCore(applicationContext, next) ?: return@runNet
            runOnUiThread {
                if (isDestroyed || state.settings.backdrop != Backdrop.WALLPAPER) return@runOnUiThread
                backdrop.wallpaper = bitmap
                applyAccent()
            }
        }
    }

    // ---------------------------------------------------------------- wallpaper plugins

    /** The selected plugin's last answer, kept for its itemsCacheDurationMillis. */
    private var pluginItems: List<WallpaperPlugins.Item> = emptyList()
    private var pluginFetchedAt = 0L
    private var pluginFetchedFrom: ComponentName? = null
    private var pluginReceiverOn = false

    /** A plugin asked for a refresh (prefs or data changed): drop its cached answer and show a new one. */
    private val pluginUpdated = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val selected = WallpaperPlugins.selected(context) ?: return
            val uuid = WallpaperPlugins.list(context).firstOrNull { it.component == selected }?.uuid
            if (uuid == null || uuid != intent.getStringExtra(WallpaperPlugins.EXTRA_PROVIDER_ID)) return
            pluginFetchedAt = 0L
            if (state.settings.backdrop == Backdrop.WALLPAPER) pluginSlide(selected)
        }
    }

    /** Shows one wallpaper from [plugin] (another than the current one when it has several). */
    private fun pluginSlide(plugin: ComponentName, announce: Boolean = false) {
        runNet {
            val ctx = applicationContext
            val info = WallpaperPlugins.list(ctx).firstOrNull { it.component == plugin }
            if (info == null) {
                runOnUiThread { if (announce) toast(getString(R.string.plugin_missing)) }
                return@runNet
            }
            val stale = pluginFetchedFrom != plugin || System.currentTimeMillis() - pluginFetchedAt > info.cacheMs || pluginItems.isEmpty()
            if (stale) {
                pluginItems = WallpaperPlugins.fetch(ctx, plugin).filter { it.supported }
                pluginFetchedAt = System.currentTimeMillis()
                pluginFetchedFrom = plugin
            }
            val current = WallpaperStore.currentKey(ctx)
            val choices = pluginItems.filter { "plugin:${plugin.packageName}:${it.uri}" != current }.ifEmpty { pluginItems }
            var shown: android.graphics.Bitmap? = null
            for (item in choices.shuffled().take(3)) {
                val bytes = WallpaperPlugins.picture(ctx, item) ?: continue
                shown = WallpaperStore.importBytes(ctx, bytes, "plugin:${plugin.packageName}:${item.uri}") ?: continue
                break
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (shown == null) {
                    if (announce) toast(getString(R.string.plugin_nothing, info.name))
                    return@runOnUiThread
                }
                backdrop.preview = null
                backdrop.wallpaper = shown
                lastSlideAt = System.currentTimeMillis()
                if (state.settings.backdrop != Backdrop.WALLPAPER) updateSettings { it.copy(backdrop = Backdrop.WALLPAPER) }
                applyAccent()
                if (announce) { toast(getString(R.string.plugin_set, info.name)); if (panel.isOpen) panel.refresh() }
            }
        }
    }

    // ---------------------------------------------------------------- shelves

    private fun renderShelves() {
        val restore = if (panel.isOpen) null else focusedIdentity() ?: lastCard
        // Removing the shelves hands focus to the top bar; a card that had focus must get it back.
        val cardHadFocus = window.currentFocus is FocusCard
        val firstRender = !userInteracted && navRows.isEmpty()
        navRows.clear()
        shelvesContent.removeAllViews()
        val nextBuilt = HashMap<String, BuiltRow>()
        // Anything that changes how every card looks: the settings, and the screen they are laid out on.
        val look = "${state.settings.hashCode()}:${resources.configuration.screenWidthDp}x${resources.configuration.screenHeightDp}:${state.hidden.hashCode()}"
        fun keyOf(app: LaunchableApp?) = app?.renderKey ?: "-"

        val byPackage = apps.associateBy { it.packageName }
        // Each row has its own size: Auto (the global Card size), a size of its own, or Fit.
        fun sizeFor(kind: RowKind, count: Int): Triple<Int, Int, Int> {
            val n = perRow(kind, count)
            val (w, h) = cardSizeDp(n)
            return Triple(dp(w), dp(h), dp(gapDp(n)))
        }

        val settings = state.settings
        val split = settings.rowsPlace == RowsPlace.SPLIT
        // Split: Continue watching leads, up top; every other row keeps its order at the bottom.
        val order = if (split && rowShown(RowKind.CONTINUE)) listOf(RowKind.CONTINUE) + (settings.rowOrder - RowKind.CONTINUE) else settings.rowOrder
        var splitAt = -1
        for (kind in order) {
        // Under Control Room, Now Line or Hive, favourites and inputs are the layout's own sources.
        if (homeStage != null && (kind == RowKind.FAVOURITES || kind == RowKind.INPUTS)) continue
        if (split && splitAt < 0 && navRows.isNotEmpty()) splitAt = shelvesContent.childCount
        // Space the user left above this row (Move up or down the screen): a spacer of its own, so rows are reused as built.
        if (rowShown(kind) && kind != RowKind.WIDGETS) {
            shelvesContent.addView(View(this).apply { tag = GAP_TAG + kind.name },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(settings.rowGaps[kind] ?: 0)))
        }
        when (kind) {
            RowKind.FAVOURITES -> if (settings.showFavourites) reuseRow("fav|$look|${favouritesShown().joinToString { keyOf(byPackage[it]) }}|${apps.isEmpty()}", nextBuilt) {
                val favouriteCards = favouritesShown().mapNotNull { byPackage[it] }.map { appCard(it, RowKind.FAVOURITES) }
                val addCard = AddCard(this).apply {
                    setOnClickListener { openFavouritesPicker(asRoot = true) }
                    setOnLongClickListener { openRowSettings(this); true }
                    setOnFocusChangeListener { view, focused -> onCardFocus(view as FocusCard, focused) }
                }.takeIf { settings.style.addCard || favouriteCards.isEmpty() && !settings.showAllApps }
                val cards = favouriteCards + listOfNotNull(addCard)
                if (cards.isNotEmpty()) {
                    val (w, h, g) = sizeFor(kind, cards.size)
                    addShelf(getString(R.string.row_favourites), kind, cards, w, h, g)
                }
            }
            RowKind.CONTINUE -> if (settings.showContinue && watchingShown.isNotEmpty()) reuseRow("cw|$look|${watchingShown.hashCode()}|${watchingShown.joinToString { keyOf(it.packageName?.let(byPackage::get)) }}", nextBuilt) {
                val shown = watchingShown
                val info = settings.style.watch
                val (w, h, g) = sizeFor(kind, shown.size)
                val cards = shown.map { item ->
                    val app = item.packageName?.let { byPackage[it] }
                    WatchCard(this, item, info, app?.art?.banner ?: app?.art?.icon, app?.label).apply {
                        setOnClickListener { resume(item) }
                        setOnLongClickListener { openRowSettings(this); true }
                        setOnFocusChangeListener { view, focused -> onCardFocus(view as FocusCard, focused) }
                    }
                }
                if (info.layout == WatchLayout.CARD) {
                    // Wide cards: the row's card size, artwork filling each one.
                    addShelf(getString(R.string.row_continue), kind, cards, w, h, g)
                } else if (info.layout == WatchLayout.FULL) {
                    // Full art: two and a half big 16:9 cards across, so the next show peeks in from the edge.
                    val usable = resources.configuration.screenWidthDp - sideDp() * 2
                    val fullW = dp((usable - gapDp(3) * 2) / 2.5f)
                    addShelf(getString(R.string.row_continue), kind, cards, fullW, fullW * 9 / 16, g)
                } else {
                    // Monet-style pills: round ends, artwork with progress, show and episode beside it.
                    val fit = settings.style.row(kind).size == RowSize.FIT
                    val usable = resources.configuration.screenWidthDp - sideDp() * 2
                    val pillW = if (fit) {
                        val n = shown.size.coerceIn(2, 5)
                        dp((usable - gapDp(n) * (n - 1)).toFloat() / n)
                    } else (w * 1.45f).toInt().coerceAtLeast(dp(300))
                    addShelf(getString(R.string.row_continue), kind, cards, pillW, dp(PILL_H_DP), g)
                }
                loadWatchArt(cards)
            }
            RowKind.INPUTS -> if (settings.showInputs) {
                val ports = TvInputs.hdmi(this)
                reuseRow("in|$look|$ports|${ports.joinToString { state.customArt[inputArtKey(it)]?.stored().orEmpty() }}", nextBuilt) {
                // Monet's HDMI Source tile, one card per HDMI port (the Xbox names itself over CEC).
                val inputCards = ports.map { input ->
                    val custom = state.customArt[inputArtKey(input)]
                    InputCard(this, input, custom?.let { inputArt(it) }, glyph = custom is CustomArt.PackResource && custom.packageName == packageName).apply {
                        setOnClickListener { switchInput(input) }
                        setOnLongClickListener { openInputOptions(this); true }
                        setOnFocusChangeListener { view, focused -> onCardFocus(view as FocusCard, focused) }
                    }
                }
                if (inputCards.isNotEmpty()) {
                    val (w, h, g) = sizeFor(kind, inputCards.size)
                    addShelf(getString(R.string.row_inputs), kind, inputCards, w, h, g)
                }
                }
            }
            RowKind.MY_1, RowKind.MY_2, RowKind.MY_3, RowKind.MY_4, RowKind.MY_5, RowKind.MY_6 -> MyRows.get(this, kind)?.let { row ->
                val shown = row.apps.filter { it in byPackage && it !in state.hidden }
                if (shown.isNotEmpty()) reuseRow("my|${kind.name}|$look|${row.name}|${shown.joinToString { keyOf(byPackage[it]) }}", nextBuilt) {
                    val cards = shown.mapNotNull { byPackage[it] }.map { appCard(it, kind) }
                    val (w, h, g) = sizeFor(kind, cards.size)
                    addShelf(row.name, kind, cards, w, h, g)
                }
            }
            RowKind.RECENT -> if (settings.showRecents && state.recents.isNotEmpty()) reuseRow("rec|$look|${state.recents.joinToString { keyOf(byPackage[it]) }}", nextBuilt) {
                val recentCards = state.recents.mapNotNull { byPackage[it] }.map { appCard(it, RowKind.RECENT) }
                if (recentCards.isNotEmpty()) {
                    val (w, h, g) = sizeFor(kind, recentCards.size)
                    addShelf(getString(R.string.row_recent), kind, recentCards, w, h, g)
                }
            }
            RowKind.CHANNELS -> if (settings.showChannels) {
                // One row per app channel, Google TV style: wide artwork cards, the title beneath.
                val info = WatchInfo(layout = WatchLayout.CARD, episode = true, timeLeft = false, doneBy = false, progress = true, appName = false)
                for (ch in channels) reuseRow("ch|$look|${ch.hashCode()}|${keyOf(byPackage[ch.packageName])}", nextBuilt) {
                    val app = byPackage[ch.packageName]
                    val cards = ch.items.map { item ->
                        WatchCard(this, item, info, app?.art?.banner ?: app?.art?.icon, app?.label, RowKind.CHANNELS).apply {
                            tag = ch
                            setOnClickListener { resume(item) }
                            setOnLongClickListener { openRowSettings(this); true }
                            setOnFocusChangeListener { view, focused -> onCardFocus(view as FocusCard, focused) }
                        }
                    }
                    val (w, h, g) = sizeFor(kind, cards.size)
                    addShelf(channelTitle(ch), kind, cards, w, h, g)
                    loadWatchArt(cards)
                }
            }
            // Widgets are never a row: they sit in the hub above the rows, or free (renderFreeWidgets).
            RowKind.WIDGETS -> Unit
            RowKind.ALL_APPS -> if (settings.showAllApps) reuseRow("all|$look|${foldersKey()}|${looseApps().joinToString { it.renderKey }}", nextBuilt) {
                val n = allAppsPerRow()
                val (w, h) = cardSizeDp(n)
                addAllApps(dp(w), dp(h), dp(gapDp(n)))
            }
        }
        }
        // Split: the open space after the first row, sized by fitSplit() once the rows are laid out.
        if (split && splitAt in 1 until shelvesContent.childCount) shelvesContent.addView(View(this).apply { tag = SPLIT_TAG },
            splitAt, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0))

        builtRows = nextBuilt
        renderFreeWidgets()
        if (homeStage != null) {
            renderStage(focus = firstRender && !rowsPage)
            // Rows page up: if this build left it no rows, applyHomeLayout() goes back to the layout.
            if (rowsPage) applyHomeLayout(state.settings)
            if (!rowsPage || panel.isOpen) return
            // The rows page is up: keep focus on its rows, as Rows does after a rebuild.
            val now = window.currentFocus
            if (now == null || !now.isAttachedToWindow || !now.isShown) (cardFor(restore) ?: pageRows().firstOrNull()?.cards?.firstOrNull())?.requestFocus()
            return
        }

        if (apps.isEmpty()) {
            showInfoText(getString(R.string.info_empty_title), getString(R.string.info_empty_meta), eyebrow = "")
        }

        if (firstRender && intro?.isPlaying != true) riseRows(gentle = false)

        if (panel.isOpen) return
        val target = when {
            firstRender -> navRows.firstOrNull { it.anchor !== widgetLayer }?.cards?.firstOrNull()
            else -> cardFor(restore)
        } ?: navRows.firstOrNull { it.anchor !== widgetLayer }?.cards?.firstOrNull() ?: navRows.firstOrNull()?.cards?.firstOrNull() ?: customiseButton
        val current = window.currentFocus
        if (firstRender || cardHadFocus || current == null || !current.isAttachedToWindow || current is FocusCard) {
            target.requestFocus()
        }
    }

    /** The views and focus rows one row of the home was built into, for reuse while its content stays the same. */
    private class BuiltRow(val views: List<View>, val rows: List<NavRow>)

    /** Rows of the last render, by a key of everything they show. */
    private var builtRows = HashMap<String, BuiltRow>()

    /**
     * Adds the row last built under [key] when there is one, else builds it.
     * A render happens for every change anywhere on Home (a channel updating,
     * Continue Watching arriving); rebuilding every card each time is what
     * kept a slow TV's icons from showing for seconds after it woke.
     */
    private inline fun reuseRow(key: String, next: HashMap<String, BuiltRow>, build: () -> Unit) {
        val old = builtRows[key]
        if (old != null && old.views.isNotEmpty() && old.views.all { it.parent == null }) {
            old.views.forEachIndexed { i, view ->
                val lp = view.layoutParams as LinearLayout.LayoutParams
                // Only a row's first view is spaced from the row above, and the first row from nothing.
                if (i == 0) lp.topMargin = if (navRows.isNotEmpty()) dp(state.settings.rowSpacing.dp) else 0
                shelvesContent.addView(view, lp)
            }
            navRows += old.rows
            next[key] = old
            // A reused row keeps the cards it was built with: any still showing the app's
            // logo because its poster did not arrive (no network yet after the TV woke)
            // try again, instead of waiting for the app to change its list.
            old.rows.flatMap { it.cards }.filterIsInstance<WatchCard>().filter { it.showArt == null }.takeIf { it.isNotEmpty() }?.let { loadWatchArt(it) }
            return
        }
        val firstView = shelvesContent.childCount
        val firstRow = navRows.size
        build()
        if (shelvesContent.childCount > firstView) {
            next[key] = BuiltRow((firstView until shelvesContent.childCount).map { shelvesContent.getChildAt(it) }, navRows.subList(firstRow, navRows.size).toList())
        }
    }

    private fun addAllApps(cardW: Int, cardH: Int, gap: Int) {
        val visible = looseApps()
        val folders = Folders.all(this)
        if (visible.isEmpty() && folders.isEmpty()) return
        val label = getString(R.string.row_all_apps_count, allAppsShown().size)
        if (!state.settings.allAppsGrid) {
            addShelf(label, RowKind.ALL_APPS, folders.map { folderCard(it, RowKind.ALL_APPS) } + visible.map { appCard(it, RowKind.ALL_APPS) }, cardW, cardH, gap)
            return
        }
        val title: View = if (state.settings.style.row(RowKind.ALL_APPS).title) shelfTitle(label) else View(this)
        val columns = allAppsPerRow()
        // Frosted: the grid gathers on one glass panel that reaches a little past the cards on each
        // side, so every card stays lined up with the rows above it.
        val panel = state.settings.gridPanel
        val frost = panel != GridPanel.NONE
        val pad = if (frost) dp(FROST_PAD_DP) else 0
        val holder: LinearLayout = if (!frost) shelvesContent else LinearLayout(this).apply {
            tag = GRID_PANEL_TAG
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(18), 0, dp(14))
            background = gridPanelBackground(panel)
            shelvesContent.addView(this, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = sidePx() - pad; rightMargin = sidePx() - pad
                if (navRows.isNotEmpty()) topMargin = dp(state.settings.rowSpacing.dp)
            })
        }
        val side = if (frost) pad else sidePx()
        holder.addView(title, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = side + alignShift(minOf(columns, visible.size), cardW, gap)
            if (!frost && navRows.isNotEmpty()) topMargin = dp(state.settings.rowSpacing.dp)
        })
        // Folders first, on lines of their own, so moving an app by a whole row stays a row of apps.
        val lines: List<List<() -> FocusCard>> = folders.map { f -> { folderCard(f, RowKind.ALL_APPS) } }.chunked(columns) +
            visible.map { a -> { appCard(a, RowKind.ALL_APPS) } }.chunked(columns)
        lines.forEachIndexed { index, chunk ->
            val shift = alignShift(chunk.size, cardW, gap)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
                setPadding(side + shift, dp(CARD_PAD_DP), side, dp(CARD_PAD_DP))
            }
            val cards = chunk.map { it() }
            cards.forEachIndexed { i, card ->
                row.addView(card, LinearLayout.LayoutParams(cardW, cardH).apply { if (i > 0) marginStart = gap })
            }
            holder.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            // On a panel the first line scrolls to the panel's top, so its edge and title are never cut.
            navRows += NavRow(RowKind.ALL_APPS, if (index == 0 && frost) holder else if (index == 0 && title.tag == SHELF_TITLE) title else row, cards.toMutableList(), scroller = null)
        }
    }

    private fun addShelf(title: String, kind: RowKind, cards: List<FocusCard>, cardW: Int, cardH: Int, gap: Int) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val style = state.settings.style.row(kind)
        val shift = alignShift(cards.size, cardW, gap)
        if (style.title) container.addView(shelfTitle(title), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = sidePx() + shift
        })
        // Carousel: room after the last card, so even it can slide to the focus position at the left.
        // A row that fits and is centred or right-aligned stays put instead.
        val endPad = if (shift == 0 && style.carousel && cards.size > 1) (resources.displayMetrics.widthPixels - sidePx() - cardW).coerceAtLeast(sidePx()) else sidePx()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPadding(sidePx() + shift, dp(CARD_PAD_DP), endPad, dp(CARD_PAD_DP))
        }
        cards.forEachIndexed { i, card ->
            row.addView(card, LinearLayout.LayoutParams(cardW, cardH).apply { if (i > 0) marginStart = gap })
        }
        val scroller = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipChildren = false
            clipToPadding = false
            isFocusable = false
            addView(row, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        }
        container.addView(scroller, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        shelvesContent.addView(container, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            if (navRows.isNotEmpty()) topMargin = dp(state.settings.rowSpacing.dp)
        })
        navRows += NavRow(kind, container, cards.toMutableList(), scroller)
    }

    /** How far a row of [count] cards moves right to sit centred or right-aligned; 0 when left-aligned or it fills the width. */
    private fun alignShift(count: Int, cardW: Int, gap: Int): Int {
        if (state.settings.rowsAlign == RowsAlign.LEFT || count <= 0) return 0
        val spare = resources.displayMetrics.widthPixels - sidePx() * 2 - (count * cardW + (count - 1) * gap)
        if (spare <= 0) return 0
        return if (state.settings.rowsAlign == RowsAlign.CENTRE) spare / 2 else spare
    }

    private fun appCard(app: LaunchableApp, kind: RowKind): AppCard = AppCard(this, app, kind, state.settings.showNames, plateFor(kind)).apply {
        setOnClickListener { tapCard(app) }
        if (kind == RowKind.FAVOURITES) AppStacks.of(this@LauncherActivity, app.packageName).count { p -> apps.any { it.packageName == p } }.takeIf { it > 0 }?.let { n ->
            addView(tagChip("+$n", sizeSp = 10f), FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(6); rightMargin = dp(6)
            })
        }
        setOnLongClickListener {
            openAppOptions(this)
            true
        }
        setOnFocusChangeListener { view, focused -> onCardFocus(view as FocusCard, focused) }
    }

    private fun onCardFocus(card: FocusCard, focused: Boolean) {
        if (!focused) return
        // Belt and braces: a Home card that gets focus under an open folder hands it straight back.
        if (::folderOverlay.isInitialized && folderOverlay.isOpen) {
            folderOverlay.post { if (folderOverlay.isOpen && !panel.isOpen) folderOverlay.focusTarget().requestFocus() }
            return
        }
        lightTitles(navRows.firstOrNull { r -> r.cards.any { it === card } })
        // Under an open panel (not peeking) a card only gets focus by accident, a widget while
        // the panel swaps pages: it must not replace the card the panel was opened from.
        if (!panel.isOpen || panel.peeking) lastCard = card.kind to cardKey(card)
        updateInfo(card)
        revealCard(card)
        syncHero(card)
    }

    private fun heroWanted(card: FocusCard?) =
        card is WatchCard && card.kind == RowKind.CONTINUE && state.settings.style.watch.hero && state.settings.showHeadline

    /** Where the shelves are scrolling to; the hero is placed against it rather than the mid-animation position. */
    private var shelvesTarget = 0

    /**
     * A show in Continue Watching with focus: the hero rises over the rows above
     * it, from under the top bar to just over the row, and the headline steps
     * aside for it. Anything else with focus: it goes. Too little room (rows set
     * high, or Fill screen) and it stays away, the headline doing the job.
     */
    private fun syncHero(card: FocusCard?) {
        if (!::watchHero.isInitialized) return
        val row = if (heroWanted(card)) navRows.firstOrNull { r -> r.cards.any { it === card } } else null
        if (row == null || card !is WatchCard || panel.isOpen) { hideHero(); return }
        val rect = Rect()
        row.anchor.getDrawingRect(rect)
        shelvesContent.offsetDescendantRectToMyCoords(row.anchor, rect)
        val top = dp(SAFE_Y + TOP_BAR_DP + 12)
        val bottom = shelves.top + rect.top - shelvesTarget - dp(6)
        if (bottom - top < dp(HERO_MIN_DP)) { hideHero(); return }
        (watchHero.layoutParams as FrameLayout.LayoutParams).let {
            val side = sidePx()
            if (it.topMargin != top || it.height != bottom - top || it.leftMargin != side) {
                it.topMargin = top; it.height = bottom - top; it.leftMargin = side; it.rightMargin = side
                watchHero.layoutParams = it
            }
        }
        val app = apps.firstOrNull { it.packageName == card.item.packageName }
        watchHero.show(card.item, card.showArt ?: WatchNext.cachedArt(card.item), watchMeta(card.item), card.heroTone(),
            label = app?.label ?: getString(R.string.info_eyebrow_continue))
        infoBox.animate().alpha(0f).setDuration(Motion.ms(160)).start()
        // The glance line under the top bar says the same show and sat on the hero's top edge.
        if (::glanceText.isInitialized) glanceText.animate().alpha(0f).setDuration(Motion.ms(160)).start()
    }

    private fun hideHero() {
        if (!::watchHero.isInitialized || watchHero.visibility != View.VISIBLE) return
        watchHero.hide()
        infoBox.animate().alpha(1f).setDuration(Motion.ms(200)).start()
        if (::glanceText.isInitialized) glanceText.animate().alpha(1f).setDuration(Motion.ms(200)).start()
    }

    /** The focused row's title at full strength, every other title quiet. */
    private fun lightTitles(row: NavRow?) {
        val lit = row?.let { titleOf(it) }
        for (r in navRows) {
            val title = titleOf(r) ?: continue
            title.animate().alpha(if (title === lit) 1f else SHELF_TITLE_REST).setDuration(200).start()
            (title as? TextView)?.compoundDrawablesRelative?.get(0)?.let { it.alpha = if (title === lit) 255 else 0 }
        }
    }

    private fun titleOf(row: NavRow): View? {
        val anchor = row.anchor
        if (anchor.tag == SHELF_TITLE) return anchor
        if (anchor is ViewGroup) (anchor.getChildAt(0))?.takeIf { it.tag == SHELF_TITLE }?.let { return it }
        // A later grid row: its title is the first row's anchor.
        val first = navRows.firstOrNull { it.kind == row.kind && it.anchor.tag == SHELF_TITLE }
        return first?.anchor
    }

    /** Scrolled down: the top bar steps out of the way, unless it has focus. */
    private fun updateChrome() {
        if (!::topBar.isInitialized) return
        // A row leaving upward is gone before it reaches the fade band. The band alone is not
        // enough: elevated cards draw their plates and shadows past a ScrollView's fading edge,
        // which left a sliver of the row above showing under the headline on real hardware.
        val fade = dp(FADE_DP).toFloat()
        // The fade a leaving row takes: Off is a clean cut, Long a slow one.
        val ramp = when (state.settings.edgeFade) {
            EdgeFade.OFF -> 1f
            EdgeFade.SOFT -> fade
            EdgeFade.LONG -> dp(EdgeFade.LONG.dp).toFloat()
        }
        val focus = window.currentFocus
        val focusedBlock = (0 until shelvesContent.childCount).firstOrNull { i -> focus != null && isInside(focus, shelvesContent.getChildAt(i)) }
        val above = when (state.settings.rowsAbove) {
            RowsAbove.SHOW -> 1f
            RowsAbove.DIM -> 0.35f
            RowsAbove.HIDE -> 0f
        }
        for (i in 0 until shelvesContent.childCount) {
            val block = shelvesContent.getChildAt(i)
            // Not laid out yet: leave it alone (it would read as scrolled off the top).
            if (block.height == 0) continue
            val below = block.bottom - shelves.scrollY - fade
            var a = (below / ramp).coerceIn(0f, 1f)
            // Rows above the focused one, still on screen, follow Rows above.
            if (focusedBlock != null && i < focusedBlock) a = minOf(a, above)
            if (block.alpha != a) block.alpha = a
            // A row part-way faded would be drawn into an offscreen buffer every frame it
            // scrolls. Its own content does not change while the page scrolls, so a
            // hardware layer draws it once and the fade costs only a blend. Rows taller
            // than the screen (the All apps grid) stay unlayered: their texture costs more.
            val layer = if (a > 0f && a < 1f && block.height <= shelves.height) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE
            if (block.layerType != layer) block.setLayerType(layer, null)
        }
        val hide = shelves.scrollY > dp(24) && !topBar.hasFocus()
        val target = if (hide) 0f else 1f
        if (topBar.alpha != target && topBar.tag != target) {
            topBar.tag = target
            topBar.animate().alpha(target).setDuration(220).setInterpolator(Motion.EASE).withEndAction { topBar.tag = null }.start()
            if (::glanceText.isInitialized) glanceText.animate().alpha(target).setDuration(220).start()
        }
    }

    private fun isInside(view: View, ancestor: View): Boolean {
        var v: View? = view
        while (v != null) {
            if (v === ancestor) return true
            v = v.parent as? View
        }
        return false
    }

    private fun focusedIdentity(): Pair<RowKind, String?>? {
        val card = window.currentFocus as? FocusCard ?: return null
        return card.kind to cardKey(card)
    }

    /** What identifies a card across re-renders: its app's package, or its input's id. */
    private fun cardKey(card: FocusCard): String? =
        (card as? AppCard)?.app?.packageName ?: (card as? FolderCard)?.let { Folders.key(it.folder) } ?: (card as? InputCard)?.input?.id ?: (card as? WatchCard)?.let { if (it.kind == RowKind.CHANNELS) "ch:${it.item.id}" else "watch:${it.item.title}" }

    /** The card for (row, package) after a re-render: the same row first, then the same app anywhere. */
    private fun cardFor(identity: Pair<RowKind, String?>?): FocusCard? {
        identity ?: return null
        val (kind, packageName) = identity
        val all = navRows.flatMap { it.cards }
        return all.firstOrNull { it.kind == kind && cardKey(it) == packageName && (packageName != null || it is AddCard) }
            ?: packageName?.let { pkg -> all.firstOrNull { (it as? AppCard)?.app?.packageName == pkg } }
    }

    // ---------------------------------------------------------------- info + backdrop

    private fun updateInfo(card: FocusCard) {
        // Hints off: the meta line says what the card is, not which buttons to press.
        val hints = state.settings.showHints
        val current = moving
        when {
            current != null -> {
                showInfoText(getString(R.string.info_moving_title, current.app.label), getString(R.string.info_moving_meta), eyebrow = getString(R.string.info_eyebrow_favourite))
                backdrop.show(current.app.art)
            }
            card is AppCard -> {
                val eyebrow = getString(when (card.kind) {
                    RowKind.FAVOURITES -> R.string.info_eyebrow_favourite
                    RowKind.CONTINUE -> R.string.info_eyebrow_continue
                    RowKind.INPUTS -> R.string.info_eyebrow_input
                    RowKind.RECENT -> R.string.info_eyebrow_recent
                    RowKind.CHANNELS -> R.string.info_eyebrow_channel
                    RowKind.ALL_APPS -> R.string.info_eyebrow_all_apps
                    RowKind.MY_1, RowKind.MY_2, RowKind.MY_3, RowKind.MY_4, RowKind.MY_5, RowKind.MY_6 -> R.string.info_eyebrow_my_row
                    RowKind.WIDGETS -> R.string.row_widgets
                })
                val type = getString(if (card.app.tvOptimized) R.string.info_tv_app else R.string.info_app)
                showInfoText(card.app.label, if (hints) getString(R.string.info_meta, type, getString(R.string.info_hint)) else type, rowChip(card.kind, eyebrow))
                backdrop.show(card.app.art)
                if (state.settings.accent == AccentMode.APP) setAccent(card.app.art.tint)
            }
            card is FolderCard -> {
                val n = resources.getQuantityString(R.plurals.folder_count, card.shown.size, card.shown.size)
                showInfoText(card.folder.name, if (hints) getString(R.string.folder_info_hint, n) else n, rowChip(card.kind, getString(R.string.folder_eyebrow)))
                backdrop.show(card.shown.firstOrNull()?.art)
            }
            card is WidgetCard -> {
                val hint = getString(if (card.widget == WidgetKind.STATS) R.string.widget_stats_hint else R.string.widget_open_hint)
                showInfoText(Widgets.name(this, card.widget), if (hints) hint else "", rowChip(RowKind.WIDGETS, getString(R.string.row_widgets)))
                backdrop.show(null)
            }
            card is InputCard -> {
                val device = card.input.device ?: getString(R.string.qs_input_meta)
                showInfoText(card.input.label, if (hints) getString(R.string.info_input_meta, device) else device, rowChip(RowKind.INPUTS, getString(R.string.info_eyebrow_input)))
                backdrop.show(null)
            }
            card is WatchCard && card.kind == RowKind.CHANNELS -> {
                val app = card.item.packageName?.let { pkg -> apps.firstOrNull { it.packageName == pkg } }
                showInfoText(card.item.title, listOfNotNull(card.item.episodeTitle, app?.label, if (hints) getString(R.string.info_channel_hint) else null).joinToString(" \u00B7 "),
                    channelName(card))
                backdrop.show((card.showArt ?: WatchNext.cachedArt(card.item))?.let { AppChannels.backdrop(it) } ?: app?.art)
            }
            card is WatchCard -> {
                showInfoText(card.item.title, watchMeta(card.item), rowChip(RowKind.CONTINUE, getString(R.string.info_eyebrow_continue)))
                val art = card.showArt ?: WatchNext.cachedArt(card.item)
                val owner = apps.firstOrNull { it.packageName == card.item.packageName }?.art
                backdrop.show(if (art != null) CardArt(null, null, owner?.tint ?: 0xFF11161B.toInt(), art, ArtSource.APP) else owner)
            }
            card is AddCard -> showInfoText(getString(R.string.info_add_title), getString(R.string.info_add_meta),
                eyebrow = rowChip(RowKind.FAVOURITES, getString(R.string.info_eyebrow_favourite)))
        }
    }

    /** The row's name for the chip over the title, or none when the row already shows that name above its cards. */
    private fun rowChip(kind: RowKind, name: String): String = if (state.settings.style.row(kind).title) "" else name

    private fun showInfoText(title: String, meta: String, eyebrow: String) {
        val changed = infoTitle.text.toString() != title
        infoEyebrow.text = eyebrow.uppercase(Locale.getDefault())
        railName.text = title
        railMeta.text = listOf(eyebrow, meta).filter { it.isNotEmpty() }.joinToString(" \u00B7 ")
        infoEyebrow.visibility = when {
            !Look.current.mono || hubHeadline || Look.current.rail -> View.GONE
            eyebrow.isEmpty() -> View.INVISIBLE
            else -> View.VISIBLE
        }
        fitTitle(title)
        infoMeta.text = meta
        // A new name slides in from the left and fades up.
        if (changed && infoBox.isLaidOut) {
            infoBox.animate().cancel()
            infoBox.alpha = 0.15f
            infoBox.translationX = -dp(Look.current.slideDp).toFloat()
            infoBox.animate().alpha(1f).translationX(0f).setDuration(Look.current.focusMs + 40).setInterpolator(Motion.EASE).start()
        }
    }

    /**
     * The focused app's name as large as fits: 44sp on one line, else the
     * largest size down to 30sp on one line, else two lines at 30sp. Measured,
     * not auto-sized, so the size is chosen once and never animates.
     */
    private fun fitTitle(title: String) {
        val width = dp(INFO_WIDTH_DP).toFloat()
        val paint = Paint().apply { typeface = Voice.display; letterSpacing = -0.035f }
        var size = TITLE_MAX_SP
        while (size > TITLE_MIN_SP) {
            paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, resources.displayMetrics)
            if (paint.measureText(title) <= width) break
            size -= 2f
        }
        infoTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, size.coerceAtLeast(TITLE_MIN_SP))
        infoTitle.text = title
    }

    // ---------------------------------------------------------------- remote

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Any key skips the start-up intro, and is not passed on to Home.
        intro?.takeIf { it.isPlaying }?.let { if (event.action == KeyEvent.ACTION_DOWN) it.skip(); return true }
        if (event.action == KeyEvent.ACTION_DOWN) {
            userInteracted = true
            lastKeyAt = SystemClock.uptimeMillis()
            armIdleTidy()
            if (::perfWatch.isInitialized) perfWatch.moved()
            // A press may bring the Widgets row on screen: refresh once things settle, so a Stats
            // widget scrolled into view starts ticking at once rather than at the next minute.
            if (!paused) { widgetsMinute = -1L; ticker.removeCallbacks(widgetTick); ticker.postDelayed(widgetTick, 450) }
        }
        KeyRemap.learner?.let { learn ->
            if (KeyRemap.learnable(event.keyCode) && event.keyCode != KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) learn(event)
                return true
            }
        }
        val direction = direction(event.keyCode)
        // The update card is on top of everything: it takes keys first.
        if (::updatePrompt.isInitialized && updatePrompt.isOpen) {
            if (updatePrompt.handleKey(event)) return true
            if (event.keyCode == KeyEvent.KEYCODE_SETTINGS || event.keyCode == KeyEvent.KEYCODE_MENU) return true
            return super.dispatchKeyEvent(event)
        }
        if (::searchSheet.isInitialized && searchSheet.isOpen) {
            if (searchSheet.handleKey(event)) return true
            return super.dispatchKeyEvent(event)
        }
        if (::liveGuide.isInitialized && liveGuide.isOpen) {
            if (liveGuide.handleKey(event)) return true
            return super.dispatchKeyEvent(event)
        }
        // An open folder keeps every key but the options panel's: focus never leaves it.
        if (::folderOverlay.isInitialized && folderOverlay.isOpen && !panel.isOpen) {
            if (folderOverlay.handleKey(event)) return true
            return super.dispatchKeyEvent(event)
        }
        if (::stackTray.isInitialized && stackTray.isOpen) {
            if (stackTray.handleKey(event)) return true
            return super.dispatchKeyEvent(event)
        }
        // Down on a stacked favourite opens its stack.
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && !panel.isOpen && !quick.isOpen && moving == null && movingRow == null) {
            (window.currentFocus as? AppCard)?.takeIf { it.kind == RowKind.FAVOURITES }?.let { card ->
                val members = AppStacks.of(this, card.app.packageName).mapNotNull { p -> apps.firstOrNull { it.packageName == p } }
                if (members.isNotEmpty()) {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) stackTray.open(card.app.label, members, plateFor(RowKind.FAVOURITES), card)
                    return true
                }
            }
        }
        if (setup.isOpen) {
            if (setup.handleKey(event)) return true
            if (event.keyCode == KeyEvent.KEYCODE_SETTINGS || event.keyCode == KeyEvent.KEYCODE_MENU) return true
            return super.dispatchKeyEvent(event)
        }
        if (event.keyCode == KeyEvent.KEYCODE_SETTINGS) {
            // The remote's Settings key opens our sheet while Home is in front.
            if (event.action == KeyEvent.ACTION_UP) {
                if (quick.isOpen) quick.close() else { if (panel.isOpen) panel.close(); openQuickSettings(fromButton = false) }
            }
            return true
        }
        if (quick.isOpen) {
            if (direction != null) {
                if (event.action == KeyEvent.ACTION_DOWN) quick.move(direction)
                return true
            }
            val handled = super.dispatchKeyEvent(event)
            if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
                event.keyCode == KeyEvent.KEYCODE_VOLUME_MUTE) quick.postDelayed({ quick.syncVolume() }, 120)
            return handled
        }
        if (panel.isOpen) {
            // Peeking: any key brings the menu back (and does nothing else).
            if (panel.peeking) {
                if (event.action == KeyEvent.ACTION_DOWN) peek(false)
                return true
            }
            val peekKey = event.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || event.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY
            if (staged && (peekKey || (direction == View.FOCUS_LEFT && panel.leftIsFree()))) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) peek(true)
                return true
            }
            if (direction != null) {
                if (event.action == KeyEvent.ACTION_DOWN) panel.move(direction)
                return true
            }
            return super.dispatchKeyEvent(event)
        }
        placing?.let {
            if (direction != null) {
                if (event.action == KeyEvent.ACTION_DOWN) placeStep(direction, fast = event.repeatCount > 2)
                return true
            }
            if (isSelectKey(event.keyCode)) {
                if (event.action == KeyEvent.ACTION_UP) placeOk()
                return true
            }
        }
        movingRow?.let {
            if (direction != null) {
                if (event.action == KeyEvent.ACTION_DOWN && (direction == View.FOCUS_UP || direction == View.FOCUS_DOWN)) moveRow(direction)
                return true
            }
            if (isSelectKey(event.keyCode)) {
                if (event.action == KeyEvent.ACTION_UP) finishRowMove()
                return true
            }
        }
        moving?.let {
            if (direction != null) {
                if (event.action == KeyEvent.ACTION_DOWN) moveFavourite(direction)
                return true
            }
            if (isSelectKey(event.keyCode)) {
                if (event.action == KeyEvent.ACTION_UP) finishMove()
                return true
            }
        }
        if (direction != null) {
            if (event.action == KeyEvent.ACTION_DOWN) navigate(window.currentFocus, direction)
            // The home always decides; nothing falls through to Android's geometric search.
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_MENU) {
            // Menu edits what you are looking at; held, it opens the whole screen's page.
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) menuHeld = false
                else if (!menuHeld) { menuHeld = true; openScreenPage(window.currentFocus) }
            }
            if (event.action == KeyEvent.ACTION_UP && !menuHeld) editFocused(window.currentFocus)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun direction(keyCode: Int): Int? = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT
        KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
        KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
        else -> null
    }

    /**
     * One of Android's settings pages (Wi-Fi, Bluetooth). A TV without that page (some have
     * no Bluetooth page of their own) gets Android's main Settings, else a short note.
     */
    private fun openSystemPage(action: String) {
        for (candidate in listOf(action, Settings.ACTION_SETTINGS)) {
            try { startActivity(Intent(candidate)); return } catch (_: ActivityNotFoundException) { } catch (_: SecurityException) { }
        }
        toast(getString(R.string.qs_unavailable))
    }

    private fun isSelectKey(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER

    /**
     * One arrow on the home. Left/Right stay in the row and stop at its ends;
     * Up/Down go to the neighbouring row's card nearest on screen and stop at
     * the last row; Up from the first row goes to Customise, Down from there
     * comes back to the card you left.
     */
    internal fun navigate(focused: View?, direction: Int) {
        // The status capsule's buttons, left to right; hidden ones are skipped.
        val bar = listOf(statusIcons.networkButton, statusIcons.bluetoothButton, profileButton, searchButton, quickButton, customiseButton)
            .filter { it.visibility == View.VISIBLE && (it.parent as? View)?.visibility != View.GONE }
        val at = bar.indexOfFirst { it === focused }
        homeStage?.takeIf { !rowsPage }?.let { st ->
            if (at < 0) {
                // Up off the top of the layout goes to the top bar, as from the first row; Down
                // off its bottom to the rows below, when they are on.
                if (!st.move(focused, direction)) when (direction) {
                    View.FOCUS_UP -> (bar.lastOrNull() ?: customiseButton).requestFocus()
                    View.FOCUS_DOWN -> if (rowsBelowOn()) showRowsPage(true, from = focused)
                }
                return
            }
            if (direction == View.FOCUS_DOWN) { st.entry()?.requestFocus(); return }
        }
        if (at >= 0) {
            val back = (cardFor(lastCard) ?: navRows.firstOrNull()?.cards?.firstOrNull())
            when (direction) {
                // With the top bar at the bottom, the cards are above it.
                View.FOCUS_DOWN -> if (!state.settings.topBarPlace.bottom) back?.requestFocus()
                View.FOCUS_UP -> if (state.settings.topBarPlace.bottom) back?.requestFocus()
                View.FOCUS_LEFT -> bar.getOrNull(at - 1)?.requestFocus()
                View.FOCUS_RIGHT -> bar.getOrNull(at + 1)?.requestFocus()
            }
            return
        }
        val card = focused as? FocusCard
        val rowIndex = navRows.indexOfFirst { row -> row.cards.any { it === card } }
        if (card == null || rowIndex < 0) {
            (navRows.firstOrNull()?.cards?.firstOrNull() ?: customiseButton).requestFocus()
            return
        }
        val row = navRows[rowIndex]
        val col = row.cards.indexOf(card)
        // Free widgets can sit on two lines (a Scores widget under the clock): Up and Down go
        // to the widget above or below before leaving them.
        if (row.anchor === widgetLayer && (direction == View.FOCUS_UP || direction == View.FOCUS_DOWN)) {
            stackedWidget(row, card, direction == View.FOCUS_DOWN)?.let { it.requestFocus(); return }
        }
        when (direction) {
            View.FOCUS_LEFT -> (row.cards.getOrNull(col - 1) ?: row.cards.lastOrNull()?.takeIf { carousel(row) })?.requestFocus()
            View.FOCUS_RIGHT -> (row.cards.getOrNull(col + 1) ?: row.cards.firstOrNull()?.takeIf { carousel(row) })?.requestFocus()
            View.FOCUS_UP -> if (rowIndex == 0) {
                    // The layout's rows page: Up off the first row goes back to the layout.
                    if (rowsPage) showRowsPage(false) else if (!state.settings.topBarPlace.bottom) customiseButton.requestFocus()
                }
                else navRows[rowIndex - 1].let { above -> (if (above.anchor === widgetLayer) lowestNear(above, card) else nearest(above, card))?.requestFocus() }
            View.FOCUS_DOWN -> navRows.getOrNull(rowIndex + 1)?.let { nearest(it, card)?.requestFocus() }
                ?: if (state.settings.topBarPlace.bottom) customiseButton.requestFocus() else Unit
        }
    }

    /** The free widget straight below (or above) [from]: overlapping it across, nearest first. */
    private fun stackedWidget(row: NavRow, from: View, down: Boolean): FocusCard? {
        val a = IntArray(2).also { from.getLocationInWindow(it) }
        return row.cards.filter { it !== from }.mapNotNull { c ->
            val b = IntArray(2).also { c.getLocationInWindow(it) }
            val across = b[0] < a[0] + from.width && a[0] < b[0] + c.width
            val gap = if (down) b[1] - (a[1] + from.height / 2) else (a[1] + from.height / 2) - (b[1] + c.height)
            if (across && gap > 0) c to gap else null
        }.minByOrNull { it.second }?.first
    }

    /** Up into the free widgets: of those nearest across, the lowest, so a widget under the clock is reached first. */
    private fun lowestNear(row: NavRow, from: View): FocusCard? {
        val x = centreX(from)
        val best = row.cards.minOfOrNull { kotlin.math.abs(centreX(it) - x) } ?: return null
        return row.cards.filter { kotlin.math.abs(centreX(it) - x) <= best + dp(48) }
            .maxByOrNull { IntArray(2).also { l -> it.getLocationInWindow(l) }[1] }
    }

    private fun nearest(row: NavRow, from: View): FocusCard? {
        val x = centreX(from)
        return row.cards.minByOrNull { kotlin.math.abs(centreX(it) - x) }
    }

    private fun centreX(view: View): Int {
        val location = IntArray(2)
        view.getLocationInWindow(location)
        return location[0] + view.width / 2
    }

    /**
     * Glass: the look's card colour at two thirds, a soft light from the top edge and a bright
     * rim, like a pane of frosted glass. Clear: only a faint dark tint and a hairline edge, so
     * the wallpaper shows through almost untouched.
     */
    private fun gridPanelBackground(panel: GridPanel): android.graphics.drawable.Drawable {
        val r = dp(28).toFloat()
        fun pane(fill: IntArray, rim: Int) = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, fill).apply {
            cornerRadius = r
            setStroke(dp(1), rim)
        }
        return when (panel) {
            GridPanel.CLEAR -> pane(intArrayOf(0x2605080B, 0x2605080B), 0x33FFFFFF)
            else -> android.graphics.drawable.LayerDrawable(arrayOf(
                pane(intArrayOf(Palette.glass(0x80), Palette.glass(0x99)), 0x4DFFFFFF),
                // Frost: a faint white haze over it, brightest at the top edge and gone by a third of the way down.
                android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0x2EFFFFFF, 0x0FFFFFFF, 0x0AFFFFFF)).apply { cornerRadius = r },
            ))
        }
    }

    /**
     * Split rows: the open space between the first row and the rest grows until the rows exactly
     * fill the screen, so the rest sit on the bottom edge and nothing scrolls. Rows too tall for
     * the screen leave no gap and scroll as Fill does.
     */
    private fun fitSplit() {
        val gap = shelvesContent.findViewWithTag<View>(SPLIT_TAG) ?: return
        val want = (shelves.height - (shelvesContent.height - gap.height)).coerceAtLeast(0)
        if (kotlin.math.abs(gap.layoutParams.height - want) <= 1) return
        gap.layoutParams = gap.layoutParams.apply { height = want }
    }

    /** Lines the focused card's row up under the info area, and scrolls a shelf so the card shows whole. */
    private fun revealCard(card: FocusCard) {
        val row = navRows.firstOrNull { r -> r.cards.any { it === card } } ?: return
        // Free widgets float where they were put: nothing scrolls to them.
        if (row.anchor === widgetLayer) return
        // A grid on a panel: every line scrolls to the panel's top while the whole panel fits,
        // so its edge and title are never cut. A panel taller than the screen goes line by line.
        val anchor = if (row.kind != RowKind.ALL_APPS) row.anchor
            else shelvesContent.findViewWithTag<View>(GRID_PANEL_TAG)?.takeIf { it.height <= shelves.height } ?: row.anchor
        val rect = Rect()
        anchor.getDrawingRect(rect)
        shelvesContent.offsetDescendantRectToMyCoords(anchor, rect)
        val maxScroll = (shelvesContent.height - shelves.height).coerceAtLeast(0)
        // The row's top lands just under the fade band, where the first row sits unscrolled.
        // With the hero, or Glide, the rows above stay where they are: scroll only as far as the row needs.
        val targetY = if (heroWanted(card) || state.settings.scrollMode == ScrollMode.GLIDE) {
            val current = shelves.scrollY
            when {
                rect.top - dp(FADE_DP) < current -> rect.top - dp(FADE_DP)
                rect.bottom > current + shelves.height -> rect.bottom - shelves.height
                else -> current
            }.coerceIn(0, maxScroll)
        } else if (anchor !== row.anchor) {
            // The panel: its top under the fade band if it all fits there, else its bottom on the screen's edge.
            maxOf(rect.top - dp(FADE_DP), rect.bottom - shelves.height).coerceIn(0, maxScroll)
        } else (rect.top - dp(FADE_DP)).coerceIn(0, maxScroll)
        shelvesTarget = targetY
        animateScroll(shelves, "scrollY", targetY)

        val scroller = row.scroller ?: return
        val margin = sidePx()
        val left = card.left
        val right = card.right
        val view = scroller.scrollX
        val visibleWidth = scroller.width
        val target = when {
            // Carousel: the focused card always sits at the row's start; the row moves, not the focus.
            carousel(row) -> left - margin
            left - margin < view -> left - margin
            right + margin > view + visibleWidth -> right + margin - visibleWidth
            else -> return
        }
        val maxX = ((scroller.getChildAt(0)?.width ?: 0) - visibleWidth).coerceAtLeast(0)
        animateScroll(scroller, "scrollX", target.coerceIn(0, maxX))
    }

    /** A row set to Carousel in its row settings (a one-card row has nothing to carry round). */
    private fun carousel(row: NavRow) = row.cards.size > 1 && state.settings.style.row(row.kind).carousel

    /** The scroll running on each view and axis: a new key press takes it over instead of racing it. */
    private val scrolls = HashMap<Pair<View, String>, Pair<ObjectAnimator, Int>>()

    private fun animateScroll(view: View, property: String, target: Int) {
        val key = view to property
        val (running, heading) = scrolls[key] ?: (null to 0)
        if (running != null && running.isRunning) {
            // Already heading there: let it finish rather than restart the curve.
            if (heading == target) return
            running.cancel()
        }
        val current = if (property == "scrollY") view.scrollY else view.scrollX
        if (current == target) { scrolls.remove(key); return }
        if (Motion.off) { if (property == "scrollY") view.scrollY = target else view.scrollX = target; return }
        // A press that lands mid-scroll continues from where the row is, a little quicker,
        // so a held D-pad glides instead of restarting a 320 ms ease on every card.
        val dur = if (running != null && running.isRunning) 220L else 320L
        val anim = ObjectAnimator.ofInt(view, property, current, target).apply {
            duration = dur
            interpolator = if (dur < 320L) DecelerateInterpolator(1.6f) else Motion.EASE
        }
        // Dropped when done, so a row rebuilt later is not held here.
        anim.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (scrolls[key]?.first === animation) scrolls.remove(key)
            }
        })
        scrolls[key] = anim to target
        anim.start()
    }

    // ---------------------------------------------------------------- launch + actions

    private fun switchInput(input: HdmiInput) {
        if (AppLock.isLocked(this, AppLock.inputKey(input.id))) { askPin(input.label) { openInput(input) }; return }
        openInput(input)
    }

    private fun openInput(input: HdmiInput) {
        try {
            startActivity(TvInputs.intent(this, input.id), launchOptions())
            returningFromApp = true
        } catch (_: ActivityNotFoundException) {
            toast(getString(R.string.qs_unavailable))
        } catch (_: SecurityException) {
            toast(getString(R.string.qs_unavailable))
        }
    }

    /** Set when Home hands over to an app or input, so the rows slide back in on return. */
    private var returningFromApp = false

    /**
     * Rows rise into place one after another: fully on the first paint, a shorter
     * lift on the way back from an app. Off: rows just appear.
     */
    private fun riseRows(gentle: Boolean, preview: Boolean = false) {
        if (Motion.off || (gentle && !Motion.full) || (panel.isOpen && !preview)) return
        val feel = Motion.feel
        val lift = dp(if (gentle) feel.liftDp / 2 else feel.liftDp).toFloat()
        for (i in 0 until shelvesContent.childCount) {
            shelvesContent.getChildAt(i).apply {
                if (height == 0 && gentle) return@apply
                animate().cancel()
                alpha = 0f
                translationY = lift
                animate().alpha(1f).translationY(0f)
                    .setStartDelay(if (gentle) 40L + i * (feel.staggerMs * 5 / 7) else 80L + i * feel.staggerMs)
                    .setDuration(if (gentle) feel.riseMs * 73 / 100 else feel.riseMs).setInterpolator(feel.riseCurve)
                    .withEndAction { updateChrome() }.start()
            }
        }
    }

    /** Customise › Look › App opening, from the focused card; nothing when animations are off. */
    private fun launchOptions(): android.os.Bundle? = LaunchMotion.options(this, launchFrom())

    /** What an app opens from: the focused Home card, or a source tile in Control Room, Now Line or Hive. Never a menu row. */
    private fun launchFrom(): View? = window.currentFocus?.takeIf { it is FocusCard || it is SourceTile }

    /** Cover, while it is on screen: taken away once Home is out of sight or back in front. */
    private var launchCover: View? = null

    /** Between onPause and onResume: something else is in front of Home. */
    private var paused = false

    // ---------------------------------------------------------------- freeing memory when idle

    private fun tidyWaitLabel(m: Int) = resources.getQuantityString(R.plurals.tidy_after, m, m)

    /** The last tidy-up, as one line: "Freed 410 MB, 6 apps · 03:12 · screen off". */
    private fun tidyLastLine(): String {
        val r = IdleTidy.last(this) ?: return getString(R.string.tidy_never)
        val time = android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(r.at))
        val why = getString(when (r.reason) {
            IdleTidy.Reason.IDLE -> R.string.tidy_reason_idle
            IdleTidy.Reason.SCREEN_OFF -> R.string.tidy_reason_screen
            IdleTidy.Reason.SCREENSAVER -> R.string.tidy_reason_saver
            IdleTidy.Reason.LEFT_APP -> R.string.tidy_reason_app
        })
        val what = resources.getQuantityString(R.plurals.tidy_freed, r.apps, android.text.format.Formatter.formatShortFileSize(this, r.freedBytes), r.apps)
        return "$what \u00B7 $time \u00B7 $why" + if (r.adb) "" else " \u00B7 " + getString(R.string.tidy_core_only)
    }

    /** Customise › System › Free memory when idle. */
    private fun tidyPage(): PanelPage {
        val on = IdleTidy.on(this)
        val wait = IdleTidy.waitMinutes(this)
        val at = IdleTidy.WAITS.indexOf(wait).coerceAtLeast(0)
        val adb = SelfAdb.trusted(this)
        val kept = IdleTidy.keepList(this)
        val items = buildList {
            add(toggle(getString(R.string.tidy_on), on, getString(if (adb) R.string.tidy_on_meta else R.string.tidy_on_meta_no_adb), default = true) { v ->
                IdleTidy.setOn(applicationContext, v); armIdleTidy(); panel.refresh()
            })
            if (on) add(PanelItem(getString(R.string.tidy_wait), value = tidyWaitLabel(wait), meta = getString(R.string.tidy_wait_meta),
                kind = ItemKind.CYCLE, level = at.toFloat(), steps = IdleTidy.WAITS.size,
                changed = wait != IdleTidy.DEFAULT_WAIT, reset = { IdleTidy.setWaitMinutes(applicationContext, IdleTidy.DEFAULT_WAIT); armIdleTidy(); panel.refresh() },
                onDirection = { d ->
                    if (d != View.FOCUS_LEFT && d != View.FOCUS_RIGHT) false else {
                        val n = (at + if (d == View.FOCUS_RIGHT) 1 else -1).coerceIn(0, IdleTidy.WAITS.lastIndex)
                        IdleTidy.setWaitMinutes(applicationContext, IdleTidy.WAITS[n]); armIdleTidy(); panel.refresh(); true
                    }
                }) {
                IdleTidy.setWaitMinutes(applicationContext, IdleTidy.WAITS[(at + 1) % IdleTidy.WAITS.size]); armIdleTidy(); panel.refresh()
            })
            add(PanelItem(getString(R.string.tidy_last), meta = tidyLastLine()) { })
            add(PanelItem(getString(R.string.tidy_keep_list), value = if (kept.isEmpty()) getString(R.string.setting_hidden_value_none) else kept.size.toString(),
                meta = getString(R.string.tidy_keep_list_meta), kind = ItemKind.NAV, section = getString(R.string.tidy_section_keep)) { panel.push { tidyKeepPage() } })
            undoItem()?.let(::add)
        }
        return page(getString(R.string.tidy_title), items, body = getString(R.string.tidy_body))
    }

    private fun tidyKeepPage(): PanelPage = page(getString(R.string.tidy_keep_list), apps.filter { it.packageName != packageName }
        .sortedBy { it.label.lowercase(Locale.getDefault()) }
        .map { app -> toggle(app.label, IdleTidy.kept(this, app.packageName)) { v -> IdleTidy.setKept(applicationContext, app.packageName, v); panel.refresh() } })

    private var tidying = false
    private var screenReceiverOn = false

    /** Home untouched for the chosen minutes: free memory (Customise › System › Free memory when idle). */
    private val idleTidyCheck = Runnable {
        if (!paused && !panel.isOpen && !(::setup.isInitialized && setup.isOpen)) tidyNow(IdleTidy.Reason.IDLE)
    }
    private val tidyAfterApp = Runnable { if (!paused) tidyNow(IdleTidy.Reason.LEFT_APP) }

    private val screenGone = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Waking: the TV's cleaner or standby may have stopped Core Keys while it slept.
            if (intent.action == Intent.ACTION_SCREEN_ON) { HomeHold.checkAsync(context, "screen on"); return }
            tidyNow(if (intent.action == Intent.ACTION_DREAMING_STARTED) IdleTidy.Reason.SCREENSAVER else IdleTidy.Reason.SCREEN_OFF)
        }
    }

    /** Starts the untouched-Home wait over; every key press calls it. */
    private fun armIdleTidy() {
        ticker.removeCallbacks(idleTidyCheck)
        if (!paused && IdleTidy.on(this)) ticker.postDelayed(idleTidyCheck, IdleTidy.waitMinutes(this) * 60_000L)
    }

    private fun tidyNow(reason: IdleTidy.Reason) {
        if (tidying || !IdleTidy.on(this)) return
        tidying = true
        runNet {
            try {
                // Off screen, Core's own posters go too; on Home, what the cards show stays.
                IdleTidy.run(applicationContext, reason, lastUsed = null, trimOwn = {
                    if (reason == IdleTidy.Reason.SCREEN_OFF || reason == IdleTidy.Reason.SCREENSAVER) runOnUiThread {
                        @Suppress("DEPRECATION") onTrimMemory(TRIM_MEMORY_BACKGROUND)
                    }
                })
            } finally {
                runOnUiThread { tidying = false; if (panel.isOpen) panel.refresh() }
            }
        }
    }

    private fun dropCover() {
        launchCover?.let { (it.parent as? ViewGroup)?.removeView(it) }
        launchCover = null
    }

    /** Google TV search (katniss): typed, or straight to the microphone on a hold. */
    private fun openSearch(voice: Boolean) {
        val tries = if (voice) listOf(
            Intent(android.speech.RecognizerIntent.ACTION_WEB_SEARCH),
            Intent(android.app.SearchManager.INTENT_ACTION_GLOBAL_SEARCH),
        ) else listOf(
            Intent(android.app.SearchManager.INTENT_ACTION_GLOBAL_SEARCH),
            Intent(android.speech.RecognizerIntent.ACTION_WEB_SEARCH),
        )
        for (intent in tries) {
            try {
                startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), launchOptions())
                returningFromApp = true
                return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        toast(getString(R.string.search_unavailable))
    }

    private fun launchApp(app: LaunchableApp) {
        if (AppLock.isLocked(this, app.packageName)) { askPin(app.label) { openApp(app) }; return }
        openApp(app)
    }

    private fun openApp(app: LaunchableApp) {
        val shortcut = Shortcuts.kindOf(app.packageName)
        if (shortcut == null && Shortcuts.isShortcut(app.packageName)) return
        val intent = if (shortcut != null) Shortcuts.intent(this, shortcut) ?: run {
            toast(getString(R.string.app_no_longer_available, app.label)); return
        } else Intent(Intent.ACTION_MAIN)
            .addCategory(if (app.tvOptimized) Intent.CATEGORY_LEANBACK_LAUNCHER else Intent.CATEGORY_LAUNCHER)
            .setComponent(ComponentName(app.packageName, app.activityName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val card = launchFrom()
        // The app's own page can pick its opening; otherwise Look's.
        val style = AppTweaks.launch(this, app.packageName) ?: Motion.launch
        if (card != null && LaunchMotion.drawsCover(style)) {
            // Cover: Core grows the card to the whole screen, then the app fades in over it.
            dropCover()
            launchCover = LaunchMotion.cover(this, card, app.label) { startApp(app, intent, null, style) }
            // An app that never shows leaves Home in front: uncover it after a while either way.
            // Once the app starts Home pauses, and the cover stays until Home is out of sight, however
            // slowly the app comes up. If nothing took over, Home is uncovered after a while.
            launchCover?.let { c -> c.postDelayed({ if (launchCover === c && !paused) dropCover() }, COVER_GIVE_UP_MS) }
            return
        }
        startApp(app, intent, card, style)
    }

    private fun startApp(app: LaunchableApp, intent: Intent, card: View?, style: LaunchStyle) {
        try {
            startActivity(intent, LaunchMotion.options(this, card, style))
            returningFromApp = true
            LauncherPreferences.recordLaunch(applicationContext, app.packageName)
        } catch (_: ActivityNotFoundException) {
            dropCover()
            toast(getString(R.string.app_no_longer_available, app.label))
            refreshApps()
        } catch (_: SecurityException) {
            dropCover()
            toast(getString(R.string.app_launch_blocked, app.label))
        }
    }

    private fun openAppInfo(app: LaunchableApp) {
        // A shortcut has no package of its own to show.
        if (Shortcuts.isShortcut(app.packageName)) { toast(getString(R.string.shortcut_no_info)); return }
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", app.packageName, null)
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            toast(getString(R.string.app_info_unavailable, app.label))
        } catch (_: SecurityException) {
            toast(getString(R.string.app_info_unavailable, app.label))
        }
    }

    private fun openHomeSettings() {
        try {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                toast(getString(R.string.open_home_settings_hint))
            }
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    /** Shows [dialog]; in the Core look its window takes the hex cut and night colours of Core's panels. */
    private fun showCut(dialog: android.app.Dialog) {
        if (Look.current.cut) dialog.window?.setBackgroundDrawable(android.graphics.drawable.InsetDrawable(
            HexCutDrawable(intArrayOf(getColor(R.color.cb_night)), getColor(R.color.cb_line), dp(1).toFloat(), dp(18).toFloat()), dp(16)))
        dialog.show()
    }

    /**
     * Weather location: type a city, "City, State" or a postcode with the TV keyboard;
     * an empty box goes back to the time zone's city. The place is looked up before it
     * is kept, so a typo says so instead of leaving the weather blank.
     */
    // ---------------------------------------------------------------- PIN lock

    /** Runs [then] at once when there is no PIN or it was given this visit; otherwise after the PIN. */
    private fun withPin(then: () -> Unit) {
        if (panel.crawling) throw SidePanel.CrawlStop
        if (!AppLock.hasPin(this) || AppLock.unlocked) then() else askPin(message = getString(R.string.lock_enter_settings)) { AppLock.unlocked = true; then() }
    }

    /** Hold OK on an app or input: lock it behind the PIN, or take the lock off. */
    private fun lockItem(key: String, label: String): PanelItem {
        val on = AppLock.isLocked(this, key)
        return PanelItem(getString(if (on) R.string.lock_remove else R.string.lock_add), meta = getString(R.string.lock_item_meta)) {
            fun apply() {
                AppLock.setLocked(applicationContext, key, !on)
                toast(getString(if (on) R.string.lock_toast_off else R.string.lock_toast_on, label))
                panel.refresh()
            }
            if (AppLock.hasPin(this)) withPin { apply() } else askNewPin { apply() }
        }
    }

    private fun pinField() = android.widget.EditText(this).apply {
        inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        filters = arrayOf(android.text.InputFilter.LengthFilter(AppLock.MAX_DIGITS))
        isSingleLine = true
        imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        gravity = Gravity.CENTER
        textSize = 28f
    }

    private fun pinDialog(title: String, message: String, onEntered: (String, android.app.AlertDialog, android.widget.EditText) -> Unit) {
        val field = pinField()
        val box = FrameLayout(this).apply { setPadding(dp(24), dp(8), dp(24), 0); addView(field) }
        val dialog = android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title).setMessage(message).setView(box)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        // A hardware Enter arrives here twice (down and up): act once, and only while open.
        field.setOnEditorActionListener { _, _, event ->
            if ((event == null || event.action == KeyEvent.ACTION_DOWN) && dialog.isShowing) onEntered(field.text.toString(), dialog, field)
            true
        }
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener { onEntered(field.text.toString(), dialog, field) }
            field.requestFocus()
        }
        showCut(dialog)
    }

    /** The PIN, then [then]. A wrong PIN says so and stays open; five in a row wait 30 seconds. */
    private fun askPin(what: String = "", message: String = getString(R.string.lock_enter_message, what), then: () -> Unit) {
        AppLock.waitMs(this).takeIf { it > 0 }?.let { toast(getString(R.string.lock_wait, ((it + 999) / 1000).toInt())); return }
        pinDialog(getString(R.string.lock_enter_title), message) { pin, dialog, field ->
            when {
                AppLock.check(applicationContext, pin) -> { dialog.dismiss(); then() }
                AppLock.waitMs(this).let { it > 0 } -> { dialog.dismiss(); toast(getString(R.string.lock_wait, 30)) }
                else -> { field.setText(""); toast(getString(R.string.lock_wrong)) }
            }
        }
    }

    /** A new PIN, typed twice; [keep] stores it (the PIN lock's by default). */
    private fun askNewPin(keep: ((String) -> Unit)? = null, then: () -> Unit) {
        pinDialog(getString(R.string.lock_new_title), getString(R.string.lock_new_message, AppLock.MIN_DIGITS, AppLock.MAX_DIGITS)) { first, dialog, field ->
            if (!AppLock.validPin(first)) { field.setText(""); toast(getString(R.string.lock_new_invalid, AppLock.MIN_DIGITS, AppLock.MAX_DIGITS)); return@pinDialog }
            dialog.dismiss()
            pinDialog(getString(R.string.lock_new_title), getString(R.string.lock_again_message)) { second, d2, _ ->
                d2.dismiss()
                if (second != first) { toast(getString(R.string.lock_mismatch)); return@pinDialog }
                if (keep != null) { keep(first); then(); return@pinDialog }
                AppLock.setPin(applicationContext, first)
                AppLock.unlocked = true
                toast(getString(R.string.lock_set))
                then()
            }
        }
    }

    /** Customise › Apps › PIN lock: reached only with the PIN (or before there is one). */
    private fun lockPage(): PanelPage {
        if (!AppLock.hasPin(this)) {
            return page(getString(R.string.lock_title), listOf(
                PanelItem(getString(R.string.lock_set_pin), meta = getString(R.string.lock_set_pin_meta)) { askNewPin { panel.refresh() } },
            ), body = getString(R.string.lock_body))
        }
        val locked = AppLock.locked(this)
        return page(getString(R.string.lock_title), listOf(
            PanelItem(getString(R.string.lock_choose), value = resources.getQuantityString(R.plurals.lock_count, locked.size, locked.size), kind = ItemKind.NAV) { panel.push { lockChoosePage() } },
            toggle(getString(R.string.lock_customise), AppLock.customiseLocked(this), getString(R.string.lock_customise_meta)) { v ->
                AppLock.setCustomiseLocked(applicationContext, v); panel.refresh()
            },
            PanelItem(getString(R.string.lock_change)) { askNewPin { panel.refresh() } },
            PanelItem(getString(R.string.lock_turn_off), meta = getString(R.string.lock_turn_off_meta)) {
                AppLock.clear(applicationContext); toast(getString(R.string.lock_cleared)); panel.refresh()
            },
        ), body = getString(R.string.lock_body))
    }

    private fun lockChoosePage(): PanelPage {
        val ports = try { TvInputs.hdmi(this) } catch (_: RuntimeException) { emptyList() }
        val items = ports.map { input ->
            toggle(input.label, AppLock.isLocked(this, AppLock.inputKey(input.id)), input.device) { v -> AppLock.setLocked(applicationContext, AppLock.inputKey(input.id), v); panel.refresh() }
        } + apps.sortedBy { it.label.lowercase() }.map { app ->
            toggle(app.label, AppLock.isLocked(this, app.packageName)) { v -> AppLock.setLocked(applicationContext, app.packageName, v); panel.refresh() }
        }
        return page(getString(R.string.lock_choose), items)
    }

    private fun askWeatherLocation() {
        val field = android.widget.EditText(this).apply {
            setText(state.settings.weatherLocation)
            setSelection(text.length)
            hint = getString(R.string.weather_location_hint)
            isSingleLine = true
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        }
        val box = FrameLayout(this).apply {
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(field)
        }
        val dialog = android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.setting_weather_location)
            .setMessage(R.string.weather_location_message)
            .setView(box)
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton(R.string.weather_location_auto, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        fun keep(typed: String) {
            val place = typed.trim()
            if (place.isEmpty()) {
                setWeatherLocation("")
                dialog.dismiss()
                return
            }
            runNet {
                val spot = WeatherStore.find(place)
                runOnUiThread {
                    if (spot == null) {
                        toast(getString(R.string.weather_location_not_found, place))
                    } else {
                        setWeatherLocation(place)
                        toast(getString(R.string.weather_location_for, spot.label))
                        dialog.dismiss()
                    }
                }
            }
        }
        // Once per press: the editor reports both key down and key up.
        field.setOnEditorActionListener { _, _, event ->
            if ((event == null || event.action == KeyEvent.ACTION_DOWN) && dialog.isShowing) keep(field.text.toString()); true
        }
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener { keep(field.text.toString()) }
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener { keep("") }
            field.requestFocus()
        }
        showCut(dialog)
    }

    private fun setWeatherLocation(place: String) {
        if (place == state.settings.weatherLocation && WeatherStore.cached(this) != null) return
        updateSettings { it.copy(weatherLocation = place) }
        WeatherStore.forget(this)
        weatherFailures = 0
        weatherRetryAt = 0L
        weatherShown = null
        weatherText.visibility = View.GONE
        refreshWidgets()
        if (panel.isOpen) panel.refresh()
    }

    private fun installedInOrder(): List<String> = apps.map { it.packageName }

    private fun setFavourite(app: LaunchableApp, favourite: Boolean, announce: Boolean) {
        LauncherPreferences.setFavourite(applicationContext, app.packageName, favourite, installedInOrder())
        state = state.copy(favourites = if (favourite) state.favourites - app.packageName + app.packageName else state.favourites - app.packageName)
        if (announce) toast(getString(if (favourite) R.string.toast_favourite_added else R.string.toast_favourite_removed, app.label))
        // Adding a favourite brings back a Favourites row the user removed: otherwise it would vanish.
        if (favourite && !state.settings.showFavourites) { updateSettings { it.copy(showFavourites = true) }; return }
        refreshApps()
    }

    private fun setHidden(app: LaunchableApp, hidden: Boolean, announce: Boolean) {
        LauncherPreferences.setHidden(applicationContext, app.packageName, hidden)
        state = state.copy(hidden = if (hidden) state.hidden + app.packageName else state.hidden - app.packageName)
        if (announce) toast(getString(if (hidden) R.string.toast_hidden else R.string.toast_shown, app.label))
        refreshApps()
    }

    /** The saved settings while a page previews another value on the home behind it. */
    private var previewBase: HomeSettings? = null

    /** Shows [change] on the home without saving it; Back or closing the panel puts the saved look back. */
    private fun preview(change: (HomeSettings) -> HomeSettings) {
        val base = previewBase ?: state.settings.also { previewBase = it }
        show(change(base))
    }

    private fun endPreview() {
        val base = previewBase ?: return
        previewBase = null
        show(base)
    }

    private fun show(settings: HomeSettings) {
        if (settings == state.settings) return
        state = state.copy(settings = settings)
        applySettings(settings)
        val key = renderKey()
        if (key != renderedKey) {
            renderedKey = key
            renderShelves()
        }
    }

    /**
     * Every change to Home's settings. One made in Customise (or with an [undoLabel]) can be undone:
     * the label is the row it was made on.
     */
    private fun updateSettings(undoLabel: String? = null, change: (HomeSettings) -> HomeSettings) {
        dropSettingIndex()
        val saved = previewBase ?: state.settings
        previewBase = null
        val next = change(saved)
        if (next == saved && state.settings == saved) return
        // A row's press is already being noted (recorded); Make it yours notes its four answers as one when it ends.
        val label = if (!undoing && !panel.crawling && yoursBefore == null && recording == 0) undoLabel ?: panel.focusedTitle() else null
        val before = label?.let { SettingsSnapshot.take(applicationContext, UNDO_FILES) }
        LauncherPreferences.saveSettings(applicationContext, next)
        if (label != null && before != null) undo.record(before, SettingsSnapshot.take(applicationContext, UNDO_FILES), label)
        state = state.copy(settings = next)
        applySettings(next)
        panel.refresh()
        refreshApps()
        if (staged) panel.post { showPreviewChange() }
    }

    // ---------------------------------------------------------------- move mode

    /** The pill at the foot of Home while something is being moved: what moves and which keys do it. */
    private fun showMoveHint(text: String?) {
        val hint = moveHint ?: return
        if (text == null) { hint.visibility = View.GONE; return }
        (hint.background as? android.graphics.drawable.GradientDrawable)?.setStroke(dp(2), Accent.primary)
        hint.text = text
        hint.contentDescription = text
        // With the top bar at the bottom (or being tried there), the pill moves up so it never covers it.
        val barLow = (placing as? Placing.Bar)?.place?.bottom ?: state.settings.topBarPlace.bottom
        (hint.layoutParams as? FrameLayout.LayoutParams)?.let {
            val want = (if (barLow) Gravity.TOP else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL
            if (it.gravity != want) {
                it.gravity = want
                it.topMargin = if (barLow) dp(36) else 0
                it.bottomMargin = if (barLow) 0 else dp(36)
                hint.layoutParams = it
            }
        }
        hint.announceForAccessibility(text)
        hint.visibility = View.VISIBLE
    }

    private fun buildMoveHint(root: FrameLayout) {
        moveHint = text(sizeSp = 16f, color = getColor(R.color.cb_text), weight = 600).apply {
            visibility = View.GONE
            setPadding(dp(24), dp(12), dp(24), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(0xF00E1318.toInt())
                setStroke(dp(2), Accent.primary)
            }
            elevation = dp(8).toFloat()
            root.addView(this, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(36) })
        }
    }

    /** Move row: Up and Down carry the focused card's whole row past the next shown row; OK or Back puts it down. */
    private fun startRowMove(kind: RowKind) {
        panel.close()
        if (state.settings.rowOrder.count { it != RowKind.WIDGETS && rowShown(it) } < 2) { toast(getString(R.string.move_row_alone)); return }
        movingRow = kind
        showMoveHint(getString(R.string.move_hint_row, rowName(kind)))
    }

    private fun moveRow(direction: Int) {
        val kind = movingRow ?: return
        val order = state.settings.rowOrder.toMutableList()
        val from = order.indexOf(kind)
        val step = if (direction == View.FOCUS_UP) -1 else 1
        var to = from + step
        // Hidden rows keep their places; the carried row hops over them to the next one on screen.
        while (to in order.indices && !rowShown(order[to])) to += step
        if (from < 0 || to !in order.indices) return
        order.removeAt(from)
        order.add(to, kind)
        updateSettings { it.copy(rowOrder = order) }
        renderedKey = renderKey()
        renderShelves()
        lastCard?.let { cardFor(it) }?.let { card -> card.requestFocus(); card.post { revealCard(card) } }
            ?: navRows.firstOrNull { it.kind == kind }?.cards?.firstOrNull()?.requestFocus()
    }

    private fun finishRowMove() {
        movingRow ?: return
        movingRow = null
        showMoveHint(null)
    }

    private fun startMove(start: AppCard) {
        panel.close()
        val pkg = start.app.packageName
        var card = start
        if (start.kind == RowKind.FAVOURITES && state.settings.favOrder != AppOrder.CUSTOM) {
            val shown = favouritesShown()
            LauncherPreferences.reorderFavourites(applicationContext, shown, installedInOrder())
            state = state.copy(favourites = shown)
            updateSettings { it.copy(favOrder = AppOrder.CUSTOM) }
            renderedKey = renderKey(); renderShelves()
            card = cardFor(RowKind.FAVOURITES to pkg) as? AppCard ?: return
        }
        if (start.kind == RowKind.ALL_APPS) {
            val shown = looseApps().map { it.packageName }
            if (state.settings.appsOrder != AppOrder.CUSTOM || state.appsOrder != shown) {
                state = state.copy(appsOrder = shown)
                LauncherPreferences.saveAppsOrder(applicationContext, shown)
                if (state.settings.appsOrder != AppOrder.CUSTOM) updateSettings { it.copy(appsOrder = AppOrder.CUSTOM) }
                renderedKey = renderKey(); renderShelves()
                card = cardFor(RowKind.ALL_APPS to pkg) as? AppCard ?: return
            }
        }
        moving = card
        movingOrder = (if (card.kind == RowKind.ALL_APPS) state.appsOrder else state.favourites).toMutableList()
        showMoveHint(getString(if (card.kind == RowKind.ALL_APPS && state.settings.allAppsGrid) R.string.move_hint_grid else R.string.move_hint_card, card.app.label))
        card.moving = true
        card.describe()
        card.requestFocus()
        updateInfo(card)
    }

    /** Left/Right swap the moving favourite with its neighbour; the Add card stays last. */
    private fun moveFavourite(direction: Int) {
        val card = moving ?: return
        if (card.kind == RowKind.ALL_APPS) { moveInAllApps(card, direction); return }
        val order = movingOrder ?: return
        val row = navRows.firstOrNull { it.kind == RowKind.FAVOURITES } ?: return
        val index = row.cards.indexOf(card)
        // Home was rebuilt mid-move (a favourite updated, a feed reloaded): this card is gone.
        val parent = card.parent as? ViewGroup
        if (index < 0 || parent == null) { finishMove(); return }
        val target = when (direction) {
            View.FOCUS_LEFT -> index - 1
            View.FOCUS_RIGHT -> index + 1
            else -> return
        }
        val neighbour = row.cards.getOrNull(target) as? AppCard ?: return
        // Move the neighbour, never the focused card, so focus never drops.
        val gap = dp(gapDp(state.settings.cardSize))
        parent.removeView(neighbour)
        parent.addView(neighbour, index)
        row.cards[index] = neighbour
        row.cards[target] = card
        for (i in 0 until parent.childCount) {
            (parent.getChildAt(i).layoutParams as LinearLayout.LayoutParams).marginStart = if (i == 0) 0 else gap
        }
        parent.requestLayout()
        val a = order.indexOf(card.app.packageName)
        val b = order.indexOf(neighbour.app.packageName)
        if (a >= 0 && b >= 0) {
            order[a] = neighbour.app.packageName
            order[b] = card.app.packageName
        }
        card.post { revealCard(card) }
    }

    /**
     * All apps: Left and Right step one place; in the grid Up and Down step a
     * whole row. The row is rebuilt each step and the carried app keeps focus.
     */
    private fun moveInAllApps(card: AppCard, direction: Int) {
        val order = movingOrder ?: return
        val from = order.indexOf(card.app.packageName)
        if (from < 0) return
        val perRow = if (state.settings.allAppsGrid) allAppsPerRow() else 0
        val to = from + when (direction) {
            View.FOCUS_LEFT -> -1
            View.FOCUS_RIGHT -> 1
            View.FOCUS_UP -> -perRow
            View.FOCUS_DOWN -> perRow
            else -> 0
        }
        if (to == from || to !in order.indices) return
        order.removeAt(from)
        order.add(to, card.app.packageName)
        state = state.copy(appsOrder = order.toList())
        lastCard = RowKind.ALL_APPS to card.app.packageName
        renderedKey = renderKey()
        renderShelves()
        val again = cardFor(RowKind.ALL_APPS to card.app.packageName) as? AppCard ?: return
        moving = again
        again.moving = true
        again.requestFocus()
        again.post { revealCard(again) }
    }

    private fun finishMove() {
        val card = moving ?: return
        showMoveHint(null)
        val order = movingOrder
        moving = null
        movingOrder = null
        card.moving = false
        card.describe()
        if (card.kind == RowKind.ALL_APPS) {
            if (order != null) LauncherPreferences.saveAppsOrder(applicationContext, order)
            if (card.isFocused) updateInfo(card)
            return
        }
        if (order != null && order != state.favourites) {
            LauncherPreferences.reorderFavourites(applicationContext, order, installedInOrder())
            state = state.copy(favourites = order.toList())
            renderedKey = renderKey()
        }
        if (card.isFocused) updateInfo(card)
    }

    // ---------------------------------------------------------------- panels

    private fun openPanel(page: () -> PanelPage) {
        if (AppLock.customiseLocked(this) && !AppLock.unlocked) {
            askPin(getString(R.string.customise_title)) { AppLock.unlocked = true; openPanel(page) }
            return
        }
        // Nothing behind the panel can take focus while it is open.
        shelves.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        topBar.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        panel.open(page)
    }

    /** Hold OK on a Continue Watching, input or Add card: straight to that row's settings. */
    private fun openRowSettings(card: FocusCard) {
        lastCard = card.kind to cardKey(card)
        val watchApp = if (card.kind == RowKind.CONTINUE) (card as? WatchCard)?.item?.packageName else null
        val scoresWidget = (card as? WidgetCard)?.widget == WidgetKind.SCORES
        openPanel { rowStylePage(card.kind, card.tag as? AppChannel, watchApp, scoresWidget) }
    }

    /** "Remove this row", in every row's hold-OK menu: one app's channel, or the whole row. */
    private fun removeRowItem(kind: RowKind, channel: AppChannel? = null): PanelItem =
        PanelItem(getString(R.string.option_remove_row), meta = getString(R.string.option_remove_row_meta)) { removeRow(kind, channel) }

    private fun removeRow(kind: RowKind, channel: AppChannel?) {
        panel.close()
        val name = channel?.let { channelTitle(it) } ?: rowName(kind)
        // Deleting a row of your own takes its apps list with it, which settings alone cannot bring back.
        val undoable = !(MyRows.isMine(kind) && channel == null)
        updateSettings(undoLabel = if (undoable) getString(R.string.undo_row_removed, name) else null) {
            when {
                channel != null -> it.copy(hiddenChannels = it.hiddenChannels + channel.id)
                kind == RowKind.FAVOURITES -> it.copy(showFavourites = false)
                kind == RowKind.CONTINUE -> it.copy(showContinue = false)
                kind == RowKind.INPUTS -> it.copy(showInputs = false)
                kind == RowKind.RECENT -> it.copy(showRecents = false)
                kind == RowKind.CHANNELS -> it.copy(showChannels = false)
                kind == RowKind.WIDGETS -> it.copy(showWidgets = false)
                // A row of the user's own has no switch: removing it deletes it (its apps stay installed).
                MyRows.isMine(kind) -> { MyRows.delete(applicationContext, kind); it.copy(rowOrder = it.rowOrder - kind) }
                else -> it.copy(showAllApps = false)
            }
        }
        if (channel != null) loadChannels()
        lastCard = null
        toast(getString(if (undoable) R.string.toast_row_removed_undo else R.string.toast_row_removed, name))
        window.decorView.post { goToTop() }
    }

    private fun openAppOptions(card: AppCard) = openAppOptions(card.app, card.kind)

    /**
     * An app's own page, from any Home layout (a row card, or a source in Control Room,
     * Now Line or Hive): what this app is called, looks like and does first, then the row
     * it sits in, then the style every card shares.
     */
    private fun openAppOptions(app: LaunchableApp, kind: RowKind) {
        lastCard = kind to app.packageName
        openPanel { appPage(app.packageName, kind) ?: appPage(app, kind) }
    }

    /** The app's page as it is now: a rename or new art redraws the card, so the app is looked up again. */
    private fun appPage(packageName: String, kind: RowKind): PanelPage? = apps.firstOrNull { it.packageName == packageName }?.let { appPage(it, kind) }

    private fun appPage(app: LaunchableApp, kind: RowKind): PanelPage {
        val pkg = app.packageName
        val favourite = pkg in state.favourites
        val hidden = pkg in state.hidden
        val shortcut = CardShortcuts.find(this, pkg)
        val stack = AppStacks.of(this, pkg)
        val scene = Scenes.of(this, pkg)
        val renamed = AppTweaks.names(this)[pkg] != null
        val opening = AppTweaks.launch(this, pkg)
        val customArt = pkg in state.customArt
        val items = buildList {
            add(PanelItem(getString(R.string.option_open)) { panel.close(); launchApp(app) })
            // This app: its name, picture and opening, then where it lives and who may open it.
            add(PanelItem(getString(R.string.app_name_title), value = app.label.takeIf { renamed }, meta = getString(R.string.app_name_meta),
                section = getString(R.string.app_section_app), changed = renamed,
                reset = if (renamed) ({ renameApp(app, "") }) else null) {
                askLiveText(R.string.app_name_title, R.string.app_name_ask, app.label, secret = false, plain = true) { typed -> renameApp(app, typed) }
            })
            add(PanelItem(getString(R.string.option_change_artwork), value = getString(if (customArt) R.string.option_artwork_custom else R.string.option_artwork_default),
                meta = getString(R.string.app_art_meta), changed = customArt) { openArtworkPicker(app) })
            add(cycle(getString(R.string.app_launch_title), listOf<LaunchStyle?>(null) + LaunchStyle.entries, opening,
                { st -> st?.let(::launchLabel) ?: getString(R.string.app_launch_follow, launchLabel(Motion.launch)) },
                meta = getString(R.string.app_launch_meta)) { st ->
                AppTweaks.setLaunch(applicationContext, pkg, st)
                panel.refresh()
            }.copy(
                // Following Look is the default: a dot when the app has its own, and holding OK goes back to Look.
                changed = opening != null,
                reset = if (opening != null) ({ AppTweaks.setLaunch(applicationContext, pkg, null); panel.refresh() }) else null,
            ))
            add(PanelItem(getString(if (favourite) R.string.option_remove_favourite else R.string.option_add_favourite)) {
                panel.close(); setFavourite(app, !favourite, announce = true)
            })
            val inFolder = Folders.of(this@LauncherActivity, pkg)
            add(PanelItem(getString(R.string.folder_option_add), value = inFolder?.name,
                meta = getString(R.string.folder_option_add_meta), kind = ItemKind.NAV) { folderPickFrom = kind to pkg; panel.push { folderPickPage(app) } })
            add(lockItem(pkg, app.label))
            add(toggle(getString(R.string.tidy_keep), IdleTidy.kept(this@LauncherActivity, pkg), getString(R.string.tidy_keep_meta)) { v ->
                IdleTidy.setKept(applicationContext, pkg, v); panel.refresh()
            })
            if (hidden) {
                add(PanelItem(getString(R.string.option_unhide)) { panel.close(); setHidden(app, false, announce = true) })
            } else {
                add(PanelItem(getString(R.string.option_hide), meta = getString(R.string.option_hide_meta)) {
                    panel.close(); setHidden(app, true, announce = true)
                })
            }
            add(PanelItem(getString(R.string.option_double_press), value = shortcut?.let(::actionLabel) ?: getString(R.string.value_off),
                meta = getString(R.string.option_double_press_meta), kind = ItemKind.NAV, changed = shortcut != null) { panel.push { shortcutPage(app) } })
            if (kind == RowKind.FAVOURITES) {
                add(PanelItem(getString(R.string.option_stack), value = if (stack.isEmpty()) getString(R.string.value_off) else resources.getQuantityString(R.plurals.stack_apps, stack.size, stack.size),
                    meta = getString(R.string.option_stack_meta), kind = ItemKind.NAV, changed = stack.isNotEmpty()) { panel.push { stackPage(app) } })
            }
            add(PanelItem(getString(R.string.option_scene), value = getString(if (scene.isEmpty) R.string.value_off else R.string.value_on),
                meta = getString(R.string.option_scene_meta), kind = ItemKind.NAV, changed = !scene.isEmpty) { panel.push { scenePage(app) } })
            add(PanelItem(getString(R.string.option_app_info), meta = getString(R.string.option_app_info_meta)) {
                panel.close(); openAppInfo(app)
            })
            // Everything above that is this app's alone, back to how the app comes.
            val made = listOf(renamed, customArt, opening != null, shortcut != null, stack.isNotEmpty(), !scene.isEmpty).count { it }
            if (made > 0) add(PanelItem(getString(R.string.app_reset_title), meta = resources.getQuantityString(R.plurals.app_reset_meta, made, made)) {
                resetApp(app)
            })
            // The row this card sits in.
            add(PanelItem(getString(R.string.row_settings), value = rowName(kind), meta = getString(R.string.option_row_settings_meta),
                kind = ItemKind.NAV, section = getString(R.string.app_section_row)) { panel.push { rowStylePage(kind) } })
            if ((kind == RowKind.FAVOURITES && state.favourites.size > 1) || kind == RowKind.ALL_APPS) {
                val order = if (kind == RowKind.FAVOURITES) state.settings.favOrder else state.settings.appsOrder
                add(PanelItem(getString(R.string.option_move), meta = getString(
                    if (order == AppOrder.CUSTOM) R.string.option_move_meta else R.string.option_move_auto_meta)) {
                    cardFor(kind to pkg)?.let { startMove(it as AppCard) }
                })
            }
            if (kind == RowKind.FAVOURITES || kind == RowKind.ALL_APPS) {
                val current = if (kind == RowKind.FAVOURITES) state.settings.favOrder else state.settings.appsOrder
                add(PanelItem(getString(R.string.option_sort_row), value = orderLabel(current), meta = getString(R.string.option_sort_row_meta)) {
                    val next = AppOrder.entries[(current.ordinal + 1) % AppOrder.entries.size]
                    updateSettings { if (kind == RowKind.FAVOURITES) it.copy(favOrder = next) else it.copy(appsOrder = next) }
                    renderedKey = null
                    refreshApps()
                })
            }
            add(PanelItem(getString(R.string.option_move_row), meta = getString(R.string.option_move_row_meta)) { startRowMove(kind) })
            add(removeRowItem(kind))
            // From a card to the settings that shape every card.
            add(PanelItem(getString(R.string.option_style_cards), meta = getString(R.string.option_style_cards_meta), kind = ItemKind.NAV,
                section = getString(R.string.app_section_every)) { panel.push { cardsPage() } })
            add(PanelItem(getString(R.string.option_style_rows), meta = getString(R.string.option_style_rows_meta), kind = ItemKind.NAV) { panel.push { rowsPage() } })
        }
        return PanelPage(
            eyebrow = getString(R.string.options_eyebrow),
            title = app.label,
            body = getString(if (app.tvOptimized) R.string.info_tv_app else R.string.info_app),
            items = items,
        )
    }

    /** Gives [app] the name [typed]; blank puts its own back. Home and the open page redraw with it. */
    private fun renameApp(app: LaunchableApp, typed: String) {
        val own = ownLabel(app)
        AppTweaks.setName(applicationContext, app.packageName, typed, own)
        val shown = AppTweaks.names(this)[app.packageName] ?: own
        toast(if (shown == own) getString(R.string.app_name_reset, own) else getString(R.string.app_name_done, shown))
        renderedKey = null
        refreshApps()
    }

    /** The name the app gives itself, before any rename. */
    private fun ownLabel(app: LaunchableApp): String = try {
        packageManager.getActivityInfo(ComponentName(app.packageName, app.activityName), 0).loadLabel(packageManager).toString().trim().ifEmpty { app.label }
    } catch (_: Exception) {
        app.label
    }

    /** Puts back what the app's page set for this app alone: name, art, opening, double press, stack and scene. */
    private fun resetApp(app: LaunchableApp) {
        val pkg = app.packageName
        AppTweaks.setName(applicationContext, pkg, "", "")
        AppTweaks.setLaunch(applicationContext, pkg, null)
        LauncherPreferences.setCustomArt(applicationContext, pkg, null)
        CardShortcuts.set(this, pkg, null)
        AppStacks.set(this, pkg, emptyList())
        Scenes.set(this, pkg, Scene())
        toast(getString(R.string.app_reset_done, ownLabel(app)))
        renderedKey = null
        refreshApps()
        panel.refresh()
    }

    private var quickOpenedFromButton = true

    private fun openQuickSettings(fromButton: Boolean = true) {
        quickOpenedFromButton = fromButton
        if (!fromButton) (window.currentFocus as? FocusCard)?.let { lastCard = focusedIdentity() }
        finishMove()
        shelves.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        topBar.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        quick.open()
    }

    private fun openCustomise() {
        openPanel { customisePage() }
    }

    // ---------------------------------------------------------------- app switcher

    /** Apps open on this TV, newest first; null while Core is still asking. */
    private var switcherOpen: List<String>? = null
    /** The last ADB answer when it was not a list: why the switcher fell back. */
    private var switcherProblem: SelfAdb.Result? = null

    private fun openSwitcher() {
        if (quick.isOpen) quick.close()
        switcherOpen = null
        switcherProblem = null
        openPanel { switcherPage() }
        loadSwitcher()
    }

    private fun loadSwitcher() {
        runNet {
            val r = SelfAdb.shell(applicationContext, AppSwitcher.RECENTS)
            runOnUiThread {
                if (r is SelfAdb.Result.Ok) { switcherOpen = AppSwitcher.parseRecents(r.output); switcherProblem = null }
                else { switcherOpen = emptyList(); switcherProblem = r }
                if (panel.isOpen) panel.refresh()
            }
        }
    }

    /** The open apps to switch between, with Stop all and Clear cache above them. */
    private fun switcherPage(): PanelPage {
        val byPackage = apps.associateBy { it.packageName }
        val open = switcherOpen
        val adb = switcherProblem == null
        // Without ADB, the apps Core itself opened lately stand in for the TV's own list.
        // While the TV is asked (up to 30 seconds if it shows "Allow debugging?"), the apps Core
        // opened show at once rather than an empty panel.
        val waiting = open == null
        val shown = (if (adb && !waiting) open.orEmpty() else LauncherPreferences.launchHistory(this)).mapNotNull { byPackage[it] }
        val keep = AppSwitcher.keep(this)
        val stoppable = AppSwitcher.stoppable(shown.map { it.packageName }, keep)
        val items = buildList {
            if (adb && open != null) {
                if (stoppable.isNotEmpty()) add(PanelItem(getString(R.string.switcher_stop_all), icon = R.drawable.qs_switcher,
                    meta = resources.getQuantityString(R.plurals.switcher_stop_all_meta, stoppable.size, stoppable.size)) { stopAll(stoppable) })
                add(PanelItem(getString(R.string.switcher_clear_cache), meta = getString(R.string.switcher_clear_cache_meta)) { clearCaches() })
            }
            if (!adb) add(PanelItem(getString(R.string.switcher_needs_adb), meta = adbProblem(switcherProblem), kind = ItemKind.NAV) { panel.push { adbPage() } })
            shown.forEachIndexed { i, app ->
                val kept = app.packageName in keep || app.packageName !in stoppable
                add(PanelItem(app.label, art = app.art,
                    meta = getString(if (!adb || waiting) R.string.switcher_app_meta_open else if (kept) R.string.switcher_app_meta_kept else R.string.switcher_app_meta),
                    section = getString(if (adb && !waiting) R.string.switcher_section_open else R.string.switcher_section_recent).takeIf { i == 0 },
                    onDirection = { d ->
                        if (d == View.FOCUS_RIGHT && adb && !waiting && !kept) { stopOne(app); true } else false
                    }) { panel.close(); launchApp(app) })
            }
        }
        val body = when {
            open == null -> getString(R.string.switcher_loading)
            adb && shown.isEmpty() -> getString(R.string.switcher_none_open)
            else -> null
        }
        return PanelPage(eyebrow = getString(R.string.qs_title).uppercase(Locale.getDefault()), title = getString(R.string.switcher_title), body = body, items = items)
    }

    private fun adbProblem(r: SelfAdb.Result?): String = getString(when (r) {
        SelfAdb.Result.NotAllowed -> R.string.adb_not_allowed
        SelfAdb.Result.NeedsTls -> R.string.adb_needs_tls
        SelfAdb.Result.WirelessOff -> R.string.adb_wireless_off
        SelfAdb.Result.NotPaired -> R.string.adb_unpaired
        else -> R.string.adb_no_port
    })

    private fun stopOne(app: LaunchableApp) {
        runNet {
            val r = SelfAdb.shell(applicationContext, AppSwitcher.stopCommand(app.packageName))
            runOnUiThread {
                if (r is SelfAdb.Result.Ok) {
                    toast(getString(R.string.switcher_stopped_one, app.label))
                    switcherOpen = switcherOpen?.minus(app.packageName)
                } else toast(adbProblem(r))
                if (panel.isOpen) panel.refresh()
            }
        }
    }

    /** Stops [packages], clears every cache, and says how much memory and storage came back. */
    private fun stopAll(packages: List<String>) {
        toast(getString(R.string.adb_running))
        runNet {
            val disk = AppSwitcher.freeBytes()
            val memory = AppSwitcher.freeMemory(applicationContext)
            val r = SelfAdb.shell(applicationContext, AppSwitcher.stopAllCommand(packages), allowWaitMs = 60_000)
            Thread.sleep(800)
            val freedDisk = (AppSwitcher.freeBytes() - disk).coerceAtLeast(0)
            val freedMemory = (AppSwitcher.freeMemory(applicationContext) - memory).coerceAtLeast(0)
            runOnUiThread {
                if (r is SelfAdb.Result.Ok) {
                    toast(resources.getQuantityString(R.plurals.switcher_stopped_all, packages.size, packages.size,
                        android.text.format.Formatter.formatShortFileSize(this, freedMemory),
                        android.text.format.Formatter.formatShortFileSize(this, freedDisk)))
                    switcherOpen = switcherOpen?.filterNot { it in packages }
                } else toast(adbProblem(r))
                if (panel.isOpen) panel.refresh()
            }
        }
    }

    private var freeing = false

    /**
     * OK on the This TV widget: stops the apps left running in the background and says how much
     * memory came back. It goes through Core's adb access and stops what the TV's recents list
     * shows, with the same keep-list as Open apps (voice search, Core EQ, the keyboard and
     * accessibility services stay). Without that access it says what is missing, as Open apps
     * does: Core holds no process-killing permission of its own.
     */
    private fun freeUpMemory() {
        if (freeing) return
        freeing = true
        toast(getString(R.string.memory_freeing))
        runNet {
            val before = DeviceStats.read(applicationContext).ramPercent
            val freeBefore = AppSwitcher.freeMemory(applicationContext)
            val listed = SelfAdb.shell(applicationContext, AppSwitcher.RECENTS)
            if (listed !is SelfAdb.Result.Ok) {
                runOnUiThread { freeing = false; toast(adbProblem(listed)) }
                return@runNet
            }
            val targets = AppSwitcher.stoppable(AppSwitcher.parseRecents(listed.output), AppSwitcher.keep(applicationContext))
            SelfAdb.shell(applicationContext, AppSwitcher.memoryCommand(targets), allowWaitMs = 30_000)
            Thread.sleep(900)
            val freed = (AppSwitcher.freeMemory(applicationContext) - freeBefore).coerceAtLeast(0)
            val after = DeviceStats.read(applicationContext).ramPercent
            runOnUiThread {
                freeing = false
                // Under a megabyte back is noise (the reading moves on its own): say nothing needed freeing.
                toast(if (freed < 1L shl 20) getString(R.string.memory_nothing, after)
                    else resources.getQuantityString(R.plurals.memory_freed, targets.size,
                        android.text.format.Formatter.formatShortFileSize(this, freed), before, after, targets.size))
                updateHomeWidgets((0 until widgetLayer.childCount).map(widgetLayer::getChildAt).filterIsInstance<WidgetCard>())
            }
        }
    }

    private fun clearCaches() {
        runNet {
            val disk = AppSwitcher.freeBytes()
            val r = SelfAdb.shell(applicationContext, AppSwitcher.clearCacheCommand(), allowWaitMs = 60_000)
            val freed = (AppSwitcher.freeBytes() - disk).coerceAtLeast(0)
            runOnUiThread {
                toast(if (r is SelfAdb.Result.Ok) getString(R.string.switcher_cleared, android.text.format.Formatter.formatShortFileSize(this, freed)) else adbProblem(r))
            }
        }
    }

    /** Customise, back on the page a rebuild of Home left it on, when the intent says where. */
    private fun openCustomiseAt(intent: Intent) {
        val path = intent.getIntArrayExtra(EXTRA_PANEL_PATH)
        val names = intent.getStringArrayExtra(EXTRA_PANEL_TITLES)
        intent.removeExtra(EXTRA_PANEL_PATH)
        intent.removeExtra(EXTRA_PANEL_TITLES)
        openCustomise()
        if (path != null && names != null) panel.follow(path, names)
    }

    // ---------------------------------------------------------------- customise: one page per area

    /** Left and Right step through [values]; OK steps forward and wraps. */
    private fun <T> cycle(title: String, values: List<T>, current: T, label: (T) -> String, meta: String? = null, default: T? = null, set: (T) -> Unit): PanelItem {
        val i = values.indexOf(current).coerceAtLeast(0)
        return PanelItem(
            title,
            meta = meta,
            // Changed from Core's default: a dot by the name, and holding OK puts the default back.
            changed = default != null && current != default,
            reset = default?.takeIf { it != current && it in values }?.let { d -> { set(d) } },
            value = label(current),
            kind = ItemKind.CYCLE,
            level = i.toFloat(),
            steps = values.size,
            onDirection = { d ->
                val step = when (d) { View.FOCUS_LEFT -> -1; View.FOCUS_RIGHT -> 1; else -> 0 }
                if (step == 0) false else {
                    val n = (i + step).coerceIn(0, values.lastIndex)
                    if (n != i) set(values[n])
                    true
                }
            },
        ) { set(values[(i + 1) % values.size]) }
    }

    private fun toggle(title: String, value: Boolean, meta: String? = null, default: Boolean? = null, set: (Boolean) -> Unit) =
        PanelItem(title, meta = meta, kind = ItemKind.TOGGLE, on = value,
            changed = default != null && value != default, reset = default?.takeIf { it != value }?.let { d -> { set(d) } }) { set(!value) }

    private fun page(title: String, items: List<PanelItem>, body: String? = null): PanelPage {
        // The area pages say in a line what they are for, and the ones with a group of settings can put it back.
        val (group, about) = when (title) {
            getString(R.string.group_look) -> SettingsGroup.LOOK to R.string.page_body_look
            getString(R.string.group_background) -> SettingsGroup.BACKGROUND to R.string.page_body_background
            getString(R.string.group_layout) -> null to R.string.page_body_layout
            getString(R.string.group_top) -> SettingsGroup.TOP_BAR to R.string.page_body_top
            getString(R.string.group_apps) -> null to R.string.page_body_apps
            else -> null to null
        }
        val reset = group?.takeIf { it.changed(state.settings) }?.let { g ->
            PanelItem(getString(R.string.page_reset), meta = getString(R.string.page_reset_meta, title)) {
                updateSettings { g.reset(it) }
                toast(getString(R.string.page_reset_done, title))
            }
        }
        return PanelPage(eyebrow = getString(R.string.customise_eyebrow), title = title, body = body ?: about?.let(::getString),
            items = items + listOfNotNull(reset, undoItem()))
    }

    /** Simple's Customise shows everything until the panel closes ([Simple]), and so does a search result. */
    private var showAllCustomise = false

    /** Every area with what it is set to now, so the first page already tells the story. */
    private fun customisePage(): PanelPage {
        val s = state.settings
        val mapped = KeyRemap.keys(this).size
        // Not walked by the settings crawl (it is not a page), and leaves Customise for the search sheet.
        val search = PanelItem(getString(R.string.customise_search), meta = getString(R.string.customise_search_meta), icon = R.drawable.set_search) { openCoreSearch() }
        val yours = PanelItem(getString(R.string.yours_title), meta = getString(R.string.yours_meta), icon = R.drawable.set_theme) { if (!panel.crawling) openMakeItYours() }
        val look = lookItem().copy(section = getString(R.string.section_appearance))
        val background = backgroundItem()
        val apps = PanelItem(getString(R.string.group_apps), value = resources.getQuantityString(R.plurals.setting_favourites_value, state.favourites.size, state.favourites.size), meta = getString(R.string.group_apps_meta), kind = ItemKind.NAV, icon = R.drawable.set_apps, section = getString(R.string.section_content)) { panel.push { appsPage() } }
        val inputs = PanelItem(getString(R.string.group_inputs), value = autoSwitchLabel(AutoInput.read(this).mode), meta = getString(R.string.group_inputs_meta),
            kind = ItemKind.NAV, icon = R.drawable.set_input, section = getString(R.string.section_controls)) { panel.push { inputsPage() } }
        val remote = PanelItem(getString(R.string.group_remote), value = if (mapped == 0) getString(R.string.setting_hidden_value_none) else resources.getQuantityString(R.plurals.remote_mapped, mapped, mapped), meta = getString(R.string.group_remote_meta), kind = ItemKind.NAV, icon = R.drawable.set_remote) { panel.push { remotePage() } }
        val system = PanelItem(getString(R.string.group_system), meta = getString(R.string.group_system_meta), kind = ItemKind.NAV, icon = R.drawable.set_info, section = getString(R.string.section_about)) { panel.push { systemPage() } }
        val simple = PanelItem(getString(R.string.simple_title), value = getString(if (s.simple) R.string.setup_status_on else R.string.setup_status_off),
            meta = getString(if (s.simple) R.string.simple_meta_on else R.string.simple_meta_off)) {
            updateSettings { if (it.simple) Simple.leave(it) else Simple.apply(it) }
            showAllCustomise = false
            panel.refresh()
        }
        val items = if (s.simple && !showAllCustomise && !panel.crawling) {
            Simple.ESSENTIALS.map { item ->
                when (item) {
                    Simple.Item.SEARCH -> search
                    Simple.Item.LOOK -> look
                    Simple.Item.BACKGROUND -> background
                    Simple.Item.APPS -> apps
                    Simple.Item.INPUTS -> inputs
                    Simple.Item.REMOTE -> remote
                    Simple.Item.SYSTEM -> system
                }
            } + PanelItem(getString(R.string.simple_show_all), meta = getString(R.string.simple_show_all_meta)) {
                showAllCustomise = true
                panel.refresh()
            }
        } else {
            listOf(
                search, yours, look, background, layoutItem(), apps,
                PanelItem(getString(R.string.live_title), value = liveStatusLabel(), meta = getString(R.string.live_menu_meta), kind = ItemKind.NAV, icon = R.drawable.set_input) { panel.push { livePage() } },
                PanelItem(getString(R.string.scores_title), value = scoresStatusLabel(), meta = getString(R.string.scores_menu_meta), kind = ItemKind.NAV, icon = R.drawable.set_info) { panel.push { scoresPage() } },
                topBarItem(),
                inputs,
                PanelItem(getString(R.string.group_startup), value = startupSummary(), meta = getString(R.string.group_startup_meta),
                    kind = ItemKind.NAV, icon = R.drawable.set_motion) { panel.push { startupPage() } },
                remote,
                PanelItem(getString(R.string.qs_setting), value = qsSizeLabel(QsConfig.read(this).size), meta = getString(R.string.qs_setting_meta), kind = ItemKind.NAV, icon = R.drawable.set_tune) { panel.push { qsPage() } },
                PanelItem(getString(R.string.profiles_title), value = profilesValue(), meta = getString(R.string.profiles_meta), kind = ItemKind.NAV, icon = R.drawable.set_profiles) { panel.push { profilesPage() } },
                system,
                PanelItem(getString(R.string.group_advanced), meta = getString(R.string.group_advanced_meta), kind = ItemKind.NAV, icon = R.drawable.set_advanced) { panel.push { advancedPage() } },
                simple,
            )
        }
        return PanelPage(
            eyebrow = getString(R.string.customise_eyebrow),
            title = getString(R.string.customise_title),
            items = items + listOfNotNull(undoItem()),
        )
    }

    // The four areas you can see on Home, as Customise and This screen both list them.
    private fun lookItem() = state.settings.let { s ->
        PanelItem(getString(R.string.group_look), value = themeLabel(s.theme), meta = getString(R.string.group_look_meta), kind = ItemKind.NAV, icon = R.drawable.set_colour, changed = SettingsGroup.LOOK.changed(s)) { panel.push { lookPage() } }
    }

    private fun backgroundItem() = state.settings.let { s ->
        PanelItem(getString(R.string.group_background), value = backgroundLabel(s.backdrop), meta = getString(R.string.group_background_meta), kind = ItemKind.NAV, icon = R.drawable.qs_picture, changed = SettingsGroup.BACKGROUND.changed(s)) { panel.push { backgroundGroupPage() } }
    }

    private fun layoutItem() = state.settings.let { s ->
        val rowsOn = s.rowOrder.count { it != RowKind.WIDGETS && rowShown(it) }
        PanelItem(getString(R.string.group_layout), value = if (s.homeLayout == HomeLayout.ROWS) resources.getQuantityString(R.plurals.rows_count, rowsOn, rowsOn) else homeLayoutLabel(s.homeLayout), meta = getString(R.string.group_layout_meta), kind = ItemKind.NAV, icon = R.drawable.set_layout, changed = SettingsGroup.LAYOUT.changed(s)) { panel.push { rowsPage() } }
    }

    private fun topBarItem() = state.settings.let { s ->
        PanelItem(getString(R.string.group_top), value = if (s.showClock) clockStyleLabel(s.clockStyle) else getString(R.string.value_off), meta = getString(R.string.group_top_meta), kind = ItemKind.NAV, icon = R.drawable.set_topbar, changed = SettingsGroup.TOP_BAR.changed(s)) { panel.push { topBarPage() } }
    }

    // ---------------------------------------------------------------- profiles

    /** The top bar's profile button: shown while there are two or more profiles, in the worn one's colour. */
    private fun updateProfileButton() {
        if (!::profileButton.isInitialized) return
        val p = Profiles.active(this)
        val shown = p != null && Profiles.shown(this)
        profileButton.visibility = if (shown) View.VISIBLE else View.GONE
        if (shown && p != null) profileButton.show(p.initial, p.colour, getString(R.string.profile_button_description, p.name))
    }

    private fun profilesValue(): String {
        val all = Profiles.list(this)
        return if (all.size < 2) getString(R.string.value_off) else Profiles.active(this)?.name.orEmpty()
    }

    /** The profile button: who is watching. */
    private fun openProfiles() {
        if (quick.isOpen) quick.close()
        openPanel { profileSwitchPage() }
    }

    private fun profileSwitchPage(): PanelPage {
        val active = Profiles.active(this)
        val items = Profiles.list(this).map { p ->
            PanelItem(p.name, selected = p.id == active?.id,
                meta = when { p.id == active?.id -> getString(R.string.profile_in_use); p.hasPin -> getString(R.string.profile_meta_pin); else -> null }) {
                if (p.id == active?.id) panel.close() else switchProfile(p)
            }
        } + PanelItem(getString(R.string.profiles_manage), kind = ItemKind.NAV, icon = R.drawable.set_profiles) { withPin { panel.push { profilesPage() } } }
        return page(getString(R.string.profiles_switch_title), items)
    }

    /** Customise › Profiles. */
    private fun profilesPage(): PanelPage {
        val all = Profiles.list(this)
        val active = Profiles.active(this)
        val items = buildList {
            all.forEach { p ->
                add(PanelItem(p.name, value = if (p.id == active?.id) getString(R.string.profile_in_use) else null,
                    // Someone else's profile with a PIN opens only with it: its PIN cannot be taken off from outside.
                    meta = if (p.hasPin) getString(R.string.profile_meta_pin) else null, kind = ItemKind.NAV) {
                    withProfilePin(p, skip = p.id == active?.id) { panel.push { profilePage(p.id) } }
                })
            }
            if (all.size < Profiles.MAX) {
                add(PanelItem(getString(R.string.profiles_add), meta = getString(R.string.profiles_add_meta, Profiles.MAX), icon = R.drawable.set_profiles) {
                    askRowName(null, R.string.profile_name_new, R.string.profile_name_rename, R.string.profile_name_hint, R.string.profile_name_default) { name ->
                        panel.push { profileStartPage(name) }
                    }
                })
            } else add(PanelItem(getString(R.string.profiles_add), meta = getString(R.string.profiles_full, Profiles.MAX)) { toast(getString(R.string.profiles_full, Profiles.MAX)) })
            undoItem()?.let(::add)
        }
        return page(getString(R.string.profiles_title), items, body = getString(R.string.profiles_body))
    }

    /** A new profile's first set-up: a copy of the one in use, or Core's defaults. */
    private fun profileStartPage(name: String): PanelPage {
        val current = Profiles.active(this)?.name ?: getString(R.string.profile_first_name)
        fun make(copy: Boolean) {
            relabel = getString(R.string.profiles_add)
            val p = Profiles.add(applicationContext, name, copy, getString(R.string.profile_first_name))
            panel.back()
            if (p == null) toast(getString(R.string.profiles_full, Profiles.MAX)) else toast(getString(R.string.profile_added, p.name))
            updateProfileButton()
            panel.refresh()
        }
        return page(getString(R.string.profile_start_title), listOf(
            PanelItem(getString(R.string.profile_start_copy, current), meta = getString(R.string.profile_start_copy_meta)) { make(true) },
            PanelItem(getString(R.string.profile_start_fresh), meta = getString(R.string.profile_start_fresh_meta)) { make(false) },
        ))
    }

    private fun profilePage(id: String): PanelPage {
        val p = Profiles.list(this).firstOrNull { it.id == id } ?: return page(getString(R.string.profiles_title), emptyList())
        val inUse = Profiles.active(this)?.id == id
        val colourAt = Profiles.COLOURS.indexOf(p.colour).coerceAtLeast(0)
        val items = buildList {
            if (!inUse) add(PanelItem(getString(R.string.profile_switch, p.name)) { switchProfile(p) })
            add(PanelItem(getString(R.string.profile_name), value = p.name) {
                askRowName(p.name, R.string.profile_name_new, R.string.profile_name_rename, R.string.profile_name_hint, R.string.profile_name_default) { name ->
                    Profiles.rename(applicationContext, id, name); updateProfileButton(); panel.refresh()
                }
            })
            add(PanelItem(getString(R.string.profile_colour), value = "${colourAt + 1} / ${Profiles.COLOURS.size}", kind = ItemKind.CYCLE,
                level = colourAt.toFloat(), steps = Profiles.COLOURS.size,
                onDirection = { d ->
                    if (d != View.FOCUS_LEFT && d != View.FOCUS_RIGHT) false else {
                        val n = Profiles.COLOURS.size
                        Profiles.setColour(applicationContext, id, Profiles.COLOURS[(colourAt + if (d == View.FOCUS_RIGHT) 1 else n - 1) % n])
                        updateProfileButton(); panel.refresh(); true
                    }
                }) {
                Profiles.setColour(applicationContext, id, Profiles.COLOURS[(colourAt + 1) % Profiles.COLOURS.size]); updateProfileButton(); panel.refresh()
            })
            if (p.hasPin) {
                add(PanelItem(getString(R.string.profile_pin_change)) { askProfilePin(p) })
                add(PanelItem(getString(R.string.profile_pin_remove)) {
                    Profiles.setPin(applicationContext, id, null); toast(getString(R.string.profile_pin_removed, p.name)); panel.refresh()
                })
            } else add(PanelItem(getString(R.string.profile_pin_set), meta = getString(R.string.profile_pin_set_meta)) { askProfilePin(p) })
            add(PanelItem(getString(R.string.profile_delete), meta = getString(if (inUse) R.string.profile_delete_in_use else R.string.profile_delete_meta)) {
                if (inUse) toast(getString(R.string.profile_delete_in_use))
                else confirmProfileDelete(p)
            })
            undoItem()?.let(::add)
        }
        return page(p.name, items)
    }

    private fun askProfilePin(p: Profiles.Profile) {
        askNewPin(keep = { pin -> recorded(getString(R.string.profile_pin_set)) { Profiles.setPin(applicationContext, p.id, pin) } }) {
            toast(getString(R.string.profile_pin_set_done, p.name)); panel.refresh()
        }
    }

    private fun confirmProfileDelete(p: Profiles.Profile) {
        val dialog = android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(getString(R.string.profile_delete_confirm, p.name))
            .setMessage(R.string.profile_delete_meta)
            .setPositiveButton(R.string.profile_delete) { _, _ ->
                var gone = false
                recorded(getString(R.string.profile_delete)) { gone = Profiles.remove(applicationContext, p.id) }
                if (gone) { toast(getString(R.string.profile_deleted, p.name)); updateProfileButton(); panel.back() }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        showCut(dialog)
    }

    /** [then], after [p]'s own PIN; five wrong in a row wait 30 seconds, as the PIN lock does. */
    private fun withProfilePin(p: Profiles.Profile, skip: Boolean = false, then: () -> Unit) {
        if (skip || !p.hasPin) { then(); return }
        // Settings search never asks for a PIN: it stops at a locked profile.
        if (panel.crawling) throw SidePanel.CrawlStop
        Profiles.waitMs(this, p.id).takeIf { it > 0 }?.let { toast(getString(R.string.lock_wait, ((it + 999) / 1000).toInt())); return }
        pinDialog(getString(R.string.lock_enter_title), getString(R.string.profile_pin_ask, p.name)) { pin, dialog, field ->
            when {
                Profiles.checkPin(applicationContext, p.id, pin) -> { dialog.dismiss(); then() }
                Profiles.waitMs(this, p.id) > 0 -> { dialog.dismiss(); toast(getString(R.string.lock_wait, 30)) }
                else -> { field.setText(""); toast(getString(R.string.lock_wrong)) }
            }
        }
    }

    /** Wears [p], after its PIN when it has one. Undo starts over: its steps were the other profile's. */
    private fun switchProfile(p: Profiles.Profile) {
        if (panel.crawling) throw SidePanel.CrawlStop
        fun go() {
            if (!Profiles.switchTo(applicationContext, p.id)) return
            undo.clear()
            panel.close()
            settingsRewritten()
            toast(getString(R.string.profile_switched, p.name))
            // Home was rebuilt under the panel: focus goes back to the button that switched.
            ticker.post { if (profileButton.visibility == View.VISIBLE) profileButton.requestFocus() }
        }
        withProfilePin(p) { go() }
    }

    // ---------------------------------------------------------------- undo

    /**
     * The last changes made in Customise, for the Undo row at the foot of its pages: Home's settings,
     * each app's page, remote buttons, Quick settings, folders, feed rows and profiles. Each step is
     * the settings files as they were ([SettingsSnapshot]).
     */
    private val undo = Undo<Map<String, Map<String, Any>>>()
    private var undoing = false
    /** Actions being noted right now (they nest: a row's press may run updateSettings). */
    private var recording = 0
    /** A better name for the step being noted than the row's own (set inside the action). */
    private var relabel: String? = null
    /** Counts undos, so a press that ran one is not noted as a change of its own. */
    private var undoCount = 0

    /** Runs [action], and notes what it changed as one step Undo can take back, named [label]. */
    private fun recorded(label: String, action: () -> Unit) {
        if (undoing || panel.crawling || yoursBefore != null) { action(); return }
        val before = SettingsSnapshot.take(applicationContext, UNDO_FILES)
        val undos = undoCount
        recording++
        try { action() } finally { recording-- }
        if (recording > 0) return
        val name = relabel ?: label
        relabel = null
        if (undoCount != undos) return
        undo.record(before, SettingsSnapshot.take(applicationContext, UNDO_FILES), name)
    }

    /** Settings files were rewritten (Undo, a profile switch): drop what was read from them and redraw Home. */
    private fun settingsRewritten() {
        Folders.reset()
        AppTweaks.reset()
        KeyRemap.forget()
        val settings = LauncherPreferences.readSettings(applicationContext)
        state = state.copy(settings = settings)
        applySettings(settings)
        renderedKey = null
        if (panel.isOpen) panel.refresh()
        refreshApps()
        // Hidden rows, feed filters and Scores' leagues may all have changed.
        loadChannels()
        updateProfileButton()
    }

    /** The Undo row, while there is something to undo; never in the settings crawl (its name changes). */
    private fun undoItem(): PanelItem? {
        if (panel.crawling) return null
        val step = undo.peek() ?: return null
        val more = undo.size - 1
        return PanelItem(getString(R.string.undo_title, step.label),
            meta = if (more > 0) resources.getQuantityString(R.plurals.undo_meta_more, more, more) else getString(R.string.undo_meta),
            icon = R.drawable.set_undo) { undoLast() }
    }

    private fun undoLast() {
        val step = undo.pop() ?: return
        undoCount++
        undoing = true
        try {
            SettingsSnapshot.write(applicationContext, step.before)
            settingsRewritten()
        } finally { undoing = false }
        toast(getString(R.string.undo_done, step.label))
    }

    // ---------------------------------------------------------------- edit what you are looking at

    /** Menu was held: the panel it opened has already taken the press, so letting go does nothing more. */
    private var menuHeld = false

    /**
     * Menu on Home: what has focus opens its own settings, the same page Hold OK opens (an app's
     * page, a row's, a widget's, a folder's). The top bar's buttons open the top bar; anything
     * with no settings of its own opens This screen.
     */
    private fun editFocused(v: View?) {
        when {
            v == null || v === customiseButton -> openScreenPage(v)
            // Search's hold is voice search, and Quick settings' is its own page: Menu means the bar itself.
            v === profileButton -> { openCustomise(); panel.push { profilesPage() } }
            v === searchButton || v === statusIcons.networkButton || v === statusIcons.bluetoothButton -> { openCustomise(); panel.push { topBarPage() } }
            // An input in Control Room or Hive has no page of its own.
            v is SourceTile && v.source.app == null -> openScreenPage(v)
            v is HexCell && v.source != null && v.source.app == null -> openScreenPage(v)
            v.isLongClickable && v.performLongClick() -> Unit
            else -> openScreenPage(v)
        }
    }

    /** What Menu on [v] would open, named for This screen's first row; null when it has nothing of its own. */
    private fun focusName(v: View): String? = when {
        v === customiseButton || v === searchButton || v === quickButton || v === profileButton -> null
        v === statusIcons.networkButton || v === statusIcons.bluetoothButton -> null
        v is AppCard -> v.app.label
        v is SourceTile -> v.source.app?.label
        v is HexCell -> v.source?.app?.label ?: v.widget?.label
        v is WidgetCard -> Widgets.name(this, v.widget)
        v is FolderCard -> v.folder.name
        v is FocusCard -> rowName(v.kind)
        else -> null
    }

    /**
     * Hold Menu anywhere, or hold OK on the gear: This screen, the areas you can see on Home top
     * to bottom, after the card you were on. From the gear that is the card you left for it.
     */
    private fun openScreenPage(from: View?) {
        // Only the gear stands in for the card you left: on anything else, what has focus is what you are on.
        val target = if (from == null || from === customiseButton) cardFor(lastCard)?.takeIf { focusName(it) != null }
            else from.takeIf { focusName(it) != null }
        openPanel { screenPage(target) }
    }

    private fun screenPage(target: View?): PanelPage {
        val name = target?.let(::focusName)
        return PanelPage(
            eyebrow = getString(R.string.customise_eyebrow),
            title = getString(R.string.screen_title),
            body = getString(R.string.screen_body),
            items = buildList {
                if (target != null && name != null) add(PanelItem(name, meta = getString(R.string.screen_focus_meta), kind = ItemKind.NAV,
                    section = getString(R.string.screen_section_focus)) { if (!panel.crawling) editFocused(target) })
                // Top to bottom, as they sit on screen.
                val bottomBar = state.settings.topBarPlace.bottom
                val areas = if (bottomBar) listOf(layoutItem(), topBarItem()) else listOf(topBarItem(), layoutItem())
                (areas + backgroundItem() + lookItem()).forEachIndexed { i, item ->
                    add(if (i == 0) item.copy(section = getString(R.string.screen_section_screen)) else item)
                }
                add(PanelItem(getString(R.string.screen_everything), meta = getString(R.string.screen_everything_meta), kind = ItemKind.NAV,
                    icon = R.drawable.ic_customise) { panel.push { customisePage() } })
                undoItem()?.let(::add)
            },
        )
    }

    /** Saved looks: three slots, each Home's whole set-up, worn with one press. */
    private fun savedLooksPage(): PanelPage = page(getString(R.string.looks_title), (1..LauncherPreferences.LOOK_SLOTS).map { slot ->
        val at = LauncherPreferences.lookSavedAt(this, slot)
        PanelItem(getString(R.string.looks_slot, slot),
            value = if (at == 0L) getString(R.string.looks_empty) else android.text.format.DateFormat.getMediumDateFormat(this).format(java.util.Date(at)),
            meta = getString(if (at == 0L) R.string.looks_slot_empty_meta else R.string.looks_slot_meta),
            kind = ItemKind.NAV) { panel.push { lookSlotPage(slot) } }
    }, body = getString(R.string.looks_body))

    private fun lookSlotPage(slot: Int): PanelPage {
        val saved = LauncherPreferences.look(this, slot)
        return page(getString(R.string.looks_slot, slot), buildList {
            if (saved != null) add(PanelItem(getString(R.string.looks_wear), meta = getString(R.string.looks_wear_meta)) { wearLook(saved) })
            add(PanelItem(getString(if (saved == null) R.string.looks_save else R.string.looks_replace), meta = getString(R.string.looks_save_meta)) {
                LauncherPreferences.saveLook(applicationContext, slot, state.settings)
                toast(getString(R.string.looks_saved, slot))
                panel.back()
            })
            if (saved != null) add(PanelItem(getString(R.string.looks_clear)) {
                LauncherPreferences.clearLook(applicationContext, slot)
                panel.back()
            })
        })
    }

    /** Wears a saved look; what belongs to this TV rather than the look (hidden rows, weather place, Radio app, Home button) stays. */
    private fun wearLook(look: HomeSettings) = updateSettings { now ->
        look.copy(
            hiddenChannels = now.hiddenChannels,
            hiddenWatchApps = now.hiddenWatchApps,
            weatherLocation = now.weatherLocation,
            radioApp = now.radioApp,
            homeButton = now.homeButton,
        )
    }

    /** Theme, focus colour and how cards look. */
    private fun lookPage(): PanelPage {
        val s = state.settings
        return page(getString(R.string.group_look), listOf(
            PanelItem(getString(R.string.looks_title), meta = getString(R.string.looks_meta), kind = ItemKind.NAV, icon = R.drawable.set_theme,
                value = (1..LauncherPreferences.LOOK_SLOTS).count { LauncherPreferences.lookSavedAt(this, it) != 0L }.let { n -> if (n == 0) getString(R.string.looks_empty) else resources.getQuantityString(R.plurals.looks_count, n, n) }) { panel.push { savedLooksPage() } },
            PanelItem(getString(R.string.setting_theme), value = themeLabel(s.theme), meta = getString(R.string.setting_theme_meta), kind = ItemKind.NAV, icon = R.drawable.set_theme) { panel.push { themePage() } },
            PanelItem(getString(R.string.group_colours), value = if (s.accent == AccentMode.CORE) colourThemeLabel(s.style.colourTheme) else accentLabel(s.accent), meta = getString(R.string.group_colours_meta), kind = ItemKind.NAV, icon = R.drawable.set_colour) { panel.push { coloursPage() } },
            PanelItem(getString(R.string.group_text), value = fontLabel(s.style.headlineFont), meta = getString(R.string.group_text_meta), kind = ItemKind.NAV, icon = R.drawable.set_text) { panel.push { textPage() } },
            cycle(getString(R.string.card_shape), CardShape.entries, s.style.cardShape, ::shapeLabel, getString(R.string.card_shape_meta), default = StyleSettings().cardShape) { v -> updateStyle { it.copy(cardShape = v) } },
            cycle(getString(R.string.diamonds), DiamondStyle.entries, s.style.diamonds, ::diamondLabel, getString(R.string.diamonds_meta), default = StyleSettings().diamonds) { v ->
                updateStyle { it.copy(diamonds = v) }
                railDiamond?.setImageDrawable(Diamonds.drawable(this))
            },
            PanelItem(getString(R.string.setting_card_size), value = cardSizeLabel(s.cardSize), kind = ItemKind.NAV, icon = R.drawable.set_cards) { panel.push { cardSizePage() } },
            cycle(getString(R.string.cards_plate), IconPlate.entries, s.iconPlate, ::plateLabel, getString(R.string.cards_plate_meta), default = HomeSettings().iconPlate) { v -> updateSettings { it.copy(iconPlate = v) } },
            slider(getString(R.string.cards_opacity), s.cardOpacity, OPACITY_MIN, 100, 10, getString(R.string.cards_opacity_meta)) { v -> updateSettings { it.copy(cardOpacity = v) } },
            toggle(getString(R.string.rows_card_names), s.showNames, default = HomeSettings().showNames) { v -> updateSettings { it.copy(showNames = v) } },
            cycle(getString(R.string.setting_motion), MotionLevel.entries, s.style.motion, ::motionLabel, getString(R.string.setting_motion_meta), default = StyleSettings().motion) { v -> updateStyle { it.copy(motion = v) } },
            cycle(getString(R.string.setting_launch), LaunchStyle.entries, s.style.launch, ::launchLabel, getString(R.string.setting_launch_meta), default = StyleSettings().launch) { v -> updateStyle { it.copy(launch = v) } },
            cycle(getString(R.string.setting_motion_feel), MotionFeel.entries, s.style.feel, ::feelLabel, getString(R.string.setting_motion_feel_meta), default = StyleSettings().feel) { v ->
                updateStyle { it.copy(feel = v) }
                // Show it at once: the rows rise again in the new feel behind the panel.
                shelvesContent.post { riseRows(gentle = false, preview = true) }
            },
            toggle(getString(R.string.setting_boot_intro), s.bootIntro, getString(R.string.setting_boot_intro_meta), default = HomeSettings().bootIntro) { v -> updateSettings { it.copy(bootIntro = v) } },
        ))
    }

    private fun launchLabel(l: LaunchStyle) = getString(when (l) {
        LaunchStyle.GROW -> R.string.launch_grow
        LaunchStyle.CARD -> R.string.launch_card
        LaunchStyle.REVEAL -> R.string.launch_reveal
        LaunchStyle.ZOOM -> R.string.launch_zoom
        LaunchStyle.SLIDE -> R.string.launch_slide
        LaunchStyle.COVER -> R.string.launch_cover
        LaunchStyle.FADE -> R.string.launch_fade
    })

    private fun feelLabel(f: MotionFeel) = getString(when (f) {
        MotionFeel.LOOK -> R.string.feel_look
        MotionFeel.SPRINGY -> R.string.feel_springy
        MotionFeel.CALM -> R.string.feel_calm
        MotionFeel.SNAPPY -> R.string.feel_snappy
    })

    private fun diamondLabel(d: DiamondStyle) = getString(when (d) {
        DiamondStyle.EMBER -> R.string.diamonds_ember
        DiamondStyle.FOCUS -> R.string.diamonds_focus
        DiamondStyle.OFF -> R.string.motion_off
    })

    private fun motionLabel(m: MotionLevel) = getString(when (m) {
        MotionLevel.FULL -> R.string.motion_full
        MotionLevel.REDUCED -> R.string.motion_reduced
        MotionLevel.OFF -> R.string.motion_off
    })

    /**
     * Depth behind Customise: Home steps back a little and dims while the
     * panel is open, and comes forward again when it closes.
     */
    /** The screen as it was before a rebuild, null when it could not be drawn. */
    private fun snapshot(): android.graphics.Bitmap? = try {
        val v = window.decorView
        if (v.width <= 0 || v.height <= 0) null
        else android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888).also { v.draw(android.graphics.Canvas(it)) }
    } catch (_: Throwable) { null }

    /** Whether Home is shrunk into the live preview beside Customise. */
    private var staged = false

    /**
     * Live preview: every layer of Home (not the panel) scales down together into the space left of
     * the sheet, so the whole launcher shows as a small screen and each change lands on it at once.
     * The scale's pivot sits where the small screen's left edge and middle line come out right.
     */
    private fun stage(on: Boolean) {
        if (!::panel.isInitialized) return
        val root = panel.parent as? ViewGroup ?: return
        panel.beside = on
        if (on == staged) return
        val w = root.width.toFloat()
        val h = root.height.toFloat()
        if (on && (w <= 0f || h <= 0f)) { root.post { if (panel.isOpen && state.settings.livePreview) stage(true) }; return }
        staged = on
        val margin = dp(PREVIEW_MARGIN_DP).toFloat()
        val scale = ((w - dp(panel.sheetWidthDp() + 16) - margin * 2) / w).coerceIn(0.3f, 0.9f)
        val pivotX = margin / (1f - scale)
        val target = if (on) scale else 1f
        previewScale = scale; previewPivotX = pivotX; previewH = h
        placePreviewFrame(root, on, margin, scale, w, h)
        spotlight(if (on) currentSpot else null)
        pinPivots(root)
        if (on) root.viewTreeObserver.addOnGlobalLayoutListener(pivotKeeper)
        else root.viewTreeObserver.removeOnGlobalLayoutListener(pivotKeeper)
        shrunk.clear()
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child === panel || child.tag == PREVIEW_TAG) continue
            shrunk.add(child)
            if (Motion.off || !root.isLaidOut) { child.scaleX = target; child.scaleY = target }
            else child.animate().scaleX(target).scaleY(target).setDuration(Motion.ms(Motion.SHEET_MS + 80)).setInterpolator(Motion.EASE).start()
        }
    }

    /**
     * Every layer shrinks about the same screen point. A pivot is in the layer's own coordinates,
     * so it moves with the layer's top: a layer still settling when Customise opens (Home started
     * straight into it) would shrink about the wrong point and the rows land on the headline.
     * Pinned again on each layout while the preview shows.
     */
    private fun pinPivots(root: ViewGroup) {
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child === panel || child.tag == PREVIEW_TAG) continue
            child.pivotX = previewPivotX - child.left
            child.pivotY = previewH / 2f - child.top
        }
    }
    private val pivotKeeper = android.view.ViewTreeObserver.OnGlobalLayoutListener {
        (panel.parent as? ViewGroup)?.let { root ->
            if (!staged) return@let
            // A layer added while the preview is open (Home layout switched from Rows to Control
            // Room, say) was never shrunk by stage(): it drew full size over the small screen.
            for (i in 0 until root.childCount) {
                val child = root.getChildAt(i)
                if (child === panel || child.tag == PREVIEW_TAG || child in shrunk) continue
                shrunk.add(child)
                child.scaleX = previewScale; child.scaleY = previewScale
            }
            pinPivots(root)
        }
    }

    /** The layers stage() has shrunk (or grown back) this time; weak, so a removed layer is not held. */
    private val shrunk: MutableSet<View> = java.util.Collections.newSetFromMap(java.util.WeakHashMap())

    private var previewFrame: PreviewFrame? = null
    /** The small screen's rectangle on Home, for the spotlight; the frame view also holds its header above it. */
    private var previewScreen: android.graphics.RectF? = null
    private var previewCaption: TextView? = null

    /**
     * A thin frame around the small screen, so it reads as one screen and not shrunk pieces, and
     * the caption that names each change on it. Both sit over Home, under the panel, unscaled.
     */
    private fun placePreviewFrame(root: ViewGroup, on: Boolean, margin: Float, scale: Float, w: Float, h: Float) {
        val left = margin.toInt()
        val top = ((h - h * scale) / 2f).toInt()
        val width = (w * scale).toInt()
        val height = (h * scale).toInt()
        val frame = previewFrame ?: PreviewFrame(this).apply {
            tag = PREVIEW_TAG
            root.addView(this, root.indexOfChild(panel))
            previewFrame = this
        }
        frame.look = themeLabel(state.settings.theme)
        // Core's caption: mono caps on a hex-cut Panel Ink plate, an Ember diamond leading.
        val caption = previewCaption ?: TextView(this).apply {
            tag = PREVIEW_TAG
            typeface = android.graphics.Typeface.create(Voice.mono, android.graphics.Typeface.BOLD)
            textSize = 13f
            letterSpacing = 0.12f
            isAllCaps = true
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(dp(32), dp(10), dp(20), dp(10))
            background = CutPlate(this@LauncherActivity)
            alpha = 0f
            root.addView(this, root.indexOfChild(panel))
            previewCaption = this
        }
        val head = dp(PreviewFrame.HEADER_DP)
        previewScreen = android.graphics.RectF(left.toFloat(), top.toFloat(), (left + width).toFloat(), (top + height).toFloat())
        frame.layoutParams = FrameLayout.LayoutParams(width, height + head).apply { leftMargin = left; topMargin = top - head }
        caption.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
            leftMargin = left + dp(14); topMargin = top + height + dp(14)
        }
        frame.animate().cancel()
        if (on) {
            frame.visibility = View.VISIBLE
            frame.alpha = 0f
            frame.animate().alpha(1f).setStartDelay(Motion.ms(Motion.SHEET_MS)).setDuration(Motion.ms(200)).start()
        } else {
            frame.visibility = View.GONE
            caption.animate().cancel(); caption.alpha = 0f
        }
    }

    /**
     * After a change on a Customise row while the preview is up: the frame glows in the accent
     * and a caption under the small screen says what changed to what ("Background · App artwork").
     */
    private fun showPreviewChange() {
        if (!staged) return
        val item = panel.focusedItem ?: return
        val value = when (item.kind) {
            ItemKind.TOGGLE -> getString(if (item.on) R.string.value_on else R.string.value_off)
            else -> item.value
        }
        showCaption(listOfNotNull(item.title, value?.takeIf { it.isNotBlank() }).joinToString("  \u00B7  "))
        previewFrame?.let { it.look = themeLabel(state.settings.theme); it.pulse() }
    }

    /** The caption under the small screen: says what changed or what the focused option is. */
    private fun showCaption(text: String) {
        if (!staged) return
        previewCaption?.let { caption ->
            caption.text = text
            caption.setTextColor(Accent.primary)
            caption.animate().cancel()
            caption.translationY = dp(6).toFloat()
            caption.animate().alpha(1f).translationY(0f).setStartDelay(0).setDuration(Motion.ms(180)).withEndAction {
                caption.animate().alpha(0f).setStartDelay(1600).setDuration(Motion.ms(400)).start()
            }.start()
        }
    }

    private var previewScale = 1f
    private var previewPivotX = 0f
    private var previewH = 0f
    private var previewSpot: PreviewSpot? = null
    private var currentSpot: Spot? = null
    private var spotFaded = false

    /** Which part of Home a page is about, by its title (the page builders stay as they are). */
    private fun spotFor(page: PanelPage): Spot? {
        fun t(id: Int) = getString(id)
        return when (page.title) {
            t(R.string.group_top) -> Spot.TOP_BAR
            t(R.string.group_background), t(R.string.background_title), t(R.string.wallpaper_title), t(R.string.motion_title),
            t(R.string.artwork_title), t(R.string.wallpaper_core), t(R.string.dim_title) -> Spot.BACKGROUND
            t(R.string.row_settings), t(R.string.rows_shown), t(R.string.rows_order), t(R.string.rows_spacing), t(R.string.card_size_title),
            t(R.string.group_apps), t(R.string.hidden_title) -> Spot.ROWS
            t(R.string.widgets_choose) -> Spot.WIDGETS
            else -> if (RowKind.entries.any { runCatching { rowName(it) }.getOrNull() == page.title }) Spot.ROWS else null
        }
    }

    /** Where [v] sits in the small screen: its place on full-size Home, scaled about the preview's pivot. */
    private fun previewRectOf(v: View, root: ViewGroup): android.graphics.RectF? {
        var x = 0f; var y = 0f
        var c: View = v
        while (c !== root) {
            x += c.left; y += c.top
            val p = c.parent as? View ?: return null
            x -= p.scrollX; y -= p.scrollY
            c = p
        }
        if (v.width == 0 || v.height == 0) return null
        val s = previewScale
        fun mx(px: Float) = previewPivotX + (px - previewPivotX) * s
        fun my(py: Float) = previewH / 2f + (py - previewH / 2f) * s
        return android.graphics.RectF(mx(x), my(y), mx(x + v.width), my(y + v.height))
    }

    /**
     * Lights the part of the small screen a page is about: the rest dims around an accent outline.
     * A background page instead fades what sits over the wallpaper, so the picture itself shows.
     */
    private fun spotlight(spot: Spot?) {
        val root = if (::panel.isInitialized) panel.parent as? ViewGroup else null
        val target = if (staged && !panel.peeking) spot else null
        // Only undo a fade this did: without the preview, the panel's own dimming of Home stays as it is.
        if (target == Spot.BACKGROUND || spotFaded) {
            spotFaded = target == Spot.BACKGROUND
            val fade = if (spotFaded) 0.2f else 1f
            listOf<View>(topBar, shelves, widgetLayer, infoBox).forEach { it.animate().alpha(fade).setDuration(Motion.ms(220)).start() }
        }
        if (!panel.peeking) currentSpot = spot
        val hole = when (target) {
            Spot.TOP_BAR -> root?.let { previewRectOf(topBar, it) }
            Spot.ROWS -> root?.let { previewRectOf(shelves, it) }
            Spot.WIDGETS -> root?.let { r ->
                (0 until widgetLayer.childCount).map(widgetLayer::getChildAt).filter { it !== hubBackdrop && it.visibility == View.VISIBLE }
                    .mapNotNull { previewRectOf(it, r) }.reduceOrNull { a, b -> a.apply { union(b) } }
            }
            else -> null
        }
        val view = previewSpot ?: root?.let { r ->
            PreviewSpot(this).apply { tag = PREVIEW_TAG; alpha = 0f; r.addView(this, r.indexOfChild(panel), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)) }
                .also { previewSpot = it }
        } ?: return
        view.frame = previewScreen?.let { android.graphics.RectF(it) }
        hole?.inset(-dp(4).toFloat(), -dp(4).toFloat())
        view.hole = hole
        view.animate().cancel()
        view.animate().alpha(if (hole != null) 1f else 0f).setStartDelay(if (hole != null) Motion.ms(Motion.SHEET_MS) else 0).setDuration(Motion.ms(240)).start()
    }

    /** Peek: Home grows back to full size and the menu steps aside until the next key. */
    private fun peek(on: Boolean) {
        if (!staged && !panel.peeking) return
        if (on) {
            panel.peek(true)
            spotlight(null)
            previewCaption?.alpha = 0f
            applyStageScale(1f)
            previewFrame?.visibility = View.GONE
        } else {
            panel.peek(false)
            applyStageScale(previewScale)
            previewFrame?.visibility = View.VISIBLE
            panel.post { spotlight(currentSpot) }
        }
    }

    private fun applyStageScale(target: Float) {
        val root = panel.parent as? ViewGroup ?: return
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child === panel || child.tag == PREVIEW_TAG) continue
            child.animate().scaleX(target).scaleY(target).setDuration(Motion.ms(Motion.SHEET_MS + 80)).setInterpolator(Motion.EASE).start()
        }
    }

    private fun recede(back: Boolean) {
        // Home's cards keep their places (nothing on them moves); the picture behind pushes in a little
        // and the rows dim, so the panel reads as a layer above.
        val views = listOf<View>(shelves, topBar, infoBox)
        if (!Motion.full) {
            views.forEach { it.alpha = 1f }
            backdrop.scaleX = 1f; backdrop.scaleY = 1f
            return
        }
        val ms = Motion.SHEET_MS + 80
        views.forEach { v -> v.animate().alpha(if (back) 0.6f else 1f).setDuration(ms).setInterpolator(Motion.EASE).start() }
        backdrop.animate().scaleX(if (back) 1.05f else 1f).scaleY(if (back) 1.05f else 1f).setDuration(ms * 2).setInterpolator(Motion.EASE).start()
    }

    /** The clock's minute rolls up into place when it changes. */
    private fun rollOnChange(clock: TextView) {
        var last: CharSequence? = null
        clock.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                val now = s?.toString()
                val before = last
                last = now
                if (before == null || before == now || Motion.off || !clock.isAttachedToWindow) return
                clock.translationY = clock.height * 0.45f
                clock.alpha = 0f
                clock.animate().translationY(0f).alpha(1f).setDuration(420).setInterpolator(Motion.SPRING).start()
            }
        })
    }

    /** Card style from an app's options lands on the same page. */
    private fun cardsPage(): PanelPage = lookPage()

    private fun updateStyle(change: (StyleSettings) -> StyleSettings) = updateSettings { it.copy(style = change(it.style)) }

    // ---------------------------------------------------------------- colours

    private fun coloursPage(): PanelPage {
        val s = state.settings
        val st = s.style
        val items = buildList {
            add(PanelItem(getString(R.string.colour_theme), value = colourThemeLabel(st.colourTheme), meta = getString(R.string.colour_theme_meta),
                kind = ItemKind.NAV) { panel.push { colourThemePage() } })
            add(cycle(getString(R.string.setting_accent), AccentMode.entries, s.accent, ::accentLabel, getString(R.string.setting_accent_meta), default = HomeSettings().accent) { v ->
                updateSettings { it.copy(accent = v) }
                accentSource = null
                applyAccent()
            })
            if (s.accent == AccentMode.CUSTOM) {
                val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(st.accentColor, it) }
                fun setHsv(h: Float = hsv[0], sat: Float = hsv[1], v: Float = hsv[2]) {
                    updateStyle { it.copy(accentColor = android.graphics.Color.HSVToColor(floatArrayOf(h, sat, v))) }
                    applyAccent()
                }
                add(cycle(getString(R.string.colour_custom), ACCENT_SWATCHES, st.accentColor.takeIf { it in ACCENT_SWATCHES } ?: ACCENT_SWATCHES[0], ::swatchLabel,
                    getString(R.string.colour_swatch_meta)) { v ->
                    updateStyle { it.copy(accentColor = v) }
                    applyAccent()
                })
                add(slider(getString(R.string.colour_hue), (hsv[0] / 10f).roundToInt() * 10 % 360, 0, 350, 10, getString(R.string.colour_hue_meta),
                    label = { "$it°" }) { setHsv(h = it.toFloat()) })
                add(slider(getString(R.string.colour_saturation), (hsv[1] * 100).roundToInt(), 0, 100, 10, getString(R.string.colour_saturation_meta)) {
                    setHsv(sat = it / 100f)
                })
                add(slider(getString(R.string.colour_brightness), (hsv[2] * 100).roundToInt(), 30, 100, 10, getString(R.string.colour_brightness_meta)) {
                    setHsv(v = it / 100f)
                })
                add(cycle(getString(R.string.colour_gradient), GradientStop.entries, st.gradient, ::gradientLabel, getString(R.string.colour_gradient_meta), default = StyleSettings().gradient) { v ->
                    updateStyle { it.copy(gradient = v) }
                    applyAccent()
                })
            }
            add(cycle(getString(R.string.colour_surface), SurfaceTone.entries, st.surface, ::surfaceLabel, getString(R.string.colour_surface_meta), default = StyleSettings().surface) { v -> updateStyle { it.copy(surface = v) } })
            add(cycle(getString(R.string.colour_text), TextTone.entries, st.textTone, ::textToneLabel, default = StyleSettings().textTone) { v -> updateStyle { it.copy(textTone = v) } })
            add(toggle(getString(R.string.colour_bold_focus), st.boldFocus, getString(R.string.colour_bold_focus_meta), default = StyleSettings().boldFocus) { v -> updateStyle { it.copy(boldFocus = v) } })
            add(toggle(getString(R.string.colour_contrast), st.highContrast, getString(R.string.colour_contrast_meta), default = StyleSettings().highContrast) { v -> updateStyle { it.copy(highContrast = v) } })
            add(PanelItem(getString(R.string.colour_reset), meta = getString(R.string.colour_reset_meta)) { applyColourTheme(StyleSettings().colourTheme) })
        }
        return page(getString(R.string.group_colours), items, body = getString(R.string.colours_body))
    }

    /** Every Core Builds theme, applied as the focus moves over it so Home shows it straight away. */
    private fun colourThemePage(): PanelPage {
        val current = state.settings.style.colourTheme
        return PanelPage(
            eyebrow = getString(R.string.group_colours).uppercase(),
            title = getString(R.string.colour_theme),
            body = getString(R.string.colour_theme_body),
            items = ColourTheme.entries.map { t ->
                PanelItem(colourThemeLabel(t), meta = colourThemeMeta(t), selected = t == current && state.settings.accent == AccentMode.CORE) {
                    applyColourTheme(t)
                    panel.back()
                }
            },
        )
    }

    /** A theme sets the focus pair, surfaces and text together; a Clear theme also turns on Bold focus and High contrast. */
    private fun applyColourTheme(t: ColourTheme) {
        updateSettings {
            it.copy(accent = AccentMode.CORE, style = it.style.copy(
                colourTheme = t, surface = t.surface, textTone = t.text,
                boldFocus = t.clearSight, highContrast = t.clearSight,
            ))
        }
        accentSource = null
        applyAccent()
    }

    private fun colourThemeLabel(t: ColourTheme) = getString(when (t) {
        ColourTheme.BRAND -> R.string.palette_brand
        ColourTheme.CORE -> R.string.palette_core; ColourTheme.AURORA -> R.string.palette_aurora; ColourTheme.EMBER -> R.string.palette_ember
        ColourTheme.ORCHID -> R.string.palette_orchid; ColourTheme.MIDNIGHT -> R.string.palette_midnight; ColourTheme.GLACIER -> R.string.palette_glacier
        ColourTheme.DAYLIGHT -> R.string.palette_daylight; ColourTheme.CLEAR_RED_GREEN -> R.string.palette_clear_rg
        ColourTheme.CLEAR_BLUE_YELLOW -> R.string.palette_clear_by; ColourTheme.CLEAR_MONO -> R.string.palette_clear_mono
    })

    private fun colourThemeMeta(t: ColourTheme) = getString(when (t) {
        ColourTheme.BRAND -> R.string.palette_brand_meta
        ColourTheme.CORE -> R.string.palette_core_meta; ColourTheme.AURORA -> R.string.palette_aurora_meta; ColourTheme.EMBER -> R.string.palette_ember_meta
        ColourTheme.ORCHID -> R.string.palette_orchid_meta; ColourTheme.MIDNIGHT -> R.string.palette_midnight_meta; ColourTheme.GLACIER -> R.string.palette_glacier_meta
        ColourTheme.DAYLIGHT -> R.string.palette_daylight_meta; ColourTheme.CLEAR_RED_GREEN -> R.string.palette_clear_rg_meta
        ColourTheme.CLEAR_BLUE_YELLOW -> R.string.palette_clear_by_meta; ColourTheme.CLEAR_MONO -> R.string.palette_clear_mono_meta
    })

    private fun gradientLabel(g: GradientStop) = getString(when (g) {
        GradientStop.NEIGHBOUR -> R.string.gradient_neighbour; GradientStop.SAME -> R.string.gradient_same
        GradientStop.COMPLEMENT -> R.string.gradient_complement; GradientStop.CORE_BLUE -> R.string.gradient_core_blue
    })

    private fun swatchLabel(color: Int) = getString(when (ACCENT_SWATCHES.indexOf(color)) {
        0 -> R.string.swatch_cyan; 1 -> R.string.swatch_blue; 2 -> R.string.swatch_violet; 3 -> R.string.swatch_pink
        4 -> R.string.swatch_rose; 5 -> R.string.swatch_amber; 6 -> R.string.swatch_lime; 7 -> R.string.swatch_green
        else -> R.string.swatch_white
    })

    private fun surfaceLabel(t: SurfaceTone) = getString(when (t) {
        SurfaceTone.DARK -> R.string.surface_dark; SurfaceTone.TINTED -> R.string.surface_tinted; SurfaceTone.LIGHT -> R.string.surface_light
    })

    private fun textToneLabel(t: TextTone) = getString(when (t) {
        TextTone.BRIGHT -> R.string.text_bright; TextTone.SOFT -> R.string.text_soft; TextTone.TINTED -> R.string.text_tinted
    })

    // ---------------------------------------------------------------- text and fonts

    private fun textPage(): PanelPage {
        val st = state.settings.style
        val headChoices = FontChoice.entries.filter { it != FontChoice.CUSTOM || Fonts.hasFile(this, FontRole.HEADLINE) }
        val bodyChoices = FontChoice.entries.filter { it != FontChoice.CORE_SERIF && (it != FontChoice.CUSTOM || Fonts.hasFile(this, FontRole.BODY)) }
        return page(getString(R.string.group_text), listOf(
            slider(getString(R.string.text_size), st.textScale, StyleSettings.TEXT_MIN, StyleSettings.TEXT_MAX, 5, getString(R.string.text_size_meta)) { v ->
                updateStyle { it.copy(textScale = v) }
            },
            cycle(getString(R.string.font_headline), headChoices, st.headlineFont, ::fontLabel, default = StyleSettings().headlineFont) { v -> updateStyle { it.copy(headlineFont = v) } },
            cycle(getString(R.string.font_body), bodyChoices, st.bodyFont.takeIf { it in bodyChoices } ?: FontChoice.OUTFIT, ::fontLabel) { v -> updateStyle { it.copy(bodyFont = v) } },
            PanelItem(getString(R.string.font_import_headline), meta = getString(R.string.font_import_meta)) { pickFont(FontRole.HEADLINE) },
            PanelItem(getString(R.string.font_import_body)) { pickFont(FontRole.BODY) },
            PanelItem(getString(R.string.text_reset)) {
                updateStyle { it.copy(textScale = 100, headlineFont = FontChoice.CORE_SERIF, bodyFont = FontChoice.OUTFIT) }
            },
        ))
    }

    private fun fontLabel(f: FontChoice) = getString(when (f) {
        FontChoice.CORE_SERIF -> R.string.font_core_serif; FontChoice.OUTFIT -> R.string.font_outfit; FontChoice.SANS -> R.string.font_sans
        FontChoice.CONDENSED -> R.string.font_condensed; FontChoice.SERIF -> R.string.font_serif; FontChoice.MONO -> R.string.font_mono
        FontChoice.CASUAL -> R.string.font_casual; FontChoice.CUSTOM -> R.string.font_custom
    })

    private var pendingFont: FontRole? = null

    /** A .ttf or .otf from any file app (a USB stick, Downloads, a cloud drive), copied into the launcher. */
    private fun pickFont(role: FontRole) {
        pendingFont = role
        val pick = Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
        if (!startPicker(pick, REQUEST_PICK_FONT, getString(R.string.font_pick))) toast(getString(R.string.font_no_picker))
    }

    private fun importFont(uri: android.net.Uri) {
        val role = pendingFont ?: return
        pendingFont = null
        runNet {
            val ok = try {
                val bytes = contentResolver.openInputStream(uri)?.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(64 * 1024)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > 20 * 1024 * 1024) return@use null
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
                if (bytes == null || !Fonts.looksLikeFont(bytes)) false else {
                    val file = Fonts.file(this, role)
                    file.parentFile?.mkdirs()
                    file.writeBytes(bytes)
                    // A file the platform cannot read as a face is not kept.
                    try { android.graphics.Typeface.createFromFile(file); true } catch (_: Exception) { file.delete(); false }
                }
            } catch (_: Exception) {
                false
            }
            runOnUiThread {
                if (!ok) { toast(getString(R.string.font_failed)); return@runOnUiThread }
                Fonts.reload()
                fontImports++
                updateStyle { if (role == FontRole.HEADLINE) it.copy(headlineFont = FontChoice.CUSTOM) else it.copy(bodyFont = FontChoice.CUSTOM) }
            }
        }
    }

    // ---------------------------------------------------------------- per-row settings

    private fun rowSettingsPage(): PanelPage = page(getString(R.string.row_settings), RowKind.entries.filter { !MyRows.isMine(it) || MyRows.get(this, it) != null }.map { kind ->
        val st = state.settings.style.row(kind)
        PanelItem(rowName(kind), value = rowSizeLabel(st.size), kind = ItemKind.NAV) { panel.push { rowStylePage(kind) } }
    })

    private fun watchAgeLabel(a: WatchAge) = if (a == WatchAge.ANY) getString(R.string.watch_age_any)
        else resources.getQuantityString(R.plurals.watch_age_days, a.days, a.days)

    private fun rowSizeLabel(size: RowSize) = when (size) {
        RowSize.AUTO -> getString(R.string.row_size_auto, cardSizeLabel(state.settings.cardSize))
        RowSize.COMPACT -> cardSizeLabel(CardSize.COMPACT)
        RowSize.STANDARD -> cardSizeLabel(CardSize.STANDARD)
        RowSize.LARGE -> cardSizeLabel(CardSize.LARGE)
        RowSize.FIT -> getString(R.string.row_size_fit)
    }

    private fun rowPlateLabel(p: RowPlate) = when (p) {
        RowPlate.AUTO -> getString(R.string.row_size_auto, plateLabel(state.settings.iconPlate))
        RowPlate.SOLID -> plateLabel(IconPlate.SOLID)
        RowPlate.GLASS -> plateLabel(IconPlate.GLASS)
        RowPlate.NONE -> plateLabel(IconPlate.NONE)
        RowPlate.LOGO -> plateLabel(IconPlate.LOGO)
    }

    private fun rowStylePage(kind: RowKind, channel: AppChannel? = null, watchApp: String? = null, scoresWidget: Boolean = false): PanelPage {
        val st = state.settings.style.row(kind)
        val watch = state.settings.style.watch
        fun set(change: (RowStyle) -> RowStyle) = updateStyle { it.withRow(kind, change(it.row(kind))) }
        fun setWatch(change: (WatchInfo) -> WatchInfo) = updateStyle { it.copy(watch = change(it.watch)) }
        val items = buildList {
            // Held on a show: hide that show's app first, the row's own settings after.
            if (watchApp != null) {
                val name = apps.firstOrNull { it.packageName == watchApp }?.label ?: watchApp
                add(PanelItem(getString(R.string.watch_hide_app, name), meta = getString(R.string.watch_hide_app_meta)) {
                    panel.close()
                    setWatchAppHidden(watchApp, true)
                    toast(getString(R.string.watch_hidden_toast, name))
                })
            }
            // Held on a score row or the Scores widget: its leagues and rows first, as Radio puts its own items first.
            if (scoresWidget || (channel != null && Scores.isRow(channel.id))) addAll(scoresItems())
            add(PanelItem(getString(R.string.option_move_row), meta = getString(R.string.option_move_row_meta)) { startRowMove(kind) })
            add(PanelItem(getString(R.string.row_space), meta = getString(R.string.row_space_meta),
                value = (state.settings.rowGaps[kind] ?: 0).takeIf { it > 0 }?.let { "+$it dp" }) { startGapPlacing(kind) })
            add(removeRowItem(kind, channel))
            if (channel != null && channel.fromFeed) {
                add(PanelItem(getString(R.string.feed_games), meta = getString(R.string.feed_games_meta), kind = ItemKind.NAV,
                    value = feedGamesValue(channel.feedBase)) { panel.push { feedGamesPage(channel) } })
            }
            if (channel != null && channel.categories.size >= 2) {
                add(PanelItem(getString(R.string.feed_leagues), meta = getString(R.string.feed_leagues_meta), kind = ItemKind.NAV,
                    value = leaguesValue(channel.feedBase, channel.categories)) { panel.push { leaguesPage(channel.feedBase, channel.categories) } })
            }
            add(cycle(getString(R.string.row_size), RowSize.entries, st.size, ::rowSizeLabel, getString(R.string.row_size_meta), default = StyleSettings().row(kind).size) { v -> set { it.copy(size = v) } })
            if (kind == RowKind.WIDGETS) {
                add(PanelItem(getString(R.string.widgets_choose), meta = getString(R.string.widgets_choose_meta), kind = ItemKind.NAV,
                    value = state.settings.widgets.size.toString()) { panel.push { widgetsPage() } })
            }
            if (kind == RowKind.INPUTS) {
                add(PanelItem(getString(R.string.auto_switch), value = autoSwitchLabel(AutoInput.read(this@LauncherActivity).mode),
                    meta = getString(R.string.auto_switch_meta), kind = ItemKind.NAV) { panel.push { inputsPage() } })
            }
            add(toggle(getString(R.string.row_title), st.title, default = StyleSettings().row(kind).title) { v -> set { it.copy(title = v) } })
            val grid = kind == RowKind.ALL_APPS && state.settings.allAppsGrid
            add(toggle(getString(R.string.row_carousel), st.carousel,
                getString(if (grid) R.string.row_carousel_grid_meta else R.string.row_carousel_meta), default = StyleSettings().row(kind).carousel) { v -> set { it.copy(carousel = v) } })
            if (kind == RowKind.FAVOURITES || kind == RowKind.RECENT || kind == RowKind.ALL_APPS) {
                add(cycle(getString(R.string.cards_plate), RowPlate.entries, st.plate, ::rowPlateLabel, default = StyleSettings().row(kind).plate) { v -> set { it.copy(plate = v) } })
            }
            if (kind == RowKind.FAVOURITES) {
                add(toggle(getString(R.string.row_add_card), state.settings.style.addCard, getString(R.string.row_add_card_meta), default = StyleSettings().addCard) { v -> updateStyle { it.copy(addCard = v) } })
            }
            if (kind == RowKind.CONTINUE) {
                val off = state.settings.hiddenWatchApps.size
                add(PanelItem(getString(R.string.watch_apps), meta = getString(R.string.watch_apps_meta), kind = ItemKind.NAV,
                    value = if (off == 0) getString(R.string.watch_apps_all) else resources.getQuantityString(R.plurals.watch_apps_hidden, off, off)) {
                    panel.push { watchAppsPage() }
                })
                add(cycle(getString(R.string.watch_layout), WatchLayout.entries, watch.layout,
                    { getString(when (it) { WatchLayout.PILL -> R.string.watch_layout_pill; WatchLayout.CARD -> R.string.watch_layout_card; WatchLayout.FULL -> R.string.watch_layout_full }) }, default = WatchInfo().layout) { v -> setWatch { it.copy(layout = v) } })
                add(cycle(getString(R.string.watch_colour), WatchColour.entries, watch.colour, { getString(when (it) {
                    WatchColour.SHOW -> R.string.watch_colour_show
                    WatchColour.THEME -> R.string.watch_colour_theme
                    WatchColour.NEUTRAL -> R.string.watch_colour_neutral
                }) }, getString(R.string.watch_colour_meta), default = WatchInfo().colour) { v -> setWatch { it.copy(colour = v) } })
                add(cycle(getString(R.string.watch_age), WatchAge.entries, watch.age, ::watchAgeLabel, getString(R.string.watch_age_meta), default = WatchInfo().age) { v -> setWatch { it.copy(age = v) } })
                add(toggle(getString(R.string.watch_started_only), watch.startedOnly, getString(R.string.watch_started_only_meta), default = WatchInfo().startedOnly) { v -> setWatch { it.copy(startedOnly = v) } })
                add(toggle(getString(R.string.watch_hero), watch.hero, getString(R.string.watch_hero_meta), default = WatchInfo().hero) { v -> setWatch { it.copy(hero = v) } })
                add(toggle(getString(R.string.watch_show_episode), watch.episode, default = WatchInfo().episode) { v -> setWatch { it.copy(episode = v) } })
                add(toggle(getString(R.string.watch_show_left), watch.timeLeft, default = WatchInfo().timeLeft) { v -> setWatch { it.copy(timeLeft = v) } })
                add(toggle(getString(R.string.watch_show_done), watch.doneBy, default = WatchInfo().doneBy) { v -> setWatch { it.copy(doneBy = v) } })
                add(toggle(getString(R.string.watch_show_progress), watch.progress, default = WatchInfo().progress) { v -> setWatch { it.copy(progress = v) } })
                add(toggle(getString(R.string.watch_show_app), watch.appName, default = WatchInfo().appName) { v -> setWatch { it.copy(appName = v) } })
            }
            add(PanelItem(getString(R.string.row_reset)) {
                updateStyle { it.withRow(kind, RowStyle()).let { s -> if (kind == RowKind.CONTINUE) s.copy(watch = WatchInfo()) else if (kind == RowKind.FAVOURITES) s.copy(addCard = true) else s } }
            })
        }
        return page(rowName(kind), items)
    }

    private fun backgroundGroupPage(): PanelPage {
        val s = state.settings
        val items = buildList {
            add(PanelItem(getString(R.string.setting_background), value = backgroundLabel(s.backdrop), kind = ItemKind.NAV) { panel.push { backgroundPage() } })
            when (s.backdrop) {
                Backdrop.WALLPAPER -> add(PanelItem(getString(R.string.wallpaper_choose), kind = ItemKind.NAV) { panel.push { wallpaperPage() } })
                Backdrop.MOTION -> add(PanelItem(getString(R.string.motion_choose), kind = ItemKind.NAV) { panel.push { motionPage() } })
                else -> Unit
            }
            add(PanelItem(getString(R.string.setting_dim), value = dimLabel(s.dim), kind = ItemKind.NAV) { panel.push { dimPage() } })
            add(screensaverItem())
            if (Look.current.pattern) add(toggle(getString(R.string.setting_honeycomb), s.honeycomb, getString(R.string.setting_honeycomb_meta), default = HomeSettings().honeycomb) { v -> updateSettings { it.copy(honeycomb = v) } })
            if (s.backdrop == Backdrop.WALLPAPER) {
                add(cycle(getString(R.string.setting_blur), listOf(0, 1, 2, 3), s.wallBlur, ::blurLabel, getString(R.string.setting_blur_meta), default = HomeSettings().wallBlur) { v -> updateSettings { it.copy(wallBlur = v) } })
                add(cycle(getString(R.string.setting_slideshow), listOf(0, 5, 15, 30, 60), s.slideshow, ::slideshowLabel, getString(R.string.setting_slideshow_meta), default = HomeSettings().slideshow) { v ->
                    updateSettings { it.copy(slideshow = v) }
                    lastSlideAt = System.currentTimeMillis()
                })
            }
        }
        return page(getString(R.string.group_background), items)
    }

    /** Favourites and All apps: what is in them, their order, their artwork. */
    private fun appsPage(): PanelPage {
        val s = state.settings
        val hiddenCount = state.hidden.count { pkg -> apps.any { it.packageName == pkg } }
        val custom = customArtCount()
        return page(getString(R.string.group_apps), listOf(
            PanelItem(getString(R.string.setting_favourites), value = resources.getQuantityString(R.plurals.setting_favourites_value, state.favourites.size, state.favourites.size)) {
                openFavouritesPicker(asRoot = false)
            },
            cycle(getString(R.string.order_favourites), AppOrder.entries, s.favOrder, ::orderLabel, getString(R.string.order_meta), default = HomeSettings().favOrder) { v -> updateSettings { it.copy(favOrder = v) } },
            cycle(getString(R.string.order_all_apps), AppOrder.entries, s.appsOrder, ::orderLabel, default = HomeSettings().appsOrder) { v -> updateSettings { it.copy(appsOrder = v) } },
            PanelItem(
                getString(R.string.setting_hidden),
                value = if (hiddenCount == 0) getString(R.string.setting_hidden_value_none) else resources.getQuantityString(R.plurals.setting_hidden_value, hiddenCount, hiddenCount),
            ) { panel.push { hiddenPage() } },
            toggle(
                getString(R.string.setting_hide_system), s.hideSystem,
                apps.filter { it.utility }.joinToString(", ") { it.label }.ifEmpty { getString(R.string.setting_hide_system_none) },
            default = HomeSettings().hideSystem) { v -> updateSettings { it.copy(hideSystem = v) } },
            PanelItem(getString(R.string.lock_title), kind = ItemKind.NAV, meta = getString(R.string.lock_meta),
                value = if (!AppLock.hasPin(this)) getString(R.string.lock_off) else resources.getQuantityString(R.plurals.lock_count, AppLock.locked(this).size, AppLock.locked(this).size)) {
                withPin { panel.push { lockPage() } }
            },
            AppUpdates.updates(this).size.let { n ->
                PanelItem(getString(R.string.appupdates_title), meta = getString(R.string.appupdates_meta), kind = ItemKind.NAV,
                    value = if (n == 0) getString(R.string.appupdates_count_none) else resources.getQuantityString(R.plurals.appupdates_count, n, n)) {
                    if (!panel.crawling) sideloaded = null; panel.push { appUpdatesPage() }
                }
            },
            PanelItem(getString(R.string.setting_artwork), value = artworkLabel(), kind = ItemKind.NAV) { panel.push { artworkPage() } },
            PanelItem(
                getString(R.string.setting_custom_art),
                value = if (custom == 0) getString(R.string.setting_hidden_value_none) else resources.getQuantityString(R.plurals.setting_favourites_value, custom, custom),
            ) { panel.push { customArtPage() } },
        ))
    }

    private fun topBarPage(): PanelPage {
        val s = state.settings
        val items = buildList {
            add(PanelItem(getString(R.string.top_bar_move), meta = getString(R.string.top_bar_move_meta), value = topBarPlaceLabel(s.topBarPlace)) { startBarPlacing() })
            add(cycle(getString(R.string.setting_brand), BrandMark.entries, s.brandMark, ::brandMarkLabel, getString(R.string.setting_brand_meta), default = HomeSettings().brandMark) { v -> updateSettings { it.copy(brandMark = v) } })
            add(toggle(getString(R.string.setting_search), s.showSearch, getString(R.string.search_meta), default = HomeSettings().showSearch) { v -> updateSettings { it.copy(showSearch = v) } })
            add(toggle(getString(R.string.setting_clock), s.showClock, default = HomeSettings().showClock) { v -> updateSettings { it.copy(showClock = v) } })
            add(toggle(getString(R.string.setting_glance), s.glance, getString(if (widgetsOnHome(s)) R.string.setting_glance_widgets else R.string.setting_glance_meta), default = HomeSettings().glance) { v -> updateSettings { it.copy(glance = v) }; updateGlance() })
            if (s.showClock) add(cycle(getString(R.string.setting_clock_style), ClockStyle.entries, s.clockStyle, ::clockStyleLabel, default = HomeSettings().clockStyle) { v -> updateSettings { it.copy(clockStyle = v) } })
            add(toggle(getString(R.string.setting_weather), s.weather, getString(R.string.setting_weather_meta), default = HomeSettings().weather) { v ->
                updateSettings { it.copy(weather = v) }
                refreshWidgets()
            })
            if (s.weather) {
                add(cycle(getString(R.string.setting_weather_place), WeatherPlace.entries, s.weatherPlace, ::weatherPlaceLabel, default = HomeSettings().weatherPlace) { v -> updateSettings { it.copy(weatherPlace = v) } })
                add(cycle(getString(R.string.setting_temp_unit), TempUnit.entries, s.tempUnit, ::tempUnitLabel, default = HomeSettings().tempUnit) { v -> updateSettings { it.copy(tempUnit = v) } })
                add(PanelItem(
                    getString(R.string.setting_weather_location),
                    value = s.weatherLocation.ifBlank { getString(R.string.weather_location_auto) },
                    meta = WeatherStore.spotLabel(this@LauncherActivity)?.let { getString(R.string.weather_location_for, it) }
                        ?: when {
                            s.weatherLocation.isNotBlank() -> getString(R.string.weather_location_looking)
                            else -> WeatherStore.zoneCity()?.let { getString(R.string.weather_location_auto_meta, it) } ?: getString(R.string.weather_location_no_city)
                        },
                ) { askWeatherLocation() })
            }
            add(toggle(
                getString(R.string.setting_now_playing), s.nowPlaying,
                getString(if (NowPlayingReader.allowed(this@LauncherActivity)) R.string.setting_now_playing_meta else R.string.setting_now_playing_access),
            default = HomeSettings().nowPlaying) { v ->
                updateSettings { it.copy(nowPlaying = v) }
                refreshWidgets()
            })
            add(toggle(getString(R.string.setting_status_network), s.statusNetwork, getString(R.string.setting_status_network_meta), default = HomeSettings().statusNetwork) { v ->
                updateSettings { it.copy(statusNetwork = v) }
            })
            add(toggle(getString(R.string.setting_status_bluetooth), s.statusBluetooth, getString(R.string.setting_status_bluetooth_meta), default = HomeSettings().statusBluetooth) { v ->
                updateSettings { it.copy(statusBluetooth = v) }
            })
        }
        return page(getString(R.string.group_top), items)
    }

    private fun perfLabel(mode: PerfMode): String = when (mode) {
        PerfMode.AUTO -> getString(R.string.perf_auto, tierLabel(Performance.autoTier(this)))
        PerfMode.SMOOTH -> tierLabel(PerfTier.SMOOTH)
        PerfMode.BALANCED -> tierLabel(PerfTier.BALANCED)
        PerfMode.LIGHT -> tierLabel(PerfTier.LIGHT)
    }

    private fun tierLabel(tier: PerfTier): String = getString(when (tier) {
        PerfTier.SMOOTH -> R.string.perf_smooth
        PerfTier.BALANCED -> R.string.perf_balanced
        PerfTier.LIGHT -> R.string.perf_light
    })

    /** How many of the things that make Core the TV's Home are not working. */
    private fun statusProblems(): Int {
        val keys = Bridge.keys(this)
        val home = isHomeApp() || (keys == Bridge.Keys.ON && state.settings.homeButton && OnlyHome.otherHome(this, packageName) == null)
        return listOf(!home, keys == Bridge.Keys.STOPPED || keys == Bridge.Keys.STALLED || keys == Bridge.Keys.RESTRICTED).count { it } + TvStatus.otherKeyListeners(this).size
    }

    private fun openAccessibilitySettings() =
        try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }

    /**
     * Makes Home's window send Core Keys an event (a pane title that comes and goes), so
     * [HomeHold] can tell a Core Keys that hears from one Android keeps bound but deaf.
     */
    private fun pokeKeys() = runOnUiThread {
        val v = window?.decorView ?: return@runOnUiThread
        v.accessibilityPaneTitle = getString(R.string.status_hold)
        v.postDelayed({ v.accessibilityPaneTitle = null }, 300)
    }

    private fun ago(ms: Long): String =
        android.text.format.DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS).toString()

    /** What [HomeHold] last saw and fixed. */
    private fun holdItem(): PanelItem {
        val checked = HomeHold.checkedAt(this)
        val fixed = HomeHold.fixedAt(this)
        val why = when (HomeHold.fixedWhy(this)) {
            HomeHold.Why.STOPPED -> getString(R.string.hold_why_stopped)
            HomeHold.Why.STALLED -> getString(R.string.hold_why_stalled)
            HomeHold.Why.DEAF -> getString(R.string.hold_why_deaf)
            null -> ""
        }
        val meta = when {
            checked == 0L -> getString(R.string.status_hold_meta_never)
            fixed == 0L -> getString(R.string.status_hold_meta_ok, ago(checked))
            else -> getString(R.string.status_hold_meta_fixed, ago(checked), ago(fixed), why)
        }
        return PanelItem(getString(R.string.status_hold), value = getString(if (Bridge.keys(this) == Bridge.Keys.ON) R.string.setup_status_on else R.string.setup_status_off), meta = meta) {
            HomeHold.checkAsync(this, "status", poke = ::pokeKeys) { runOnUiThread { if (panel.isOpen) panel.refresh() } }
            toast(getString(R.string.hold_checking))
        }
    }

    /** Whether Core runs compiled for this TV ([Optimise]); hidden in the debug build, which Android never compiles. */
    private fun optimisedItem(): PanelItem? {
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) return null
        val at = Optimise.compiledAt(this)
        val trusted = SelfAdb.trusted(this)
        val meta = when {
            at > 0L -> getString(R.string.status_optimised_meta_done, ago(at))
            trusted -> getString(R.string.status_optimised_meta_waiting)
            else -> getString(R.string.status_optimised_meta_needs)
        }
        return PanelItem(getString(R.string.status_optimised), value = getString(if (at > 0L) R.string.setup_status_on else R.string.setup_status_off), meta = meta) {
            if (at == 0L && trusted) {
                toast(getString(R.string.hold_checking))
                Thread({
                    val ok = Optimise.run(applicationContext, asked = true)
                    runOnUiThread {
                        if (!ok) toast(getString(R.string.status_optimised_failed))
                        if (panel.isOpen) panel.refresh()
                    }
                }, "core-compile").start()
            }
        }
    }

    /** Every installed app compiled for this TV ([SpeedUp]): OK twice, because it can take a while. */
    private fun speedUpItem(): PanelItem {
        val running = SpeedUp.progress
        val trusted = SelfAdb.trusted(this)
        val last = SpeedUp.last(this)
        val meta = when {
            running != null -> getString(if (running.profiles) R.string.speed_up_meta_profiles else R.string.speed_up_meta_running, running.done, running.total)
            !trusted -> getString(R.string.speed_up_meta_needs)
            speedUpArmed -> getString(R.string.speed_up_meta_confirm)
            last != null -> getString(if (last.compiled < last.total) R.string.speed_up_meta_last_some else R.string.speed_up_meta_last,
                ago(last.at), last.compiled, last.total)
            else -> getString(R.string.speed_up_meta_never)
        }
        return PanelItem(getString(R.string.speed_up), meta = meta) {
            when {
                SpeedUp.progress != null -> toast(getString(R.string.speed_up_busy))
                !SelfAdb.trusted(this) -> panel.push { adbPage() }
                SpeedUp.freeBytes() < SpeedUp.MIN_FREE_BYTES -> toast(getString(R.string.speed_up_low_storage,
                    android.text.format.Formatter.formatShortFileSize(this, SpeedUp.MIN_FREE_BYTES),
                    android.text.format.Formatter.formatShortFileSize(this, SpeedUp.freeBytes())))
                !speedUpArmed -> { speedUpArmed = true; panel.refresh() }
                else -> {
                    speedUpArmed = false
                    toast(getString(R.string.speed_up_started))
                    val app = applicationContext
                    Thread({
                        val r = SpeedUp.run(app) { runOnUiThread { if (panel.isOpen) panel.refresh() } }
                        runOnUiThread {
                            when (r.outcome) {
                                SpeedUp.Outcome.DONE -> toast(getString(R.string.speed_up_done, r.compiled, r.total))
                                SpeedUp.Outcome.UNREAD -> toast(getString(R.string.speed_up_unread))
                                SpeedUp.Outcome.LINK_LOST -> toast(getString(R.string.speed_up_link_lost, r.done, r.total))
                                SpeedUp.Outcome.LOW_STORAGE -> toast(getString(R.string.speed_up_low_storage,
                                    android.text.format.Formatter.formatShortFileSize(this, SpeedUp.MIN_FREE_BYTES),
                                    android.text.format.Formatter.formatShortFileSize(this, SpeedUp.freeBytes())))
                                SpeedUp.Outcome.BUSY -> toast(getString(R.string.speed_up_busy))
                                SpeedUp.Outcome.NOT_PAIRED -> toast(getString(R.string.speed_up_meta_needs))
                            }
                            if (panel.isOpen) panel.refresh()
                        }
                    }, "core-speed-up").start()
                    panel.refresh()
                }
            }
        }
    }

    /** Core on this TV: each piece Core needs, whether it works, and the setting that fixes it. */
    private fun statusPage(): PanelPage {
        val on = getString(R.string.setup_status_on)
        val off = getString(R.string.setup_status_off)
        val keys = Bridge.keys(this)
        val homeApp = isHomeApp()
        val redirect = keys == Bridge.Keys.ON && state.settings.homeButton && OnlyHome.otherHome(this, packageName) == null
        val items = buildList {
            add(PanelItem(getString(R.string.status_home), value = if (homeApp || redirect) on else off, section = getString(R.string.status_section_home),
                meta = getString(when {
                    homeApp -> R.string.status_home_app
                    redirect -> R.string.status_home_redirect
                    keys == Bridge.Keys.ON -> R.string.status_home_switch_off
                    else -> R.string.status_home_needs_keys
                })) {
                if (!homeApp && keys == Bridge.Keys.ON) panel.push { remotePage() } else openHomeSettings()
            })
            add(PanelItem(getString(R.string.access_label), value = when (keys) {
                Bridge.Keys.MISSING -> getString(R.string.addon_not_installed)
                Bridge.Keys.OFF -> off
                Bridge.Keys.STOPPED -> getString(R.string.setup_status_stopped)
                Bridge.Keys.RESTRICTED -> getString(R.string.setup_status_blocked)
                Bridge.Keys.PARKED -> getString(R.string.keys_parked)
                Bridge.Keys.STALLED -> getString(R.string.setup_status_stalled)
                Bridge.Keys.ON -> on
            }, meta = getString(when (keys) {
                Bridge.Keys.MISSING -> R.string.addon_install_meta
                Bridge.Keys.OFF -> R.string.remote_service_off_meta
                Bridge.Keys.STOPPED -> R.string.remote_service_stopped_meta
                Bridge.Keys.RESTRICTED -> R.string.remote_service_restricted_meta
                Bridge.Keys.PARKED -> R.string.keys_parked_meta
                Bridge.Keys.STALLED -> R.string.remote_service_stalled_meta
                Bridge.Keys.ON -> R.string.status_keys_on
            })) {
                when (keys) {
                    Bridge.Keys.MISSING -> startAddon()
                    Bridge.Keys.STALLED, Bridge.Keys.STOPPED -> if (Bridge.canWriteSecure(this@LauncherActivity) && Bridge.keepKeysOn(this@LauncherActivity)) {
                        toast(getString(R.string.hold_fixing))
                        HomeHold.checkAsync(this@LauncherActivity, "status", poke = ::pokeKeys) { runOnUiThread { if (panel.isOpen) panel.refresh() } }
                    } else openAccessibilitySettings()
                    Bridge.Keys.RESTRICTED -> try {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + Bridge.addonPackage(this@LauncherActivity))))
                    } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }
                    else -> openAccessibilitySettings()
                }
            })
            if (keys != Bridge.Keys.MISSING) {
                add(PanelItem(getString(R.string.keep_keys_on), value = if (Bridge.canWriteSecure(this@LauncherActivity) && Bridge.keepKeysOn(this@LauncherActivity)) on else off,
                    meta = if (Bridge.canWriteSecure(this@LauncherActivity)) getString(R.string.keep_keys_on_meta) else getString(R.string.keep_keys_grant_meta, packageName)) {
                    panel.push { remotePage() }
                })
            }
            if (keys != Bridge.Keys.MISSING) add(holdItem())
            if (keys == Bridge.Keys.ON) {
                val taken = KeyRemap.taken(KeyRemap.all(this@LauncherActivity), state.settings.homeButton)
                add(PanelItem(getString(R.string.status_keys_taken), value = taken.size.toString(),
                    meta = getString(R.string.status_keys_taken_meta, taken.joinToString(", "))) { panel.push { remotePage() } })
            }
            optimisedItem()?.let { add(it) }
            add(speedUpItem())
            if (keys != Bridge.Keys.MISSING) {
                val told = RepairNotice.allowed(this@LauncherActivity)
                add(PanelItem(getString(R.string.repair_setting), value = if (told) on else off, meta = getString(R.string.repair_setting_meta)) {
                    if (told) toast(getString(R.string.repair_setting_on))
                    else try { requestPermissions(arrayOf(RepairNotice.PERMISSION), REQUEST_NOTIFY) } catch (_: Exception) { }
                })
            }
            TvStatus.otherKeyListeners(this@LauncherActivity).forEachIndexed { i, other ->
                add(PanelItem(getString(R.string.status_other_keys, other.label), meta = getString(R.string.status_other_keys_meta),
                    section = getString(R.string.status_section_remote).takeIf { i == 0 }) { openAccessibilitySettings() })
            }
            val media = Bridge.mediaOn(this@LauncherActivity)
            add(PanelItem(getString(R.string.setup_media), value = if (media) on else off, meta = getString(R.string.setup_media_meta),
                section = getString(R.string.status_section_extras)) {
                if (!Bridge.addonInstalled(this@LauncherActivity)) startAddon()
                else try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }
            })
            val watch = WatchNext.granted(this@LauncherActivity)
            add(PanelItem(getString(R.string.setup_watch), value = if (watch) on else off, meta = getString(R.string.setup_watch_meta)) {
                if (!watch) try { requestPermissions(arrayOf(WatchNext.PERMISSION), REQUEST_LISTINGS) } catch (_: Exception) { }
            })
            if (Updates.available(this@LauncherActivity)) {
                val can = Updates.canInstall(this@LauncherActivity)
                add(PanelItem(getString(R.string.setup_updates), value = if (can) on else off, meta = getString(R.string.setup_updates_meta)) {
                    Updates.openInstallPermission(this@LauncherActivity)
                })
            }
        }
        return page(getString(R.string.status_title), items + PanelItem(getString(R.string.adb_title), meta = getString(R.string.adb_meta),
            kind = ItemKind.NAV, section = getString(R.string.adb_section)) { panel.push { adbPage() } }, body = getString(R.string.status_body))
    }

    private fun systemPage(): PanelPage = page(getString(R.string.group_system), listOf(
        statusProblems().let { n ->
            PanelItem(getString(R.string.status_title), kind = ItemKind.NAV, meta = getString(R.string.status_meta),
                value = if (n == 0) getString(R.string.status_all_set) else resources.getQuantityString(R.plurals.status_to_fix, n, n)) { panel.push { statusPage() } }
        },
    ) + updateItems() + listOf(
        CoreApps.APPS.count { CoreApps.installed(this, it) != null }.let { have ->
            PanelItem(getString(R.string.coreapps_title), kind = ItemKind.NAV, meta = getString(R.string.coreapps_meta),
                value = getString(R.string.coreapps_count, have, CoreApps.APPS.size)) { panel.push { coreAppsPage() } }
        },
    ) + languageItems() + listOf(
        PanelItem(getString(R.string.tidy_title), value = if (IdleTidy.on(this)) tidyWaitLabel(IdleTidy.waitMinutes(this)) else getString(R.string.value_off),
            meta = getString(R.string.tidy_meta), kind = ItemKind.NAV, icon = R.drawable.set_advanced) { panel.push { tidyPage() } },
        PanelItem(getString(R.string.setup_again), meta = getString(R.string.setup_again_meta), section = getString(R.string.section_setup)) {
            panel.close(); openSetup()
        },
        PanelItem(getString(R.string.setup_tour_open), meta = getString(R.string.setup_tour_open_meta)) {
            panel.close(); openSetup(start = SETUP_TOUR)
        },
        PanelItem(getString(R.string.setting_set_home), meta = getString(R.string.setting_set_home_meta)) {
            panel.close(); openHomeSettings()
        },
        PanelItem(getString(R.string.setting_backup), meta = getString(R.string.setting_backup_meta)) {
            val where = LauncherBackup.saveToDownloads(applicationContext)
            toast(if (where != null) getString(R.string.toast_backup_saved, where) else getString(R.string.toast_backup_failed))
        },
        PanelItem(getString(R.string.setting_restore), meta = getString(R.string.setting_restore_meta)) { restoreBackup() },
        PanelItem(getString(R.string.setting_share_look), meta = getString(R.string.setting_share_look_meta)) {
            val where = LookShare.saveToDownloads(applicationContext, getString(R.string.look_name, android.os.Build.MODEL))
            toast(if (where != null) getString(R.string.toast_backup_saved, where) else getString(R.string.toast_backup_failed))
        },
        PanelItem(getString(R.string.setting_use_look), meta = getString(R.string.setting_use_look_meta)) {
            val pick = Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
            if (!startPicker(pick, REQUEST_LOOK, getString(R.string.setting_use_look))) toast(getString(R.string.toast_no_picker))
        },
        PanelItem(
            getString(R.string.setting_reset),
            meta = getString(if (resetArmed) R.string.setting_reset_confirm else R.string.setting_reset_meta),
        ) {
            if (!resetArmed) {
                resetArmed = true
                panel.refresh()
            } else {
                LauncherPreferences.reset(applicationContext)
                CustomArtStore.clearAll(applicationContext)
                KeyRemap.clearAll(applicationContext)
                state = HomeState(emptyList(), emptySet(), emptyList(), HomeSettings())
                renderedKey = null
                panel.close()
                toast(getString(R.string.toast_reset))
                refreshApps()
            }
        },
    ), body = getString(R.string.customise_footer))

    /**
     * Customise › Advanced: the settings most people never need, kept off the everyday pages.
     * Tune this box, the performance tier, the adb commands and pairing, and the stats card.
     */
    private fun advancedPage(): PanelPage {
        val qs = getSharedPreferences(QuickSettings.PREFS, MODE_PRIVATE)
        val keys = Bridge.keysOn(this)
        return page(getString(R.string.group_advanced), listOf(
            PanelItem(getString(R.string.tune_title), value = if (ProjectorMode.on(this)) getString(R.string.projector_mode) else null,
                meta = getString(R.string.tune_meta), kind = ItemKind.NAV) { panel.push { tunePage() } },
            cycle(
                getString(R.string.setting_perf), PerfMode.entries, Performance.mode(this), ::perfLabel,
                getString(if (Performance.mode(this) == PerfMode.AUTO && Performance.steppedDown(this)) R.string.setting_perf_meta_stepped else R.string.setting_perf_meta),
            ) { v ->
                Performance.setMode(applicationContext, v)
                renderedKey = null
                applySettings(state.settings)
                panel.refresh()
            }.let { item ->
                // Holding OK is the only way to forget a step down; cycling past Auto keeps it.
                if (Performance.mode(this) != PerfMode.AUTO || !Performance.steppedDown(this)) item
                else item.copy(reset = {
                    Performance.startOver(applicationContext)
                    renderedKey = null
                    applySettings(state.settings)
                    panel.refresh()
                })
            },
            if (keys) {
                toggle(getString(R.string.qs_stats), qs.getBoolean(QuickSettings.KEY_STATS, false), getString(R.string.advanced_stats_meta)) { v ->
                    qs.edit().putBoolean(QuickSettings.KEY_STATS, v).apply()
                    panel.refresh()
                }
            } else {
                PanelItem(getString(R.string.qs_stats), value = getString(R.string.value_off), meta = getString(R.string.qs_stats_needs_keys)) {
                    try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }
                }
            },
            PanelItem(getString(R.string.adb_title), meta = getString(R.string.adb_meta), kind = ItemKind.NAV,
                value = getString(if (AdbWireless.paired(this)) R.string.adb_paired else R.string.adb_not_paired)) { panel.push { adbPage() } },
        ), body = getString(R.string.advanced_body))
    }

    /** The Updates group at the top of System: what is installed, what is offered, and the one button. */
    private fun updateItems(): List<PanelItem> {
        val section = getString(R.string.section_updates)
        if (!Updates.available(this)) {
            return listOf(PanelItem(getString(R.string.update_not_channel), meta = getString(R.string.update_not_channel_meta), section = section) {})
        }
        val installed = Updates.installedName(this)
        // A download for the add-on shows on its own row, not as a launcher update.
        val forAddon = (Updates.status as? Updates.Status.Downloading)?.offer?.packageName == Bridge.addonPackage(this) ||
            (Updates.status as? Updates.Status.Installing)?.offer?.packageName == Bridge.addonPackage(this)
        val main = when (val st = Updates.status.takeUnless { forAddon } ?: Updates.Status.Idle) {
            is Updates.Status.Available -> PanelItem(
                getString(R.string.update_install, st.offer.versionName),
                meta = (listOf(getString(R.string.update_install_meta)) +
                    listOfNotNull(Updates.addonOffer(this)?.takeIf { Bridge.addonInstalled(this) }?.let { getString(R.string.update_with_keys, it.versionName) }) +
                    (st.offer.added + st.offer.fixed).map { "• ${it.title}" }).joinToString("\n"),
                value = getString(R.string.update_available_value, st.offer.versionName),
                section = section,
            ) { startUpdate(st.offer) }
            is Updates.Status.Downloading -> PanelItem(getString(R.string.update_install, st.offer.versionName),
                value = getString(R.string.update_downloading, st.percent), section = section) {}
            is Updates.Status.Installing -> PanelItem(getString(R.string.update_install, st.offer.versionName),
                value = getString(R.string.update_installing), section = section) {}
            else -> PanelItem(
                getString(R.string.update_check),
                meta = (st as? Updates.Status.Failed)?.let { getString(R.string.update_failed, it.reason) }
                    ?: getString(R.string.update_check_meta, installed),
                value = when (st) {
                    is Updates.Status.Checking -> getString(R.string.update_checking)
                    is Updates.Status.UpToDate -> getString(R.string.update_current)
                    is Updates.Status.Failed -> getString(R.string.update_failed_value)
                    else -> installed
                },
                section = section,
            ) { Updates.check(this) }
        }
        val items = mutableListOf(main)
        (Updates.status as? Updates.Status.Available)?.let { st ->
            items += PanelItem(getString(R.string.update_later), meta = getString(R.string.update_later_meta, st.offer.versionName)) {
                Updates.dismiss(applicationContext, st.offer.versionCode)
                panel.back()
            }
        }
        items += addonItem()
        items += toggle(getString(R.string.update_auto), Updates.autoCheck(this), getString(R.string.update_auto_meta)) { on ->
            Updates.setAutoCheck(applicationContext, on)
            panel.refresh()
        }
        return items
    }

    /** Launchable apps installed from a file that no source covers yet, read off the main thread. */
    private var sideloaded: List<LaunchableApp>? = null
    private var sideloadedLoading = false

    /** Apps › App updates: catalog apps with their version and an Update, then the rest installed from a file. */
    private fun appUpdatesPage(): PanelPage {
        // Settings search reads this page too: only a page someone opens asks the network.
        if (!panel.crawling && AppUpdates.releases.isEmpty() && !AppUpdates.checking && AppUpdates.lastChecked(this) == 0L) AppUpdates.check(this)
        val tracked = AppUpdates.tracked(this)
        val pending = tracked.filter { AppUpdates.update(it) != null }
        val items = buildList {
            if (pending.size > 1) add(PanelItem(getString(R.string.appupdates_update_all, pending.size), meta = pending.joinToString(" · ") { it.source.name }) {
                startAppUpdates(pending.map { it.source.packageName })
            })
            for (t in tracked) {
                val pkg = t.source.packageName
                val st = AppUpdates.state(pkg)
                val busy = when (st) {
                    is AppUpdates.State.Downloading -> getString(R.string.update_downloading, st.percent)
                    AppUpdates.State.Confirming -> getString(R.string.update_installing)
                    else -> null
                }
                val release = AppUpdates.update(t)
                val meta = listOfNotNull(
                    "github.com/${t.source.repo}",
                    (st as? AppUpdates.State.Failed)?.reason?.let { getString(R.string.coreapps_failed, it) },
                ).joinToString("\n")
                val art = apps.firstOrNull { it.packageName == pkg }?.art
                add(when {
                    t.byPlay -> PanelItem(t.source.name, meta = getString(R.string.appupdates_by_play), value = t.versionName, art = art) {}
                    release != null -> PanelItem(t.source.name, meta = meta, art = art,
                        value = busy ?: getString(R.string.coreapps_update, t.versionName, release.tag)) { startAppUpdates(listOf(pkg)) }
                    AppUpdates.releases[pkg] == null -> PanelItem(t.source.name, meta = meta, art = art, value = busy ?: getString(R.string.appupdates_unknown, t.versionName)) {}
                    else -> PanelItem(t.source.name, meta = meta, art = art, value = busy ?: getString(R.string.appupdates_current, t.versionName)) {}
                })
            }
            val last = AppUpdates.lastChecked(this@LauncherActivity)
            val checkedMeta = listOfNotNull(
                if (last == 0L) getString(R.string.appupdates_never)
                else getString(R.string.appupdates_checked, android.text.format.DateUtils.getRelativeTimeSpanString(last, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS)),
                AppUpdates.lastError?.let { getString(R.string.appupdates_failed_check, it) },
            ).joinToString("\n")
            // Only apps installed from a file are checked: with every tracked app kept current by
            // the Play Store, Check now would have nothing to ask GitHub and seem to do nothing.
            if (tracked.any { !it.byPlay }) add(PanelItem(getString(if (AppUpdates.checking) R.string.appupdates_checking else R.string.appupdates_check), meta = checkedMeta) {
                AppUpdates.check(this@LauncherActivity)
            })
            val others = sideloaded ?: run {
                if (!sideloadedLoading) {
                    sideloadedLoading = true
                    // Core's own builds and the suite update through Core's own feeds, not here.
                    val candidates = apps.filter { a ->
                        !AppUpdates.handles(a.packageName) && !CoreApps.isSuite(a.packageName) && !a.utility &&
                            !a.packageName.startsWith("tv.corebuilds.") && !a.packageName.startsWith("dev.corebuilds.")
                    }
                    runLocal {
                        val list = candidates.filter { a ->
                            val by = AppUpdates.installer(applicationContext, a.packageName)
                            val system = try { (packageManager.getApplicationInfo(a.packageName, 0).flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0 } catch (_: Exception) { true }
                            !system && by != "com.android.vending"
                        }
                        runOnUiThread { sideloadedLoading = false; sideloaded = list; panel.refresh() }
                    }
                }
                emptyList()
            }
            others.forEachIndexed { i, a ->
                add(PanelItem(a.label, value = packageManager.packageInfoOrNull(a.packageName)?.versionName.orEmpty(), art = a.art,
                    section = if (i == 0) getString(R.string.appupdates_other) else null) {})
            }
        }
        return PanelPage(
            eyebrow = getString(R.string.customise_eyebrow),
            title = getString(R.string.appupdates_title),
            // The page's text holds 5 lines: with none of the four apps here, say that, not the rules.
            body = getString(if (tracked.isEmpty()) R.string.appupdates_none else R.string.appupdates_body),
            items = items,
            empty = getString(R.string.appupdates_none),
        )
    }

    private fun startAppUpdates(pkgs: List<String>) {
        if (!Updates.canInstall(this)) {
            toast(getString(R.string.update_permission))
            Updates.openInstallPermission(this)
            return
        }
        AppUpdates.install(this, pkgs)
        panel.refresh()
    }

    /** System › Core Builds apps: each app's version, and Install, Update or Open. */
    private fun coreAppsPage(): PanelPage {
        if (!CoreApps.checked && !panel.crawling) CoreApps.check(this)
        val missing = CoreApps.missing(this)
        val items = buildList {
            if (missing.isNotEmpty()) {
                add(PanelItem(getString(R.string.coreapps_install_all, missing.size), meta = missing.joinToString(" · ") { it.name }) { startCoreApps(missing) })
            }
            for (app in CoreApps.APPS) {
                val have = CoreApps.installed(this@LauncherActivity, app)
                val update = CoreApps.update(this@LauncherActivity, app)
                val busy = when (val st = CoreApps.state(app)) {
                    is CoreApps.State.Downloading -> getString(R.string.update_downloading, st.percent)
                    CoreApps.State.Confirming -> getString(R.string.update_installing)
                    else -> null
                }
                val failed = (CoreApps.state(app) as? CoreApps.State.Failed)?.reason
                val meta = listOfNotNull(getString(app.blurb), failed?.let { getString(R.string.coreapps_failed, it) }).joinToString("\n")
                add(when {
                    have == null -> PanelItem(app.name, meta = meta, value = busy ?: getString(R.string.coreapps_install)) { startCoreApps(listOf(app)) }
                    update != null -> PanelItem(app.name, meta = meta,
                        value = busy ?: getString(R.string.coreapps_update, have.second, update.versionName)) { startCoreApps(listOf(app)) }
                    else -> PanelItem(app.name, meta = meta, value = busy ?: have.second) {
                        CoreApps.launchIntent(this@LauncherActivity, app)?.let { panel.close(); startActivity(it) }
                            ?: toast(getString(R.string.coreapps_no_screen, app.name))
                    }
                })
            }
        }
        return page(getString(R.string.coreapps_title), items, body = getString(R.string.coreapps_body))
    }

    private fun startCoreApps(apps: List<CoreApps.App>) {
        if (!Updates.canInstall(this)) {
            toast(getString(R.string.update_permission))
            Updates.openInstallPermission(this)
            return
        }
        if (apps.size == 1) CoreApps.install(this, apps.first()) else CoreApps.installAll(this)
        panel.refresh()
    }

    /** The Core Keys add-on: installed and current, to install, or to update. */
    private fun addonItem(): PanelItem {
        val have = Bridge.addonVersion(this)
        val offer = Updates.addonOffer(this)
        val st = Updates.status
        val busy = when {
            st is Updates.Status.Downloading && st.offer.packageName == Bridge.addonPackage(this) -> getString(R.string.update_downloading, st.percent)
            st is Updates.Status.Installing && st.offer.packageName == Bridge.addonPackage(this) -> getString(R.string.update_installing)
            else -> null
        }
        return when {
            have == null -> PanelItem(getString(R.string.addon_install), meta = getString(R.string.addon_install_meta),
                value = busy ?: getString(R.string.addon_not_installed)) { startAddon() }
            offer != null -> PanelItem(getString(R.string.addon_update, offer.versionName), meta = getString(R.string.addon_current_meta),
                value = busy ?: getString(R.string.update_available_value, offer.versionName)) { startAddon() }
            else -> PanelItem(getString(R.string.addon_current), meta = getString(R.string.addon_current_meta),
                value = packageManager.packageInfoOrNull(Bridge.addonPackage(this))?.versionName ?: "") {}
        }
    }

    /** Download and install the add-on from the beta's release, after the same checks as an update. */
    private fun startAddon() {
        if (!Updates.available(this)) { toast(getString(R.string.addon_by_hand)); return }
        if (!Updates.canInstall(this)) {
            toast(getString(R.string.update_permission))
            Updates.openInstallPermission(this)
            return
        }
        Updates.installAddon(this) { ok -> if (!ok) toast(getString(R.string.addon_unavailable)) }
    }

    /** A new version on Home: what's new, what's fixed, Update now or Later. Not over setup or Quick settings. */
    private fun promptUpdate(offer: Updates.Offer) {
        glanceOffer = offer
        if (isFinishing || setup.isOpen || quick.isOpen || updatePrompt.isOpen) return
        // Android's own dialogs (TV listings, the installer) hold the window: wait until Core has it back.
        if (!hasWindowFocus()) { pendingPrompt = offer; return }
        pendingPrompt = null
        if (!Updates.promptDue(applicationContext, offer)) return
        Updates.markPrompted(applicationContext, offer)
        if (panel.isOpen) panel.close()
        updatePrompt.show(
            eyebrow = getString(R.string.update_prompt_eyebrow),
            title = getString(R.string.update_prompt_title, offer.versionName),
            subtitle = getString(R.string.update_prompt_sub, Updates.installedName(this)),
            added = offer.added,
            fixed = offer.fixed,
            actions = listOf(
                UpdatePrompt.Action(getString(R.string.update_prompt_now), primary = true) { startUpdate(offer) },
                UpdatePrompt.Action(getString(R.string.update_prompt_later), primary = false) {
                    toast(getString(R.string.update_prompt_later_toast))
                },
            ),
        )
    }

    /** Once, on the first Home after an update Core installed: what changed. */
    private fun showUpdatedNotes() {
        if (setup.isOpen || updatePrompt.isOpen) return
        val notes = Updates.takeUpdatedNotes(applicationContext) ?: return
        updatePrompt.show(
            eyebrow = getString(R.string.updated_eyebrow),
            title = getString(R.string.updated_title, notes.versionName),
            subtitle = getString(R.string.updated_sub),
            added = notes.added,
            fixed = notes.fixed,
            actions = listOf(UpdatePrompt.Action(getString(R.string.updated_ok), primary = true) {}),
        )
    }

    private fun startUpdate(offer: Updates.Offer) {
        if (!Updates.canInstall(this)) {
            toast(getString(R.string.update_permission))
            Updates.openInstallPermission(this)
            return
        }
        Updates.install(this, offer)
    }

    // ---------------------------------------------------------------- make it yours

    /** Home as it was when Make it yours opened; null while it is closed. */
    private var yoursBefore: HomeSettings? = null
    /** The settings files when Make it yours began: its four answers are one Undo step. */
    private var yoursSnapshot: Map<String, Map<String, Any>>? = null
    /** "A wallpaper" was the answer: its picker opens when the questions end. */
    private var yoursWallpaper = false

    /** Four questions on the setup screen; each answer applies at once and moves on. */
    internal fun openMakeItYours() {
        if (panel.isOpen) panel.close()
        if (quick.isOpen) quick.close()
        shelves.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        topBar.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        yoursSnapshot = SettingsSnapshot.take(applicationContext, UNDO_FILES)
        yoursBefore = state.settings
        yoursWallpaper = false
        setup.onFinish = { yoursFinished() }
        setup.open(listOf(::yoursUse, ::yoursBusy, ::yoursMoves, ::yoursBehind), focusSelected = true)
    }

    private fun yoursFinished() {
        setup.onFinish = { setupFinished() }
        shelves.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        topBar.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        val before = yoursBefore ?: return
        yoursBefore = null
        val changed = before != state.settings
        // The four answers are one step for Undo.
        yoursSnapshot?.let { undo.record(it, SettingsSnapshot.take(applicationContext, UNDO_FILES), getString(R.string.yours_title)) }
        yoursSnapshot = null
        if (yoursWallpaper && state.settings.backdrop == Backdrop.WALLPAPER) {
            openCustomise()
            panel.push { backgroundGroupPage() }
            panel.push { wallpaperPage() }
        } else {
            goToTop()
            if (changed) toast(getString(R.string.yours_done))
        }
    }

    private fun <T> yoursStep(title: Int, body: Int, answers: List<T>, apply: (HomeSettings, T) -> HomeSettings,
                              label: (T) -> Pair<Int, Int>, picked: (T) -> Unit = {}): SetupStep {
        val now = MakeItYours.current(state.settings, answers, apply)
        return SetupStep(
            eyebrow = getString(R.string.yours_title),
            title = getString(title),
            body = getString(body),
            choices = answers.map { a ->
                val (t, m) = label(a)
                SetupChoice(getString(t), getString(m), selected = a == now) {
                    updateSettings { s -> apply(s, a) }
                    picked(a)
                    setup.next()
                }
            } + SetupChoice(getString(R.string.yours_keep), getString(R.string.yours_keep_meta), primary = true) { setup.next() },
        )
    }

    private fun yoursUse() = yoursStep(R.string.yours_use_title, R.string.yours_use_body, MakeItYours.Use.entries, MakeItYours::apply, { u ->
        when (u) {
            MakeItYours.Use.APPS -> R.string.yours_use_apps to R.string.yours_use_apps_meta
            MakeItYours.Use.LIVE -> R.string.yours_use_live to R.string.yours_use_live_meta
            MakeItYours.Use.GAMES -> R.string.yours_use_games to R.string.yours_use_games_meta
            MakeItYours.Use.MIXED -> R.string.yours_use_mixed to R.string.yours_use_mixed_meta
        }
    })

    private fun yoursBusy() = yoursStep(R.string.yours_busy_title, R.string.yours_busy_body, MakeItYours.Busy.entries, MakeItYours::apply, { b ->
        when (b) {
            MakeItYours.Busy.CALM -> R.string.yours_busy_calm to R.string.yours_busy_calm_meta
            MakeItYours.Busy.BALANCED -> R.string.yours_busy_balanced to R.string.yours_busy_balanced_meta
            MakeItYours.Busy.FULL -> R.string.yours_busy_full to R.string.yours_busy_full_meta
        }
    })

    private fun yoursMoves() = yoursStep(R.string.yours_moves_title, R.string.yours_moves_body, MakeItYours.Moves.entries, MakeItYours::apply, { m ->
        when (m) {
            MakeItYours.Moves.LIVELY -> R.string.yours_moves_lively to R.string.yours_moves_lively_meta
            MakeItYours.Moves.SMOOTH -> R.string.yours_moves_smooth to R.string.yours_moves_smooth_meta
            MakeItYours.Moves.QUICK -> R.string.yours_moves_quick to R.string.yours_moves_quick_meta
            MakeItYours.Moves.STILL -> R.string.yours_moves_still to R.string.yours_moves_still_meta
        }
    })

    private fun yoursBehind() = yoursStep(R.string.yours_behind_title, R.string.yours_behind_body, MakeItYours.Behind.entries, MakeItYours::apply, { b ->
        when (b) {
            MakeItYours.Behind.ARTWORK -> R.string.yours_behind_artwork to R.string.yours_behind_artwork_meta
            MakeItYours.Behind.GLOW -> R.string.yours_behind_glow to R.string.yours_behind_glow_meta
            MakeItYours.Behind.PLAIN -> R.string.yours_behind_plain to R.string.yours_behind_plain_meta
            MakeItYours.Behind.WALLPAPER -> R.string.yours_behind_wallpaper to R.string.yours_behind_wallpaper_meta
        }
    }, picked = { yoursWallpaper = it == MakeItYours.Behind.WALLPAPER })

    // ---------------------------------------------------------------- first-run setup

    private var favouritesAfterSetup = false
    /** The rail's diamond, repainted when Customise › Look › Diamonds changes. */
    private var railDiamond: ImageView? = null

    internal fun openSetup(start: Int = 0, focusSelected: Boolean = false) {
        if (panel.isOpen) panel.close()
        if (quick.isOpen) quick.close()
        shelves.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        topBar.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        favouritesAfterSetup = false
        yoursWallpaper = false
        setup.onFinish = { setupFinished() }
        // Simple or Full first. Full: Make it yours' four questions; Look and Layout then fine-tune
        // what they set, and profiles made next start from all of it. Simple skips those.
        val fullOnly = listOf(::yoursUse, ::yoursBusy, ::yoursMoves, ::yoursBehind, ::setupLook, ::setupLayout, ::setupWho)
        val steps = listOf(::setupWelcome, ::setupHowMuch) + fullOnly + listOf(::setupConnect, ::setupTidy, ::setupTour)
        setup.open(steps, start, focusSelected, skip = { i -> state.settings.simple && i in 2 until 2 + fullOnly.size })
    }

    /** Setup's new steps once, for anyone who finished setup before they existed. */
    private var whatsNewOpen = false

    private fun openWhatsNew() {
        if (panel.isOpen) panel.close()
        if (quick.isOpen) quick.close()
        shelves.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        topBar.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        whatsNewOpen = true
        setup.onFinish = { whatsNewFinished() }
        setup.open(listOf(::whatsNewIntro, ::setupWho, ::setupTidy), 0, focusSelected = false)
    }

    private fun whatsNewFinished() {
        whatsNewOpen = false
        Setup.markSeenNew(applicationContext)
        setup.onFinish = { setupFinished() }
        shelves.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        topBar.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        goToTop()
    }

    private fun whatsNewIntro() = SetupStep(
        eyebrow = getString(R.string.new_eyebrow),
        title = getString(R.string.new_title),
        body = getString(R.string.new_body),
        features = listOf(
            R.string.feat_profiles to R.string.feat_profiles_where,
            R.string.feat_undo to R.string.feat_undo_where,
            R.string.feat_tidy to R.string.feat_tidy_where,
        ).map { (t, w) -> SetupFeature(getString(t), getString(w)) },
        wide = true,
        choices = listOf(
            SetupChoice(getString(R.string.new_show), primary = true) { setup.next() },
            SetupChoice(getString(R.string.new_later), getString(R.string.new_later_meta)) { setup.finish() },
        ),
    )

    /** Who watches: just one person, or a profile each (the top bar's profile button appears). */
    private fun setupWho(): SetupStep {
        val all = Profiles.list(this)
        fun addSomeone() = askRowName(null, R.string.setup_who_add_title, R.string.setup_who_add_title, R.string.profile_name_hint, R.string.profile_name_default) { name ->
            if (Profiles.add(applicationContext, name, copyCurrent = true, firstName = getString(R.string.profile_first_name)) == null)
                toast(getString(R.string.profiles_full, Profiles.MAX))
            updateProfileButton(); setup.refresh()
        }
        val choices = if (all.size < 2) listOf(
            SetupChoice(getString(R.string.setup_who_me), getString(R.string.setup_who_me_meta), primary = true) { setup.next() },
            SetupChoice(getString(R.string.setup_who_few), getString(R.string.setup_who_few_meta)) {
                // Your own name first (the set-up made so far becomes yours), then the next person's.
                askRowName(null, R.string.setup_who_you_title, R.string.setup_who_you_title, R.string.profile_name_hint, R.string.profile_first_name) { you ->
                    // Asked again after a cancelled second name: the one profile takes the new name.
                    Profiles.ensureFirst(applicationContext, you).let { if (it.name != Profiles.cleanName(you)) Profiles.rename(applicationContext, it.id, you) }
                    addSomeone()
                }
            },
        ) else all.map { p ->
            SetupChoice(p.name, if (p.id == Profiles.active(this)?.id) getString(R.string.profile_in_use) else null, selected = p.id == Profiles.active(this)?.id) { }
        } + listOfNotNull(
            if (all.size < Profiles.MAX) SetupChoice(getString(R.string.setup_who_another)) { addSomeone() } else null,
            SetupChoice(getString(R.string.setup_next), getString(R.string.setup_who_later), primary = true) { setup.next() },
        )
        return SetupStep(eyebrow = getString(R.string.setup_who_eyebrow), title = getString(R.string.setup_who_title),
            body = getString(R.string.setup_who_body), choices = choices)
    }

    /** Free memory when idle: on or off, and how long Home waits untouched. */
    private fun setupTidy(): SetupStep {
        val on = IdleTidy.on(this)
        val wait = IdleTidy.waitMinutes(this)
        val adb = SelfAdb.trusted(this)
        val choices = listOfNotNull(
            SetupChoice(getString(R.string.tidy_on), getString(if (adb) R.string.tidy_on_meta else R.string.tidy_on_meta_no_adb),
                getString(if (on) R.string.setup_status_on else R.string.setup_status_off), on) {
                IdleTidy.setOn(applicationContext, !on); armIdleTidy(); setup.refresh()
            },
            if (on) SetupChoice(getString(R.string.tidy_wait), getString(R.string.setup_tidy_wait_meta), tidyWaitLabel(wait), true) {
                IdleTidy.setWaitMinutes(applicationContext, IdleTidy.WAITS[(IdleTidy.WAITS.indexOf(wait) + 1) % IdleTidy.WAITS.size]); armIdleTidy(); setup.refresh()
            } else null,
            SetupChoice(getString(R.string.setup_next), primary = true) { setup.next() },
        )
        return SetupStep(eyebrow = getString(R.string.setup_tidy_eyebrow), title = getString(R.string.tidy_title),
            body = getString(R.string.tidy_body), choices = choices)
    }

    private fun setupFinished() {
        Setup.markDone(applicationContext)
        // Setup now holds everything What's new would show.
        Setup.markSeenNew(applicationContext)
        // Setup offered TV listings as its own choice (or was skipped): Core does not ask again by itself.
        // Turning Continue watching back on in Customise is the way to be asked.
        getSharedPreferences(ASKED_FILE, MODE_PRIVATE).edit().putBoolean(KEY_LISTINGS_ASKED, true).apply()
        shelves.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        topBar.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        val wallpaper = yoursWallpaper && state.settings.backdrop == Backdrop.WALLPAPER
        yoursWallpaper = false
        when {
            favouritesAfterSetup -> openFavouritesPicker(asRoot = true)
            // "A wallpaper" was the answer behind Home: its picker opens now.
            wallpaper -> { openCustomise(); panel.push { backgroundGroupPage() }; panel.push { wallpaperPage() } }
            else -> goToTop()
        }
        // A version found while setup was open: offer it now, not at the next visit.
        if (!favouritesAfterSetup) Updates.checkQuietly(this) { offer -> promptUpdate(offer) }
    }

    /** Simple (a plain Home, the essential settings) or Full (every question). Either can change later in Customise. */
    private fun setupHowMuch() = SetupStep(
        eyebrow = getString(R.string.setup_welcome_eyebrow),
        title = getString(R.string.simple_setup_title),
        body = getString(R.string.simple_setup_body),
        choices = listOf(
            SetupChoice(getString(R.string.simple_setup_full), getString(R.string.simple_setup_full_meta), primary = true, selected = !state.settings.simple) {
                if (state.settings.simple) updateSettings { Simple.leave(it) }
                setup.next()
            },
            SetupChoice(getString(R.string.simple_setup_simple), getString(R.string.simple_setup_simple_meta), selected = state.settings.simple) {
                updateSettings { Simple.apply(it) }
                setup.next()
            },
        ),
    )

    private fun setupWelcome() = SetupStep(
        eyebrow = getString(R.string.setup_welcome_eyebrow),
        title = getString(R.string.setup_welcome_title),
        body = getString(R.string.setup_welcome_body),
        choices = listOf(
            SetupChoice(getString(R.string.setup_start), getString(R.string.setup_start_meta), primary = true) { setup.next() },
            SetupChoice(getString(R.string.setup_skip), getString(R.string.setup_skip_meta)) { setup.finish() },
        ),
    )

    private fun setupLook(): SetupStep {
        val current = state.settings.theme
        return SetupStep(
            eyebrow = getString(R.string.setup_look_eyebrow),
            title = getString(R.string.setup_look_title),
            body = getString(R.string.setup_look_body),
            choices = LauncherTheme.entries.map { theme ->
                SetupChoice(themeLabel(theme), themeMeta(theme), selected = theme == current) {
                    updateSettings { withLook(it, theme) }
                    setup.refresh()
                }
            } + SetupChoice(getString(R.string.setup_next), primary = true) { setup.next() },
        )
    }

    /** The Home layout, chosen as the look is: each choice applies at once and shows behind setup. */
    private fun setupLayout(): SetupStep {
        val current = state.settings.homeLayout
        return SetupStep(
            eyebrow = getString(R.string.setup_look_eyebrow),
            title = getString(R.string.setup_layout_title),
            body = getString(R.string.setup_layout_body),
            choices = HomeLayout.entries.map { l ->
                SetupChoice(homeLayoutLabel(l), homeLayoutMeta(l), selected = l == current) {
                    updateSettings { it.copy(homeLayout = l) }
                    setup.refresh()
                }
            } + SetupChoice(getString(R.string.setup_next), primary = true) { setup.next() },
        )
    }

    /**
     * Whether Android's Home role is Core's: what the adb command sets. Google TV's own launcher
     * can still answer the Home button above the role holder, which [isHomeApp] reports.
     */
    private fun holdsHomeRole(): Boolean = AdbCommands.holdsHomeRole(this)

    private fun isHomeApp(): Boolean = try {
        packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName == packageName
    } catch (_: Exception) { false }

    private fun notificationAccess(): Boolean = Bridge.mediaOn(this)

    private fun setupConnect(): SetupStep {
        val on = getString(R.string.setup_status_on)
        val off = getString(R.string.setup_status_off)
        fun status(v: Boolean) = if (v) on else off
        val keysState = Bridge.keys(this)
        val keys = keysState == Bridge.Keys.ON
        // Google TV can keep its own launcher even after Core is chosen as Home; then
        // Core Keys opening Core in its place is what makes Core the Home screen.
        val home = isHomeApp() || (keys && state.settings.homeButton && OnlyHome.otherHome(this, packageName) == null)
        val watch = WatchNext.granted(this)
        val media = notificationAccess()
        val addon = Bridge.addonInstalled(this)
        val needs = getString(R.string.setup_addon_meta)
        val choices = mutableListOf(
            SetupChoice(getString(R.string.setup_home), getString(R.string.setup_home_meta), status(home), home) { openHomeSettings() },
            SetupChoice(getString(R.string.setup_watch), getString(R.string.setup_watch_meta), status(watch), watch) {
                if (!watch) try { requestPermissions(arrayOf(WatchNext.PERMISSION), REQUEST_LISTINGS) } catch (_: Exception) { }
            },
            SetupChoice(getString(R.string.setup_keys), when {
                !addon -> needs
                keysState == Bridge.Keys.STOPPED -> getString(R.string.remote_service_stopped_meta)
                keysState == Bridge.Keys.STALLED -> getString(R.string.remote_service_stalled_meta)
                keysState == Bridge.Keys.RESTRICTED -> getString(R.string.remote_service_restricted_meta)
                else -> getString(R.string.setup_keys_meta)
            }, when (keysState) {
                Bridge.Keys.STOPPED -> getString(R.string.setup_status_stopped)
                Bridge.Keys.STALLED -> getString(R.string.setup_status_stalled)
                Bridge.Keys.RESTRICTED -> getString(R.string.setup_status_blocked)
                else -> status(keys)
            }, keys) {
                if (!addon) startAddon()
                else if (keysState == Bridge.Keys.RESTRICTED) try {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + Bridge.addonPackage(this))))
                } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }
                else try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }
            },
            SetupChoice(getString(R.string.setup_media), if (addon) getString(R.string.setup_media_meta) else needs, status(media), media) {
                if (!addon) startAddon()
                else try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }
            },
        )
        // adb commands with no computer: pair once, Core runs them itself. It switches on
        // the others, so it leads the list until it is done, then drops below them.
        val adbDone = AdbCommands.list(this).all { it.done }
        val adb = SetupChoice(getString(R.string.setup_adb), getString(R.string.setup_adb_meta), status(adbDone), adbDone) { pairNext() }
        if (adbDone) choices += adb else choices.add(0, adb)
        if (Updates.available(this)) {
            val can = Updates.canInstall(this)
            choices += SetupChoice(getString(R.string.setup_updates), getString(R.string.setup_updates_meta), status(can), can) {
                Updates.openInstallPermission(this)
            }
        }
        choices += SetupChoice(getString(R.string.setup_next), getString(R.string.setup_connect_later), primary = true) { setup.next() }
        return SetupStep(
            eyebrow = getString(R.string.setup_connect_eyebrow),
            title = getString(R.string.setup_connect_title),
            body = getString(R.string.setup_connect_body),
            choices = choices,
        )
    }

    private fun setupTour() = SetupStep(
        eyebrow = getString(R.string.setup_tour_eyebrow),
        title = getString(R.string.setup_tour_title),
        body = getString(R.string.setup_tour_body),
        features = listOf(
            R.string.feat_looks to R.string.feat_looks_where,
            R.string.feat_background to R.string.feat_background_where,
            R.string.feat_watch to R.string.feat_watch_where,
            R.string.feat_rows to R.string.feat_rows_where,
            R.string.feat_hold to R.string.feat_hold_where,
            R.string.feat_widgets to R.string.feat_widgets_where,
            R.string.feat_move to R.string.feat_move_where,
            R.string.feat_qs to R.string.feat_qs_where,
            R.string.feat_remote to R.string.feat_remote_where,
            R.string.feat_inputs to R.string.feat_inputs_where,
            R.string.feat_top to R.string.feat_top_where,
            R.string.feat_backup to R.string.feat_backup_where,
            R.string.feat_opening to R.string.feat_opening_where,
            R.string.feat_search to R.string.feat_search_where,
            R.string.feat_app_page to R.string.feat_app_page_where,
            R.string.feat_menu to R.string.feat_menu_where,
            R.string.feat_undo to R.string.feat_undo_where,
            R.string.feat_profiles to R.string.feat_profiles_where,
            R.string.feat_tidy to R.string.feat_tidy_where,
        ).map { (t, w) -> SetupFeature(getString(t), getString(w)) },
        wide = true,
        // With no favourites the first row is only an Add card, so picking them comes first.
        choices = if (state.favourites.isEmpty()) listOf(
            SetupChoice(getString(R.string.setup_pick_favourites), primary = true) { favouritesAfterSetup = true; setup.finish() },
            SetupChoice(getString(R.string.setup_finish)) { setup.finish() },
        ) else listOf(
            SetupChoice(getString(R.string.setup_finish), primary = true) { setup.finish() },
            SetupChoice(getString(R.string.setup_pick_favourites)) { favouritesAfterSetup = true; setup.finish() },
        ),
    )

    // ---------------------------------------------------------------- remote buttons

    private fun autoSwitchLabel(m: AutoSwitch) = getString(when (m) {
        AutoSwitch.OFF -> R.string.value_off
        AutoSwitch.CONSOLES -> R.string.auto_switch_consoles
        AutoSwitch.ANY -> R.string.auto_switch_any
        AutoSwitch.CHOSEN -> R.string.auto_switch_chosen
    })

    private fun updateAutoInput(change: (AutoInputSettings) -> AutoInputSettings) {
        AutoInput.write(this, change(AutoInput.read(this)))
        panel.refresh()
    }

    /** Inputs: switch to a console (or any device) when it turns on, and the Inputs row. */
    private fun inputsPage(): PanelPage {
        val a = AutoInput.read(this)
        val ports = TvInputs.hdmi(this)
        return page(getString(R.string.group_inputs), buildList {
            add(toggle(getString(R.string.setting_input_preview), state.settings.inputPreview, getString(R.string.setting_input_preview_meta), default = HomeSettings().inputPreview) { v -> updateSettings { it.copy(inputPreview = v) } })
            add(cycle(getString(R.string.auto_switch), AutoSwitch.entries, a.mode, ::autoSwitchLabel, getString(R.string.auto_switch_meta)) { v ->
                updateAutoInput { it.copy(mode = v) }
            })
            if (a.mode != AutoSwitch.OFF) {
                add(toggle(getString(R.string.auto_switch_home_only), a.homeOnly, getString(R.string.auto_switch_home_only_meta)) { v ->
                    updateAutoInput { it.copy(homeOnly = v) }
                })
            }
            // One switch per HDMI port: on means that device switches the TV when it comes on.
            ports.forEachIndexed { i, input ->
                val on = AutoInput.wants(a, input)
                add(PanelItem(TvInputs.cecDevice(input) ?: input.label,
                    meta = listOfNotNull(input.label.takeIf { TvInputs.cecDevice(input) != null },
                        getString(if (AutoInput.isConsole(TvInputs.cecDevice(input))) R.string.auto_switch_console_found else R.string.auto_switch_device)).joinToString(" · "),
                    kind = ItemKind.TOGGLE, on = on,
                    section = getString(R.string.auto_switch_devices).takeIf { i == 0 }) {
                    // Changing one device makes the choice explicit: start from what is switching now.
                    updateAutoInput { s ->
                        val current = ports.filter { AutoInput.wants(s, it) }.map { it.id }.toSet()
                        s.copy(mode = AutoSwitch.CHOSEN, chosen = if (on) current - input.id else current + input.id)
                    }
                })
            }
            add(toggle(getString(R.string.rows_inputs_row), state.settings.showInputs, default = HomeSettings().showInputs) { v -> updateSettings { it.copy(showInputs = v) } })
        }, body = getString(R.string.auto_switch_body))
    }

    private fun startupWhenLabel(w: StartupWhen) = getString(when (w) {
        StartupWhen.OFF -> R.string.value_off
        StartupWhen.BOOT -> R.string.startup_boot
        StartupWhen.WAKE -> R.string.startup_wake
        StartupWhen.BOTH -> R.string.startup_both
    })

    private fun startupSummary(): String =
        if (Startup.whenRuns(this) == StartupWhen.OFF) getString(R.string.value_off) else actionLabel(Startup.action(this) ?: KeyAction.CoreHome)

    /** Start-up: what opens when the TV turns on or wakes. */
    private fun startupPage(): PanelPage {
        val runs = Startup.whenRuns(this)
        return page(getString(R.string.group_startup), buildList {
            add(cycle(getString(R.string.startup_when), StartupWhen.entries, runs, ::startupWhenLabel, getString(R.string.startup_when_meta)) { v ->
                Startup.set(this@LauncherActivity, runs = v); panel.refresh()
            })
            if (runs != StartupWhen.OFF) {
                add(PanelItem(getString(R.string.startup_open), value = actionLabel(Startup.action(this@LauncherActivity) ?: KeyAction.CoreHome),
                    kind = ItemKind.NAV) { panel.push { startupActionPage() } })
            }
        }, body = getString(R.string.startup_body))
    }

    private fun startupActionPage(): PanelPage {
        val current = Startup.action(this) ?: KeyAction.CoreHome
        fun choose(action: KeyAction) { Startup.set(this, action = action); panel.back() }
        val items = buildList {
            listOf(KeyAction.CoreHome, KeyAction.QuickSettings).forEach { a -> add(PanelItem(actionLabel(a), selected = current == a) { choose(a) }) }
            TvInputs.hdmi(this@LauncherActivity).forEachIndexed { i, input ->
                val a = KeyAction.Input(input.id)
                add(PanelItem(TvInputs.cecDevice(input) ?: input.label, meta = input.label, selected = current == a,
                    section = getString(R.string.row_inputs).takeIf { i == 0 }) { choose(a) })
            }
            apps.sortedBy { it.label.lowercase(Locale.getDefault()) }.forEachIndexed { i, app ->
                val a = KeyAction.OpenApp(app.packageName)
                add(PanelItem(app.label, art = app.art, selected = current == a,
                    section = getString(R.string.row_all_apps).takeIf { i == 0 }) { choose(a) })
            }
        }
        return page(getString(R.string.startup_open), items)
    }

    private fun remotePage(): PanelPage {
        val s = state.settings
        val items = buildList {
            val keys = Bridge.keys(this@LauncherActivity)
            fun openAccessibility() = try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }
            when (keys) {
                Bridge.Keys.MISSING -> add(PanelItem(getString(R.string.addon_install), meta = getString(R.string.addon_install_meta)) { startAddon() })
                Bridge.Keys.OFF -> add(PanelItem(getString(R.string.remote_service_off), meta = getString(R.string.remote_service_off_meta)) { openAccessibility() })
                Bridge.Keys.RESTRICTED -> add(PanelItem(getString(R.string.remote_service_restricted), meta = getString(R.string.remote_service_restricted_meta)) {
                    try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + Bridge.addonPackage(this@LauncherActivity)))) } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }
                })
                Bridge.Keys.STOPPED -> add(PanelItem(getString(R.string.remote_service_stopped), meta = getString(R.string.remote_service_stopped_meta)) { openAccessibility() })
                Bridge.Keys.PARKED -> add(PanelItem(getString(R.string.keys_parked_title), meta = getString(R.string.keys_parked_meta)) { openAccessibility() })
                Bridge.Keys.STALLED -> add(PanelItem(getString(R.string.remote_service_stalled), meta = getString(R.string.remote_service_stalled_meta)) {
                    if (Bridge.canWriteSecure(this@LauncherActivity) && Bridge.keepKeysOn(this@LauncherActivity)) {
                        toast(getString(R.string.hold_fixing))
                        HomeHold.checkAsync(this@LauncherActivity, "remote", poke = ::pokeKeys) { runOnUiThread { if (panel.isOpen) panel.refresh() } }
                    } else openAccessibility()
                })
                Bridge.Keys.ON -> {}
            }
            if (keys != Bridge.Keys.MISSING) {
                add(toggle(getString(R.string.keys_auto_park), KeysPark.auto(this@LauncherActivity), getString(R.string.keys_auto_park_meta)) { v ->
                    KeysPark.setAuto(this@LauncherActivity, v)
                    if (!v && KeysPark.parked(this@LauncherActivity)) KeysPark.unpark(this@LauncherActivity)
                    panel.refresh()
                })
                if (Bridge.canWriteSecure(this@LauncherActivity)) {
                    add(toggle(getString(R.string.keep_keys_on), Bridge.keepKeysOn(this@LauncherActivity), getString(R.string.keep_keys_on_meta)) { v ->
                        Bridge.setKeepKeysOn(this@LauncherActivity, v); panel.refresh()
                    })
                } else {
                    add(PanelItem(getString(R.string.keep_keys_on), meta = getString(R.string.keep_keys_grant_meta, packageName),
                        value = getString(R.string.keep_keys_needs)) {})
                }
            }
            val other = OnlyHome.otherHome(this@LauncherActivity, packageName)
            val homeMeta = other?.let { getString(R.string.setting_home_button_other, try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(it, 0)).toString() } catch (_: Exception) { appLabel(it) }) } ?: getString(R.string.setting_home_button_meta)
            add(toggle(getString(R.string.setting_home_button), s.homeButton, homeMeta, default = HomeSettings().homeButton) { v -> updateSettings { it.copy(homeButton = v) } })
            for (code in KeyRemap.keys(this@LauncherActivity)) {
                val inApps = KeyRemap.apps(this@LauncherActivity, code).size
                val summary = (listOf(pressSummary(code, null)) +
                    listOfNotNull(inApps.takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.remote_in_apps, it, it) }))
                    .filter { it.isNotEmpty() }.joinToString(" \u00B7 ")
                add(PanelItem(KeyRemap.keyName(code), meta = summary, kind = ItemKind.NAV) { panel.push { buttonPage(code) } })
            }
            add(PanelItem(getString(R.string.remote_add), meta = getString(R.string.remote_add_meta), kind = ItemKind.NAV) { panel.push { learnPage() } })
        }
        return page(getString(R.string.group_remote), items, body = getString(R.string.remote_body))
    }

    /** Waits for the next remote button. D-pad and OK still move; Back cancels. */
    private fun learnPage(): PanelPage {
        KeyRemap.learner = { event -> runOnUiThread { learned(event.keyCode) } }
        // With the add-on's key service on, it sees the press first and sends it back over the bridge.
        Bridge.setLearning(this, true)
        return page(getString(R.string.remote_learn_title), listOf(
            PanelItem(getString(R.string.remote_learn_cancel)) { panel.back() },
        ), body = getString(R.string.remote_learn_body))
    }

    /** The panel stops waiting for a button, here and in the add-on's key service. */
    private fun stopLearning() {
        if (KeyRemap.learner != null) Bridge.setLearning(this, false)
        KeyRemap.learner = null
    }

    private fun learned(keyCode: Int) {
        if (KeyRemap.learner == null) return
        stopLearning()
        if (!panel.isOpen) return
        panel.back()
        panel.push { buttonPage(keyCode) }
    }

    /** "Press: Netflix · Hold: Quick settings" for the mappings of [keyCode] in exactly [app]'s scope. */
    private fun pressSummary(keyCode: Int, app: String?): String = listOfNotNull(
        KeyRemap.find(this, keyCode, Press.SHORT, app, exact = true)?.let { getString(R.string.remote_summary_press, actionLabel(it)) },
        KeyRemap.find(this, keyCode, Press.DOUBLE, app, exact = true)?.let { getString(R.string.remote_summary_double, actionLabel(it)) },
        KeyRemap.find(this, keyCode, Press.LONG, app, exact = true)?.let { getString(R.string.remote_summary_hold, actionLabel(it)) },
    ).joinToString(" \u00B7 ")

    private fun appLabel(pkg: String) = apps.firstOrNull { it.packageName == pkg }?.label ?: pkg

    /**
     * One button: its press, double press and hold everywhere, or with [app] only while that app
     * is in front (where an app's own mapping wins and an unset press falls back to everywhere).
     */
    private fun buttonPage(keyCode: Int, app: String? = null): PanelPage {
        fun get(p: Press) = KeyRemap.find(this, keyCode, p, app, exact = true)
        val short = get(Press.SHORT)
        val long = get(Press.LONG)
        val double = get(Press.DOUBLE)
        // Back, Home and the gear keep their normal short press while a hold is set; other buttons cannot be replayed.
        val keepsNormal = keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_HOME ||
            keyCode == KeyEvent.KEYCODE_SETTINGS || keyCode == KeyEvent.KEYCODE_BUTTON_6
        val fallback = if (app == null) null else getString(R.string.remote_action_everywhere)
        fun value(a: KeyAction?) = if (a == null && fallback != null) fallback else actionLabel(a)
        val items = buildList {
            add(PanelItem(getString(R.string.remote_press), value = value(short),
                meta = if (app == null && short == null && (long != null || double != null) && !keepsNormal) getString(R.string.remote_press_lost) else null) {
                panel.push { actionPage(keyCode, Press.SHORT, app) }
            })
            add(PanelItem(getString(R.string.remote_double), value = value(double), meta = getString(R.string.remote_double_meta)) {
                panel.push { actionPage(keyCode, Press.DOUBLE, app) }
            })
            add(PanelItem(getString(R.string.remote_hold), value = value(long), meta = getString(R.string.remote_hold_meta)) {
                panel.push { actionPage(keyCode, Press.LONG, app) }
            })
            if (app == null) {
                val section = getString(R.string.remote_section_apps)
                KeyRemap.apps(this@LauncherActivity, keyCode).sortedBy { appLabel(it).lowercase(Locale.getDefault()) }.forEachIndexed { i, pkg ->
                    add(PanelItem(appLabel(pkg), meta = pressSummary(keyCode, pkg), kind = ItemKind.NAV,
                        art = apps.firstOrNull { it.packageName == pkg }?.art, section = if (i == 0) section else null) {
                        panel.push { buttonPage(keyCode, pkg) }
                    })
                }
                add(PanelItem(getString(R.string.remote_add_app), meta = getString(R.string.remote_add_app_meta), kind = ItemKind.NAV,
                    section = if (KeyRemap.apps(this@LauncherActivity, keyCode).isEmpty()) section else null) {
                    panel.push { remoteAppPickPage(keyCode) }
                })
            }
            add(PanelItem(getString(if (app == null) R.string.remote_reset_button else R.string.remote_reset_app)) {
                if (app == null) KeyRemap.apps(this@LauncherActivity, keyCode).forEach { KeyRemap.reset(this@LauncherActivity, keyCode, it) }
                KeyRemap.reset(this@LauncherActivity, keyCode, app)
                panel.back()
            })
        }
        return if (app == null) page(KeyRemap.keyName(keyCode), items, body = getString(R.string.remote_button_body))
        else PanelPage(eyebrow = KeyRemap.keyName(keyCode).uppercase(Locale.getDefault()), title = getString(R.string.remote_in_app, appLabel(app)),
            items = items, body = getString(R.string.remote_app_body, appLabel(app)))
    }

    /** Picks the app whose own mappings [keyCode] gets. */
    private fun remoteAppPickPage(keyCode: Int): PanelPage {
        val have = KeyRemap.apps(this, keyCode).toSet()
        val items = apps.filterNot { it.packageName in have || it.packageName == packageName }
            .sortedBy { it.label.lowercase(Locale.getDefault()) }
            .map { app -> PanelItem(app.label, art = app.art) { panel.back(); panel.push { buttonPage(keyCode, app.packageName) } } }
        return PanelPage(eyebrow = KeyRemap.keyName(keyCode).uppercase(Locale.getDefault()), title = getString(R.string.remote_add_app), items = items)
    }

    private fun actionPage(keyCode: Int, press: Press, app: String? = null): PanelPage {
        val current = KeyRemap.find(this, keyCode, press, app, exact = true)
        fun choose(action: KeyAction?) {
            KeyRemap.set(this, keyCode, press, action, app)
            panel.back()
        }
        val items = buildList {
            add(PanelItem(getString(if (app == null) R.string.remote_action_normal else R.string.remote_action_everywhere), selected = current == null) { choose(null) })
            KeyAction.SIMPLE.filter { it != KeyAction.RecentApps || KeyRemap.systemRecents(this@LauncherActivity) || current == it }.forEach { action -> add(PanelItem(actionLabel(action), selected = current == action) { choose(action) }) }
            TvInputs.hdmi(this@LauncherActivity).forEach { input ->
                val action = KeyAction.Input(input.id)
                add(PanelItem(TvInputs.cecDevice(input) ?: input.label, meta = input.label, selected = current == action) { choose(action) })
            }
            apps.sortedBy { it.label.lowercase(Locale.getDefault()) }.forEach { a ->
                val action = KeyAction.OpenApp(a.packageName)
                add(PanelItem(a.label, art = a.art, selected = current == action) { choose(action) })
            }
        }
        val title = getString(when (press) { Press.SHORT -> R.string.remote_press; Press.LONG -> R.string.remote_hold; Press.DOUBLE -> R.string.remote_double })
        val eyebrow = KeyRemap.keyName(keyCode) + (app?.let { " \u00B7 " + appLabel(it) } ?: "")
        return PanelPage(eyebrow = eyebrow.uppercase(Locale.getDefault()), title = title, items = items)
    }

    private fun actionLabel(action: KeyAction?): String = when (action) {
        null -> getString(R.string.remote_action_normal)
        KeyAction.Nothing -> getString(R.string.remote_action_nothing)
        KeyAction.CoreHome -> getString(R.string.remote_action_home)
        KeyAction.QuickSettings -> getString(R.string.qs_title)
        KeyAction.Customise -> getString(R.string.customise_title)
        KeyAction.AppSwitcher -> getString(R.string.switcher_title)
        KeyAction.LiveGuide -> getString(R.string.live_title)
        KeyAction.Back -> getString(R.string.remote_action_back)
        KeyAction.RecentApps -> getString(R.string.remote_action_recents)
        KeyAction.Notifications -> getString(R.string.remote_action_notifications)
        KeyAction.PlayPause -> getString(R.string.remote_action_playpause)
        KeyAction.Mute -> getString(R.string.remote_action_mute)
        is KeyAction.OpenApp -> apps.firstOrNull { it.packageName == action.packageName }?.label ?: action.packageName
        is KeyAction.Input -> TvInputs.hdmi(this).firstOrNull { it.id == action.id }?.let { it.device ?: it.label } ?: getString(R.string.row_inputs)
        else -> ""
    }


    // ---------------------------------------------------------------- Live TV

    private val liveChanged: () -> Unit = {
        if (!isDestroyed) {
            if (panel.isOpen && panel.topTitle() == getString(R.string.live_title)) panel.refresh()
            // Under the guide every short guide that lands would rebuild Home unseen; it reloads once when the guide closes.
            if (!liveGuide.isOpen) loadChannels()
        }
    }

    // ---------------------------------------------------------------- Scores

    /** New scores: the rows when Scores says they are due (it limits them to one rebuild every 2 minutes); the widget reads them each second. */
    private val scoresChanged: (Boolean) -> Unit = { rows ->
        if (!isDestroyed) {
            if (panel.isOpen && panel.topTitle() == getString(R.string.scores_title)) panel.refresh()
            if (rows && !liveGuide.isOpen) loadChannels()
            // A layout's Scores cell takes new scores in place (its key leaves scores out, so no rebuild).
            if (homeStage != null && loaded) renderStage()
        }
    }

    private fun scoresStatusLabel(): String =
        if (!Scores.enabled(this)) getString(R.string.value_off)
        else resources.getQuantityString(R.plurals.scores_leagues, Scores.leagues(this).size, Scores.leagues(this).size)

    /**
     * OK on a game: its channel in Live TV when the provider has one of the game's networks;
     * else Core Line, which has the full board; else where it is on.
     */
    private fun openGame(game: Scores.Game) {
        val lineup = LiveTv.cachedLineup()
        val channel = lineup?.let { Scores.liveChannel(game, it.channels) }
        if (channel != null && lineup != null && LiveTv.isLocked(this, lineup, channel)) {
            // A locked group's channel opens only with the PIN; without one it stays hidden, as in the guide.
            if (AppLock.hasPin(this)) { askPin(message = getString(R.string.live_locked_pin)) { if (!LiveTv.play(this, channel)) toast(getString(R.string.live_no_player)) }; return }
        } else if (channel != null && LiveTv.play(this, channel)) return
        // No channel to play: the sports app the viewer chose (Stadium Sync by default), else the other one.
        val sports = Scores.openerPackage(Scores.opener(this), apps.map { it.packageName }.toSet())
        val app = sports?.let { pkg -> apps.firstOrNull { it.packageName == pkg } }
        if (app != null) {
            // The app's own card for this game when its home feed has one (a finished game's replay, say), else the app.
            // Its own thread: a provider query, never queued behind the app scan.
            Thread({
                val card = try { Scores.feedCardFor(game, AppFeeds.cards(applicationContext, app.packageName)) } catch (_: Exception) { null }
                runOnUiThread { if (!isDestroyed) { if (card != null) openWatch(card.item) else tapCard(app) } }
            }, "core-score-open").start()
            return
        }
        toast(if (game.networks.isNotEmpty()) getString(R.string.scores_on, game.networks.take(2).joinToString(", ")) else getString(R.string.scores_no_channel))
    }

    private fun scoresPage(): PanelPage {
        val on = Scores.enabled(this)
        val s = state.settings
        val items = mutableListOf(
            toggle(getString(R.string.scores_show), on, meta = getString(R.string.scores_show_meta)) { v ->
                Scores.setEnabled(this, v)
                if (v) Scores.refresh(this)
                panel.refresh()
            },
        )
        if (on) {
            items += PanelItem(getString(R.string.scores_leagues_title), value = scoresStatusLabel(), meta = getString(R.string.scores_leagues_meta), kind = ItemKind.NAV) { panel.push { scoresLeaguesPage() } }
            items += toggle(getString(R.string.scores_rows), Scores.rowsOn(this), meta = getString(R.string.scores_rows_meta, Scores.MAX_ROWS)) { v -> Scores.setRowsOn(this, v); panel.refresh() }
            items += cycle(getString(R.string.scores_opener), Scores.Opener.entries, Scores.opener(this), ::scoresOpenerLabel,
                meta = getString(R.string.scores_opener_meta), default = Scores.Opener.STADIUM) { v -> Scores.setOpener(this, v); panel.refresh() }
            // Score cards open Stadium Sync by default: say how to get it when it is not on this TV.
            if (apps.none { it.packageName == Scores.Opener.STADIUM.packageName }) {
                val hasDownloader = apps.any { it.packageName == SmartSearch.DOWNLOADER }
                items += PanelItem(getString(R.string.scores_get_stadium),
                    meta = getString(if (hasDownloader) R.string.scores_get_stadium_meta else R.string.scores_get_stadium_meta_store, Scores.STADIUM_DOWNLOADER)) {
                    openDownloader(Scores.STADIUM_DOWNLOADER)
                }
            }
            items += toggle(getString(R.string.scores_widget), s.showWidgets && WidgetKind.SCORES in s.widgets, meta = getString(R.string.scores_widget_meta)) { v ->
                updateSettings { st -> st.copy(showWidgets = st.showWidgets || v, widgets = if (v) (st.widgets + WidgetKind.SCORES).distinct() else st.widgets - WidgetKind.SCORES) }
                panel.refresh()
            }
        }
        return page(getString(R.string.scores_title), items, body = getString(R.string.scores_body))
    }

    /**
     * Downloader opens on its own code box; Core names the code and fetches nothing. Without Downloader,
     * its Google Play page opens instead (a TV with no Play Store says Downloader is missing).
     */
    private fun openDownloader(code: String) {
        val launch = packageManager.getLeanbackLaunchIntentForPackage(SmartSearch.DOWNLOADER)
            ?: packageManager.getLaunchIntentForPackage(SmartSearch.DOWNLOADER)
        if (launch != null) {
            startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            returningFromApp = true
            toast(getString(R.string.search_downloader_type, code))
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${SmartSearch.DOWNLOADER}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            returningFromApp = true
            toast(getString(R.string.downloader_from_play, code))
        } catch (_: android.content.ActivityNotFoundException) {
            toast(getString(R.string.search_downloader_missing))
        }
    }

    private fun scoresOpenerLabel(opener: Scores.Opener) = getString(when (opener) {
        Scores.Opener.STADIUM -> R.string.scores_opener_stadium
        Scores.Opener.LINE -> R.string.scores_opener_line
    })

    /** What holding OK on the Scores widget or a score row offers: its leagues, its rows, and the rest of Scores. */
    private fun scoresItems(): List<PanelItem> = listOf(
        PanelItem(getString(R.string.scores_leagues_title), value = scoresStatusLabel(), meta = getString(R.string.scores_leagues_meta), kind = ItemKind.NAV) { panel.push { scoresLeaguesPage() } },
        toggle(getString(R.string.scores_rows), Scores.rowsOn(this), meta = getString(R.string.scores_rows_meta, Scores.MAX_ROWS)) { v -> Scores.setRowsOn(this, v); panel.refresh() },
        PanelItem(getString(R.string.scores_all_settings), meta = getString(R.string.scores_menu_meta), kind = ItemKind.NAV) { panel.push { scoresPage() } },
    )

    private fun scoresLeaguesPage(): PanelPage {
        val chosen = Scores.leagues(this)
        return page(getString(R.string.scores_leagues_title), Scores.LEAGUES.map { league ->
            toggle(league.label, league.id in chosen) { v ->
                val now = Scores.leagues(this)
                Scores.setLeagues(this, if (v) now + league.id else now - league.id)
                panel.refresh()
            }
        })
    }

    private fun openLiveSettings() {
        openPanel { customisePage() }
        panel.push { livePage() }
    }

    private fun liveStatusLabel(): String {
        val src = LiveTv.source(this)
        if (!src.configured) return getString(R.string.live_not_set)
        return when (val st = LiveTv.status) {
            is LiveTv.Status.Loading -> getString(R.string.live_loading)
            is LiveTv.Status.Failed -> getString(R.string.live_failed_value)
            is LiveTv.Status.Ready -> resources.getQuantityString(R.plurals.live_channels, st.channels, st.channels)
            else -> getString(if (src.kind == LiveTv.Kind.XTREAM) R.string.live_kind_xtream else R.string.live_kind_m3u)
        }
    }

    private fun livePage(): PanelPage {
        val src = LiveTv.source(this)
        val st = LiveTv.status
        val items = mutableListOf<PanelItem>()
        if (src.configured) {
            items += PanelItem(getString(R.string.live_open), meta = when (st) {
                is LiveTv.Status.Ready -> getString(R.string.live_count, st.channels, st.categories)
                is LiveTv.Status.Failed -> st.why
                is LiveTv.Status.Loading -> getString(R.string.live_loading)
                else -> getString(R.string.live_open_meta)
            }, kind = ItemKind.NAV) { panel.close(); openLiveGuide() }
        }
        val section = getString(R.string.live_section_provider)
        items += PanelItem(getString(R.string.live_kind), value = getString(if (src.kind == LiveTv.Kind.XTREAM) R.string.live_kind_xtream else R.string.live_kind_m3u),
            meta = getString(R.string.live_kind_meta), kind = ItemKind.NAV, section = section) { panel.push { liveKindPage() } }
        if (src.kind == LiveTv.Kind.XTREAM) {
            items += PanelItem(getString(R.string.live_server), value = src.server.ifBlank { getString(R.string.live_not_set) }, meta = getString(R.string.live_server_meta)) {
                askLiveText(R.string.live_server, R.string.live_server_meta, src.server, secret = false) { LiveTv.saveSource(this, src.copy(server = it)); liveSaved() }
            }
            items += PanelItem(getString(R.string.live_user), value = src.user.ifBlank { getString(R.string.live_not_set) }) {
                askLiveText(R.string.live_user, null, src.user, secret = false) { LiveTv.saveSource(this, src.copy(user = it)); liveSaved() }
            }
            items += PanelItem(getString(R.string.live_pass), value = if (src.pass.isBlank()) getString(R.string.live_not_set) else "•".repeat(8)) {
                askLiveText(R.string.live_pass, null, "", secret = true) { LiveTv.saveSource(this, src.copy(pass = it)); liveSaved() }
            }
        } else {
            items += PanelItem(getString(R.string.live_playlist), value = src.playlist.ifBlank { getString(R.string.live_not_set) }.take(48), meta = getString(R.string.live_playlist_meta)) {
                askLiveText(R.string.live_playlist, R.string.live_playlist_meta, src.playlist, secret = false) { LiveTv.saveSource(this, src.copy(playlist = it)); liveSaved() }
            }
            items += PanelItem(getString(R.string.live_guide_link), value = src.guide.ifBlank { getString(R.string.live_guide_auto) }.take(48), meta = getString(R.string.live_guide_link_meta)) {
                askLiveText(R.string.live_guide_link, R.string.live_guide_link_meta, src.guide, secret = false) { LiveTv.saveSource(this, src.copy(guide = it)); liveSaved() }
            }
        }
        if (src.configured) {
            items += PanelItem(getString(R.string.live_refresh), meta = getString(R.string.live_refresh_meta)) {
                LiveTv.refresh(this, force = true); toast(getString(R.string.live_loading)); panel.refresh()
            }
            val players = LiveTv.players(this)
            val chosen = LiveTv.player(this)
            items += PanelItem(getString(R.string.live_player), value = players.firstOrNull { it.first == chosen }?.second ?: getString(R.string.live_player_ask),
                meta = getString(R.string.live_player_meta), kind = ItemKind.NAV, section = getString(R.string.live_section_watch)) { panel.push { livePlayerPage() } }
            // Through launchApp, so a PIN on Janky still holds.
            apps.firstOrNull { it.packageName == LiveTv.JANKY }?.let { janky ->
                items += PanelItem(getString(R.string.live_janky), meta = getString(R.string.live_janky_meta)) { panel.close(); launchApp(janky) }
            }
            val rows = LiveTv.homeRows(this)
            items += PanelItem(getString(R.string.live_home_rows), value = resources.getQuantityString(R.plurals.rows_count, rows.size, rows.size),
                meta = getString(R.string.live_home_rows_meta), kind = ItemKind.NAV) { panel.push { liveRowsPage() } }
            val lockedCount = LiveTv.cachedLineup()?.let { LiveTv.lockedGroups(this, it).size } ?: 0
            // Behind the PIN when there is one: a child must not be able to open the groups from here.
            items += PanelItem(getString(R.string.live_locks), value = resources.getQuantityString(R.plurals.live_locked_count, lockedCount, lockedCount),
                meta = getString(R.string.live_locks_meta), kind = ItemKind.NAV, section = getString(R.string.live_section_family)) { withPin { panel.push { liveLocksPage() } } }
            items += PanelItem(getString(R.string.live_remove), meta = getString(R.string.live_remove_meta), section = getString(R.string.live_section_remove)) {
                showCut(android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(R.string.live_remove)
                    .setMessage(R.string.live_remove_confirm)
                    .setPositiveButton(R.string.live_remove) { _, _ -> LiveTv.remove(this); panel.refresh(); toast(getString(R.string.live_removed)) }
                    .setNegativeButton(android.R.string.cancel, null)
                    .create())
            }
        }
        return page(getString(R.string.live_title), items, body = getString(R.string.live_body))
    }

    private fun liveSaved() {
        if (LiveTv.source(this).configured) LiveTv.refresh(this, force = true)
        panel.refresh()
    }

    private fun liveKindPage(): PanelPage {
        val src = LiveTv.source(this)
        return page(getString(R.string.live_kind), LiveTv.Kind.entries.map { k ->
            PanelItem(getString(if (k == LiveTv.Kind.XTREAM) R.string.live_kind_xtream else R.string.live_kind_m3u),
                meta = getString(if (k == LiveTv.Kind.XTREAM) R.string.live_kind_xtream_meta else R.string.live_kind_m3u_meta), selected = k == src.kind) {
                if (k != src.kind) LiveTv.saveSource(this, LiveTv.Source(kind = k))
                panel.back()
            }
        })
    }

    private fun livePlayerPage(): PanelPage {
        val chosen = LiveTv.player(this)
        val items = listOf(PanelItem(getString(R.string.live_player_ask), meta = getString(R.string.live_player_ask_meta), selected = chosen.isEmpty()) { LiveTv.setPlayer(this, ""); panel.back() }) +
            LiveTv.players(this).map { (pkg, label) -> PanelItem(label, selected = pkg == chosen) { LiveTv.setPlayer(this, pkg); panel.back() } }
        return page(getString(R.string.live_player), items, body = getString(R.string.live_player_body))
    }

    private fun liveRowsPage(): PanelPage {
        val rows = LiveTv.homeRows(this)
        val lu = LiveTv.cachedLineup()
        val options = listOf(LiveTv.FAVOURITES to getString(R.string.live_favourites), LiveTv.RECENT to getString(R.string.live_recent)) +
            lu?.categories?.map { it.id to it.name }.orEmpty()
        val items = options.map { (id, name) ->
            toggle(name, id in rows, meta = lu?.let { l -> if (id.startsWith("\u0000")) null else resources.getQuantityString(R.plurals.live_channels, l.count(id), l.count(id)) }) { on ->
                val next = if (on) rows + id else rows - id
                if (on && rows.size >= LiveTv.MAX_HOME_ROWS) { toast(getString(R.string.live_home_rows_full, LiveTv.MAX_HOME_ROWS)); return@toggle }
                LiveTv.setHomeRows(this, next)
                panel.refresh()
            }
        }
        return page(getString(R.string.live_home_rows), items, body = getString(R.string.live_home_rows_body, LiveTv.MAX_HOME_ROWS))
    }

    /** Customise › Live TV › Locked groups: the adult rule, then every group. */
    private fun liveLocksPage(): PanelPage {
        val lu = LiveTv.cachedLineup()
        val items = mutableListOf(toggle(getString(R.string.live_lock_adult), LiveTv.lockAdult(this), getString(R.string.live_lock_adult_meta)) { v ->
            LiveTv.setLockAdult(this, v); panel.refresh()
        })
        lu?.categories?.forEachIndexed { i, c ->
            items += toggle(c.name, LiveTv.groupLocked(this, c), meta = if (LiveTv.looksAdult(c.name)) getString(R.string.live_lock_adult_match) else null) { v ->
                LiveTv.setGroupLocked(this, c, v); panel.refresh()
            }.let { if (i == 0) it.copy(section = getString(R.string.live_locks_groups)) else it }
        }
        return page(getString(R.string.live_locks), items, body = getString(R.string.live_locks_body))
    }

    /** Starts the channel a reminder named; a locked group's channel asks for the PIN first. */
    private fun playLive(id: String) {
        Thread {
            val lu = LiveTv.lineup(applicationContext)
            val ch = lu?.channel(id)
            val isLocked = ch != null && lu != null && LiveTv.isLocked(applicationContext, lu, ch)
            runOnUiThread {
                fun go() { if (ch == null) toast(getString(R.string.live_gone)) else if (!LiveTv.play(this, ch)) toast(getString(R.string.live_no_player)) }
                if (isLocked && AppLock.hasPin(this)) askPin(message = getString(R.string.live_locked_pin)) { go() } else go()
            }
        }.start()
    }

    /** A reminder while Home is in front: Watch starts the channel. */
    private fun showReminder(r: LiveReminders.Reminder) {
        showCut(android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.live_reminder_title)
            .setMessage(getString(R.string.live_reminder_now, r.title, r.channelName))
            .setPositiveButton(R.string.live_reminder_watch) { _, _ -> playLive(r.channelId) }
            .setNegativeButton(R.string.live_reminder_later, null)
            .create())
    }

    /** One line of text for Live TV's settings; [secret] hides it as it is typed and never shows the saved one. */
    private fun askLiveText(title: Int, message: Int?, initial: String, secret: Boolean, plain: Boolean = false, done: (String) -> Unit) {
        val field = android.widget.EditText(this).apply {
            setText(initial)
            setSelection(text.length)
            isSingleLine = true
            inputType = when {
                secret -> android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                plain -> android.text.InputType.TYPE_CLASS_TEXT
                else -> android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        }
        val box = FrameLayout(this).apply { setPadding(dp(24), dp(8), dp(24), 0); addView(field) }
        val builder = android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title)
            .setView(box)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
        message?.let { builder.setMessage(it) }
        val dialog = builder.create()
        fun keep() { recorded(getString(title)) { done(field.text.toString().trim()) }; dialog.dismiss() }
        field.setOnEditorActionListener { _, _, event -> if ((event == null || event.action == KeyEvent.ACTION_DOWN) && dialog.isShowing) keep(); true }
        dialog.setOnShowListener { dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener { keep() } }
        showCut(dialog)
        field.requestFocus()
    }

    // ---------------------------------------------------------------- 0.4.1: search, card extras, tune, glance

    private fun openCoreSearch() {
        if (panel.isOpen) panel.close()
        lastCard = null
        // Nothing behind the sheet can take focus: OK must never open a card the user cannot see.
        shelves.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        topBar.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        searchSheet.open()
    }

    /** Live TV's guide over Home; with no provider yet, its settings instead. */
    internal fun openLiveGuide() {
        if (!LiveTv.source(this).configured) { openLiveSettings(); return }
        // Already open (the Live TV button pressed again): nothing to do, and Home stays as hidden as it is.
        if (liveGuide.isOpen) return
        if (panel.isOpen) panel.close()
        if (quick.isOpen) quick.close()
        shelves.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        topBar.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        liveGuide.open()
        // Home underneath is covered: stop drawing it, so the guide is all the GPU draws.
        liveGuide.postDelayed({
            if (!liveGuide.isOpen) return@postDelayed
            val root = liveGuide.parent as? ViewGroup ?: return@postDelayed
            // Added to, never replaced: what an earlier pass hid must still come back on close.
            hiddenUnderGuide = hiddenUnderGuide + (0 until root.indexOfChild(liveGuide)).map { root.getChildAt(it) }
                .filter { it.visibility == View.VISIBLE }
                .onEach { it.visibility = View.INVISIBLE }
        }, 180)
    }

    private var hiddenUnderGuide: List<View> = emptyList()

    private fun searchSource(): Pair<List<SmartSearch.AppEntry>, List<SmartSearch.InputEntry>> {
        val shown = apps.filterNot { it.packageName in state.hidden }.map { SmartSearch.AppEntry(it.packageName, it.label) }
        val inputs = try { TvInputs.hdmi(this).map { SmartSearch.InputEntry(it.id, it.label, it.device) } } catch (_: RuntimeException) { emptyList() }
        return shown to inputs
    }

    /** Customise's rows as read since the last change; null once a setting changes or Customise closes. */
    private var settingIndex: List<SmartSearch.SettingRow>? = null
    /** The last complete read, kept while a fresh one is under way: names rarely change between reads. */
    private var lastSettingIndex: List<SmartSearch.SettingRow> = emptyList()
    private var settingCrawl: SidePanel.Crawl? = null
    /** The read in [settingIndex] stopped at a page that failed: it serves this search, and the next one reads again. */
    private var settingIndexPartial = false

    /**
     * Every row of Customise for search, read from the pages themselves so it never goes stale.
     * Never waits: the main thread blocked for 904 ms reading 390 rows at once on core_xgimi.
     */
    private fun settingRows(): List<SmartSearch.SettingRow> = settingIndex ?: lastSettingIndex

    /** Reads Customise a slice per frame, unless a read is fresh or already under way. */
    private fun warmSettingRows() {
        if (settingIndex != null || settingCrawl != null) return
        val started = android.os.SystemClock.uptimeMillis()
        val self = getString(R.string.customise_search)
        settingCrawl = panel.crawlInSlices({ customisePage() }) { found, complete ->
            settingCrawl = null
            android.util.Log.i("CoreSearch", "read ${found.size} Customise rows in ${android.os.SystemClock.uptimeMillis() - started} ms, in slices" +
                if (complete) "" else ", stopped at a page that failed")
            val rows = found.filter { it.title != self }.map { SmartSearch.SettingRow(it.title, it.meta, it.trail, it.path.toList(), it.names.toList()) }
            settingIndex = rows
            settingIndexPartial = !complete
            if (complete) lastSettingIndex = rows
            searchSheet.settingsReady()
        }
    }

    private fun dropSettingIndex() {
        settingIndex = null
        settingIndexPartial = false
        settingCrawl?.cancel()
        settingCrawl = null
    }

    /** Opens Customise at a row found by search, and puts focus on it. */
    private fun openSettingAt(t: SmartSearch.Target.CoreSetting) {
        if (AppLock.customiseLocked(this) && !AppLock.unlocked) {
            askPin(getString(R.string.customise_title)) { AppLock.unlocked = true; openSettingAt(t) }
            return
        }
        // Search reads every page, so its route starts from the full list, not Simple's essentials.
        showAllCustomise = true
        openCustomise()
        panel.follow(t.path.toIntArray(), t.names.toTypedArray(), navOnly = true)
    }

    private fun runSearchResult(r: SmartSearch.Result) {
        when (val t = r.target) {
            is SmartSearch.Target.App -> apps.firstOrNull { it.packageName == t.packageName }?.let { launchApp(it) }
            is SmartSearch.Target.Input -> TvInputs.hdmi(this).firstOrNull { it.id == t.id }?.let { switchInput(it) }
            is SmartSearch.Target.SystemPage -> try {
                startActivity(Intent(t.action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                returningFromApp = true
            } catch (_: ActivityNotFoundException) {
                toast(getString(R.string.search_page_missing, r.title))
            } catch (_: SecurityException) {
                toast(getString(R.string.search_page_missing, r.title))
            }
            is SmartSearch.Target.CorePage -> when (t.page) {
                SmartSearch.CorePageId.CUSTOMISE -> openCustomise()
                SmartSearch.CorePageId.QUICK_SETTINGS -> openQuickSettings()
                SmartSearch.CorePageId.COLOURS -> openPanel { coloursPage() }
                SmartSearch.CorePageId.LAYOUT -> openPanel { rowsPage() }
                SmartSearch.CorePageId.BACKGROUND -> openPanel { backgroundGroupPage() }
                SmartSearch.CorePageId.REMOTE -> openPanel { remotePage() }
                SmartSearch.CorePageId.TUNE -> openPanel { tunePage() }
                SmartSearch.CorePageId.STATUS -> openPanel { statusPage() }
                SmartSearch.CorePageId.UPDATES -> openPanel { systemPage() }
            }
            is SmartSearch.Target.CoreSetting -> openSettingAt(t)
            is SmartSearch.Target.Downloader -> openDownloader(t.code)
            is SmartSearch.Target.Web -> try {
                startActivity(SmartSearch.webIntent(t.query).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                returningFromApp = true
            } catch (_: ActivityNotFoundException) {
                openSearch(voice = false)
            } catch (_: SecurityException) {
                openSearch(voice = false)
            }
            SmartSearch.Target.None -> Unit
        }
    }

    /** OK on a card: at once, unless it has a double-press shortcut; then a second press within the window runs that. */
    private fun tapCard(app: LaunchableApp) {
        val shortcut = CardShortcuts.find(this, app.packageName)
        if (shortcut == null) { launchApp(app); return }
        val waiting = pendingTap
        if (waiting != null && waiting.first == app.packageName) {
            ticker.removeCallbacks(waiting.second)
            pendingTap = null
            performAction(shortcut)
            return
        }
        waiting?.let { ticker.removeCallbacks(it.second); it.second.run() }
        val single = Runnable { pendingTap = null; launchApp(app) }
        pendingTap = app.packageName to single
        ticker.postDelayed(single, CardShortcuts.WINDOW_MS)
    }

    /**
     * Android 13+ gets RECEIVER_EXPORTED; Android 11 and 12 have no such flag, and lint cannot
     * see the version check across the branch, so the older call is suppressed here only.
     */
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun registerPluginReceiver(f: IntentFilter) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) registerReceiver(pluginUpdated, f, RECEIVER_EXPORTED)
        else registerReceiver(pluginUpdated, f)
    }

    /** New content for each widget card on Home. Stats are read only when the stats widget is shown. */
    private fun updateHomeWidgets(cards: List<WidgetCard>) {
        if (cards.isEmpty()) return
        val now = System.currentTimeMillis()
        for (card in cards) updateWidgetArt(card)
        for (card in cards) card.show(when (card.widget) {
            WidgetKind.CLOCK -> Widgets.clock(this, if (state.settings.weather) WeatherStore.cached(this) else null,
                if (state.settings.weather) WeatherStore.outlook(this) else null, state.settings.tempUnit, now)
            WidgetKind.NOW_PLAYING -> Widgets.nowPlaying(this, NowPlayingReader.current(this), NowPlayingReader.allowed(this)) { pkg -> apps.firstOrNull { it.packageName == pkg }?.label }
            WidgetKind.STATS -> Widgets.stats(this, DeviceStats.latest(this))
            WidgetKind.UP_NEXT -> Widgets.upNext(this, Widgets.upcoming(channels, now), now)
            WidgetKind.SCORES -> Widgets.scores(this, Scores.enabled(this), Scores.all(this), now)
            WidgetKind.RADIO -> state.settings.radioApp.let { pkg ->
                Widgets.radio(this, pkg, apps.firstOrNull { it.packageName == pkg }?.label, NowPlayingReader.current(this), NowPlayingReader.allowed(this))
            }
        })
    }

    private fun widgetStyleOf(kind: WidgetKind) = state.settings.widgetStyles[kind] ?: WidgetStyle.default(kind)

    /**
     * The art behind a widget: the playing app's (Now playing), the chosen music app's (Radio),
     * the first show's poster (Up next, fetched once and cached like Continue watching's).
     */
    private fun updateWidgetArt(card: WidgetCard) {
        fun appArt(pkg: String?) = apps.firstOrNull { it.packageName == pkg }?.art?.let { it.backdrop ?: it.banner }
        when (card.widget) {
            WidgetKind.NOW_PLAYING -> card.showArt(appArt(NowPlayingReader.current(this)?.packageName))
            WidgetKind.RADIO -> card.showArt(appArt(state.settings.radioApp))
            WidgetKind.UP_NEXT -> {
                val item = Widgets.upcoming(channels, System.currentTimeMillis()).firstOrNull()
                val cached = item?.let { WatchNext.cachedArt(it) }
                card.showArt(cached ?: item?.packageName?.let { appArt(it) })
                val uri = item?.art
                if (uri != null && WatchNext.needsArt(item)) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    val last = artAsked[uri]
                    if (last == null || now - last >= ART_RETRY_MS) {
                        artAsked[uri] = now
                        try {
                            artLoader.execute {
                                val bitmap = WatchNext.art(applicationContext, item) ?: return@execute
                                runOnUiThread { artAsked.remove(item.art); if (card.isAttachedToWindow) card.showArt(bitmap) }
                            }
                        } catch (_: RejectedExecutionException) { }
                    }
                }
            }
            WidgetKind.CLOCK, WidgetKind.STATS, WidgetKind.SCORES -> Unit
        }
    }

    /** OK on a widget: play or pause, open what is up next, or (This TV) free memory. The clock has nothing to open. */
    private fun widgetClicked(widget: WidgetKind) {
        when (widget) {
            // Without access it can show nothing: OK goes where access is turned on.
            WidgetKind.NOW_PLAYING -> if (NowPlayingReader.allowed(this)) performAction(KeyAction.PlayPause) else openPanel { statusPage() }
            WidgetKind.UP_NEXT -> Widgets.upcoming(channels, System.currentTimeMillis()).firstOrNull()?.let { resume(it) }
            WidgetKind.STATS -> freeUpMemory()
            WidgetKind.CLOCK -> Unit
            // The game on screen: its channel in Live TV when the provider carries it.
            WidgetKind.SCORES -> Scores.widgetGame(this)?.takeIf { Scores.enabled(this) }?.let { openGame(it) } ?: openPanel { scoresPage() }
            WidgetKind.RADIO -> {
                val pkg = state.settings.radioApp
                val app = apps.firstOrNull { it.packageName == pkg }
                when {
                    app == null -> openPanel { radioAppPage() }
                    NowPlayingReader.current(this)?.packageName == pkg -> performAction(KeyAction.PlayPause)
                    else -> tapCard(app)
                }
            }
        }
    }

    /** Next or previous track in whatever is playing: the same media key a remote's skip button sends. */
    private fun mediaKey(code: Int) {
        val audio = getSystemService(android.media.AudioManager::class.java) ?: return
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    /** The music app Radio follows: every app, the chosen one first. */
    private fun radioAppPage(): PanelPage {
        val chosen = state.settings.radioApp
        val items = apps.sortedWith(compareBy<LaunchableApp> { it.packageName != chosen }.thenBy { it.label.lowercase(Locale.getDefault()) }).map { a ->
            PanelItem(a.label, art = a.art, selected = a.packageName == chosen) {
                updateSettings { it.copy(radioApp = a.packageName, widgets = if (WidgetKind.RADIO in it.widgets) it.widgets else it.widgets + WidgetKind.RADIO) }
                panel.close()
            }
        }
        return PanelPage(eyebrow = Widgets.name(this, WidgetKind.RADIO).uppercase(Locale.getDefault()), title = getString(R.string.widget_radio_choose), items = items)
    }

    // ---------------------------------------------------------------- free placement

    private fun screenWDp() = resources.configuration.screenWidthDp
    private fun screenHDp() = resources.configuration.screenHeightDp

    private fun spotOf(kind: WidgetKind): WidgetSpot {
        val s = state.settings
        val index = s.widgets.indexOf(kind).coerceAtLeast(0)
        if (s.widgetPlace == WidgetPlace.HUB) return hubSpots(s).getOrElse(index) { WidgetSpot(0, 0) }
        return s.widgetSpots[kind] ?: Placement.defaultSpot(index, screenWDp(), screenHDp())
    }

    /** The hub's spots, in widget order: one line under the top bar (or at the top, when the bar is at the bottom), lined up with the rows. */
    private fun hubSpots(s: HomeSettings): List<WidgetSpot> =
        Placement.hubSpots(s.widgets.size, screenWDp(), screenHDp(), SAFE_Y + (if (s.topBarPlace.bottom) 0 else TOP_BAR_DP) + 8, sideDp(s.sideMargin), s.rowsAlign)

    /**
     * The widgets, in the hub or free: kept across renders (they update themselves), added and
     * removed as the choice changes, placed from their spots.
     */
    private fun renderFreeWidgets() {
        if (!::widgetLayer.isInitialized) return
        val s = state.settings
        val free = s.widgetPlace == WidgetPlace.FREE
        val want = if (s.showWidgets) s.widgets else emptyList()
        val existing = (0 until widgetLayer.childCount).map { widgetLayer.getChildAt(it) }.filterIsInstance<WidgetCard>().associateBy { it.widget }
        existing.values.filter { it.widget !in want }.forEach { widgetLayer.removeView(it) }
        val cards = want.map { kind ->
            existing[kind] ?: WidgetCard(this, kind).apply {
                setOnClickListener { widgetClicked(kind) }
                setOnLongClickListener { openWidgetOptions(this); true }
                setOnFocusChangeListener { view, focused -> onCardFocus(view as FocusCard, focused) }
                widgetLayer.addView(this)
            }
        }
        // Spots saved before the widget zone, or ones that overlap, are settled once and kept.
        if (free && placing == null && s.widgetSpots.isNotEmpty()) {
            val settled = Placement.settle(want, s.widgetSpots, screenWDp(), screenHDp())
            if (settled != s.widgetSpots) {
                state = state.copy(settings = s.copy(widgetSpots = settled))
                LauncherPreferences.saveSettings(applicationContext, state.settings)
            }
        }
        // A widget added to ones already placed takes open space, and keeps it.
        val missing = want.filter { it !in state.settings.widgetSpots }
        if (free && missing.isNotEmpty() && state.settings.widgetSpots.isNotEmpty()) {
            val spots = state.settings.widgetSpots.toMutableMap()
            missing.forEach { kind -> spots[kind] = Placement.openSpot(spots.filterKeys { it in want }.values.toList(), want.indexOf(kind), screenWDp(), screenHDp()) }
            state = state.copy(settings = state.settings.copy(widgetSpots = spots))
            LauncherPreferences.saveSettings(applicationContext, state.settings)
        }
        applyLayout(state.settings)
        val moving = (placing as? Placing.Widget)?.card
        val hubLook = if (free) null else s.hubLook
        cards.forEach { if (it !== moving) positionWidget(it, spotOf(it.widget)); it.applyStyle(widgetStyleOf(it.widget), hubLook) }
        showHubBackdrop(cards, hubLook)
        if (cards.isEmpty()) return
        // For the remote they are one row above the first: left to right as they sit, then top to bottom.
        val order = cards.sortedWith(compareBy<WidgetCard> { spotOf(it.widget).x }.thenBy { spotOf(it.widget).y })
        navRows.add(0, NavRow(RowKind.WIDGETS, widgetLayer, order.toMutableList<FocusCard>(), null))
        updateHomeWidgets(cards)
    }

    /** The strip's panel, the masthead's rules or the hairline under Shapes, where the hub's widgets sit. */
    private fun showHubBackdrop(cards: List<WidgetCard>, look: HubLook?) {
        if (look == null || cards.isEmpty()) { hubBackdrop.show(null, emptyList(), emptyList()); return }
        val m = resources.displayMetrics
        val cells = cards.map { card ->
            val spot = spotOf(card.widget)
            val left = m.widthPixels * spot.x / 1000f
            val top = m.heightPixels * spot.y / 1000f
            android.graphics.RectF(left, top, left + dp(WidgetSpot.BASE_W * spot.scale / 100), top + dp(Placement.HUB_H))
        }
        hubBackdrop.show(look, cells, cards.map { it.widget == WidgetKind.CLOCK })
    }

    /** Where [card] is on screen now, as a free widget's spot: its corner, and its width against the base size. */
    private fun spotAt(card: WidgetCard): WidgetSpot {
        val at = IntArray(2)
        card.getLocationInWindow(at)
        val scale = (card.width * 100 / dp(WidgetSpot.BASE_W).coerceAtLeast(1)).coerceIn(WidgetSpot.MIN_SCALE, WidgetSpot.MAX_SCALE)
        val m = resources.displayMetrics
        return Placement.clamp(WidgetSpot(at[0] * 1000 / m.widthPixels, at[1] * 1000 / m.heightPixels, scale), screenWDp(), screenHDp())
    }

    private fun positionWidget(card: WidgetCard, spot: WidgetSpot) {
        val w = dp(WidgetSpot.BASE_W * spot.scale / 100)
        // Hub widgets are narrowed to fit their line but keep the full height for their lines of text.
        val h = dp(if (state.settings.widgetPlace == WidgetPlace.HUB) Placement.HUB_H else WidgetSpot.BASE_H * spot.scale / 100)
        val lp = (card.layoutParams as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(w, h)
        lp.width = w; lp.height = h; lp.gravity = Gravity.TOP or Gravity.START
        lp.leftMargin = resources.displayMetrics.widthPixels * spot.x / 1000
        lp.topMargin = resources.displayMetrics.heightPixels * spot.y / 1000
        card.layoutParams = lp
        card.textScale(spot.scale / 100f)
    }

    /** Hold OK on a free widget: move it, take it off, choose the others, or put them back in a row. */
    private fun openWidgetOptions(card: WidgetCard) {
        lastCard = card.kind to cardKey(card)
        openPanel {
            val s = state.settings
            page(Widgets.name(this, card.widget), listOf(
                *(if (card.widget == WidgetKind.RADIO) arrayOf(
                    PanelItem(getString(R.string.widget_next)) { mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) },
                    PanelItem(getString(R.string.widget_previous)) { mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS) },
                    PanelItem(getString(R.string.widget_radio_choose), kind = ItemKind.NAV,
                        value = s.radioApp?.let { pkg -> apps.firstOrNull { it.packageName == pkg }?.label }) { panel.push { radioAppPage() } },
                ) else emptyArray()),
                *(if (card.widget == WidgetKind.SCORES) scoresItems().toTypedArray() else emptyArray()),
                PanelItem(getString(R.string.widget_move), meta = getString(R.string.widget_move_meta)) { startWidgetPlacing(card) },
                // In the hub one look covers them all; a free widget has a look of its own.
                if (s.widgetPlace == WidgetPlace.HUB) hubLookItem(s)
                else cycle(getString(R.string.widget_style), WidgetStyle.entries, widgetStyleOf(card.widget), ::widgetStyleLabel, meta = getString(R.string.widget_style_meta)) { v ->
                    updateSettings { it.copy(widgetStyles = it.widgetStyles + (card.widget to v)) }
                },
                PanelItem(getString(R.string.widget_remove)) {
                    panel.close()
                    updateSettings { it.copy(widgets = it.widgets - card.widget) }
                },
                PanelItem(getString(R.string.widgets_choose), meta = getString(R.string.widgets_choose_meta), kind = ItemKind.NAV,
                    value = s.widgets.size.toString()) { panel.push { widgetsPage() } },
                cycle(getString(R.string.widget_place), WidgetPlace.entries, s.widgetPlace, ::widgetPlaceLabel, default = HomeSettings().widgetPlace) { v -> updateSettings { it.copy(widgetPlace = v) } },
            ))
        }
    }

    private fun widgetStyleLabel(st: WidgetStyle) = getString(when (st) {
        WidgetStyle.CARD -> R.string.widget_style_card
        WidgetStyle.GLASS -> R.string.widget_style_glass
        WidgetStyle.BARE -> R.string.widget_style_bare
    })

    private fun hubLookItem(s: HomeSettings) =
        cycle(getString(R.string.hub_look), HubLook.entries, s.hubLook, ::hubLookLabel, meta = getString(R.string.hub_look_meta), default = HomeSettings().hubLook) { v -> updateSettings { it.copy(hubLook = v) } }

    private fun hubLookLabel(l: HubLook) = getString(when (l) {
        HubLook.SHAPES -> R.string.hub_look_shapes
        HubLook.STRIP -> R.string.hub_look_strip
        HubLook.MASTHEAD -> R.string.hub_look_masthead
    })

    private fun widgetPlaceLabel(p: WidgetPlace) = getString(if (p == WidgetPlace.FREE) R.string.widget_place_free else R.string.widget_place_hub)

    internal fun topBarPlaceLabel(p: TopBarPlace) = getString(when (p) {
        TopBarPlace.TOP_RIGHT -> R.string.bar_top_right
        TopBarPlace.TOP_CENTRE -> R.string.bar_top_centre
        TopBarPlace.TOP_LEFT -> R.string.bar_top_left
        TopBarPlace.BOTTOM_LEFT -> R.string.bar_bottom_left
        TopBarPlace.BOTTOM_CENTRE -> R.string.bar_bottom_centre
        TopBarPlace.BOTTOM_RIGHT -> R.string.bar_bottom_right
    })

    private fun startWidgetPlacing(start: WidgetCard) {
        panel.close()
        var card = start
        if (state.settings.widgetPlace == WidgetPlace.HUB) {
            // Moving one widget out of the hub frees them all, each where it sits now, then carries the chosen one.
            val spots = state.settings.widgets.associateWith { spotOf(it) }
            updateSettings { s -> s.copy(widgetPlace = WidgetPlace.FREE, widgetSpots = s.widgetSpots + spots) }
            renderedKey = renderKey()
            renderShelves()
            card = (0 until widgetLayer.childCount).map { widgetLayer.getChildAt(it) }.filterIsInstance<WidgetCard>()
                .firstOrNull { it.widget == start.widget } ?: return
        }
        val spot = spotOf(card.widget)
        placing = Placing.Widget(card, spot, spot)
        card.requestFocus()
        showMoveHint(getString(R.string.move_hint_widget, Widgets.name(this, card.widget)))
    }

    private fun startBarPlacing() {
        panel.close()
        val now = state.settings.topBarPlace
        placing = Placing.Bar(now, now)
        customiseButton.requestFocus()
        showMoveHint(getString(R.string.move_hint_top_bar, topBarPlaceLabel(now)))
    }

    private fun startGapPlacing(kind: RowKind) {
        panel.close()
        val gap = state.settings.rowGaps[kind] ?: 0
        placing = Placing.RowGap(kind, gap, gap)
        showMoveHint(getString(R.string.move_hint_row_space, rowName(kind)))
    }

    private fun placeStep(direction: Int, fast: Boolean) {
        val dx = when (direction) { View.FOCUS_LEFT -> -1; View.FOCUS_RIGHT -> 1; else -> 0 }
        val dy = when (direction) { View.FOCUS_UP -> -1; View.FOCUS_DOWN -> 1; else -> 0 }
        when (val p = placing) {
            is Placing.Widget -> {
                if (p.resizing) {
                    if (dy == 0) return
                    p.spot = Placement.resize(p.spot, -dy, screenWDp(), screenHDp())
                    showMoveHint(getString(R.string.move_hint_widget_size, p.spot.scale))
                } else p.spot = Placement.nudge(p.spot, dx, dy, screenWDp(), screenHDp(), fast)
                positionWidget(p.card, p.spot)
                // The rows make room as it moves, so it never lands on one.
                applyLayout(state.settings)
            }
            is Placing.Bar -> {
                p.place = p.place.step(dx, dy)
                applyLayout(state.settings.copy(topBarPlace = p.place))
                showMoveHint(getString(R.string.move_hint_top_bar, topBarPlaceLabel(p.place)))
            }
            is Placing.RowGap -> {
                if (dy == 0) return
                p.gap = (p.gap + dy * Placement.GAP_STEP).coerceIn(0, Placement.GAP_MAX)
                setRowGapLive(p.kind, p.gap)
            }
            null -> Unit
        }
    }

    /** OK while placing a widget: first to its size, then done. Anything else: done. */
    private fun placeOk() {
        val p = placing
        if (p is Placing.Widget && !p.resizing) {
            p.resizing = true
            showMoveHint(getString(R.string.move_hint_widget_size, p.spot.scale))
            return
        }
        finishPlacing(save = true)
    }

    private fun finishPlacing(save: Boolean) {
        val p = placing ?: return
        placing = null
        showMoveHint(null)
        when (p) {
            is Placing.Widget -> if (save) updateSettings { it.copy(widgetSpots = it.widgetSpots + (p.card.widget to p.spot)) } else { positionWidget(p.card, p.start); applyLayout(state.settings) }
            is Placing.Bar -> if (save) updateSettings { it.copy(topBarPlace = p.place) } else applyLayout(state.settings)
            is Placing.RowGap -> if (save) updateSettings { it.copy(rowGaps = it.rowGaps + (p.kind to p.gap)) } else setRowGapLive(p.kind, p.start)
        }
    }

    /** The spacer above [kind]'s row takes [gapDp] at once; the row and those under it move with it. */
    private fun setRowGapLive(kind: RowKind, gapDp: Int) {
        val spacer = shelvesContent.findViewWithTag<View>(GAP_TAG + kind.name) ?: return
        spacer.layoutParams = spacer.layoutParams.apply { height = dp(gapDp) }
        if (state.settings.rowsPlace == RowsPlace.BOTTOM) shelves.post { applyLayout(state.settings) }
    }

    /** A remote action run from Core itself (the key service runs the same ones over other apps). */
    private fun performAction(action: KeyAction) {
        try {
            when (action) {
                KeyAction.Nothing, KeyAction.CoreHome, KeyAction.Back -> Unit
                KeyAction.QuickSettings -> openQuickSettings()
                KeyAction.Customise -> openCustomise()
                KeyAction.AppSwitcher -> openSwitcher()
                KeyAction.LiveGuide -> openLiveGuide()
                // Google TV has no recents screen of its own: Recent apps is Core's switcher there.
                KeyAction.RecentApps -> if (KeyRemap.systemRecents(this)) startActivity(Intent("com.android.systemui.recents.TOGGLE_RECENTS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) else openSwitcher()
                KeyAction.Notifications -> startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                KeyAction.PlayPause -> getSystemService(android.media.AudioManager::class.java)?.let { audio ->
                    audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
                    audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
                }
                KeyAction.Mute -> getSystemService(android.media.AudioManager::class.java)
                    ?.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_TOGGLE_MUTE, android.media.AudioManager.FLAG_SHOW_UI)
                is KeyAction.OpenApp -> apps.firstOrNull { it.packageName == action.packageName }?.let { launchApp(it) }
                    ?: toast(getString(R.string.app_no_longer_available, action.packageName))
                is KeyAction.Input -> TvInputs.hdmi(this).firstOrNull { it.id == action.id }?.let { switchInput(it) }
            }
        } catch (_: ActivityNotFoundException) {
            toast(getString(R.string.qs_unavailable))
        } catch (_: SecurityException) {
            toast(getString(R.string.qs_unavailable))
        }
    }

    private fun shortcutPage(app: LaunchableApp): PanelPage {
        val current = CardShortcuts.find(this, app.packageName)
        fun choose(action: KeyAction?) {
            CardShortcuts.set(this, app.packageName, action)
            panel.back()
        }
        val items = buildList {
            add(PanelItem(getString(R.string.value_off), selected = current == null) { choose(null) })
            listOf(KeyAction.QuickSettings, KeyAction.Customise, KeyAction.AppSwitcher, KeyAction.LiveGuide, KeyAction.PlayPause, KeyAction.Mute).forEach { action ->
                add(PanelItem(actionLabel(action), selected = current == action) { choose(action) })
            }
            TvInputs.hdmi(this@LauncherActivity).forEachIndexed { i, input ->
                val action = KeyAction.Input(input.id)
                add(PanelItem(input.device ?: input.label, meta = input.label, selected = current == action,
                    section = getString(R.string.row_inputs).takeIf { i == 0 }) { choose(action) })
            }
            apps.filter { it.packageName != app.packageName }.sortedBy { it.label.lowercase(Locale.getDefault()) }.forEachIndexed { i, other ->
                val action = KeyAction.OpenApp(other.packageName)
                add(PanelItem(other.label, art = other.art, selected = current == action,
                    section = getString(R.string.section_apps).takeIf { i == 0 }) { choose(action) })
            }
        }
        return PanelPage(eyebrow = app.label.uppercase(Locale.getDefault()), title = getString(R.string.option_double_press),
            body = getString(R.string.double_press_body), items = items)
    }

    private fun stackPage(app: LaunchableApp): PanelPage {
        val members = AppStacks.of(this, app.packageName)
        val items = apps.filter { it.packageName != app.packageName && it.packageName !in state.hidden }
            .sortedWith(compareBy<LaunchableApp> { it.packageName !in members }.thenBy { it.label.lowercase(Locale.getDefault()) })
            .map { other ->
                val inStack = other.packageName in members
                PanelItem(other.label, art = other.art, kind = ItemKind.TOGGLE, on = inStack,
                    meta = if (inStack) getString(R.string.stack_position, members.indexOf(other.packageName) + 1) else null) {
                    if (!inStack && members.size >= AppStacks.MAX) toast(getString(R.string.stack_full, AppStacks.MAX))
                    else {
                        AppStacks.toggle(this, app.packageName, other.packageName)
                        renderedKey = null
                        refreshApps()
                        panel.refresh()
                    }
                }
            }
        return PanelPage(eyebrow = app.label.uppercase(Locale.getDefault()), title = getString(R.string.option_stack),
            body = getString(R.string.stack_body, AppStacks.MAX), items = items)
    }

    private fun scenePage(app: LaunchableApp): PanelPage {
        val scene = Scenes.of(this, app.packageName)
        fun save(next: Scene) { Scenes.set(this, app.packageName, next); panel.refresh() }
        val leave = getString(R.string.scene_leave)
        val keysOn = Bridge.keys(this) == Bridge.Keys.ON
        val items = buildList {
            add(cycle(getString(R.string.scene_volume), listOf<Int?>(null, 10, 20, 30, 40, 50, 60, 70, 80, 90, 100), scene.volume,
                { v -> v?.let { "$it%" } ?: leave }, getString(R.string.scene_volume_meta)) { v -> save(scene.copy(volume = v)) })
            add(cycle(getString(R.string.scene_sleep), listOf<Int?>(null, 30, 60, 120, 240, 0), scene.sleepMinutes,
                { v -> when (v) { null -> leave; 0 -> getString(R.string.tune_never); else -> resources.getQuantityString(R.plurals.minutes, v, v) } },
                getString(R.string.scene_sleep_meta)) { v -> save(scene.copy(sleepMinutes = v)) })
            add(cycle(getString(R.string.scene_frame_rate), listOf<Int?>(null, 0, 1, 2), scene.frameRate,
                { v -> v?.let { frameRateLabel(it.toString()) } ?: leave }, getString(R.string.scene_frame_rate_meta)) { v -> save(scene.copy(frameRate = v)) })
            if (!scene.isEmpty) add(PanelItem(getString(R.string.scene_clear)) { save(Scene()) })
        }
        val body = if (keysOn) getString(R.string.scene_body) else getString(R.string.scene_body_needs_keys)
        return PanelPage(eyebrow = app.label.uppercase(Locale.getDefault()), title = getString(R.string.option_scene), body = body, items = items)
    }

    private fun frameRateLabel(v: String?) = getString(when (v) {
        "0" -> R.string.tune_fr_never
        "2" -> R.string.tune_fr_always
        "1" -> R.string.tune_fr_seamless
        else -> R.string.tune_unknown
    })

    private fun knobLabel(knob: TuneBox.Knob, v: String?): String = when (knob) {
        TuneBox.Knob.SLEEP -> when (val ms = v?.toLongOrNull()) {
            null -> getString(R.string.tune_unknown)
            in Long.MIN_VALUE..0L -> getString(R.string.tune_never)
            else -> (ms / 60000).toInt().let { m -> if (m % 60 == 0) resources.getQuantityString(R.plurals.hours, m / 60, m / 60) else resources.getQuantityString(R.plurals.minutes, m, m) }
        }
        TuneBox.Knob.FRAME_RATE -> frameRateLabel(v)
        else -> when (v?.toFloatOrNull()) {
            null -> "1×"
            0f -> getString(R.string.value_off)
            else -> "${v.trimEnd('0').trimEnd('.')}×"
        }
    }

    private fun knobTitle(knob: TuneBox.Knob) = getString(when (knob) {
        TuneBox.Knob.SLEEP -> R.string.tune_sleep
        TuneBox.Knob.WINDOW_ANIM -> R.string.tune_window_anim
        TuneBox.Knob.TRANSITION_ANIM -> R.string.tune_transition_anim
        TuneBox.Knob.ANIMATOR -> R.string.tune_animator
        TuneBox.Knob.FRAME_RATE -> R.string.tune_frame_rate
    })

    private fun tunePage(): PanelPage {
        val can = TuneBox.canWrite(this)
        val mem = TuneBox.memory(this)
        val items = buildList {
            add(PanelItem(getString(R.string.tune_memory), value = getString(R.string.tune_memory_value, mem.availMb, mem.totalMb),
                meta = getString(if (mem.low) R.string.tune_memory_low else R.string.tune_memory_meta), section = getString(R.string.tune_section_now)) {
                // Core closes no apps itself: Android's Apps page has Force stop for each.
                try {
                    startActivity(Intent(Settings.ACTION_APPLICATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }
            })
            TuneBox.Knob.entries.forEachIndexed { i, knob ->
                val now = TuneBox.read(this@LauncherActivity, knob)
                val was = TuneBox.original(this@LauncherActivity, knob)
                val section = getString(R.string.tune_section_settings).takeIf { i == 0 }
                if (can) {
                    val values = (listOfNotNull(now?.takeIf { it !in knob.values }) + knob.values)
                    add(cycle(knobTitle(knob), values, now ?: knob.values.first(), { knobLabel(knob, it) },
                        if (was != null) getString(R.string.tune_was, knobLabel(knob, was.ifEmpty { null })) else getString(R.string.tune_knob_meta)) { v ->
                        if (!TuneBox.set(this@LauncherActivity, knob, v)) toast(getString(R.string.tune_failed))
                        panel.refresh()
                    }.copy(section = section))
                } else {
                    add(PanelItem(knobTitle(knob), value = knobLabel(knob, now), meta = getString(R.string.tune_needs_grant), section = section) {
                        toast(TuneBox.grantCommand(this@LauncherActivity))
                    })
                }
            }
            val changed = TuneBox.changed(this@LauncherActivity)
            if (changed.isNotEmpty()) add(PanelItem(getString(R.string.tune_undo), value = changed.size.toString(), meta = getString(R.string.tune_undo_meta)) {
                changed.forEach { TuneBox.undo(this@LauncherActivity, it) }
                panel.refresh()
            })
            val projector = ProjectorMode.on(this@LauncherActivity)
            add(toggle(getString(R.string.projector_mode), projector,
                getString(if (ProjectorMode.looksLikeProjector(this@LauncherActivity)) R.string.projector_mode_meta_suggest else R.string.projector_mode_meta)) { v ->
                updateSettings { s -> if (v) ProjectorMode.apply(this@LauncherActivity, s) else ProjectorMode.restore(this@LauncherActivity, s) }
                panel.refresh()
            }.copy(section = getString(R.string.tune_section_room)))
            add(PanelItem(getString(R.string.tune_screensaver), meta = getString(R.string.tune_screensaver_meta)) {
                try {
                    startActivity(Intent(Settings.ACTION_DREAM_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }
            })
        }
        return page(getString(R.string.tune_title), items, body = getString(if (can) R.string.tune_body else R.string.tune_body_grant, TuneBox.grantCommand(this)))
    }

    /** Every adb command Core can use, each with what it unlocks and whether it is done. */
    private fun adbPage(): PanelPage {
        val on = getString(R.string.setup_status_on)
        val off = getString(R.string.setup_status_off)
        val commands = AdbCommands.list(this).map { Triple(getString(it.title), "adb shell " + it.shell, it.done) }
        val paired = AdbWireless.paired(this)
        val local = selfAdbPort == true || paired
        val pairItem = PanelItem(getString(R.string.adb_pair), value = getString(if (paired) R.string.adb_paired else R.string.adb_not_paired),
            meta = getString(R.string.adb_pair_meta), section = getString(R.string.adb_section_pair)) { pairNext() }
        val missing = commands.count { !it.third }
        val tools = buildList {
            add(PanelItem(getString(R.string.adb_test), value = adbTest ?: "", meta = getString(R.string.adb_test_meta)) { testAdb() })
            if (local && missing > 0) add(PanelItem(getString(R.string.adb_run_all), meta = resources.getQuantityString(R.plurals.adb_run_all_meta, missing, missing)) {
                toast(getString(R.string.adb_running))
                runNet {
                    val (done, of) = AdbCommands.runMissing(applicationContext)
                    // Refused or unreachable: say why, not "Done" over commands that never ran.
                    val problem = AdbCommands.lastProblem
                    runOnUiThread {
                        toast(if (problem != null) adbProblem(problem) else getString(R.string.pair_done, done, of))
                        if (panel.isOpen) panel.refresh()
                    }
                }
            })
        }
        val items = listOf(pairItem) + tools + commands.mapIndexed { i, (title, cmd, done) ->
            PanelItem(title, value = if (done) on else off, meta = cmd, section = getString(R.string.adb_section_commands).takeIf { i == 0 }) {
                // With this TV's own debug port open, or Core paired, Core runs the command itself; otherwise it shows it.
                if (local && !done) runOnTv(cmd.removePrefix("adb shell ")) else toast(cmd)
            }
        } + PanelItem(getString(R.string.adb_why_home), meta = getString(R.string.adb_why_home_meta), section = getString(R.string.adb_section_home)) {
            if (Bridge.keys(this) == Bridge.Keys.ON) panel.push { remotePage() } else openHomeSettings()
        } + onlyHomeItems(local)
        if (selfAdbPort == null) runNet {
            val open = SelfAdb.portOpen()
            runOnUiThread { selfAdbPort = open; if (panel.isOpen) panel.refresh() }
        }
        val body = getString(when (selfAdbPort) {
            true -> R.string.adb_body_local
            else -> R.string.adb_body
        })
        return page(getString(R.string.adb_title), items, body = body)
    }

    /** The last connection test's answer, shown on its row. */
    private var adbTest: String? = null

    /** One harmless command through whichever way works, timed, so the owner sees what Core can do. */
    private fun testAdb() {
        adbTest = getString(R.string.adb_running)
        if (panel.isOpen) panel.refresh()
        runNet {
            val t0 = android.os.SystemClock.elapsedRealtime()
            val r = SelfAdb.shell(applicationContext, "echo ok")
            val ms = (android.os.SystemClock.elapsedRealtime() - t0).toInt()
            runOnUiThread {
                adbTest = if (r is SelfAdb.Result.Ok && r.output == "ok") {
                    getString(if (SelfAdb.lastPath == SelfAdb.Path.WIRELESS) R.string.adb_test_wireless else R.string.adb_test_port, ms)
                } else when (r) {
                    SelfAdb.Result.NoPort -> getString(R.string.adb_no_port)
                    is SelfAdb.Result.Failed -> getString(R.string.adb_failed, r.why)
                    is SelfAdb.Result.Ok -> getString(R.string.adb_failed, r.output.take(60))
                    else -> adbProblem(r)
                }
                if (panel.isOpen) panel.refresh()
            }
        }
    }

    /** Whether this TV's own adbd answers on 127.0.0.1:5555; null until looked. */
    private var selfAdbPort: Boolean? = null
    private var onlyHomeArmed = false

    // ---------------------------------------------------------------- pairing, no computer

    /**
     * Pair Core with this TV's Wireless debugging, one step at a time: Developer options, then
     * the pairing screen. Core Keys puts the code box over that screen; without it, Core asks
     * when it is back in front, which works only where the TV keeps pairing open meanwhile.
     */
    private fun pairNext() {
        if (!AdbWireless.developerOptions(this)) {
            longToast(getString(R.string.adb_pair_devoptions))
            openSettings(Settings.ACTION_DEVICE_INFO_SETTINGS)
            return
        }
        AdbSetup.arm(this)
        pairWatching = true
        longToast(getString(if (Bridge.keys(this) == Bridge.Keys.ON) R.string.adb_pair_go_keys else R.string.adb_pair_go_back))
        openSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
    }

    /** A pairing this activity started: what to say when Core is back in front. */
    private var pairWatching = false

    private fun pairOnResume() {
        if (!pairWatching) return
        when (AdbSetup.state(this)) {
            AdbSetup.READY -> if (Bridge.keys(this) != Bridge.Keys.ON) askPairCode()
            AdbSetup.WAITING -> if (Bridge.keys(this) != Bridge.Keys.ON) {
                // Leaving the pairing screen closed it: only Core Keys' box can stay on top of it.
                pairWatching = false
                AdbSetup.cancel(this)
                longToast(getString(R.string.adb_pair_gone))
            }
            AdbSetup.DONE -> {
                pairWatching = false
                val (done, of) = AdbSetup.detail(this).split('/').map { it.toIntOrNull() ?: 0 }.let { (it.getOrElse(0) { 0 }) to (it.getOrElse(1) { 0 }) }
                longToast(getString(R.string.pair_done, done, of))
                AdbSetup.cancel(this)
                if (panel.isOpen) panel.refresh()
                if (::setup.isInitialized && setup.isOpen) setup.refresh()
            }
        }
    }

    private fun askPairCode() {
        pinDialog(getString(R.string.pair_title), getString(R.string.pair_body)) { code, dialog, field ->
            if (!AdbSetup.validCode(code)) { field.setText(""); toast(getString(R.string.pair_wrong)); return@pinDialog }
            dialog.dismiss()
            toast(getString(R.string.pair_working))
            AdbSetup.submit(this, code)
            watchPairResult()
        }
    }

    /** Without Core Keys the result comes back here: poll the state until it settles. */
    private fun watchPairResult() {
        val check = object : Runnable {
            override fun run() {
                if (isDestroyed) return
                when (AdbSetup.state(this@LauncherActivity)) {
                    AdbSetup.PAIRING, AdbSetup.RUNNING -> ticker.postDelayed(this, 500)
                    AdbSetup.WRONG -> { toast(getString(R.string.pair_wrong)); askPairCode() }
                    AdbSetup.FAILED -> { longToast(getString(R.string.pair_failed, AdbSetup.detail(this@LauncherActivity))); pairWatching = false }
                    AdbSetup.DONE -> pairOnResume()
                }
            }
        }
        ticker.postDelayed(check, 500)
    }

    /**
     * With the adb grant, a switch: Core's screensaver on or off. Without it, the TV's own
     * screensaver settings where it has them, else the one adb line that turns it on.
     */
    private fun screensaverItem(): PanelItem {
        if (Bridge.canWriteSecure(this)) {
            val on = DreamChoice.isCore(this)
            return PanelItem(getString(R.string.dream_setting), value = getString(if (on) R.string.value_on else R.string.value_off),
                meta = getString(R.string.dream_switch_meta)) {
                if (!DreamChoice.set(applicationContext, !on)) toast(getString(R.string.dream_no_settings))
                panel.refresh()
            }
        }
        return PanelItem(getString(R.string.dream_setting), meta = getString(R.string.dream_setting_meta), kind = ItemKind.NAV) {
            if (!openSettingsAction(Settings.ACTION_DREAM_SETTINGS)) toast(getString(R.string.dream_no_settings))
        }
    }

    /** Opens a system settings screen; false where the TV leaves it out. */
    private fun openSettingsAction(action: String): Boolean {
        if (panel.crawling) throw SidePanel.CrawlStop
        return try {
            startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
        } catch (_: Exception) { false }
    }

    private fun longToast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun openSettings(action: String) {
        try {
            startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            try { startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }
        }
    }

    /** Runs [command] through this TV's adbd and says what happened in words. */
    private fun runOnTv(command: String, then: ((Boolean) -> Unit)? = null) {
        toast(getString(R.string.adb_running))
        runNet {
            val r = SelfAdb.shell(applicationContext, command)
            runOnUiThread {
                val ok = r is SelfAdb.Result.Ok && !r.output.contains("Exception") && !r.output.startsWith("Error")
                toast(when (r) {
                    is SelfAdb.Result.Ok -> if (ok) getString(R.string.adb_done) else getString(R.string.adb_failed, r.output.lineSequence().firstOrNull().orEmpty())
                    SelfAdb.Result.NoPort -> getString(R.string.adb_no_port)
                    SelfAdb.Result.NotAllowed -> getString(R.string.adb_not_allowed)
                    SelfAdb.Result.NeedsTls -> getString(R.string.adb_needs_tls)
                    SelfAdb.Result.WirelessOff -> getString(R.string.adb_wireless_off)
                    SelfAdb.Result.NotPaired -> getString(R.string.adb_unpaired)
                    is SelfAdb.Result.Failed -> getString(R.string.adb_failed, r.why)
                })
                then?.invoke(ok)
                if (panel.isOpen) panel.refresh()
            }
        }
    }

    /** The stock Home apps on this TV, enabled or not: what Make Core the only Home switches off. */
    private fun stockHomes(): List<String> {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val found = packageManager.queryIntentActivities(home, android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS)
            .map { it.activityInfo.packageName }
        return (found + OnlyHome.disabled(this)).distinct().filter { it in OnlyHome.STOCK }
    }

    /**
     * Launcher Manager's way: Core set as the Home activity and the stock launcher disabled,
     * so nothing else can answer Home. Opt-in, OK twice, with Undo; reports from others say it
     * can break casting or loop a Google TV Streamer, so the warning says so.
     */
    private fun onlyHomeItems(local: Boolean): List<PanelItem> {
        val off = OnlyHome.disabled(this)
        val section = getString(R.string.only_home_section)
        if (off.isNotEmpty()) return listOf(PanelItem(getString(R.string.only_home_undo), meta = getString(R.string.only_home_undo_meta, off.joinToString()), section = section) {
            if (!local) { toast("adb shell " + off.joinToString(" ; ") { "pm enable $it" }); return@PanelItem }
            runOnTv(off.joinToString(" ; ") { "pm enable $it" }) { ok -> if (ok) OnlyHome.setDisabled(applicationContext, emptyList()) }
        })
        val stock = stockHomes()
        if (stock.isEmpty()) return emptyList()
        val activity = "$packageName/${LauncherActivity::class.java.name}"
        val cmd = "cmd package set-home-activity $activity ; " + stock.joinToString(" ; ") { "pm disable-user --user 0 $it" }
        return listOf(PanelItem(getString(R.string.only_home), meta = getString(if (onlyHomeArmed) R.string.only_home_confirm else R.string.only_home_meta, stock.joinToString()), section = section) {
            when {
                !local -> toast("adb shell \"$cmd\"")
                !onlyHomeArmed -> { onlyHomeArmed = true; panel.refresh() }
                else -> {
                    onlyHomeArmed = false
                    runOnTv(cmd) { ok -> if (ok) OnlyHome.setDisabled(applicationContext, stock) }
                }
            }
        })
    }

    /** The glance line: live games first, then an update, the show you were watching, the weather. */
    private fun updateGlance(settings: HomeSettings = state.settings) {
        if (!::glanceText.isInitialized) return
        // Widgets on Home already show the weather, what's playing and what's up next: the glance line steps aside.
        if (!settings.glance || widgetsOnHome(settings) || settings.homeLayout != HomeLayout.ROWS) { glanceText.visibility = View.GONE; return }
        val unit = state.settings.tempUnit
        val inputs = Glance.Inputs(
            live = channels.flatMap { c -> c.items.filter { it.live }.map { it.title } }.distinct(),
            resume = watchingShown.firstOrNull { it.positionMs > 0 && it.badge == null }?.let { w ->
                listOfNotNull(w.title, if (w.season != null && w.episode != null) "S${w.season} E${w.episode}" else null).joinToString("  ·  ")
            },
            update = glanceOffer?.let { getString(R.string.glance_update, it.versionName) },
            // The capsule already shows the weather when it is on: the line only carries it when it is off.
            weather = weatherShown?.takeIf { !state.settings.weather }?.let { "${it.degrees(unit)}${it.shortUnit(unit)}  ${it.label(this)}" },
            nowPlaying = nowPlaying?.takeIf { it.playing }?.title,
        )
        val line = Glance.pick(Glance.lines(inputs), glanceTick)
        glanceText.text = line.orEmpty()
        glanceText.visibility = if (line == null) View.GONE else View.VISIBLE
    }

    private fun orderLabel(order: AppOrder) = getString(when (order) {
        AppOrder.CUSTOM -> R.string.order_custom
        AppOrder.LAST_USED -> R.string.order_last_used
        AppOrder.MOST_USED -> R.string.order_most_used
        AppOrder.NAME -> R.string.order_name
        AppOrder.FOR_NOW -> R.string.order_for_now
    })

    private fun blurLabel(level: Int) = getString(when (level) {
        1 -> R.string.blur_soft
        2 -> R.string.blur_medium
        3 -> R.string.blur_strong
        else -> R.string.value_off
    })

    private fun slideshowLabel(minutes: Int) =
        if (minutes == 0) getString(R.string.value_off) else getString(R.string.slideshow_every, minutes)

    private fun accentLabel(mode: AccentMode) = getString(when (mode) {
        AccentMode.CORE -> R.string.accent_core
        AccentMode.WALLPAPER -> R.string.accent_wallpaper
        AccentMode.APP -> R.string.accent_app
        AccentMode.CUSTOM -> R.string.accent_custom
    })

    private fun weatherPlaceLabel(place: WeatherPlace) = getString(when (place) {
        WeatherPlace.LEFT -> R.string.place_left
        WeatherPlace.CENTRE -> R.string.place_centre
        WeatherPlace.RIGHT -> R.string.place_right
    })

    private fun tempUnitLabel(unit: TempUnit) = when (unit) {
        TempUnit.AUTO -> getString(R.string.temp_auto, if (WeatherStore.regionFahrenheit()) "°F" else "°C")
        TempUnit.CELSIUS -> getString(R.string.temp_celsius)
        TempUnit.FAHRENHEIT -> getString(R.string.temp_fahrenheit)
    }

    private fun brandMarkLabel(mark: BrandMark) = getString(when (mark) {
        BrandMark.ADAPTIVE -> R.string.brand_adaptive
        BrandMark.CLASSIC -> R.string.brand_classic
        BrandMark.OFF -> R.string.brand_off
    })

    private fun clockStyleLabel(style: ClockStyle) = getString(when (style) {
        ClockStyle.CAPSULE -> R.string.clock_capsule
        ClockStyle.LARGE -> R.string.clock_large
        ClockStyle.MINIMAL -> R.string.clock_minimal
    })

    /** This install's own backup in Downloads if it is there; otherwise the system file picker. */
    private fun restoreBackup() {
        val own = LauncherBackup.ownBackup(applicationContext)
        if (own != null) {
            applyBackup(LauncherBackup.read(applicationContext, own))
            return
        }
        val pick = Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
        if (!startPicker(pick, REQUEST_RESTORE, getString(R.string.setting_restore))) toast(getString(R.string.toast_restore_none))
    }

    private fun applyLook(json: String?) {
        val n = json?.let { LookShare.apply(applicationContext, it) } ?: -1
        if (n < 0) {
            toast(getString(R.string.toast_look_failed))
            return
        }
        panel.close()
        renderedKey = null
        toast(getString(R.string.toast_look_used, n))
        refreshApps()
    }

    private fun applyBackup(json: String?) {
        if (json == null || !LauncherBackup.restore(applicationContext, json)) {
            toast(getString(R.string.toast_restore_failed))
            return
        }
        panel.close()
        renderedKey = null
        toast(getString(R.string.toast_restored))
        refreshApps()
    }

    private fun artworkLabel(): String = activePack?.let { packLabel(it) } ?: getString(R.string.artwork_app)

    private fun packLabel(pack: IconPackInfo): String = when (pack.packageName) {
        in IconPacks.CORE_BUILDS_BANNERS -> getString(R.string.artwork_core_banners)
        in IconPacks.CORE_BUILDS_GLYPHS -> getString(R.string.artwork_core_glyphs)
        else -> pack.label
    }

    private fun artworkPage(): PanelPage {
        val chosen = IconPacks.resolve(state.settings.artwork, packs)
        val items = packs.map { pack ->
            PanelItem(packLabel(pack), meta = getString(R.string.artwork_pack_meta), selected = chosen?.packageName == pack.packageName) {
                updateSettings { it.copy(artwork = ArtworkChoice.IconPack(pack.packageName)) }
            }
        } + PanelItem(getString(R.string.artwork_app), meta = getString(R.string.artwork_app_meta), selected = chosen == null) {
            updateSettings { it.copy(artwork = ArtworkChoice.AppArtwork) }
        }
        val missing = (state.settings.artwork as? ArtworkChoice.IconPack)?.takeIf { choice -> packs.none { it.packageName == choice.packageName } }
        val section = getString(R.string.artwork_section_apps)
        val each = buildList {
            add(PanelItem(getString(R.string.artwork_every_app), meta = getString(R.string.artwork_every_app_meta), kind = ItemKind.NAV, section = section) {
                panel.push { artworkAppsPage(missingOnly = false) }
            })
            activePack?.let { pack ->
                val n = artworkGaps().size
                add(PanelItem(getString(R.string.artwork_not_in, packLabel(pack)), meta = getString(R.string.artwork_not_in_meta), kind = ItemKind.NAV,
                    value = if (n == 0) getString(R.string.setting_hidden_value_none) else resources.getQuantityString(R.plurals.setting_favourites_value, n, n)) {
                    panel.push { artworkAppsPage(missingOnly = true) }
                })
            }
            add(PanelItem(getString(R.string.artwork_copy), meta = getString(R.string.artwork_copy_meta), kind = ItemKind.NAV) { panel.push { artworkCopyPage() } })
        }
        return PanelPage(
            eyebrow = getString(R.string.customise_eyebrow),
            title = getString(R.string.artwork_title),
            body = missing?.let { getString(R.string.artwork_missing, it.packageName) } ?: getString(R.string.artwork_body),
            items = items + each,
        )
    }

    /** Apps the icon pack in use has no art for: they show their own. Apps given art of your own are not gaps. */
    private fun artworkGaps(): List<LaunchableApp> =
        if (activePack == null) emptyList()
        else artworkApps().filter { it.art.source == ArtSource.APP && it.packageName !in state.customArt }

    /** The apps Artwork's lists show: every app, less the TV's own tools when they are hidden. */
    private fun artworkApps(): List<LaunchableApp> {
        val collator = java.text.Collator.getInstance(Locale.getDefault()).apply { strength = java.text.Collator.PRIMARY }
        return apps.filterNot { state.settings.hideSystem && it.utility }.sortedWith { a, b -> collator.compare(a.label, b.label) }
    }

    /**
     * Every app A to Z with the art it shows now (or only the ones [missingOnly] the pack in use
     * misses), under a letter rail. OK opens the app's artwork picker, which comes back here.
     */
    private fun artworkAppsPage(missingOnly: Boolean): PanelPage {
        val list = if (missingOnly) artworkGaps() else artworkApps()
        val pack = activePack?.let { packLabel(it) }
        var last: Char? = null
        val items = list.map { app ->
            val letter = java.text.Normalizer.normalize(app.label.trim().take(1), java.text.Normalizer.Form.NFD).firstOrNull()?.uppercaseChar()
                ?.takeIf { it in 'A'..'Z' } ?: '#'
            val custom = app.packageName in state.customArt
            // Where the art comes from sits under the name, so a long name keeps the row's width.
            PanelItem(app.label, art = app.art, letter = letter, section = if (letter != last) letter.toString() else null,
                meta = when {
                    custom -> getString(R.string.custom_art_state)
                    app.art.source == ArtSource.PACK && pack != null -> pack
                    else -> getString(R.string.artwork_own)
                }) { openArtworkPicker(app, fromList = true) }
                .also { last = letter }
        }
        return PanelPage(
            eyebrow = getString(R.string.artwork_title),
            title = if (missingOnly && pack != null) getString(R.string.artwork_not_in, pack) else getString(R.string.artwork_apps_title),
            body = if (missingOnly && pack != null) getString(R.string.artwork_not_in_body, pack) else getString(R.string.artwork_apps_body),
            items = items,
            rail = items.size > 12,
            empty = pack?.let { getString(R.string.artwork_not_in_empty, it) },
        )
    }

    /** The installed packs other than the one in use: OK gives the apps a pack covers its art. */
    private fun artworkCopyPage(): PanelPage {
        val others = packs.filter { it.packageName != activePack?.packageName }
        return PanelPage(
            eyebrow = getString(R.string.artwork_title),
            title = getString(R.string.artwork_copy),
            body = getString(R.string.artwork_copy_body),
            items = others.map { info -> PanelItem(packLabel(info), meta = getString(R.string.artwork_pack_meta)) { copyPackArt(info) } },
            empty = getString(R.string.artwork_copy_empty),
        )
    }

    /**
     * Gives every app [info] has art for that art, as custom artwork. Apps with artwork you picked
     * keep it, and the rest are left alone. Custom artwork lists each one; Put every app back undoes them.
     */
    private fun copyPackArt(info: IconPackInfo) {
        val targets = artworkApps().map { it.packageName }.filter { it !in state.customArt }
        try {
            appLoader.execute {
                val pack = IconPacks.load(applicationContext, info.packageName)
                val picks = if (pack == null) emptyMap() else CustomArtStore.packPicks(info.packageName, targets, pack::namesFor) { pack.drawable(it) != null }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    // A pick made meanwhile wins over the copy.
                    val fresh = picks.filterKeys { it !in state.customArt }
                    fresh.forEach { (pkg, art) -> LauncherPreferences.setCustomArt(applicationContext, pkg, art) }
                    state = state.copy(customArt = state.customArt + fresh)
                    toast(if (fresh.isEmpty()) getString(R.string.artwork_copied_none, packLabel(info))
                        else resources.getQuantityString(R.plurals.artwork_copied, fresh.size, fresh.size, packLabel(info)))
                    if (panel.isOpen) panel.close()
                    if (fresh.isNotEmpty()) refreshApps()
                }
            }
        } catch (_: RejectedExecutionException) {
            // Finishing; nothing to copy.
        }
    }

    private fun backgroundPage(): PanelPage = choicePage(
        getString(R.string.background_title),
        Backdrop.entries.map { mode ->
            PanelItem(backgroundLabel(mode), meta = backgroundMeta(mode), selected = state.settings.backdrop == mode) {
                when (mode) {
                    Backdrop.WALLPAPER -> panel.push { wallpaperPage() }
                    Backdrop.MOTION -> panel.push { motionPage() }
                    else -> updateSettings { it.copy(backdrop = mode) }
                }
            }
        },
    )

    // ---------------------------------------------------------------- wallpaper

    private val netLoader = Executors.newSingleThreadExecutor()
    /** Watch Next and app channels: local provider reads, never queued behind a poster download or the weather. */
    private val localLoader = Executors.newSingleThreadExecutor()
    /** Posters: two at a time, and a card that has left the screen is skipped. */
    private val artLoader = Executors.newFixedThreadPool(2)
    private var catalog: List<CoreWallpaper>? = null
    private var catalogLoading = false
    private var previewKey: String? = null

    private fun runNet(work: () -> Unit) {
        try { netLoader.execute(work) } catch (_: RejectedExecutionException) { }
    }

    private fun runLocal(work: () -> Unit) {
        try { localLoader.execute(work) } catch (_: RejectedExecutionException) { }
    }

    // ---------------------------------------------------------------- continue watching

    /** Watch Next entries, newest first. Empty until the list loads or when READ_TV_LISTINGS is not granted. */
    /** Every item the TV's Watch Next holds, apps hidden from Continue watching included. */
    internal var watching: List<WatchItem> = emptyList()

    /**
     * What Continue watching shows: [watching] less the apps hidden from it. Worked out when
     * the row is drawn, so the settings read at start-up apply however late they arrive.
     */
    internal val watchingShown: List<WatchItem>
        get() {
            val hidden = state.settings.hiddenWatchApps
            val apps = if (hidden.isEmpty()) watching else watching.filter { it.packageName !in hidden }
            return state.settings.style.watch.keep(apps, System.currentTimeMillis())
        }

    /** Keeps [pkg]'s shows out of Continue watching, or lets them back in. */
    private fun setWatchAppHidden(pkg: String, hide: Boolean) {
        updateSettings { it.copy(hiddenWatchApps = if (hide) it.hiddenWatchApps + pkg else it.hiddenWatchApps - pkg) }
    }

    /** Apps that have, or had, shows in Continue watching, each with a switch. */
    private fun watchAppsPage(): PanelPage {
        val hidden = state.settings.hiddenWatchApps
        val packages = (watching.mapNotNull { it.packageName } + hidden).distinct()
        val items = packages.map { pkg ->
            val app = apps.firstOrNull { it.packageName == pkg }
            PanelItem(app?.label ?: pkg, art = app?.art, kind = ItemKind.TOGGLE, on = pkg !in hidden) {
                setWatchAppHidden(pkg, pkg !in state.settings.hiddenWatchApps)
            }
        }.sortedBy { it.title.lowercase(Locale.getDefault()) }
        return PanelPage(
            eyebrow = getString(R.string.customise_eyebrow),
            title = getString(R.string.watch_apps),
            body = getString(R.string.watch_apps_body),
            items = items,
            empty = getString(R.string.watch_apps_none),
        )
    }
    private var askedForListings = false

    private fun loadWatchNext() {
        if (!WatchNext.granted(this)) {
            // During first-run setup its Continue watching row asks; a dialog over the welcome page would not say why.
            // Asked once, remembered across restarts: a "no" is not asked again on every cold start.
            val prefs = getSharedPreferences(ASKED_FILE, MODE_PRIVATE)
            if (!askedForListings && !prefs.getBoolean(KEY_LISTINGS_ASKED, false) && state.settings.showContinue && Setup.done(this)) {
                askedForListings = true
                prefs.edit().putBoolean(KEY_LISTINGS_ASKED, true).apply()
                try { requestPermissions(arrayOf(WatchNext.PERMISSION), REQUEST_LISTINGS) } catch (_: Exception) { }
            }
            return
        }
        runLocal {
            val items = WatchNext.load(applicationContext)
            runOnUiThread { showWatching(items) }
        }
    }

    /** App channels (Google TV's app rows), loaded with Continue Watching. */
    internal var channels: List<AppChannel> = emptyList()

    private fun loadChannels() {
        if (!state.settings.showChannels) {
            if (channels.isNotEmpty()) showChannels(emptyList())
            return
        }
        val hidden = state.settings.hiddenChannels
        runLocal {
            val sources = AppFeeds.sources(applicationContext)
            val list = AppChannels.load(applicationContext, hidden)
            runOnUiThread {
                watchFeeds(sources)
                showChannels(list)
            }
        }
    }

    /** The home feeds being watched, and the observer that reloads the rows when one changes. */
    private var watchedFeeds: List<AppFeeds.Source> = emptyList()
    private var feedObserver: android.database.ContentObserver? = null

    private fun watchFeeds(sources: List<AppFeeds.Source>) {
        if (isDestroyed || sources == watchedFeeds) return
        AppFeeds.stop(this, feedObserver)
        watchedFeeds = sources
        // Behind another app a feed's news waits: rebuilding Home unseen costs a TV playing video,
        // and coming back to Home reloads the rows anyway (resumeLoads).
        feedObserver = AppFeeds.watch(this, sources) { if (!isDestroyed && !paused) loadChannels() }
    }

    internal fun showChannels(list: List<AppChannel>) {
        if (isDestroyed || list == channels) return
        channels = list
        if (!loaded) return
        val key = renderKey()
        if (key != renderedKey) {
            renderedKey = key
            renderShelves()
        }
    }

    /** "YouTube · Recommended": the app, then the channel's own name when it adds something. */
    private fun channelTitle(ch: AppChannel): String {
        ch.label?.let { return it }
        val app = apps.firstOrNull { it.packageName == ch.packageName }?.label
        return when {
            app == null -> ch.name
            ch.name.isBlank() || ch.name.equals(app, ignoreCase = true) -> app
            else -> "$app \u00B7 ${ch.name}"
        }
    }

    private fun channelName(card: WatchCard): String =
        channels.firstOrNull { ch -> ch.items.any { it === card.item } }?.let(::channelTitle) ?: getString(R.string.row_channels)

    /** The channels page's list, read once per Customise visit. */
    private var channelList: List<Triple<Long, String, String>>? = null
    private var channelListLoading = false

    private fun feedKindLabel(k: AppFeeds.Kind) = getString(when (k) {
        AppFeeds.Kind.LIVE -> R.string.feed_show_live
        AppFeeds.Kind.UPCOMING -> R.string.feed_show_upcoming
        AppFeeds.Kind.RESULT -> R.string.feed_show_results
        AppFeeds.Kind.REPLAY -> R.string.feed_show_replays
    })

    private fun feedWindowLabel(days: Int) = when (days) {
        0 -> getString(R.string.feed_window_any)
        1 -> getString(R.string.feed_window_today)
        else -> resources.getQuantityString(R.plurals.feed_window_days, days, days)
    }

    private fun leagueOrderLabel(o: FeedFilters.LeagueOrder) = getString(when (o) {
        FeedFilters.LeagueOrder.APP -> R.string.feed_order_app
        FeedFilters.LeagueOrder.NAME -> R.string.feed_order_name
        FeedFilters.LeagueOrder.LIVE -> R.string.feed_order_live
    })

    /** "All" or "Live, Upcoming": the cards a feed row shows. */
    private fun feedGamesValue(base: Long): String {
        val kinds = FeedFilters.options(this, base).kinds
        return if (kinds.size == AppFeeds.Kind.entries.size) getString(R.string.feed_leagues_all)
            else AppFeeds.Kind.entries.filter { it in kinds }.joinToString(", ") { feedKindLabel(it) }
    }

    /**
     * A feed row's Games settings: which cards it shows, how far ahead, favourite teams first,
     * how many cards, its name, and the league rows' order. Home reloads the feed after each change.
     */
    private fun feedGamesPage(channel: AppChannel): PanelPage {
        val base = channel.feedBase
        val o = FeedFilters.options(this, base)
        val d = FeedFilters.Options()
        fun changed() { loadChannels(); panel.refresh() }
        val teams = FeedFilters.teams(this)
        val items = buildList {
            AppFeeds.Kind.entries.forEachIndexed { i, k ->
                add(toggle(feedKindLabel(k), k in o.kinds, default = true) { v ->
                    FeedFilters.setKind(this@LauncherActivity, base, k, v); changed()
                }.copy(section = getString(R.string.feed_show).takeIf { i == 0 }))
            }
            add(cycle(getString(R.string.feed_window), FeedFilters.WINDOWS, o.windowDays, ::feedWindowLabel, getString(R.string.feed_window_meta), default = d.windowDays) { v ->
                FeedFilters.setWindow(this@LauncherActivity, base, v); changed()
            })
            add(PanelItem(getString(R.string.feed_teams), meta = getString(R.string.feed_teams_meta), section = getString(R.string.feed_teams_section),
                value = if (teams.isEmpty()) getString(R.string.feed_teams_none) else teams.joinToString(", ")) {
                askLiveText(R.string.feed_teams, R.string.feed_teams_ask, teams.joinToString(", "), secret = false, plain = true) { typed ->
                    FeedFilters.setTeams(this@LauncherActivity, typed.split(',', '\n'))
                    changed()
                }
            })
            add(toggle(getString(R.string.feed_favourites_only), o.favouritesOnly, getString(R.string.feed_favourites_only_meta), default = d.favouritesOnly) { v ->
                FeedFilters.setFavouritesOnly(this@LauncherActivity, base, v); changed()
            })
            add(cycle(getString(R.string.feed_cards), FeedFilters.CARD_COUNTS, o.maxCards, { it.toString() }, default = d.maxCards) { v ->
                FeedFilters.setMaxCards(this@LauncherActivity, base, v); changed()
            }.copy(section = getString(R.string.feed_row_section)))
            add(PanelItem(getString(R.string.feed_rename), meta = getString(R.string.feed_rename_meta), value = o.name ?: channelTitle(channel.copy(label = null))) {
                askLiveText(R.string.feed_rename, R.string.feed_rename_ask, o.name.orEmpty(), secret = false, plain = true) { typed ->
                    FeedFilters.setName(this@LauncherActivity, base, typed)
                    changed()
                }
            })
            if (channel.categories.size >= 2 && FeedFilters.split(this@LauncherActivity, base)) {
                add(cycle(getString(R.string.feed_order), FeedFilters.LeagueOrder.entries, o.leagueOrder, ::leagueOrderLabel, getString(R.string.feed_order_meta), default = d.leagueOrder) { v ->
                    FeedFilters.setLeagueOrder(this@LauncherActivity, base, v); changed()
                })
            }
        }
        return PanelPage(eyebrow = getString(R.string.customise_eyebrow), title = getString(R.string.feed_games),
            body = getString(R.string.feed_games_body), items = items)
    }

    /** "All", "NCAAB" or "3 of 9": the leagues a feed row keeps. */
    private fun leaguesValue(base: Long, all: List<String>): String {
        val only = FeedFilters.only(this, base).filter { it in all }
        return when {
            only.isEmpty() -> getString(R.string.feed_leagues_all)
            only.size == 1 -> only.first()
            else -> getString(R.string.feed_leagues_count, only.size, all.size)
        }
    }

    /** A feed row's leagues: a row for each, and which to keep. Home reloads the feed after each change. */
    private fun leaguesPage(base: Long, all: List<String>): PanelPage {
        val only = FeedFilters.only(this, base).filter { it in all }.toSet()
        val split = FeedFilters.split(this, base)
        val items = buildList {
            add(toggle(getString(R.string.feed_split), split, getString(R.string.feed_split_meta), default = false) { v ->
                FeedFilters.setSplit(this@LauncherActivity, base, v)
                loadChannels()
                panel.refresh()
            })
            all.forEachIndexed { i, cat ->
                add(PanelItem(cat, kind = ItemKind.TOGGLE, on = only.isEmpty() || cat in only,
                    section = getString(R.string.feed_leagues_show).takeIf { i == 0 }) {
                    FeedFilters.setOnly(this@LauncherActivity, base, FeedFilters.toggled(only, all, cat))
                    loadChannels()
                    panel.refresh()
                })
            }
        }
        return PanelPage(eyebrow = getString(R.string.customise_eyebrow), title = getString(R.string.feed_leagues),
            body = getString(R.string.feed_leagues_body), items = items)
    }

    /** Every app channel with a switch: off keeps that channel's row off Home. */
    private fun channelsPage(): PanelPage {
        val hidden = state.settings.hiddenChannels
        // Reading every feed app and the TV database can take seconds: never on the main thread.
        val all = channelList ?: run {
            if (!channelListLoading && !panel.crawling) {
                channelListLoading = true
                runLocal {
                    val list = AppChannels.all(applicationContext)
                    runOnUiThread { channelListLoading = false; channelList = list; panel.refresh() }
                }
            }
            emptyList()
        }
        return PanelPage(
            eyebrow = getString(R.string.customise_eyebrow),
            title = getString(R.string.channels_choose),
            items = all.map { (id, pkg, name) ->
                val app = apps.firstOrNull { it.packageName == pkg }
                PanelItem(name.ifBlank { app?.label ?: pkg }, meta = app?.label ?: pkg, art = app?.art, kind = ItemKind.TOGGLE, on = id !in hidden) {
                    updateSettings { it.copy(hiddenChannels = if (id in hidden) hidden - id else hidden + id) }
                    loadChannels()
                }
            },
            empty = getString(when {
                channelList == null -> R.string.channels_loading
                WatchNext.granted(this) -> R.string.channels_none
                else -> R.string.channels_no_permission
            }),
        )
    }

    internal fun showWatching(items: List<WatchItem>) {
        if (isDestroyed || items == watching) return
        watching = items
        if (!loaded) return
        val key = renderKey()
        if (key != renderedKey) {
            renderedKey = key
            renderShelves()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_LISTINGS) loadWatchNext()
        if (requestCode == REQUEST_NOTIFY && panel.isOpen) panel.refresh()
        if (::setup.isInitialized) setup.refresh()
    }

    /** Posters asked for, and when: a failed one is tried again after [ART_RETRY_MS], not on every render. */
    private val artAsked = HashMap<String, Long>()

    private fun loadWatchArt(pills: List<WatchCard>) {
        // Fetched since (another card, an earlier try): put it on the card now.
        pills.forEach { pill -> if (pill.showArt == null) WatchNext.cachedArt(pill.item)?.let { pill.setArt(it) } }
        val now = android.os.SystemClock.elapsedRealtime()
        val missing = pills.filter { pill ->
            val uri = pill.item.art ?: return@filter false
            if (!WatchNext.needsArt(pill.item)) return@filter false
            val last = artAsked[uri]
            if (last != null && now - last < ART_RETRY_MS) return@filter false
            artAsked[uri] = now
            true
        }
        if (missing.isEmpty()) return
        for (pill in missing) try {
            artLoader.execute {
                // Scrolled away or Home rebuilt while it waited: try again when it is shown.
                if (!pill.isAttachedToWindow) { pill.item.art?.let { uri -> runOnUiThread { artAsked.remove(uri) } }; return@execute }
                val bitmap = WatchNext.art(applicationContext, pill.item) ?: return@execute
                runOnUiThread {
                    pill.item.art?.let { artAsked.remove(it) }
                    if (!pill.isAttachedToWindow) return@runOnUiThread
                    pill.setArt(bitmap)
                    if (pill.isFocused) { updateInfo(pill); syncHero(pill) }
                }
            }
        } catch (_: RejectedExecutionException) { }
    }

    /** "Season 1 · Episode 6 — The Eye · 34 min left · done by 17:57". */
    private fun watchMeta(item: WatchItem): String {
        val parts = mutableListOf<String>()
        val info = state.settings.style.watch
        if (info.episode) item.longLine().takeIf { it.isNotEmpty() }?.let(parts::add)
        if (item.durationMs > 0 && item.remainingMs > 0) {
            val minutes = ((item.remainingMs + 59_999) / 60_000).toInt()
            // Each phrase holds together, so a long line breaks between them, never inside "12:59 AM".
            if (info.timeLeft) parts += getString(R.string.watch_left, minutes).replace(' ', '\u00A0')
            val done = android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(System.currentTimeMillis() + item.remainingMs))
            if (info.doneBy) parts += getString(R.string.watch_done_by, done).replace(' ', '\u00A0')
        }
        if (info.appName) item.packageName?.let { pkg -> apps.firstOrNull { it.packageName == pkg }?.label }?.let(parts::add)
        if (parts.isEmpty()) parts += getString(R.string.watch_resume)
        return parts.joinToString(" · ")
    }

    private fun resume(item: WatchItem) {
        val pkg = item.packageName
        if (pkg != null && AppLock.isLocked(this, pkg)) { askPin(apps.firstOrNull { it.packageName == pkg }?.label ?: item.title) { openWatch(item) }; return }
        openWatch(item)
    }

    private fun openWatch(item: WatchItem) {
        // Live TV's own cards: a channel plays in the chosen player; the last card opens the guide.
        if (item.intentUri == LiveTv.GUIDE_LINK) { openLiveGuide(); return }
        if (Scores.isCardLink(item.intentUri)) {
            Scores.gameForLink(this, item.intentUri!!)?.let { openGame(it) } ?: toast(getString(R.string.scores_gone))
            return
        }
        if (MediaRows.isCardLink(item.intentUri)) {
            if (!MediaRows.open(this, item.intentUri!!)) toast(getString(R.string.watch_cannot_open))
            return
        }
        if (LiveTv.isCardLink(item.intentUri)) {
            // Through playLive, so a channel whose group was locked after the card was made asks for the PIN.
            val ch = LiveTv.channelForLink(item.intentUri!!)
            if (ch == null) toast(getString(R.string.live_gone)) else playLive(ch.id)
            return
        }
        val intent = item.intent() ?: item.packageName?.let { packageManager.getLeanbackLaunchIntentForPackage(it) ?: packageManager.getLaunchIntentForPackage(it) }
        if (intent == null) {
            Toast.makeText(this, R.string.watch_cannot_open, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.watch_cannot_open, Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadWallpaper() {
        // Its own thread: on the network queue a cold start waited behind weather and feed
        // downloads, and Home showed a bare background for seconds (emulator: wallpaper at 8 s).
        Thread({
            val bitmap = WallpaperStore.load(applicationContext)
            runOnUiThread { if (!isDestroyed) { backdrop.wallpaper = bitmap; applyAccent() } }
        }, "core-wallpaper").start()
    }

    private fun applyWallpaper(bitmap: Bitmap?) {
        if (bitmap == null) {
            toast(getString(R.string.wallpaper_failed))
            return
        }
        backdrop.preview = null
        backdrop.wallpaper = bitmap
        lastSlideAt = System.currentTimeMillis()
        // A picture or a Core Builds wallpaper chosen by hand ends a plugin's slideshow.
        WallpaperPlugins.select(this, null)
        updateSettings { it.copy(backdrop = Backdrop.WALLPAPER) }
        applyAccent()
        toast(getString(R.string.wallpaper_set))
    }

    private fun wallpaperPage(): PanelPage {
        backdrop.preview = null
        val has = WallpaperStore.has(this)
        val items = buildList {
            if (has) add(PanelItem(getString(R.string.wallpaper_current), selected = state.settings.backdrop == Backdrop.WALLPAPER) {
                updateSettings { it.copy(backdrop = Backdrop.WALLPAPER) }
                if (backdrop.wallpaper == null) loadWallpaper()
            })
            add(PanelItem(getString(R.string.wallpaper_core), meta = getString(R.string.wallpaper_core_meta), kind = ItemKind.NAV) { panel.push { seriesPage() } })
            add(PanelItem(getString(R.string.wallpaper_pick), meta = getString(R.string.wallpaper_pick_meta)) { pickWallpaper() })
            val selectedPlugin = WallpaperPlugins.selected(this@LauncherActivity)
            WallpaperPlugins.list(this@LauncherActivity).forEachIndexed { i, plugin ->
                val chosen = plugin.component == selectedPlugin
                add(PanelItem(plugin.name, meta = getString(if (chosen) R.string.plugin_meta_chosen else R.string.plugin_meta),
                    selected = chosen && state.settings.backdrop == Backdrop.WALLPAPER,
                    section = getString(R.string.plugin_section).takeIf { i == 0 }) {
                    WallpaperPlugins.select(this@LauncherActivity, plugin.component)
                    pluginFetchedAt = 0L
                    pluginSlide(plugin.component, announce = true)
                })
                if (chosen && plugin.settings != null) add(PanelItem(getString(R.string.plugin_settings, plugin.name)) {
                    try { startActivity(Intent().setComponent(plugin.settings).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    catch (_: Exception) { toast(getString(R.string.qs_unavailable)) }
                })
            }
            if (has) add(PanelItem(getString(R.string.wallpaper_remove)) {
                WallpaperStore.clear(this@LauncherActivity)
                WallpaperPlugins.select(this@LauncherActivity, null)
                backdrop.wallpaper = null
                if (state.settings.backdrop == Backdrop.WALLPAPER) updateSettings { it.copy(backdrop = Backdrop.CORE_BUILDS) }
                panel.refresh(0)
            })
        }
        return PanelPage(getString(R.string.background_title).uppercase(), getString(R.string.wallpaper_title), items = items,
            footer = getString(R.string.wallpaper_footer))
    }

    private fun pickWallpaper() {
        val pick = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        if (!startPicker(pick, REQUEST_PICK_WALLPAPER, getString(R.string.wallpaper_pick))) toast(getString(R.string.wallpaper_no_picker))
    }

    /**
     * Opens a picker that can hand something back. Google TV ships a stub
     * (com.android.tv.frameworkpackagestubs) that answers GET_CONTENT and
     * OPEN_DOCUMENT with "not supported" and returns nothing; on the XGIMI it
     * sat in the wallpaper chooser beside File Manager+, and picking it (or a
     * default set to it) set no wallpaper. The stub is left out; one real
     * picker opens directly; only the stub returns false so the caller can say so.
     */
    private fun startPicker(pick: Intent, request: Int, title: String): Boolean = try {
        val all = packageManager.queryIntentActivities(pick, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
        // Android's photo picker answers */* too, since its image and video filter matches it, but
        // it can only return photos and videos: for anything else it hands over to the Files app.
        // Google TV has no Files app, so asking it for a backup or a font bounced between the
        // picker and Android's chooser, stacking 66 screens over Home in 5 s (0.9.2).
        val mediaOnly = pick.type?.let { it.startsWith("image/") || it.startsWith("video/") } != true
        val (stubs, real) = all.partition {
            it.activityInfo.packageName == PICKER_STUB || (mediaOnly && it.activityInfo.name.endsWith(".PhotoPickerGetContentActivity"))
        }
        when {
            // Only a stub, or nothing at all: nothing can return the file. The manifest's
            // <queries> makes every GET_CONTENT and OPEN_DOCUMENT handler visible, so an empty
            // list is real.
            real.isEmpty() -> false
            real.size == 1 -> {
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(pick).setClassName(real[0].activityInfo.packageName, real[0].activityInfo.name), request)
                true
            }
            else -> {
                val excluded = stubs.map { ComponentName(it.activityInfo.packageName, it.activityInfo.name) }.toTypedArray()
                @Suppress("DEPRECATION")
                startActivityForResult(Intent.createChooser(pick, title).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, excluded), request)
                true
            }
        }
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private fun seriesPage(): PanelPage {
        backdrop.preview = null
        val list = catalog
        if (list == null && !catalogLoading) {
            catalogLoading = true
            runNet {
                val loaded = WallpaperStore.catalog(applicationContext)
                runOnUiThread {
                    catalogLoading = false
                    catalog = loaded
                    if (!isDestroyed) panel.refresh(0)
                }
            }
        }
        val series = list.orEmpty().groupBy { it.series }
        return PanelPage(
            eyebrow = getString(R.string.wallpaper_title).uppercase(),
            title = getString(R.string.wallpaper_core),
            items = series.map { (name, walls) ->
                PanelItem(WallpaperStore.seriesLabel(name), value = walls.size.toString(), kind = ItemKind.NAV) { panel.push { wallsPage(name) } }
            },
            empty = getString(if (list == null) R.string.wallpaper_loading else R.string.wallpaper_offline),
        )
    }

    private fun wallsPage(series: String): PanelPage {
        val walls = catalog.orEmpty().filter { it.series == series }
        return PanelPage(
            eyebrow = getString(R.string.wallpaper_core).uppercase(),
            title = WallpaperStore.seriesLabel(series),
            body = getString(R.string.wallpaper_browse_body),
            items = walls.map { wall ->
                PanelItem(wall.name, onFocus = { previewWall(wall) }) {
                    toast(getString(R.string.wallpaper_downloading))
                    runNet {
                        val bitmap = WallpaperStore.importCore(applicationContext, wall)
                        runOnUiThread { if (!isDestroyed) applyWallpaper(bitmap) }
                    }
                }
            },
        )
    }

    // ---------------------------------------------------------------- core motion

    private var motionCatalog: List<MotionLoop>? = null
    private var motionLoading = false

    private fun motionPage(): PanelPage {
        if (!panel.crawling) backdrop.preview = null
        val list = motionCatalog
        if (list == null && !motionLoading) {
            motionLoading = true
            runNet {
                val loaded = CoreMotion.catalog(applicationContext)
                runOnUiThread {
                    motionLoading = false
                    motionCatalog = loaded
                    if (!isDestroyed && panel.isOpen) panel.refresh(0)
                }
            }
        }
        val current = CoreMotion.currentKey(this)
        val items = buildList {
            if (CoreMotion.has(this@LauncherActivity)) add(PanelItem(getString(R.string.motion_current), selected = state.settings.backdrop == Backdrop.MOTION) {
                updateSettings { it.copy(backdrop = Backdrop.MOTION) }
            })
            list.orEmpty().forEach { loop ->
                add(PanelItem(loop.title, meta = loop.group, selected = loop.key == current && state.settings.backdrop == Backdrop.MOTION,
                    onFocus = { previewLoop(loop) }) {
                    toast(getString(R.string.motion_downloading))
                    runNet {
                        val ok = CoreMotion.download(applicationContext, loop)
                        runOnUiThread {
                            if (isDestroyed) return@runOnUiThread
                            if (!ok) { toast(getString(R.string.wallpaper_failed)); return@runOnUiThread }
                            backdrop.preview = null
                            motion.play(null)
                            accentSource = null
                            updateSettings { it.copy(backdrop = Backdrop.MOTION) }
                            motion.play(CoreMotion.path(this@LauncherActivity))
                            toast(getString(R.string.motion_set))
                            if (panel.isOpen) panel.refresh()
                        }
                    }
                })
            }
        }
        return PanelPage(
            eyebrow = getString(R.string.background_title).uppercase(),
            title = getString(R.string.motion_title),
            body = getString(R.string.motion_body),
            items = items,
            empty = getString(if (list == null) R.string.wallpaper_loading else R.string.wallpaper_offline),
        )
    }

    private fun previewLoop(loop: MotionLoop) {
        previewKey = loop.key
        backdrop.postDelayed({
            if (previewKey != loop.key || !panel.isOpen) return@postDelayed
            runNet {
                val bitmap = CoreMotion.thumb(applicationContext, loop)
                runOnUiThread { if (previewKey == loop.key && panel.isOpen) backdrop.preview = bitmap }
            }
        }, 220)
    }

    /** Shows [wall]'s thumbnail behind the panel shortly after focus settles on it. */
    private fun previewWall(wall: CoreWallpaper) {
        previewKey = wall.key
        backdrop.postDelayed({
            if (previewKey != wall.key || !panel.isOpen) return@postDelayed
            runNet {
                val bitmap = WallpaperStore.thumb(applicationContext, wall)
                runOnUiThread { if (previewKey == wall.key && panel.isOpen) backdrop.preview = bitmap }
            }
        }, 220)
    }

    // ---------------------------------------------------------------- rows

    private fun rowName(kind: RowKind): String = if (MyRows.isMine(kind)) MyRows.get(this, kind)?.name ?: getString(R.string.my_row_default) else getString(when (kind) {
        RowKind.FAVOURITES -> R.string.row_favourites
        RowKind.CONTINUE -> R.string.row_continue
        RowKind.INPUTS -> R.string.row_inputs
        RowKind.RECENT -> R.string.row_recent
        RowKind.CHANNELS -> R.string.row_channels
        RowKind.ALL_APPS -> R.string.row_all_apps
        RowKind.MY_1, RowKind.MY_2, RowKind.MY_3, RowKind.MY_4, RowKind.MY_5, RowKind.MY_6 -> R.string.my_row_default
        RowKind.WIDGETS -> R.string.row_widgets
    })

    /** Where the rows sit and how they are spaced. Which rows, and their order, is one level down. */
    private fun rowsPage(): PanelPage {
        val s = state.settings
        val rowsOn = s.rowOrder.count { it != RowKind.WIDGETS && rowShown(it) }
        return page(getString(R.string.group_layout), listOfNotNull(
            PanelItem(getString(R.string.home_layout), value = homeLayoutLabel(s.homeLayout), meta = getString(R.string.home_layout_meta), kind = ItemKind.NAV) {
                panel.push { homeLayoutPage() }
            },
            PanelItem(getString(R.string.rows_shown), value = resources.getQuantityString(R.plurals.rows_count, rowsOn, rowsOn), meta = getString(R.string.rows_shown_meta), kind = ItemKind.NAV) {
                panel.push { rowsShownPage() }
            },
            PanelItem(getString(R.string.row_settings), meta = getString(R.string.row_settings_meta), kind = ItemKind.NAV) { panel.push { rowSettingsPage() } },
            cycle(getString(R.string.rows_place), RowsPlace.entries, s.rowsPlace, ::placeLabel, getString(R.string.rows_place_meta), default = HomeSettings().rowsPlace) { v ->
                updateSettings { it.copy(rowsPlace = v) }; panel.refresh()
            },
            cycle(getString(R.string.rows_align), RowsAlign.entries, s.rowsAlign, ::alignLabel, getString(R.string.rows_align_meta), default = HomeSettings().rowsAlign) { v -> updateSettings { it.copy(rowsAlign = v) } },
            cycle(getString(R.string.scroll_mode), ScrollMode.entries, s.scrollMode, { getString(if (it == ScrollMode.SNAP) R.string.scroll_snap else R.string.scroll_glide) },
                getString(R.string.scroll_mode_meta), default = HomeSettings().scrollMode) { v -> updateSettings { it.copy(scrollMode = v) } },
            cycle(getString(R.string.rows_above), RowsAbove.entries, s.rowsAbove, { getString(when (it) {
                RowsAbove.SHOW -> R.string.above_show
                RowsAbove.DIM -> R.string.above_dim
                RowsAbove.HIDE -> R.string.above_hide
            }) }, getString(R.string.rows_above_meta), default = HomeSettings().rowsAbove) { v -> updateSettings { it.copy(rowsAbove = v) }; updateChrome() },
            cycle(getString(R.string.edge_fade), EdgeFade.entries, s.edgeFade, { getString(when (it) {
                EdgeFade.OFF -> R.string.fade_off
                EdgeFade.SOFT -> R.string.fade_soft
                EdgeFade.LONG -> R.string.fade_long
            }) }, getString(R.string.edge_fade_meta), default = HomeSettings().edgeFade) { v -> updateSettings { it.copy(edgeFade = v) }; updateChrome() },
            toggle(getString(R.string.fade_bottom), s.fadeBottom, getString(R.string.fade_bottom_meta), default = HomeSettings().fadeBottom) { v -> updateSettings { it.copy(fadeBottom = v) }; shelves.invalidate() },
            slider(getString(R.string.rows_position), s.rowsTop, ROWS_TOP_MIN, ROWS_TOP_MAX, 2,
                getString(if (s.rowsPlace == RowsPlace.HEADLINE) R.string.rows_position_meta else R.string.rows_position_unused)) { v -> updateSettings { it.copy(rowsTop = v) } },
            slider(getString(R.string.rows_side), s.sideMargin, SIDE_MIN, SIDE_MAX, 1, getString(R.string.rows_side_meta)) { v -> updateSettings { it.copy(sideMargin = v) } },
            cycle(getString(R.string.rows_spacing), RowSpacing.entries, s.rowSpacing, ::spacingLabel, default = HomeSettings().rowSpacing) { v -> updateSettings { it.copy(rowSpacing = v) } },
            toggle(getString(R.string.rows_headline), s.showHeadline,
                if (s.showHeadline && !headlineFits(s)) getString(R.string.rows_headline_no_room) else null, default = HomeSettings().showHeadline) { v -> updateSettings { it.copy(showHeadline = v) } },
            toggle(getString(R.string.live_preview), s.livePreview, getString(R.string.live_preview_meta), default = HomeSettings().livePreview) { v ->
                updateSettings { it.copy(livePreview = v) }
                if (v) { recede(false); stage(true) } else { stage(false); recede(true) }
            },
            if (!s.showHeadline) null else toggle(getString(R.string.rows_hints), s.showHints, getString(R.string.rows_hints_meta),
                default = HomeSettings().showHints) { v -> updateSettings { it.copy(showHints = v) } },
            cycle(getString(R.string.rows_all_apps_layout), listOf(true, false), s.allAppsGrid,
                { grid -> getString(if (grid) R.string.rows_layout_grid else R.string.rows_layout_row) }, default = HomeSettings().allAppsGrid) { v -> updateSettings { it.copy(allAppsGrid = v) } },
            if (!s.allAppsGrid) null else cycle(getString(R.string.rows_frosted_grid), GridPanel.entries, s.gridPanel, { getString(when (it) {
                GridPanel.NONE -> R.string.grid_panel_none
                GridPanel.GLASS -> R.string.grid_panel_glass
                GridPanel.CLEAR -> R.string.grid_panel_clear
            }) }, getString(R.string.rows_frosted_grid_meta), default = HomeSettings().gridPanel) { v -> updateSettings { it.copy(gridPanel = v) } },
            PanelItem(getString(R.string.rows_reset_layout)) {
                updateSettings { it.copy(rowsTop = ROWS_TOP_DEFAULT, sideMargin = SIDE_DEFAULT, showHeadline = true, rowSpacing = RowSpacing.STANDARD,
                    rowsPlace = RowsPlace.HEADLINE, rowsAlign = RowsAlign.LEFT, scrollMode = ScrollMode.SNAP, rowsAbove = RowsAbove.SHOW,
                    edgeFade = EdgeFade.SOFT, fadeBottom = true) }
            },
        ))
    }

    private fun rowsShownPage(): PanelPage {
        val s = state.settings
        // Widgets first: they sit above all the rows, not among them.
        return page(getString(R.string.rows_shown), listOf(
            toggle(getString(R.string.row_widgets), s.showWidgets, getString(R.string.row_widgets_meta), default = HomeSettings().showWidgets) { v -> updateSettings { it.copy(showWidgets = v) } }
                .copy(section = getString(R.string.row_widgets)),
            PanelItem(getString(R.string.widgets_choose), meta = getString(R.string.widgets_choose_meta), kind = ItemKind.NAV,
                value = s.widgets.size.toString()) { panel.push { widgetsPage() } },
            cycle(getString(R.string.widget_place), WidgetPlace.entries, s.widgetPlace, ::widgetPlaceLabel, default = HomeSettings().widgetPlace) { v -> updateSettings { it.copy(widgetPlace = v) } },
            hubLookItem(s),
            PanelItem(getString(R.string.rows_order), meta = getString(R.string.rows_order_meta), kind = ItemKind.NAV,
                section = getString(R.string.section_rows)) { panel.push { rowOrderPage() } },
        ) + myRowItems() + folderItems() + listOf(
            toggle(getString(R.string.row_favourites), s.showFavourites, default = HomeSettings().showFavourites) { v -> updateSettings { it.copy(showFavourites = v) } },
            toggle(getString(R.string.row_continue), s.showContinue, default = HomeSettings().showContinue) { v ->
                // Turning it back on is the way to be asked for TV listings again (the hint says so).
                if (v) { askedForListings = false; getSharedPreferences(ASKED_FILE, MODE_PRIVATE).edit().remove(KEY_LISTINGS_ASKED).apply() }
                updateSettings { it.copy(showContinue = v) }
                if (v) loadWatchNext()
            },
            toggle(getString(R.string.row_inputs), s.showInputs, default = HomeSettings().showInputs) { v -> updateSettings { it.copy(showInputs = v) } },
            toggle(getString(R.string.row_recent), s.showRecents, default = HomeSettings().showRecents) { v -> updateSettings { it.copy(showRecents = v) } },
            toggle(getString(R.string.row_channels), s.showChannels, getString(R.string.row_channels_meta), default = HomeSettings().showChannels) { v -> updateSettings { it.copy(showChannels = v) } },
            PanelItem(getString(R.string.channels_choose), meta = getString(R.string.channels_choose_meta), kind = ItemKind.NAV) { if (!panel.crawling) channelList = null; panel.push { channelsPage() } },
            toggle(getString(R.string.setting_media_rows), s.mediaRows, getString(R.string.setting_media_rows_meta), default = HomeSettings().mediaRows) { v -> updateSettings { it.copy(mediaRows = v) } },
            toggle(getString(R.string.row_all_apps), s.showAllApps, default = HomeSettings().showAllApps) { v -> updateSettings { it.copy(showAllApps = v) } },
            toggle(getString(R.string.setting_row_titles), RowKind.entries.any { s.style.row(it).title }, getString(R.string.setting_row_titles_meta)) { v ->
                updateStyle { st -> RowKind.entries.fold(st) { acc, k -> acc.withRow(k, acc.row(k).copy(title = v)) } }
            },
        ))
    }

    /** Which widgets the Widgets row holds: one switch each, in the row's order. */
    private fun widgetsPage(): PanelPage {
        val chosen = state.settings.widgets
        val order = chosen + WidgetKind.entries.filter { it !in chosen }
        return page(getString(R.string.widgets_choose), order.map { kind ->
            toggle(Widgets.name(this, kind), kind in chosen) { v ->
                updateSettings { s -> s.copy(widgets = if (v) (s.widgets + kind).distinct() else s.widgets - kind) }
            }
        } + androidWidgetItems(), body = getString(R.string.widgets_choose_meta))
    }

    /** Rows on Home: each of the user's own rows, then New row while there is a free slot. */
    private fun myRowItems(): List<PanelItem> {
        val rows = MyRows.all(this)
        val section = getString(R.string.my_rows_section)
        val items = rows.mapIndexed { i, row ->
            PanelItem(row.name, value = resources.getQuantityString(R.plurals.my_row_apps, row.apps.size, row.apps.size),
                kind = ItemKind.NAV, section = if (i == 0) section else null) { panel.push { myRowPage(row.kind) } }
        }
        val add = if (rows.size < MyRows.KINDS.size) PanelItem(getString(R.string.my_row_new), meta = getString(R.string.my_row_new_meta),
            section = if (rows.isEmpty()) section else null) {
            askRowName(null) { name ->
                val row = MyRows.create(applicationContext, name) ?: return@askRowName
                // In under Favourites, where a row of picked apps is expected; Row order moves it.
                updateSettings { s ->
                    val order = s.rowOrder - row.kind
                    val at = (order.indexOf(RowKind.FAVOURITES) + 1).coerceIn(0, order.size)
                    s.copy(rowOrder = order.take(at) + row.kind + order.drop(at))
                }
                panel.push { myRowAppsPage(row.kind) }
            }
        } else null
        return items + listOfNotNull(add)
    }

    private var deleteArmed: RowKind? = null

    private fun myRowPage(kind: RowKind): PanelPage {
        val row = MyRows.get(this, kind) ?: return page(getString(R.string.my_row_default), emptyList())
        return page(row.name, listOf(
            PanelItem(getString(R.string.my_row_apps_title), value = resources.getQuantityString(R.plurals.my_row_apps, row.apps.size, row.apps.size),
                meta = getString(R.string.my_row_apps_meta), kind = ItemKind.NAV) { panel.push { myRowAppsPage(kind) } },
            PanelItem(getString(R.string.my_row_rename), value = row.name) {
                askRowName(row.name) { name ->
                    MyRows.save(applicationContext, row.copy(name = name))
                    renderedKey = null
                    renderShelves()
                    panel.refresh()
                }
            },
            PanelItem(getString(R.string.row_settings), meta = getString(R.string.row_settings_meta), kind = ItemKind.NAV) { panel.push { rowStylePage(kind) } },
            PanelItem(getString(R.string.my_row_delete),
                meta = getString(if (deleteArmed == kind) R.string.my_row_delete_confirm else R.string.my_row_delete_meta)) {
                if (deleteArmed != kind) {
                    deleteArmed = kind
                    panel.refresh()
                } else {
                    deleteArmed = null
                    MyRows.delete(applicationContext, kind)
                    updateSettings { it.copy(rowOrder = it.rowOrder - kind) }
                    toast(getString(R.string.toast_row_removed, row.name))
                    panel.back()
                }
            },
        ))
    }

    /** The row's apps first, in order (OK takes one out), then every app A to Z (OK adds it at the end). */
    private fun myRowAppsPage(kind: RowKind): PanelPage {
        val row = MyRows.get(this, kind) ?: return page(getString(R.string.my_row_default), emptyList())
        val pickable = apps.filterNot { state.settings.hideSystem && it.utility }
        val byPackage = pickable.associateBy { it.packageName }
        val inRow = row.apps.mapNotNull { byPackage[it] }
        val items = ArrayList<PanelItem>()
        fun flip(app: LaunchableApp, fromRow: Boolean) {
            val at = panel.focusedIndex
            val adding = app.packageName !in row.apps
            MyRows.toggle(applicationContext, kind, app.packageName)
            renderedKey = null
            renderShelves()
            panel.refresh(if (fromRow) at else at + if (adding) 1 else -1)
        }
        inRow.forEachIndexed { i, app ->
            items += PanelItem(app.label, art = app.art, selected = true,
                section = if (i == 0) getString(R.string.my_row_in_row, inRow.size) else null) { flip(app, fromRow = true) }
        }
        pickable.sortedBy { it.label.lowercase(Locale.getDefault()) }.forEachIndexed { i, app ->
            val inIt = app.packageName in row.apps
            items += PanelItem(app.label, meta = if (inIt) getString(R.string.my_row_in_state) else null, art = app.art, selected = inIt,
                section = if (i == 0) getString(R.string.my_row_all_apps) else null) { flip(app, fromRow = false) }
        }
        return PanelPage(eyebrow = getString(R.string.customise_eyebrow), title = row.name, body = getString(R.string.my_row_apps_body), items = items)
    }

    // ---------------------------------------------------------------- folders

    private fun folderCard(folder: Folder, kind: RowKind): FolderCard {
        val custom = state.customArt[Folders.key(folder)]
        return FolderCard(this, folder, folderApps(folder), kind, custom?.let { inputArt(it) }, state.settings.showNames).apply {
            setOnClickListener { openFolder(this) }
            setOnLongClickListener { openFolderOptions(this); true }
            setOnFocusChangeListener { view, focused -> onCardFocus(view as FocusCard, focused) }
        }
    }

    private fun openFolder(card: FolderCard) {
        lastCard = card.kind to Folders.key(card.folder)
        val folder = Folders.get(this, card.folder.id) ?: return
        folderOverlay.open(folder, folderApps(folder), plateFor(RowKind.ALL_APPS), card)
    }

    /** After a folder changed: Home redraws, and an open folder shows what it holds now. */
    private fun foldersChanged(focusPkg: String? = null) {
        renderedKey = null
        renderShelves()
        val open = folderOverlay.folder ?: return
        val folder = Folders.get(this, open.id)
        val shown = folder?.let { folderApps(it) }.orEmpty()
        val card = navRows.flatMap { it.cards }.firstOrNull { it is FolderCard && it.folder.id == open.id }
        folderOverlay.retarget(card)
        // The last app out: the folder closes and its card, now empty, keeps focus.
        if (folder == null || shown.isEmpty()) {
            folderOverlay.close()
            card?.let { lastCard = it.kind to cardKey(it) }
        }
        else folderOverlay.open(folder, shown, plateFor(RowKind.ALL_APPS), card, focusPkg)
    }

    private fun openFolderOptions(card: FolderCard) {
        lastCard = card.kind to Folders.key(card.folder)
        openPanel { folderPage(card.folder.id) }
    }

    /** Hold OK on an app inside a folder. */
    private fun openFolderAppOptions(app: LaunchableApp, folder: Folder) {
        openPanel {
            PanelPage(
                eyebrow = getString(R.string.folder_eyebrow),
                title = app.label,
                body = folder.name,
                items = listOf(
                    PanelItem(getString(R.string.option_open)) { panel.close(); folderOverlay.close(); launchApp(app) },
                    PanelItem(getString(R.string.folder_remove_app), meta = getString(R.string.folder_remove_app_meta, folder.name)) {
                        Folders.remove(applicationContext, folder.id, app.packageName)
                        foldersChanged()
                        panel.close()
                        refocus(RowKind.ALL_APPS to Folders.key(folder))
                    },
                    PanelItem(getString(R.string.folder_option_add), meta = getString(R.string.folder_move_meta), kind = ItemKind.NAV) { folderPickFrom = RowKind.ALL_APPS to Folders.key(folder); panel.push { folderPickPage(app) } },
                    PanelItem(getString(R.string.option_hide), meta = getString(R.string.option_hide_meta)) {
                        setHidden(app, true, announce = true)
                        foldersChanged()
                        panel.close()
                        refocus(RowKind.ALL_APPS to Folders.key(folder))
                    },
                    PanelItem(getString(R.string.option_app_info), meta = getString(R.string.option_app_info_meta)) { panel.close(); folderOverlay.close(); openAppInfo(app) },
                ),
            )
        }
    }

    /** Which folder [app] goes in: a new one, one of the folders, or none. */
    private fun folderPickPage(app: LaunchableApp): PanelPage {
        val current = Folders.of(this, app.packageName)
        val items = ArrayList<PanelItem>()
        items += PanelItem(getString(R.string.folder_new), meta = getString(R.string.folder_new_with_meta)) {
            askRowName(null, R.string.folder_new, R.string.folder_rename, R.string.folder_name_hint, R.string.folder_default) { name ->
                val folder = Folders.create(applicationContext, name, app.packageName)
                if (folder == null) { toast(getString(R.string.folder_save_failed)); return@askRowName }
                toast(getString(R.string.folder_added, app.label, folder.name))
                afterFolderPick(app, folder)
            }
        }
        Folders.all(this).forEach { f ->
            items += PanelItem(f.name, value = resources.getQuantityString(R.plurals.folder_count, folderApps(f).size, folderApps(f).size), selected = f.id == current?.id) {
                if (f.id != current?.id && Folders.add(applicationContext, f.id, app.packageName) == null) { panel.close(); toast(getString(R.string.folder_save_failed)); return@PanelItem }
                toast(getString(R.string.folder_added, app.label, f.name))
                afterFolderPick(app, f)
            }
        }
        if (current != null) items += PanelItem(getString(R.string.folder_none), meta = getString(R.string.folder_none_meta)) {
            Folders.remove(applicationContext, current.id, app.packageName)
            afterFolderPick(app, null)
        }
        return PanelPage(eyebrow = getString(R.string.folder_eyebrow), title = getString(R.string.folder_pick_title, app.label), items = items)
    }

    /**
     * Home redraws first, then the panel closes, so focus goes to a card that exists: the
     * folder's card when the app left All apps for it, else the card the options came from.
     */
    private fun afterFolderPick(app: LaunchableApp, folder: Folder?) {
        var target = folderPickFrom
        if (target == RowKind.ALL_APPS to app.packageName && folder != null) target = RowKind.ALL_APPS to Folders.key(folder)
        foldersChanged()
        panel.close()
        refocus(target)
    }

    /** The card whose options led to the folder picker: where focus goes back after a pick. */
    private var folderPickFrom: Pair<RowKind, String?>? = null

    /**
     * After a panel closed over a Home that redrew: focus [target] once it is laid out (or the
     * open folder's card). Home's own pick can land elsewhere, since a widget may have taken
     * focus while the panel swapped pages.
     */
    private fun refocus(target: Pair<RowKind, String?>?) {
        if (target != null) lastCard = target
        window.decorView.post {
            if (panel.isOpen) return@post
            val view = if (folderOverlay.isOpen) folderOverlay.focusTarget() else cardFor(target)
            view?.requestFocus()
            (view as? FocusCard)?.takeIf { !folderOverlay.isOpen }?.let { revealCard(it) }
        }
    }

    /** Customise › Rows: the folders under My rows, and a new one. */
    private fun folderItems(): List<PanelItem> {
        val section = getString(R.string.folders_section)
        val folders = Folders.all(this)
        val items = folders.mapIndexed { i, f ->
            PanelItem(f.name, value = resources.getQuantityString(R.plurals.folder_count, folderApps(f).size, folderApps(f).size),
                kind = ItemKind.NAV, section = if (i == 0) section else null) { panel.push { folderPage(f.id) } }
        }
        val add = PanelItem(getString(R.string.folder_new), meta = getString(R.string.folder_new_meta), section = if (folders.isEmpty()) section else null) {
            askRowName(null, R.string.folder_new, R.string.folder_rename, R.string.folder_name_hint, R.string.folder_default) { name ->
                val folder = Folders.create(applicationContext, name)
                if (folder == null) { toast(getString(R.string.folder_save_failed)); return@askRowName }
                foldersChanged()
                panel.push { folderAppsPage(folder.id) }
            }
        }
        return items + add
    }

    private var folderDeleteArmed: String? = null

    /** One folder's editor: open, apps, name, artwork, delete. */
    private fun folderPage(id: String): PanelPage {
        val f = Folders.get(this, id) ?: return page(getString(R.string.folder_default), emptyList())
        val n = folderApps(f).size
        return PanelPage(eyebrow = getString(R.string.folder_eyebrow), title = f.name, body = resources.getQuantityString(R.plurals.folder_count, n, n), items = listOf(
            PanelItem(getString(R.string.option_open)) {
                panel.close()
                (navRows.flatMap { it.cards }.firstOrNull { it is FolderCard && it.folder.id == id } as? FolderCard)?.let { openFolder(it) }
            },
            PanelItem(getString(R.string.folder_apps), value = resources.getQuantityString(R.plurals.folder_count, n, n),
                meta = getString(R.string.folder_apps_meta), kind = ItemKind.NAV) { panel.push { folderAppsPage(id) } },
            PanelItem(getString(R.string.folder_rename), value = f.name) {
                askRowName(f.name, R.string.folder_new, R.string.folder_rename, R.string.folder_name_hint, R.string.folder_default) { name ->
                    Folders.rename(applicationContext, id, name)
                    foldersChanged()
                    panel.refresh()
                }
            },
            PanelItem(getString(R.string.option_change_artwork),
                meta = getString(if (Folders.key(f) in state.customArt) R.string.option_artwork_custom else R.string.folder_artwork_default),
                kind = ItemKind.NAV) { openFolderArtPicker(f) },
            PanelItem(getString(R.string.folder_delete),
                meta = getString(if (folderDeleteArmed == id) R.string.folder_delete_confirm else R.string.folder_delete_meta)) {
                if (folderDeleteArmed != id) {
                    folderDeleteArmed = id
                    panel.refresh()
                } else {
                    folderDeleteArmed = null
                    Folders.delete(applicationContext, id)
                    setFolderArt(f, null, quiet = true)
                    toast(getString(R.string.folder_deleted, f.name))
                    foldersChanged()
                    panel.back()
                }
            },
        ))
    }

    /** The folder's apps first (OK takes one out), then every app A to Z (OK puts it in, out of any other folder). */
    private fun folderAppsPage(id: String): PanelPage {
        val f = Folders.get(this, id) ?: return page(getString(R.string.folder_default), emptyList())
        val pickable = apps.filterNot { state.settings.hideSystem && it.utility }
        val byPackage = pickable.associateBy { it.packageName }
        val inside = f.members.mapNotNull { byPackage[it] }
        val items = ArrayList<PanelItem>()
        fun flip(app: LaunchableApp, fromFolder: Boolean) {
            val at = panel.focusedIndex
            val adding = app.packageName !in f.members
            if (adding) Folders.add(applicationContext, id, app.packageName) else Folders.remove(applicationContext, id, app.packageName)
            foldersChanged()
            panel.refresh(if (fromFolder) at else at + if (adding) 1 else -1)
        }
        inside.forEachIndexed { i, app ->
            items += PanelItem(app.label, art = app.art, selected = true,
                meta = if (app.packageName in state.hidden) getString(R.string.folder_app_hidden) else null,
                section = if (i == 0) getString(R.string.folder_in_folder, inside.size) else null) { flip(app, fromFolder = true) }
        }
        pickable.sortedBy { it.label.lowercase(Locale.getDefault()) }.forEachIndexed { i, app ->
            val other = Folders.of(this, app.packageName)?.takeIf { it.id != id }
            val inIt = app.packageName in f.members
            items += PanelItem(app.label, meta = when {
                inIt -> getString(R.string.my_row_in_state)
                other != null -> getString(R.string.folder_in_other, other.name)
                else -> null
            }, art = app.art, selected = inIt, section = if (i == 0) getString(R.string.my_row_all_apps) else null) { flip(app, fromFolder = false) }
        }
        return PanelPage(eyebrow = getString(R.string.folder_eyebrow), title = f.name, body = getString(R.string.folder_apps_body), items = items)
    }

    /** Default (the four-icon mosaic), each icon pack's browser, or a picture from the TV's storage. */
    private fun openFolderArtPicker(folder: Folder) {
        if (panel.crawling) throw SidePanel.CrawlStop
        val key = Folders.key(folder)
        val current = state.customArt[key]
        try {
            appLoader.execute {
                val browsable = packs.filter { info ->
                    packageManager.queryActivities(Intent(CustomArtStore.PICK_ICON_ACTION).setPackage(info.packageName)).isNotEmpty()
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed || !panel.isOpen) return@runOnUiThread
                    panel.push {
                        val items = ArrayList<PanelItem>()
                        items += PanelItem(getString(R.string.art_default), meta = getString(R.string.folder_artwork_default), selected = current == null) {
                            setFolderArt(folder, null)
                        }
                        for (info in browsable) {
                            items += PanelItem(getString(R.string.art_browse, packLabel(info)), meta = getString(R.string.art_browse_meta)) {
                                pendingArtApp = key
                                try {
                                    @Suppress("DEPRECATION")
                                    startActivityForResult(Intent(CustomArtStore.PICK_ICON_ACTION).setPackage(info.packageName), REQUEST_PICK_ICON)
                                } catch (_: ActivityNotFoundException) {
                                    pendingArtApp = null
                                    toast(getString(R.string.art_browse_failed, packLabel(info)))
                                }
                            }
                        }
                        items += PanelItem(getString(R.string.art_image), meta = getString(R.string.input_icon_image_meta), selected = current is CustomArt.Image) {
                            pendingArtApp = key
                            if (!startPicker(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQUEST_PICK_IMAGE, getString(R.string.wallpaper_pick))) {
                                pendingArtApp = null
                                toast(getString(R.string.art_no_image_picker))
                            }
                        }
                        PanelPage(eyebrow = getString(R.string.folder_eyebrow), title = getString(R.string.art_title, folder.name), items = items)
                    }
                }
            }
        } catch (_: RejectedExecutionException) { }
    }

    private fun setFolderArt(folder: Folder, art: CustomArt?, quiet: Boolean = false) {
        val key = Folders.key(folder)
        val previous = LauncherPreferences.setCustomArt(applicationContext, key, art)
        if (!quiet && panel.isOpen) panel.close()
        if (previous == art) return
        CustomArtStore.discard(applicationContext, previous)
        previous?.let { inputArtCache.remove(it.stored()) }
        state = state.copy(customArt = if (art == null) state.customArt - key else state.customArt + (key to art))
        if (!quiet) toast(getString(if (art == null) R.string.toast_artwork_default else R.string.toast_artwork_custom, folder.name))
        renderedKey = null
        renderShelves()
        // Back from a pack's icon browser, the refresh onResume started read the artwork before
        // this was saved and would put the old one back; a refresh after the save wins.
        refreshApps()
    }

    /** One line of text for a row's name; [done] gets it cleaned and never blank. */
    private fun askRowName(
        current: String?,
        newTitle: Int = R.string.my_row_new,
        renameTitle: Int = R.string.my_row_rename,
        hintText: Int = R.string.my_row_name_hint,
        fallback: Int = R.string.my_row_default,
        done: (String) -> Unit,
    ) {
        val field = android.widget.EditText(this).apply {
            setText(current.orEmpty())
            setSelection(text.length)
            hint = getString(hintText)
            isSingleLine = true
            filters = arrayOf(android.text.InputFilter.LengthFilter(MyRows.NAME_MAX))
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        }
        val box = FrameLayout(this).apply { setPadding(dp(24), dp(8), dp(24), 0); addView(field) }
        val dialog = android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(if (current == null) newTitle else renameTitle)
            .setView(box)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        fun keep() {
            if (!dialog.isShowing) return
            val typed = field.text.toString().ifBlank { getString(fallback) }
            dialog.dismiss()
            recorded(getString(if (current == null) newTitle else renameTitle)) { done(MyRows.clean(typed)) }
        }
        // Once per press: the editor reports both key down and key up.
        field.setOnEditorActionListener { _, _, event -> if (event == null || event.action == KeyEvent.ACTION_DOWN) keep(); true }
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener { keep() }
            field.requestFocus()
        }
        showCut(dialog)
    }

    /** The row being carried on the Row order page, or null. */
    private var carrying: RowKind? = null

    /**
     * Projectivy's way: OK picks a row up, Up and Down carry it, OK puts it
     * down. The home behind the panel re-orders live.
     */
    private fun rowOrderPage(): PanelPage = PanelPage(
        eyebrow = getString(R.string.setting_rows).uppercase(),
        title = getString(R.string.rows_order),
        body = getString(if (carrying == null) R.string.rows_order_body else R.string.rows_order_carrying),
        // Widgets sit above all the rows, so they have no place in this order.
        items = state.settings.rowOrder.filter { it != RowKind.WIDGETS }.mapIndexed { index, kind ->
            val held = carrying == kind
            PanelItem(
                "${index + 1}   ${rowName(kind)}",
                value = if (held) "▲▼" else null,
                selected = held,
                meta = if (rowShown(kind)) null else getString(R.string.rows_order_hidden),
                onDirection = { direction ->
                    if (carrying != kind) false
                    else {
                        val step = when (direction) { View.FOCUS_UP -> -1; View.FOCUS_DOWN -> 1; else -> 0 }
                        val order = state.settings.rowOrder.filter { it != RowKind.WIDGETS }.toMutableList()
                        val from = order.indexOf(kind)
                        val to = from + step
                        if (step != 0 && to in order.indices) {
                            order.removeAt(from)
                            order.add(to, kind)
                            updateSettings { it.copy(rowOrder = listOf(RowKind.WIDGETS) + order) }
                            panel.refresh(to)
                        }
                        true
                    }
                },
            ) {
                carrying = if (carrying == kind) null else kind
                panel.refresh(index)
            }
        },
    )

    // ---------------------------------------------------------------- quick settings customisation

    private fun updateQs(change: (QsConfig) -> QsConfig) {
        QsConfig.write(applicationContext, change(QsConfig.read(applicationContext)))
        panel.refresh()
    }

    private fun qsSizeLabel(size: QsSize) = getString(when (size) {
        QsSize.SMALL -> R.string.qs_size_small
        QsSize.MEDIUM -> R.string.qs_size_medium
        QsSize.LARGE -> R.string.qs_size_large
    })

    private fun qsTileName(tile: QsTile) = getString(when (tile) {
        QsTile.VOLUME -> R.string.qs_tile_volume
        QsTile.INPUTS -> R.string.qs_inputs
        QsTile.PICTURE -> R.string.qs_picture
        QsTile.SOUND -> R.string.qs_sound
        QsTile.CORE_EQ -> R.string.qs_core_eq
        QsTile.KEYSTONE -> R.string.qs_keystone
        QsTile.NETWORK -> R.string.qs_network
        QsTile.BLUETOOTH -> R.string.qs_bluetooth
        QsTile.STATS -> R.string.qs_stats
        QsTile.ACCESSIBILITY -> R.string.qs_accessibility
        QsTile.DATE_TIME -> R.string.qs_date_time
        QsTile.ALL_SETTINGS -> R.string.qs_all_settings
        QsTile.CUSTOMISE -> R.string.customise
        QsTile.THEME -> R.string.qs_theme
        QsTile.SWITCHER -> R.string.switcher_tile
        QsTile.ASSISTANT -> R.string.shortcut_gemini
    })

    private fun qsPage(): PanelPage {
        val c = QsConfig.read(this)
        return PanelPage(
            eyebrow = getString(R.string.customise_eyebrow),
            title = getString(R.string.qs_setting),
            items = listOf(
                PanelItem(
                    getString(R.string.qs_size),
                    value = "\u25C0  ${qsSizeLabel(c.size)}  \u25B6",
                    onDirection = { d ->
                        val step = when (d) { View.FOCUS_LEFT -> -1; View.FOCUS_RIGHT -> 1; else -> 0 }
                        if (step == 0) false else {
                            val next = QsSize.entries[(c.size.ordinal + step).coerceIn(0, QsSize.entries.lastIndex)]
                            updateQs { it.copy(size = next) }
                            true
                        }
                    },
                ) { updateQs { it.copy(size = QsSize.entries[(c.size.ordinal + 1) % QsSize.entries.size]) } },
                PanelItem(getString(R.string.qs_fit), value = getString(if (c.fit) R.string.qs_fit_card else R.string.qs_fit_full)) { updateQs { it.copy(fit = !it.fit) } },
                PanelItem(getString(R.string.qs_clock), kind = ItemKind.TOGGLE, on = c.clock) { updateQs { it.copy(clock = !it.clock) } },
                PanelItem(getString(R.string.qs_sections), kind = ItemKind.TOGGLE, on = c.sections) { updateQs { it.copy(sections = !it.sections) } },
                PanelItem(getString(R.string.qs_tiles), value = "${c.shown.size} / ${QsTile.entries.size}", kind = ItemKind.NAV) { panel.push { qsTilesPage() } },
                PanelItem(getString(R.string.qs_tile_order), meta = getString(R.string.rows_order_meta), kind = ItemKind.NAV) { panel.push { qsOrderPage() } },
                PanelItem(getString(R.string.qs_try), meta = getString(R.string.qs_try_meta)) {
                    panel.close(); openQuickSettings()
                },
            ),
        )
    }

    private fun qsTilesPage(): PanelPage {
        val c = QsConfig.read(this)
        return PanelPage(
            eyebrow = getString(R.string.qs_setting).uppercase(),
            title = getString(R.string.qs_tiles),
            body = getString(R.string.qs_tiles_body),
            items = c.order.map { tile ->
                val on = tile !in c.hidden
                PanelItem(qsTileName(tile), kind = ItemKind.TOGGLE, on = on) {
                    updateQs { it.copy(hidden = if (on) it.hidden + tile else it.hidden - tile) }
                }
            },
        )
    }

    private var carryingTile: QsTile? = null

    private fun qsOrderPage(): PanelPage {
        val c = QsConfig.read(this)
        return PanelPage(
            eyebrow = getString(R.string.qs_setting).uppercase(),
            title = getString(R.string.qs_tile_order),
            body = getString(if (carryingTile == null) R.string.rows_order_body else R.string.rows_order_carrying),
            items = c.order.mapIndexed { index, tile ->
                val held = carryingTile == tile
                PanelItem(
                    "${index + 1}   ${qsTileName(tile)}",
                    value = if (held) "\u25B2\u25BC" else null,
                    selected = held,
                    meta = if (tile in c.hidden) getString(R.string.rows_order_hidden) else null,
                    onDirection = { d ->
                        if (carryingTile != tile) false else {
                            val step = when (d) { View.FOCUS_UP -> -1; View.FOCUS_DOWN -> 1; else -> 0 }
                            val order = c.order.toMutableList()
                            val to = index + step
                            if (step != 0 && to in order.indices) {
                                order.removeAt(index)
                                order.add(to, tile)
                                updateQs { it.copy(order = order) }
                                panel.refresh(to)
                            }
                            true
                        }
                    },
                ) {
                    carryingTile = if (held) null else tile
                    panel.refresh(index)
                }
            },
        )
    }

    /** A look and the row alignment it is drawn for: Depth centres its rows, and leaving it puts them back on the left. */
    private fun withLook(s: HomeSettings, theme: LauncherTheme): HomeSettings = s.copy(theme = theme, rowsAlign = when {
        theme == LauncherTheme.APPLE_TV -> RowsAlign.CENTRE
        s.theme == LauncherTheme.APPLE_TV && s.rowsAlign == RowsAlign.CENTRE -> RowsAlign.LEFT
        else -> s.rowsAlign
    })

    private fun shapeLabel(shape: CardShape) = getString(when (shape) {
        CardShape.LOOK -> R.string.shape_look
        CardShape.HEX_CUT -> R.string.shape_hex
        CardShape.ROUNDED -> R.string.shape_rounded
        CardShape.SHARP -> R.string.shape_sharp
        CardShape.GLASS -> R.string.shape_glass
        CardShape.NONE -> R.string.shape_none
    })

    private fun themeLabel(theme: LauncherTheme) = getString(when (theme) {
        LauncherTheme.CORE -> R.string.theme_core
        LauncherTheme.GOOGLE_TV -> R.string.theme_google
        LauncherTheme.APPLE_TV -> R.string.theme_apple
        LauncherTheme.MINIMAL -> R.string.theme_minimal
        LauncherTheme.CLASSIC -> R.string.theme_classic
    })

    private fun themeMeta(theme: LauncherTheme) = getString(when (theme) {
        LauncherTheme.CORE -> R.string.theme_core_meta
        LauncherTheme.GOOGLE_TV -> R.string.theme_google_meta
        LauncherTheme.APPLE_TV -> R.string.theme_apple_meta
        LauncherTheme.MINIMAL -> R.string.theme_minimal_meta
        LauncherTheme.CLASSIC -> R.string.theme_classic_meta
    })

    /** Focusing a theme previews it on the home behind the panel; OK keeps it, Back returns to the saved one. */
    private fun themePage(): PanelPage = choicePage(
        getString(R.string.setting_theme),
        LauncherTheme.entries.map { theme ->
            PanelItem(themeLabel(theme), meta = themeMeta(theme), selected = (previewBase ?: state.settings).theme == theme,
                onFocus = { preview { withLook(it, theme) } }) {
                updateSettings { withLook(it, theme) }
            }
        },
    )

    private fun plateLabel(plate: IconPlate) = getString(when (plate) {
        IconPlate.SOLID -> R.string.plate_solid
        IconPlate.GLASS -> R.string.plate_glass
        IconPlate.NONE -> R.string.plate_none
        IconPlate.LOGO -> R.string.plate_logo
    })

    private fun rowShown(kind: RowKind): Boolean = when (kind) {
        RowKind.FAVOURITES -> state.settings.showFavourites
        RowKind.CONTINUE -> state.settings.showContinue
        RowKind.INPUTS -> state.settings.showInputs
        RowKind.RECENT -> state.settings.showRecents
        RowKind.CHANNELS -> state.settings.showChannels
        RowKind.ALL_APPS -> state.settings.showAllApps
        RowKind.MY_1, RowKind.MY_2, RowKind.MY_3, RowKind.MY_4, RowKind.MY_5, RowKind.MY_6 -> MyRows.get(this, kind)?.apps?.isNotEmpty() == true
        RowKind.WIDGETS -> state.settings.showWidgets && state.settings.widgets.isNotEmpty()
    }

    /** A Left/Right slider row: the value steps by [step] between [min] and [max], live. */
    private fun slider(title: String, value: Int, min: Int, max: Int, step: Int, meta: String, label: (Int) -> String = { "$it%" }, set: (Int) -> Unit): PanelItem =
        PanelItem(
            title,
            meta = meta,
            value = label(value),
            kind = ItemKind.SLIDER,
            level = if (max > min) (value - min).toFloat() / (max - min) else 0f,
            onDirection = { direction ->
                val delta = when (direction) { View.FOCUS_LEFT -> -step; View.FOCUS_RIGHT -> step; else -> 0 }
                if (delta == 0) false else {
                    val next = (value + delta).coerceIn(min, max)
                    if (next != value) set(next)
                    true
                }
            },
        ) { }

    private fun headlineFits(s: HomeSettings): Boolean =
        resources.configuration.screenHeightDp * s.rowsTop / 100 - (SAFE_Y + TOP_BAR_DP + 16) >= MIN_INFO_DP

    private fun placeLabel(place: RowsPlace) = getString(when (place) {
        RowsPlace.HEADLINE -> R.string.place_headline
        RowsPlace.FILL -> R.string.place_fill
        RowsPlace.BOTTOM -> R.string.place_bottom
        RowsPlace.SPLIT -> R.string.place_split
    })

    private fun alignLabel(align: RowsAlign) = getString(when (align) {
        RowsAlign.LEFT -> R.string.align_left
        RowsAlign.CENTRE -> R.string.align_centre
        RowsAlign.RIGHT -> R.string.align_right
    })

    private fun spacingLabel(spacing: RowSpacing) = getString(when (spacing) {
        RowSpacing.TIGHT -> R.string.spacing_tight
        RowSpacing.STANDARD -> R.string.spacing_standard
        RowSpacing.ROOMY -> R.string.spacing_roomy
    })

    private fun spacingPage(): PanelPage = choicePage(
        getString(R.string.rows_spacing),
        RowSpacing.entries.map { spacing ->
            PanelItem(spacingLabel(spacing), selected = (previewBase ?: state.settings).rowSpacing == spacing, onFocus = { preview { it.copy(rowSpacing = spacing) } }) {
                updateSettings { it.copy(rowSpacing = spacing) }
            }
        },
    )

    private fun dimPage(): PanelPage = choicePage(
        getString(R.string.dim_title),
        Dim.entries.map { level ->
            PanelItem(dimLabel(level), selected = (previewBase ?: state.settings).dim == level, onFocus = { preview { it.copy(dim = level) } }) {
                updateSettings { it.copy(dim = level) }
            }
        },
    )

    private fun cardSizePage(): PanelPage = choicePage(
        getString(R.string.card_size_title),
        CardSize.entries.map { size ->
            PanelItem(cardSizeLabel(size), meta = cardSizeMeta(size), selected = state.settings.cardSize == size) {
                updateSettings { it.copy(cardSize = size) }
            }
        },
    )

    /** Core's own language, apart from the TV's: Android 13 and later keep it per app. */
    private fun languageItems(): List<PanelItem> {
        if (android.os.Build.VERSION.SDK_INT < 33) return emptyList()
        val now = CoreLanguage.current(this)
        return listOf(PanelItem(getString(R.string.language_title), meta = getString(R.string.language_meta), kind = ItemKind.NAV,
            value = now?.let { CoreLanguage.name(it) } ?: getString(R.string.language_tv)) { panel.push { languagePage() } })
    }

    private fun languagePage(): PanelPage {
        val now = CoreLanguage.current(this)
        return choicePage(getString(R.string.language_title),
            listOf(PanelItem(getString(R.string.language_tv), selected = now == null) { CoreLanguage.set(this, null) }) +
                CoreLanguage.TAGS.map { tag -> PanelItem(CoreLanguage.name(tag), selected = now == tag) { CoreLanguage.set(this, tag) } })
    }

    private fun choicePage(title: String, items: List<PanelItem>) =
        PanelPage(eyebrow = getString(R.string.customise_eyebrow), title = title, items = items)

    /**
     * Adding apps, after Niagara: your favourites pinned at the top in their
     * order, then every app A to Z under big letters, with a letter rail beside
     * the list. Left / Right jump a letter; OK adds or takes away, and the row
     * you are on stays under focus as the favourites above it grow or shrink.
     */
    private fun openFavouritesPicker(asRoot: Boolean) {
        val collator = java.text.Collator.getInstance(Locale.getDefault()).apply { strength = java.text.Collator.PRIMARY }
        fun letterOf(label: String): Char {
            val c = java.text.Normalizer.normalize(label.trim().take(1), java.text.Normalizer.Form.NFD).firstOrNull()?.uppercaseChar() ?: '#'
            return if (c in 'A'..'Z') c else '#'
        }
        val page = {
            val pickable = apps.filterNot { state.settings.hideSystem && it.utility }
            val byPackage = pickable.associateBy { it.packageName }
            val favourites = state.favourites.mapNotNull { byPackage[it] }
            val sorted = pickable.sortedWith { a, b -> collator.compare(a.label, b.label) }
            val items = ArrayList<PanelItem>()
            fun toggle(app: LaunchableApp, inFavourites: Boolean) {
                val adding = app.packageName !in state.favourites
                val at = panel.focusedIndex
                setFavourite(app, adding, announce = false)
                // The favourites section sits above the A–Z list: a row in the list moves with it.
                panel.refresh(if (inFavourites) at else at + if (adding) 1 else -1)
            }
            favourites.forEachIndexed { i, app ->
                items += PanelItem(app.label, art = app.art, selected = true, letter = '\u2605',
                    section = if (i == 0) getString(R.string.favourites_pinned, favourites.size) else null) { toggle(app, inFavourites = true) }
            }
            var last: Char? = null
            for (app in sorted) {
                val letter = letterOf(app.label)
                val favourite = app.packageName in state.favourites
                items += PanelItem(
                    app.label,
                    meta = if (favourite) getString(R.string.favourite_state_on) else null,
                    art = app.art,
                    selected = favourite,
                    letter = letter,
                    section = if (letter != last) letter.toString() else null,
                ) { toggle(app, inFavourites = false) }
                last = letter
            }
            PanelPage(
                eyebrow = getString(R.string.customise_eyebrow),
                title = getString(R.string.favourites_title),
                body = getString(R.string.favourites_body_rail),
                items = items,
                rail = true,
            )
        }
        if (asRoot) openPanel(page) else panel.push(page)
    }

    // ---------------------------------------------------------------- custom artwork

    private fun customArtCount(): Int = state.customArt.keys.count { key -> key.startsWith(INPUT_ART) || Folders.isFolderKey(key) || apps.any { it.packageName == key } }

    // ---------------------------------------------------------------- input icons

    private fun inputArtKey(input: HdmiInput) = INPUT_ART + input.id

    /** Decoded input icons, by stored choice: the Inputs row redraws often and a picture need only be read once. */
    private val inputArtCache = HashMap<String, android.graphics.drawable.Drawable?>()

    private fun inputArt(art: CustomArt) = inputArtCache.getOrPut(art.stored()) { CustomArtStore.load(this, art) }

    private fun openInputOptions(card: InputCard) {
        lastCard = card.kind to card.input.id
        val input = card.input
        openPanel {
            PanelPage(
                eyebrow = getString(R.string.options_eyebrow),
                title = input.label,
                body = input.device ?: getString(R.string.qs_input_meta),
                items = listOf(
                    PanelItem(getString(R.string.input_switch)) { panel.close(); switchInput(input) },
                    PanelItem(getString(R.string.input_name), value = if (input.named) input.label else null,
                        meta = getString(R.string.input_name_meta, TvInputs.portLabel(input))) {
                        askInputName(input)
                    },
                    PanelItem(getString(R.string.input_change_icon),
                        meta = getString(if (inputArtKey(input) in state.customArt) R.string.option_artwork_custom else R.string.option_artwork_default),
                        kind = ItemKind.NAV) { openInputArtPicker(input) },
                    PanelItem(getString(R.string.row_settings), value = rowName(card.kind), meta = getString(R.string.option_row_settings_meta),
                        kind = ItemKind.NAV) { panel.push { rowStylePage(card.kind) } },
                    removeRowItem(card.kind),
                    lockItem(AppLock.inputKey(input.id), input.label),
                ),
            )
        }
    }

    /** Names an input after what is plugged into it; a blank name puts the port's own back. */
    private fun askInputName(input: HdmiInput) {
        val field = android.widget.EditText(this).apply {
            setText(if (input.named) input.label else "")
            setSelection(text.length)
            hint = getString(R.string.input_name_hint)
            isSingleLine = true
            filters = arrayOf(android.text.InputFilter.LengthFilter(24))
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        }
        val box = FrameLayout(this).apply { setPadding(dp(24), dp(8), dp(24), 0); addView(field) }
        val dialog = android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(getString(R.string.input_name_title, TvInputs.portLabel(input)))
            .setMessage(R.string.input_name_message)
            .setView(box)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        fun keep() {
            if (!dialog.isShowing) return
            dialog.dismiss()
            TvInputs.setName(applicationContext, input.id, field.text.toString())
            panel.close()
            renderedKey = null
            renderShelves()
        }
        field.setOnEditorActionListener { _, _, event -> if (event == null || event.action == KeyEvent.ACTION_DOWN) keep(); true }
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener { keep() }
            field.requestFocus()
        }
        showCut(dialog)
    }

    /** Core's own glyphs, then each icon pack's browser, then a picture from the TV's storage. */
    private fun openInputArtPicker(input: HdmiInput) {
        if (panel.crawling) throw SidePanel.CrawlStop
        val key = inputArtKey(input)
        val current = state.customArt[key]
        val glyphs = listOf(
            R.string.input_icon_console to "qs_game",
            R.string.input_icon_hdmi to "qs_input",
            R.string.input_icon_screen to "qs_picture",
            R.string.input_icon_sound to "qs_volume",
        )
        try {
            appLoader.execute {
                val browsable = packs.filter { info ->
                    packageManager.queryActivities(Intent(CustomArtStore.PICK_ICON_ACTION).setPackage(info.packageName)).isNotEmpty()
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed || !panel.isOpen) return@runOnUiThread
                    panel.push {
                        val items = ArrayList<PanelItem>()
                        items += PanelItem(getString(R.string.art_default), meta = getString(R.string.input_icon_default_meta), selected = current == null) {
                            setInputArt(input, null)
                        }
                        for ((label, name) in glyphs) {
                            val choice = CustomArt.PackResource(packageName, name)
                            items += PanelItem(getString(label), meta = getString(R.string.input_icon_glyph_meta), selected = current == choice) {
                                setInputArt(input, choice)
                            }
                        }
                        for (info in browsable) {
                            items += PanelItem(getString(R.string.art_browse, packLabel(info)), meta = getString(R.string.art_browse_meta)) {
                                pendingArtApp = key
                                try {
                                    @Suppress("DEPRECATION")
                                    startActivityForResult(Intent(CustomArtStore.PICK_ICON_ACTION).setPackage(info.packageName), REQUEST_PICK_ICON)
                                } catch (_: ActivityNotFoundException) {
                                    pendingArtApp = null
                                    toast(getString(R.string.art_browse_failed, packLabel(info)))
                                }
                            }
                        }
                        items += PanelItem(getString(R.string.art_image), meta = getString(R.string.input_icon_image_meta), selected = current is CustomArt.Image) {
                            pendingArtApp = key
                            if (!startPicker(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQUEST_PICK_IMAGE, getString(R.string.wallpaper_pick))) {
                                pendingArtApp = null
                                toast(getString(R.string.art_no_image_picker))
                            }
                        }
                        PanelPage(
                            eyebrow = getString(R.string.options_eyebrow),
                            title = getString(R.string.art_title, input.label),
                            body = getString(R.string.input_icon_body),
                            items = items,
                        )
                    }
                }
            }
        } catch (_: RejectedExecutionException) { }
    }

    private fun setInputArt(input: HdmiInput, art: CustomArt?) {
        val key = inputArtKey(input)
        val previous = LauncherPreferences.setCustomArt(applicationContext, key, art)
        if (panel.isOpen) panel.close()
        if (previous == art) return
        CustomArtStore.discard(applicationContext, previous)
        previous?.let { inputArtCache.remove(it.stored()) }
        state = state.copy(customArt = if (art == null) state.customArt - key else state.customArt + (key to art))
        toast(getString(if (art == null) R.string.toast_artwork_default else R.string.toast_artwork_custom, input.label))
        renderShelves()
        refreshApps() // see setFolderArt: outlasts the refresh onResume started before the save
    }

    /**
     * Artwork for one app. The packs' own suggestions for it (the Core Builds
     * banner and glyph, say) apply in one press; Browse opens a pack's icon
     * browser; an image comes from the TV's storage; Default undoes the pick.
     * Packs are read off the main thread before the page opens.
     */
    private fun openArtworkPicker(app: LaunchableApp, fromList: Boolean = false) {
        val spec = artSpec(state.settings)
        try {
            appLoader.execute {
                val choices = packs.mapNotNull { info ->
                    val pack = IconPacks.load(applicationContext, info.packageName) ?: return@mapNotNull null
                    val suggestions = pack.namesFor(app.packageName).take(MAX_SUGGESTIONS).mapNotNull { name ->
                        pack.drawable(name)?.let { drawable ->
                            Triple(info, name, CardArtFactory.create(spec, drawable, { null }, { drawable }))
                        }
                    }
                    val browsable = packageManager.queryActivities(Intent(CustomArtStore.PICK_ICON_ACTION).setPackage(info.packageName)).isNotEmpty()
                    Triple(info, suggestions, browsable)
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed || !panel.isOpen) return@runOnUiThread
                    panel.push { artworkPickerPage(app, choices, fromList) }
                }
            }
        } catch (_: RejectedExecutionException) {
            // Finishing; nothing to open.
        }
    }

    private fun artworkPickerPage(
        app: LaunchableApp,
        choices: List<Triple<IconPackInfo, List<Triple<IconPackInfo, String, CardArt>>, Boolean>>,
        fromList: Boolean = false,
    ): PanelPage {
        val current = state.customArt[app.packageName]
        val items = ArrayList<PanelItem>()
        items += PanelItem(getString(R.string.art_default), meta = getString(R.string.art_default_meta), selected = current == null) {
            setCustomArt(app, null, stay = fromList)
        }
        for ((info, suggestions, _) in choices) {
            for ((pack, name, art) in suggestions) {
                val choice = CustomArt.PackResource(pack.packageName, name)
                items += PanelItem(packLabel(info), meta = getString(R.string.art_suggestion_meta), art = art, selected = current == choice) {
                    setCustomArt(app, choice, stay = fromList)
                }
            }
        }
        for ((info, _, browsable) in choices) {
            if (!browsable) continue
            items += PanelItem(getString(R.string.art_browse, packLabel(info)), meta = getString(R.string.art_browse_meta)) {
                pendingArtApp = app.packageName
                try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(Intent(CustomArtStore.PICK_ICON_ACTION).setPackage(info.packageName), REQUEST_PICK_ICON)
                } catch (_: ActivityNotFoundException) {
                    pendingArtApp = null
                    toast(getString(R.string.art_browse_failed, packLabel(info)))
                }
            }
        }
        items += PanelItem(
            getString(R.string.art_image),
            meta = getString(R.string.art_image_meta),
            selected = current is CustomArt.Image,
        ) {
            pendingArtApp = app.packageName
            if (!startPicker(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQUEST_PICK_IMAGE, getString(R.string.wallpaper_pick))) {
                pendingArtApp = null
                toast(getString(R.string.art_no_image_picker))
            }
        }
        return PanelPage(
            eyebrow = getString(R.string.options_eyebrow),
            title = getString(R.string.art_title, app.label),
            body = getString(R.string.art_body),
            items = items,
        )
    }

    @Deprecated("Activity results without AndroidX; this launcher has no AndroidX dependency.")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQUEST_WIDGET_BIND || requestCode == REQUEST_WIDGET_CONFIGURE) {
            super.onActivityResult(requestCode, resultCode, data)
            // The id Core kept, else the one the bind and setup screens hand back with their answer.
            val id = pendingWidget.takeIf { it >= 0 }
                ?: data?.getIntExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, -1) ?: -1
            pendingWidget = id
            when {
                id < 0 -> Unit
                resultCode != RESULT_OK -> dropPendingWidget()
                requestCode == REQUEST_WIDGET_BIND -> configureWidget(id)
                else -> placeWidget(id)
            }
            return
        }
        if (requestCode == REQUEST_PICK_FONT) {
            super.onActivityResult(requestCode, resultCode, data)
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) importFont(uri) else pendingFont = null
            return
        }
        if (requestCode == REQUEST_LOOK) {
            super.onActivityResult(requestCode, resultCode, data)
            data?.data?.takeIf { resultCode == RESULT_OK }?.let { uri -> applyLook(LauncherBackup.read(applicationContext, uri)) }
            return
        }
        if (requestCode == REQUEST_RESTORE) {
            super.onActivityResult(requestCode, resultCode, data)
            data?.data?.takeIf { resultCode == RESULT_OK }?.let { uri -> applyBackup(LauncherBackup.read(applicationContext, uri)) }
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK_WALLPAPER) {
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) runNet {
                val bitmap = WallpaperStore.importUri(applicationContext, uri)
                runOnUiThread { if (!isDestroyed) applyWallpaper(bitmap) }
            }
            return
        }
        if (requestCode != REQUEST_PICK_ICON && requestCode != REQUEST_PICK_IMAGE) return
        val packageName = pendingArtApp ?: return
        pendingArtApp = null
        if (resultCode != RESULT_OK) return
        val uri = data?.data
        if (Folders.isFolderKey(packageName)) {
            val folder = Folders.get(this, Folders.idOf(packageName)) ?: return
            try {
                appLoader.execute {
                    val art = if (requestCode == REQUEST_PICK_IMAGE) uri?.let { CustomArtStore.importImage(applicationContext, it, "folder") }
                        else CustomArtStore.fromPickResult(applicationContext, data, "folder")
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (art == null) toast(getString(if (requestCode == REQUEST_PICK_IMAGE) R.string.art_image_failed else R.string.art_nothing_returned))
                        else { setFolderArt(folder, art); refocus(artFrom) }
                    }
                }
            } catch (_: RejectedExecutionException) { }
            return
        }
        if (packageName.startsWith(INPUT_ART)) {
            val input = TvInputs.hdmi(this).firstOrNull { inputArtKey(it) == packageName } ?: return
            try {
                appLoader.execute {
                    val art = if (requestCode == REQUEST_PICK_IMAGE) uri?.let { CustomArtStore.importImage(applicationContext, it, "input") }
                        else CustomArtStore.fromPickResult(applicationContext, data, "input")
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (art == null) toast(getString(if (requestCode == REQUEST_PICK_IMAGE) R.string.art_image_failed else R.string.art_nothing_returned))
                        else { setInputArt(input, art); refocus(artFrom) }
                    }
                }
            } catch (_: RejectedExecutionException) { }
            return
        }
        val app = apps.firstOrNull { it.packageName == packageName } ?: return
        try {
            appLoader.execute {
                // Decoding and saving an image is disk work; keep it off the main thread.
                val art = when (requestCode) {
                    REQUEST_PICK_IMAGE -> uri?.let { CustomArtStore.importImage(applicationContext, it, packageName) }
                    else -> CustomArtStore.fromPickResult(applicationContext, data, packageName)
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (art == null) {
                        toast(getString(if (requestCode == REQUEST_PICK_IMAGE) R.string.art_image_failed else R.string.art_nothing_returned))
                    } else {
                        setCustomArt(app, art)
                        refocus(artFrom)
                    }
                }
            }
        } catch (_: RejectedExecutionException) {
            // Finishing; the choice is dropped.
        }
    }

    /** Saves (or with null, clears) [app]'s artwork, deletes an image it replaced, and redraws. */
    /** [stay]: picked from Artwork's list of apps, so the panel goes back to that list for the next one. */
    private fun setCustomArt(app: LaunchableApp, art: CustomArt?, stay: Boolean = false) {
        fun leave() { if (panel.isOpen) { if (stay) { panel.back(); panel.refresh() } else panel.close() } }
        val previous = LauncherPreferences.setCustomArt(applicationContext, app.packageName, art)
        if (previous == art) {
            leave()
            return
        }
        CustomArtStore.discard(applicationContext, previous)
        state = state.copy(customArt = if (art == null) state.customArt - app.packageName else state.customArt + (app.packageName to art))
        leave()
        toast(getString(if (art == null) R.string.toast_artwork_default else R.string.toast_artwork_custom, app.label))
        refreshApps()
    }

    private fun customArtPage(): PanelPage {
        val custom = apps.filter { it.packageName in state.customArt }
        val inputs = TvInputs.hdmi(this).filter { inputArtKey(it) in state.customArt }
        return PanelPage(
            eyebrow = getString(R.string.customise_eyebrow),
            title = getString(R.string.custom_art_title),
            body = getString(R.string.custom_art_body),
            items = (if (custom.size < 2) emptyList() else listOf(
                PanelItem(getString(R.string.custom_art_reset_all), meta = resources.getQuantityString(R.plurals.custom_art_reset_all_meta, custom.size, custom.size)) {
                    showCut(android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle(R.string.custom_art_reset_all)
                        .setMessage(resources.getQuantityString(R.plurals.custom_art_reset_all_confirm, custom.size, custom.size))
                        .setPositiveButton(R.string.custom_art_reset_all_ok) { _, _ -> resetAppArt(custom) }
                        .setNegativeButton(android.R.string.cancel, null)
                        .create())
                },
            )) + inputs.map { input ->
                PanelItem(input.label, value = getString(R.string.custom_art_state)) { setInputArt(input, null); panel.push { customArtPage() } }
            } + custom.map { app ->
                PanelItem(app.label, value = getString(R.string.custom_art_state), art = app.art) {
                    LauncherPreferences.setCustomArt(applicationContext, app.packageName, null)
                        ?.let { CustomArtStore.discard(applicationContext, it) }
                    state = state.copy(customArt = state.customArt - app.packageName)
                    panel.refresh()
                    refreshApps()
                }
            },
            empty = getString(R.string.custom_art_empty),
        )
    }

    /** Every app in [list] back to its default artwork, in one go. */
    private fun resetAppArt(list: List<LaunchableApp>) {
        for (app in list) LauncherPreferences.setCustomArt(applicationContext, app.packageName, null)?.let { CustomArtStore.discard(applicationContext, it) }
        state = state.copy(customArt = state.customArt - list.map { it.packageName }.toSet())
        toast(resources.getQuantityString(R.plurals.custom_art_reset_done, list.size, list.size))
        if (panel.isOpen) panel.refresh()
        refreshApps()
    }

    private fun hiddenPage(): PanelPage {
        val hidden = apps.filter { it.packageName in state.hidden }
        return PanelPage(
            eyebrow = getString(R.string.customise_eyebrow),
            title = getString(R.string.hidden_title),
            body = getString(R.string.hidden_body),
            items = hidden.map { app ->
                PanelItem(app.label, value = getString(R.string.hidden_state), art = app.art) {
                    setHidden(app, false, announce = false)
                    panel.refresh()
                }
            },
            empty = getString(R.string.hidden_empty),
        )
    }

    private fun onOff(value: Boolean) = getString(if (value) R.string.value_on else R.string.value_off)

    private fun backgroundLabel(mode: Backdrop) = getString(when (mode) {
        Backdrop.WALLPAPER -> R.string.background_wallpaper
        Backdrop.FOCUSED_APP -> R.string.background_focused
        Backdrop.CORE_BUILDS -> R.string.background_core
        Backdrop.VOID -> R.string.background_void
        Backdrop.MOTION -> R.string.background_motion
    })

    private fun backgroundMeta(mode: Backdrop) = getString(when (mode) {
        Backdrop.WALLPAPER -> R.string.background_wallpaper_meta
        Backdrop.FOCUSED_APP -> R.string.background_focused_meta
        Backdrop.CORE_BUILDS -> R.string.background_core_meta
        Backdrop.VOID -> R.string.background_void_meta
        Backdrop.MOTION -> R.string.background_motion_meta
    })

    private fun dimLabel(level: Dim) = getString(when (level) {
        Dim.LIGHT -> R.string.dim_light
        Dim.MEDIUM -> R.string.dim_medium
        Dim.STRONG -> R.string.dim_strong
    })

    private fun cardSizeLabel(size: CardSize) = getString(when (size) {
        CardSize.COMPACT -> R.string.card_size_compact
        CardSize.STANDARD -> R.string.card_size_standard
        CardSize.LARGE -> R.string.card_size_large
    })

    private fun cardSizeMeta(size: CardSize) = getString(when (size) {
        CardSize.COMPACT -> R.string.card_size_compact_meta
        CardSize.STANDARD -> R.string.card_size_standard_meta
        CardSize.LARGE -> R.string.card_size_large_meta
    })

    internal companion object {
        /** What Undo puts back: one person's settings and the list of profiles. */
        val UNDO_FILES = SettingsSnapshot.FILES + Profiles.FILE + IdleTidy.FILE
        /** Cover comes away by itself after this, in case the app never shows. */
        const val COVER_GIVE_UP_MS = 4000L
        /** A poster that did not arrive is asked for again after this long. */
        const val ART_RETRY_MS = 30_000L
        /** Card art is rendered at no more than 1080p's pixels per dp. */
        const val ART_MAX_DENSITY = 2f
        val WEATHER_BACKOFF_MS = longArrayOf(60_000L, 5 * 60_000L, 30 * 60_000L)
        /** The rundown's place among the setup steps (Customise › System opens it on its own). */
        /** The tour is setup's last step; open() clamps this to it, however many steps come before. */
        const val SETUP_TOUR = Int.MAX_VALUE
        /** Just past the rows' gentle rise on return from an app (riseRows: 380 ms). */
        private const val RESUME_LOADS_DELAY_MS = 400L
        private const val REQUEST_LISTINGS = 44
        private const val KEY_LISTINGS_ASKED = "listings_asked"
        /** Not the settings file: Core Keys reloads that one on every write. */
        private const val ASKED_FILE = "launcher_asked"
        private const val REQUEST_RESTORE = 45
        private const val REQUEST_LOOK = 46
        private const val REQUEST_NOTIFY = 48
        private const val REQUEST_WIDGET_BIND = 49
        private const val REQUEST_WIDGET_CONFIGURE = 50
        private const val PILL_H_DP = 64
        /** The TV overscan-safe margins: 48dp at the sides, 27dp top and bottom. */
        const val EXTRA_OPEN_CUSTOMISE = "tv.corebuilds.launcher.OPEN_CUSTOMISE"
        const val PREVIEW_MARGIN_DP = 24
        const val PREVIEW_TAG = "live_preview"
        /** The last look, carried across a rebuild of Home to fade out over the new one. */
        private var fadeFrom: android.graphics.Bitmap? = null
        const val EXTRA_OPEN_SWITCHER = "tv.corebuilds.launcher.OPEN_SWITCHER"
        const val EXTRA_OPEN_LIVE = "tv.corebuilds.launcher.OPEN_LIVE"
        /** Core Line: OK on a game Live TV cannot play opens its full board. */
        const val EXTRA_PANEL_PATH = "tv.corebuilds.launcher.PANEL_PATH"
        const val EXTRA_PANEL_TITLES = "tv.corebuilds.launcher.PANEL_TITLES"
        const val EXTRA_SETUP_STEP = "tv.corebuilds.launcher.SETUP_STEP"
        const val SAFE_X = 48
        const val SAFE_Y = 27
        /** Tag prefix of the spacer above each row (Move up or down the screen). */
        const val GAP_TAG = "gap:"
        const val SPLIT_TAG = "split"
        const val GRID_PANEL_TAG = "grid_panel"
        const val GLANCE_TAG = "glance"
        const val CLOCK_TAG = "top_clock"
        /** How far the frosted all-apps panel reaches past the cards on each side. */
        const val FROST_PAD_DP = 20
        /** Space between the lowest free widget and the rows under it. */
        const val WIDGET_CLEAR_DP = 4
        const val TOP_BAR_DP = 54
        const val MIN_INFO_DP = 96
        /** The compact headline under the widget hub: the title on one line and its meta line. */
        const val HUB_INFO_DP = 76
        /** From the hub's widgets to the headline: past the hairline under them. */
        const val HUB_LINE_CLEAR_DP = 18
        /** Narrower than this, the headline steps aside for the widgets beside it. */
        const val MIN_INFO_W_DP = 220
        /** The headline's text height before it has been measured. */
        const val HEADLINE_TEXT_DP = 150
        /** The hero needs this much height between the top bar and the row, or it stays away. */
        const val HERO_MIN_DP = 150
        const val INFO_WIDTH_DP = 540
        const val SHELVES_TOP_DP = 292
        const val INFO_TOP_DP = SAFE_Y + TOP_BAR_DP + 8
        /** The band at the shelves' top where a row scrolled up fades out. */
        const val FADE_DP = 24
        const val ROW_GAP_DP = 6
        /** Room around each row of cards for the 1.1x focus lift and its ring. */
        const val CARD_PAD_DP = 12
        const val REQUEST_PICK_ICON = 41
        const val REQUEST_PICK_IMAGE = 42
        const val REQUEST_PICK_WALLPAPER = 43
        /** Google TV's "not supported" stand-in for a file picker. */
        const val PICKER_STUB = "com.android.tv.frameworkpackagestubs"
        const val REQUEST_PICK_FONT = 47
        const val STATE_PENDING_ART_APP = "pending_art_app"
        const val STATE_PENDING_WIDGET = "pending_widget"
        /** Input icons share the custom-art store, keyed by the input's id under this prefix. */
        const val INPUT_ART = "input:"
        /** At most this many suggestions per pack for one app: banner, glyph and an alternate. */
        const val MAX_SUGGESTIONS = 3
        const val TITLE_MAX_SP = 34f
        const val TITLE_MIN_SP = 24f
    }
}
