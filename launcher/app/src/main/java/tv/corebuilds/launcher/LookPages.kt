package tv.corebuilds.launcher

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import kotlin.math.roundToInt
import tv.corebuilds.launcher.LauncherActivity.Companion.REQUEST_LISTINGS
import tv.corebuilds.launcher.LauncherActivity.Companion.REQUEST_LOOK
import tv.corebuilds.launcher.LauncherActivity.Companion.REQUEST_NOTIFY
import tv.corebuilds.launcher.LauncherActivity.Companion.REQUEST_PICK_FONT
import tv.corebuilds.launcher.LauncherActivity.Companion.SETUP_TOUR

// Customise: colours, text and fonts, and each row's own settings.
// Part of [LauncherActivity], which holds the state these pages show and change.

// ---------------------------------------------------------------- colours

internal fun LauncherActivity.coloursPage(): PanelPage {
    val s = state.settings
    val st = s.style
    val items = buildList {
        add(PanelItem(getString(R.string.colour_theme), value = colourThemeLabel(st.colourTheme), meta = getString(R.string.colour_theme_meta),
            kind = ItemKind.NAV) { panel.push { colourThemePage() } })
        add(cycle(getString(R.string.setting_accent), AccentMode.entries, s.accent, this@coloursPage::accentLabel, getString(R.string.setting_accent_meta), default = HomeSettings().accent) { v ->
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
            add(cycle(getString(R.string.colour_custom), ACCENT_SWATCHES, st.accentColor.takeIf { it in ACCENT_SWATCHES } ?: ACCENT_SWATCHES[0], this@coloursPage::swatchLabel,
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
            add(cycle(getString(R.string.colour_gradient), GradientStop.entries, st.gradient, this@coloursPage::gradientLabel, getString(R.string.colour_gradient_meta), default = StyleSettings().gradient) { v ->
                updateStyle { it.copy(gradient = v) }
                applyAccent()
            })
        }
        add(cycle(getString(R.string.colour_surface), SurfaceTone.entries, st.surface, this@coloursPage::surfaceLabel, getString(R.string.colour_surface_meta), default = StyleSettings().surface) { v -> updateStyle { it.copy(surface = v) } })
        add(cycle(getString(R.string.colour_text), TextTone.entries, st.textTone, this@coloursPage::textToneLabel, default = StyleSettings().textTone) { v -> updateStyle { it.copy(textTone = v) } })
        add(toggle(getString(R.string.colour_bold_focus), st.boldFocus, getString(R.string.colour_bold_focus_meta), default = StyleSettings().boldFocus) { v -> updateStyle { it.copy(boldFocus = v) } })
        add(toggle(getString(R.string.colour_contrast), st.highContrast, getString(R.string.colour_contrast_meta), default = StyleSettings().highContrast) { v -> updateStyle { it.copy(highContrast = v) } })
        add(PanelItem(getString(R.string.colour_reset), meta = getString(R.string.colour_reset_meta)) { applyColourTheme(StyleSettings().colourTheme) })
    }
    return page(getString(R.string.group_colours), items, body = getString(R.string.colours_body))
}

/** Every Core Builds theme, applied as the focus moves over it so Home shows it straight away. */
internal fun LauncherActivity.colourThemePage(): PanelPage {
    val current = state.settings.style.colourTheme
    return PanelPage(
        eyebrow = getString(R.string.group_colours).uppercase(java.util.Locale.getDefault()),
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
internal fun LauncherActivity.applyColourTheme(t: ColourTheme) {
    updateSettings {
        it.copy(accent = AccentMode.CORE, style = it.style.copy(
            colourTheme = t, surface = t.surface, textTone = t.text,
            boldFocus = t.clearSight, highContrast = t.clearSight,
        ))
    }
    accentSource = null
    applyAccent()
}

internal fun LauncherActivity.colourThemeLabel(t: ColourTheme) = getString(when (t) {
    ColourTheme.BRAND -> R.string.palette_brand
    ColourTheme.CORE -> R.string.palette_core; ColourTheme.AURORA -> R.string.palette_aurora; ColourTheme.EMBER -> R.string.palette_ember
    ColourTheme.ORCHID -> R.string.palette_orchid; ColourTheme.MIDNIGHT -> R.string.palette_midnight; ColourTheme.GLACIER -> R.string.palette_glacier
    ColourTheme.DAYLIGHT -> R.string.palette_daylight; ColourTheme.CLEAR_RED_GREEN -> R.string.palette_clear_rg
    ColourTheme.CLEAR_BLUE_YELLOW -> R.string.palette_clear_by; ColourTheme.CLEAR_MONO -> R.string.palette_clear_mono
})

internal fun LauncherActivity.colourThemeMeta(t: ColourTheme) = getString(when (t) {
    ColourTheme.BRAND -> R.string.palette_brand_meta
    ColourTheme.CORE -> R.string.palette_core_meta; ColourTheme.AURORA -> R.string.palette_aurora_meta; ColourTheme.EMBER -> R.string.palette_ember_meta
    ColourTheme.ORCHID -> R.string.palette_orchid_meta; ColourTheme.MIDNIGHT -> R.string.palette_midnight_meta; ColourTheme.GLACIER -> R.string.palette_glacier_meta
    ColourTheme.DAYLIGHT -> R.string.palette_daylight_meta; ColourTheme.CLEAR_RED_GREEN -> R.string.palette_clear_rg_meta
    ColourTheme.CLEAR_BLUE_YELLOW -> R.string.palette_clear_by_meta; ColourTheme.CLEAR_MONO -> R.string.palette_clear_mono_meta
})

internal fun LauncherActivity.gradientLabel(g: GradientStop) = getString(when (g) {
    GradientStop.NEIGHBOUR -> R.string.gradient_neighbour; GradientStop.SAME -> R.string.gradient_same
    GradientStop.COMPLEMENT -> R.string.gradient_complement; GradientStop.CORE_BLUE -> R.string.gradient_core_blue
})

internal fun LauncherActivity.swatchLabel(color: Int) = getString(when (ACCENT_SWATCHES.indexOf(color)) {
    0 -> R.string.swatch_cyan; 1 -> R.string.swatch_blue; 2 -> R.string.swatch_violet; 3 -> R.string.swatch_pink
    4 -> R.string.swatch_rose; 5 -> R.string.swatch_amber; 6 -> R.string.swatch_lime; 7 -> R.string.swatch_green
    else -> R.string.swatch_white
})

internal fun LauncherActivity.surfaceLabel(t: SurfaceTone) = getString(when (t) {
    SurfaceTone.DARK -> R.string.surface_dark; SurfaceTone.TINTED -> R.string.surface_tinted; SurfaceTone.LIGHT -> R.string.surface_light
})

internal fun LauncherActivity.textToneLabel(t: TextTone) = getString(when (t) {
    TextTone.BRIGHT -> R.string.text_bright; TextTone.SOFT -> R.string.text_soft; TextTone.TINTED -> R.string.text_tinted
})

// ---------------------------------------------------------------- text and fonts

internal fun LauncherActivity.textPage(): PanelPage {
    val st = state.settings.style
    val headChoices = FontChoice.entries.filter { it != FontChoice.CUSTOM || Fonts.hasFile(this, FontRole.HEADLINE) }
    val bodyChoices = FontChoice.entries.filter { it != FontChoice.CORE_SERIF && (it != FontChoice.CUSTOM || Fonts.hasFile(this, FontRole.BODY)) }
    return page(getString(R.string.group_text), listOf(
        slider(getString(R.string.text_size), st.textScale, StyleSettings.TEXT_MIN, StyleSettings.TEXT_MAX, 5, getString(R.string.text_size_meta)) { v ->
            updateStyle { it.copy(textScale = v) }
        },
        cycle(getString(R.string.font_headline), headChoices, st.headlineFont, this@textPage::fontLabel, default = StyleSettings().headlineFont) { v -> updateStyle { it.copy(headlineFont = v) } },
        cycle(getString(R.string.font_body), bodyChoices, st.bodyFont.takeIf { it in bodyChoices } ?: FontChoice.OUTFIT, this@textPage::fontLabel) { v -> updateStyle { it.copy(bodyFont = v) } },
        PanelItem(getString(R.string.font_import_headline), meta = getString(R.string.font_import_meta)) { pickFont(FontRole.HEADLINE) },
        PanelItem(getString(R.string.font_import_body)) { pickFont(FontRole.BODY) },
        PanelItem(getString(R.string.text_reset)) {
            updateStyle { it.copy(textScale = 100, headlineFont = FontChoice.CORE_SERIF, bodyFont = FontChoice.OUTFIT) }
        },
    ))
}

internal fun LauncherActivity.fontLabel(f: FontChoice) = getString(when (f) {
    FontChoice.CORE_SERIF -> R.string.font_core_serif; FontChoice.OUTFIT -> R.string.font_outfit; FontChoice.SANS -> R.string.font_sans
    FontChoice.CONDENSED -> R.string.font_condensed; FontChoice.SERIF -> R.string.font_serif; FontChoice.MONO -> R.string.font_mono
    FontChoice.CASUAL -> R.string.font_casual; FontChoice.CUSTOM -> R.string.font_custom
})

/** A .ttf or .otf from any file app (a USB stick, Downloads, a cloud drive), copied into the launcher. */
internal fun LauncherActivity.pickFont(role: FontRole) {
    pendingFont = role
    val pick = Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
    if (!startPicker(pick, REQUEST_PICK_FONT, getString(R.string.font_pick))) toast(getString(R.string.font_no_picker))
}

internal fun LauncherActivity.importFont(uri: android.net.Uri) {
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

internal fun LauncherActivity.rowSettingsPage(): PanelPage = page(getString(R.string.row_settings), RowKind.entries.filter { !MyRows.isMine(it) || MyRows.get(this, it) != null }.map { kind ->
    val st = state.settings.style.row(kind)
    PanelItem(rowName(kind), value = rowSizeValue(st), kind = ItemKind.NAV) { panel.push { rowStylePage(kind) } }
})

internal fun LauncherActivity.watchAgeLabel(a: WatchAge) = if (a == WatchAge.ANY) getString(R.string.watch_age_any)
    else resources.getQuantityString(R.plurals.watch_age_days, a.days, a.days)

internal fun LauncherActivity.rowSizeLabel(size: RowSize) = when (size) {
    RowSize.AUTO -> getString(R.string.row_size_auto, globalSizeLabel())
    RowSize.COMPACT -> cardSizeLabel(CardSize.COMPACT)
    RowSize.STANDARD -> cardSizeLabel(CardSize.STANDARD)
    RowSize.LARGE -> cardSizeLabel(CardSize.LARGE)
    RowSize.FIT -> getString(R.string.row_size_fit)
}

internal fun LauncherActivity.rowSizeValue(st: RowStyle) = if (st.scale > 0) customSizeLabel(st.scale) else rowSizeLabel(st.size)

internal fun LauncherActivity.rowPlateLabel(p: RowPlate) = when (p) {
    RowPlate.AUTO -> getString(R.string.row_size_auto, plateLabel(state.settings.iconPlate))
    RowPlate.SOLID -> plateLabel(IconPlate.SOLID)
    RowPlate.GLASS -> plateLabel(IconPlate.GLASS)
    RowPlate.NONE -> plateLabel(IconPlate.NONE)
    RowPlate.LOGO -> plateLabel(IconPlate.LOGO)
}

internal fun LauncherActivity.rowStylePage(kind: RowKind, channel: AppChannel? = null, watchApp: String? = null, scoresWidget: Boolean = false): PanelPage {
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
        if (channel != null && (channel.fromFeed || channel.liveOf != null || channel.tabs.isNotEmpty())) add(sectionsItem())
        if (channel != null) hiddenLeaguesItem(channel.packageName)?.let { add(it) }
        // Held on a section's tab: its channels, lists and radio are picked where the separate rows' are.
        if (channel?.tabs?.isNotEmpty() == true) addAll(feedLiveItems(channel.packageName))
        if (channel != null && channel.fromFeed) {
            add(PanelItem(getString(R.string.feed_games), meta = getString(R.string.feed_games_meta), kind = ItemKind.NAV,
                value = feedGamesValue(channel.feedBase)) { panel.push { feedGamesPage(channel) } })
        }
        if (channel?.liveOf != null && channel.liveKey != null) {
            add(PanelItem(getString(R.string.feed_live_row), meta = getString(R.string.feed_live_row_meta), kind = ItemKind.NAV) {
                panel.push { feedLiveRowPage(channel.liveOf, channel.liveKey) }
            })
            add(PanelItem(getString(R.string.feed_live_pick), meta = getString(R.string.feed_live_meta), kind = ItemKind.NAV) {
                if (!panel.crawling) feedLiveList = null
                panel.push { feedLivePage(channel.liveOf) }
            })
        }
        if (channel != null && channel.categories.size >= 2) {
            add(PanelItem(getString(R.string.feed_leagues), meta = getString(R.string.feed_leagues_meta), kind = ItemKind.NAV,
                value = leaguesValue(channel.feedBase, channel.categories)) { panel.push { leaguesPage(channel.feedBase, channel.categories) } })
        }
        add(cycle(getString(R.string.row_size), RowSize.entries, st.size, { if (it == st.size) rowSizeValue(st) else rowSizeLabel(it) }, getString(R.string.row_size_meta), default = StyleSettings().row(kind).size) { v -> set { it.copy(size = v, scale = 0) } })
        add(PanelItem(getString(R.string.row_size_custom), meta = getString(R.string.card_size_custom_meta)) { startCardSizing(kind) })
        if (kind == RowKind.WIDGETS) {
            add(PanelItem(getString(R.string.widgets_choose), meta = getString(R.string.widgets_choose_meta), kind = ItemKind.NAV,
                value = state.settings.widgets.size.toString()) { panel.push { widgetsPage() } })
        }
        if (kind == RowKind.INPUTS) {
            add(PanelItem(getString(R.string.auto_switch), value = autoSwitchLabel(AutoInput.read(this@rowStylePage).mode),
                meta = getString(R.string.auto_switch_meta), kind = ItemKind.NAV) { panel.push { inputsPage() } })
        }
        add(toggle(getString(R.string.row_title), st.title, default = StyleSettings().row(kind).title) { v -> set { it.copy(title = v) } })
        if (kind == RowKind.CHANNELS) add(toggle(getString(R.string.watch_show_art), st.showArt,
            getString(if (Performance.light) R.string.row_show_art_light else R.string.row_show_art_meta), default = RowStyle().showArt) { v -> set { it.copy(showArt = v) } })
        val grid = kind == RowKind.ALL_APPS && state.settings.allAppsGrid
        add(toggle(getString(R.string.row_carousel), st.carousel,
            getString(if (grid) R.string.row_carousel_grid_meta else R.string.row_carousel_meta), default = StyleSettings().row(kind).carousel) { v -> set { it.copy(carousel = v) } })
        if (kind == RowKind.FAVOURITES || kind == RowKind.RECENT || kind == RowKind.ALL_APPS) {
            add(cycle(getString(R.string.cards_plate), RowPlate.entries, st.plate, this@rowStylePage::rowPlateLabel, default = StyleSettings().row(kind).plate) { v -> set { it.copy(plate = v) } })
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
            add(cycle(getString(R.string.watch_age), WatchAge.entries, watch.age, this@rowStylePage::watchAgeLabel, getString(R.string.watch_age_meta), default = WatchInfo().age) { v -> setWatch { it.copy(age = v) } })
            add(toggle(getString(R.string.watch_started_only), watch.startedOnly, getString(R.string.watch_started_only_meta), default = WatchInfo().startedOnly) { v -> setWatch { it.copy(startedOnly = v) } })
            add(toggle(getString(R.string.watch_hero), watch.hero, getString(R.string.watch_hero_meta), default = WatchInfo().hero) { v -> setWatch { it.copy(hero = v) } })
            if (watch.hero) add(toggle(getString(R.string.watch_show_art), watch.showArt,
                getString(if (Performance.light) R.string.watch_show_art_light else R.string.watch_show_art_meta), default = WatchInfo().showArt) { v -> setWatch { it.copy(showArt = v) } })
            if (watch.hero) add(toggle(getString(R.string.setting_honeycomb), watch.honeycomb, getString(R.string.watch_honeycomb_meta), default = WatchInfo().honeycomb) { v -> setWatch { it.copy(honeycomb = v) } })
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

internal fun LauncherActivity.backgroundGroupPage(): PanelPage {
    val s = state.settings
    val items = buildList {
        add(PanelItem(getString(R.string.setting_background), value = backgroundLabel(s.backdrop), kind = ItemKind.NAV) { panel.push { backgroundPage() } })
        when (s.backdrop) {
            Backdrop.WALLPAPER -> add(PanelItem(getString(R.string.wallpaper_choose), kind = ItemKind.NAV) { panel.push { wallpaperPage() } })
            Backdrop.MOTION -> add(PanelItem(getString(R.string.motion_choose), kind = ItemKind.NAV) { panel.push { motionPage() } })
            Backdrop.LIVE -> add(PanelItem(getString(R.string.moving_choose), value = saverShowLabel(s.live), kind = ItemKind.NAV) { panel.push { movingPage() } })
            else -> Unit
        }
        add(PanelItem(getString(R.string.setting_dim), value = dimLabel(s.dim), kind = ItemKind.NAV) { panel.push { dimPage() } })
        add(PanelItem(getString(R.string.dream_setting), value = saverStartLabel(s.saver.start), kind = ItemKind.NAV) { panel.push { saverPage() } })
        if (Look.current.pattern) add(toggle(getString(R.string.setting_honeycomb), s.honeycomb, getString(R.string.setting_honeycomb_meta), default = HomeSettings().honeycomb) { v -> updateSettings { it.copy(honeycomb = v) } })
        if (s.backdrop == Backdrop.WALLPAPER) {
            add(cycle(getString(R.string.setting_blur), listOf(0, 1, 2, 3), s.wallBlur, this@backgroundGroupPage::blurLabel, getString(R.string.setting_blur_meta), default = HomeSettings().wallBlur) { v -> updateSettings { it.copy(wallBlur = v) } })
            add(cycle(getString(R.string.setting_slideshow), listOf(0, 5, 15, 30, 60), s.slideshow, this@backgroundGroupPage::slideshowLabel, getString(R.string.setting_slideshow_meta), default = HomeSettings().slideshow) { v ->
                updateSettings { it.copy(slideshow = v) }
                lastSlideAt = System.currentTimeMillis()
            })
        }
    }
    return page(getString(R.string.group_background), items)
}

/** Favourites and All apps: what is in them, their order, their artwork. */
internal fun LauncherActivity.appsPage(): PanelPage {
    val s = state.settings
    val hiddenCount = state.hidden.count { pkg -> apps.any { it.packageName == pkg } }
    val custom = customArtCount()
    return page(getString(R.string.group_apps), listOf(
        PanelItem(getString(R.string.setting_favourites), value = resources.getQuantityString(R.plurals.setting_favourites_value, state.favourites.size, state.favourites.size)) {
            openFavouritesPicker(asRoot = false)
        },
        cycle(getString(R.string.order_favourites), AppOrder.entries, s.favOrder, this@appsPage::orderLabel, getString(R.string.order_meta), default = HomeSettings().favOrder) { v -> updateSettings { it.copy(favOrder = v) } },
        cycle(getString(R.string.order_all_apps), AppOrder.entries, s.appsOrder, this@appsPage::orderLabel, default = HomeSettings().appsOrder) { v -> updateSettings { it.copy(appsOrder = v) } },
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
        kidsItem(),
        AppUpdates.updates(this).size.let { n ->
            PanelItem(getString(R.string.appupdates_title), meta = getString(R.string.appupdates_meta), kind = ItemKind.NAV,
                value = if (n == 0) getString(R.string.appupdates_count_none) else resources.getQuantityString(R.plurals.appupdates_count, n, n)) {
                openAppUpdates()
            }
        },
        PanelItem(getString(R.string.setting_artwork), value = artworkLabel(), kind = ItemKind.NAV) { panel.push { artworkPage() } },
        PanelItem(
            getString(R.string.setting_custom_art),
            value = if (custom == 0) getString(R.string.setting_hidden_value_none) else resources.getQuantityString(R.plurals.setting_favourites_value, custom, custom),
        ) { panel.push { customArtPage() } },
    ))
}

/** 12 or 24 hours, for every time Core writes. */
internal fun LauncherActivity.hourFormatItem() = cycle(getString(R.string.setting_hours), HourFormat.entries, state.settings.hourFormat, { getString(when (it) {
    HourFormat.AUTO -> R.string.hours_auto
    HourFormat.H12 -> R.string.hours_12
    HourFormat.H24 -> R.string.hours_24
}) }, default = HomeSettings().hourFormat) { v ->
    updateSettings { it.copy(hourFormat = v) }
    refreshWidgets()
}

/** Where the weather is for and its unit: on the Top bar page, and on the clock widget that shows it. */
internal fun LauncherActivity.weatherItems(): List<PanelItem> {
    val s = state.settings
    return listOf(
        PanelItem(
            getString(R.string.setting_weather_location),
            value = s.weatherLocation.ifBlank { getString(R.string.weather_location_auto) },
            meta = WeatherStore.spotLabel(this)?.let { getString(R.string.weather_location_for, it) }
                ?: when {
                    s.weatherLocation.isNotBlank() -> getString(R.string.weather_location_looking)
                    else -> WeatherStore.zoneCity()?.let { getString(R.string.weather_location_auto_meta, it) } ?: getString(R.string.weather_location_no_city)
                },
        ) { askWeatherLocation() },
        // Not under More: it was here before, and people look for it next to the weather.
        cycle(getString(R.string.setting_temp_unit), TempUnit.entries, s.tempUnit, ::tempUnitLabel, default = HomeSettings().tempUnit) { v -> updateSettings { it.copy(tempUnit = v) } },
    )
}

internal fun LauncherActivity.topBarPage(): PanelPage {
    val s = state.settings
    val items = buildList {
        add(PanelItem(getString(R.string.top_bar_move), meta = getString(R.string.top_bar_move_meta), value = topBarPlaceLabel(s.topBarPlace)) { startBarPlacing() })
        add(toggle(getString(R.string.setting_bar_fade), s.topBarFade, getString(R.string.setting_bar_fade_meta), default = HomeSettings().topBarFade) { v ->
            updateSettings { it.copy(topBarFade = v) }
            barSeen()
        })
        add(toggle(getString(R.string.setting_search), s.showSearch, getString(R.string.search_meta), default = HomeSettings().showSearch) { v -> updateSettings { it.copy(showSearch = v) } })
        add(toggle(getString(R.string.setting_clock), s.showClock, default = HomeSettings().showClock) { v -> updateSettings { it.copy(showClock = v) } })
        if (s.showClock) add(cycle(getString(R.string.setting_clock_style), ClockStyle.entries, s.clockStyle, this@topBarPage::clockStyleLabel, default = HomeSettings().clockStyle) { v -> updateSettings { it.copy(clockStyle = v) } })
        add(hourFormatItem())
        add(toggle(getString(R.string.setting_weather), s.weather, getString(R.string.setting_weather_meta), default = HomeSettings().weather) { v ->
            updateSettings { it.copy(weather = v) }
            refreshWidgets()
        })
        if (s.weather) {
            addAll(weatherItems())
        }
        add(toggle(
            getString(R.string.setting_now_playing), s.nowPlaying,
            getString(if (NowPlayingReader.allowed(this@topBarPage)) R.string.setting_now_playing_meta else R.string.setting_now_playing_access),
        default = HomeSettings().nowPlaying) { v ->
            updateSettings { it.copy(nowPlaying = v) }
            refreshWidgets()
        })
        add(moreItem(R.string.more_top_meta) { topBarMore() })
    }
    return page(getString(R.string.group_top), items)
}

private fun LauncherActivity.topBarMore(): List<PanelItem> {
    val s = state.settings
    return buildList {
        add(cycle(getString(R.string.setting_brand), BrandMark.entries, s.brandMark, this@topBarMore::brandMarkLabel, getString(R.string.setting_brand_meta), default = HomeSettings().brandMark) { v -> updateSettings { it.copy(brandMark = v) } })
        add(toggle(getString(R.string.setting_glance), s.glance, getString(if (widgetsOnHome(s)) R.string.setting_glance_widgets else R.string.setting_glance_meta), default = HomeSettings().glance) { v -> updateSettings { it.copy(glance = v) }; updateGlance() })
        if (s.weather) {
            add(cycle(getString(R.string.setting_weather_place), WeatherPlace.entries, s.weatherPlace, this@topBarMore::weatherPlaceLabel, default = HomeSettings().weatherPlace) { v -> updateSettings { it.copy(weatherPlace = v) } })
        }
        add(toggle(getString(R.string.setting_status_network), s.statusNetwork, getString(R.string.setting_status_network_meta), default = HomeSettings().statusNetwork) { v ->
            updateSettings { it.copy(statusNetwork = v) }
        })
        add(toggle(getString(R.string.setting_status_bluetooth), s.statusBluetooth, getString(R.string.setting_status_bluetooth_meta), default = HomeSettings().statusBluetooth) { v ->
            updateSettings { it.copy(statusBluetooth = v) }
        })
    }
}

internal fun LauncherActivity.perfLabel(mode: PerfMode): String = when (mode) {
    PerfMode.AUTO -> getString(R.string.perf_auto, tierLabel(Performance.autoTier(this)))
    PerfMode.SMOOTH -> tierLabel(PerfTier.SMOOTH)
    PerfMode.BALANCED -> tierLabel(PerfTier.BALANCED)
    PerfMode.LIGHT -> tierLabel(PerfTier.LIGHT)
}

internal fun LauncherActivity.tierLabel(tier: PerfTier): String = getString(when (tier) {
    PerfTier.SMOOTH -> R.string.perf_smooth
    PerfTier.BALANCED -> R.string.perf_balanced
    PerfTier.LIGHT -> R.string.perf_light
})

/** How many of the things that make Core the TV's Home are not working. */
internal fun LauncherActivity.statusProblems(): Int {
    val keys = Bridge.keys(this)
    val home = opensOnHome(keys)
    return listOf(!home, keys == Bridge.Keys.STOPPED || keys == Bridge.Keys.STALLED || keys == Bridge.Keys.RESTRICTED).count { it } + TvStatus.otherKeyListeners(this).size
}

/** Home opens Core, by itself or through Core Keys, and Core Keys has not stopped doing it ([HomeEscape]). */
internal fun LauncherActivity.opensOnHome(keys: Bridge.Keys = Bridge.keys(this)): Boolean = !HomeEscape.told(this) &&
    (isHomeApp() || keys == Bridge.Keys.ON && state.settings.homeButton && OnlyHome.otherHome(this, packageName) == null)

/** Why Core last closed by itself ([LastClosed]); opens the details. */
internal fun LauncherActivity.lastClosedItem(): PanelItem {
    val last = LastClosed.read(this) ?: return PanelItem(getString(R.string.closed_title), meta = getString(R.string.closed_never)) {}
    return PanelItem(getString(R.string.closed_title), value = ago(last.at), meta = closedWhy(last), kind = ItemKind.NAV) { panel.push { lastClosedPage() } }
}

private fun LauncherActivity.closedWhy(r: LastClosed.Record): String = getString(when (r.why) {
    LastClosed.Why.ERROR -> R.string.closed_error
    LastClosed.Why.FROZE -> R.string.closed_froze
    LastClosed.Why.MEMORY -> R.string.closed_memory
    LastClosed.Why.OTHER -> R.string.closed_other
})

internal fun LauncherActivity.lastClosedPage(): PanelPage {
    val last = LastClosed.read(this)
    return page(getString(R.string.closed_title), listOfNotNull(last?.let { r ->
        PanelItem(getString(R.string.closed_copy), meta = getString(R.string.closed_copy_meta)) {
            val clip = getSystemService(android.content.ClipboardManager::class.java)
            val done = try {
                clip?.setPrimaryClip(android.content.ClipData.newPlainText("Core", LastClosed.report(applicationContext, r)))
                clip != null
            } catch (_: RuntimeException) { false }
            toast(getString(if (done) R.string.closed_copied else R.string.qs_unavailable))
        }
    }), body = last?.let { r -> listOf("${ago(r.at)}. ${closedWhy(r)}", LastClosed.short(r.error)).filter { it.isNotBlank() }.joinToString("\n") }
        ?: getString(R.string.closed_never))
}

internal fun LauncherActivity.openAccessibilitySettings() =
    try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }

/**
 * Makes Home's window send Core Keys an event (a pane title that comes and goes), so
 * [HomeHold] can tell a Core Keys that hears from one Android keeps bound but deaf.
 */
internal fun LauncherActivity.pokeKeys() = runOnUiThread {
    val v = window?.decorView ?: return@runOnUiThread
    v.accessibilityPaneTitle = getString(R.string.status_hold)
    v.postDelayed({ v.accessibilityPaneTitle = null }, 300)
}

internal fun LauncherActivity.ago(ms: Long): String =
    android.text.format.DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS).toString()

/** What [HomeHold] last saw and fixed. */
internal fun LauncherActivity.holdItem(): PanelItem {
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
        HomeHold.checkAsync(this, "status", poke = this@holdItem::pokeKeys) { runOnUiThread { if (panel.isOpen) panel.refresh() } }
        toast(getString(R.string.hold_checking))
    }
}

/** Whether Core runs compiled for this TV ([Optimise]); hidden in the debug build, which Android never compiles. */
internal fun LauncherActivity.optimisedItem(): PanelItem? {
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
internal fun LauncherActivity.speedUpItem(): PanelItem {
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
internal fun LauncherActivity.statusPage(): PanelPage {
    val on = getString(R.string.setup_status_on)
    val off = getString(R.string.setup_status_off)
    val keys = Bridge.keys(this)
    val homeApp = isHomeApp()
    val escaped = HomeEscape.told(this)
    val redirect = keys == Bridge.Keys.ON && state.settings.homeButton && OnlyHome.otherHome(this, packageName) == null
    val items = buildList {
        add(PanelItem(getString(R.string.status_home), value = if (!escaped && (homeApp || redirect)) on else off, section = getString(R.string.status_section_home),
            meta = if (escaped) getString(R.string.status_home_escaped, HomeEscape.LIMIT) else getString(when {
                homeApp -> R.string.status_home_app
                redirect -> R.string.status_home_redirect
                keys == Bridge.Keys.ON -> R.string.status_home_switch_off
                else -> R.string.status_home_needs_keys
            })) {
            if (escaped) {
                HomeEscape.turnBackOn(this@statusPage)
                toast(getString(R.string.status_home_resumed))
                panel.refresh()
            } else if (!homeApp && keys == Bridge.Keys.ON) panel.push { remotePage() } else openHomeSettings()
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
                Bridge.Keys.STALLED, Bridge.Keys.STOPPED -> if (Bridge.canWriteSecure(this@statusPage) && Bridge.keepKeysOn(this@statusPage)) {
                    toast(getString(R.string.hold_fixing))
                    HomeHold.checkAsync(this@statusPage, "status", poke = this@statusPage::pokeKeys) { runOnUiThread { if (panel.isOpen) panel.refresh() } }
                } else openAccessibilitySettings()
                Bridge.Keys.RESTRICTED -> try {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + Bridge.addonPackage(this@statusPage))))
                } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }
                else -> openAccessibilitySettings()
            }
        })
        if (keys != Bridge.Keys.MISSING) {
            add(PanelItem(getString(R.string.keep_keys_on), value = if (Bridge.canWriteSecure(this@statusPage) && Bridge.keepKeysOn(this@statusPage)) on else off,
                meta = if (Bridge.canWriteSecure(this@statusPage)) getString(R.string.keep_keys_on_meta) else getString(R.string.keep_keys_grant_meta, packageName)) {
                panel.push { remotePage() }
            })
        }
        if (keys != Bridge.Keys.MISSING) add(holdItem())
        if (keys == Bridge.Keys.ON) {
            val taken = KeyRemap.taken(KeyRemap.all(this@statusPage), state.settings.homeButton)
            add(PanelItem(getString(R.string.status_keys_taken), value = taken.size.toString(),
                meta = getString(R.string.status_keys_taken_meta, taken.joinToString(", "))) { panel.push { remotePage() } })
        }
        add(lastClosedItem())
        optimisedItem()?.let { add(it) }
        add(speedUpItem())
        if (keys != Bridge.Keys.MISSING) {
            val told = RepairNotice.allowed(this@statusPage)
            add(PanelItem(getString(R.string.repair_setting), value = if (told) on else off, meta = getString(R.string.repair_setting_meta)) {
                if (told) toast(getString(R.string.repair_setting_on))
                else try { requestPermissions(arrayOf(RepairNotice.PERMISSION), REQUEST_NOTIFY) } catch (_: Exception) { }
            })
        }
        TvStatus.otherKeyListeners(this@statusPage).forEachIndexed { i, other ->
            add(PanelItem(getString(R.string.status_other_keys, other.label), meta = getString(R.string.status_other_keys_meta),
                section = getString(R.string.status_section_remote).takeIf { i == 0 }) { openAccessibilitySettings() })
        }
        val media = Bridge.mediaOn(this@statusPage)
        add(PanelItem(getString(R.string.setup_media), value = if (media) on else off, meta = getString(R.string.setup_media_meta),
            section = getString(R.string.status_section_extras)) {
            if (!Bridge.addonInstalled(this@statusPage)) startAddon()
            else try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }
        })
        val watch = WatchNext.granted(this@statusPage)
        add(PanelItem(getString(R.string.setup_watch), value = if (watch) on else off, meta = getString(R.string.setup_watch_meta)) {
            if (!watch) try { requestPermissions(arrayOf(WatchNext.PERMISSION), REQUEST_LISTINGS) } catch (_: Exception) { }
        })
        if (Updates.available(this@statusPage)) {
            val can = Updates.canInstall(this@statusPage)
            add(PanelItem(getString(R.string.setup_updates), value = if (can) on else off, meta = getString(R.string.setup_updates_meta)) {
                Updates.openInstallPermission(this@statusPage)
            })
        }
    }
    return page(getString(R.string.status_title), items + PanelItem(getString(R.string.adb_title), meta = getString(R.string.adb_meta),
        kind = ItemKind.NAV, section = getString(R.string.adb_section)) { panel.push { adbPage() } }, body = getString(R.string.status_body))
}

internal fun LauncherActivity.systemPage(): PanelPage = page(getString(R.string.group_system), listOf(
    statusProblems().let { n ->
        PanelItem(getString(R.string.status_title), kind = ItemKind.NAV, meta = getString(R.string.status_meta),
            value = if (n == 0) getString(R.string.status_all_set) else resources.getQuantityString(R.plurals.status_to_fix, n, n)) { panel.push { statusPage() } }
    },
) + updateItems() + listOf(
    CoreApps.APPS.count { CoreApps.installed(this, it) != null }.let { have ->
        PanelItem(getString(R.string.coreapps_title), kind = ItemKind.NAV, meta = getString(R.string.coreapps_meta),
            value = getString(R.string.coreapps_count, have, CoreApps.APPS.count { CoreApps.installed(this, it) != null || CoreApps.runsHere(it) })) { panel.push { coreAppsPage() } }
    },
) + languageItems() + listOf(
    PanelItem(getString(R.string.restart_core), meta = getString(R.string.restart_core_meta)) { Restart.now(this) },
    PanelItem(getString(R.string.setup_again), meta = getString(R.string.setup_again_meta), section = getString(R.string.section_setup)) {
        panel.close(); openSetup()
    },
    PanelItem(getString(R.string.setting_backup), meta = getString(R.string.setting_backup_meta)) {
        val where = LauncherBackup.saveToDownloads(applicationContext)
        toast(if (where != null) getString(R.string.toast_backup_saved, where) else getString(R.string.toast_backup_failed))
    },
    PanelItem(getString(R.string.setting_restore), meta = getString(R.string.setting_restore_meta)) { restoreBackup() },
    moreItem(R.string.more_system_meta) { systemMore() },
), body = getString(R.string.customise_footer))

private fun LauncherActivity.systemMore(): List<PanelItem> = listOf(
    PanelItem(getString(R.string.tidy_title), value = if (IdleTidy.on(this)) tidyWaitLabel(IdleTidy.waitMinutes(this)) else getString(R.string.value_off),
        meta = getString(R.string.tidy_meta), kind = ItemKind.NAV, icon = R.drawable.set_advanced) { panel.push { tidyPage() } },
    PanelItem(getString(R.string.setup_tour_open), meta = getString(R.string.setup_tour_open_meta)) {
        panel.close(); openSetup(start = SETUP_TOUR)
    },
    PanelItem(getString(R.string.setting_set_home), meta = getString(R.string.setting_set_home_meta)) {
        panel.close(); openHomeSettings()
    },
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
)

/**
 * Customise › Advanced: the settings most people never need, kept off the everyday pages.
 * Tune this box, the performance tier, the adb commands and pairing, and the stats card.
 */
internal fun LauncherActivity.advancedPage(): PanelPage {
    val qs = getSharedPreferences(QuickSettings.PREFS, Context.MODE_PRIVATE)
    val keys = Bridge.keysOn(this)
    return page(getString(R.string.group_advanced), listOf(
        PanelItem(getString(R.string.tune_title), value = if (ProjectorMode.on(this)) getString(R.string.projector_mode) else null,
            meta = getString(R.string.tune_meta), kind = ItemKind.NAV) { panel.push { tunePage() } },
        cycle(
            getString(R.string.setting_perf), PerfMode.entries, Performance.mode(this), this@advancedPage::perfLabel,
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
internal fun LauncherActivity.updateItems(): List<PanelItem> {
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
                ?: Updates.outOfReach?.takeIf { st is Updates.Status.UpToDate }?.let { (version, sdk) ->
                    getString(R.string.update_out_of_reach, version, UpdateRules.androidName(sdk), UpdateRules.androidName(android.os.Build.VERSION.SDK_INT))
                }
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
    if (UpdateRules.isTest(installed)) items += toggle(getString(R.string.update_tests), Updates.testBuilds(this), getString(R.string.update_tests_meta)) { on ->
        Updates.setTestBuilds(applicationContext, on)
        panel.refresh()
    }
    return items
}

/**
 * Opens App updates, and asks for the releases the first time. Asked here, once, and not as the page is
 * drawn: every answer draws it again, so one with nothing in it (none of the apps here, or no network)
 * asked again at once, for as long as the page was open.
 */
internal fun LauncherActivity.openAppUpdates() {
    // Settings search reads this page too: only a page someone opens asks the network.
    if (!panel.crawling) {
        sideloaded = null
        if (AppUpdates.releases.isEmpty() && !AppUpdates.checking && AppUpdates.lastChecked(this) == 0L) AppUpdates.check(this)
    }
    panel.push { appUpdatesPage() }
}

/** Apps › App updates: catalog apps with their version and an Update, then the rest installed from a file. */
internal fun LauncherActivity.appUpdatesPage(): PanelPage {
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
                t.otherKey -> PanelItem(t.source.name, meta = getString(R.string.appupdates_other_key), value = t.versionName, art = art) {}
                release != null -> PanelItem(t.source.name, meta = meta, art = art,
                    value = busy ?: getString(R.string.coreapps_update, t.versionName, release.tag)) { startAppUpdates(listOf(pkg)) }
                AppUpdates.releases[pkg] == null -> PanelItem(t.source.name, meta = meta, art = art, value = busy ?: getString(R.string.appupdates_unknown, t.versionName)) {}
                else -> PanelItem(t.source.name, meta = meta, art = art, value = busy ?: getString(R.string.appupdates_current, t.versionName)) {}
            })
        }
        val last = AppUpdates.lastChecked(this@appUpdatesPage)
        val checkedMeta = listOfNotNull(
            if (last == 0L) getString(R.string.appupdates_never)
            else getString(R.string.appupdates_checked, android.text.format.DateUtils.getRelativeTimeSpanString(last, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS)),
            AppUpdates.lastError?.let { getString(R.string.appupdates_failed_check, it) },
        ).joinToString("\n")
        // Only apps installed from a file are checked: with every tracked app kept current by
        // the Play Store, Check now would have nothing to ask GitHub and seem to do nothing.
        if (tracked.any { !it.byPlay }) add(PanelItem(getString(if (AppUpdates.checking) R.string.appupdates_checking else R.string.appupdates_check), meta = checkedMeta) {
            AppUpdates.check(this@appUpdatesPage)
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
        // A page with no rows says it in their place, once.
        body = if (items.isEmpty()) null else getString(if (tracked.isEmpty()) R.string.appupdates_none else R.string.appupdates_body),
        items = items,
        empty = getString(R.string.appupdates_none),
    )
}

internal fun LauncherActivity.startAppUpdates(pkgs: List<String>) {
    if (!Updates.canInstall(this)) {
        toast(getString(R.string.update_permission))
        Updates.openInstallPermission(this)
        return
    }
    if (pkgs.size == 1 && Updates.askAgain(this, pkgs.first())) return
    AppUpdates.install(this, pkgs)
    panel.refresh()
}

/** System › Core Builds apps: each app's version, and Install, Update or Open. */
internal fun LauncherActivity.coreAppsPage(): PanelPage {
    if (!CoreApps.checked && !panel.crawling) CoreApps.check(this)
    val missing = CoreApps.missing(this)
    val items = buildList {
        if (missing.isNotEmpty()) {
            add(PanelItem(getString(R.string.coreapps_install_all, missing.size), meta = missing.joinToString(" · ") { it.name }) { startCoreApps(missing) })
        }
        for (app in CoreApps.APPS) {
            val have = CoreApps.installed(this@coreAppsPage, app)
            val update = CoreApps.update(this@coreAppsPage, app)
            val busy = when (val st = CoreApps.state(app)) {
                is CoreApps.State.Downloading -> getString(R.string.update_downloading, st.percent)
                CoreApps.State.Confirming -> getString(R.string.update_installing)
                else -> null
            }
            val failed = (CoreApps.state(app) as? CoreApps.State.Failed)?.reason
            val meta = listOfNotNull(getString(app.blurb), failed?.let { getString(R.string.coreapps_failed, it) }).joinToString("\n")
            val needs = getString(R.string.coreapps_needs, UpdateRules.androidName(CoreApps.needs(app)))
            add(when {
                have == null && !CoreApps.runsHere(app) -> PanelItem(app.name, meta = meta, value = needs) {
                    toast(getString(R.string.coreapps_too_new, app.name, needs, UpdateRules.androidName(android.os.Build.VERSION.SDK_INT)))
                }
                have == null -> PanelItem(app.name, meta = meta, value = busy ?: getString(R.string.coreapps_install)) { startCoreApps(listOf(app)) }
                update != null -> PanelItem(app.name, meta = meta,
                    value = busy ?: getString(R.string.coreapps_update, have.second, update.versionName)) { startCoreApps(listOf(app)) }
                else -> PanelItem(app.name, meta = meta, value = busy ?: have.second) {
                    CoreApps.launchIntent(this@coreAppsPage, app)?.let { panel.close(); startActivity(it) }
                        ?: toast(getString(R.string.coreapps_no_screen, app.name))
                }
            })
        }
    }
    return page(getString(R.string.coreapps_title), items, body = getString(R.string.coreapps_body))
}

internal fun LauncherActivity.startCoreApps(apps: List<CoreApps.App>) {
    if (!Updates.canInstall(this)) {
        toast(getString(R.string.update_permission))
        Updates.openInstallPermission(this)
        return
    }
    if (apps.size == 1 && Updates.askAgain(this, apps.first().installPackage)) return
    if (apps.size == 1) CoreApps.install(this, apps.first()) else CoreApps.installAll(this)
    panel.refresh()
}

/** The Core Keys add-on: installed and current, to install, or to update. */
internal fun LauncherActivity.addonItem(): PanelItem {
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
internal fun LauncherActivity.startAddon() {
    if (!Updates.available(this)) { toast(getString(R.string.addon_by_hand)); return }
    if (!Updates.canInstall(this)) {
        toast(getString(R.string.update_permission))
        Updates.openInstallPermission(this)
        return
    }
    Updates.installAddon(this) { ok -> if (!ok) toast(getString(R.string.addon_unavailable)) }
}

/** A new version on Home: what's new, what's fixed, Update now or Later. Not over setup or Quick settings. */
internal fun LauncherActivity.promptUpdate(offer: Updates.Offer) {
    glanceOffer = offer
    if (isFinishing || setup.isOpen || quick.isOpen || updatePrompt.isOpen) return
    // Android's own dialogs (TV listings, the installer) hold the window: wait until Core has it back.
    if (!hasWindowFocus()) { pendingPrompt = offer; return }
    pendingPrompt = null
    if (!Updates.promptDue(applicationContext, offer)) return
    Updates.markPrompted(applicationContext, offer)
    if (panel.isOpen) panel.close()
    updatePrompt.show(
        eyebrow = getString(if (UpdateRules.isTest(offer.versionName)) R.string.update_prompt_eyebrow_test else R.string.update_prompt_eyebrow),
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
internal fun LauncherActivity.showUpdatedNotes() {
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

internal fun LauncherActivity.startUpdate(offer: Updates.Offer) {
    if (!Updates.canInstall(this)) {
        toast(getString(R.string.update_permission))
        Updates.openInstallPermission(this)
        return
    }
    Updates.install(this, offer)
}
