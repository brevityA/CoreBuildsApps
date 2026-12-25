package tv.corebuilds.launcher

// Part of [LauncherActivity], which holds the state these pages show and change.

// ---------------------------------------------------------------- an app's live channels on Home

/** "Stadium Sync channels", one for each app that shares its channels with Core. */
internal fun LauncherActivity.feedLiveItems(): List<PanelItem> = feedLiveApps.map { source ->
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

/** Which of an app's channels are rows on Home: its favourites, all of them, or a group each. */
internal fun LauncherActivity.feedLivePage(source: AppFeeds.Source): PanelPage {
    val all = feedLiveList?.takeIf { it.first == source.authority }?.second ?: run {
        // Up to 600 channels from another app: never on the main thread.
        if (!feedLiveListLoading && !panel.crawling) {
            feedLiveListLoading = true
            runLocal {
                val list = FeedLive.channels(applicationContext, source.authority).orEmpty()
                runOnUiThread { feedLiveListLoading = false; feedLiveList = source.authority to list; panel.refresh() }
            }
        }
        null
    }
    val app = feedLiveApp(source)
    val on = feedLiveOn(source)
    val items = if (all.isNullOrEmpty()) emptyList() else {
        val keys = FeedLive.keys(all)
        // One fixed entry for the rows' own settings: a list of them here would move the switches as they are used.
        listOf(PanelItem(getString(R.string.feed_live_on_home), meta = getString(R.string.feed_live_row_meta), kind = ItemKind.NAV,
            value = keys.count { it in on }.toString()) { panel.push { feedLiveRowsPage(source) } }) + keys.mapIndexed { i, key ->
            val n = FeedLive.inRow(all, key).size
            PanelItem(FeedLive.rowName(this, key), meta = resources.getQuantityString(R.plurals.feed_live_count, n, n), kind = ItemKind.TOGGLE, on = key in on,
                section = getString(R.string.feed_live_choose).takeIf { i == 0 }) {
                if (key !in on && on.size >= FeedLive.MAX_ROWS) toast(getString(R.string.feed_live_full, FeedLive.MAX_ROWS))
                else setFeedLiveRow(source, key, key !in on)
            }
        }
    }
    return PanelPage(
        eyebrow = getString(R.string.customise_eyebrow),
        title = getString(R.string.feed_live_title, app),
        body = getString(R.string.feed_live_body, FeedLive.MAX_ROWS, app),
        items = items,
        empty = if (all == null) getString(R.string.channels_loading) else getString(R.string.feed_live_empty, app),
    )
}

/** The channel rows on Home, each with its own settings. */
private fun LauncherActivity.feedLiveRowsPage(source: AppFeeds.Source): PanelPage {
    val on = feedLiveOn(source)
    val keys = feedLiveList?.second?.let(FeedLive::keys).orEmpty().filter { it in on }
    return PanelPage(eyebrow = getString(R.string.feed_live_title, feedLiveApp(source)), title = getString(R.string.feed_live_on_home),
        items = keys.map { key ->
            PanelItem(FeedFilters.options(this, FeedLive.rowId(source.authority, key)).name ?: FeedLive.rowName(this, key), kind = ItemKind.NAV) {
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

/** One channel row's own settings: what its cards show, which channels, how many, in what order, its name. */
internal fun LauncherActivity.feedLiveRowPage(source: AppFeeds.Source, key: String): PanelPage {
    val id = FeedLive.rowId(source.authority, key)
    val o = FeedFilters.options(this, id)
    val d = FeedFilters.Options()
    fun changed() { loadChannels(); panel.refresh() }
    val items = buildList {
        add(cycle(getString(R.string.feed_live_style), FeedLive.Style.entries, o.liveStyle, { getString(when (it) {
            FeedLive.Style.LOGO -> R.string.feed_live_style_logo
            FeedLive.Style.NOW -> R.string.feed_live_style_now
            FeedLive.Style.ART -> R.string.feed_live_style_art
        }) }, getString(R.string.feed_live_style_meta), default = d.liveStyle) { v -> FeedFilters.setLiveStyle(this@feedLiveRowPage, id, v); changed() })
        if (key != FeedLive.FAVOURITES) add(toggle(getString(R.string.feed_favourites_only), o.favouritesOnly, getString(R.string.feed_live_favs_meta), default = d.favouritesOnly) { v ->
            FeedFilters.setFavouritesOnly(this@feedLiveRowPage, id, v); changed()
        })
        add(cycle(getString(R.string.feed_cards), FeedFilters.CARD_COUNTS, o.maxCards, { it.toString() }, default = d.maxCards) { v ->
            FeedFilters.setMaxCards(this@feedLiveRowPage, id, v); changed()
        })
        add(cycle(getString(R.string.feed_live_order), listOf(FeedFilters.LeagueOrder.APP, FeedFilters.LeagueOrder.NAME), o.leagueOrder, this@feedLiveRowPage::leagueOrderLabel, default = d.leagueOrder) { v ->
            FeedFilters.setLeagueOrder(this@feedLiveRowPage, id, v); changed()
        })
        val own = "${feedLiveApp(source)} \u00B7 ${FeedLive.rowName(this@feedLiveRowPage, key)}"
        add(PanelItem(getString(R.string.feed_rename), meta = getString(R.string.feed_rename_meta), value = o.name ?: own) {
            askLiveText(R.string.feed_rename, R.string.feed_rename_ask, o.name.orEmpty(), secret = false, plain = true) { typed ->
                FeedFilters.setName(this@feedLiveRowPage, id, typed)
                changed()
            }
        })
    }
    return PanelPage(eyebrow = feedLiveApp(source), title = o.name ?: FeedLive.rowName(this, key), items = items)
}
