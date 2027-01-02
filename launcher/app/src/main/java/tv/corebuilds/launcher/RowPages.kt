package tv.corebuilds.launcher

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import java.util.Locale
import java.util.concurrent.RejectedExecutionException
import tv.corebuilds.launcher.LauncherActivity.Companion.ASKED_FILE
import tv.corebuilds.launcher.LauncherActivity.Companion.KEY_LISTINGS_ASKED
import tv.corebuilds.launcher.LauncherActivity.Companion.REQUEST_PICK_ICON
import tv.corebuilds.launcher.LauncherActivity.Companion.REQUEST_PICK_IMAGE

// Customise: rows and folders.
// Part of [LauncherActivity], which holds the state these pages show and change.

// ---------------------------------------------------------------- rows

internal fun LauncherActivity.rowName(kind: RowKind): String = if (MyRows.isMine(kind)) MyRows.get(this, kind)?.name ?: getString(R.string.my_row_default) else getString(when (kind) {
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
internal fun LauncherActivity.rowsPage(): PanelPage {
    val s = state.settings
    val rowsOn = s.rowOrder.count { it != RowKind.WIDGETS && rowShown(it) }
    return page(getString(R.string.group_layout), listOfNotNull(
        PanelItem(getString(R.string.home_layout), value = homeLayoutLabel(s.homeLayout), meta = getString(R.string.home_layout_meta), kind = ItemKind.NAV) {
            panel.push { homeLayoutPage() }
        },
        stageLookItem(),
        PanelItem(getString(R.string.rows_shown), value = resources.getQuantityString(R.plurals.rows_count, rowsOn, rowsOn), meta = getString(R.string.rows_shown_meta), kind = ItemKind.NAV) {
            panel.push { rowsShownPage() }
        },
        PanelItem(getString(R.string.row_settings), meta = getString(R.string.row_settings_meta), kind = ItemKind.NAV) { panel.push { rowSettingsPage() } },
        cycle(getString(R.string.rows_place), RowsPlace.entries, s.rowsPlace, this@rowsPage::placeLabel, getString(R.string.rows_place_meta), default = HomeSettings().rowsPlace) { v ->
            updateSettings { it.copy(rowsPlace = v) }; panel.refresh()
        },
        cycle(getString(R.string.rows_spacing), RowSpacing.entries, s.rowSpacing, this@rowsPage::spacingLabel, default = HomeSettings().rowSpacing) { v -> updateSettings { it.copy(rowSpacing = v) } },
        toggle(getString(R.string.rows_headline), s.showHeadline,
            if (s.showHeadline && !headlineFits(s)) getString(R.string.rows_headline_no_room) else null, default = HomeSettings().showHeadline) { v -> updateSettings { it.copy(showHeadline = v) } },
        cycle(getString(R.string.rows_all_apps_layout), listOf(true, false), s.allAppsGrid,
            { grid -> getString(if (grid) R.string.rows_layout_grid else R.string.rows_layout_row) }, default = HomeSettings().allAppsGrid) { v -> updateSettings { it.copy(allAppsGrid = v) } },
        moreItem(R.string.more_layout_meta) { rowsMore() },
    ))
}

private fun LauncherActivity.rowsMore(): List<PanelItem> {
    val s = state.settings
    return listOfNotNull(
        cycle(getString(R.string.rows_align), RowsAlign.entries, s.rowsAlign, this@rowsMore::alignLabel, getString(R.string.rows_align_meta), default = HomeSettings().rowsAlign) { v -> updateSettings { it.copy(rowsAlign = v) } },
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
        toggle(getString(R.string.live_preview), s.livePreview, getString(R.string.live_preview_meta), default = HomeSettings().livePreview) { v ->
            updateSettings { it.copy(livePreview = v) }
            if (v) { recede(false); stage(true) } else { stage(false); recede(true) }
        },
        if (!s.showHeadline) null else toggle(getString(R.string.rows_hints), s.showHints, getString(R.string.rows_hints_meta),
            default = HomeSettings().showHints) { v -> updateSettings { it.copy(showHints = v) } },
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
    )
}

internal fun LauncherActivity.rowsShownPage(): PanelPage {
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
            if (v) { askedForListings = false; getSharedPreferences(ASKED_FILE, Context.MODE_PRIVATE).edit().remove(KEY_LISTINGS_ASKED).apply() }
            updateSettings { it.copy(showContinue = v) }
            if (v) loadWatchNext()
        },
        toggle(getString(R.string.row_inputs), s.showInputs, default = HomeSettings().showInputs) { v -> updateSettings { it.copy(showInputs = v) } },
        toggle(getString(R.string.row_recent), s.showRecents, default = HomeSettings().showRecents) { v -> updateSettings { it.copy(showRecents = v) } },
        toggle(getString(R.string.row_channels), s.showChannels, getString(R.string.row_channels_meta), default = HomeSettings().showChannels) { v -> updateSettings { it.copy(showChannels = v) } },
        PanelItem(getString(R.string.channels_choose), meta = getString(R.string.channels_choose_meta), kind = ItemKind.NAV) { if (!panel.crawling) channelList = null; panel.push { channelsPage() } },
    ) + listOfNotNull(sectionsItem().takeIf { watchedFeeds.isNotEmpty() || panel.crawling }) +
        watchedFeeds.map { it.packageName }.distinct().mapNotNull { hiddenLeaguesItem(it) } + feedLiveItems() + listOf(
        toggle(getString(R.string.setting_media_rows), s.mediaRows, getString(R.string.setting_media_rows_meta), default = HomeSettings().mediaRows) { v -> updateSettings { it.copy(mediaRows = v) } },
        toggle(getString(R.string.row_all_apps), s.showAllApps, default = HomeSettings().showAllApps) { v -> updateSettings { it.copy(showAllApps = v) } },
        toggle(getString(R.string.setting_row_titles), RowKind.entries.any { s.style.row(it).title }, getString(R.string.setting_row_titles_meta)) { v ->
            updateStyle { st -> RowKind.entries.fold(st) { acc, k -> acc.withRow(k, acc.row(k).copy(title = v)) } }
        },
    ))
}

