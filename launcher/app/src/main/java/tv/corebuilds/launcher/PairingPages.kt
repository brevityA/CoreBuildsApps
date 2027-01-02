package tv.corebuilds.launcher

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import android.view.View
import java.util.Locale
import java.util.concurrent.RejectedExecutionException
import tv.corebuilds.launcher.LauncherActivity.Companion.REQUEST_RESTORE

// Pair Core with this TV, no computer needed.
// Part of [LauncherActivity], which holds the state these pages show and change.

/** The debug port is closed: pair from Android 11 on, switch ADB debugging on before it. */
internal fun noPortText() = if (android.os.Build.VERSION.SDK_INT >= 30) R.string.adb_no_port else R.string.adb_turn_on

/**
 * Pair Core with this TV's Wireless debugging, one step at a time: Developer options, then
 * the pairing screen. Core Keys puts the code box over that screen; without it, Core asks
 * when it is back in front, which works only where the TV keeps pairing open meanwhile.
 */
internal fun LauncherActivity.pairNext() {
    if (!AdbWireless.developerOptions(this)) {
        longToast(getString(R.string.adb_pair_devoptions))
        openSettings(Settings.ACTION_DEVICE_INFO_SETTINGS)
        return
    }
    AdbSetup.arm(this)
    pairWatching = true
    longToast(getString(if (Bridge.keys(this) == Bridge.Keys.ON) R.string.adb_pair_go_keys else R.string.adb_pair_go_back))
    openSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
}

internal fun LauncherActivity.pairOnResume() {
    if (!pairWatching) return
    when (AdbSetup.state(this)) {
        AdbSetup.READY -> if (Bridge.keys(this) != Bridge.Keys.ON) askPairCode()
        AdbSetup.WAITING -> if (Bridge.keys(this) != Bridge.Keys.ON) {
            // Leaving the pairing screen closed it: only Core Keys' box can stay on top of it.
            pairWatching = false
            AdbSetup.cancel(this)
            longToast(getString(R.string.adb_pair_gone))
        }
        AdbSetup.DONE -> {
            pairWatching = false
            val (done, of) = AdbSetup.detail(this).split('/').map { it.toIntOrNull() ?: 0 }.let { (it.getOrElse(0) { 0 }) to (it.getOrElse(1) { 0 }) }
            longToast(getString(R.string.pair_done, done, of))
            AdbSetup.cancel(this)
            if (panel.isOpen) panel.refresh()
            if (setupReady && setup.isOpen) setup.refresh()
        }
    }
}

internal fun LauncherActivity.askPairCode() {
    pinDialog(getString(R.string.pair_title), getString(R.string.pair_body)) { code, dialog, field ->
        if (!AdbSetup.validCode(code)) { field.setText(""); toast(getString(R.string.pair_wrong)); return@pinDialog }
        dialog.dismiss()
        toast(getString(R.string.pair_working))
        AdbSetup.submit(this, code)
        watchPairResult()
    }
}

/** Without Core Keys the result comes back here: poll the state until it settles. */
internal fun LauncherActivity.watchPairResult() {
    val check = object : Runnable {
        override fun run() {
            if (isDestroyed) return
            when (AdbSetup.state(this@watchPairResult)) {
                AdbSetup.PAIRING, AdbSetup.RUNNING -> ticker.postDelayed(this, 500)
                AdbSetup.WRONG -> { toast(getString(R.string.pair_wrong)); askPairCode() }
                AdbSetup.FAILED -> { longToast(getString(R.string.pair_failed, AdbSetup.detail(this@watchPairResult))); pairWatching = false }
                AdbSetup.DONE -> pairOnResume()
            }
        }
    }
    ticker.postDelayed(check, 500)
}

/**
 * With the adb grant, a switch: Core's screensaver on or off. Without it, the TV's own
 * screensaver settings where it has them, else the one adb line that turns it on.
 */
