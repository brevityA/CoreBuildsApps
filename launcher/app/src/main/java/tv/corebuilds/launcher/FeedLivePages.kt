package tv.corebuilds.launcher

// Part of [LauncherActivity], which holds the state these pages show and change.

// ---------------------------------------------------------------- an app's channels, top lists and radio on Home

/** "Stadium Sync rows", one for each app that shares its channels with Core. */
internal fun LauncherActivity.feedLiveItems(only: String? = null): List<PanelItem> = feedLiveApps.filter { only == null || it.packageName == only }.map { source ->
    val on = feedLiveOn(source).size
    PanelItem(getString(R.string.feed_live_title, feedLiveApp(source)), meta = getString(R.string.feed_live_meta), kind = ItemKind.NAV,
        value = if (on == 0) getString(R.string.value_off) else on.toString()) {
        if (!panel.crawling) feedLiveList = null
        panel.push { feedLivePage(source) }
    }
}

private fun LauncherActivity.feedLiveApp(source: AppFeeds.Source): String =
    apps.firstOrNull { it.packageName == source.packageName }?.label ?: source.packageName

/** The rows picked from [source] and not since removed from Home. */
private fun LauncherActivity.feedLiveOn(source: AppFeeds.Source): Set<String> =
    FeedFilters.liveRows(this, source.authority).filterTo(HashSet()) { FeedLive.rowId(source.authority, it) !in state.settings.hiddenChannels }

/** Each feed app's rows as one section, or a row each as before. */
internal fun LauncherActivity.sectionsItem(): PanelItem =
    toggle(getString(R.string.setting_app_sections), state.settings.appSections, getString(R.string.setting_app_sections_meta), default = HomeSettings().appSections) { v -> setAppSections(v) }

internal fun LauncherActivity.setAppSections(on: Boolean, undoLabel: String? = null) {
    // Chosen by hand either way: there is nothing left to offer.
    Setup.markSectionsOffered(applicationContext)
    updateSettings(undoLabel) { it.copy(appSections = on) }
    loadChannels()
}

/** What [authority]'s app can make rows of, read when its page opens. */
internal class FeedLiveLists(val authority: String, val channels: List<FeedLive.Channel>, val shelves: List<TopLists.Shelf>, val radio: Boolean) {
    val keys: List<String> get() = FeedLive.keys(channels) + shelves.map { it.key } + (if (radio) listOf(RadioStations.KEY) else emptyList())
}

private fun LauncherActivity.feedLiveName(source: AppFeeds.Source, key: String): String =
    FeedLive.rowName(this, key, feedLiveList?.takeIf { it.authority == source.authority }?.shelves
        ?: TopLists.saved(this, source.authority)?.shelves.orEmpty())

/** Which of an app's channels, top lists and radio are rows on Home. */
internal fun LauncherActivity.feedLivePage(source: AppFeeds.Source): PanelPage {
    val all = feedLiveList?.takeIf { it.authority == source.authority }
    // Up to 600 channels from another app: never on the main thread.
    if (all == null && !feedLiveListLoading && !panel.crawling) {
        feedLiveListLoading = true
        runLocal {
            val c = applicationContext
            fun read() = FeedLiveLists(source.authority, FeedLive.channels(c, source.authority).orEmpty(), TopLists.shelves(c, source.authority), RadioStations.playedBy(c, source.packageName))
            val list = read()
            runOnUiThread { feedLiveListLoading = false; feedLiveList = list; panel.refresh() }
            // The lists' names come from their server: shown as they arrive, never waited for.
            runNet {
                if (TopLists.refresh(c, source.authority, FeedFilters.liveRows(c, source.authority), force = true)) {
                    val newer = read()
                    runOnUiThread { if (!isDestroyed && feedLiveList === list) { feedLiveList = newer; panel.refresh() } }
                }
            }
        }
    }
    val app = feedLiveApp(source)
    val on = feedLiveOn(source)
    val items = if (all == null || all.keys.isEmpty()) emptyList() else {
        fun row(key: String, meta: String?, section: Int?) =
            PanelItem(feedLiveName(source, key), meta = meta, kind = ItemKind.TOGGLE, on = key in on, section = section?.let(::getString)) {
                if (key !in on && on.size >= FeedLive.MAX_ROWS) toast(getString(R.string.feed_live_full, FeedLive.MAX_ROWS))
                else setFeedLiveRow(source, key, key !in on)
            }
        buildList {
            // One fixed entry for the rows' own settings: a list of them here would move the switches as they are used.
            add(PanelItem(getString(R.string.feed_live_on_home), meta = getString(R.string.feed_live_row_meta), kind = ItemKind.NAV,
                value = all.keys.count { it in on }.toString()) { panel.push { feedLiveRowsPage(source) } })
            FeedLive.keys(all.channels).forEachIndexed { i, key ->
                val n = FeedLive.inRow(all.channels, key).size
                add(row(key, resources.getQuantityString(R.plurals.feed_live_count, n, n), R.string.feed_live_choose.takeIf { i == 0 }))
            }
            all.shelves.forEachIndexed { i, s ->
                add(row(s.key, getString(if (s.type == "movie") R.string.top_films else R.string.top_shows), R.string.top_lists.takeIf { i == 0 }))
            }
            if (all.radio) {
                add(row(RadioStations.KEY, getString(R.string.radio_row_meta), R.string.radio_row))
                add(stationsItem())
            }
        }
    }
    return PanelPage(
        eyebrow = getString(R.string.customise_eyebrow),
        title = getString(R.string.feed_live_title, app),
        // An app with no channels to give still says how to share them, above its other rows.
        body = if (all != null && all.channels.isEmpty() && items.isNotEmpty()) getString(R.string.feed_live_empty, app) else getString(R.string.feed_live_body, FeedLive.MAX_ROWS, app),
        items = items,
        empty = if (all == null) getString(R.string.channels_loading) else getString(R.string.feed_live_empty, app),
    )
}

