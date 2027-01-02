package tv.corebuilds.launcher

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.text.format.DateFormat
import java.util.Locale
import java.util.concurrent.RejectedExecutionException
import tv.corebuilds.launcher.LauncherActivity.Companion.ART_RETRY_MS
import tv.corebuilds.launcher.LauncherActivity.Companion.ASKED_FILE
import tv.corebuilds.launcher.LauncherActivity.Companion.KEY_LISTINGS_ASKED
import tv.corebuilds.launcher.LauncherActivity.Companion.PICKER_STUB
import tv.corebuilds.launcher.LauncherActivity.Companion.REQUEST_LISTINGS
import tv.corebuilds.launcher.LauncherActivity.Companion.REQUEST_PICK_WALLPAPER

// Customise › Continue watching.
// Part of [LauncherActivity], which holds the state these pages show and change.

/** Keeps [pkg]'s shows out of Continue watching, or lets them back in. */
internal fun LauncherActivity.setWatchAppHidden(pkg: String, hide: Boolean) {
    updateSettings { it.copy(hiddenWatchApps = if (hide) it.hiddenWatchApps + pkg else it.hiddenWatchApps - pkg) }
}

/** Apps that have, or had, shows in Continue watching, each with a switch. */
internal fun LauncherActivity.watchAppsPage(): PanelPage {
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

internal fun LauncherActivity.loadWatchNext() {
    if (!WatchNext.granted(this)) {
        // During first-run setup its Continue watching row asks; a dialog over the welcome page would not say why.
        // Asked once, remembered across restarts: a "no" is not asked again on every cold start.
        val prefs = getSharedPreferences(ASKED_FILE, Context.MODE_PRIVATE)
        if (!askedForListings && !prefs.getBoolean(KEY_LISTINGS_ASKED, false) && state.settings.showContinue && Setup.done(this)) {
            askedForListings = true
            prefs.edit().putBoolean(KEY_LISTINGS_ASKED, true).apply()
            try { requestPermissions(arrayOf(WatchNext.PERMISSION), REQUEST_LISTINGS) } catch (_: Exception) { }
        }
    }
    val feeds = state.settings.showContinue
    runLocal {
        // Shows part-way through in an app that hands them to Core itself (Stadium Sync) join the TV's own list.
        val items = WatchNext.load(applicationContext, if (feeds) FeedLive.continuing(applicationContext, AppFeeds.sources(applicationContext)) else emptyList())
        runOnUiThread { showWatching(items) }
    }
}

internal fun LauncherActivity.loadChannels() {
    if (!state.settings.showChannels) {
        if (channels.isNotEmpty()) showChannels(emptyList())
        return
    }
    channelsReadAt = System.currentTimeMillis()
    runLocal {
        val sources = AppFeeds.sources(applicationContext)
        // The saved settings, not [state]: at a cold start this runs before they are in it, and
        // every row removed from Home came back until the next read.
        val saved = LauncherPreferences.readSettings(applicationContext)
        val list = if (saved.showChannels) AppChannels.load(applicationContext, saved.hiddenChannels) else emptyList()
        val live = sources.filter { FeedLive.shares(applicationContext, it) }
        runOnUiThread {
            feedLiveApps = live
            watchFeeds(sources)
            showChannels(list)
            maybeOfferSections()
        }
        refreshTopLists(live)
    }
}

/** Fetches the top lists shown on Home when they are out of date, then draws the rows again if they changed. */
private fun LauncherActivity.refreshTopLists(sources: List<AppFeeds.Source>) {
    val rows = sources.map { it.authority to FeedFilters.liveRows(applicationContext, it.authority) }.filter { r -> r.second.any(FeedLive::isList) }
    if (rows.isNotEmpty()) runNet {
        // Each in turn: one that changed must not skip the next.
        val changed = rows.map { TopLists.refresh(applicationContext, it.first, it.second) }.any { it }
        if (changed) runOnUiThread { if (!isDestroyed) loadChannels() }
    }
}

internal fun LauncherActivity.watchFeeds(sources: List<AppFeeds.Source>) {
    if (isDestroyed || sources == watchedFeeds) return
    AppFeeds.stop(this, feedObserver)
    watchedFeeds = sources
    // Behind another app a feed's news waits: rebuilding Home unseen costs a TV playing video,
    // and coming back to Home reloads the rows anyway (resumeLoads).
    feedObserver = AppFeeds.watch(this, sources) { if (!isDestroyed && !paused) { loadChannels(); loadWatchNext() } }
}

internal fun LauncherActivity.showChannels(list: List<AppChannel>) {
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
internal fun LauncherActivity.channelTitle(ch: AppChannel): String {
    ch.label?.let { return it }
    val app = apps.firstOrNull { it.packageName == ch.packageName }?.label
    return when {
        app == null -> ch.name
        ch.name.isBlank() || ch.name.equals(app, ignoreCase = true) -> app
        else -> "$app \u00B7 ${ch.name}"
    }
}

internal fun LauncherActivity.channelName(card: WatchCard): String =
    // In a section the card knows the row it came from: the section itself has only the app's name.
    (card.tag as? AppChannel)?.takeIf { row -> channels.any { c -> c.tabs.any { t -> t.rows.any { it.id == row.id } } } }?.let(this@channelName::channelTitle) ?:
    // By id too: a feed read again makes new items, and the card on screen may still hold the old one.
    (channels.firstOrNull { ch -> ch.items.any { it === card.item } } ?: channels.firstOrNull { ch -> ch.items.any { it.id == card.item.id } })?.let(this@channelName::channelTitle) ?: getString(R.string.row_channels)

internal fun LauncherActivity.feedKindLabel(k: AppFeeds.Kind) = getString(when (k) {
    AppFeeds.Kind.LIVE -> R.string.feed_show_live
    AppFeeds.Kind.UPCOMING -> R.string.feed_show_upcoming
    AppFeeds.Kind.RESULT -> R.string.feed_show_results
    AppFeeds.Kind.REPLAY -> R.string.feed_show_replays
})

internal fun LauncherActivity.feedWindowLabel(days: Int) = when (days) {
    0 -> getString(R.string.feed_window_any)
    1 -> getString(R.string.feed_window_today)
    else -> resources.getQuantityString(R.plurals.feed_window_days, days, days)
}

internal fun LauncherActivity.leagueOrderLabel(o: FeedFilters.LeagueOrder) = getString(when (o) {
    FeedFilters.LeagueOrder.APP -> R.string.feed_order_app
    FeedFilters.LeagueOrder.NAME -> R.string.feed_order_name
    FeedFilters.LeagueOrder.LIVE -> R.string.feed_order_live
})

/** "All" or "Live, Upcoming": the cards a feed row shows. */
internal fun LauncherActivity.feedGamesValue(base: Long): String {
    val kinds = FeedFilters.options(this, base).kinds
    return if (kinds.size == AppFeeds.Kind.entries.size) getString(R.string.feed_leagues_all)
        else AppFeeds.Kind.entries.filter { it in kinds }.joinToString(", ") { feedKindLabel(it) }
}

/**
 * A feed row's Games settings: which cards it shows, how far ahead, favourite teams first,
 * how many cards, its name, and the league rows' order. Home reloads the feed after each change.
 */
internal fun LauncherActivity.feedGamesPage(channel: AppChannel): PanelPage {
    val base = channel.feedBase
    val o = FeedFilters.options(this, base)
    val d = FeedFilters.Options()
    fun changed() { loadChannels(); panel.refresh() }
    val teams = FeedFilters.teams(this)
    val items = buildList {
        AppFeeds.Kind.entries.forEachIndexed { i, k ->
            add(toggle(feedKindLabel(k), k in o.kinds, default = true) { v ->
                FeedFilters.setKind(this@feedGamesPage, base, k, v); changed()
            }.copy(section = getString(R.string.feed_show).takeIf { i == 0 }))
        }
        add(hideScoresItem())
        add(cycle(getString(R.string.feed_window), FeedFilters.WINDOWS, o.windowDays, this@feedGamesPage::feedWindowLabel, getString(R.string.feed_window_meta), default = d.windowDays) { v ->
            FeedFilters.setWindow(this@feedGamesPage, base, v); changed()
        })
        add(PanelItem(getString(R.string.feed_teams), meta = getString(R.string.feed_teams_meta), section = getString(R.string.feed_teams_section),
            value = if (teams.isEmpty()) getString(R.string.feed_teams_none) else teams.joinToString(", ")) {
            askLiveText(R.string.feed_teams, R.string.feed_teams_ask, teams.joinToString(", "), secret = false, plain = true) { typed ->
                FeedFilters.setTeams(this@feedGamesPage, typed.split(',', '\n'))
                changed()
            }
        })
        add(toggle(getString(R.string.feed_favourites_only), o.favouritesOnly, getString(R.string.feed_favourites_only_meta), default = d.favouritesOnly) { v ->
            FeedFilters.setFavouritesOnly(this@feedGamesPage, base, v); changed()
        })
        add(cycle(getString(R.string.feed_cards), FeedFilters.CARD_COUNTS, o.maxCards, { it.toString() }, default = d.maxCards) { v ->
            FeedFilters.setMaxCards(this@feedGamesPage, base, v); changed()
        }.copy(section = getString(R.string.feed_row_section)))
        add(PanelItem(getString(R.string.feed_rename), meta = getString(R.string.feed_rename_meta), value = o.name ?: channelTitle(channel.copy(label = null))) {
            askLiveText(R.string.feed_rename, R.string.feed_rename_ask, o.name.orEmpty(), secret = false, plain = true) { typed ->
                FeedFilters.setName(this@feedGamesPage, base, typed)
                changed()
            }
        })
        if (channel.categories.size >= 2 && FeedFilters.split(this@feedGamesPage, base)) {
            add(cycle(getString(R.string.feed_order), FeedFilters.LeagueOrder.entries, o.leagueOrder, this@feedGamesPage::leagueOrderLabel, getString(R.string.feed_order_meta), default = d.leagueOrder) { v ->
                FeedFilters.setLeagueOrder(this@feedGamesPage, base, v); changed()
            })
        }
    }
    return PanelPage(eyebrow = getString(R.string.customise_eyebrow), title = getString(R.string.feed_games),
        body = getString(R.string.feed_games_body), items = items)
}

/** "All", "NCAAB" or "3 of 9": the leagues a feed row keeps. */
internal fun LauncherActivity.leaguesValue(base: Long, all: List<String>): String {
    val only = FeedFilters.only(this, base).filter { it in all }
    return when {
        only.isEmpty() -> getString(R.string.feed_leagues_all)
        only.size == 1 -> only.first()
        else -> getString(R.string.feed_leagues_count, only.size, all.size)
    }
}

/** A feed row's leagues: a row for each, and which to keep. Home reloads the feed after each change. */
internal fun LauncherActivity.leaguesPage(base: Long, all: List<String>): PanelPage {
    val only = FeedFilters.only(this, base).filter { it in all }.toSet()
    val split = FeedFilters.split(this, base)
    val items = buildList {
        add(toggle(getString(R.string.feed_split), split, getString(R.string.feed_split_meta), default = false) { v ->
            FeedFilters.setSplit(this@leaguesPage, base, v)
            loadChannels()
            panel.refresh()
        })
        all.forEachIndexed { i, cat ->
            add(PanelItem(cat, kind = ItemKind.TOGGLE, on = only.isEmpty() || cat in only,
                section = getString(R.string.feed_leagues_show).takeIf { i == 0 }) {
                FeedFilters.setOnly(this@leaguesPage, base, FeedFilters.toggled(only, all, cat))
                loadChannels()
                panel.refresh()
            })
        }
    }
    return PanelPage(eyebrow = getString(R.string.customise_eyebrow), title = getString(R.string.feed_leagues),
        body = getString(R.string.feed_leagues_body), items = items)
}

/** Every app channel with a switch: off keeps that channel's row off Home. */
internal fun LauncherActivity.channelsPage(): PanelPage {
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

internal fun LauncherActivity.showWatching(items: List<WatchItem>) {
    if (isDestroyed || items == watching) return
    watching = items
    if (!loaded) return
    val key = renderKey()
    if (key != renderedKey) {
        renderedKey = key
        renderShelves()
    }
}

internal fun LauncherActivity.loadWatchArt(pills: List<WatchCard>) {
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
                pill.item.art?.let { artAsked.remove(it); homeStage?.artArrived(it, bitmap) }
                // A channel can be in two rows: the picture was asked for once, and goes to every card showing it.
                navRows.flatMap { it.cards }.filterIsInstance<WatchCard>().forEach { if (it !== pill && it.item.art == pill.item.art && it.showArt == null) it.setArt(bitmap) }
                if (!pill.isAttachedToWindow) return@runOnUiThread
                pill.setArt(bitmap)
                if (pill.isFocused) { updateInfo(pill); syncHero(pill) }
            }
        }
    } catch (_: RejectedExecutionException) { }
}

