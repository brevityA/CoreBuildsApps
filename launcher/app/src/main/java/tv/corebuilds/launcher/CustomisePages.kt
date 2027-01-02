package tv.corebuilds.launcher

import android.graphics.Bitmap
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import tv.corebuilds.launcher.LauncherActivity.Companion.PREVIEW_MARGIN_DP
import tv.corebuilds.launcher.LauncherActivity.Companion.PREVIEW_TAG
import tv.corebuilds.launcher.LauncherActivity.Companion.UNDO_FILES

// Customise: its front page, the page for each area, Undo, and Edit what you are looking at.
// Part of [LauncherActivity], which holds the state these pages show and change.

// ---------------------------------------------------------------- customise: one page per area

/** Left and Right step through [values]; OK steps forward and wraps. */
internal fun <T> LauncherActivity.cycle(title: String, values: List<T>, current: T, label: (T) -> String, meta: String? = null, default: T? = null, set: (T) -> Unit): PanelItem {
    val i = values.indexOf(current).coerceAtLeast(0)
    return PanelItem(
        title,
        meta = meta,
        // Changed from Core's default: a dot by the name, and holding OK puts the default back.
        changed = default != null && current != default,
        reset = default?.takeIf { it != current && it in values }?.let { d -> { set(d) } },
        value = label(current),
        kind = ItemKind.CYCLE,
        level = i.toFloat(),
        steps = values.size,
        onDirection = { d ->
            val step = when (d) { View.FOCUS_LEFT -> -1; View.FOCUS_RIGHT -> 1; else -> 0 }
            if (step == 0) false else {
                val n = (i + step).coerceIn(0, values.lastIndex)
                if (n != i) set(values[n])
                true
            }
        },
    ) { set(values[(i + 1) % values.size]) }
}

internal fun LauncherActivity.toggle(title: String, value: Boolean, meta: String? = null, default: Boolean? = null, set: (Boolean) -> Unit) =
    PanelItem(title, meta = meta, kind = ItemKind.TOGGLE, on = value,
        changed = default != null && value != default, reset = default?.takeIf { it != value }?.let { d -> { set(d) } }) { set(!value) }

internal fun LauncherActivity.page(title: String, items: List<PanelItem>, body: String? = null): PanelPage {
    // The area pages say in a line what they are for, and the ones with a group of settings can put it back.
    val (group, about) = when (title) {
        getString(R.string.group_look) -> SettingsGroup.LOOK to R.string.page_body_look
        getString(R.string.group_background) -> SettingsGroup.BACKGROUND to R.string.page_body_background
        getString(R.string.group_layout) -> null to R.string.page_body_layout
        getString(R.string.group_top) -> SettingsGroup.TOP_BAR to R.string.page_body_top
        getString(R.string.group_apps) -> null to R.string.page_body_apps
        else -> null to null
    }
    val reset = group?.takeIf { it.changed(state.settings) }?.let { g ->
        PanelItem(getString(R.string.page_reset), meta = getString(R.string.page_reset_meta, title)) {
            updateSettings { g.reset(it) }
            toast(getString(R.string.page_reset_done, title))
        }
    }
    return PanelPage(eyebrow = getString(R.string.customise_eyebrow), title = title, body = body ?: about?.let(::getString),
        items = items + listOfNotNull(reset, undoItem()))
}

/**
 * The last row of a page that starts with its everyday settings: a page with the rest, [items]. [meta] names
 * them, and the dot says one of them is changed, so nothing set there is out of sight.
 */
internal fun LauncherActivity.moreItem(meta: Int, items: () -> List<PanelItem>): PanelItem =
    PanelItem(getString(R.string.more_title), meta = getString(meta), kind = ItemKind.NAV, icon = R.drawable.set_advanced, more = true,
        changed = !panel.crawling && items().any { it.changed }) { panel.push { morePage(items) } }

private fun LauncherActivity.morePage(items: () -> List<PanelItem>): PanelPage = page(getString(R.string.more_title), items())

