package tv.corebuilds.launcher

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.view.View
import java.util.Locale
import java.util.concurrent.RejectedExecutionException
import tv.corebuilds.launcher.LauncherActivity.Companion.MIN_INFO_DP
import tv.corebuilds.launcher.LauncherActivity.Companion.QS_ART
import tv.corebuilds.launcher.LauncherActivity.Companion.REQUEST_PICK_ICON
import tv.corebuilds.launcher.LauncherActivity.Companion.REQUEST_PICK_IMAGE
import tv.corebuilds.launcher.LauncherActivity.Companion.SAFE_Y
import tv.corebuilds.launcher.LauncherActivity.Companion.TOP_BAR_DP

// Customise › Quick settings.
// Part of [LauncherActivity], which holds the state these pages show and change.

internal fun LauncherActivity.updateQs(change: (QsConfig) -> QsConfig) {
    QsConfig.write(applicationContext, change(QsConfig.read(applicationContext)))
    panel.refresh()
}

internal fun LauncherActivity.qsSizeLabel(size: QsSize) = getString(when (size) {
    QsSize.SMALL -> R.string.qs_size_small
    QsSize.MEDIUM -> R.string.qs_size_medium
    QsSize.LARGE -> R.string.qs_size_large
})

internal fun LauncherActivity.qsTileName(tile: QsTile) = getString(when (tile) {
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
    QsTile.RESTART -> R.string.restart_core
    QsTile.PHONE -> R.string.phone_title
})

internal fun LauncherActivity.qsItemName(item: QsItem): String = when (item) {
    is QsTile -> qsTileName(item)
    is QsApp -> apps.firstOrNull { it.packageName == item.packageName }?.label ?: QsConfig.read(this).names[item.packageName] ?: item.packageName
}

/** What Customise lists: an app that is no longer on the TV keeps its place, unseen, for when it is back. */
private fun LauncherActivity.qsListed(c: QsConfig): List<QsItem> =
    c.order.filter { item -> item !is QsApp || apps.any { it.packageName == item.packageName } }

internal fun LauncherActivity.qsPage(): PanelPage {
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
            PanelItem(getString(R.string.qs_tiles), value = qsListed(c).let { all -> "${all.count { it !in c.hidden }} / ${all.size}" }, meta = getString(R.string.qs_tiles_meta), kind = ItemKind.NAV) { panel.push { qsTilesPage() } },
            PanelItem(getString(R.string.qs_your_apps), value = qsListed(c).count { it is QsApp }.takeIf { it > 0 }?.toString(), meta = getString(R.string.qs_your_apps_meta), kind = ItemKind.NAV) { panel.push { qsAppsPage() } },
            PanelItem(getString(R.string.qs_icons), meta = getString(R.string.qs_icons_meta), kind = ItemKind.NAV) { panel.push { qsIconsPage() } },
            PanelItem(getString(R.string.qs_tile_order), meta = getString(R.string.rows_order_meta), kind = ItemKind.NAV) { panel.push { qsOrderPage() } },
            PanelItem(getString(R.string.qs_try), meta = getString(R.string.qs_try_meta)) {
                panel.close(); openQuickSettings()
            },
        ),
    )
}

internal fun LauncherActivity.qsTilesPage(): PanelPage {
    val c = QsConfig.read(this)
    return PanelPage(
        eyebrow = getString(R.string.qs_setting).uppercase(java.util.Locale.getDefault()),
        title = getString(R.string.qs_tiles),
        body = getString(R.string.qs_tiles_body),
        items = qsListed(c).map { tile ->
            val on = tile !in c.hidden
            PanelItem(qsItemName(tile), kind = ItemKind.TOGGLE, on = on) {
                updateQs { it.copy(hidden = if (on) it.hidden + tile else it.hidden - tile) }
            }
        },
    )
}

