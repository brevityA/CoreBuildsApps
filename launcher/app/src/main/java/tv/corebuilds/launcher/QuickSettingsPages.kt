package tv.corebuilds.launcher

import android.os.Build
import android.view.View
import java.util.Locale
import tv.corebuilds.launcher.LauncherActivity.Companion.MIN_INFO_DP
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
})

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
            PanelItem(getString(R.string.qs_tiles), value = "${c.shown.size} / ${QsTile.entries.size}", kind = ItemKind.NAV) { panel.push { qsTilesPage() } },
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

internal fun LauncherActivity.qsOrderPage(): PanelPage {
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
internal fun LauncherActivity.slider(title: String, value: Int, min: Int, max: Int, step: Int, meta: String, label: (Int) -> String = { "$it%" }, set: (Int) -> Unit): PanelItem =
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