/** The rows on Home, each with its own settings. */
private fun LauncherActivity.feedLiveRowsPage(source: AppFeeds.Source): PanelPage {
    val on = feedLiveOn(source)
    val keys = feedLiveList?.keys.orEmpty().filter { it in on }
    return PanelPage(eyebrow = getString(R.string.feed_live_title, feedLiveApp(source)), title = getString(R.string.feed_live_on_home),
        items = keys.map { key ->
            PanelItem(FeedFilters.options(this, FeedLive.rowId(source.authority, key)).name ?: feedLiveName(source, key), kind = ItemKind.NAV) {
                panel.push { feedLiveRowPage(source, key) }
            }
        }, empty = getString(R.string.feed_live_none))
}

private fun LauncherActivity.setFeedLiveRow(source: AppFeeds.Source, key: String, on: Boolean) {
    val id = FeedLive.rowId(source.authority, key)
    FeedFilters.setLiveRow(this, source.authority, key, on)
    // Taken off Home with "Remove this row" before: picking it here brings it back.
    if (id in state.settings.hiddenChannels) updateSettings { it.copy(hiddenChannels = it.hiddenChannels - id) }
    loadChannels()
    panel.refresh()
}

/** One row's own settings: how many cards, their order and its name; for channels, what a card shows and which; for the radio, its stations. */
internal fun LauncherActivity.feedLiveRowPage(source: AppFeeds.Source, key: String): PanelPage {
    val id = FeedLive.rowId(source.authority, key)
    val o = FeedFilters.options(this, id)
    val d = FeedFilters.Options()
    fun changed() { loadChannels(); panel.refresh() }
    val items = buildList {
        if (key == RadioStations.KEY) add(stationsItem())
        if (FeedLive.isChannels(key)) add(cycle(getString(R.string.feed_live_style), FeedLive.Style.entries, o.liveStyle, { getString(when (it) {
            FeedLive.Style.LOGO -> R.string.feed_live_style_logo
            FeedLive.Style.NOW -> R.string.feed_live_style_now
            FeedLive.Style.ART -> R.string.feed_live_style_art
        }) }, getString(R.string.feed_live_style_meta), default = d.liveStyle) { v -> FeedFilters.setLiveStyle(this@feedLiveRowPage, id, v); changed() })
        if (FeedLive.isChannels(key) && key != FeedLive.FAVOURITES) add(toggle(getString(R.string.feed_favourites_only), o.favouritesOnly, getString(R.string.feed_live_favs_meta), default = d.favouritesOnly) { v ->
            FeedFilters.setFavouritesOnly(this@feedLiveRowPage, id, v); changed()
        })
        add(cycle(getString(R.string.feed_cards), FeedFilters.CARD_COUNTS, o.maxCards, { it.toString() }, default = d.maxCards) { v ->
            FeedFilters.setMaxCards(this@feedLiveRowPage, id, v); changed()
        })
        // A top list's order is its ranking.
        if (!FeedLive.isList(key)) add(cycle(getString(R.string.feed_live_order), listOf(FeedFilters.LeagueOrder.APP, FeedFilters.LeagueOrder.NAME), o.leagueOrder, {
            // The stations are the viewer's own, in the order they put them.
            if (it == FeedFilters.LeagueOrder.APP && key == RadioStations.KEY) getString(R.string.radio_order_yours) else leagueOrderLabel(it)
        }, default = d.leagueOrder) { v ->
            FeedFilters.setLeagueOrder(this@feedLiveRowPage, id, v); changed()
        })
        val own = "${feedLiveApp(source)} \u00B7 ${feedLiveName(source, key)}"
        add(PanelItem(getString(R.string.feed_rename), meta = getString(R.string.feed_rename_meta), value = o.name ?: own) {
            askLiveText(R.string.feed_rename, R.string.feed_rename_ask, o.name.orEmpty(), secret = false, plain = true) { typed ->
                FeedFilters.setName(this@feedLiveRowPage, id, typed)
                changed()
            }
        })
    }
    return PanelPage(eyebrow = feedLiveApp(source), title = o.name ?: feedLiveName(source, key), items = items)
}

