package tv.corebuilds.launcher

import android.content.ActivityNotFoundException
import android.content.Intent
import android.view.KeyEvent
import android.widget.FrameLayout
import java.util.concurrent.RejectedExecutionException
import tv.corebuilds.launcher.LauncherActivity.Companion.INPUT_ART
import tv.corebuilds.launcher.LauncherActivity.Companion.MAX_SUGGESTIONS
import tv.corebuilds.launcher.LauncherActivity.Companion.REQUEST_PICK_ICON
import tv.corebuilds.launcher.LauncherActivity.Companion.REQUEST_PICK_IMAGE

// Artwork the user picks, input icons, and the names of settings.
// Part of [LauncherActivity], which holds the state these pages show and change.

// ---------------------------------------------------------------- custom artwork

internal fun LauncherActivity.customArtCount(): Int = state.customArt.keys.count { key -> key.startsWith(INPUT_ART) || Folders.isFolderKey(key) || apps.any { it.packageName == key } }

// ---------------------------------------------------------------- input icons

internal fun LauncherActivity.inputArtKey(input: HdmiInput) = INPUT_ART + input.id

internal fun LauncherActivity.inputArt(art: CustomArt) = inputArtCache.getOrPut(art.stored()) { CustomArtStore.load(this, art) }

internal fun LauncherActivity.openInputOptions(input: HdmiInput, kind: RowKind) {
    lastCard = kind to input.id
    openPanel {
        PanelPage(
            eyebrow = getString(R.string.options_eyebrow),
            title = input.label,
            body = input.device ?: getString(R.string.qs_input_meta),
            items = listOfNotNull(
                PanelItem(getString(R.string.input_switch)) { panel.close(); switchInput(input) },
                PanelItem(getString(R.string.input_name), value = if (input.named) input.label else null,
                    meta = getString(R.string.input_name_meta, TvInputs.portLabel(input))) {
                    askInputName(input)
                },
                PanelItem(getString(R.string.input_change_icon),
                    meta = getString(if (inputArtKey(input) in state.customArt) R.string.option_artwork_custom else R.string.option_artwork_default),
                    kind = ItemKind.NAV) { openInputArtPicker(input) },
                PanelItem(getString(R.string.row_settings), value = rowName(kind), meta = getString(R.string.option_row_settings_meta),
                    kind = ItemKind.NAV) { panel.push { rowStylePage(kind) } }.takeUnless { onLayout() },
                removeRowItem(kind),
                lockItem(AppLock.inputKey(input.id), input.label),
            ),
        )
    }
}

/** Names an input after what is plugged into it; a blank name puts the port's own back. */
internal fun LauncherActivity.askInputName(input: HdmiInput) {
    val field = android.widget.EditText(this).apply {
        setText(if (input.named) input.label else "")
        setSelection(text.length)
        hint = getString(R.string.input_name_hint)
        isSingleLine = true
        filters = arrayOf(android.text.InputFilter.LengthFilter(24))
        imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
    }
    val box = FrameLayout(this).apply { setPadding(dp(24), dp(8), dp(24), 0); addView(field) }
    val dialog = android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle(getString(R.string.input_name_title, TvInputs.portLabel(input)))
        .setMessage(R.string.input_name_message)
        .setView(box)
        .setPositiveButton(android.R.string.ok, null)
        .setNegativeButton(android.R.string.cancel, null)
        .create()
    fun keep() {
        if (!dialog.isShowing) return
        dialog.dismiss()
        TvInputs.setName(applicationContext, input.id, field.text.toString())
        panel.close()
        renderedKey = null
        renderShelves()
    }
    field.setOnEditorActionListener { _, _, event -> if (event == null || event.action == KeyEvent.ACTION_DOWN) keep(); true }
    dialog.setOnShowListener {
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener { keep() }
        field.requestFocus()
    }
    showCut(dialog)
}