/**
 * A layout shows [item] and its picture is not here yet. The rows under the layout may have asked
 * for the same one already ([loadWatchArt]): it is fetched once, and whichever asked passes it on.
 */
internal fun LauncherActivity.loadStageArt(item: WatchItem) {
    val uri = item.art ?: return
    WatchNext.cachedArt(item)?.let { homeStage?.artArrived(uri, it); return }
    val now = android.os.SystemClock.elapsedRealtime()
    artAsked[uri]?.let { if (now - it < ART_RETRY_MS) return }
    artAsked[uri] = now
    try {
        artLoader.execute {
            val bitmap = WatchNext.art(applicationContext, item) ?: return@execute
            runOnUiThread {
                artAsked.remove(uri)
                if (!isDestroyed) homeStage?.artArrived(uri, bitmap)
            }
        }
    } catch (_: RejectedExecutionException) { artAsked.remove(uri) }
}

/** "Season 1 · Episode 6 — The Eye · 34 min left · done by 17:57". */
internal fun LauncherActivity.watchMeta(item: WatchItem): String {
    val parts = mutableListOf<String>()
    val info = state.settings.style.watch
    if (info.episode) item.longLine().takeIf { it.isNotEmpty() }?.let(parts::add)
    if (item.durationMs > 0 && item.remainingMs > 0) {
        val minutes = ((item.remainingMs + 59_999) / 60_000).toInt()
        // Each phrase holds together, so a long line breaks between them, never inside "12:59 AM".
        if (info.timeLeft) parts += getString(R.string.watch_left, minutes).replace(' ', '\u00A0')
        val done = CoreTime.format(this).format(java.util.Date(System.currentTimeMillis() + item.remainingMs))
        if (info.doneBy) parts += getString(R.string.watch_done_by, done).replace(' ', '\u00A0')
    }
    if (info.appName) item.packageName?.let { pkg -> apps.firstOrNull { it.packageName == pkg }?.label }?.let(parts::add)
    if (parts.isEmpty()) parts += getString(R.string.watch_resume)
    return parts.joinToString(" · ")
}

