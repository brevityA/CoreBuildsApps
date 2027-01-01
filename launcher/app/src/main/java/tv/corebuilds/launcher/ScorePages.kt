package tv.corebuilds.launcher

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import android.widget.FrameLayout

// Customise: Live TV and Scores.
// Part of [LauncherActivity], which holds the state these pages show and change.

internal fun LauncherActivity.scoresStatusLabel(): String =
    if (!Scores.enabled(this)) getString(R.string.value_off)
    else resources.getQuantityString(R.plurals.scores_leagues, Scores.leagues(this).size, Scores.leagues(this).size)

/**
 * OK on a game: its channel in Live TV when the provider has one of the game's networks;
 * else Core Line, which has the full board; else where it is on.
 */
internal fun LauncherActivity.openGame(game: Scores.Game) {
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

/** One switch for every score on Home, wherever it is offered: Scores, a feed row's Games, a game's own menu. */
internal fun LauncherActivity.hideScoresItem(): PanelItem =
    toggle(getString(R.string.scores_hide), Scores.hidden(this), getString(R.string.scores_hide_meta), default = false) { v ->
        Scores.setHidden(this, v)
        panel.refresh()
    }

internal fun LauncherActivity.scoresPage(): PanelPage {
    val on = Scores.enabled(this)
    val s = state.settings
    val items = mutableListOf(
        toggle(getString(R.string.scores_show), on, meta = getString(R.string.scores_show_meta)) { v ->
            Scores.setEnabled(this, v)
            if (v) Scores.refresh(this)
            panel.refresh()
        },
        hideScoresItem(),
    )
    if (on) {
        items += PanelItem(getString(R.string.scores_leagues_title), value = scoresStatusLabel(), meta = getString(R.string.scores_leagues_meta), kind = ItemKind.NAV) { panel.push { scoresLeaguesPage() } }
        items += toggle(getString(R.string.scores_rows), Scores.rowsOn(this), meta = getString(R.string.scores_rows_meta, Scores.MAX_ROWS)) { v -> Scores.setRowsOn(this, v); panel.refresh() }
        items += cycle(getString(R.string.scores_opener), Scores.Opener.entries, Scores.opener(this), this@scoresPage::scoresOpenerLabel,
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
            if (v && WidgetKind.SCORES !in state.settings.widgets && state.settings.widgets.size >= WidgetKind.MAX) { toast(getString(R.string.widgets_full, WidgetKind.MAX)); return@toggle }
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
internal fun LauncherActivity.openDownloader(code: String) {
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

internal fun LauncherActivity.scoresOpenerLabel(opener: Scores.Opener) = getString(when (opener) {
    Scores.Opener.STADIUM -> R.string.scores_opener_stadium
    Scores.Opener.LINE -> R.string.scores_opener_line
})

/** What holding OK on the Scores widget or a score row offers: its leagues, its rows, and the rest of Scores. */
internal fun LauncherActivity.scoresItems(): List<PanelItem> = listOf(
    PanelItem(getString(R.string.scores_leagues_title), value = scoresStatusLabel(), meta = getString(R.string.scores_leagues_meta), kind = ItemKind.NAV) { panel.push { scoresLeaguesPage() } },
    toggle(getString(R.string.scores_rows), Scores.rowsOn(this), meta = getString(R.string.scores_rows_meta, Scores.MAX_ROWS)) { v -> Scores.setRowsOn(this, v); panel.refresh() },
    hideScoresItem(),
    PanelItem(getString(R.string.scores_all_settings), meta = getString(R.string.scores_menu_meta), kind = ItemKind.NAV) { panel.push { scoresPage() } },
)

internal fun LauncherActivity.scoresLeaguesPage(): PanelPage {
    val chosen = Scores.leagues(this)
    return page(getString(R.string.scores_leagues_title), Scores.LEAGUES.map { league ->
        toggle(league.label, league.id in chosen) { v ->
            val now = Scores.leagues(this)
            Scores.setLeagues(this, if (v) now + league.id else now - league.id)
            panel.refresh()
        }
    })
}

internal fun LauncherActivity.openLiveSettings() {
    openPanel { customisePage() }
    panel.push { livePage() }
}

internal fun LauncherActivity.liveStatusLabel(): String {
    val src = LiveTv.source(this)
    if (!src.configured) return getString(R.string.live_not_set)
    return when (val st = LiveTv.status) {
        is LiveTv.Status.Loading -> getString(R.string.live_loading)
        is LiveTv.Status.Failed -> getString(R.string.live_failed_value)
        is LiveTv.Status.Ready -> resources.getQuantityString(R.plurals.live_channels, st.channels, st.channels)
        else -> getString(if (src.kind == LiveTv.Kind.XTREAM) R.string.live_kind_xtream else R.string.live_kind_m3u)
    }
}

internal fun LauncherActivity.livePage(): PanelPage {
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

internal fun LauncherActivity.liveSaved() {
    if (LiveTv.source(this).configured) LiveTv.refresh(this, force = true)
    panel.refresh()
}

internal fun LauncherActivity.liveKindPage(): PanelPage {
    val src = LiveTv.source(this)
    return page(getString(R.string.live_kind), LiveTv.Kind.entries.map { k ->
        PanelItem(getString(if (k == LiveTv.Kind.XTREAM) R.string.live_kind_xtream else R.string.live_kind_m3u),
            meta = getString(if (k == LiveTv.Kind.XTREAM) R.string.live_kind_xtream_meta else R.string.live_kind_m3u_meta), selected = k == src.kind) {
            if (k != src.kind) LiveTv.saveSource(this, LiveTv.Source(kind = k))
            panel.back()
        }
    })
}

internal fun LauncherActivity.livePlayerPage(): PanelPage {
    val chosen = LiveTv.player(this)
    val items = listOf(PanelItem(getString(R.string.live_player_ask), meta = getString(R.string.live_player_ask_meta), selected = chosen.isEmpty()) { LiveTv.setPlayer(this, ""); panel.back() }) +
        LiveTv.players(this).map { (pkg, label) -> PanelItem(label, selected = pkg == chosen) { LiveTv.setPlayer(this, pkg); panel.back() } }
    return page(getString(R.string.live_player), items, body = getString(R.string.live_player_body))
}

internal fun LauncherActivity.liveRowsPage(): PanelPage {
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
internal fun LauncherActivity.liveLocksPage(): PanelPage {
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
internal fun LauncherActivity.playLive(id: String) {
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
internal fun LauncherActivity.showReminder(r: LiveReminders.Reminder) {
    saver.end()
    showCut(android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle(R.string.live_reminder_title)
        .setMessage(getString(R.string.live_reminder_now, r.title, r.channelName))
        .setPositiveButton(R.string.live_reminder_watch) { _, _ -> playLive(r.channelId) }
        .setNegativeButton(R.string.live_reminder_later, null)
        .create())
}

/** One line of text for Live TV's settings; [secret] hides it as it is typed and never shows the saved one. */
internal fun LauncherActivity.askLiveText(title: Int, message: Int?, initial: String, secret: Boolean, plain: Boolean = false, done: (String) -> Unit) {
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
