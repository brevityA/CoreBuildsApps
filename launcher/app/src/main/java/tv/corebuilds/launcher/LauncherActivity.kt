package tv.corebuilds.launcher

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
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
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
    internal class NavRow(val kind: RowKind, val anchor: View, val cards: MutableList<FocusCard>, val scroller: HorizontalScrollView?,
        /** Set when the row is an app's section: its tabs, over the cards. */
        val section: SectionView? = null)

    internal val appLoader = java.util.concurrent.ThreadPoolExecutor(1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS, java.util.concurrent.LinkedBlockingQueue())

    /** True until a catalog scan is drawn, and while a cache write or artwork job is queued or running (tests wait on it). */
    internal val loaderBusy get() = scanning || appLoader.activeCount > 0 || appLoader.queue.isNotEmpty()

    internal var apps = emptyList<LaunchableApp>()
    internal var state = HomeState(emptyList(), emptySet(), emptyList(), HomeSettings())
    internal var packs = emptyList<IconPackInfo>()
    internal var activePack: IconPackInfo? = null
    internal var renderedKey: String? = null
    internal var loaded = false
    private var scanning = false
    private var rescanRequested = false
    internal var userInteracted = false
    internal var resetArmed = false
    internal var speedUpArmed = false
    /** The app whose artwork a pack browser or the image picker is choosing, across the round trip. */
    internal var pendingArtApp: String? = null
        set(value) {
            field = value
            // The card whose options opened the browser: focus goes back to it with the new art,
            // not to Home's first card (a widget can take focus while Core is in the background).
            if (value != null) artFrom = lastCard
        }
    private var artFrom: Pair<RowKind, String?>? = null

    internal lateinit var backdrop: BackdropView
    internal lateinit var topBar: LinearLayout
    private lateinit var clockColumn: LinearLayout
    private lateinit var clockTime: TextView
    private lateinit var clockDate: TextView
    private lateinit var weatherText: TextView
    private lateinit var brandRow: LinearLayout
    private lateinit var topCentre: LinearLayout
    /** The wordmark, the right-hand column and the status capsule: moved about when the top bar changes place. */
    private lateinit var topBrand: LinearLayout
    internal lateinit var brandMark: CoreMark
    private lateinit var brandText: TextView
    /** The wallpaper colour the logo is tinted with, or null for Core's own colours. */
    private var brandTint: Int? = null
    private lateinit var topRight: LinearLayout
    private lateinit var topCapsule: View
    /** Free widgets float here, over the rows and under Customise. */
    internal lateinit var widgetLayer: FrameLayout
    internal lateinit var hubBackdrop: HubBackdrop

    /** A placement in progress: a widget, the top bar or a row's height, moved with the arrows; OK keeps it, Back puts it back. */
    private sealed class Placing {
        class Widget(val card: WidgetCard, val start: WidgetSpot, var spot: WidgetSpot, var resizing: Boolean = false) : Placing()
        class Bar(val start: TopBarPlace, var place: TopBarPlace) : Placing()
        class RowGap(val kind: RowKind, val start: Int, var gap: Int) : Placing()
        /** [kind] null: every row without a size of its own. */
        class Size(val kind: RowKind?, val start: Int, var scale: Int) : Placing()
    }
    private var placing: Placing? = null
    private lateinit var statusCapsule: LinearLayout
    internal var weatherShown: Weather? = null
    /** Core's screensaver over Home. */
    internal val saver = SaverHost(this)
    /** The small screensaver in Customise's live preview, while its page is open. */
    internal var saverPreview: SaverView? = null
    internal var homeRoot: HomeRoot? = null
    internal val onScreen get() = !paused
    private lateinit var nowText: TextView
    internal lateinit var statusIcons: StatusIcons
    internal lateinit var motion: MotionView
    internal lateinit var live: LiveView
    internal val ticker = android.os.Handler(android.os.Looper.getMainLooper())
    internal var lastSlideAt = 0L
    internal var nowPlaying: NowPlaying? = null
    internal lateinit var customiseButton: View
    internal lateinit var quickButton: View
    internal lateinit var bellButton: BellButton
    /** The bell opened the panel: closing it goes back there. */
    internal var bellOpened = false
    internal var bellAsked = false
    internal lateinit var searchButton: View
    internal lateinit var profileButton: ProfileButton
    /** Over Home while TV time is up, and what it says. */
    internal var kidsLock: android.app.Dialog? = null
    internal var kidsLockFor: Pair<KidsLimits.Why, Long>? = null
    /** The phone link's code, while it shows, and the small sign that the link is on ([PhoneLink]). */
    internal var phoneCode: android.app.Dialog? = null
    /** The look gallery: its list being read, a look being put on, and the picture of the look in focus. */
    internal var galleryLoading = false
    internal var galleryAskedAt = 0L
    internal var wearing = false
    internal var lookPicture: ImageView? = null
    internal var phoneSign: View? = null
    private val phoneHome = PhoneHomeOf(this)
    internal val isMoving get() = moving != null
    internal lateinit var quick: QuickSettings
    internal lateinit var setup: SetupScreen
    internal lateinit var updatePrompt: UpdatePrompt
    internal lateinit var searchSheet: SearchSheet
    internal lateinit var liveGuide: LiveGuide
    private lateinit var stackTray: StackTray
    internal lateinit var folderOverlay: FolderOverlay
    internal lateinit var glanceText: TextView
    internal var glanceTick = 0
    /** A card with a double-press shortcut waits this long for the second press. */
    internal var pendingTap: Pair<String, Runnable>? = null
    internal lateinit var infoBox: LinearLayout
    private lateinit var watchHero: WatchHero
    private lateinit var showArt: ShowArtView
    /** Show art has the screen: the rows above, the widgets and the headline step aside for it. */
    private var artOn = false
    /** The show whose picture is on the way, once focus rests on it. */
    @Volatile private var artFor: WatchItem? = null
    /** The show whose full-size picture is being fetched, so it is asked for once. */
    private var artLoading: WatchItem? = null
    private lateinit var infoEyebrow: TextView
    private lateinit var infoTitle: TextView
    private lateinit var infoMeta: TextView
    internal lateinit var shelves: ScrollView
    internal lateinit var shelvesContent: LinearLayout
    internal lateinit var panel: SidePanel

    internal val navRows = ArrayList<NavRow>()
    internal var lastCard: Pair<RowKind, String?>? = null
    private var moving: AppCard? = null
    /** A whole row being carried up or down Home (Move row). */
    private var movingRow: RowKind? = null
    /** A new version found while a system dialog had the screen. */
    internal var pendingPrompt: Updates.Offer? = null
    /** The update on offer, for the glance line. */
    internal var glanceOffer: Updates.Offer? = null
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
            if (Build.VERSION.SDK_INT >= 29) {
                android.os.Trace.beginAsyncSection("Core.firstFrame", traceCookie)
                firstFrameTraced = true
            }
        }
        super.onCreate(savedInstanceState)
        createdAt = android.os.SystemClock.elapsedRealtime()
        pendingArtApp = savedInstanceState?.getString(STATE_PENDING_ART_APP)
        // A widget waiting on Android's permission or its setup screen when Android closed Core.
        pendingWidget = savedInstanceState?.getInt(STATE_PENDING_WIDGET, -1) ?: -1
        place = savedInstanceState?.getString(STATE_PLACE)?.let { key ->
            Place(savedInstanceState.getString(STATE_PLACE_ROW)?.let { name -> RowKind.entries.firstOrNull { it.name == name } }, key, savedInstanceState.getBoolean(STATE_PLACE_STAYS))
        }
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
                if (Build.VERSION.SDK_INT >= 29 && firstFrameTraced) { firstFrameTraced = false; android.os.Trace.endAsyncSection("Core.firstFrame", traceCookie) }
                val observer = window.decorView.viewTreeObserver
                window.decorView.post { if (observer.isAlive) observer.removeOnDrawListener(this) }
            }
        })
        if (intent?.getBooleanExtra(EXTRA_OPEN_CUSTOMISE, false) == true) customiseButton.post { openCustomiseAt(intent) }
        if (intent?.getBooleanExtra(EXTRA_OPEN_SWITCHER, false) == true) { intent.removeExtra(EXTRA_OPEN_SWITCHER); customiseButton.post { openSwitcher() } }
        if (intent?.getBooleanExtra(EXTRA_OPEN_LIVE, false) == true) { intent.removeExtra(EXTRA_OPEN_LIVE); customiseButton.post { openLiveGuide() } }
        intent?.getStringExtra(EXTRA_OPEN_KEY)?.let { key -> intent.removeExtra(EXTRA_OPEN_KEY); customiseButton.post { openByKey(key) } }
        if (intent?.getBooleanExtra(EXTRA_OPEN_PHONE, false) == true) { intent.removeExtra(EXTRA_OPEN_PHONE); customiseButton.post { openPanel { phonePage() } } }
        CoreWindows.note(window.decorView)
        PhoneLink.home = phoneHome
        PhoneLink.onChange = { phoneChanged() }
        if (PhoneLink.on) phoneChanged()
        intent?.getStringExtra(EXTRA_QS_EDIT)?.let { place -> intent.removeExtra(EXTRA_QS_EDIT); customiseButton.post { openQsEdit(place) } }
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
        inFront = true
        // Back from an app, or it never came up: Home is uncovered again.
        dropCover()
        android.util.Log.i("CoreStart", "resume at ${since()}ms")
        // Core is in front again: whatever the repair notice was about has been seen.
        RepairNotice.clear(this)
        LiveReminders.onDue = { r -> showReminder(r); true }
        KidsLimits.onState = { s -> showKidsLock(s) }
        KidsLimits.start(this)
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
        saver.arm()
        if (!screenReceiverOn) {
            val f = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_DREAMING_STARTED); addAction(Intent.ACTION_SCREEN_ON) }
            // Sent only by the system; not exported.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) registerReceiver(screenGone, f, RECEIVER_NOT_EXPORTED)
            else registerReceiver(screenGone, f)
            screenReceiverOn = true
        }
        Updates.listener = { updatesChanged() }
        CoreApps.listener = { updatesChanged() }
        AppUpdates.listener = { updatesChanged() }
        if (!pluginReceiverOn) {
            // Sent by plugin apps, so exported; it only ever drops a cached list.
            val f = IntentFilter(WallpaperPlugins.ACTION_UPDATED)
            registerPluginReceiver(f)
            pluginReceiverOn = true
        }
        // Core Keys switched off by a force-stop, or listed but crashed: with the user's grant, Core puts it back.
        HomeHold.checkAsync(this, "home", shownAt = System.currentTimeMillis(), poke = this@LauncherActivity::pokeKeys) { runOnUiThread { if (panel.isOpen) panel.refresh() } }
        // Core Keys idle for a day steps aside (other apps' accessibility work stops); with work again it comes back.
        runLocal { if (KeysPark.check(applicationContext)) runOnUiThread { if (panel.isOpen) panel.refresh() } }
        getSharedPreferences(Bridge.NOW_PLAYING, MODE_PRIVATE).registerOnSharedPreferenceChangeListener(nowPlayingChanged)
        if (::statusIcons.isInitialized) statusIcons.start()
        if (::setup.isInitialized && setup.isOpen) setup.refresh()
        showUpdatedNotes()
        Updates.checkQuietly(this) { offer -> promptUpdate(offer) }
        AppUpdates.checkQuietly(this)
        CoreApps.checkQuietly(this)
        // Android's confirmation was in front, or another app: the next in line starts now.
        updatesChanged()
        if (state.settings.backdrop == Backdrop.MOTION && !Performance.light) motion.resume()
        live.resume()
        perfWatch.start()
        if (!showArt.covers) backdrop.startDrift()
        if (returningFromApp) {
            returningFromApp = false
            // Back on the card that opened it: that goes back to its place. Otherwise the rows rise.
            val card = openedFrom?.first?.takeIf { it.isAttachedToWindow && it === window.currentFocus && !panel.isOpen }
            settling = card?.let { LaunchMotion.settle(this, it, openedFrom!!.second) }
            openedFrom = null
            if (settling == null) riseRows(gentle = true)
        }
        lastSlideAt = lastSlideAt.takeIf { it > 0 } ?: System.currentTimeMillis()
        ticker.removeCallbacks(tick)
        ticker.post(tick)
        widgetsMinute = -1L
        lastKeyAt = SystemClock.uptimeMillis()
        if (state.settings.topBarFade) barSeen()
        ticker.removeCallbacks(widgetTick)
        ticker.post(widgetTick)
        ticker.removeCallbacks(moveArt)
        ticker.postDelayed(moveArt, MOVE_ART_WAIT_MS)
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
            System.currentTimeMillis().let { now -> navRows.forEach { r -> if (r.kind == RowKind.CHANNELS) r.cards.forEach { (it as? WatchCard)?.refreshGame(now) } } }
            if (FeedLive.due(channels, channelsReadAt, System.currentTimeMillis())) loadChannels()
            val s = state.settings
            if (s.slideshow > 0 && s.backdrop == Backdrop.WALLPAPER && !WallClock.within(System.currentTimeMillis(), lastSlideAt, s.slideshow * 60_000L)) {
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
            updateHomeWidgets(if (minute != widgetsMinute) shown else shown.filter { it.seconds || IdleTicks.perSecond(it.widget) })
            widgetsMinute = minute
            // Home is in front: the leagues that are due are read (nothing when none is, or scores are off).
            Scores.refresh(this@LauncherActivity)
            ticker.postDelayed(this, IdleTicks.next(onScreen.map { it.widget }, now, SystemClock.uptimeMillis() - lastKeyAt, onScreen.any { it.seconds }))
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
        // Android's question sits over Home without stopping it: coming back from further away means it was left open.
        Updates.leftQuestion(this, home = false)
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

    internal fun androidWidgetItems(): List<PanelItem> {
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
        dropSettling()
        if (::widgetHost.isInitialized) try { widgetHost.stopListening() } catch (_: RuntimeException) {}
        // Home has left: Customise and the PIN lock page ask for the PIN again.
        AppLock.unlocked = false
        if (::motion.isInitialized) motion.suspend()
        super.onStop()
    }

    override fun onPause() {
        paused = true
        if (::live.isInitialized) live.suspend()
        inFront = false
        saver.end(now = true)
        saver.disarm()
        LiveReminders.onDue = null
        KidsLimits.onState = null
        Updates.listener = null
        CoreApps.listener = null
        AppUpdates.listener = null
        getSharedPreferences(Bridge.NOW_PLAYING, MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(nowPlayingChanged)
        if (::statusIcons.isInitialized) statusIcons.stop()
        Bridge.publishAccent(this)
        // Leaving mid-move keeps the order as it stands, like pressing OK.
        finishMove()
        ticker.removeCallbacks(moveArt)
        ticker.removeCallbacks(tick)
        ticker.removeCallbacks(widgetTick)
        ticker.removeCallbacks(resumeLoads)
        ticker.removeCallbacks(idleTidyCheck)
        ticker.removeCallbacks(tidyAfterApp)
        ticker.removeCallbacks(barRest)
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
        placeNow()?.let {
            outState.putString(STATE_PLACE, it.key)
            outState.putString(STATE_PLACE_ROW, it.row?.name)
            outState.putBoolean(STATE_PLACE_STAYS, it.stays)
        }
    }

    /**
     * Where the focus was on Home when Android closed Core, or it was made again for a new text size.
     * [row] is null on a layout of Core's own; [stays] when the Home button leaves the focus where it is.
     */
    private class Place(val row: RowKind?, val key: String, val stays: Boolean)

    /** Waiting for its card: Home comes in parts, and a show arrives after the apps. Any press ends the wait. */
    private var place: Place? = null
    /** The focus is back at its [place]: a later part of Home's start does not move it to the layout's own first card. */
    private var placed = false

    private fun placeNow(): Place? = place ?: homeStage?.takeIf { !rowsPage }?.let { st -> st.placeKey()?.let { Place(null, it, st is ControlRoomStage) } }
        ?: (focusedIdentity() ?: lastCard)?.takeIf { homeStage == null }?.let { (row, key) -> key?.let { Place(row, it, false) } }

    /** The view the focus goes back to, once; null when there is none, or it is not on Home yet. */
    private fun takePlace(): View? {
        val p = place ?: return null
        if (since() > PLACE_WAIT_MS) { place = null; return null }
        if (panel.isOpen || setup.isOpen || rowsPage) return null
        // Only from where Home itself put the focus: not from a guide or a switcher opened meanwhile.
        val at = window.currentFocus
        val st = homeStage
        if (at != null && at.isShown && at !== customiseButton && at !is FocusCard && !(st != null && st.isAncestorOf(at))) return null
        val view = if (st != null) st.takeIf { p.row == null }?.findKeyed(p.key) else p.row?.let { cardFor(it to p.key) }
        if (view != null) { place = null; placed = true }
        return view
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
        hideKidsLock()
        phoneCode?.dismiss()
        // A new Home may have taken over already.
        if (PhoneLink.home === phoneHome) { PhoneLink.home = null; PhoneLink.onChange = null }
        ticker.removeCallbacks(reveal)
        atReveal.clear()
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
        if (intent.hasCategory(Intent.CATEGORY_HOME)) { Updates.leftQuestion(this); if (!saver.end()) goToTop() }
        if (intent.getBooleanExtra(EXTRA_OPEN_CUSTOMISE, false)) openCustomiseAt(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_SWITCHER, false)) { intent.removeExtra(EXTRA_OPEN_SWITCHER); openSwitcher() }
        if (intent.getBooleanExtra(EXTRA_OPEN_LIVE, false)) { intent.removeExtra(EXTRA_OPEN_LIVE); openLiveGuide() }
        intent.getStringExtra(EXTRA_OPEN_KEY)?.let { key -> intent.removeExtra(EXTRA_OPEN_KEY); openByKey(key) }
        if (intent.getBooleanExtra(EXTRA_OPEN_PHONE, false)) { intent.removeExtra(EXTRA_OPEN_PHONE); openPanel { phonePage() } }
        intent.getStringExtra(EXTRA_QS_EDIT)?.let { place -> intent.removeExtra(EXTRA_QS_EDIT); openQsEdit(place) }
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
            quick.isOpen -> quick.back()
            panel.isOpen -> panel.back()
            placing != null -> finishPlacing(save = false)
            movingRow != null -> finishRowMove()
            moving != null -> finishMove()
            else -> goToTop()
        }
    }

    internal fun goToTop() {
        if (quick.isOpen) quick.close()
        if (panel.isOpen) panel.close()
        finishMove()
        if (place?.stays == false) place = null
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
                // Rows made now rise by themselves.
                val hadRows = navRows.isNotEmpty()
                revealHome()
                (root as? HomeRoot)?.prepareSoon()
                if (hadRows) riseRows(gentle = false)
            }
            onDone = { intro = null; android.util.Log.i("CoreStart", "intro done at ${since()}ms") }
        }
        intro = view
        homeHidden = true
        ticker.postDelayed(reveal, REVEAL_LATEST_MS)
        root.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        view.playOnFirstFrame()
    }

    /** The start-up intro still covers Home. */
    private var homeHidden = false
    private val atReveal = ArrayList<() -> Unit>()
    private val reveal = Runnable { revealHome() }

    /**
     * Runs [work] now, or when the start-up intro lets Home show: making every card takes long
     * enough to be seen in the intro, and nobody sees the cards before that. In the order asked for.
     */
    private fun whenRevealed(work: () -> Unit) { if (homeHidden) atReveal += work else work() }

    private fun revealHome() {
        ticker.removeCallbacks(reveal)
        homeHidden = false
        val due = atReveal.toList()
        atReveal.clear()
        due.forEach { it() }
    }

    /** The small list pictures and the tidying are still to do once every picture is moved. True at a start. */
    private var artDue = true

    /** The small art the Customise lists show, made here rather than on the UI thread when a list opens (each one is kept). */
    private fun thumbnails(of: List<LaunchableApp>) {
        for (app in of) app.art.thumbnail(dp(if (app.art.banner != null) 32 else 24))
    }

    /** One app's pictures at a time to graphics memory, while Home is drawn and no key is pressed. */
    private val moveArt: Runnable = object : Runnable {
        override fun run() {
            if (paused || isFinishing || isDestroyed) return
            val app = apps.firstOrNull { !it.art.settled }
            if (app == null) {
                if (!loaded) ticker.postDelayed(this, MOVE_ART_WAIT_MS)
                else if (artDue) {
                    artDue = false
                    val all = apps
                    try {
                        localLoader.execute {
                            thumbnails(all)
                            // The ordinary copies are several megabytes that Android would leave until it is short.
                            Runtime.getRuntime().gc()
                            android.util.Log.i("CoreStart", "pictures moved at ${since()}ms")
                        }
                    } catch (_: RejectedExecutionException) {
                    }
                }
                return
            }
            if (homeRoot?.firstDraw != null || SystemClock.uptimeMillis() - lastKeyAt < MOVE_ART_WAIT_MS) { ticker.postDelayed(this, MOVE_ART_WAIT_MS); return }
            try {
                localLoader.execute {
                    app.art.toGpu()
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        artDue = true
                        navRows.forEach { r -> r.cards.forEach { if (it is AppCard && it.app.art === app.art) it.artMoved() } }
                        ticker.removeCallbacks(this)
                        ticker.postDelayed(this, MOVE_ART_GAP_MS)
                    }
                }
            } catch (_: RejectedExecutionException) {
            }
        }
    }

    /** First-run setup is about to open. */
    internal var setupDue = false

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
        saver.end(now = true)
        saverPreview = null
        val root = HomeRoot(this)
        homeRoot = root
        root.setBackgroundColor(CardArtFactory.VOID)
        if (!FirstDraw.done) root.firstDraw = FirstDraw(::firstScene)
        motion = MotionView(this)
        root.addView(motion, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        live = LiveView(this, SaverFacts(
            place = { if (state.settings.weather) WeatherStore.spot(applicationContext) else null },
            sky = { if (state.settings.weather) WeatherStore.recent(applicationContext)?.code else null },
        )).apply { covered = { panel.isOpen && !panel.peeking && !shownOff || showArt.covers } }
        root.addView(live, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        backdrop = BackdropView(this).apply { drift = Motion.full && Performance.drift }
        root.addView(backdrop, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        // Show art, over the background: once it covers the screen, nothing behind it is drawn.
        artOn = false
        showArt = ShowArtView(this).apply {
            onCovers = { all ->
                backdrop.visibility = if (all) View.INVISIBLE else View.VISIBLE
                if (all) backdrop.stopDrift() else if (!paused) backdrop.startDrift()
            }
        }
        root.addView(showArt, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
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
        // The capsule is at most its share of the bar (placeWeather). When its words don't fit (a long date,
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
        // First of the buttons, so nothing moves under the highlight when it comes or goes.
        val waiting = if (bellReady) bellButton.waiting else 0
        bellButton = BellButton(this).apply {
            show(waiting)
            setOnClickListener { openUpdates() }
            // Hold OK: Customise's page of the same apps, with Check now.
            setOnLongClickListener { openCustomise(); openAppUpdates(); true }
            setOnFocusChangeListener { _, focused ->
                focusChanged(focused)
                if (focused) showInfoText(getString(R.string.appupdates_title), resources.getQuantityString(R.plurals.appupdates_count, this.waiting, this.waiting), eyebrow = "")
            }
        }
        capsule.addView(bellButton, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(8) })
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
            setOnScrollChangeListener { _, _, _, _, _ -> updateChrome(); CardLayers.settled() }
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
            returnFocus = { bellButton.takeIf { bellOpened && it.visibility == View.VISIBLE }.also { bellOpened = false } ?: (if (::folderOverlay.isInitialized && folderOverlay.isOpen) folderOverlay.focusTarget() else null) ?: stageEntry() ?: cardFor(lastCard) ?: navRows.firstOrNull()?.cards?.firstOrNull() ?: customiseButton }
            onPop = { endPreview(); stopLearning() }
            onPage = { page -> if (page.title != getString(R.string.gallery_title)) hideLookPicture(); spotlight(spotFor(page)) }
            onItemFocus = { item -> if (staged) showCaption(item.title) }
            // The hero first: it hands back what it had hidden, which the panel's own dimming then takes over.
            onOpened = { if (::perfWatch.isInitialized) perfWatch.paused = true; hideHero(); if (form == PanelForm.SHEET) besideSheet(true) }
            // An app's own menu and page sit over Home as it is; Home steps back again beside a sheet opened from them.
            onForm = { form -> if (isOpen) besideSheet(form == PanelForm.SHEET) }
            onClosed = {
                // Customise may have changed what its pages hold: search reads them afresh next time.
                dropSettingIndex()
                if (::perfWatch.isInitialized) perfWatch.paused = false
                stage(false)
                recede(false)
                endPreview()
                hideLookPicture()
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
        watchHero = WatchHero(this).apply { honeycomb = state.settings.style.watch.honeycomb }
        root.addView(watchHero, root.indexOfChild(panel), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(200)))
        root.addView(panel, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        quick = QuickSettings(this).apply {
            returnFocus = { quickButton.takeIf { quickOpenedFromButton } ?: cardFor(lastCard) ?: navRows.firstOrNull()?.cards?.firstOrNull() ?: quickButton }
            onClosed = {
                shelves.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                topBar.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            }
            onCustomise = { openCustomise() }
            onRestart = { Restart.now(this@LauncherActivity) }
            onPhone = { openPanel { phonePage() } }
            onSwitcher = { openSwitcher() }
            onLocked = { openByKey(it) }
            onEdit = { openQsEdit(it) }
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
    private val focusListener = android.view.ViewTreeObserver.OnGlobalFocusChangeListener { old, new ->
        if (state.settings.topBarFade && listOfNotNull(old, new).any { isInside(it, topBar) || isInside(it, panel) }) barSeen() else updateChrome()
    }

    /** Top bar › Fade when not in use: nobody has been on the bar for [BAR_REST_MS]. */
    private var barResting = false
    private val barRest: Runnable = Runnable {
        // The live preview keeps showing the bar; the wait starts again until Customise closes.
        if (panel.isOpen || placing != null || topBar.hasFocus()) barSeen() else { barResting = true; updateChrome() }
    }

    /** The bar is in use, or Home has just come up: it shows, and fades [BAR_REST_MS] from now when that is on. */
    internal fun barSeen() {
        barResting = false
        ticker.removeCallbacks(barRest)
        if (state.settings.topBarFade && !paused) ticker.postDelayed(barRest, BAR_REST_MS)
        updateChrome()
    }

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
    internal fun refreshApps(onReturn: Boolean = false) {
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
        // At a start the GPU has Home to draw: the list pictures wait for [moveArt].
        val starting = homeRoot?.firstDraw != null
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
                val homeKey = savedKey(loadedApps)
                val scanned = since()
                runOnUiThread { whenRevealed {
                    scanning = false
                    if (isFinishing || isDestroyed) {
                        rescanRequested = false
                        return@whenRevealed
                    }
                    apps = loadedApps
                    pendingKey?.let { key -> pendingKey = null; if (loadedApps.isNotEmpty()) openByKey(key) }
                    packs = installedPacks
                    activePack = chosenPack.takeIf { pack != null }
                    // Something was changed while this scan ran, so its settings may be from before it: taking
                    // them would undo the change on screen, and the next press would save over it. The scan
                    // that follows reads them again.
                    if (!loaded || !rescanRequested) state = snapshot
                    loaded = true
                    applySettings(state.settings)
                    val key = renderKey()
                    val rebuilt = key != renderedKey
                    if (rebuilt) {
                        renderedKey = key
                        traced("Core.bindApps") { renderShelves() }
                    }
                    android.util.Log.i("CoreStart", "scan ${loadedApps.size} apps (${if (reuse) "reused" else "read"}) at ${scanned}ms, ${if (rebuilt) "rebuilt" else "unchanged"} at ${since()}ms")
                    if (panel.isOpen) panel.refresh()
                    // An app's rows can be in before the apps are: whichever comes last asks.
                    maybeOfferSections()
                    if (homeKey != savedHomeKey) {
                        savedHomeKey = homeKey
                        try { appLoader.execute { HomeCache.save(applicationContext, loadedApps) } } catch (_: RejectedExecutionException) { }
                    }
                    // Render this snapshot before starting the one coalesced follow-up.
                    if (rescanRequested) {
                        rescanRequested = false
                        if (!isFinishing && !isDestroyed) refreshApps()
                    }
                } }
                // After Home has the list.
                if (!starting) thumbnails(loadedApps)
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
                val key = savedKey(cached)
                runOnUiThread { whenRevealed {
                    if (loaded || isFinishing || isDestroyed) return@whenRevealed
                    // What is on disk: the scan writes it again only when something is different.
                    savedHomeKey = key
                    apps = cached
                    state = snapshot
                    loaded = true
                    applySettings(snapshot.settings)
                    renderedKey = renderKey()
                    renderShelves()
                    // A panel opened before the apps were known (the App switcher from a remote button) fills in now.
                    if (panel.isOpen) panel.refresh()
                    android.util.Log.i("CoreStart", "cache drawn at ${since()}ms")
                } }
            }
        } catch (_: RejectedExecutionException) {
        }
    }

    private var savedHomeKey = 0

    /** Everything [HomeCache] keeps that can change. */
    private fun savedKey(list: List<LaunchableApp>) = list.joinToString("|") { "${it.renderKey}:${it.utility}" }.hashCode()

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

    /** Where App shortcuts and Photos were: kept here, as a card turned off and on again is a new one. */
    internal val widgetApp = HashMap<WidgetKind, String?>()
    internal val photoStep = HashMap<WidgetKind, Int>()

    internal fun favouritesShown(): List<String> = ordered(state.favourites, state.settings.favOrder, state.favourites)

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
    internal fun folderApps(folder: Folder): List<LaunchableApp> {
        val byPackage = apps.associateBy { it.packageName }
        return folder.members.filter { it !in state.hidden }.mapNotNull { byPackage[it] }
    }

    internal fun renderKey(): String = buildString {
        append(foldersKey()).append('|')
        apps.forEach { append(it.renderKey).append('|') }
        append(favouritesShown()).append(state.recents).append(state.hidden.sorted())
        append(allAppsShown().joinToString(",") { it.packageName })
        val s = state.settings
        append(s.cardSize).append(s.cardScale).append('/').append(s.showRecents).append(s.rowOrder).append(s.showInputs)
        // Under a layout the favourites and inputs are its own, so the rows differ.
        append(s.homeLayout == HomeLayout.ROWS)
        append(s.showAllApps).append(s.showFavourites).append(s.allAppsGrid).append(s.gridPanel).append(s.rowSpacing).append(s.showContinue).append(s.showNames)
        append(s.cardOpacity).append(s.iconPlate).append(s.theme).append(s.style)
        append(s.sideMargin).append(s.rowsAlign).append(resources.configuration.screenWidthDp).append('x').append(resources.configuration.screenHeightDp)
        append(s.hiddenWatchApps.sorted())
        append(s.showWidgets).append(s.widgets).append(s.widgetPlace).append(s.rowGaps).append(s.radioApp).append(s.widgetStyles).append(s.widgetLooks).append(s.widgetShows).append(s.countdown).append(s.widgetPhotos).append(s.widgetApps).append(s.countdowns).append(s.photoSets).append(s.appSets).append(s.hubLook)
        watchingShown.forEach { append(it.id).append(':').append(it.positionMs).append(',') }
        channels.forEach { ch -> append('#').append(ch.id); ch.items.forEach { append(it.hashCode()).append(',') } }
    }

    /** Card and icon pixel sizes for the chosen card size, from this screen's width. */
    internal fun artSpec(settings: HomeSettings): ArtSpec {
        val (w, h) = if (settings.cardScale > 0) scaledSizeDp(minOf(settings.cardScale, CardScale.ART_MAX), settings.sideMargin)
            else cardSizeDp(settings.cardSize, settings.sideMargin)
        // Art is made no sharper than 1080p's 2 px per dp: a 4K screen scales it up, which a card
        // seen from the sofa never shows, and every app's art costs a quarter of the memory.
        val px = minOf(resources.displayMetrics.density, ART_MAX_DENSITY)
        fun art(v: Float) = (v * px).roundToInt().coerceAtLeast(1)
        // Banners are rounded in the bitmap, so they take the look's own corner; Line draws icons only.
        val look = Look.of(settings.theme).withShape(settings.style.cardShape)
        // Never below the size the layouts' tiles draw them at: Hive showed a row's 74 px icon at 123 px.
        return ArtSpec(art(w), art(h), art(maxOf(h * AppCard.ICON_SHARE, ICON_MIN_DP)), source = "", cornerRadius = look.radiusDp * px, iconsOnly = look.icons, cutIcons = look.cut)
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

    /** A card at [scale] percent of Standard, in dp. */
    private fun scaledSizeDp(scale: Int, side: Int = state.settings.sideMargin): Pair<Float, Float> {
        val w = cardSizeDp(CardSize.STANDARD, side).first * scale / 100f
        return w to w * 9f / 16f
    }

    /** [kind]'s size of your own in percent: the row's, else the global one unless the row has a preset; 0 for none. */
    private fun customScale(kind: RowKind): Int {
        val row = state.settings.style.row(kind)
        return if (row.scale > 0) row.scale else if (row.size == RowSize.AUTO) state.settings.cardScale else 0
    }

    // Google TV's card gap is 20dp; six or more to a row keep a tighter one.
    private fun gapDp(perRow: Int): Int = if (perRow >= 6) 16 else 20

    /** Cards across the screen for [kind] with [count] cards: its own size, the global one, or Fit (all of them, 3 to 8). */
    private fun perRow(kind: RowKind, count: Int): Int = when (state.settings.style.row(kind).size) {
        RowSize.AUTO -> state.settings.cardSize.perRow
        RowSize.COMPACT -> CardSize.COMPACT.perRow
        RowSize.STANDARD -> CardSize.STANDARD.perRow
        RowSize.LARGE -> CardSize.LARGE.perRow
        RowSize.FIT -> count.coerceIn(3, 8)
    }

    /** Card size for the layouts' app tiles, which are the favourites: that row's own size first, then the global one. */
    private fun stageTileScale(): Float = customScale(RowKind.FAVOURITES).takeIf { it > 0 }?.let { it / 100f } ?: when (state.settings.style.row(RowKind.FAVOURITES).size) {
        RowSize.AUTO -> state.settings.cardSize.tileScale
        RowSize.COMPACT -> CardSize.COMPACT.tileScale
        RowSize.STANDARD, RowSize.FIT -> CardSize.STANDARD.tileScale
        RowSize.LARGE -> CardSize.LARGE.tileScale
    }

    /** All apps grid columns; Fit packs seven to a row so more of the grid is on screen. */
    private fun allAppsPerRow(): Int = customScale(RowKind.ALL_APPS).takeIf { it > 0 }?.let { scale ->
        // As many whole cards as the width holds.
        val gap = CardScale.gapDp(scale)
        val usable = resources.configuration.screenWidthDp - sideDp() * 2
        ((usable + gap) / (scaledSizeDp(scale).first + gap) + 0.001f).toInt().coerceAtLeast(1)
    } ?: if (state.settings.style.row(RowKind.ALL_APPS).size == RowSize.FIT) 7 else perRow(RowKind.ALL_APPS, 0)

    internal fun plateFor(kind: RowKind): IconPlate = when (state.settings.style.row(kind).plate) {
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
            .filter { sp -> sp.y * screenH / 1000 + sp.hDp > bandTop && sp.y * screenH / 1000 < rowsTop }
        if (beside.isEmpty()) return INFO_WIDTH_DP
        val side = sideDp(s.sideMargin)
        val gap = 24
        return when (s.rowsAlign) {
            RowsAlign.LEFT -> minOf(INFO_WIDTH_DP, beside.minOf { it.x * screenW / 1000 } - side - gap)
            RowsAlign.RIGHT -> minOf(INFO_WIDTH_DP, screenW - side - gap - beside.maxOf { it.x * screenW / 1000 + it.wDp })
            RowsAlign.CENTRE -> 0
        }
    }

    /** How far down (dp) the widgets reach, the one being moved where it is now; 0 when none are shown. */
    private fun widgetFloorDp(s: HomeSettings): Int {
        if (!s.showWidgets || s.widgets.isEmpty()) return 0
        val moving = placing as? Placing.Widget
        val spots = s.widgets.map { kind -> if (moving != null && moving.card.widget == kind) moving.spot else spotOf(kind) }
        if (s.widgetPlace == WidgetPlace.HUB) return spots.maxOf { it.y * resources.configuration.screenHeightDp / 1000 } + Placement.hubHeight(spots)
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
    internal var fontImports = 0

    private fun applyStyle(s: StyleSettings) {
        Motion.level = Performance.motion(s.motion)
        Motion.feel = s.feel
        Motion.launch = s.launch
        IconFx.effect = s.iconEffect
        IconFx.colour = s.effectColour
        IconFx.strength = s.effectStrength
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

    internal fun applySettings(settings: HomeSettings) {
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
                // The change that rebuilds Home is the one most likely to be undone.
                carriedUndo = undo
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
        val liveOn = settings.backdrop == Backdrop.LIVE && !Performance.light
        backdrop.mode = if (settings.backdrop == Backdrop.MOTION && !motionOn || settings.backdrop == Backdrop.LIVE && !liveOn) Backdrop.CORE_BUILDS else settings.backdrop
        backdrop.dim = settings.dim
        backdrop.honeycomb = settings.honeycomb
        showArt.honeycomb = settings.style.watch.honeycomb
        if (::watchHero.isInitialized) watchHero.honeycomb = settings.style.watch.honeycomb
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
        (clockTime as? CoreClock)?.update()
        placeWeather(settings.weatherPlace)
        weatherShown?.let { showWeather(it) }
        if (!settings.weather || weatherOnHome(settings)) weatherText.visibility = View.GONE
        if (!settings.nowPlaying) nowText.visibility = View.GONE
        statusIcons.showNetwork = settings.statusNetwork
        statusIcons.showBluetooth = settings.statusBluetooth
        applyAccent()
        // An accent that follows the focused app would have it made over on every step.
        live.play(if (liveOn) settings.live else null, if (settings.accent == AccentMode.CUSTOM) Accent.primary else getColor(R.color.cb_cyan))
    }

    private fun applyClockStyle(style: ClockStyle) {
        when (style) {
            ClockStyle.CAPSULE -> { clockTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f); clockDate.visibility = View.VISIBLE }
            ClockStyle.LARGE -> { clockTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 32f); clockDate.visibility = View.VISIBLE }
            ClockStyle.MINIMAL -> { clockTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f); clockDate.visibility = View.GONE }
        }
    }

    // ---------------------------------------------------------------- accent

    internal var accentSource: Any? = null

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

    internal fun applyAccent() {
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
            homeStage?.invalidate()
        }
    }

    // ---------------------------------------------------------------- Home layouts (0.8)

    /** Control Room, Now Line or Hive in place of the rows; null while Home is Rows. */
    internal var homeStage: HomeStage? = null

    /**
     * Control Room, Now Line or Hive with Rows below the layout on: true while the second page,
     * the rows laid out as Rows, is up. Down off the bottom of the layout brings it in; Up off
     * the first row, Back or Home take it away again.
     */
    internal var rowsPage = false
    /** The layout's tile focus left from, for Up off the first row to come back to. */
    private var rowsPageFrom: java.lang.ref.WeakReference<View>? = null

    /** A layout of Core's own is up, not rows: a row's own settings change nothing in sight. */
    internal fun onLayout() = homeStage != null && !rowsPage

    /** The rows a layout's second page has: every row but the widget layer. */
    private fun pageRows() = navRows.filter { it.anchor !== widgetLayer && it.cards.isNotEmpty() }

    /** Whether Down off the bottom of the layout has rows to go to. */
    private fun rowsBelowOn() = homeStage != null && state.settings.rowsBelow && pageRows().isNotEmpty()

    /** The layout's own focus, or null while its rows are up: focus then belongs to the rows. */
    private fun stageEntry(): View? = homeStage?.takeIf { !rowsPage }?.entry()

    /**
     * Slides the layout up and its rows in ([on]), or back. [from]: the tile Down left, so Up off
     * the first row returns to it; [focusEntry]: back to the layout's first source (Back, Home);
     * [focusRow]: the row to land on instead of the first.
     */
    private fun showRowsPage(on: Boolean, from: View? = null, focusEntry: Boolean = false, focusRow: RowKind? = null) {
        val st = homeStage ?: run { rowsPage = false; return }
        if (on == rowsPage) return
        if (on && !rowsBelowOn()) return
        rowsPage = on
        // The rows have the background to themselves; the layout asks again as it takes focus back.
        if (on) stagePicture(null, false)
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
                if (rowsPage) ((pageRows().firstOrNull { it.kind == focusRow } ?: pageRows().firstOrNull())?.let { row -> from?.let { nearest(row, it) } ?: row.cards.firstOrNull() } ?: customiseButton).requestFocus()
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
            updateChrome()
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
            source.input?.let { openInputOptions(it, RowKind.INPUTS) }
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
            followApp(source.app?.art)
        }

        override fun widgetClicked(kind: WidgetKind) = this@LauncherActivity.widgetClicked(kind)

        override fun widgetHeld(kind: WidgetKind) {
            if (kind == WidgetKind.SCORES) openPanel { scoresPage() }
        }

        override fun programFor(source: StageSource): StageProgram? {
            val pkg = source.app?.packageName ?: return null
            val now = System.currentTimeMillis()
            nowPlaying?.takeIf { it.packageName == pkg }?.let { np ->
                return StageProgram(source.label, np.title, np.subtitle.orEmpty(), packageName = pkg, mark = source.art, playing = np.playing)
            }
            channels.flatMap { it.items }.firstOrNull { it.packageName == pkg && it.live }?.let { return program(it, now) }
            watching.firstOrNull { it.packageName == pkg }?.let { return program(it, now) }
            return null
        }

        override fun loadArt(program: StageProgram) {
            val item = program.item ?: return
            if (program.art == null) this@LauncherActivity.loadStageArt(item)
        }

        override val topInset: Int get() = dp(SAFE_Y + TOP_BAR_DP + 14)
        override val sideInset: Int get() = sidePx()
        override val tileScale: Float get() = stageTileScale()
        override val look: StageLook get() = state.settings.layoutLooks.of(state.settings.homeLayout)
        override fun bigPicture(program: StageProgram?, full: Boolean) = stagePicture(program, full)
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
            stagePicture(null, false)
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
        val look = s.layoutLooks.of(s.homeLayout)
        val sources = ArrayList<StageSource>()
        val playing = nowPlaying?.takeIf { it.playing }?.packageName
        (if (look.apps > 0) favourites.take(look.apps) else favourites).forEach { sources += StageSource(it.packageName, it.label, it.art, app = it, playing = it.packageName == playing) }
        if (s.showInputs && look.inputs) {
            val ports = try { TvInputs.hdmi(this) } catch (_: RuntimeException) { emptyList() }
            ports.forEach { input ->
                val own = state.customArt[inputArtKey(input)]
                sources += InputMarks.source(this, input, own?.let { inputArt(it) }, own?.stored(),
                    oneColour = own is CustomArt.PackResource && own.packageName == packageName)
            }
        }
        sources += StageSource("all", getString(R.string.stage_all_apps), null, allApps = true)
        val past = watching.filter { it.started }.sortedByDescending { it.engagedMs }.take(4).map { program(it, now) }
        val next = Widgets.upcoming(channels, now, 4).map { program(it, now) }
        val np = nowPlaying
        val onNow = np?.let { StageProgram(apps.firstOrNull { a -> a.packageName == it.packageName }?.label ?: getString(R.string.widget_now_playing),
            it.title, it.subtitle.orEmpty(), packageName = it.packageName, mark = byPackage[it.packageName]?.art, playing = it.playing) }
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
            scores = if (Scores.enabled(this) && s.showWidgets && WidgetKind.SCORES in s.widgets) Widgets.scores(this, true, widgetScores(), now) else null,
            nowMs = now,
            opened = opened,
        )
    }

    /** Builds the layout again when what it shows has changed; [focus] puts focus on it if nothing else has it. */
    private fun renderStage(focus: Boolean = false) {
        val st = homeStage ?: return
        val m = stageModel()
        // The clock's minute is left out: the cells carry it but a rebuild each minute would jolt the focus.
        val key = listOf(m.sources.joinToString { it.key + it.playing + (it.app?.renderKey ?: (it.label + System.identityHashCode(it.art ?: it.glyph))) },
            m.now?.title, m.now?.playing, m.past.joinToString { it.title + it.progress }, m.next.joinToString { it.title + it.timeMs + it.live },
            m.opened.joinToString { it.packageName + it.timeMs }, m.scores != null,
            state.settings.iconPlate, state.settings.cardOpacity, stageTileScale(), state.settings.layoutLooks.of(state.settings.homeLayout),
            state.settings.style.iconEffect, state.settings.style.effectColour, state.settings.style.effectStrength).joinToString("|")
        if (key != stageKey) {
            stageKey = key
            st.bind(m)
        } else { st.tick(m); st.askForArt() }
        takePlace()?.let { it.requestFocus(); return }
        val current = window.currentFocus
        if (!rowsPage && (focus && !placed || current == null || !current.isShown || current is FocusCard)) {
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
    internal fun homeLayoutPage(): PanelPage {
        val current = state.settings.homeLayout
        return page(getString(R.string.home_layout), HomeLayout.entries.map { l ->
            PanelItem(homeLayoutLabel(l), meta = homeLayoutMeta(l), selected = l == current) {
                updateSettings { it.copy(homeLayout = l) }
                panel.refresh()
            }
        } + listOfNotNull(stageLookItem()) + toggle(getString(R.string.setting_rows_below), state.settings.rowsBelow, getString(R.string.setting_rows_below_meta),
            default = HomeSettings().rowsBelow) { v -> updateSettings { it.copy(rowsBelow = v) } }).copy(start = current.ordinal)
    }

    internal fun homeLayoutMeta(l: HomeLayout): String = getString(when (l) {
        HomeLayout.ROWS -> R.string.layout_rows_meta
        HomeLayout.CONTROL_ROOM -> R.string.layout_control_room_meta
        HomeLayout.NOW_LINE -> R.string.layout_now_line_meta
        HomeLayout.HIVE -> R.string.layout_hive_meta
    })

    internal fun homeLayoutLabel(l: HomeLayout): String = getString(when (l) {
        HomeLayout.ROWS -> R.string.layout_rows
        HomeLayout.CONTROL_ROOM -> R.string.layout_control_room
        HomeLayout.NOW_LINE -> R.string.layout_now_line
        HomeLayout.HIVE -> R.string.layout_hive
    })

    // ---------------------------------------------------------------- top bar widgets

    private var weatherLoading = false
    private var weatherFailures = 0
    private var weatherRetryAt = 0L

    internal fun refreshWidgets() {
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
                        if (w != null && state.settings.weather) {
                            showWeather(w)
                            // Now, not at the next minute or key press.
                            updateHomeWidgets(navRows.firstOrNull { it.kind == RowKind.WIDGETS }?.cards.orEmpty().filterIsInstance<WidgetCard>()
                                .filter { it.widget == WidgetKind.CLOCK || it.widget == WidgetKind.WEATHER })
                        }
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
        weatherText.visibility = if (weatherOnHome()) View.GONE else View.VISIBLE
    }

    private var weatherPlaced: WeatherPlace? = null

    /** True while the headline sits compact under the widget hub. */
    private var hubHeadline = false

    /**
     * The Clock widget on Home already shows the time, date and weather: the top bar leaves them out.
     * Only Rows and Hive show it. Control Room, where new installs start, has no widgets, and Now
     * Line only the time, so there the top bar keeps them.
     */
    private fun clockOnHome(s: HomeSettings = state.settings) = s.showWidgets && WidgetKind.CLOCK in s.widgets &&
        (s.homeLayout == HomeLayout.ROWS || s.homeLayout == HomeLayout.HIVE)

    /** A widget on Home says the weather, so the top bar need not: the Weather widget, or a clock that is not set to leave it out. */
    private fun weatherOnHome(s: HomeSettings = state.settings) =
        clockOnHome(s) && (s.homeLayout == HomeLayout.HIVE || s.widgetShows.has(WidgetPart.WEATHER) && s.widgetLooks[WidgetKind.CLOCK]?.face?.alone != true) ||
            s.homeLayout == HomeLayout.ROWS && s.showWidgets && WidgetKind.WEATHER in s.widgets

    internal fun widgetsOnHome(s: HomeSettings = state.settings) = s.showWidgets && s.widgets.isNotEmpty()

    /**
     * Left: after the wordmark. Centre: its own small capsule in the middle of the top bar.
     * Right: inside the status capsule, before the two round buttons (the default).
     */
    private fun placeWeather(place: WeatherPlace) {
        if (weatherPlaced == place) return
        weatherPlaced = place
        // Only a middle slot in use needs equal sides to sit in the middle of the screen; without
        // one the capsule gets the room, or the weather beside the date cut it to "Thu, De…".
        val capsuleShare = if (place == WeatherPlace.CENTRE) 1f else 1.25f
        (topRight.layoutParams as LinearLayout.LayoutParams).weight = capsuleShare
        (topBrand.layoutParams as LinearLayout.LayoutParams).weight = 2f - capsuleShare
        topBar.requestLayout()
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
    internal var pluginFetchedAt = 0L
    private var pluginFetchedFrom: ComponentName? = null
    private var pluginReceiverOn = false

    /** A plugin asked for a refresh (prefs or data changed): drop its cached answer and show a new one. */
    internal val pluginUpdated = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val selected = WallpaperPlugins.selected(context) ?: return
            val uuid = WallpaperPlugins.list(context).firstOrNull { it.component == selected }?.uuid
            if (uuid == null || uuid != intent.getStringExtra(WallpaperPlugins.EXTRA_PROVIDER_ID)) return
            pluginFetchedAt = 0L
            if (state.settings.backdrop == Backdrop.WALLPAPER) pluginSlide(selected)
        }
    }

    /** Shows one wallpaper from [plugin] (another than the current one when it has several). */
    internal fun pluginSlide(plugin: ComponentName, announce: Boolean = false) {
        runNet {
            val ctx = applicationContext
            val info = WallpaperPlugins.list(ctx).firstOrNull { it.component == plugin }
            if (info == null) {
                runOnUiThread { if (announce) toast(getString(R.string.plugin_missing)) }
                return@runNet
            }
            val stale = pluginFetchedFrom != plugin || !WallClock.within(System.currentTimeMillis(), pluginFetchedAt, info.cacheMs) || pluginItems.isEmpty()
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

    internal fun renderShelves() {
        val restore = if (panel.isOpen) null else focusedIdentity() ?: lastCard
        // Removing the shelves hands focus to the top bar; a card that had focus must get it back.
        val tabHadFocus = window.currentFocus as? SectionTabView
        val cardHadFocus = window.currentFocus is FocusCard || tabHadFocus != null
        // A game that has ended goes with its card: focus then stays in its section, at the same place.
        val inSection = navRows.firstOrNull { r -> r.section != null && r.cards.any { it.isFocused } }?.let { r -> r.section!!.channel.id to r.cards.indexOfFirst { it.isFocused } }
        fun restored(): View? {
            fun section(id: Long) = navRows.firstOrNull { it.section?.channel?.id == id }
            tabHadFocus?.let { t -> section(t.sectionId)?.let { r -> return r.section!!.let { s -> s.tabs.firstOrNull { it.tab == t.tab } ?: s.openTab } ?: r.cards.firstOrNull() } }
            return cardFor(restore) ?: inSection?.let { (id, at) -> section(id)?.cards?.let { it.getOrNull(at) ?: it.lastOrNull() } }
        }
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
            val own = customScale(kind)
            if (own > 0) return scaledSizeDp(own).let { (w, h) -> Triple(dp(w), dp(h), dp(CardScale.gapDp(own))) }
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
        // Rows from your apps are several under one setting: each gets the space, not only the first.
        fun addGap() = shelvesContent.addView(View(this).apply { tag = GAP_TAG + kind.name },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(settings.rowGaps[kind] ?: 0)))
        if (rowShown(kind) && kind != RowKind.WIDGETS && kind != RowKind.CHANNELS) addGap()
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
                    val own = customScale(kind).takeIf { it > 0 }?.coerceAtMost(CardScale.FULL_MAX) ?: 100
                    val fullW = dp((usable - gapDp(3) * 2) / 2.5f * own / 100f)
                    addShelf(getString(R.string.row_continue), kind, cards, fullW, fullW * 9 / 16, g)
                } else {
                    // Monet-style pills: round ends, artwork with progress, show and episode beside it.
                    val fit = settings.style.row(kind).size == RowSize.FIT
                    val usable = resources.configuration.screenWidthDp - sideDp() * 2
                    val pillW = if (fit) {
                        val n = shown.size.coerceIn(2, 5)
                        dp((usable - gapDp(n) * (n - 1)).toFloat() / n)
                    } else if (customScale(kind) > 0) dp(300f * customScale(kind) / 100f)
                    else (w * 1.45f).toInt().coerceAtLeast(dp(300))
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
                        setOnLongClickListener { openInputOptions(input, kind); true }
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
                for (ch in channels) { addGap(); if (ch.tabs.isNotEmpty()) reuseRow("sec|$look|${ch.hashCode()}|${keyOf(byPackage[ch.packageName])}", nextBuilt) {
                    val (w, h, g) = sizeFor(kind, ch.tabs.maxOf { it.cards.size })
                    addSection(ch, byPackage[ch.packageName], w, h, g)
                } else reuseRow("ch|$look|${rowArtOn()}|${ch.hashCode()}|${keyOf(byPackage[ch.packageName])}", nextBuilt) {
                    val app = byPackage[ch.packageName]
                    // Under Show art a row of posters stands them tall, as they were drawn: the wide picture is behind them.
                    val posters = rowArtOn() && ch.items.isNotEmpty() && ch.items.count { it.tall != null } * 4 >= ch.items.size * 3
                    val cards = ch.items.map { channelCard(if (posters) it.asPoster() else it, ch, app) }
                    val (w, h, g) = sizeFor(kind, cards.size).let { (w, h, g) -> if (posters) (h * POSTER_TALLER).toInt().let { Triple(it * 2 / 3, it, g) } else Triple(w, h, g) }
                    addShelf(channelTitle(ch), kind, cards, w, h, g)
                    loadWatchArt(cards)
                } }
            }
            // Widgets are never a row: they sit in the hub above the rows, or free (renderFreeWidgets).
            RowKind.WIDGETS -> Unit
            RowKind.ALL_APPS -> if (settings.showAllApps) reuseRow("all|$look|${foldersKey()}|${looseApps().joinToString { it.renderKey }}", nextBuilt) {
                val (w, h, g) = if (customScale(kind) > 0) sizeFor(kind, 0) else allAppsPerRow().let { n ->
                    cardSizeDp(n).let { (w, h) -> Triple(dp(w), dp(h), dp(gapDp(n))) }
                }
                addAllApps(w, h, g)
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
            // The rows page is up: keep focus on its rows, as Rows does after a rebuild. Taking the rows
            // out had handed it to the top bar, which is attached and shown, so that alone is no sign.
            val now = window.currentFocus
            if (cardHadFocus || now == null || !now.isAttachedToWindow || !now.isShown) (restored() ?: pageRows().firstOrNull()?.cards?.firstOrNull())?.requestFocus()
            return
        }

        if (apps.isEmpty()) {
            showInfoText(getString(R.string.info_empty_title), getString(R.string.info_empty_meta), eyebrow = "")
        }

        if (firstRender && intro?.isPlaying != true) riseRows(gentle = false)

        if (panel.isOpen) return
        takePlace()?.let { it.requestFocus(); return }
        val target = when {
            firstRender -> navRows.firstOrNull { it.anchor !== widgetLayer }?.cards?.firstOrNull()
            else -> restored()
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

    /** A card of an app's row; [row] is the row it came from, whose settings a hold opens. */
    private fun channelCard(item: WatchItem, row: AppChannel, app: LaunchableApp?) =
        WatchCard(this, item, if (rowArtOn() && item.scene) CHANNEL_ART_INFO else CHANNEL_INFO, app?.art?.banner ?: app?.art?.icon, app?.label, RowKind.CHANNELS).apply {
            tag = row
            setOnClickListener { resume(item) }
            setOnLongClickListener { openRowSettings(this); true }
            setOnFocusChangeListener { view, focused -> onCardFocus(view as FocusCard, focused) }
        }

    /** The tab each section was left on, by section, while Core runs. */
    private val openTabs = HashMap<Long, SectionTabKind>()

    /** An app's section: its name and tabs on one line over one row of cards, on a panel in the app's colour. */
    private fun addSection(ch: AppChannel, app: LaunchableApp?, cardW: Int, cardH: Int, gap: Int) {
        val pad = dp(FROST_PAD_DP)
        val label = channelTitle(ch)
        val holder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // The cards scroll inside the panel: they are cut at its edges, with room above and below for the lift.
            clipToPadding = false
            setPadding(0, dp(12), 0, dp(4))
            background = sectionBackground(app?.art?.tint ?: Accent.primary)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, 0, pad, 0)
        }
        if (state.settings.style.row(RowKind.CHANNELS).title || ch.tabs.size < 2) header.addView(shelfTitle(label), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(12) })
        // One tab says nothing the name does not.
        val tabs = if (ch.tabs.size < 2) emptyList() else ch.tabs.map { t ->
            SectionTabView(this, ch.id, t.kind).also { header.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(4) }) }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPadding(pad, dp(CARD_PAD_DP), if (state.settings.style.row(RowKind.CHANNELS).carousel) (resources.displayMetrics.widthPixels - sidePx() * 2 + pad - cardW).coerceAtLeast(pad) else pad, dp(CARD_PAD_DP))
        }
        val scroller = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipChildren = false
            clipToPadding = false
            isFocusable = false
            addView(row, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        }
        val wide = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        holder.addView(header, wide)
        holder.addView(scroller, LinearLayout.LayoutParams(wide))
        shelvesContent.addView(holder, LinearLayout.LayoutParams(wide).apply {
            leftMargin = sidePx() - pad; rightMargin = sidePx() - pad
            // A plain row ends in open space; a panel's edge needs some of its own before the next title.
            bottomMargin = dp(12)
            if (navRows.isNotEmpty()) topMargin = dp(state.settings.rowSpacing.dp)
        })
        val section = SectionView(ch, app, row, scroller, tabs, cardW, cardH, gap)
        val nav = NavRow(RowKind.CHANNELS, holder, ArrayList(), scroller, section)
        navRows += nav
        openTabs[ch.id]?.takeIf { k -> ch.tabs.any { it.kind == k } }?.let { section.open = it }
        fillSection(nav, section)
        tabs.forEach { t ->
            // Moving along the tabs shows each one's cards once you rest on it, so a slow TV builds only that one.
            val show = Runnable { if (t.isFocused) showTab(nav, t.tab) }
            t.setOnFocusChangeListener { _, focused ->
                t.removeCallbacks(show)
                if (focused) {
                    lightTitles(nav)
                    revealTabs(nav)
                    // The section's own name is in its header: the headline says what the tab holds.
                    showInfoText(getString(t.tab.label), tabMeta(ch.tabs.first { it.kind == t.tab }), eyebrow = "")
                    t.postDelayed(show, TAB_REST_MS)
                }
            }
            t.setOnClickListener { showTab(nav, t.tab); nav.cards.firstOrNull()?.requestFocus() }
            t.setOnLongClickListener { openPanel { rowStylePage(RowKind.CHANNELS, ch) }; true }
        }
    }

    /** "Live 2 · Upcoming 18": what a section's games come to; nothing for the other tabs, whose cards say it. */
    private fun tabMeta(tab: SectionTab): String {
        val now = System.currentTimeMillis()
        val kinds = tab.cards.mapNotNull { c -> c.game?.let { if (GameCards.live(c, now)) AppFeeds.Kind.LIVE else it.kind } }
        return AppFeeds.Kind.entries.mapNotNull { k -> kinds.count { it == k }.takeIf { it > 0 }?.let { "${feedKindLabel(k)} $it" } }.joinToString(" \u00B7 ")
    }

    /** Builds the open tab's cards, and only those. */
    private fun fillSection(nav: NavRow, s: SectionView) {
        val tab = s.channel.tabs.first { it.kind == s.open }
        val cards = tab.cards.mapIndexed { i, item -> channelCard(item, tab.rowOf(i), s.app) }
        s.row.removeAllViews()
        cards.forEachIndexed { i, card -> s.row.addView(card, LinearLayout.LayoutParams(s.cardW, s.cardH).apply { if (i > 0) marginStart = s.gap }) }
        nav.cards.clear()
        nav.cards += cards
        s.tabs.forEach { it.open = it.tab == s.open }
        loadWatchArt(cards)
    }

    private fun showTab(nav: NavRow, kind: SectionTabKind) {
        val s = nav.section ?: return
        if (s.open == kind) return
        s.open = kind
        openTabs[s.channel.id] = kind
        scrolls[s.scroller to "scrollX"]?.stop()
        s.scroller.scrollX = 0
        fillSection(nav, s)
    }

    /** An arrow on a section's tab: along the tabs, down to the open one's cards, up out of the section. */
    private fun navigateTabs(tab: SectionTabView, direction: Int) {
        val at = navRows.indexOfFirst { r -> r.section?.tabs?.any { it === tab } == true }
        val nav = navRows.getOrNull(at) ?: return
        val tabs = nav.section!!.tabs
        when (direction) {
            View.FOCUS_LEFT -> tabs.getOrNull(tabs.indexOf(tab) - 1)?.requestFocus()
            View.FOCUS_RIGHT -> tabs.getOrNull(tabs.indexOf(tab) + 1)?.requestFocus()
            View.FOCUS_DOWN -> { showTab(nav, tab.tab); nav.cards.firstOrNull { it.left >= (nav.scroller?.scrollX ?: 0) }.let { it ?: nav.cards.firstOrNull() }?.requestFocus() }
            View.FOCUS_UP -> leaveUp(at, tab)
        }
    }

    /** Up off the row at [rowIndex]: to the row above, or from the first row to the layout or the top bar. */
    private fun leaveUp(rowIndex: Int, from: View) {
        if (rowIndex == 0) {
            // The layout's rows page: Up off the first row goes back to the layout.
            if (rowsPage) showRowsPage(false) else if (!state.settings.topBarPlace.bottom) customiseButton.requestFocus()
        } else navRows[rowIndex - 1].let { above -> (if (above.anchor === widgetLayer) lowestNear(above, from) else nearest(above, from))?.requestFocus() }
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

    internal fun onCardFocus(card: FocusCard, focused: Boolean) {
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
        endNudge.moved()
        glideTo(card)
        revealCard(card)
        syncHero(card)
    }

    private fun heroWanted(card: FocusCard?) = card is WatchCard && state.settings.showHeadline &&
        if (card.kind == RowKind.CONTINUE) state.settings.style.watch.hero else artWanted(card)

    /** Show art in the apps' rows, set and allowed. */
    private fun rowArtOn() = state.settings.style.row(RowKind.CHANNELS).showArt && !Performance.light

    /** Where the shelves are scrolling to; the hero is placed against it rather than the mid-animation position. */
    private var shelvesTarget = 0

    /**
     * A show in Continue Watching with focus: the hero rises over the rows above
     * it, from under the top bar to just over the row, and the headline steps
     * aside for it. Anything else with focus: it goes. Too little room (rows set
     * high, or Fill screen) and it stays away, the headline doing the job.
     */
    internal fun syncHero(card: FocusCard?) {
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
        val item = card.item
        if (card.kind == RowKind.CHANNELS) {
            // The row and the place in it, as the mark over the title; the year is among the facts already.
            val name = channelName(card)
            watchHero.show(item, null, FeedLive.infoLine(item.episodeTitle?.takeUnless { it == item.facts?.year }, app?.label, name,
                if (state.settings.showHints) getString(R.string.info_channel_hint) else null), card.heroTone(),
                label = "$name \u00B7 ${getString(R.string.coreapps_count, row.cards.indexOf(card) + 1, row.cards.size)}", bare = true)
        } else watchHero.show(item, card.showArt ?: WatchNext.cachedArt(item), watchMeta(item), card.heroTone(),
            label = app?.label ?: getString(R.string.info_eyebrow_continue), bare = artWanted(card))
        syncArt(card)
        clearBehind(Rect(sidePx(), top, resources.displayMetrics.widthPixels - sidePx(), bottom))
        infoBox.animate().alpha(0f).setDuration(Motion.ms(160)).start()
        // The glance line under the top bar says the same show and sat on the hero's top edge.
        if (::glanceText.isInitialized) glanceText.animate().alpha(0f).setDuration(Motion.ms(160)).start()
    }

    private fun artWanted(card: WatchCard) =
        if (card.kind == RowKind.CHANNELS) rowArtOn() && card.item.scene else state.settings.style.watch.showArt && !Performance.light

    /** The same title: an id alone is not enough, the shows and each app's rows being numbered separately. */
    private fun sameShow(a: WatchItem?, b: WatchItem) = a != null && a.id == b.id && a.title == b.title && a.art == b.art

    /**
     * Show art for [card], which has the hero. The words change at once; the picture waits until
     * focus rests, so holding a direction loads nothing. The card's own picture comes first, being
     * in memory already, and the full-size one takes over when it has arrived.
     */
    private fun syncArt(card: WatchCard) {
        if (!artWanted(card)) { hideArt(); return }
        if (!artOn) {
            artOn = true
            widgetLayer.alpha = 0f
            androidWidgets.alpha = 0f
            updateChrome()
        }
        val item = card.item
        if (sameShow(artFor, item) && (showArt.visibility == View.VISIBLE || card.showArt == null)) return
        artFor = item
        ticker.removeCallbacks(artRest)
        if (Motion.off || showArt.visibility != View.VISIBLE && card.showArt != null) artRest.run() else ticker.postDelayed(artRest, ART_REST_MS)
    }

    private val artRest = Runnable {
        val item = artFor ?: return@Runnable
        val card = (window.currentFocus as? WatchCard)?.takeIf { sameShow(it.item, item) }
        val tone = card?.heroTone() ?: Accent.primary
        val big = WatchNext.cachedBig(item)
        val now = big ?: if (item.cardFillsScreen) card?.showArt ?: WatchNext.cachedArt(item) else null
        // No picture from the app: the background shows, never the last show's art under this one's name.
        if (now != null) showArt.show(now, tone) else showArt.hide()
        if (big != null || item.screenArt.isEmpty() || sameShow(artLoading, item)) return@Runnable
        artLoading = item
        try {
            artLoader.execute {
                // Moved on while it waited: that show asks for its own.
                val picture = if (sameShow(artFor, item)) WatchNext.big(applicationContext, item) else null
                runOnUiThread {
                    if (sameShow(artLoading, item)) artLoading = null
                    if (picture != null && !isDestroyed && artOn && sameShow(artFor, item)) showArt.show(picture, tone)
                }
            }
        } catch (_: RejectedExecutionException) { artLoading = null }
    }

    /** The show a layout wants a large picture of, and whether it is for the whole screen. */
    private var stageArt: WatchItem? = null
    private var stageArtFull = false

    /**
     * A layout's large picture: Control Room's Full picture has it behind everything, through the
     * view Show art uses; its Wide one is handed the picture itself. Fetched once focus rests, so
     * running along the apps loads nothing. Null when the app has nothing on, or the layout is gone.
     */
    private fun stagePicture(program: StageProgram?, full: Boolean) {
        if (!::showArt.isInitialized) return
        val item = program?.item
        if (stageArtFull && (!full || item == null) && !artOn) showArt.hide()
        val same = item != null && sameShow(stageArt, item) && full == stageArtFull
        stageArt = item
        stageArtFull = full
        if (same) {
            // A feed read again brings the same show as a new item: the picture is in memory, so it goes straight back.
            if (!full && item != null) WatchNext.cachedBig(item)?.let { homeStage?.bigArrived(item, it) }
            return
        }
        ticker.removeCallbacks(stageRest)
        if (item != null) if (Motion.off) stageRest.run() else ticker.postDelayed(stageRest, ART_REST_MS)
    }

    private val stageRest = Runnable {
        val item = stageArt ?: return@Runnable
        val full = stageArtFull
        fun put(picture: Bitmap?) {
            if (!full) picture?.let { homeStage?.bigArrived(item, it) }
            else if (picture != null) showArt.show(picture, Accent.primary, wideWords = true) else showArt.hide()
        }
        val big = WatchNext.cachedBig(item)
        if (big != null) { put(big); return@Runnable }
        if (full) put(if (item.cardFillsScreen) WatchNext.cachedArt(item) else null)
        if (item.screenArt.isEmpty()) return@Runnable
        try {
            artLoader.execute {
                val picture = if (sameShow(stageArt, item)) WatchNext.big(applicationContext, item) else null
                runOnUiThread { if (picture != null && !isDestroyed && sameShow(stageArt, item) && stageArtFull == full) put(picture) }
            }
        } catch (_: RejectedExecutionException) { }
    }

    private fun hideArt() {
        ticker.removeCallbacks(artRest)
        artFor = null
        if (!artOn) return
        artOn = false
        showArt.hide()
        widgetLayer.alpha = 1f
        androidWidgets.alpha = 1f
        updateChrome()
    }

    /** What the hero stands over: widgets, and the rows above it. Their edges showed past its own. */
    private var behindHero: List<View> = emptyList()
    private var heroUp = false
    private var behindFade: android.animation.ValueAnimator? = null

    private fun clearBehind(hero: Rect) {
        fun met(group: ViewGroup) = (0 until group.childCount).map(group::getChildAt)
            .filter { it !== hubBackdrop && it.width > 0 && Rect.intersects(hero, Rect(it.left, it.top, it.right, it.bottom)) }
        val widgets = met(widgetLayer)
        // The line and panels drawn for the widgets as a set go with them.
        val now = widgets + met(androidWidgets) + (if (widgets.isNotEmpty()) listOf(hubBackdrop) else emptyList())
        if (heroUp && now == behindHero) return
        behindFade?.cancel()
        (behindHero - now.toSet()).forEach { it.alpha = 1f }
        behindHero = now
        heroUp = true
        updateChrome()
        if (Motion.off) { now.forEach { it.alpha = 0f }; return }
        val from = now.map { it.alpha }
        behindFade = android.animation.ValueAnimator.ofFloat(1f, 0f).apply {
            duration = Motion.ms(160)
            addUpdateListener { v -> now.forEachIndexed { i, view -> view.alpha = from[i] * (v.animatedValue as Float) } }
            start()
        }
    }

    /** Back at once: the hero is still fading over them. */
    private fun showBehind() {
        if (!heroUp) return
        behindFade?.cancel()
        behindHero.forEach { it.alpha = 1f }
        behindHero = emptyList()
        heroUp = false
        updateChrome()
    }

    private fun hideHero() {
        if (::showArt.isInitialized) hideArt()
        showBehind()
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
        if (row.section != null) return anchor.findViewWithTag(SHELF_TITLE)
        if (anchor is ViewGroup) (anchor.getChildAt(0))?.takeIf { it.tag == SHELF_TITLE }?.let { return it }
        // A later grid row: its title is the first row's anchor.
        val first = navRows.firstOrNull { it.kind == row.kind && it.anchor.tag == SHELF_TITLE }
        return first?.anchor
    }

    /** Scrolled down: the top bar steps out of the way, unless it has focus. */
    internal fun updateChrome() {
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
        val above = if (artOn || heroUp) 0f else when (state.settings.rowsAbove) {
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
        // Rows left scrolled under a layout do not hide the layout's bar: Back from the second row did.
        val resting = barResting && state.settings.topBarFade && !panel.isOpen && placing == null
        val hide = (resting || shelves.scrollY > dp(24) && (homeStage == null || rowsPage)) && !topBar.hasFocus()
        val target = if (hide) 0f else 1f
        if (topBar.alpha != target && topBar.tag != target) {
            topBar.tag = target
            val ms = if (hide && resting) 600L else 220L
            topBar.animate().withLayer().alpha(target).setDuration(ms).setInterpolator(Motion.EASE).withEndAction { topBar.tag = null }.start()
            if (::glanceText.isInitialized) glanceText.animate().alpha(target).setDuration(ms).start()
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
    internal fun cardKey(card: FocusCard): String? =
        (card as? AppCard)?.app?.packageName ?: (card as? FolderCard)?.let { Folders.key(it.folder) } ?: (card as? InputCard)?.input?.id ?: (card as? WidgetCard)?.let { "widget:${it.widget.name}" } ?: (card as? WatchCard)?.let { if (it.kind == RowKind.CHANNELS) "ch:${it.item.id}" else "watch:${it.item.title}" }

    /** The card for (row, package) after a re-render: the same row first, then the same app anywhere. */
    internal fun cardFor(identity: Pair<RowKind, String?>?): FocusCard? {
        identity ?: return null
        val (kind, packageName) = identity
        val all = navRows.flatMap { it.cards }
        return all.firstOrNull { it.kind == kind && cardKey(it) == packageName && (packageName != null || it is AddCard) }
            ?: packageName?.let { pkg -> all.firstOrNull { (it as? AppCard)?.app?.packageName == pkg } }
    }

    // ---------------------------------------------------------------- info + backdrop

    internal fun updateInfo(card: FocusCard) {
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
            }
            card is FolderCard -> {
                val n = resources.getQuantityString(R.plurals.folder_count, card.shown.size, card.shown.size)
                showInfoText(card.folder.name, if (hints) getString(R.string.folder_info_hint, n) else n, rowChip(card.kind, getString(R.string.folder_eyebrow)))
                backdrop.show(card.shown.firstOrNull()?.art)
            }
            card is WidgetCard -> {
                val hint = getString(when (card.widget.base) { WidgetKind.STATS -> R.string.widget_stats_hint; WidgetKind.PHOTOS -> if (card.photoName != null) R.string.photos_hint else R.string.widget_open_hint; else -> R.string.widget_open_hint })
                showInfoText(card.app?.label ?: Widgets.name(this, card.widget), if (hints) hint else "", rowChip(RowKind.WIDGETS, getString(R.string.row_widgets)))
                backdrop.show(null)
            }
            card is InputCard -> {
                val device = card.input.device ?: getString(R.string.qs_input_meta)
                showInfoText(card.input.label, if (hints) getString(R.string.info_input_meta, device) else device, rowChip(RowKind.INPUTS, getString(R.string.info_eyebrow_input)))
                backdrop.show(null)
            }
            card is WatchCard && card.kind == RowKind.CHANNELS -> {
                val app = card.item.packageName?.let { pkg -> apps.firstOrNull { it.packageName == pkg } }
                val row = channelName(card)
                showInfoText(card.item.title, FeedLive.infoLine(card.item.episodeTitle, app?.label, row, if (hints) getString(R.string.info_channel_hint) else null),
                    rowChip(RowKind.CHANNELS, row))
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
        followApp(current?.app?.art ?: when (card) {
            is AppCard -> card.app.art
            is FolderCard -> card.shown.firstOrNull()?.art
            is WatchCard -> apps.firstOrNull { it.packageName == card.item.packageName }?.art
            else -> null
        })
    }

    /** Accent › From focused app: the colour of the app behind what has focus, or the theme's own when there is none, never the last card's. */
    private fun followApp(art: CardArt?) {
        if (state.settings.accent == AccentMode.APP) setAccent(art?.tint)
    }

    /** The row's name for the chip over the title, or none when the row already shows that name above its cards. */
    private fun rowChip(kind: RowKind, name: String): String = if (state.settings.style.row(kind).title) "" else name

    internal fun showInfoText(title: String, meta: String, eyebrow: String) {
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
            // That also stops the live preview's shrink or growth part-way: finish it here, or the headline stays small.
            val scale = if (staged) previewScale else 1f
            infoBox.scaleX = scale; infoBox.scaleY = scale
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
            place = null; placed = false
            lastKeyAt = SystemClock.uptimeMillis()
            armIdleTidy()
            saver.arm()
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
        if (saver.key(event)) return true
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

    internal fun direction(keyCode: Int): Int? = when (keyCode) {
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
        glideFrom = focused as? FocusCard
        try { step(focused, direction) } finally { glideFrom = null }
        // App shortcuts start on the side focus came from.
        (window.currentFocus as? WidgetCard)?.takeIf { it !== focused && it.app != null }?.let { it.enter(direction); widgetApp[it.widget] = it.app?.packageName; updateInfo(it) }
    }

    private fun step(focused: View?, direction: Int) {
        // The status capsule's buttons, left to right; hidden ones are skipped.
        val bar = listOf(statusIcons.networkButton, statusIcons.bluetoothButton, bellButton, profileButton, searchButton, quickButton, customiseButton)
            .filter { it.visibility == View.VISIBLE && (it.parent as? View)?.visibility != View.GONE }
        val at = bar.indexOfFirst { it === focused }
        homeStage?.takeIf { !rowsPage }?.let { st ->
            if (at < 0) {
                // Up off the top of the layout goes to the top bar, as from the first row; Down
                // off its bottom to the rows below, when they are on.
                if (!st.step(focused, direction)) when (direction) {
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
        (focused as? SectionTabView)?.let { navigateTabs(it, direction); return }
        val card = focused as? FocusCard
        val rowIndex = navRows.indexOfFirst { row -> row.cards.any { it === card } }
        if (card == null || rowIndex < 0) {
            (navRows.firstOrNull()?.cards?.firstOrNull() ?: customiseButton).requestFocus()
            return
        }
        val row = navRows[rowIndex]
        val col = row.cards.indexOf(card)
        // App shortcuts: the arrows go through its apps before they leave it.
        if (card is WidgetCard && card.step(direction)) { widgetApp[card.widget] = card.app?.packageName; updateInfo(card); return }
        // Free widgets can sit on two lines (a Scores widget under the clock): Up and Down go
        // to the widget above or below before leaving them.
        if (row.anchor === widgetLayer && (direction == View.FOCUS_UP || direction == View.FOCUS_DOWN)) {
            stackedWidget(row, card, direction == View.FOCUS_DOWN)?.let { it.requestFocus(); return }
        }
        when (direction) {
            View.FOCUS_LEFT -> (row.cards.getOrNull(col - 1) ?: row.cards.lastOrNull()?.takeIf { carousel(row) })?.requestFocus() ?: endNudge.press(card, right = false)
            View.FOCUS_RIGHT -> (row.cards.getOrNull(col + 1) ?: row.cards.firstOrNull()?.takeIf { carousel(row) })?.requestFocus() ?: endNudge.press(card, right = true)
            View.FOCUS_UP -> row.section?.openTab?.requestFocus() ?: leaveUp(rowIndex, card)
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
    internal fun revealCard(card: FocusCard, placed: Boolean = false) {
        val row = navRows.firstOrNull { r -> r.cards.any { it === card } } ?: return
        // Free widgets float where they were put: nothing scrolls to them.
        if (row.anchor === widgetLayer) return
        // Just rebuilt (a new card size or look): it has no position until the layout, and scrolling by
        // that went to the top of Home and left the focused card off the screen. Not isLaidOut: a row put back
        // as it was built keeps its place without a layout of its own, so its cards never say they are laid out.
        if (!placed && (card.width == 0 || shelvesContent.isLayoutRequested)) {
            shelves.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    shelves.viewTreeObserver.removeOnPreDrawListener(this)
                    if (card.isFocused && card.width > 0) revealCard(card, placed = true)
                    return true
                }
            })
            return
        }
        // A grid on a panel: every line scrolls to the panel's top while the whole panel fits,
        // so its edge and title are never cut. A panel taller than the screen goes line by line.
        val anchor = if (row.kind != RowKind.ALL_APPS) row.anchor
            else shelvesContent.findViewWithTag<View>(GRID_PANEL_TAG)?.takeIf { it.height <= shelves.height } ?: row.anchor
        val rect = Rect()
        anchor.getDrawingRect(rect)
        shelvesContent.offsetDescendantRectToMyCoords(anchor, rect)
        val maxScroll = (shelvesContent.height - shelves.height).coerceAtLeast(0)
        // Moved down the screen: it lands that much lower, or its space would scroll away as you reach it.
        // A grid's space is above its first line only.
        val gap = if (row.kind == RowKind.CHANNELS || row === navRows.firstOrNull { it.kind == row.kind }) dp(state.settings.rowGaps[row.kind] ?: 0) else 0
        // The row's top lands just under the fade band, where the first row sits unscrolled.
        // With the hero, or Glide, the rows above stay where they are: scroll only as far as the row needs.
        val lined = if (row.kind == RowKind.CHANNELS && heroWanted(card)) {
            // Show art: the row stands at the screen's foot whichever way it was reached, the picture over it.
            (rect.bottom - shelves.height).coerceIn(0, maxScroll)
        } else if (heroWanted(card) || state.settings.scrollMode == ScrollMode.GLIDE) {
            val current = shelves.scrollY
            when {
                rect.top - dp(FADE_DP) < current -> Placement.landing(rect.top - dp(FADE_DP), rect.bottom, gap, shelves.height)
                rect.bottom > current + shelves.height -> rect.bottom - shelves.height
                else -> current
            }.coerceIn(0, maxScroll)
        } else if (anchor !== row.anchor) {
            // The panel: its top under the fade band if it all fits there, else its bottom on the screen's edge.
            Placement.landing(maxOf(rect.top - dp(FADE_DP), rect.bottom - shelves.height), rect.bottom, gap, shelves.height).coerceIn(0, maxScroll)
        } else Placement.landing(rect.top - dp(FADE_DP), rect.bottom, gap, shelves.height).coerceIn(0, maxScroll)
        // Under a tall hub the rows' window can be shorter than a row: the title gives way, so the focused card shows whole.
        val whole = Rect()
        card.getDrawingRect(whole)
        shelvesContent.offsetDescendantRectToMyCoords(card, whole)
        val targetY = maxOf(lined, minOf(whole.bottom + dp(CARD_PAD_DP), whole.centerY() + shelves.height / 2) - shelves.height).coerceIn(0, maxScroll)
        shelvesTarget = targetY
        animateScroll(shelves, "scrollY", targetY, step = rect.height())

        val scroller = row.scroller ?: return
        // A section's cards start inside its panel, which already stands in from the screen's edge.
        val margin = if (row.section != null) dp(FROST_PAD_DP) else sidePx()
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
        animateScroll(scroller, "scrollX", target.coerceIn(0, maxX), step = card.width)
    }

    /** Brings a section's tabs back under the fade band when the card below them had pushed them off. */
    private fun revealTabs(nav: NavRow) {
        // Just rebuilt: it has no place yet, and the scroll Home kept is the right one.
        if (nav.anchor.height == 0 || shelvesContent.isLayoutRequested) return
        val top = nav.anchor.top - dp(FADE_DP)
        if (top >= shelves.scrollY) return
        shelvesTarget = top.coerceAtLeast(0)
        animateScroll(shelves, "scrollY", shelvesTarget)
    }

    /** A row set to Carousel in its row settings (a one-card row has nothing to carry round). */
    internal fun carousel(row: NavRow) = row.cards.size > 1 && state.settings.style.row(row.kind).carousel

    /** The scroll running on each view and axis: a new key press gives it a new target. */
    private val scrolls = HashMap<Pair<View, String>, ScrollSpring>()

    /** [step]: how far one press usually scrolls this view. */
    private fun animateScroll(view: View, property: String, target: Int, step: Int = dp(200)) {
        val key = view to property
        val vertical = property == "scrollY"
        if (scrolls[key] == null && (if (vertical) view.scrollY else view.scrollX) == target) return
        // Off here, or in Android's own animator speed.
        if (Motion.off || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            scrolls[key]?.stop()
            if (vertical) view.scrollY = target else view.scrollX = target
            return
        }
        // Dropped when done, so a row rebuilt later is not held here.
        scrolls.getOrPut(key) { ScrollSpring(view, vertical) { scrolls.remove(key) } }.go(target, step)
    }

    /** The focus mark on its way between two cards in the rows. */
    private var glide: FocusGlide? = null
    /** The card a D-pad press is leaving, while the press is handled: only then does the mark glide. */
    private var glideFrom: FocusCard? = null
    internal val endNudge = EndNudge()

    /** Full animations only: Light and Reduced keep the plain jump. */
    private fun glideTo(card: FocusCard) {
        val from = glideFrom
        if (from == null || from === card || !Motion.full || !from.marks || !card.marks) { glide?.end(); return }
        val row = navRows.firstOrNull { r -> r.cards.any { it === card } }
        val same = row != null && row.cards.any { it === from }
        // A carousel brings the next card to the mark; the mark stays where it is.
        if (same && carousel(row!!)) { glide?.end(); return }
        (glide ?: FocusGlide(shelvesContent).also { glide = it }).go(from, card, if (same) row!!.scroller else null)
    }

    // ---------------------------------------------------------------- launch + actions

    internal fun switchInput(input: HdmiInput) {
        if (AppLock.isLocked(this, AppLock.inputKey(input.id))) { askPin(input.label) { openInput(input) }; return }
        openInput(input)
    }

    private fun openInput(input: HdmiInput) {
        openFromCard(input.label) { options ->
            try {
                startActivity(TvInputs.intent(this, input.id), options)
                returningFromApp = true
                true
            } catch (_: RuntimeException) {
                // No app for it, or not allowed.
                toast(getString(R.string.qs_unavailable))
                false
            }
        }
    }

    /**
     * The chosen opening from the focused card, for apps, inputs and Continue watching alike.
     * [start] starts it with the window animation it is given; false when nothing opened.
     */
    internal fun openFromCard(label: String, style: LaunchStyle = Motion.launch, start: (android.os.Bundle?) -> Boolean) {
        // A second OK while the card is still growing: it is already on its way.
        if (launchCover != null && !paused) return
        dropSettling()
        val card = launchFrom()
        openedFrom = card?.let { it to style }
        if (card == null || !LaunchMotion.drawsCover(style)) { start(LaunchMotion.options(this, card, style)); return }
        // Core grows the card to the whole screen, and the app fades in over it.
        dropCover()
        launchCover = LaunchMotion.cover(this, card, label, style) { if (!start(LaunchMotion.options(this, null, style, covered = true))) dropCover() }
        // Once the app starts Home pauses, and the cover stays until Home is out of sight, however
        // slowly the app comes up. If nothing took over, Home is uncovered after a while.
        launchCover?.let { c -> c.postDelayed({ if (launchCover === c && !paused) dropCover() }, COVER_GIVE_UP_MS) }
    }

    /** The card, and opening, the app in front came from. */
    private var openedFrom: Pair<View, LaunchStyle>? = null
    /** The card on its way back, just after returning. */
    private var settling: View? = null

    private fun dropSettling() {
        settling?.let { (it.parent as? ViewGroup)?.removeView(it) }
        settling = null
    }

    /** Set when Home hands over to an app or input, so the rows slide back in on return. */
    internal var returningFromApp = false

    /**
     * Rows rise into place one after another: fully on the first paint, a shorter
     * lift on the way back from an app. Off: rows just appear.
     */
    internal fun riseRows(gentle: Boolean, preview: Boolean = false) {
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
    internal fun launchFrom(): View? = window.currentFocus?.takeIf { it is FocusCard || it is SourceTile || (it is HexCell && it.source != null) }

    /** Cover, while it is on screen: taken away once Home is out of sight or back in front. */
    private var launchCover: View? = null

    /** Between onPause and onResume: something else is in front of Home. */
    internal var paused = false

    // ---------------------------------------------------------------- freeing memory when idle

    internal fun tidyWaitLabel(m: Int) = resources.getQuantityString(R.plurals.tidy_after, m, m)

    /** The last tidy-up, as one line: "Freed 410 MB, 6 apps · 03:12 · screen off". */
    private fun tidyLastLine(): String {
        val r = IdleTidy.last(this) ?: return getString(R.string.tidy_never)
        val time = CoreTime.format(this).format(java.util.Date(r.at))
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
    internal fun tidyPage(): PanelPage {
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

    /** An air mouse or a touch screen: someone is there. */
    override fun onUserInteraction() {
        super.onUserInteraction()
        saver.arm()
    }

    /** Whether the screensaver may come up now: Home in front, and nothing on it that is being watched or waits for an answer. */
    internal fun saverMayStart(): Boolean = !paused && hasWindowFocus() && intro?.isPlaying != true && KeyRemap.learner == null &&
        !(::setup.isInitialized && setup.isOpen) && !(::updatePrompt.isInitialized && updatePrompt.isOpen) && homeStage?.livePlaying != true

    /** Under the screensaver Home's own motion stops; it picks up where it was after. */
    internal fun homeRests(on: Boolean) {
        if (!::backdrop.isInitialized) return
        if (on) {
            motion.suspend()
            live.suspend()
            backdrop.stopDrift()
            if (::perfWatch.isInitialized) perfWatch.paused = true
        } else if (!paused) {
            if (state.settings.backdrop == Backdrop.MOTION && !Performance.light) motion.resume()
            live.resume()
            if (!showArt.covers) backdrop.startDrift()
            if (::perfWatch.isInitialized && !panel.isOpen) perfWatch.paused = false
        }
    }

    /** Starts the untouched-Home wait over; every key press calls it. */
    internal fun armIdleTidy() {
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
    internal fun openSearch(voice: Boolean) {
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

    internal fun launchApp(app: LaunchableApp) {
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
        // The app's own page can pick its opening; otherwise Look's.
        openFromCard(app.label, AppTweaks.launch(this, app.packageName) ?: Motion.launch) { options -> startApp(app, intent, options) }
    }

    private fun startApp(app: LaunchableApp, intent: Intent, options: android.os.Bundle?): Boolean = try {
        startActivity(intent, options)
        returningFromApp = true
        LauncherPreferences.recordLaunch(applicationContext, app.packageName)
        true
    } catch (_: ActivityNotFoundException) {
        toast(getString(R.string.app_no_longer_available, app.label))
        refreshApps()
        false
    } catch (_: SecurityException) {
        toast(getString(R.string.app_launch_blocked, app.label))
        false
    }

    internal fun openAppInfo(app: LaunchableApp) {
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

    internal fun openHomeSettings() {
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

    internal fun toast(message: String) = Notice.show(this, message)

    internal fun showCut(dialog: android.app.Dialog) = showInCore(dialog)

    /**
     * Weather location: type a city, "City, State" or a postcode with the TV keyboard;
     * an empty box goes back to the time zone's city. The place is looked up before it
     * is kept, so a typo says so instead of leaving the weather blank.
     */
    // ---------------------------------------------------------------- PIN lock

    /** Runs [then] at once when there is no PIN or it was given this visit; otherwise after the PIN. */
    internal fun withPin(then: () -> Unit) {
        if (panel.crawling) throw SidePanel.CrawlStop
        if (!AppLock.hasPin(this) || AppLock.unlocked) then() else askPin(message = getString(R.string.lock_enter_settings)) { AppLock.unlocked = true; then() }
    }

    /** Hold OK on an app or input: lock it behind the PIN, or take the lock off. */
    internal fun lockItem(key: String, label: String): PanelItem {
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

    /** A PIN typed on Core's own pad ([PinPad]). */
    internal fun pinDialog(title: String, message: String, onEntered: (String, android.app.AlertDialog, android.widget.EditText) -> Unit) {
        lateinit var dialog: android.app.AlertDialog
        lateinit var pad: PinPad
        pad = PinPad(this, AppLock.MAX_DIGITS) { if (dialog.isShowing) onEntered(pad.field.text.toString(), dialog, pad.field) }
        val box = FrameLayout(this).apply { setPadding(dp(24), dp(12), dp(24), 0); addView(pad) }
        dialog = android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title).setMessage(message).setView(box)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .setOnKeyListener { _, code, event -> pad.onKey(code, event) }
            .create()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        dialog.setOnShowListener {
            // The pad has its own OK.
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).apply {
                setOnClickListener { onEntered(pad.field.text.toString(), dialog, pad.field) }
                visibility = View.GONE
            }
            pad.start()
        }
        showCut(dialog)
    }

    /** The PIN, then [then]. A wrong PIN says so and stays open; five in a row wait 30 seconds. */
    internal fun askPin(what: String = "", message: String = getString(R.string.lock_enter_message, what), then: () -> Unit) {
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
    internal fun askNewPin(keep: ((String) -> Unit)? = null, then: () -> Unit) {
        pinDialog(getString(R.string.lock_new_title), getString(R.string.lock_new_message, AppLock.MIN_DIGITS, AppLock.MAX_DIGITS)) { first, dialog, field ->
            if (!AppLock.validPin(first)) { field.setText(""); toast(getString(R.string.lock_new_invalid, AppLock.MIN_DIGITS, AppLock.MAX_DIGITS)); return@pinDialog }
            dialog.dismiss()
            pinDialog(getString(R.string.lock_new_title), getString(R.string.lock_again_message)) { second, d2, _ ->
                d2.dismiss()
                if (second != first) { toast(getString(R.string.lock_mismatch)); return@pinDialog }
                if (keep != null) { keep(first); then(); return@pinDialog }
                AppLock.setPin(applicationContext, first)
                AppLock.unlocked = true
                KidsLimits.start(applicationContext)
                toast(getString(R.string.lock_set))
                then()
            }
        }
    }

    /** Customise › Apps › PIN lock: reached only with the PIN (or before there is one). */
    internal fun lockPage(): PanelPage {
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
                AppLock.clear(applicationContext); KidsLimits.start(applicationContext); toast(getString(R.string.lock_cleared)); panel.refresh()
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

    internal fun askWeatherLocation() {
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

    /** The favourites in a new order, from the phone; what is on screen moves with it. */
    internal fun orderFavourites(order: List<String>) {
        LauncherPreferences.reorderFavourites(applicationContext, order, installedInOrder())
        state = state.copy(favourites = order)
        refreshApps()
    }

    internal fun setFavourite(app: LaunchableApp, favourite: Boolean, announce: Boolean) {
        LauncherPreferences.setFavourite(applicationContext, app.packageName, favourite, installedInOrder())
        state = state.copy(favourites = if (favourite) state.favourites - app.packageName + app.packageName else state.favourites - app.packageName)
        if (announce) toast(getString(if (favourite) R.string.toast_favourite_added else R.string.toast_favourite_removed, app.label))
        // Adding a favourite brings back a Favourites row the user removed: otherwise it would vanish.
        if (favourite && !state.settings.showFavourites) { updateSettings { it.copy(showFavourites = true) }; return }
        refreshApps()
    }

    internal fun setHidden(app: LaunchableApp, hidden: Boolean, announce: Boolean) {
        LauncherPreferences.setHidden(applicationContext, app.packageName, hidden)
        state = state.copy(hidden = if (hidden) state.hidden + app.packageName else state.hidden - app.packageName)
        if (announce) toast(getString(if (hidden) R.string.toast_hidden else R.string.toast_shown, app.label))
        refreshApps()
    }

    /** The saved settings while a page previews another value on the home behind it. */
    internal var previewBase: HomeSettings? = null

    /** Shows [change] on the home without saving it; Back or closing the panel puts the saved look back. */
    internal fun preview(change: (HomeSettings) -> HomeSettings) {
        val base = previewBase ?: state.settings.also { previewBase = it }
        show(change(base))
    }

    private fun endPreview() {
        val base = previewBase ?: return
        previewBase = null
        show(base)
    }

    internal fun show(settings: HomeSettings) {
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
    internal fun updateSettings(undoLabel: String? = null, change: (HomeSettings) -> HomeSettings) {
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
        // A layout shows its own settings at once; the scan below draws it again only if the apps changed too.
        if (homeStage != null && loaded) renderStage()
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
        // With the top bar at the bottom (or being tried there), the pill moves up so it never covers it;
        // and while cards are sized, so it does not cover the cards.
        val barLow = placing is Placing.Size || (placing as? Placing.Bar)?.place?.bottom ?: state.settings.topBarPlace.bottom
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
    internal fun startRowMove(kind: RowKind) {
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
        val own = customScale(RowKind.FAVOURITES)
        val gap = dp(if (own > 0) CardScale.gapDp(own) else gapDp(perRow(RowKind.FAVOURITES, row.cards.size)))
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

    /** Home makes room for a sheet: small beside it with the live preview on, a step back without. */
    private fun besideSheet(on: Boolean) {
        if (!on) { stage(false); recede(false) }
        else if (state.settings.livePreview && !bellOpened) stage(true) else recede(true)
    }

    /**
     * [fromBell]: laid over Home at full size, as Quick settings is, and closing it goes back to the bell.
     * [anchor]: the card a small menu opens beside.
     */
    internal fun openPanel(fromBell: Boolean = false, anchor: (() -> View?)? = null, page: () -> PanelPage) {
        if (AppLock.customiseLocked(this) && !AppLock.unlocked) {
            askPin(getString(R.string.customise_title)) { AppLock.unlocked = true; openPanel(fromBell, anchor, page) }
            return
        }
        // Nothing behind the panel can take focus while it is open.
        shelves.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        topBar.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        bellOpened = fromBell
        panel.anchor = anchor
        panel.open(page)
    }

    /** Hold OK on a Continue Watching, input or Add card: straight to that row's settings. */
    private fun openRowSettings(card: FocusCard) {
        lastCard = card.kind to cardKey(card)
        val game = (card as? WatchCard)?.item?.takeIf { it.game != null }
        val row = card.tag as? AppChannel
        if (game != null && row != null) { openPanel { gamePage(game, row) }; return }
        val watchApp = if (card.kind == RowKind.CONTINUE) (card as? WatchCard)?.item?.packageName else null
        val scoresWidget = (card as? WidgetCard)?.widget == WidgetKind.SCORES
        openPanel { rowStylePage(card.kind, card.tag as? AppChannel, watchApp, scoresWidget) }
    }

    /** "Remove this row", in every row's hold-OK menu: one app's channel, or the whole row. */
    internal fun removeRowItem(kind: RowKind, channel: AppChannel? = null): PanelItem =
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

    private fun openAppOptions(card: AppCard) = openAppOptions(card.app, card.kind, card)

    /**
     * An app's own menu, from any Home layout (a row card, or a source in Control Room, Now Line or
     * Hive): a few things to do with it, beside its card. More settings opens the page with the rest.
     */
    private fun openAppOptions(app: LaunchableApp, kind: RowKind, card: View? = window.currentFocus) {
        lastCard = kind to app.packageName
        // Its card as it is when asked: a rename or new art puts a new one in its place.
        val from = card?.takeIf { it.isAttachedToWindow && !panel.hasFocus() }
        openPanel(anchor = { from?.takeIf { it.isAttachedToWindow && it.isShown } ?: cardFor(kind to app.packageName) }) { appMenu(current(app), kind) }
    }

    /** The app as it is now: a rename or new art redraws the card, so it is looked up again. */
    private fun current(app: LaunchableApp) = apps.firstOrNull { it.packageName == app.packageName } ?: app

    /** What holding OK on an app opens: what people do with one, and the way to everything else about it. */
    private fun appMenu(app: LaunchableApp, kind: RowKind): PanelPage {
        val pkg = app.packageName
        val favourite = pkg in state.favourites
        val items = buildList {
            add(PanelItem(getString(R.string.option_open), icon = R.drawable.opt_open) { panel.close(); launchApp(app) })
            add(PanelItem(getString(if (favourite) R.string.option_remove_favourite else R.string.option_add_favourite), icon = R.drawable.opt_star) {
                panel.close(); setFavourite(app, !favourite, announce = true)
            })
            if ((kind == RowKind.FAVOURITES && state.favourites.size > 1) || kind == RowKind.ALL_APPS) {
                add(PanelItem(getString(R.string.option_move), icon = R.drawable.qs_move) { (cardFor(kind to pkg) as? AppCard)?.let { startMove(it) } })
            }
            add(PanelItem(getString(R.string.folder_option_add), value = Folders.of(this@LauncherActivity, pkg)?.name, icon = R.drawable.opt_folder,
                kind = ItemKind.NAV) { folderPickFrom = kind to pkg; panel.push { folderPickPage(app) } })
            if (pkg in state.hidden) {
                add(PanelItem(getString(R.string.option_unhide), icon = R.drawable.opt_show) { panel.close(); setHidden(app, false, announce = true) })
            } else {
                add(PanelItem(getString(R.string.option_hide), icon = R.drawable.opt_hide) { panel.close(); setHidden(app, true, announce = true) })
            }
            add(lockItem(pkg, app.label).copy(meta = null, icon = R.drawable.opt_lock))
            add(PanelItem(getString(R.string.app_more_title), meta = getString(R.string.app_more_meta), icon = R.drawable.opt_more, section = "",
                kind = ItemKind.NAV) { panel.push { appPage(app, kind) } })
        }
        return PanelPage(eyebrow = app.label, title = app.label, items = items, form = PanelForm.MENU, picture = { appCard(app, kind) })
    }

    /**
     * The rest of an app's settings, all in view at once: what it is called and looks like, what else
     * its card does, and the row it sits in.
     */
    private fun appPage(of: LaunchableApp, kind: RowKind): PanelPage {
        val app = current(of)
        val pkg = app.packageName
        val shortcut = CardShortcuts.find(this, pkg)
        val stack = AppStacks.of(this, pkg)
        val scene = Scenes.of(this, pkg)
        val renamed = AppTweaks.names(this)[pkg] != null
        val opening = AppTweaks.launch(this, pkg)
        val customArt = pkg in state.customArt
        val items = buildList {
            add(PanelItem(getString(R.string.option_open), icon = R.drawable.opt_open) { panel.close(); launchApp(app) })
            add(PanelItem(getString(R.string.option_app_info), meta = getString(R.string.option_app_info_meta), icon = R.drawable.set_info) {
                panel.close(); openAppInfo(app)
            })
            // From a card to the settings that shape every card.
            add(PanelItem(getString(R.string.app_section_every), meta = getString(R.string.option_style_cards_meta), icon = R.drawable.set_cards,
                kind = ItemKind.NAV) { panel.push { everyCardPage() } })
            // How this app looks.
            add(PanelItem(getString(R.string.app_name_title), value = app.label, meta = getString(R.string.app_name_meta),
                icon = R.drawable.qs_picture, section = getString(R.string.group_look), changed = renamed,
                reset = if (renamed) ({ renameApp(app, "") }) else null) {
                askLiveText(R.string.app_name_title, R.string.app_name_ask, app.label, secret = false, plain = true) { typed -> renameApp(app, typed) }
            })
            add(PanelItem(getString(R.string.option_change_artwork), value = getString(if (customArt) R.string.option_artwork_custom else R.string.option_artwork_default),
                meta = getString(R.string.app_art_meta), changed = customArt) { openArtworkPicker(app) })
            add(cycle(getString(R.string.app_launch_title), listOf<LaunchStyle?>(null) + LaunchStyle.entries, opening,
                { st -> st?.let(this@LauncherActivity::launchLabel) ?: getString(R.string.app_launch_follow, launchLabel(Motion.launch)) },
                meta = getString(R.string.app_launch_meta)) { st ->
                AppTweaks.setLaunch(applicationContext, pkg, st)
                panel.refresh()
            }.copy(
                // Following Look is the default: a dot when the app has its own, and holding OK goes back to Look.
                changed = opening != null,
                reset = if (opening != null) ({ AppTweaks.setLaunch(applicationContext, pkg, null); panel.refresh() }) else null,
            ))
            // What is set here and under Extras, back to how the app comes.
            val made = listOf(renamed, customArt, opening != null, shortcut != null, stack.isNotEmpty(), !scene.isEmpty).count { it }
            if (made > 0) add(PanelItem(getString(R.string.app_reset_title), meta = resources.getQuantityString(R.plurals.app_reset_meta, made, made)) {
                resetApp(app)
            })
            // What else its card does.
            add(PanelItem(getString(R.string.option_double_press), value = shortcut?.let(this@LauncherActivity::actionLabel) ?: getString(R.string.value_off),
                meta = getString(R.string.option_double_press_meta), kind = ItemKind.NAV, icon = R.drawable.opt_extras, section = getString(R.string.app_section_extras), changed = shortcut != null) { panel.push { shortcutPage(app) } })
            if (kind == RowKind.FAVOURITES) {
                add(PanelItem(getString(R.string.option_stack), value = if (stack.isEmpty()) getString(R.string.value_off) else resources.getQuantityString(R.plurals.stack_apps, stack.size, stack.size),
                    meta = getString(R.string.option_stack_meta), kind = ItemKind.NAV, changed = stack.isNotEmpty()) { panel.push { stackPage(app) } })
            }
            add(PanelItem(getString(R.string.option_scene), value = getString(if (scene.isEmpty) R.string.value_off else R.string.value_on),
                meta = getString(R.string.option_scene_meta), kind = ItemKind.NAV, changed = !scene.isEmpty) { panel.push { scenePage(app) } })
            add(toggle(getString(R.string.tidy_keep_list), IdleTidy.kept(this@LauncherActivity, pkg), getString(R.string.tidy_keep_meta)) { v ->
                IdleTidy.setKept(applicationContext, pkg, v); panel.refresh()
            })
            // The row this card sits in.
            add(PanelItem(getString(R.string.row_settings), meta = getString(R.string.option_row_settings_meta),
                kind = ItemKind.NAV, icon = R.drawable.set_layout, section = rowName(kind)) { panel.push { rowStylePage(kind) } })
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
        }
        return PanelPage(
            eyebrow = getString(if (app.tvOptimized) R.string.info_tv_app else R.string.info_app) + "  \u00B7  " + rowName(kind),
            title = app.label,
            items = items,
            start = items.indexOfFirst { it.section != null },
            form = PanelForm.BOARD,
            picture = { appCard(app, kind) },
        )
    }

    /** From one app's page to what every card shares. */
    private fun everyCardPage(): PanelPage = PanelPage(getString(R.string.options_eyebrow), getString(R.string.app_section_every), items = buildList {
            add(PanelItem(getString(R.string.option_style_cards), meta = getString(R.string.option_style_cards_meta), kind = ItemKind.NAV) { panel.push { cardsPage() } })
            add(PanelItem(getString(R.string.option_style_rows), meta = getString(R.string.option_style_rows_meta), kind = ItemKind.NAV) { panel.push { rowsPage() } })
    })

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

    internal fun openQuickSettings(fromButton: Boolean = true) {
        quickOpenedFromButton = fromButton
        if (!fromButton) (window.currentFocus as? FocusCard)?.let { lastCard = focusedIdentity() }
        finishMove()
        shelves.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        topBar.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        quick.open()
    }

    /** An app or an "input:<id>" from Quick settings, by way of the PIN when it is locked. */
    internal fun openByKey(key: String) {
        val input = TvInputs.hdmi(this).firstOrNull { AppLock.inputKey(it.id) == key }
        if (input != null) { switchInput(input); return }
        val app = apps.firstOrNull { it.packageName == key }
        when {
            app != null -> launchApp(app)
            // Opened from another app before Home has read the apps: once more when it has.
            apps.isEmpty() && !isDestroyed -> pendingKey = key
        }
    }

    /** What [openByKey] could not open yet; the next list of apps does. */
    internal var pendingKey: String? = null

    internal fun openCustomise() {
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
        else -> noPortText()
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
    internal fun freeUpMemory() {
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
    /** Simple's Customise shows everything until the panel closes ([Simple]), and so does a search result. */
    internal var showAllCustomise = false

    // ---------------------------------------------------------------- profiles
    // ---------------------------------------------------------------- undo

    /**
     * The last changes made in Customise, for the Undo row at the foot of its pages: Home's settings,
     * each app's page, remote buttons, Quick settings, folders, feed rows and profiles. Each step is
     * the settings files as they were ([SettingsSnapshot]).
     */
    internal val undo = carriedUndo ?: Undo<Map<String, Map<String, Any>>>()
    init { carriedUndo = null }
    internal var undoing = false
    /** Actions being noted right now (they nest: a row's press may run updateSettings). */
    internal var recording = 0
    /** A better name for the step being noted than the row's own (set inside the action). */
    internal var relabel: String? = null
    /** Counts undos, so a press that ran one is not noted as a change of its own. */
    internal var undoCount = 0

    // ---------------------------------------------------------------- edit what you are looking at

    /** Menu was held: the panel it opened has already taken the press, so letting go does nothing more. */
    private var menuHeld = false

    /** Whether Home is shrunk into the live preview beside Customise. */
    internal var staged = false

    internal val pivotKeeper = android.view.ViewTreeObserver.OnGlobalLayoutListener {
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
    internal val shrunk: MutableSet<View> = java.util.Collections.newSetFromMap(java.util.WeakHashMap())

    internal var previewFrame: PreviewFrame? = null
    /** The small screen's rectangle on Home, for the spotlight; the frame view also holds its header above it. */
    internal var previewScreen: android.graphics.RectF? = null
    internal var previewCaption: TextView? = null

    internal var previewScale = 1f
    internal var previewPivotX = 0f
    internal var previewH = 0f
    internal var previewSpot: PreviewSpot? = null
    internal var currentSpot: Spot? = null
    internal var spotFaded = false

    // ---------------------------------------------------------------- colours
    // ---------------------------------------------------------------- text and fonts
    internal var pendingFont: FontRole? = null

    // ---------------------------------------------------------------- per-row settings
    /** Launchable apps installed from a file that no source covers yet, read off the main thread. */
    internal var sideloaded: List<LaunchableApp>? = null
    internal var sideloadedLoading = false

    // ---------------------------------------------------------------- make it yours

    /** Home as it was when Make it yours opened; null while it is closed. */
    internal var yoursBefore: HomeSettings? = null
    /** The settings files when Make it yours began: its four answers are one Undo step. */
    internal var yoursSnapshot: Map<String, Map<String, Any>>? = null
    /** "A wallpaper" was the answer: its picker opens when the questions end. */
    internal var yoursWallpaper = false

    // ---------------------------------------------------------------- first-run setup

    internal var favouritesAfterSetup = false
    /** The rail's diamond, repainted when Customise › Look › Diamonds changes. */
    internal var railDiamond: ImageView? = null

    /** Setup's new steps once, for anyone who finished setup before they existed. */
    internal var whatsNewOpen = false

    // ---------------------------------------------------------------- remote buttons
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

    // ---------------------------------------------------------------- 0.4.1: search, card extras, tune, glance
    internal var hiddenUnderGuide: List<View> = emptyList()

    /** Customise's rows as read since the last change; null once a setting changes or Customise closes. */
    internal var settingIndex: List<SmartSearch.SettingRow>? = null
    /** The last complete read, kept while a fresh one is under way: names rarely change between reads. */
    internal var lastSettingIndex: List<SmartSearch.SettingRow> = emptyList()
    /** The wallpaper last put behind a widget, as "widget:wallpaper": it is on the widget, so its row no longer shows it across Home. */
    internal var pictureWall: String? = null
    internal var settingCrawl: SidePanel.Crawl? = null
    /** The read in [settingIndex] stopped at a page that failed: it serves this search, and the next one reads again. */
    internal var settingIndexPartial = false

    // ---------------------------------------------------------------- free placement

    private fun screenWDp() = resources.configuration.screenWidthDp
    private fun screenHDp() = resources.configuration.screenHeightDp

    private fun spotOf(kind: WidgetKind): WidgetSpot {
        val s = state.settings
        val index = s.widgets.indexOf(kind).coerceAtLeast(0)
        if (s.widgetPlace == WidgetPlace.HUB) return hubSpots(s).getOrElse(index) { WidgetSpot(0, 0) }
        val size = widgetLookOf(kind).size
        return s.widgetSpots[kind]?.copy(size = size) ?: Placement.defaultSpots(s.widgets.map { widgetLookOf(it).size }, screenWDp(), screenHDp()).getOrElse(index) { Placement.defaultSpot(index, screenWDp(), screenHDp(), size) }
    }

    /** The hub's spots, in widget order: one line under the top bar (or at the top, when the bar is at the bottom), lined up with the rows. */
    private fun hubSpots(s: HomeSettings): List<WidgetSpot> =
        Placement.hubSpots(s.widgets.map { s.widgetLooks[it]?.size ?: WidgetSize.MEDIUM }, screenWDp(), screenHDp(), SAFE_Y + (if (s.topBarPlace.bottom) 0 else TOP_BAR_DP) + 8, sideDp(s.sideMargin), s.rowsAlign)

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
            // With their sizes on: a widget made wider moves aside before it covers the next one.
            val sized = s.widgetSpots.mapValues { (kind, spot) -> spot.copy(size = widgetLookOf(kind).size) }
            val settled = Placement.settle(want, sized, screenWDp(), screenHDp())
            if (settled != sized) {
                state = state.copy(settings = s.copy(widgetSpots = settled))
                LauncherPreferences.saveSettings(applicationContext, state.settings)
            }
        }
        // A widget added to ones already placed takes open space, and keeps it.
        val missing = want.filter { it !in state.settings.widgetSpots }
        if (free && missing.isNotEmpty() && state.settings.widgetSpots.isNotEmpty()) {
            val spots = state.settings.widgetSpots.toMutableMap()
            missing.forEach { kind -> spots[kind] = Placement.openSpot(spots.filterKeys { it in want }.map { (k, sp) -> sp.copy(size = widgetLookOf(k).size) }, want.indexOf(kind), screenWDp(), screenHDp(), widgetLookOf(kind).size) }
            state = state.copy(settings = state.settings.copy(widgetSpots = spots))
            LauncherPreferences.saveSettings(applicationContext, state.settings)
        }
        applyLayout(state.settings)
        val moving = (placing as? Placing.Widget)?.card
        val hubLook = if (free) null else s.hubLook
        cards.forEach { if (it !== moving) positionWidget(it, spotOf(it.widget)); it.applyStyle(widgetStyleOf(it.widget), hubLook, widgetLookOf(it.widget)); updateWidgetPicture(it) }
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
        val h = dp(Placement.hubHeight(hubSpots(state.settings)))
        val cells = cards.map { card ->
            val spot = spotOf(card.widget)
            val left = m.widthPixels * spot.x / 1000f
            val top = m.heightPixels * spot.y / 1000f
            android.graphics.RectF(left, top, left + dp(spot.wDp), top + h)
        }
        hubBackdrop.show(look, cells, cards.map { it.widget == WidgetKind.CLOCK })
    }

    private fun positionWidget(card: WidgetCard, spot: WidgetSpot) {
        val w = dp(spot.wDp)
        // On one line, hub widgets are narrowed to fit but keep the full height for their lines of text.
        val h = dp(if (state.settings.widgetPlace == WidgetPlace.HUB) Placement.hubHeight(hubSpots(state.settings)) else spot.hDp)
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
                *(if (card.widget == WidgetKind.CLOCK) (listOf(clockFaceItem()) + clockItems()).toTypedArray() else emptyArray()),
                *(if (card.widget == WidgetKind.WEATHER) weatherWidgetItems().toTypedArray() else emptyArray()),
                *ownWidgetItems(card.widget).toTypedArray(),
                *(if (card.widget == WidgetKind.SCORES) scoresItems().toTypedArray() else emptyArray()),
                PanelItem(getString(R.string.widget_move), meta = getString(R.string.widget_move_meta)) { startWidgetPlacing(card) },
                widgetPageItem(card.widget),
                widgetSizeItem(card.widget),
                // In the hub one look covers them all, but for what this widget's page changes; a free widget's box is on its page.
                *(if (s.widgetPlace == WidgetPlace.HUB) arrayOf(hubLookItem(s)) else emptyArray()),
                *anotherWidgetItems(listOf(card.widget)).toTypedArray(),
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

    internal fun widgetStyleLabel(st: WidgetStyle) = getString(when (st) {
        WidgetStyle.CARD -> R.string.widget_style_card
        WidgetStyle.GLASS -> R.string.widget_style_glass
        WidgetStyle.BARE -> R.string.widget_style_bare
    })

    internal fun hubLookItem(s: HomeSettings) =
        cycle(getString(R.string.hub_look), HubLook.entries, s.hubLook, ::hubLookLabel, meta = getString(R.string.hub_look_meta), default = HomeSettings().hubLook) { v -> updateSettings { it.copy(hubLook = v) } }

    private fun hubLookLabel(l: HubLook) = getString(when (l) {
        HubLook.SHAPES -> R.string.hub_look_shapes
        HubLook.STRIP -> R.string.hub_look_strip
        HubLook.MASTHEAD -> R.string.hub_look_masthead
    })

    internal fun widgetPlaceLabel(p: WidgetPlace) = getString(if (p == WidgetPlace.FREE) R.string.widget_place_free else R.string.widget_place_hub)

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
            val spots = state.settings.widgets.associateWith { spotOf(it).copy(extra = 0) }
            updateSettings { s -> s.copy(widgetPlace = WidgetPlace.FREE, widgetSpots = s.widgetSpots + spots) }
            renderedKey = renderKey()
            renderShelves()
            card = (0 until widgetLayer.childCount).map { widgetLayer.getChildAt(it) }.filterIsInstance<WidgetCard>()
                .firstOrNull { it.widget == start.widget } ?: return
        }
        val spot = spotOf(card.widget).copy(extra = 0)
        placing = Placing.Widget(card, spot, spot)
        card.requestFocus()
        showMoveHint(getString(R.string.move_hint_widget, Widgets.name(this, card.widget)))
    }

    internal fun startBarPlacing() {
        panel.close()
        val now = state.settings.topBarPlace
        placing = Placing.Bar(now, now)
        customiseButton.requestFocus()
        showMoveHint(getString(R.string.move_hint_top_bar, topBarPlaceLabel(now)))
    }

    internal fun startGapPlacing(kind: RowKind) {
        panel.close()
        val gap = state.settings.rowGaps[kind] ?: 0
        placing = Placing.RowGap(kind, gap, gap)
        showMoveHint(getString(R.string.move_hint_row_space, rowName(kind)))
    }

    /**
     * A card size of your own, sized on Home as a widget is: Up and Down grow and shrink the cards
     * of [kind], or of every row with no size of its own. Shown live and saved by OK.
     */
    internal fun startCardSizing(kind: RowKind?) {
        val s = state.settings
        // The layouts carry the favourites and inputs themselves, and only Control Room's and Now Line's
        // tiles follow a card size: Hive's cells fill the screen, and the other rows are on the page below.
        val onTiles = homeStage != null && s.homeLayout != HomeLayout.HIVE && (kind == null || kind == RowKind.FAVOURITES)
        val hasRow = kind == null || navRows.any { it.kind == kind && it.cards.isNotEmpty() }
        if (!onTiles && (!hasRow || homeStage != null && !rowsPage && !rowsBelowOn())) {
            toast(getString(R.string.card_size_nothing))
            return
        }
        panel.close()
        fun of(size: CardSize) = when (size) { CardSize.COMPACT -> 85; CardSize.STANDARD -> 100; CardSize.LARGE -> 130 }
        val global = if (s.cardScale > 0) s.cardScale else of(s.cardSize)
        val row = kind?.let { s.style.row(it) }
        val now = when {
            row == null -> global
            row.scale > 0 -> row.scale
            else -> when (row.size) {
                RowSize.AUTO -> global
                RowSize.COMPACT -> of(CardSize.COMPACT)
                RowSize.STANDARD, RowSize.FIT -> of(CardSize.STANDARD)
                RowSize.LARGE -> of(CardSize.LARGE)
            }
        }
        // What is being sized has to be on screen.
        if (homeStage != null && !onTiles && !rowsPage) showRowsPage(true, focusRow = kind)
        // The rows from apps share one kind, so a card held in the third of them keeps the highlight.
        if (kind != null) {
            val rows = navRows.filter { it.kind == kind }
            val now = window.currentFocus
            if (rows.none { row -> row.cards.any { it === now } }) rows.firstOrNull()?.cards?.firstOrNull()?.takeIf { it.isShown }?.requestFocus()
        }
        placing = Placing.Size(kind, now, now)
        showMoveHint(getString(R.string.move_hint_widget_size, now))
    }

    private fun sized(s: HomeSettings, p: Placing.Size): HomeSettings {
        val kind = p.kind ?: return s.copy(cardScale = p.scale)
        return s.copy(style = s.style.withRow(kind, s.style.row(kind).copy(size = RowSize.AUTO, scale = p.scale)))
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
            is Placing.Size -> {
                if (dy == 0) return
                val next = CardScale.step(p.scale, -dy)
                if (next == p.scale) return
                p.scale = next
                showMoveHint(getString(R.string.move_hint_widget_size, next))
                preview { sized(it, p) }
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
            is Placing.Size -> if (save && p.scale != p.start) updateSettings(getString(R.string.setting_card_size)) { sized(it, p) } else endPreview()
            is Placing.RowGap -> if (save) updateSettings { it.copy(rowGaps = it.rowGaps + (p.kind to p.gap)) } else setRowGapLive(p.kind, p.start)
        }
    }

    /** The spacer above each of [kind]'s rows takes [gapDp] at once; the row and those under it move with it. */
    private fun setRowGapLive(kind: RowKind, gapDp: Int) {
        val spacers = (0 until shelvesContent.childCount).map { shelvesContent.getChildAt(it) }.filter { it.tag == GAP_TAG + kind.name }
        if (spacers.isEmpty()) return
        spacers.forEach { s -> s.layoutParams = s.layoutParams.apply { height = dp(gapDp) } }
        if (state.settings.rowsPlace == RowsPlace.BOTTOM) shelves.post { applyLayout(state.settings) }
    }

    /** A remote action run from Core itself (the key service runs the same ones over other apps). */
    internal fun performAction(action: KeyAction) {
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

    internal fun tunePage(): PanelPage {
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
    internal fun adbPage(): PanelPage {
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
                runMissingCommands()
            })
        }
        // Wireless debugging came with Android 11; before it, ADB over the network (port 5555) needs no pairing.
        val items = listOfNotNull(pairItem.takeIf { Build.VERSION.SDK_INT >= 30 }) + tools + commands.mapIndexed { i, (title, cmd, done) ->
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

    /** Every adb command not in effect yet, run by Core on this TV. */
    internal fun runMissingCommands() {
        toast(getString(R.string.adb_running))
        runNet {
            val (done, of) = AdbCommands.runMissing(applicationContext)
            // Refused or unreachable: say why, not "Done" over commands that never ran.
            val problem = AdbCommands.lastProblem
            runOnUiThread {
                toast(if (problem != null) adbProblem(problem) else getString(R.string.pair_done, done, of))
                if (panel.isOpen) panel.refresh()
                if (setup.isOpen) setup.refresh()
            }
        }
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
                    SelfAdb.Result.NoPort -> getString(noPortText())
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
    internal var onlyHomeArmed = false

    // ---------------------------------------------------------------- pairing, no computer
    /** A pairing this activity started: what to say when Core is back in front. */
    internal var pairWatching = false

    // ---------------------------------------------------------------- wallpaper

    internal val netLoader = Executors.newSingleThreadExecutor()
    /** Watch Next and app channels: local provider reads, never queued behind a poster download or the weather. */
    internal val localLoader = Executors.newSingleThreadExecutor()
    /** Posters: two at a time, and a card that has left the screen is skipped. */
    internal val artLoader = Executors.newFixedThreadPool(2)
    internal var catalog: List<CoreWallpaper>? = null
    internal var catalogLoading = false
    internal var previewKey: String? = null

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

    internal var askedForListings = false

    /** App channels (Google TV's app rows), loaded with Continue Watching. */
    internal var channels: List<AppChannel> = emptyList()

    /** The home feeds being watched, and the observer that reloads the rows when one changes. */
    internal var watchedFeeds: List<AppFeeds.Source> = emptyList()
    /** When the channel rows were last asked for: [FeedLive.due]. */
    internal var channelsReadAt = 0L
    /** Feed apps that share their live channels, and the channels of the one whose page is open. */
    internal var feedLiveApps: List<AppFeeds.Source> = emptyList()
    internal var feedLiveList: FeedLiveLists? = null
    /** What Radio Browser found for the last search; null while it is asked. */
    internal var radioFound: List<RadioStations.Found>? = null
    internal var radioFailed = false
    internal var feedLiveListLoading = false
    internal var feedObserver: android.database.ContentObserver? = null

    /** The channels page's list, read once per Customise visit. */
    internal var channelList: List<Triple<Long, String, String>>? = null
    internal var channelListLoading = false

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_LISTINGS) loadWatchNext()
        if (requestCode == REQUEST_NOTIFY && panel.isOpen) panel.refresh()
        if (::setup.isInitialized) setup.refresh()
    }

    /** Posters asked for, and when: a failed one is tried again after [ART_RETRY_MS], not on every render. */
    internal val artAsked = HashMap<String, Long>()

    // ---------------------------------------------------------------- core motion

    internal var motionCatalog: List<MotionLoop>? = null
    internal var motionLoading = false

    // ---------------------------------------------------------------- rows
    internal var deleteArmed: RowKind? = null

    // ---------------------------------------------------------------- folders
    /** The card whose options led to the folder picker: where focus goes back after a pick. */
    internal var folderPickFrom: Pair<RowKind, String?>? = null

    internal var folderDeleteArmed: String? = null

    /** The row being carried on the Row order page, or null. */
    internal var carrying: RowKind? = null

    // ---------------------------------------------------------------- quick settings customisation
    internal var carryingTile: QsItem? = null

    // ---------------------------------------------------------------- custom artwork
    // ---------------------------------------------------------------- input icons
    /** Decoded input icons, by stored choice: the Inputs row redraws often and a picture need only be read once. */
    internal val inputArtCache = HashMap<String, android.graphics.drawable.Drawable?>()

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
        if (packageName.startsWith(WIDGET_ART)) {
            val kind = WidgetKind.entries.firstOrNull { it.name == packageName.removePrefix(WIDGET_ART) } ?: return
            val several = data?.clipData
            if (kind.base == WidgetKind.PHOTOS) addPhotos(kind, (several?.let { c -> (0 until c.itemCount).mapNotNull { c.getItemAt(it).uri } } ?: listOfNotNull(uri))
                .map { one -> { contentResolver.openInputStream(one)?.use { WallpaperStore.readCapped(it) } } })
            else if (uri != null) takeWidgetPicture(kind) { contentResolver.openInputStream(uri)?.use { WallpaperStore.readCapped(it) } }
            return
        }
        if (packageName.startsWith(QS_ART)) {
            try {
                appLoader.execute {
                    val art = if (requestCode == REQUEST_PICK_IMAGE) uri?.let { CustomArtStore.importImage(applicationContext, it, "quick") }
                        else CustomArtStore.fromPickResult(applicationContext, data, "quick")
                    val icon = art?.let { QsIcons.keep(applicationContext, it) }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (icon == null) toast(getString(if (requestCode == REQUEST_PICK_IMAGE) R.string.art_image_failed else R.string.art_nothing_returned))
                        else setQsIcon(packageName.removePrefix(QS_ART), icon)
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

    /** Whether these are built yet: only this class can ask that of a lateinit field. */
    internal val panelReady get() = ::panel.isInitialized
    internal val setupReady get() = ::setup.isInitialized
    internal val glanceTextReady get() = ::glanceText.isInitialized
    internal val bellReady get() = ::bellButton.isInitialized
    internal val profileButtonReady get() = ::profileButton.isInitialized

    internal companion object {
        /** Home is on screen: read on another thread when Core Keys asks ([BridgeProvider.IN_FRONT]). */
        @Volatile var inFront = false

        /** What Undo puts back: one person's settings and the list of profiles. */
        /** How long the top bar stays after focus leaves it, with Fade when not in use on. */
        const val BAR_REST_MS = 5_000L
        /** [undo], handed to the Home built after a change of type or colours. */
        private var carriedUndo: Undo<Map<String, Map<String, Any>>>? = null
        val UNDO_FILES = SettingsSnapshot.FILES + Profiles.FILE + IdleTidy.FILE
        /** Cover comes away by itself after this, in case the app never shows. */
        const val COVER_GIVE_UP_MS = 4000L
        /** Home's cards are made by now even if the start-up intro never said it was over. */
        const val REVEAL_LATEST_MS = 5_000L
        /** Pictures move to graphics memory after this long without a key, one app each [MOVE_ART_GAP_MS]. */
        const val MOVE_ART_WAIT_MS = 2_000L
        const val MOVE_ART_GAP_MS = 60L
        /** A poster that did not arrive is asked for again after this long. */
        const val ART_RETRY_MS = 30_000L
        /** Card art is rendered at no more than 1080p's pixels per dp. */
        const val ART_MAX_DENSITY = 2f
        /** The largest square a layout draws an icon in, in dp. */
        const val ICON_MIN_DP = 64f
        val WEATHER_BACKOFF_MS = longArrayOf(60_000L, 5 * 60_000L, 30 * 60_000L)
        /** The rundown's place among the setup steps (Customise › System opens it on its own). */
        /** The tour is setup's last step; open() clamps this to it, however many steps come before. */
        const val SETUP_TOUR = Int.MAX_VALUE
        /** Just past the rows' gentle rise on return from an app (riseRows: 380 ms). */
        private const val RESUME_LOADS_DELAY_MS = 400L
        const val REQUEST_LISTINGS = 44
        const val KEY_LISTINGS_ASKED = "listings_asked"
        /** Not the settings file: Core Keys reloads that one on every write. */
        const val ASKED_FILE = "launcher_asked"
        const val REQUEST_RESTORE = 45
        const val REQUEST_LOOK = 46
        const val REQUEST_NOTIFY = 48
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
        /** From Quick settings over another app: an app or input behind the PIN, and a place in its own Customise pages. */
        const val EXTRA_OPEN_PHONE = "tv.corebuilds.launcher.OPEN_PHONE"
        const val EXTRA_OPEN_KEY = "tv.corebuilds.launcher.OPEN_KEY"
        const val EXTRA_QS_EDIT = "tv.corebuilds.launcher.QS_EDIT"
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

        /** How long focus rests on a section's tab before its cards are built. */
        const val TAB_REST_MS = 180L

        /** What an app's card shows: Google TV style, wide artwork with the title beneath. */
        val CHANNEL_INFO = WatchInfo(layout = WatchLayout.CARD, episode = true, timeLeft = false, doneBy = false, progress = true, appName = false)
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
        /** How long focus rests on a show before Show art changes the picture. */
        const val ART_REST_MS = 220L
        /** A tall card's height, in wide cards' heights. */
        const val POSTER_TALLER = 1.6f
        val CHANNEL_ART_INFO = WatchInfo(layout = WatchLayout.CARD, episode = true, timeLeft = false, doneBy = false, progress = true, appName = false, showArt = true)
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
        const val STATE_PLACE = "place"
        const val STATE_PLACE_ROW = "place_row"
        const val STATE_PLACE_STAYS = "place_stays"
        /** A card that has not come back by then would only pull the focus away from someone reading Home. */
        const val PLACE_WAIT_MS = 20_000L
        /** Input icons share the custom-art store, keyed by the input's id under this prefix. */
        const val INPUT_ART = "input:"
        const val QS_ART = "quick:"
        const val WIDGET_ART = "widget:"
        /** At most this many suggestions per pack for one app: banner, glyph and an alternate. */
        const val MAX_SUGGESTIONS = 3
        const val TITLE_MAX_SP = 34f
        const val TITLE_MIN_SP = 24f
    }
}