/** Every area with what it is set to now, so the first page already tells the story. */
internal fun LauncherActivity.customisePage(): PanelPage {
    val s = state.settings
    val mapped = KeyRemap.keys(this).size
    // Not walked by the settings crawl (it is not a page), and leaves Customise for the search sheet.
    val search = PanelItem(getString(R.string.customise_search), meta = getString(R.string.customise_search_meta), icon = R.drawable.set_search) { openCoreSearch() }
    val yours = PanelItem(getString(R.string.yours_title), meta = getString(R.string.yours_meta), icon = R.drawable.set_theme) { if (!panel.crawling) openMakeItYours() }
    val look = lookItem().copy(section = getString(R.string.section_appearance))
    val background = backgroundItem()
    val apps = PanelItem(getString(R.string.group_apps), value = resources.getQuantityString(R.plurals.setting_favourites_value, state.favourites.size, state.favourites.size), meta = getString(R.string.group_apps_meta), kind = ItemKind.NAV, icon = R.drawable.set_apps, section = getString(R.string.section_content)) { panel.push { appsPage() } }
    val inputs = PanelItem(getString(R.string.group_inputs), value = autoSwitchLabel(AutoInput.read(this).mode), meta = getString(R.string.group_inputs_meta),
        kind = ItemKind.NAV, icon = R.drawable.set_input, section = getString(R.string.section_controls)) { panel.push { inputsPage() } }
    val remote = PanelItem(getString(R.string.group_remote), value = if (mapped == 0) getString(R.string.setting_hidden_value_none) else resources.getQuantityString(R.plurals.remote_mapped, mapped, mapped), meta = getString(R.string.group_remote_meta), kind = ItemKind.NAV, icon = R.drawable.set_remote) { panel.push { remotePage() } }
    val phone = PanelItem(getString(R.string.phone_title), value = getString(if (PhoneLink.on) R.string.setup_status_on else R.string.setup_status_off),
        meta = getString(R.string.phone_menu_meta), kind = ItemKind.NAV, icon = R.drawable.phone_link) { panel.push { phonePage() } }
    val system = PanelItem(getString(R.string.group_system), meta = getString(R.string.group_system_meta), kind = ItemKind.NAV, icon = R.drawable.set_info, section = getString(R.string.section_about)) { panel.push { systemPage() } }
    val simple = PanelItem(getString(R.string.simple_title), value = getString(if (s.simple) R.string.setup_status_on else R.string.setup_status_off),
        meta = getString(if (s.simple) R.string.simple_meta_on else R.string.simple_meta_off)) {
        updateSettings { if (it.simple) Simple.leave(it) else Simple.apply(it) }
        showAllCustomise = false
        panel.refresh()
    }
    val items = if (s.simple && !showAllCustomise && !panel.crawling) {
        Simple.ESSENTIALS.map { item ->
            when (item) {
                Simple.Item.SEARCH -> search
                Simple.Item.LOOK -> look
                Simple.Item.BACKGROUND -> background
                Simple.Item.APPS -> apps
                Simple.Item.INPUTS -> inputs
                Simple.Item.REMOTE -> remote
                Simple.Item.SYSTEM -> system
            }
        } + PanelItem(getString(R.string.simple_show_all), meta = getString(R.string.simple_show_all_meta)) {
            showAllCustomise = true
            panel.refresh()
        }
    } else {
        listOf(
            search, yours, look, background, layoutItem(), topBarItem(), apps,
            PanelItem(getString(R.string.live_title), value = liveStatusLabel(), meta = getString(R.string.live_menu_meta), kind = ItemKind.NAV, icon = R.drawable.set_input) { panel.push { livePage() } },
            PanelItem(getString(R.string.profiles_title), value = profilesValue(), meta = getString(R.string.profiles_meta), kind = ItemKind.NAV, icon = R.drawable.set_profiles) { panel.push { profilesPage() } },
            inputs, remote, phone, system,
            moreItem(R.string.more_customise_meta) { listOf(
                PanelItem(getString(R.string.scores_title), value = scoresStatusLabel(), meta = getString(R.string.scores_menu_meta), kind = ItemKind.NAV, icon = R.drawable.set_info) { panel.push { scoresPage() } },
                PanelItem(getString(R.string.group_startup), value = startupSummary(), meta = getString(R.string.group_startup_meta),
                    kind = ItemKind.NAV, icon = R.drawable.set_motion) { panel.push { startupPage() } },
                PanelItem(getString(R.string.qs_setting), value = qsSizeLabel(QsConfig.read(this).size), meta = getString(R.string.qs_setting_meta), kind = ItemKind.NAV, icon = R.drawable.set_tune) { panel.push { qsPage() } },
                PanelItem(getString(R.string.group_advanced), meta = getString(R.string.group_advanced_meta), kind = ItemKind.NAV, icon = R.drawable.set_advanced) { panel.push { advancedPage() } },
                simple,
            ) },
        )
    }
    return PanelPage(
        eyebrow = getString(R.string.customise_eyebrow),
        title = getString(R.string.customise_title),
        items = items + listOfNotNull(undoItem()),
    )
}

// The four areas you can see on Home, as Customise and This screen both list them.
internal fun LauncherActivity.lookItem() = state.settings.let { s ->
    PanelItem(getString(R.string.group_look), value = themeLabel(s.theme), meta = getString(R.string.group_look_meta), kind = ItemKind.NAV, icon = R.drawable.set_colour, changed = SettingsGroup.LOOK.changed(s)) { panel.push { lookPage() } }
}

internal fun LauncherActivity.backgroundItem() = state.settings.let { s ->
    PanelItem(getString(R.string.group_background), value = backgroundLabel(s.backdrop), meta = getString(R.string.group_background_meta), kind = ItemKind.NAV, icon = R.drawable.qs_picture, changed = SettingsGroup.BACKGROUND.changed(s)) { panel.push { backgroundGroupPage() } }
}

internal fun LauncherActivity.layoutItem() = state.settings.let { s ->
    val rowsOn = s.rowOrder.count { it != RowKind.WIDGETS && rowShown(it) }
    PanelItem(getString(R.string.group_layout), value = if (s.homeLayout == HomeLayout.ROWS) resources.getQuantityString(R.plurals.rows_count, rowsOn, rowsOn) else homeLayoutLabel(s.homeLayout), meta = getString(R.string.group_layout_meta), kind = ItemKind.NAV, icon = R.drawable.set_layout, changed = SettingsGroup.LAYOUT.changed(s)) { panel.push { rowsPage() } }
}