/** Core's own glyphs, then each icon pack's browser, then a picture from the TV's storage. */
internal fun LauncherActivity.openInputArtPicker(input: HdmiInput) {
    if (panel.crawling) throw SidePanel.CrawlStop
    val key = inputArtKey(input)
    val current = state.customArt[key]
    val glyphs = listOf(
        R.string.input_icon_console to "qs_game",
        R.string.input_icon_hdmi to "qs_input",
        R.string.input_icon_screen to "qs_picture",
        R.string.input_icon_sound to "qs_volume",
    )
    try {
        appLoader.execute {
            val browsable = packs.filter { info ->
                packageManager.queryActivities(Intent(CustomArtStore.PICK_ICON_ACTION).setPackage(info.packageName)).isNotEmpty()
            }
            runOnUiThread {
                if (isFinishing || isDestroyed || !panel.isOpen) return@runOnUiThread
                panel.push {
                    val items = ArrayList<PanelItem>()
                    items += PanelItem(getString(R.string.art_default), meta = getString(R.string.input_icon_default_meta), selected = current == null) {
                        setInputArt(input, null)
                    }
                    for ((label, name) in glyphs) {
                        val choice = CustomArt.PackResource(packageName, name)
                        items += PanelItem(getString(label), meta = getString(R.string.input_icon_glyph_meta), selected = current == choice) {
                            setInputArt(input, choice)
                        }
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
                    PanelPage(
                        eyebrow = getString(R.string.options_eyebrow),
                        title = getString(R.string.art_title, input.label),
                        body = getString(R.string.input_icon_body),
                        items = items,
                    )
                }
            }
        }
    } catch (_: RejectedExecutionException) { }
}

internal fun LauncherActivity.setInputArt(input: HdmiInput, art: CustomArt?) {
    val key = inputArtKey(input)
    val previous = LauncherPreferences.setCustomArt(applicationContext, key, art)
    if (panel.isOpen) panel.close()
    if (previous == art) return
    CustomArtStore.discard(applicationContext, previous)
    previous?.let { inputArtCache.remove(it.stored()) }
    state = state.copy(customArt = if (art == null) state.customArt - key else state.customArt + (key to art))
    toast(getString(if (art == null) R.string.toast_artwork_default else R.string.toast_artwork_custom, input.label))
    renderShelves()
    refreshApps() // see setFolderArt: outlasts the refresh onResume started before the save
}

/**
 * Artwork for one app. The packs' own suggestions for it (the Core Builds
 * banner and glyph, say) apply in one press; Browse opens a pack's icon
 * browser; an image comes from the TV's storage; Default undoes the pick.
 * Packs are read off the main thread before the page opens.
 */
internal fun LauncherActivity.openArtworkPicker(app: LaunchableApp, fromList: Boolean = false) {
    val spec = artSpec(state.settings)
    try {
        appLoader.execute {
            val choices = packs.mapNotNull { info ->
                val pack = IconPacks.load(applicationContext, info.packageName) ?: return@mapNotNull null
                val suggestions = pack.namesFor(app.packageName).take(MAX_SUGGESTIONS).mapNotNull { name ->
                    pack.drawable(name)?.let { drawable ->
                        Triple(info, name, CardArtFactory.create(spec, drawable, { null }, { drawable }))
                    }
                }
                val browsable = packageManager.queryActivities(Intent(CustomArtStore.PICK_ICON_ACTION).setPackage(info.packageName)).isNotEmpty()
                Triple(info, suggestions, browsable)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed || !panel.isOpen) return@runOnUiThread
                panel.push { artworkPickerPage(app, choices, fromList) }
            }
        }
    } catch (_: RejectedExecutionException) {
        // Finishing; nothing to open.
    }
}