internal fun LauncherActivity.qsOrderPage(): PanelPage {
    val c = QsConfig.read(this)
    val listed = qsListed(c)
    return PanelPage(
        eyebrow = getString(R.string.qs_setting).uppercase(java.util.Locale.getDefault()),
        title = getString(R.string.qs_tile_order),
        body = getString(if (carryingTile == null) R.string.rows_order_body else R.string.rows_order_carrying),
        items = listed.mapIndexed { index, tile ->
            val held = carryingTile == tile
            PanelItem(
                "${index + 1}   ${qsItemName(tile)}",
                value = if (held) "\u25B2\u25BC" else null,
                selected = held,
                meta = if (tile in c.hidden) getString(R.string.rows_order_hidden) else null,
                onDirection = { d ->
                    if (carryingTile != tile) false else {
                        val step = when (d) { View.FOCUS_UP -> -1; View.FOCUS_DOWN -> 1; else -> 0 }
                        val to = index + step
                        if (step != 0 && to in listed.indices) {
                            updateQs { it.moved(tile, listed[to], after = step > 0) }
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

/** Your apps in Quick settings first (OK takes one out), then every app A to Z (OK adds it at the end). */
internal fun LauncherActivity.qsAppsPage(): PanelPage {
    val inside = QsConfig.read(this).apps
    // Google's own shortcuts are not apps, and the assistant has its tile.
    val pickable = apps.filterNot { (state.settings.hideSystem && it.utility) || Shortcuts.isShortcut(it.packageName) }
    val mine = inside.mapNotNull { pkg -> pickable.firstOrNull { it.packageName == pkg } }
    val items = ArrayList<PanelItem>()
    fun flip(app: LaunchableApp, fromMine: Boolean) {
        val at = panel.focusedIndex
        QsConfig.write(applicationContext, QsConfig.read(applicationContext).toggleApp(app.packageName, app.label))
        panel.refresh(if (fromMine) at else at + if (app.packageName in inside) -1 else 1)
    }
    mine.forEachIndexed { i, app ->
        items += PanelItem(app.label, art = app.art, selected = true,
            section = if (i == 0) getString(R.string.qs_setting) else null) { flip(app, fromMine = true) }
    }
    pickable.sortedBy { it.label.lowercase(Locale.getDefault()) }.forEachIndexed { i, app ->
        items += PanelItem(app.label, art = app.art, selected = app.packageName in inside,
            section = if (i == 0) getString(R.string.my_row_all_apps) else null) { flip(app, fromMine = false) }
    }
    return PanelPage(eyebrow = getString(R.string.qs_setting).uppercase(java.util.Locale.getDefault()), title = getString(R.string.qs_your_apps), body = getString(R.string.qs_your_apps_body), items = items)
}

internal fun LauncherActivity.qsShapeLabel(shape: QsShape) = getString(when (shape) {
    QsShape.CIRCLE -> R.string.qs_shape_circle
    QsShape.HEXAGON -> R.string.qs_shape_hexagon
    QsShape.NONE -> R.string.shape_none
})

internal fun LauncherActivity.qsColourLabel(colour: QsColour) = getString(when (colour) {
    QsColour.PLAIN -> R.string.qs_colour_plain
    QsColour.ACCENT -> R.string.icon_fx_colour_accent
})

/** Every tile that wears an icon, by the key its icon is saved under; each input has its own. */
private fun LauncherActivity.qsIconRows(c: QsConfig): List<Pair<String, String>> = qsListed(c).flatMap { item ->
    when (item) {
        QsTile.VOLUME -> emptyList()
        QsTile.INPUTS -> TvInputs.hdmi(this).map { AppLock.inputKey(it.id) to it.label }
        else -> listOf(item.key to qsItemName(item))
    }
}

/** The shape and colour of every icon, then each tile's own. */
internal fun LauncherActivity.qsIconsPage(): PanelPage {
    val c = QsConfig.read(this)
    return PanelPage(
        eyebrow = getString(R.string.qs_setting).uppercase(java.util.Locale.getDefault()),
        title = getString(R.string.qs_icons),
        items = listOf(
            cycle(getString(R.string.qs_shape), QsShape.entries, c.shape, this::qsShapeLabel, getString(R.string.qs_shape_meta), QsShape.CIRCLE) { v -> updateQs { it.copy(shape = v) } },
            cycle(getString(R.string.qs_colour), QsColour.entries, c.colour, this::qsColourLabel, getString(R.string.qs_colour_meta), QsColour.PLAIN) { v -> updateQs { it.copy(colour = v) } },
        ) + qsIconRows(c).mapIndexed { i, (key, name) ->
            PanelItem(name, value = if (key in c.icons) getString(R.string.custom_art_state) else null, kind = ItemKind.NAV,
                section = if (i == 0) getString(R.string.qs_icons_each) else null) { openQsIconPicker(key) }
        },
    )
}

/** Core's own icons, then each icon pack's browser, then a picture from the TV's storage. */
internal fun LauncherActivity.openQsIconPicker(key: String) {
    if (panel.crawling) throw SidePanel.CrawlStop
    val name = qsIconRows(QsConfig.read(this)).firstOrNull { it.first == key }?.second ?: return
    try {
        appLoader.execute {
            val browsable = packs.filter { info ->
                packageManager.queryActivities(Intent(CustomArtStore.PICK_ICON_ACTION).setPackage(info.packageName)).isNotEmpty()
            }
            runOnUiThread {
                if (isFinishing || isDestroyed || !panel.isOpen) return@runOnUiThread
                panel.push { qsIconPage(key, name, browsable) }
            }
        }
    } catch (_: RejectedExecutionException) { }
}

private fun LauncherActivity.qsIconPage(key: String, name: String, browsable: List<IconPackInfo>): PanelPage {
    val current = QsConfig.read(this).icons[key]
    val items = ArrayList<PanelItem>()
    items += PanelItem(getString(R.string.art_default), meta = getString(R.string.qs_icon_default_meta), selected = current == null) { setQsIcon(key, null) }
    for (info in browsable) {
        items += PanelItem(getString(R.string.art_browse, packLabel(info)), meta = getString(R.string.art_browse_meta),
            selected = (current as? QsIcon.Pack)?.packageName == info.packageName) {
            pendingArtApp = QS_ART + key
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(CustomArtStore.PICK_ICON_ACTION).setPackage(info.packageName), REQUEST_PICK_ICON)
            } catch (_: ActivityNotFoundException) {
                pendingArtApp = null
                toast(getString(R.string.art_browse_failed, packLabel(info)))
            }
        }
    }
    items += PanelItem(getString(R.string.art_image), meta = getString(R.string.input_icon_image_meta), selected = current is QsIcon.Picture) {
        pendingArtApp = QS_ART + key
        if (!startPicker(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQUEST_PICK_IMAGE, getString(R.string.wallpaper_pick))) {
            pendingArtApp = null
            toast(getString(R.string.art_no_image_picker))
        }
    }
    QsIcons.GLYPHS.entries.forEachIndexed { i, (id, glyph) ->
        items += PanelItem(getString(glyph.second), icon = glyph.first, selected = current == QsIcon.Glyph(id),
            section = if (i == 0) getString(R.string.qs_icons_core) else null) { setQsIcon(key, QsIcon.Glyph(id)) }
    }
    return PanelPage(eyebrow = getString(R.string.qs_icons).uppercase(java.util.Locale.getDefault()), title = name, items = items)
}

/** Null puts the tile's own icon back. */
internal fun LauncherActivity.setQsIcon(key: String, icon: QsIcon?) {
    val c = QsConfig.read(applicationContext)
    if (c.icons[key] == icon) return
    QsConfig.write(applicationContext, c.copy(icons = if (icon == null) c.icons - key else c.icons + (key to icon)))
    panel.refresh()
}

/** From a tile held in Quick settings, here or over another app. */
internal fun LauncherActivity.openQsEdit(place: String) {
    if (quick.isOpen) quick.close()
    when {
        place == QuickSettings.EDIT_APPS -> openPanel { qsAppsPage() }
        place.startsWith(QuickSettings.EDIT_ICON) -> {
            openPanel { qsIconsPage() }
            // Behind the PIN the panel is not open yet: the page of icons is where it lands.
            if (panel.isOpen) openQsIconPicker(place.removePrefix(QuickSettings.EDIT_ICON))
        }
        else -> openPanel { qsPage() }
    }
}

/** A look and the row alignment it is drawn for: Depth centres its rows, and leaving it puts them back on the left. */
internal fun LauncherActivity.withLook(s: HomeSettings, theme: LauncherTheme): HomeSettings = s.copy(theme = theme, rowsAlign = when {
    theme == LauncherTheme.APPLE_TV -> RowsAlign.CENTRE
    s.theme == LauncherTheme.APPLE_TV && s.rowsAlign == RowsAlign.CENTRE -> RowsAlign.LEFT
    else -> s.rowsAlign
})

internal fun LauncherActivity.shapeLabel(shape: CardShape) = getString(when (shape) {
    CardShape.LOOK -> R.string.shape_look
    CardShape.HEX_CUT -> R.string.shape_hex
    CardShape.ROUNDED -> R.string.shape_rounded
    CardShape.SHARP -> R.string.shape_sharp
    CardShape.GLASS -> R.string.shape_glass
    CardShape.NONE -> R.string.shape_none
})

internal fun LauncherActivity.themeLabel(theme: LauncherTheme) = getString(when (theme) {
    LauncherTheme.CORE -> R.string.theme_core
    LauncherTheme.GOOGLE_TV -> R.string.theme_google
    LauncherTheme.APPLE_TV -> R.string.theme_apple
    LauncherTheme.MINIMAL -> R.string.theme_minimal
    LauncherTheme.CLASSIC -> R.string.theme_classic
})

internal fun LauncherActivity.themeMeta(theme: LauncherTheme) = getString(when (theme) {
    LauncherTheme.CORE -> R.string.theme_core_meta
    LauncherTheme.GOOGLE_TV -> R.string.theme_google_meta
    LauncherTheme.APPLE_TV -> R.string.theme_apple_meta
    LauncherTheme.MINIMAL -> R.string.theme_minimal_meta
    LauncherTheme.CLASSIC -> R.string.theme_classic_meta
})

/** Focusing a theme previews it on the home behind the panel; OK keeps it, Back returns to the saved one. */
internal fun LauncherActivity.themePage(): PanelPage = choicePage(
    getString(R.string.setting_theme),
    LauncherTheme.entries.map { theme ->
        PanelItem(themeLabel(theme), meta = themeMeta(theme), selected = (previewBase ?: state.settings).theme == theme,
            onFocus = { preview { withLook(it, theme) } }) {
            updateSettings { withLook(it, theme) }
        }
    },
)

internal fun LauncherActivity.plateLabel(plate: IconPlate) = getString(when (plate) {
    IconPlate.SOLID -> R.string.plate_solid
    IconPlate.GLASS -> R.string.plate_glass
    IconPlate.NONE -> R.string.plate_none
    IconPlate.LOGO -> R.string.plate_logo
})

internal fun LauncherActivity.rowShown(kind: RowKind): Boolean = when (kind) {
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
internal fun LauncherActivity.slider(title: String, value: Int, min: Int, max: Int, step: Int, meta: String?, label: (Int) -> String = { "$it%" }, set: (Int) -> Unit): PanelItem =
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

internal fun LauncherActivity.headlineFits(s: HomeSettings): Boolean =
    resources.configuration.screenHeightDp * s.rowsTop / 100 - (SAFE_Y + TOP_BAR_DP + 16) >= MIN_INFO_DP

internal fun LauncherActivity.placeLabel(place: RowsPlace) = getString(when (place) {
    RowsPlace.HEADLINE -> R.string.place_headline
    RowsPlace.FILL -> R.string.place_fill
    RowsPlace.BOTTOM -> R.string.place_bottom
    RowsPlace.SPLIT -> R.string.place_split
})

internal fun LauncherActivity.alignLabel(align: RowsAlign) = getString(when (align) {
    RowsAlign.LEFT -> R.string.align_left
    RowsAlign.CENTRE -> R.string.align_centre
    RowsAlign.RIGHT -> R.string.align_right
})

internal fun LauncherActivity.spacingLabel(spacing: RowSpacing) = getString(when (spacing) {
    RowSpacing.TIGHT -> R.string.spacing_tight
    RowSpacing.STANDARD -> R.string.spacing_standard
    RowSpacing.ROOMY -> R.string.spacing_roomy
})

internal fun LauncherActivity.dimPage(): PanelPage = choicePage(
    getString(R.string.dim_title),
    Dim.entries.map { level ->
        PanelItem(dimLabel(level), selected = (previewBase ?: state.settings).dim == level, onFocus = { preview { it.copy(dim = level) } }) {
            updateSettings { it.copy(dim = level) }
        }
    },
)

internal fun LauncherActivity.cardSizePage(): PanelPage = choicePage(
    getString(R.string.card_size_title),
    CardSize.entries.map { size ->
        PanelItem(cardSizeLabel(size), meta = cardSizeMeta(size), selected = state.settings.cardScale == 0 && state.settings.cardSize == size) {
            updateSettings { it.copy(cardSize = size, cardScale = 0) }
        }
    } + PanelItem(customSizeLabel(state.settings.cardScale), meta = getString(R.string.card_size_custom_meta), selected = state.settings.cardScale > 0) { startCardSizing(null) },
)

/** Core's own language, apart from the TV's: Android 13 and later keep it per app. */
internal fun LauncherActivity.languageItems(): List<PanelItem> {
    if (android.os.Build.VERSION.SDK_INT < 33) return emptyList()
    val now = CoreLanguage.current(this)
    return listOf(PanelItem(getString(R.string.language_title), meta = getString(R.string.language_meta), kind = ItemKind.NAV,
        value = now?.let { CoreLanguage.name(it) } ?: getString(R.string.language_tv)) { panel.push { languagePage() } })
}

internal fun LauncherActivity.languagePage(): PanelPage {
    val now = CoreLanguage.current(this)
    return choicePage(getString(R.string.language_title),
        listOf(PanelItem(getString(R.string.language_tv), selected = now == null) { CoreLanguage.set(this, null) }) +
            CoreLanguage.TAGS.map { tag -> PanelItem(CoreLanguage.name(tag), selected = now == tag) { CoreLanguage.set(this, tag) } })
}

internal fun LauncherActivity.choicePage(title: String, items: List<PanelItem>) =
    PanelPage(eyebrow = getString(R.string.customise_eyebrow), title = title, items = items)

/**
 * Adding apps, after Niagara: your favourites pinned at the top in their
 * order, then every app A to Z under big letters, with a letter rail beside
 * the list. Left / Right jump a letter; OK adds or takes away, and the row
 * you are on stays under focus as the favourites above it grow or shrink.
 */
internal fun LauncherActivity.openFavouritesPicker(asRoot: Boolean) {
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
    if (asRoot) openPanel(page = page) else panel.push(page)
}