internal fun LauncherActivity.topBarItem() = state.settings.let { s ->
    PanelItem(getString(R.string.group_top), value = if (s.showClock) clockStyleLabel(s.clockStyle) else getString(R.string.value_off), meta = getString(R.string.group_top_meta), kind = ItemKind.NAV, icon = R.drawable.set_topbar, changed = SettingsGroup.TOP_BAR.changed(s)) { panel.push { topBarPage() } }
}

// ---------------------------------------------------------------- undo

/** Runs [action], and notes what it changed as one step Undo can take back, named [label]. */
internal fun LauncherActivity.recorded(label: String, action: () -> Unit) {
    if (undoing || panel.crawling || yoursBefore != null) { action(); return }
    val before = SettingsSnapshot.take(applicationContext, UNDO_FILES)
    val undos = undoCount
    recording++
    try { action() } finally { recording-- }
    if (recording > 0) return
    val name = relabel ?: label
    relabel = null
    if (undoCount != undos) return
    undo.record(before, SettingsSnapshot.take(applicationContext, UNDO_FILES), name)
}

/** Settings files were rewritten (Undo, a profile switch): drop what was read from them and redraw Home. */
internal fun LauncherActivity.settingsRewritten() {
    Folders.reset()
    AppTweaks.reset()
    KeyRemap.forget()
    val settings = LauncherPreferences.readSettings(applicationContext)
    state = state.copy(settings = settings)
    applySettings(settings)
    renderedKey = null
    if (panel.isOpen) panel.refresh()
    refreshApps()
    // Hidden rows, feed filters and Scores' leagues may all have changed.
    loadChannels()
    updateProfileButton()
}

/** The Undo row, while there is something to undo; never in the settings crawl (its name changes). */
internal fun LauncherActivity.undoItem(): PanelItem? {
    if (panel.crawling) return null
    val step = undo.peek() ?: return null
    val more = undo.size - 1
    return PanelItem(getString(R.string.undo_title, step.label),
        meta = if (more > 0) resources.getQuantityString(R.plurals.undo_meta_more, more, more) else getString(R.string.undo_meta),
        icon = R.drawable.set_undo) { undoLast() }
}

internal fun LauncherActivity.undoLast() {
    val step = undo.pop() ?: return
    undoCount++
    undoing = true
    try {
        SettingsSnapshot.write(applicationContext, step.before - LookGallery.UNDO_KEY)
        settingsRewritten()
    } finally { undoing = false }
    (step.before[LookGallery.UNDO_KEY]?.get("kept") as? String)?.let { lookPictureBack(it) }
    toast(getString(R.string.undo_done, step.label))
}

// ---------------------------------------------------------------- edit what you are looking at

/**
 * Menu on Home: what has focus opens its own settings, the same page Hold OK opens (an app's
 * page, a row's, a widget's, a folder's). The top bar's buttons open the top bar; anything
 * with no settings of its own opens This screen.
 */
internal fun LauncherActivity.editFocused(v: View?) {
    when {
        v == null || v === customiseButton -> openScreenPage(v)
        // Search's hold is voice search, and Quick settings' is its own page: Menu means the bar itself.
        v === profileButton -> { openCustomise(); panel.push { profilesPage() } }
        v === searchButton || v === statusIcons.networkButton || v === statusIcons.bluetoothButton -> { openCustomise(); panel.push { topBarPage() } }
        // An input in Control Room or Hive has no page of its own.
        v is SourceTile && v.source.app == null -> openScreenPage(v)
        v is HexCell && v.source != null && v.source.app == null -> openScreenPage(v)
        v.isLongClickable && v.performLongClick() -> Unit
        else -> openScreenPage(v)
    }
}

/** What Menu on [v] would open, named for This screen's first row; null when it has nothing of its own. */
internal fun LauncherActivity.focusName(v: View): String? = when {
    v === customiseButton || v === searchButton || v === quickButton || v === profileButton || v === bellButton -> null
    v === statusIcons.networkButton || v === statusIcons.bluetoothButton -> null
    v is AppCard -> v.app.label
    v is SourceTile -> v.source.app?.label
    v is HexCell -> v.source?.app?.label ?: v.widget?.label
    v is WidgetCard -> Widgets.name(this, v.widget)
    v is FolderCard -> v.folder.name
    v is FocusCard -> rowName(v.kind)
    v is SectionTabView -> channels.firstOrNull { it.id == v.sectionId }?.let(this@focusName::channelTitle)
    else -> null
}

/**
 * Hold Menu anywhere, or hold OK on the gear: This screen, the areas you can see on Home top
 * to bottom, after the card you were on. From the gear that is the card you left for it.
 */
internal fun LauncherActivity.openScreenPage(from: View?) {
    // Only the gear stands in for the card you left: on anything else, what has focus is what you are on.
    val target = if (from == null || from === customiseButton) cardFor(lastCard)?.takeIf { focusName(it) != null }
        else from.takeIf { focusName(it) != null }
    openPanel { screenPage(target) }
}