internal fun LauncherActivity.artworkPickerPage(
    app: LaunchableApp,
    choices: List<Triple<IconPackInfo, List<Triple<IconPackInfo, String, CardArt>>, Boolean>>,
    fromList: Boolean = false,
): PanelPage {
    val current = state.customArt[app.packageName]
    val items = ArrayList<PanelItem>()
    items += PanelItem(getString(R.string.art_default), meta = getString(R.string.art_default_meta), selected = current == null) {
        setCustomArt(app, null, stay = fromList)
    }
    for ((info, suggestions, _) in choices) {
        for ((pack, name, art) in suggestions) {
            val choice = CustomArt.PackResource(pack.packageName, name)
            items += PanelItem(packLabel(info), meta = getString(R.string.art_suggestion_meta), art = art, selected = current == choice) {
                setCustomArt(app, choice, stay = fromList)
            }
        }
    }
    for ((info, _, browsable) in choices) {
        if (!browsable) continue
        items += PanelItem(getString(R.string.art_browse, packLabel(info)), meta = getString(R.string.art_browse_meta)) {
            pendingArtApp = app.packageName
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(CustomArtStore.PICK_ICON_ACTION).setPackage(info.packageName), REQUEST_PICK_ICON)
            } catch (_: ActivityNotFoundException) {
                pendingArtApp = null
                toast(getString(R.string.art_browse_failed, packLabel(info)))
            }
        }
    }
    items += PanelItem(
        getString(R.string.art_image),
        meta = getString(R.string.art_image_meta),
        selected = current is CustomArt.Image,
    ) {
        pendingArtApp = app.packageName
        if (!startPicker(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQUEST_PICK_IMAGE, getString(R.string.wallpaper_pick))) {
            pendingArtApp = null
            toast(getString(R.string.art_no_image_picker))
        }
    }
    return PanelPage(
        eyebrow = getString(R.string.options_eyebrow),
        title = getString(R.string.art_title, app.label),
        body = getString(R.string.art_body),
        items = items,
    )
}

/** Saves (or with null, clears) [app]'s artwork, deletes an image it replaced, and redraws. */
/** [stay]: picked from Artwork's list of apps, so the panel goes back to that list for the next one. */
internal fun LauncherActivity.setCustomArt(app: LaunchableApp, art: CustomArt?, stay: Boolean = false) {
    fun leave() { if (panel.isOpen) { if (stay) { panel.back(); panel.refresh() } else panel.close() } }
    val previous = LauncherPreferences.setCustomArt(applicationContext, app.packageName, art)
    if (previous == art) {
        leave()
        return
    }
    CustomArtStore.discard(applicationContext, previous)
    state = state.copy(customArt = if (art == null) state.customArt - app.packageName else state.customArt + (app.packageName to art))
    leave()
    toast(getString(if (art == null) R.string.toast_artwork_default else R.string.toast_artwork_custom, app.label))
    refreshApps()
}

internal fun LauncherActivity.customArtPage(): PanelPage {
    val custom = apps.filter { it.packageName in state.customArt }
    val inputs = TvInputs.hdmi(this).filter { inputArtKey(it) in state.customArt }
    return PanelPage(
        eyebrow = getString(R.string.customise_eyebrow),
        title = getString(R.string.custom_art_title),
        body = getString(R.string.custom_art_body),
        items = (if (custom.size < 2) emptyList() else listOf(
            PanelItem(getString(R.string.custom_art_reset_all), meta = resources.getQuantityString(R.plurals.custom_art_reset_all_meta, custom.size, custom.size)) {
                showCut(android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(R.string.custom_art_reset_all)
                    .setMessage(resources.getQuantityString(R.plurals.custom_art_reset_all_confirm, custom.size, custom.size))
                    .setPositiveButton(R.string.custom_art_reset_all_ok) { _, _ -> resetAppArt(custom) }
                    .setNegativeButton(android.R.string.cancel, null)
                    .create())
            },
        )) + inputs.map { input ->
            PanelItem(input.label, value = getString(R.string.custom_art_state)) { setInputArt(input, null); panel.push { customArtPage() } }
        } + custom.map { app ->
            PanelItem(app.label, value = getString(R.string.custom_art_state), art = app.art) {
                LauncherPreferences.setCustomArt(applicationContext, app.packageName, null)
                    ?.let { CustomArtStore.discard(applicationContext, it) }
                state = state.copy(customArt = state.customArt - app.packageName)
                panel.refresh()
                refreshApps()
            }
        },
        empty = getString(R.string.custom_art_empty),
    )
}

