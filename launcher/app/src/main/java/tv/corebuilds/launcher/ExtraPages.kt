package tv.corebuilds.launcher

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import java.util.Locale
import java.util.concurrent.RejectedExecutionException
import tv.corebuilds.launcher.LauncherActivity.Companion.ART_RETRY_MS

// Search, card extras, tuning and the glance line.
// Part of [LauncherActivity], which holds the state these pages show and change.

internal fun LauncherActivity.openCoreSearch() {
    if (panel.isOpen) panel.close()
    lastCard = null
    // Nothing behind the sheet can take focus: OK must never open a card the user cannot see.
    shelves.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    topBar.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    searchSheet.open()
}

/** Live TV's guide over Home; with no provider yet, its settings instead. */
internal fun LauncherActivity.openLiveGuide() {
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

internal fun LauncherActivity.searchSource(): Pair<List<SmartSearch.AppEntry>, List<SmartSearch.InputEntry>> {
    val shown = apps.filterNot { it.packageName in state.hidden }.map { SmartSearch.AppEntry(it.packageName, it.label) }
    val inputs = try { TvInputs.hdmi(this).map { SmartSearch.InputEntry(it.id, it.label, it.device) } } catch (_: RuntimeException) { emptyList() }
    return shown to inputs
}

/**
 * Every row of Customise for search, read from the pages themselves so it never goes stale.
 * Never waits: the main thread blocked for 904 ms reading 390 rows at once on core_xgimi.
 */
internal fun LauncherActivity.settingRows(): List<SmartSearch.SettingRow> = settingIndex ?: lastSettingIndex

/** Reads Customise a slice per frame, unless a read is fresh or already under way. */
internal fun LauncherActivity.warmSettingRows() {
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

internal fun LauncherActivity.dropSettingIndex() {
    settingIndex = null
    settingIndexPartial = false
    settingCrawl?.cancel()
    settingCrawl = null
}

/** Opens Customise at a row found by search, and puts focus on it. */
internal fun LauncherActivity.openSettingAt(t: SmartSearch.Target.CoreSetting) {
    if (AppLock.customiseLocked(this) && !AppLock.unlocked) {
        askPin(getString(R.string.customise_title)) { AppLock.unlocked = true; openSettingAt(t) }
        return
    }
    // Search reads every page, so its route starts from the full list, not Simple's essentials.
    showAllCustomise = true
    openCustomise()
    panel.follow(t.path.toIntArray(), t.names.toTypedArray(), navOnly = true)
}

internal fun LauncherActivity.runSearchResult(r: SmartSearch.Result) {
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
internal fun LauncherActivity.tapCard(app: LaunchableApp) {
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
 * Android 13+ gets Context.RECEIVER_EXPORTED; Android 11 and 12 have no such flag, and lint cannot
 * see the version check across the branch, so the older call is suppressed here only.
 */
@SuppressLint("UnspecifiedRegisterReceiverFlag")
internal fun LauncherActivity.registerPluginReceiver(f: IntentFilter) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) registerReceiver(pluginUpdated, f, Context.RECEIVER_EXPORTED)
    else registerReceiver(pluginUpdated, f)
}

/** New content for each widget card on Home. Stats are read only when the stats widget is shown. */
internal fun LauncherActivity.updateHomeWidgets(cards: List<WidgetCard>) {
    if (cards.isEmpty()) return
    val now = System.currentTimeMillis()
    val shows = state.settings.widgetShows
    for (card in cards) updateWidgetArt(card)
    for (card in cards) card.show(when (card.widget) {
        WidgetKind.CLOCK -> (state.settings.weather && shows.has(WidgetPart.WEATHER)).let { weather ->
            Widgets.clock(this, if (weather) WeatherStore.cached(this) else null, if (weather) WeatherStore.outlook(this) else null, state.settings.tempUnit, now, showDate = shows.has(WidgetPart.DATE)).let { c ->
                if (widgetLookOf(WidgetKind.CLOCK).face == ClockFace.STANDARD) c else (if (card.seconds) 1000L else 60_000L).let { c.copy(at = now - now % it) }
            }
        }
        WidgetKind.NOW_PLAYING -> Widgets.nowPlaying(this, NowPlayingReader.current(this), NowPlayingReader.allowed(this)) { pkg -> apps.firstOrNull { it.packageName == pkg }?.label }
        WidgetKind.STATS -> Widgets.stats(this, DeviceStats.latest(this), shows)
        WidgetKind.UP_NEXT -> Widgets.upNext(this, nextUp(now, shows.next), now)
        WidgetKind.WEATHER -> Widgets.weather(this, state.settings.weather, WeatherStore.cached(this), WeatherStore.outlook(this), WeatherStore.spotLabel(this), state.settings.tempUnit, now,
            noCity = state.settings.weatherLocation.isBlank() && WeatherStore.zoneCity() == null)
        WidgetKind.SCORES -> Widgets.scores(this, Scores.enabled(this), widgetScores(), now)
        WidgetKind.COUNTDOWN, WidgetKind.COUNTDOWN_2, WidgetKind.COUNTDOWN_3 -> countdownContent(now, card.widget)
        WidgetKind.PHOTOS, WidgetKind.PHOTOS_2, WidgetKind.PHOTOS_3 -> { updatePhoto(card); photosContent(card) }
        WidgetKind.APPS, WidgetKind.APPS_2, WidgetKind.APPS_3 -> widgetApps(card.widget).let { list ->
            val name = Widgets.label(this, WidgetKind.APPS)
            if (list.isEmpty()) WidgetContent(name, getString(R.string.widget_apps_none), listOf(getString(R.string.widget_radio_none_meta))) else WidgetContent(name, "", apps = list, app = widgetApp[card.widget])
        }
        WidgetKind.RADIO -> state.settings.radioApp.let { pkg ->
            Widgets.radio(this, pkg, apps.firstOrNull { it.packageName == pkg }?.label, NowPlayingReader.current(this), NowPlayingReader.allowed(this))
        }
    })
}

/** What the Up next widget lists: not the game a section on the same screen already leads with, unless there is nothing else. */
internal fun LauncherActivity.nextUp(now: Long, max: Int = 3): List<WatchItem> {
    val leads = channels.mapNotNull { it.tabs.firstOrNull()?.cards?.firstOrNull() }
    val all = Widgets.upcoming(channels, now, 40)
    return all.filterNot { item -> leads.any { GameCards.twins(it, item) } }.ifEmpty { all }.take(max)
}

/** The followed games the Scores widget keeps to. */
internal fun LauncherActivity.widgetScores() = state.settings.widgetShows.games(Scores.all(this), Scores.leagues(this))

internal fun LauncherActivity.widgetStyleOf(kind: WidgetKind) = state.settings.widgetStyles[kind] ?: WidgetStyle.default(kind)

/**
 * The art behind a widget: the playing app's (Now playing), the chosen music app's (Radio),
 * the first show's poster (Up next, fetched once and cached like Continue watching's).
 */
internal fun LauncherActivity.updateWidgetArt(card: WidgetCard) {
    fun appArt(pkg: String?) = apps.firstOrNull { it.packageName == pkg }?.art?.let { it.backdrop ?: it.banner }
    when (card.widget) {
        WidgetKind.NOW_PLAYING -> card.showArt(appArt(NowPlayingReader.current(this)?.packageName))
        WidgetKind.RADIO -> card.showArt(appArt(state.settings.radioApp))
        WidgetKind.UP_NEXT -> if (!state.settings.widgetShows.has(WidgetPart.PICTURE)) card.showArt(null) else {
            val item = nextUp(System.currentTimeMillis()).firstOrNull()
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
                            runOnUiThread { artAsked.remove(item.art); if (card.isAttachedToWindow && state.settings.widgetShows.has(WidgetPart.PICTURE)) card.showArt(bitmap) }
                        }
                    } catch (_: RejectedExecutionException) { }
                }
            }
        }
        WidgetKind.CLOCK, WidgetKind.STATS, WidgetKind.SCORES, WidgetKind.WEATHER, WidgetKind.COUNTDOWN, WidgetKind.COUNTDOWN_2, WidgetKind.COUNTDOWN_3, WidgetKind.PHOTOS, WidgetKind.PHOTOS_2, WidgetKind.PHOTOS_3, WidgetKind.APPS, WidgetKind.APPS_2, WidgetKind.APPS_3 -> Unit
    }
}