internal fun LauncherActivity.screenPage(target: View?): PanelPage {
    val name = target?.let(this@screenPage::focusName)
    return PanelPage(
        eyebrow = getString(R.string.customise_eyebrow),
        title = getString(R.string.screen_title),
        body = getString(R.string.screen_body),
        items = buildList {
            if (target != null && name != null) add(PanelItem(name, meta = getString(R.string.screen_focus_meta), kind = ItemKind.NAV,
                section = getString(R.string.screen_section_focus)) { if (!panel.crawling) editFocused(target) })
            // Top to bottom, as they sit on screen.
            val bottomBar = state.settings.topBarPlace.bottom
            val areas = if (bottomBar) listOf(layoutItem(), topBarItem()) else listOf(topBarItem(), layoutItem())
            (areas + backgroundItem() + lookItem()).forEachIndexed { i, item ->
                add(if (i == 0) item.copy(section = getString(R.string.screen_section_screen)) else item)
            }
            add(PanelItem(getString(R.string.screen_everything), meta = getString(R.string.screen_everything_meta), kind = ItemKind.NAV,
                icon = R.drawable.ic_customise) { panel.push { customisePage() } })
            undoItem()?.let(::add)
        },
    )
}

/** Saved looks: three slots, each Home's whole set-up, worn with one press. */
internal fun LauncherActivity.savedLooksPage(): PanelPage = page(getString(R.string.looks_title), (1..LauncherPreferences.LOOK_SLOTS).map { slot ->
    val at = LauncherPreferences.lookSavedAt(this, slot)
    PanelItem(getString(R.string.looks_slot, slot),
        value = if (at == 0L) getString(R.string.looks_empty) else android.text.format.DateFormat.getMediumDateFormat(this).format(java.util.Date(at)),
        meta = getString(if (at == 0L) R.string.looks_slot_empty_meta else R.string.looks_slot_meta),
        kind = ItemKind.NAV) { panel.push { lookSlotPage(slot) } }
}, body = getString(R.string.looks_body))

internal fun LauncherActivity.lookSlotPage(slot: Int): PanelPage {
    val saved = LauncherPreferences.look(this, slot)
    return page(getString(R.string.looks_slot, slot), buildList {
        if (saved != null) add(PanelItem(getString(R.string.looks_wear), meta = getString(R.string.looks_wear_meta)) { wearLook(saved) })
        add(PanelItem(getString(if (saved == null) R.string.looks_save else R.string.looks_replace), meta = getString(R.string.looks_save_meta)) {
            LauncherPreferences.saveLook(applicationContext, slot, state.settings)
            toast(getString(R.string.looks_saved, slot))
            panel.back()
        })
        if (saved != null) add(PanelItem(getString(R.string.looks_clear)) {
            LauncherPreferences.clearLook(applicationContext, slot)
            panel.back()
        })
    })
}

/** Wears a saved look; what belongs to this TV rather than the look (hidden rows, weather place, Radio app, what the widgets show of it, Home button) stays. */
internal fun LauncherActivity.wearLook(look: HomeSettings) = updateSettings { now ->
    look.copy(
        hiddenChannels = now.hiddenChannels,
        hiddenWatchApps = now.hiddenWatchApps,
        weatherLocation = now.weatherLocation,
        radioApp = now.radioApp,
        countdown = now.countdown,
        widgetPhotos = now.widgetPhotos,
        widgetApps = now.widgetApps,
        countdowns = now.countdowns,
        photoSets = now.photoSets,
        appSets = now.appSets,
        homeButton = now.homeButton,
    )
}

/** Theme, focus colour and how cards look. */
internal fun LauncherActivity.lookPage(): PanelPage {
    val s = state.settings
    return page(getString(R.string.group_look), listOf(
        PanelItem(getString(R.string.gallery_title), meta = getString(R.string.gallery_meta), kind = ItemKind.NAV, icon = R.drawable.qs_picture) { panel.push { galleryPage() } },
        PanelItem(getString(R.string.setting_theme), value = themeLabel(s.theme), meta = getString(R.string.setting_theme_meta), kind = ItemKind.NAV, icon = R.drawable.set_theme) { panel.push { themePage() } },
        PanelItem(getString(R.string.group_colours), value = if (s.accent == AccentMode.CORE) colourThemeLabel(s.style.colourTheme) else accentLabel(s.accent), meta = getString(R.string.group_colours_meta), kind = ItemKind.NAV, icon = R.drawable.set_colour) { panel.push { coloursPage() } },
        PanelItem(getString(R.string.group_text), value = fontLabel(s.style.headlineFont), meta = getString(R.string.group_text_meta), kind = ItemKind.NAV, icon = R.drawable.set_text) { panel.push { textPage() } },
        cycle(getString(R.string.card_shape), CardShape.entries, s.style.cardShape, this@lookPage::shapeLabel, getString(R.string.card_shape_meta), default = StyleSettings().cardShape) { v -> updateStyle { it.copy(cardShape = v) } },
        PanelItem(getString(R.string.setting_card_size), value = globalSizeLabel(), kind = ItemKind.NAV, icon = R.drawable.set_cards) { panel.push { cardSizePage() } },
        toggle(getString(R.string.rows_card_names), s.showNames, default = HomeSettings().showNames) { v -> updateSettings { it.copy(showNames = v) } },
        cycle(getString(R.string.setting_motion), MotionLevel.entries, s.style.motion, this@lookPage::motionLabel, getString(R.string.setting_motion_meta), default = StyleSettings().motion) { v -> updateStyle { it.copy(motion = v) } },
        cycle(getString(R.string.setting_launch), LaunchStyle.entries, s.style.launch, this@lookPage::launchLabel, getString(R.string.setting_launch_meta), default = StyleSettings().launch) { v -> updateStyle { it.copy(launch = v) } },
        moreItem(R.string.more_look_meta) { lookMore() },
    ))
}