internal fun LauncherActivity.resume(item: WatchItem) {
    val pkg = item.packageName
    if (pkg != null && AppLock.isLocked(this, pkg)) { askPin(apps.firstOrNull { it.packageName == pkg }?.label ?: item.title) { openWatch(item) }; return }
    openWatch(item)
}

internal fun LauncherActivity.openWatch(item: WatchItem) {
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
        Notice.show(this, R.string.watch_cannot_open)
        return
    }
    val pkg = intent.component?.packageName ?: intent.`package` ?: item.packageName
    openFromCard(item.title, pkg?.let { AppTweaks.launch(this, it) } ?: Motion.launch) { options ->
        try {
            startActivity(intent, options)
            returningFromApp = true
            true
        } catch (_: Exception) {
            Notice.show(this, R.string.watch_cannot_open)
            false
        }
    }
}

internal fun LauncherActivity.loadWallpaper() {
    // Its own thread: on the network queue a cold start waited behind weather and feed
    // downloads, and Home showed a bare background for seconds (emulator: wallpaper at 8 s).
    Thread({
        val bitmap = WallpaperStore.load(applicationContext)
        runOnUiThread { if (!isDestroyed) { backdrop.wallpaper = bitmap; applyAccent() } }
    }, "core-wallpaper").start()
}