/** Which widgets the Widgets row holds: one switch each. The order never changes, so a switch stays under the focus that turned it. */
internal fun LauncherActivity.widgetsPage(): PanelPage {
    val chosen = state.settings.widgets
    val order = WidgetKind.entries.filter { it in chosen || it.number == 1 }.sortedBy { it.base }
    // Only Rows shows them all: without a word, turning one on elsewhere looks broken.
    val layout = state.settings.homeLayout
    val notice = if (layout == HomeLayout.ROWS) emptyList() else listOf(PanelItem(
        getString(if (layout == HomeLayout.HIVE) R.string.widgets_some else R.string.widgets_hidden, homeLayoutLabel(layout)), meta = getString(R.string.widgets_hidden_meta)) {
        updateSettings { it.copy(homeLayout = HomeLayout.ROWS) }
    })
    return page(getString(R.string.widgets_choose), notice + order.map { kind ->
        toggle(Widgets.name(this, kind), kind in chosen) { v ->
            if (v && state.settings.widgets.size >= WidgetKind.MAX) { toast(getString(R.string.widgets_full, WidgetKind.MAX)); return@toggle }
            updateSettings { s -> s.copy(widgets = if (v) WidgetKind.with(kind, s.widgets) else s.widgets - kind, weather = s.weather || v && kind == WidgetKind.WEATHER) }
            if (kind == WidgetKind.WEATHER) refreshWidgets()
        }
    } + anotherWidgetItems(chosen) + chosen.mapIndexed { i, kind ->
        widgetPageItem(kind, Widgets.name(this, kind)).let { if (i == 0) it.copy(section = getString(R.string.widget_section_each)) else it }
    } + listOfNotNull(PanelItem(getString(R.string.widgets_reset), meta = getString(R.string.widget_reset_meta)) {
        updateSettings { it.copy(widgetLooks = emptyMap(), widgetShows = WidgetShows()) }
    }.takeIf { state.settings.widgetLooks.isNotEmpty() || state.settings.widgetShows != WidgetShows() }) + androidWidgetItems(), body = getString(R.string.widgets_choose_meta)).copy(start = notice.size)
}