private fun LauncherActivity.lookMore(): List<PanelItem> {
    val s = state.settings
    return listOf(
        PanelItem(getString(R.string.looks_title), meta = getString(R.string.looks_meta), kind = ItemKind.NAV, icon = R.drawable.set_theme,
            value = (1..LauncherPreferences.LOOK_SLOTS).count { LauncherPreferences.lookSavedAt(this, it) != 0L }.let { n -> if (n == 0) getString(R.string.looks_empty) else resources.getQuantityString(R.plurals.looks_count, n, n) }) { panel.push { savedLooksPage() } },
        PanelItem(getString(R.string.icon_fx_title), value = effectLabel(s.style.iconEffect), meta = getString(R.string.icon_fx_meta), kind = ItemKind.NAV, icon = R.drawable.set_cards) { panel.push { iconEffectsPage() } },
        cycle(getString(R.string.cards_plate), IconPlate.entries, s.iconPlate, this@lookMore::plateLabel, getString(R.string.cards_plate_meta), default = HomeSettings().iconPlate) { v -> updateSettings { it.copy(iconPlate = v) } },
        slider(getString(R.string.cards_opacity), s.cardOpacity, OPACITY_MIN, 100, 10, getString(R.string.cards_opacity_meta)) { v -> updateSettings { it.copy(cardOpacity = v) } },
        cycle(getString(R.string.diamonds), DiamondStyle.entries, s.style.diamonds, this@lookMore::diamondLabel, getString(R.string.diamonds_meta), default = StyleSettings().diamonds) { v ->
            updateStyle { it.copy(diamonds = v) }
            railDiamond?.setImageDrawable(Diamonds.drawable(this))
        },
        cycle(getString(R.string.setting_motion_feel), MotionFeel.entries, s.style.feel, this@lookMore::feelLabel, getString(R.string.setting_motion_feel_meta), default = StyleSettings().feel) { v ->
            updateStyle { it.copy(feel = v) }
            // Show it at once: the rows rise again in the new feel behind the panel.
            shelvesContent.post { riseRows(gentle = false, preview = true) }
        },
        toggle(getString(R.string.setting_boot_intro), s.bootIntro, getString(R.string.setting_boot_intro_meta), default = HomeSettings().bootIntro) { v -> updateSettings { it.copy(bootIntro = v) } },
    )
}

/** Transparent icons: the effect (each shown on Home as it gets focus), its colour and its strength. */
internal fun LauncherActivity.iconEffectsPage(): PanelPage {
    val s = state.settings.style
    return page(getString(R.string.icon_fx_title), listOf(
        PanelItem(getString(R.string.icon_fx_effect), value = effectLabel(s.iconEffect), meta = effectMeta(s.iconEffect), kind = ItemKind.NAV, icon = R.drawable.set_cards) { panel.push { iconEffectPage() } },
        cycle(getString(R.string.icon_fx_colour), EffectColour.entries, s.effectColour, { c -> getString(when (c) {
            EffectColour.AUTO -> R.string.icon_fx_colour_auto
            EffectColour.ACCENT -> R.string.icon_fx_colour_accent
            EffectColour.APP -> R.string.icon_fx_colour_app
            EffectColour.WHITE -> R.string.icon_fx_colour_white
        }) }, getString(R.string.icon_fx_colour_meta), default = StyleSettings().effectColour) { v -> updateStyle { it.copy(effectColour = v) } },
        cycle(getString(R.string.icon_fx_strength), EffectStrength.entries, s.effectStrength, { g -> getString(when (g) {
            EffectStrength.SUBTLE -> R.string.icon_fx_subtle
            EffectStrength.STANDARD -> R.string.icon_fx_standard
            EffectStrength.STRONG -> R.string.icon_fx_strong
        }) }, getString(R.string.icon_fx_strength_meta), default = StyleSettings().effectStrength) { v -> updateStyle { it.copy(effectStrength = v) } },
    ), body = getString(R.string.icon_fx_body))
}

internal fun LauncherActivity.iconEffectPage(): PanelPage = choicePage(
    getString(R.string.icon_fx_effect),
    IconEffect.entries.map { e ->
        PanelItem(effectLabel(e), meta = effectMeta(e), selected = (previewBase ?: state.settings).style.iconEffect == e,
            onFocus = { preview { it.copy(style = it.style.copy(iconEffect = e)) } }) {
            updateStyle { it.copy(iconEffect = e) }
        }
    },
)

internal fun LauncherActivity.effectLabel(e: IconEffect) = getString(when (e) {
    IconEffect.SOFT -> R.string.icon_fx_soft
    IconEffect.OUTLINE -> R.string.icon_fx_outline
    IconEffect.NEON -> R.string.icon_fx_neon
    IconEffect.LIFTED -> R.string.icon_fx_lifted
    IconEffect.ONE_COLOUR -> R.string.icon_fx_one_colour
    IconEffect.WAKE -> R.string.icon_fx_wake
    IconEffect.GLASS -> R.string.icon_fx_glass
    IconEffect.REFLECTION -> R.string.icon_fx_reflection
})