// ---------------------------------------------------------------- radio stations

private fun LauncherActivity.stationsItem(): PanelItem =
    PanelItem(getString(R.string.radio_stations), meta = getString(R.string.radio_stations_meta), kind = ItemKind.NAV,
        value = RadioStations.all(this).size.toString()) { panel.push { stationsPage() } }

/** The stations kept for the radio row, and the two ways to add one. */
internal fun LauncherActivity.stationsPage(): PanelPage {
    val list = RadioStations.all(this)
    fun room(): Boolean = (RadioStations.all(this).size < RadioStations.MAX).also { if (!it) toast(getString(R.string.radio_full, RadioStations.MAX)) }
    val items = listOf(
        PanelItem(getString(R.string.radio_find), meta = getString(R.string.radio_find_meta)) {
            if (room()) askLiveText(R.string.radio_find, R.string.radio_find_ask, "", secret = false, plain = true) { typed ->
                if (typed.isNotBlank()) { findStations(typed); panel.push { stationsFoundPage(typed) } }
            }
        },
        PanelItem(getString(R.string.radio_type), meta = getString(R.string.radio_type_meta)) {
            if (room()) askLiveText(R.string.radio_type, R.string.radio_type_ask, "", secret = false) { url ->
                if (RadioStations.stream(url) == null) toast(getString(R.string.radio_bad))
                else askLiveText(R.string.radio_name, null, "", secret = false, plain = true) { name -> addStation(name, url, null) }
            }
        },
    ) + list.mapIndexed { i, s ->
        PanelItem(s.name, meta = android.net.Uri.parse(s.url).host, kind = ItemKind.NAV,
            section = getString(R.string.radio_yours).takeIf { i == 0 }) { panel.push { stationPage(s.number) } }
    }
    return PanelPage(eyebrow = getString(R.string.radio_row), title = getString(R.string.radio_stations), body = getString(R.string.radio_stations_body), items = items)
}

private fun LauncherActivity.stationPage(number: Long): PanelPage {
    val s = RadioStations.all(this).firstOrNull { it.number == number }
    return PanelPage(eyebrow = getString(R.string.radio_stations), title = s?.name.orEmpty(), body = s?.let { android.net.Uri.parse(it.url).host },
        items = if (s == null) emptyList() else listOf(
            PanelItem(getString(R.string.radio_first)) { RadioStations.first(this, number); loadChannels(); panel.back() },
            PanelItem(getString(R.string.radio_remove)) { RadioStations.remove(this, number); loadChannels(); panel.back() },
        ), empty = "")
}

private fun LauncherActivity.addStation(name: String, url: String, logo: String?) {
    val added = RadioStations.add(this, name, url, logo)
    toast(if (added) getString(R.string.radio_added, name.ifBlank { url }) else getString(R.string.radio_full, RadioStations.MAX))
    loadChannels()
    panel.refresh()
}

private fun LauncherActivity.findStations(query: String) {
    radioFound = null
    radioFailed = false
    runNet {
        val found = try { RadioStations.search(query) } catch (e: Exception) { android.util.Log.w("CoreFeeds", "radio search failed: ${e.javaClass.simpleName}"); null }
        runOnUiThread { if (!isDestroyed) { radioFound = found.orEmpty(); radioFailed = found == null; panel.refresh() } }
    }
}

private fun LauncherActivity.stationsFoundPage(query: String): PanelPage {
    val kept = RadioStations.all(this).mapTo(HashSet()) { it.url }
    return PanelPage(eyebrow = getString(R.string.radio_find), title = query, body = getString(R.string.radio_found_body),
        items = radioFound.orEmpty().map { f ->
            PanelItem(f.name, meta = f.about, selected = f.url in kept) {
                if (f.url in kept) toast(getString(R.string.radio_added, f.name)) else addStation(f.name, f.url, f.logo)
            }
        },
        empty = getString(when { radioFound == null -> R.string.radio_finding; radioFailed -> R.string.radio_failed; else -> R.string.radio_none }))
}