internal fun LauncherActivity.applyWallpaper(bitmap: Bitmap?) {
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

internal fun LauncherActivity.wallpaperPage(): PanelPage {
    backdrop.preview = null
    val has = WallpaperStore.has(this)
    val items = buildList {
        if (has) add(PanelItem(getString(R.string.wallpaper_current), selected = state.settings.backdrop == Backdrop.WALLPAPER) {
            updateSettings { it.copy(backdrop = Backdrop.WALLPAPER) }
            if (backdrop.wallpaper == null) loadWallpaper()
        })
        add(PanelItem(getString(R.string.wallpaper_core), meta = getString(R.string.wallpaper_core_meta), kind = ItemKind.NAV) { panel.push { seriesPage() } })
        add(PanelItem(getString(R.string.wallpaper_pick), meta = getString(R.string.wallpaper_pick_meta)) { pickWallpaper() })
        val selectedPlugin = WallpaperPlugins.selected(this@wallpaperPage)
        WallpaperPlugins.list(this@wallpaperPage).forEachIndexed { i, plugin ->
            val chosen = plugin.component == selectedPlugin
            add(PanelItem(plugin.name, meta = getString(if (chosen) R.string.plugin_meta_chosen else R.string.plugin_meta),
                selected = chosen && state.settings.backdrop == Backdrop.WALLPAPER,
                section = getString(R.string.plugin_section).takeIf { i == 0 }) {
                WallpaperPlugins.select(this@wallpaperPage, plugin.component)
                pluginFetchedAt = 0L
                pluginSlide(plugin.component, announce = true)
            })
            if (chosen && plugin.settings != null) add(PanelItem(getString(R.string.plugin_settings, plugin.name)) {
                try { startActivity(Intent().setComponent(plugin.settings).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                catch (_: Exception) { toast(getString(R.string.qs_unavailable)) }
            })
        }
        if (has) add(PanelItem(getString(R.string.wallpaper_remove)) {
            WallpaperStore.clear(this@wallpaperPage)
            WallpaperPlugins.select(this@wallpaperPage, null)
            backdrop.wallpaper = null
            if (state.settings.backdrop == Backdrop.WALLPAPER) updateSettings { it.copy(backdrop = Backdrop.CORE_BUILDS) }
            panel.refresh(0)
        })
    }
    return PanelPage(getString(R.string.background_title).uppercase(java.util.Locale.getDefault()), getString(R.string.wallpaper_title), items = items,
        footer = getString(R.string.wallpaper_footer))
}

internal fun LauncherActivity.pickWallpaper() {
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
internal fun LauncherActivity.startPicker(pick: Intent, request: Int, title: String): Boolean = try {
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

/** [picture]: the widget a wallpaper is being picked for; null picks Home's own. */
internal fun LauncherActivity.seriesPage(picture: WidgetKind? = null): PanelPage {
    backdrop.preview = null
    val list = catalog
    // Settings search reads this page too: only opening it goes online.
    if (list == null && !catalogLoading && !panel.crawling) {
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
        eyebrow = getString(R.string.wallpaper_title).uppercase(java.util.Locale.getDefault()),
        title = getString(R.string.wallpaper_core),
        items = series.map { (name, walls) ->
            PanelItem(WallpaperStore.seriesLabel(name), value = walls.size.toString(), kind = ItemKind.NAV) { panel.push { wallsPage(name, picture) } }
        },
        empty = getString(if (list == null) R.string.wallpaper_loading else R.string.wallpaper_offline),
    )
}

internal fun LauncherActivity.wallsPage(series: String, picture: WidgetKind? = null): PanelPage {
    val walls = catalog.orEmpty().filter { it.series == series }
    return PanelPage(
        eyebrow = getString(R.string.wallpaper_core).uppercase(java.util.Locale.getDefault()),
        title = WallpaperStore.seriesLabel(series),
        body = getString(R.string.wallpaper_browse_body),
        items = walls.map { wall ->
            val on = picture?.let { "${it.name}:${wall.key}" }
            val chosen = on != null && on == pictureWall
            PanelItem(wall.name, selected = chosen, onFocus = { if (chosen) { previewKey = null; backdrop.preview = null } else previewWall(wall) }) {
                toast(getString(R.string.wallpaper_downloading))
                if (picture != null) takeWidgetPicture(picture, on) { WallpaperStore.fetch(wall.url) } else runNet {
                    val bitmap = WallpaperStore.importCore(applicationContext, wall)
                    runOnUiThread { if (!isDestroyed) applyWallpaper(bitmap) }
                }
            }
        },
    )
}