internal fun LauncherActivity.effectMeta(e: IconEffect) = getString(when (e) {
    IconEffect.SOFT -> R.string.icon_fx_soft_meta
    IconEffect.OUTLINE -> R.string.icon_fx_outline_meta
    IconEffect.NEON -> R.string.icon_fx_neon_meta
    IconEffect.LIFTED -> R.string.icon_fx_lifted_meta
    IconEffect.ONE_COLOUR -> R.string.icon_fx_one_colour_meta
    IconEffect.WAKE -> R.string.icon_fx_wake_meta
    IconEffect.GLASS -> R.string.icon_fx_glass_meta
    IconEffect.REFLECTION -> R.string.icon_fx_reflection_meta
})

internal fun LauncherActivity.launchLabel(l: LaunchStyle) = getString(when (l) {
    LaunchStyle.GROW -> R.string.launch_grow
    LaunchStyle.LIFT -> R.string.launch_lift
    LaunchStyle.HEXAGON -> R.string.launch_hexagon
    LaunchStyle.CARD -> R.string.launch_card
    LaunchStyle.REVEAL -> R.string.launch_reveal
    LaunchStyle.ZOOM -> R.string.launch_zoom
    LaunchStyle.SLIDE -> R.string.launch_slide
    LaunchStyle.COVER -> R.string.launch_cover
    LaunchStyle.FADE -> R.string.launch_fade
})

internal fun LauncherActivity.feelLabel(f: MotionFeel) = getString(when (f) {
    MotionFeel.LOOK -> R.string.feel_look
    MotionFeel.SPRINGY -> R.string.feel_springy
    MotionFeel.CALM -> R.string.feel_calm
    MotionFeel.SNAPPY -> R.string.feel_snappy
})

internal fun LauncherActivity.diamondLabel(d: DiamondStyle) = getString(when (d) {
    DiamondStyle.EMBER -> R.string.diamonds_ember
    DiamondStyle.FOCUS -> R.string.diamonds_focus
    DiamondStyle.OFF -> R.string.motion_off
})

internal fun LauncherActivity.motionLabel(m: MotionLevel) = getString(when (m) {
    MotionLevel.FULL -> R.string.motion_full
    MotionLevel.REDUCED -> R.string.motion_reduced
    MotionLevel.OFF -> R.string.motion_off
})

/**
 * Depth behind Customise: Home steps back a little and dims while the
 * panel is open, and comes forward again when it closes.
 */
/** The screen as it was before a rebuild, null when it could not be drawn. */
internal fun LauncherActivity.snapshot(): android.graphics.Bitmap? = try {
    val v = window.decorView
    if (v.width <= 0 || v.height <= 0) null
    else android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888).also { v.draw(android.graphics.Canvas(it)) }
} catch (_: Throwable) { null }

/**
 * Live preview: every layer of Home (not the panel) scales down together into the space left of
 * the sheet, so the whole launcher shows as a small screen and each change lands on it at once.
 * The scale's pivot sits where the small screen's left edge and middle line come out right.
 */
internal fun LauncherActivity.stage(on: Boolean) {
    if (!panelReady) return
    val root = panel.parent as? ViewGroup ?: return
    panel.beside = on
    if (on == staged) return
    val w = root.width.toFloat()
    val h = root.height.toFloat()
    if (on && (w <= 0f || h <= 0f)) { root.post { if (panel.isOpen && state.settings.livePreview) stage(true) }; return }
    staged = on
    val margin = dp(PREVIEW_MARGIN_DP).toFloat()
    val scale = ((w - dp(panel.sheetWidthDp() + 16) - margin * 2) / w).coerceIn(0.3f, 0.9f)
    val pivotX = margin / (1f - scale)
    val target = if (on) scale else 1f
    previewScale = scale; previewPivotX = pivotX; previewH = h
    placePreviewFrame(root, on, margin, scale, w, h)
    spotlight(if (on) currentSpot else null)
    pinPivots(root)
    if (on) root.viewTreeObserver.addOnGlobalLayoutListener(pivotKeeper)
    else root.viewTreeObserver.removeOnGlobalLayoutListener(pivotKeeper)
    shrunk.clear()
    for (i in 0 until root.childCount) {
        val child = root.getChildAt(i)
        if (child === panel || child.tag == PREVIEW_TAG) continue
        shrunk.add(child)
        if (Motion.off || !root.isLaidOut) { child.scaleX = target; child.scaleY = target }
        else child.animate().scaleX(target).scaleY(target).setDuration(Motion.ms(Motion.SHEET_MS + 80)).setInterpolator(Motion.EASE).start()
    }
}

/**
 * Every layer shrinks about the same screen point. A pivot is in the layer's own coordinates,
 * so it moves with the layer's top: a layer still settling when Customise opens (Home started
 * straight into it) would shrink about the wrong point and the rows land on the headline.
 * Pinned again on each layout while the preview shows.
 */