/** Every app in [list] back to its default artwork, in one go. */
internal fun LauncherActivity.resetAppArt(list: List<LaunchableApp>) {
    for (app in list) LauncherPreferences.setCustomArt(applicationContext, app.packageName, null)?.let { CustomArtStore.discard(applicationContext, it) }
    state = state.copy(customArt = state.customArt - list.map { it.packageName }.toSet())
    toast(resources.getQuantityString(R.plurals.custom_art_reset_done, list.size, list.size))
    if (panel.isOpen) panel.refresh()
    refreshApps()
}

internal fun LauncherActivity.hiddenPage(): PanelPage {
    val hidden = apps.filter { it.packageName in state.hidden }
    return PanelPage(
        eyebrow = getString(R.string.customise_eyebrow),
        title = getString(R.string.hidden_title),
        body = getString(R.string.hidden_body),
        items = hidden.map { app ->
            PanelItem(app.label, value = getString(R.string.hidden_state), art = app.art) {
                setHidden(app, false, announce = false)
                panel.refresh()
            }
        },
        empty = getString(R.string.hidden_empty),
    )
}

internal fun LauncherActivity.backgroundLabel(mode: Backdrop) = getString(when (mode) {
    Backdrop.WALLPAPER -> R.string.background_wallpaper
    Backdrop.FOCUSED_APP -> R.string.background_focused
    Backdrop.CORE_BUILDS -> R.string.background_core
    Backdrop.VOID -> R.string.background_void
    Backdrop.MOTION -> R.string.background_motion
    Backdrop.LIVE -> R.string.background_moving
})

internal fun LauncherActivity.backgroundMeta(mode: Backdrop) = getString(when (mode) {
    Backdrop.WALLPAPER -> R.string.background_wallpaper_meta
    Backdrop.FOCUSED_APP -> R.string.background_focused_meta
    Backdrop.CORE_BUILDS -> R.string.background_core_meta
    Backdrop.VOID -> R.string.background_void_meta
    Backdrop.MOTION -> R.string.background_motion_meta
    Backdrop.LIVE -> R.string.background_moving_meta
})

internal fun LauncherActivity.dimLabel(level: Dim) = getString(when (level) {
    Dim.LIGHT -> R.string.dim_light
    Dim.MEDIUM -> R.string.dim_medium
    Dim.STRONG -> R.string.dim_strong
})

internal fun LauncherActivity.cardSizeLabel(size: CardSize) = getString(when (size) {
    CardSize.COMPACT -> R.string.card_size_compact
    CardSize.STANDARD -> R.string.card_size_standard
    CardSize.LARGE -> R.string.card_size_large
})

internal fun LauncherActivity.customSizeLabel(scale: Int) =
    if (scale > 0) getString(R.string.card_size_custom_value, scale) else getString(R.string.card_size_custom)

/** The Card size in use for every row that has none of its own: a preset's name, or Custom and its percent. */
internal fun LauncherActivity.globalSizeLabel() = state.settings.let { if (it.cardScale > 0) customSizeLabel(it.cardScale) else cardSizeLabel(it.cardSize) }

internal fun LauncherActivity.cardSizeMeta(size: CardSize) = getString(when (size) {
    CardSize.COMPACT -> R.string.card_size_compact_meta
    CardSize.STANDARD -> R.string.card_size_standard_meta
    CardSize.LARGE -> R.string.card_size_large_meta
})