internal fun LauncherActivity.screensaverItem(): PanelItem {
    if (Bridge.canWriteSecure(this)) {
        val on = DreamChoice.isCore(this)
        return PanelItem(getString(R.string.saver_tv), value = getString(if (on) R.string.value_on else R.string.value_off),
            meta = getString(R.string.dream_switch_meta)) {
            if (!DreamChoice.set(applicationContext, !on)) toast(getString(R.string.dream_no_settings))
            panel.refresh()
        }
    }
    return PanelItem(getString(R.string.saver_tv), meta = getString(R.string.dream_setting_meta), kind = ItemKind.NAV) {
        if (!openSettingsAction(Settings.ACTION_DREAM_SETTINGS)) toast(getString(R.string.dream_no_settings))
    }
}

/** Opens a system settings screen; false where the TV leaves it out. */
internal fun LauncherActivity.openSettingsAction(action: String): Boolean {
    if (panel.crawling) throw SidePanel.CrawlStop
    return try {
        startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (_: Exception) { false }
}

internal fun LauncherActivity.longToast(message: String) = Notice.show(this, message, long = true)

internal fun LauncherActivity.openSettings(action: String) {
    try {
        startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        try { startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }
    }
}

/** Runs [command] through this TV's adbd and says what happened in words. */
internal fun LauncherActivity.runOnTv(command: String, then: ((Boolean) -> Unit)? = null) {
    toast(getString(R.string.adb_running))
    runNet {
        val r = SelfAdb.shell(applicationContext, command)
        runOnUiThread {
            val ok = r is SelfAdb.Result.Ok && !r.output.contains("Exception") && !r.output.startsWith("Error")
            toast(when (r) {
                is SelfAdb.Result.Ok -> if (ok) getString(R.string.adb_done) else getString(R.string.adb_failed, r.output.lineSequence().firstOrNull().orEmpty())
                SelfAdb.Result.NoPort -> getString(noPortText())
                SelfAdb.Result.NotAllowed -> getString(R.string.adb_not_allowed)
                SelfAdb.Result.NeedsTls -> getString(R.string.adb_needs_tls)
                SelfAdb.Result.WirelessOff -> getString(R.string.adb_wireless_off)
                SelfAdb.Result.NotPaired -> getString(R.string.adb_unpaired)
                is SelfAdb.Result.Failed -> getString(R.string.adb_failed, r.why)
            })
            then?.invoke(ok)
            if (panel.isOpen) panel.refresh()
        }
    }
}

/** The stock Home apps on this TV, enabled or not: what Make Core the only Home switches off. */
internal fun LauncherActivity.stockHomes(): List<String> {
    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    val found = packageManager.queryIntentActivities(home, android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS)
        .map { it.activityInfo.packageName }
    return (found + OnlyHome.disabled(this)).distinct().filter { it in OnlyHome.STOCK }
}

/**
 * Launcher Manager's way: Core set as the Home activity and the stock launcher disabled,
 * so nothing else can answer Home. Opt-in, OK twice, with Undo; reports from others say it
 * can break casting or loop a Google TV Streamer, so the warning says so.
 */
internal fun LauncherActivity.onlyHomeItems(local: Boolean): List<PanelItem> {
    val off = OnlyHome.disabled(this)
    val section = getString(R.string.only_home_section)
    if (off.isNotEmpty()) return listOf(PanelItem(getString(R.string.only_home_undo), meta = getString(R.string.only_home_undo_meta, off.joinToString()), section = section) {
        if (!local) { toast("adb shell " + off.joinToString(" ; ") { "pm enable $it" }); return@PanelItem }
        runOnTv(off.joinToString(" ; ") { "pm enable $it" }) { ok -> if (ok) OnlyHome.setDisabled(applicationContext, emptyList()) }
    })
    val stock = stockHomes()
    if (stock.isEmpty()) return emptyList()
    val activity = "$packageName/${LauncherActivity::class.java.name}"
    val cmd = "cmd package set-home-activity $activity ; " + stock.joinToString(" ; ") { "pm disable-user --user 0 $it" }
    return listOf(PanelItem(getString(R.string.only_home), meta = getString(if (onlyHomeArmed) R.string.only_home_confirm else R.string.only_home_meta, stock.joinToString()), section = section) {
        when {
            !local -> toast("adb shell \"$cmd\"")
            !onlyHomeArmed -> { onlyHomeArmed = true; panel.refresh() }
            else -> {
                onlyHomeArmed = false
                runOnTv(cmd) { ok -> if (ok) OnlyHome.setDisabled(applicationContext, stock) }
            }
        }
    })
}

/** The glance line: live games first, then an update, the show you were watching, the weather. */
internal fun LauncherActivity.updateGlance(settings: HomeSettings = state.settings) {
    if (!glanceTextReady) return
    // Widgets on Home already show the weather, what's playing and what's up next: the glance line steps aside.
    if (!settings.glance || widgetsOnHome(settings) || settings.homeLayout != HomeLayout.ROWS) { glanceText.visibility = View.GONE; return }
    val unit = state.settings.tempUnit
    val inputs = Glance.Inputs(
        live = channels.flatMap { c -> c.items.filter { it.live }.map { it.title } }.distinct(),
        resume = watchingShown.firstOrNull { it.positionMs > 0 && it.badge == null }?.let { w ->
            listOfNotNull(w.title, if (w.season != null && w.episode != null) "S${w.season} E${w.episode}" else null).joinToString("  ·  ")
        },
        update = glanceOffer?.let { getString(R.string.glance_update, it.versionName) },
        // The capsule already shows the weather when it is on: the line only carries it when it is off.
        weather = weatherShown?.takeIf { !state.settings.weather }?.let { "${it.degrees(unit)}${it.shortUnit(unit)}  ${it.label(this)}" },
        nowPlaying = nowPlaying?.takeIf { it.playing }?.title,
    )
    val line = Glance.pick(Glance.lines(inputs), glanceTick)
    glanceText.text = line.orEmpty()
    glanceText.visibility = if (line == null) View.GONE else View.VISIBLE
}

internal fun LauncherActivity.orderLabel(order: AppOrder) = getString(when (order) {
    AppOrder.CUSTOM -> R.string.order_custom
    AppOrder.LAST_USED -> R.string.order_last_used
    AppOrder.MOST_USED -> R.string.order_most_used
    AppOrder.NAME -> R.string.order_name
    AppOrder.FOR_NOW -> R.string.order_for_now
})

internal fun LauncherActivity.blurLabel(level: Int) = getString(when (level) {
    1 -> R.string.blur_soft
    2 -> R.string.blur_medium
    3 -> R.string.blur_strong
    else -> R.string.value_off
})

internal fun LauncherActivity.slideshowLabel(minutes: Int) =
    if (minutes == 0) getString(R.string.value_off) else getString(R.string.slideshow_every, minutes)

internal fun LauncherActivity.accentLabel(mode: AccentMode) = getString(when (mode) {
    AccentMode.CORE -> R.string.accent_core
    AccentMode.WALLPAPER -> R.string.accent_wallpaper
    AccentMode.APP -> R.string.accent_app
    AccentMode.CUSTOM -> R.string.accent_custom
})

internal fun LauncherActivity.weatherPlaceLabel(place: WeatherPlace) = getString(when (place) {
    WeatherPlace.LEFT -> R.string.place_left
    WeatherPlace.CENTRE -> R.string.place_centre
    WeatherPlace.RIGHT -> R.string.place_right
})

internal fun LauncherActivity.tempUnitLabel(unit: TempUnit) = when (unit) {
    TempUnit.AUTO -> getString(R.string.temp_auto, if (WeatherStore.regionFahrenheit()) "°F" else "°C")
    TempUnit.CELSIUS -> getString(R.string.temp_celsius)
    TempUnit.FAHRENHEIT -> getString(R.string.temp_fahrenheit)
}

internal fun LauncherActivity.brandMarkLabel(mark: BrandMark) = getString(when (mark) {
    BrandMark.ADAPTIVE -> R.string.brand_adaptive
    BrandMark.CLASSIC -> R.string.brand_classic
    BrandMark.OFF -> R.string.brand_off
})

internal fun LauncherActivity.clockStyleLabel(style: ClockStyle) = getString(when (style) {
    ClockStyle.CAPSULE -> R.string.clock_capsule
    ClockStyle.LARGE -> R.string.clock_large
    ClockStyle.MINIMAL -> R.string.clock_minimal
})

/** This install's own backup in Downloads if it is there; otherwise the system file picker. */
internal fun LauncherActivity.restoreBackup() {
    val own = LauncherBackup.ownBackup(applicationContext)
    if (own != null) {
        applyBackup(LauncherBackup.read(applicationContext, own))
        return
    }
    val pick = Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
    if (!startPicker(pick, REQUEST_RESTORE, getString(R.string.setting_restore))) toast(getString(R.string.toast_restore_none))
}

/** False when it was not a look. */
internal fun LauncherActivity.applyLook(json: String?): Boolean {
    var n = -1
    if (json != null) recorded(getString(R.string.setting_use_look)) { n = LookShare.apply(applicationContext, json) }
    if (n < 0) {
        toast(getString(R.string.toast_look_failed))
        return false
    }
    panel.close()
    renderedKey = null
    toast(getString(R.string.toast_look_used, n))
    refreshApps()
    return true
}

internal fun LauncherActivity.applyBackup(json: String?) {
    if (json == null || !LauncherBackup.restore(applicationContext, json)) {
        toast(getString(R.string.toast_restore_failed))
        return
    }
    panel.close()
    renderedKey = null
    toast(getString(R.string.toast_restored))
    refreshApps()
}

internal fun LauncherActivity.artworkLabel(): String = activePack?.let { packLabel(it) } ?: getString(R.string.artwork_app)

internal fun LauncherActivity.packLabel(pack: IconPackInfo): String = when (pack.packageName) {
    in IconPacks.CORE_BUILDS_BANNERS -> getString(R.string.artwork_core_banners)
    in IconPacks.CORE_BUILDS_GLYPHS -> getString(R.string.artwork_core_glyphs)
    else -> pack.label
}

internal fun LauncherActivity.artworkPage(): PanelPage {
    val chosen = IconPacks.resolve(state.settings.artwork, packs)
    val items = packs.map { pack ->
        PanelItem(packLabel(pack), meta = getString(R.string.artwork_pack_meta), selected = chosen?.packageName == pack.packageName) {
            updateSettings { it.copy(artwork = ArtworkChoice.IconPack(pack.packageName)) }
        }
    } + PanelItem(getString(R.string.artwork_app), meta = getString(R.string.artwork_app_meta), selected = chosen == null) {
        updateSettings { it.copy(artwork = ArtworkChoice.AppArtwork) }
    }
    val missing = (state.settings.artwork as? ArtworkChoice.IconPack)?.takeIf { choice -> packs.none { it.packageName == choice.packageName } }
    val section = getString(R.string.artwork_section_apps)
    val each = buildList {
        add(PanelItem(getString(R.string.artwork_every_app), meta = getString(R.string.artwork_every_app_meta), kind = ItemKind.NAV, section = section) {
            panel.push { artworkAppsPage(missingOnly = false) }
        })
        activePack?.let { pack ->
            val n = artworkGaps().size
            add(PanelItem(getString(R.string.artwork_not_in, packLabel(pack)), meta = getString(R.string.artwork_not_in_meta), kind = ItemKind.NAV,
                value = if (n == 0) getString(R.string.setting_hidden_value_none) else resources.getQuantityString(R.plurals.setting_favourites_value, n, n)) {
                panel.push { artworkAppsPage(missingOnly = true) }
            })
        }
        add(PanelItem(getString(R.string.artwork_copy), meta = getString(R.string.artwork_copy_meta), kind = ItemKind.NAV) { panel.push { artworkCopyPage() } })
    }
    return PanelPage(
        eyebrow = getString(R.string.customise_eyebrow),
        title = getString(R.string.artwork_title),
        body = missing?.let { getString(R.string.artwork_missing, it.packageName) } ?: getString(R.string.artwork_body),
        items = items + each,
    )
}

/** Apps the icon pack in use has no art for: they show their own. Apps given art of your own are not gaps. */
internal fun LauncherActivity.artworkGaps(): List<LaunchableApp> =
    if (activePack == null) emptyList()
    else artworkApps().filter { it.art.source == ArtSource.APP && it.packageName !in state.customArt }

/** The apps Artwork's lists show: every app, less the TV's own tools when they are hidden. */
internal fun LauncherActivity.artworkApps(): List<LaunchableApp> {
    val collator = java.text.Collator.getInstance(Locale.getDefault()).apply { strength = java.text.Collator.PRIMARY }
    return apps.filterNot { state.settings.hideSystem && it.utility }.sortedWith { a, b -> collator.compare(a.label, b.label) }
}

/**
 * Every app A to Z with the art it shows now (or only the ones [missingOnly] the pack in use
 * misses), under a letter rail. OK opens the app's artwork picker, which comes back here.
 */
internal fun LauncherActivity.artworkAppsPage(missingOnly: Boolean): PanelPage {
    val list = if (missingOnly) artworkGaps() else artworkApps()
    val pack = activePack?.let { packLabel(it) }
    var last: Char? = null
    val items = list.map { app ->
        val letter = java.text.Normalizer.normalize(app.label.trim().take(1), java.text.Normalizer.Form.NFD).firstOrNull()?.uppercaseChar()
            ?.takeIf { it in 'A'..'Z' } ?: '#'
        val custom = app.packageName in state.customArt
        // Where the art comes from sits under the name, so a long name keeps the row's width.
        PanelItem(app.label, art = app.art, letter = letter, section = if (letter != last) letter.toString() else null,
            meta = when {
                custom -> getString(R.string.custom_art_state)
                app.art.source == ArtSource.PACK && pack != null -> pack
                else -> getString(R.string.artwork_own)
            }) { openArtworkPicker(app, fromList = true) }
            .also { last = letter }
    }
    return PanelPage(
        eyebrow = getString(R.string.artwork_title),
        title = if (missingOnly && pack != null) getString(R.string.artwork_not_in, pack) else getString(R.string.artwork_apps_title),
        body = if (missingOnly && pack != null) getString(R.string.artwork_not_in_body, pack) else getString(R.string.artwork_apps_body),
        items = items,
        rail = items.size > 12,
        empty = pack?.let { getString(R.string.artwork_not_in_empty, it) },
    )
}

/** The installed packs other than the one in use: OK gives the apps a pack covers its art. */
internal fun LauncherActivity.artworkCopyPage(): PanelPage {
    val others = packs.filter { it.packageName != activePack?.packageName }
    return PanelPage(
        eyebrow = getString(R.string.artwork_title),
        title = getString(R.string.artwork_copy),
        body = getString(R.string.artwork_copy_body),
        items = others.map { info -> PanelItem(packLabel(info), meta = getString(R.string.artwork_pack_meta)) { copyPackArt(info) } },
        empty = getString(R.string.artwork_copy_empty),
    )
}

/**
 * Gives every app [info] has art for that art, as custom artwork. Apps with artwork you picked
 * keep it, and the rest are left alone. Custom artwork lists each one; Put every app back undoes them.
 */
internal fun LauncherActivity.copyPackArt(info: IconPackInfo) {
    val targets = artworkApps().map { it.packageName }.filter { it !in state.customArt }
    try {
        appLoader.execute {
            val pack = IconPacks.load(applicationContext, info.packageName)
            val picks = if (pack == null) emptyMap() else CustomArtStore.packPicks(info.packageName, targets, pack::namesFor) { pack.drawable(it) != null }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                // A pick made meanwhile wins over the copy.
                val fresh = picks.filterKeys { it !in state.customArt }
                fresh.forEach { (pkg, art) -> LauncherPreferences.setCustomArt(applicationContext, pkg, art) }
                state = state.copy(customArt = state.customArt + fresh)
                toast(if (fresh.isEmpty()) getString(R.string.artwork_copied_none, packLabel(info))
                    else resources.getQuantityString(R.plurals.artwork_copied, fresh.size, fresh.size, packLabel(info)))
                if (panel.isOpen) panel.close()
                if (fresh.isNotEmpty()) refreshApps()
            }
        }
    } catch (_: RejectedExecutionException) {
        // Finishing; nothing to copy.
    }
}

internal fun LauncherActivity.backgroundPage(): PanelPage = choicePage(
    getString(R.string.background_title),
    Backdrop.entries.map { mode ->
        PanelItem(backgroundLabel(mode), meta = backgroundMeta(mode), selected = state.settings.backdrop == mode) {
            when (mode) {
                Backdrop.WALLPAPER -> panel.push { wallpaperPage() }
                Backdrop.MOTION -> panel.push { motionPage() }
                Backdrop.LIVE -> panel.push { movingPage() }
                else -> updateSettings { it.copy(backdrop = mode) }
            }
        }
    },
)