internal fun LauncherActivity.pinPivots(root: ViewGroup) {
    for (i in 0 until root.childCount) {
        val child = root.getChildAt(i)
        if (child === panel || child.tag == PREVIEW_TAG) continue
        child.pivotX = previewPivotX - child.left
        child.pivotY = previewH / 2f - child.top
    }
}

/**
 * A thin frame around the small screen, so it reads as one screen and not shrunk pieces, and
 * the caption that names each change on it. Both sit over Home, under the panel, unscaled.
 */
internal fun LauncherActivity.placePreviewFrame(root: ViewGroup, on: Boolean, margin: Float, scale: Float, w: Float, h: Float) {
    val left = margin.toInt()
    val top = ((h - h * scale) / 2f).toInt()
    val width = (w * scale).toInt()
    val height = (h * scale).toInt()
    val frame = previewFrame ?: PreviewFrame(this).apply {
        tag = PREVIEW_TAG
        root.addView(this, root.indexOfChild(panel))
        previewFrame = this
    }
    frame.look = themeLabel(state.settings.theme)
    // Core's caption: mono caps on a hex-cut Panel Ink plate, an Ember diamond leading.
    val caption = previewCaption ?: TextView(this).apply {
        tag = PREVIEW_TAG
        typeface = android.graphics.Typeface.create(Voice.mono, android.graphics.Typeface.BOLD)
        textSize = 13f
        letterSpacing = 0.12f
        isAllCaps = true
        setTextColor(0xFFFFFFFF.toInt())
        setPadding(dp(32), dp(10), dp(20), dp(10))
        background = CutPlate(this@placePreviewFrame)
        alpha = 0f
        root.addView(this, root.indexOfChild(panel))
        previewCaption = this
    }
    val head = dp(PreviewFrame.HEADER_DP)
    previewScreen = android.graphics.RectF(left.toFloat(), top.toFloat(), (left + width).toFloat(), (top + height).toFloat())
    frame.layoutParams = FrameLayout.LayoutParams(width, height + head).apply { leftMargin = left; topMargin = top - head }
    caption.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
        leftMargin = left + dp(14); topMargin = top + height + dp(14)
    }
    frame.animate().cancel()
    if (on) {
        frame.visibility = View.VISIBLE
        frame.alpha = 0f
        frame.animate().alpha(1f).setStartDelay(Motion.ms(Motion.SHEET_MS)).setDuration(Motion.ms(200)).start()
    } else {
        frame.visibility = View.GONE
        caption.animate().cancel(); caption.alpha = 0f
    }
}

/**
 * After a change on a Customise row while the preview is up: the frame glows in the accent
 * and a caption under the small screen says what changed to what ("Background · App artwork").
 */
internal fun LauncherActivity.showPreviewChange() {
    if (!staged) return
    val item = panel.focusedItem ?: return
    val value = when (item.kind) {
        ItemKind.TOGGLE -> getString(if (item.on) R.string.value_on else R.string.value_off)
        else -> item.value
    }
    showCaption(listOfNotNull(item.title, value?.takeIf { it.isNotBlank() }).joinToString("  \u00B7  "))
    previewFrame?.let { it.look = themeLabel(state.settings.theme); it.pulse() }
}

/** The caption under the small screen: says what changed or what the focused option is. */
internal fun LauncherActivity.showCaption(text: String) {
    if (!staged) return
    previewCaption?.let { caption ->
        caption.text = text
        caption.setTextColor(Accent.primary)
        caption.animate().cancel()
        caption.translationY = dp(6).toFloat()
        caption.animate().alpha(1f).translationY(0f).setStartDelay(0).setDuration(Motion.ms(180)).withEndAction {
            caption.animate().alpha(0f).setStartDelay(1600).setDuration(Motion.ms(400)).start()
        }.start()
    }
}

/** Which part of Home a page is about, by its title (the page builders stay as they are). */
internal fun LauncherActivity.spotFor(page: PanelPage): Spot? {
    fun t(id: Int) = getString(id)
    // More is the rest of the page it opened from.
    return when (if (page.title == t(R.string.more_title)) panel.parentTitle() else page.title) {
        t(R.string.group_top) -> Spot.TOP_BAR
        t(R.string.dream_setting) -> Spot.SAVER
        t(R.string.group_background), t(R.string.background_title), t(R.string.wallpaper_title), t(R.string.motion_title),
        t(R.string.artwork_title), t(R.string.wallpaper_core), t(R.string.dim_title) -> Spot.BACKGROUND
        t(R.string.row_settings), t(R.string.rows_shown), t(R.string.rows_order), t(R.string.rows_spacing), t(R.string.card_size_title),
        t(R.string.group_apps), t(R.string.hidden_title) -> Spot.ROWS
        t(R.string.widgets_choose) -> Spot.WIDGETS
        else -> if (WidgetKind.entries.any { Widgets.name(this, it) == page.title }) Spot.WIDGETS else if (RowKind.entries.any { runCatching { rowName(it) }.getOrNull() == page.title }) Spot.ROWS else null
    }
}