/** Rows on Home: each of the user's own rows, then New row while there is a free slot. */
internal fun LauncherActivity.myRowItems(): List<PanelItem> {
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

internal fun LauncherActivity.myRowPage(kind: RowKind): PanelPage {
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
internal fun LauncherActivity.myRowAppsPage(kind: RowKind): PanelPage {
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

internal fun LauncherActivity.folderCard(folder: Folder, kind: RowKind): FolderCard {
    val custom = state.customArt[Folders.key(folder)]
    return FolderCard(this, folder, folderApps(folder), kind, custom?.let { inputArt(it) }, state.settings.showNames).apply {
        setOnClickListener { openFolder(this) }
        setOnLongClickListener { openFolderOptions(this); true }
        setOnFocusChangeListener { view, focused -> onCardFocus(view as FocusCard, focused) }
    }
}

internal fun LauncherActivity.openFolder(card: FolderCard) {
    lastCard = card.kind to Folders.key(card.folder)
    val folder = Folders.get(this, card.folder.id) ?: return
    folderOverlay.open(folder, folderApps(folder), plateFor(RowKind.ALL_APPS), card)
}

/** After a folder changed: Home redraws, and an open folder shows what it holds now. */
internal fun LauncherActivity.foldersChanged(focusPkg: String? = null) {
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

internal fun LauncherActivity.openFolderOptions(card: FolderCard) {
    lastCard = card.kind to Folders.key(card.folder)
    openPanel { folderPage(card.folder.id) }
}

/** Hold OK on an app inside a folder. */
internal fun LauncherActivity.openFolderAppOptions(app: LaunchableApp, folder: Folder) {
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
internal fun LauncherActivity.folderPickPage(app: LaunchableApp): PanelPage {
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
internal fun LauncherActivity.afterFolderPick(app: LaunchableApp, folder: Folder?) {
    var target = folderPickFrom
    if (target == RowKind.ALL_APPS to app.packageName && folder != null) target = RowKind.ALL_APPS to Folders.key(folder)
    foldersChanged()
    panel.close()
    refocus(target)
}

/**
 * After a panel closed over a Home that redrew: focus [target] once it is laid out (or the
 * open folder's card). Home's own pick can land elsewhere, since a widget may have taken
 * focus while the panel swapped pages.
 */
internal fun LauncherActivity.refocus(target: Pair<RowKind, String?>?) {
    if (target != null) lastCard = target
    window.decorView.post {
        if (panel.isOpen) return@post
        val view = if (folderOverlay.isOpen) folderOverlay.focusTarget() else cardFor(target)
        view?.requestFocus()
        (view as? FocusCard)?.takeIf { !folderOverlay.isOpen }?.let { revealCard(it) }
    }
}

/** Customise › Rows: the folders under My rows, and a new one. */
internal fun LauncherActivity.folderItems(): List<PanelItem> {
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

/** One folder's editor: open, apps, name, artwork, delete. */
internal fun LauncherActivity.folderPage(id: String): PanelPage {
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
internal fun LauncherActivity.folderAppsPage(id: String): PanelPage {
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
internal fun LauncherActivity.openFolderArtPicker(folder: Folder) {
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

internal fun LauncherActivity.setFolderArt(folder: Folder, art: CustomArt?, quiet: Boolean = false) {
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
internal fun LauncherActivity.askRowName(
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

/**
 * Projectivy's way: OK picks a row up, Up and Down carry it, OK puts it
 * down. The home behind the panel re-orders live.
 */
internal fun LauncherActivity.rowOrderPage(): PanelPage = PanelPage(
    eyebrow = getString(R.string.setting_rows).uppercase(java.util.Locale.getDefault()),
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