/** OK on a widget: play or pause, open what is up next, or (This TV) free memory. The clock has nothing to open. */
internal fun LauncherActivity.widgetClicked(widget: WidgetKind) {
    when (widget) {
        // Without access it can show nothing: OK goes where access is turned on.
        WidgetKind.NOW_PLAYING -> if (NowPlayingReader.allowed(this)) performAction(KeyAction.PlayPause) else openPanel { statusPage() }
        WidgetKind.UP_NEXT -> nextUp(System.currentTimeMillis()).firstOrNull()?.let { resume(it) }
        WidgetKind.STATS -> freeUpMemory()
        WidgetKind.CLOCK -> Unit
        WidgetKind.WEATHER -> openPanel { widgetPage(WidgetKind.WEATHER) }
        WidgetKind.COUNTDOWN, WidgetKind.COUNTDOWN_2, WidgetKind.COUNTDOWN_3 -> countdownItem(System.currentTimeMillis(), widget)?.let { resume(it) } ?: openPanel { widgetPage(widget) }
        WidgetKind.PHOTOS, WidgetKind.PHOTOS_2, WidgetKind.PHOTOS_3 -> widgetCard(widget)?.takeIf { it.photoName != null }?.let { nextPhoto(it) } ?: openPanel { photosPage(widget) }
        WidgetKind.APPS, WidgetKind.APPS_2, WidgetKind.APPS_3 -> widgetCard(widget)?.app?.let { tapCard(it) } ?: openPanel { widgetAppsPage(widget) }
        // The game on screen: its channel in Live TV when the provider carries it.
        WidgetKind.SCORES -> Scores.widgetGame(widgetScores())?.takeIf { Scores.enabled(this) }?.let { openGame(it) } ?: openPanel { scoresPage() }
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
internal fun LauncherActivity.mediaKey(code: Int) {
    val audio = getSystemService(android.media.AudioManager::class.java) ?: return
    audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
    audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
}

/** The music app Radio follows: every app, the chosen one first. */
internal fun LauncherActivity.radioAppPage(): PanelPage {
    val chosen = state.settings.radioApp
    val items = apps.sortedWith(compareBy<LaunchableApp> { it.packageName != chosen }.thenBy { it.label.lowercase(Locale.getDefault()) }).map { a ->
        PanelItem(a.label, art = a.art, selected = a.packageName == chosen) {
            updateSettings { it.copy(radioApp = a.packageName, widgets = if (WidgetKind.RADIO in it.widgets || it.widgets.size >= WidgetKind.MAX) it.widgets else it.widgets + WidgetKind.RADIO) }
            panel.close()
        }
    }
    return PanelPage(eyebrow = Widgets.name(this, WidgetKind.RADIO).uppercase(Locale.getDefault()), title = getString(R.string.widget_radio_choose), items = items)
}