/** Where [v] sits in the small screen: its place on full-size Home, scaled about the preview's pivot. */
internal fun LauncherActivity.previewRectOf(v: View, root: ViewGroup): android.graphics.RectF? {
    var x = 0f; var y = 0f
    var c: View = v
    while (c !== root) {
        x += c.left; y += c.top
        val p = c.parent as? View ?: return null
        x -= p.scrollX; y -= p.scrollY
        c = p
    }
    if (v.width == 0 || v.height == 0) return null
    val s = previewScale
    fun mx(px: Float) = previewPivotX + (px - previewPivotX) * s
    fun my(py: Float) = previewH / 2f + (py - previewH / 2f) * s
    return android.graphics.RectF(mx(x), my(y), mx(x + v.width), my(y + v.height))
}

/**
 * Lights the part of the small screen a page is about: the rest dims around an accent outline.
 * A background page instead fades what sits over the wallpaper, so the picture itself shows.
 */
internal fun LauncherActivity.spotlight(spot: Spot?) {
    val root = if (panelReady) panel.parent as? ViewGroup else null
    val target = if (staged && !panel.peeking) spot else null
    // Only undo a fade this did: without the preview, the panel's own dimming of Home stays as it is.
    if (target == Spot.BACKGROUND || spotFaded) {
        spotFaded = target == Spot.BACKGROUND
        val fade = if (spotFaded) 0.2f else 1f
        listOf<View>(topBar, shelves, widgetLayer, infoBox).forEach { it.animate().alpha(fade).setDuration(Motion.ms(220)).start() }
    }
    if (!panel.peeking) currentSpot = spot
    saverPreview(target == Spot.SAVER)
    val hole = when (target) {
        Spot.TOP_BAR -> root?.let { previewRectOf(topBar, it) }
        Spot.ROWS -> root?.let { previewRectOf(shelves, it) }
        Spot.WIDGETS -> root?.let { r ->
            (0 until widgetLayer.childCount).map(widgetLayer::getChildAt).filter { it !== hubBackdrop && it.visibility == View.VISIBLE }
                .mapNotNull { previewRectOf(it, r) }.reduceOrNull { a, b -> a.apply { union(b) } }
        }
        else -> null
    }
    val view = previewSpot ?: root?.let { r ->
        PreviewSpot(this).apply { tag = PREVIEW_TAG; alpha = 0f; r.addView(this, r.indexOfChild(panel), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)) }
            .also { previewSpot = it }
    } ?: return
    view.frame = previewScreen?.let { android.graphics.RectF(it) }
    hole?.inset(-dp(4).toFloat(), -dp(4).toFloat())
    view.hole = hole
    view.animate().cancel()
    view.animate().alpha(if (hole != null) 1f else 0f).setStartDelay(if (hole != null) Motion.ms(Motion.SHEET_MS) else 0).setDuration(Motion.ms(240)).start()
}

/** Peek: Home grows back to full size and the menu steps aside until the next key. */
internal fun LauncherActivity.peek(on: Boolean) {
    if (!staged && !panel.peeking) return
    if (on) {
        panel.peek(true)
        spotlight(null)
        previewCaption?.alpha = 0f
        applyStageScale(1f)
        previewFrame?.visibility = View.GONE
    } else {
        panel.peek(false)
        applyStageScale(previewScale)
        previewFrame?.visibility = View.VISIBLE
        panel.post { spotlight(currentSpot) }
    }
}

internal fun LauncherActivity.applyStageScale(target: Float) {
    val root = panel.parent as? ViewGroup ?: return
    for (i in 0 until root.childCount) {
        val child = root.getChildAt(i)
        if (child === panel || child.tag == PREVIEW_TAG) continue
        child.animate().scaleX(target).scaleY(target).setDuration(Motion.ms(Motion.SHEET_MS + 80)).setInterpolator(Motion.EASE).start()
    }
}

internal fun LauncherActivity.recede(back: Boolean) {
    // Home's cards keep their places (nothing on them moves); the picture behind pushes in a little
    // and the rows dim, so the panel reads as a layer above.
    val views = listOf<View>(shelves, topBar, infoBox)
    if (!Motion.full) {
        views.forEach { it.alpha = 1f }
        backdrop.scaleX = 1f; backdrop.scaleY = 1f
        return
    }
    val ms = Motion.SHEET_MS + 80
    views.forEach { v -> v.animate().alpha(if (back) 0.6f else 1f).setDuration(ms).setInterpolator(Motion.EASE).start() }
    backdrop.animate().scaleX(if (back) 1.05f else 1f).scaleY(if (back) 1.05f else 1f).setDuration(ms * 2).setInterpolator(Motion.EASE).start()
}

/** The clock's minute rolls up into place when it changes. */
internal fun LauncherActivity.rollOnChange(clock: TextView) {
    var last: CharSequence? = null
    clock.addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
        override fun afterTextChanged(s: android.text.Editable?) {
            val now = s?.toString()
            val before = last
            last = now
            if (before == null || before == now || Motion.off || !clock.isAttachedToWindow) return
            clock.translationY = clock.height * 0.45f
            clock.alpha = 0f
            clock.animate().translationY(0f).alpha(1f).setDuration(420).setInterpolator(Motion.SPRING).start()
        }
    })
}

/** Card style from an app's options lands on the same page. */
internal fun LauncherActivity.cardsPage(): PanelPage = lookPage()

internal fun LauncherActivity.updateStyle(change: (StyleSettings) -> StyleSettings) = updateSettings { it.copy(style = change(it.style)) }
