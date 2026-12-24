package tv.corebuilds.launcher

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.KeyEvent
import java.util.Locale

// Customise › Remote buttons.
// Part of [LauncherActivity], which holds the state these pages show and change.

internal fun LauncherActivity.autoSwitchLabel(m: AutoSwitch) = getString(when (m) {
    AutoSwitch.OFF -> R.string.value_off
    AutoSwitch.CONSOLES -> R.string.auto_switch_consoles
    AutoSwitch.ANY -> R.string.auto_switch_any
    AutoSwitch.CHOSEN -> R.string.auto_switch_chosen
})

internal fun LauncherActivity.updateAutoInput(change: (AutoInputSettings) -> AutoInputSettings) {
    AutoInput.write(this, change(AutoInput.read(this)))
    panel.refresh()
}

/** Inputs: switch to a console (or any device) when it turns on, and the Inputs row. */
internal fun LauncherActivity.inputsPage(): PanelPage {
    val a = AutoInput.read(this)
    val ports = TvInputs.hdmi(this)
    return page(getString(R.string.group_inputs), buildList {
        add(toggle(getString(R.string.setting_input_preview), state.settings.inputPreview, getString(R.string.setting_input_preview_meta), default = HomeSettings().inputPreview) { v -> updateSettings { it.copy(inputPreview = v) } })
        add(cycle(getString(R.string.auto_switch), AutoSwitch.entries, a.mode, this@inputsPage::autoSwitchLabel, getString(R.string.auto_switch_meta)) { v ->
            updateAutoInput { it.copy(mode = v) }
        })
        if (a.mode != AutoSwitch.OFF) {
            add(toggle(getString(R.string.auto_switch_home_only), a.homeOnly, getString(R.string.auto_switch_home_only_meta)) { v ->
                updateAutoInput { it.copy(homeOnly = v) }
            })
        }
        // One switch per HDMI port: on means that device switches the TV when it comes on.
        ports.forEachIndexed { i, input ->
            val on = AutoInput.wants(a, input)
            add(PanelItem(TvInputs.cecDevice(input) ?: input.label,
                meta = listOfNotNull(input.label.takeIf { TvInputs.cecDevice(input) != null },
                    getString(if (AutoInput.isConsole(TvInputs.cecDevice(input))) R.string.auto_switch_console_found else R.string.auto_switch_device)).joinToString(" · "),
                kind = ItemKind.TOGGLE, on = on,
                section = getString(R.string.auto_switch_devices).takeIf { i == 0 }) {
                // Changing one device makes the choice explicit: start from what is switching now.
                updateAutoInput { s ->
                    val current = ports.filter { AutoInput.wants(s, it) }.map { it.id }.toSet()
                    s.copy(mode = AutoSwitch.CHOSEN, chosen = if (on) current - input.id else current + input.id)
                }
            })
        }
        add(toggle(getString(R.string.rows_inputs_row), state.settings.showInputs, default = HomeSettings().showInputs) { v -> updateSettings { it.copy(showInputs = v) } })
    }, body = getString(R.string.auto_switch_body))
}

internal fun LauncherActivity.startupWhenLabel(w: StartupWhen) = getString(when (w) {
    StartupWhen.OFF -> R.string.value_off
    StartupWhen.BOOT -> R.string.startup_boot
    StartupWhen.WAKE -> R.string.startup_wake
    StartupWhen.BOTH -> R.string.startup_both
})

internal fun LauncherActivity.startupSummary(): String =
    if (Startup.whenRuns(this) == StartupWhen.OFF) getString(R.string.value_off) else actionLabel(Startup.action(this) ?: KeyAction.CoreHome)

/** Start-up: what opens when the TV turns on or wakes. */
internal fun LauncherActivity.startupPage(): PanelPage {
    val runs = Startup.whenRuns(this)
    return page(getString(R.string.group_startup), buildList {
        add(cycle(getString(R.string.startup_when), StartupWhen.entries, runs, this@startupPage::startupWhenLabel, getString(R.string.startup_when_meta)) { v ->
            Startup.set(this@startupPage, runs = v); panel.refresh()
        })
        if (runs != StartupWhen.OFF) {
            add(PanelItem(getString(R.string.startup_open), value = actionLabel(Startup.action(this@startupPage) ?: KeyAction.CoreHome),
                kind = ItemKind.NAV) { panel.push { startupActionPage() } })
        }
    }, body = getString(R.string.startup_body))
}

internal fun LauncherActivity.startupActionPage(): PanelPage {
    val current = Startup.action(this) ?: KeyAction.CoreHome
    fun choose(action: KeyAction) { Startup.set(this, action = action); panel.back() }
    val items = buildList {
        listOf(KeyAction.CoreHome, KeyAction.QuickSettings).forEach { a -> add(PanelItem(actionLabel(a), selected = current == a) { choose(a) }) }
        TvInputs.hdmi(this@startupActionPage).forEachIndexed { i, input ->
            val a = KeyAction.Input(input.id)
            add(PanelItem(TvInputs.cecDevice(input) ?: input.label, meta = input.label, selected = current == a,
                section = getString(R.string.row_inputs).takeIf { i == 0 }) { choose(a) })
        }
        apps.sortedBy { it.label.lowercase(Locale.getDefault()) }.forEachIndexed { i, app ->
            val a = KeyAction.OpenApp(app.packageName)
            add(PanelItem(app.label, art = app.art, selected = current == a,
                section = getString(R.string.row_all_apps).takeIf { i == 0 }) { choose(a) })
        }
    }
    return page(getString(R.string.startup_open), items)
}

internal fun LauncherActivity.remotePage(): PanelPage {
    val s = state.settings
    val items = buildList {
        val keys = Bridge.keys(this@remotePage)
        fun openAccessibility() = try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }
        when (keys) {
            Bridge.Keys.MISSING -> add(PanelItem(getString(R.string.addon_install), meta = getString(R.string.addon_install_meta)) { startAddon() })
            Bridge.Keys.OFF -> add(PanelItem(getString(R.string.remote_service_off), meta = getString(R.string.remote_service_off_meta)) { openAccessibility() })
            Bridge.Keys.RESTRICTED -> add(PanelItem(getString(R.string.remote_service_restricted), meta = getString(R.string.remote_service_restricted_meta)) {
                try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + Bridge.addonPackage(this@remotePage)))) } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }
            })
            Bridge.Keys.STOPPED -> add(PanelItem(getString(R.string.remote_service_stopped), meta = getString(R.string.remote_service_stopped_meta)) { openAccessibility() })
            Bridge.Keys.PARKED -> add(PanelItem(getString(R.string.keys_parked_title), meta = getString(R.string.keys_parked_meta)) { openAccessibility() })
            Bridge.Keys.STALLED -> add(PanelItem(getString(R.string.remote_service_stalled), meta = getString(R.string.remote_service_stalled_meta)) {
                if (Bridge.canWriteSecure(this@remotePage) && Bridge.keepKeysOn(this@remotePage)) {
                    toast(getString(R.string.hold_fixing))
                    HomeHold.checkAsync(this@remotePage, "remote", poke = this@remotePage::pokeKeys) { runOnUiThread { if (panel.isOpen) panel.refresh() } }
                } else openAccessibility()
            })
            Bridge.Keys.ON -> {}
        }
        if (keys != Bridge.Keys.MISSING) {
            add(toggle(getString(R.string.keys_auto_park), KeysPark.auto(this@remotePage), getString(R.string.keys_auto_park_meta)) { v ->
                KeysPark.setAuto(this@remotePage, v)
                if (!v && KeysPark.parked(this@remotePage)) KeysPark.unpark(this@remotePage)
                panel.refresh()
            })
            if (Bridge.canWriteSecure(this@remotePage)) {
                add(toggle(getString(R.string.keep_keys_on), Bridge.keepKeysOn(this@remotePage), getString(R.string.keep_keys_on_meta)) { v ->
                    Bridge.setKeepKeysOn(this@remotePage, v); panel.refresh()
                })
            } else {
                add(PanelItem(getString(R.string.keep_keys_on), meta = getString(R.string.keep_keys_grant_meta, packageName),
                    value = getString(R.string.keep_keys_needs)) {})
            }
        }
        val other = OnlyHome.otherHome(this@remotePage, packageName)
        val homeMeta = other?.let { getString(R.string.setting_home_button_other, try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(it, 0)).toString() } catch (_: Exception) { appLabel(it) }) } ?: getString(R.string.setting_home_button_meta)
        add(toggle(getString(R.string.setting_home_button), s.homeButton, homeMeta, default = HomeSettings().homeButton) { v -> updateSettings { it.copy(homeButton = v) } })
        for (code in KeyRemap.keys(this@remotePage)) {
            val inApps = KeyRemap.apps(this@remotePage, code).size
            val summary = (listOf(pressSummary(code, null)) +
                listOfNotNull(inApps.takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.remote_in_apps, it, it) }))
                .filter { it.isNotEmpty() }.joinToString(" \u00B7 ")
            add(PanelItem(KeyRemap.keyName(code), meta = summary, kind = ItemKind.NAV) { panel.push { buttonPage(code) } })
        }
        add(PanelItem(getString(R.string.remote_add), meta = getString(R.string.remote_add_meta), kind = ItemKind.NAV) { panel.push { learnPage() } })
    }
    return page(getString(R.string.group_remote), items, body = getString(R.string.remote_body))
}

/** Waits for the next remote button. D-pad and OK still move; Back cancels. */
internal fun LauncherActivity.learnPage(): PanelPage {
    KeyRemap.learner = { event -> runOnUiThread { learned(event.keyCode) } }
    // With the add-on's key service on, it sees the press first and sends it back over the bridge.
    Bridge.setLearning(this, true)
    return page(getString(R.string.remote_learn_title), listOf(
        PanelItem(getString(R.string.remote_learn_cancel)) { panel.back() },
    ), body = getString(R.string.remote_learn_body))
}

/** The panel stops waiting for a button, here and in the add-on's key service. */
internal fun LauncherActivity.stopLearning() {
    if (KeyRemap.learner != null) Bridge.setLearning(this, false)
    KeyRemap.learner = null
}

internal fun LauncherActivity.learned(keyCode: Int) {
    if (KeyRemap.learner == null) return
    stopLearning()
    if (!panel.isOpen) return
    panel.back()
    panel.push { buttonPage(keyCode) }
}

/** "Press: Netflix · Hold: Quick settings" for the mappings of [keyCode] in exactly [app]'s scope. */
internal fun LauncherActivity.pressSummary(keyCode: Int, app: String?): String = listOfNotNull(
    KeyRemap.find(this, keyCode, Press.SHORT, app, exact = true)?.let { getString(R.string.remote_summary_press, actionLabel(it)) },
    KeyRemap.find(this, keyCode, Press.DOUBLE, app, exact = true)?.let { getString(R.string.remote_summary_double, actionLabel(it)) },
    KeyRemap.find(this, keyCode, Press.LONG, app, exact = true)?.let { getString(R.string.remote_summary_hold, actionLabel(it)) },
).joinToString(" \u00B7 ")

internal fun LauncherActivity.appLabel(pkg: String) = apps.firstOrNull { it.packageName == pkg }?.label ?: pkg

/**
 * One button: its press, double press and hold everywhere, or with [app] only while that app
 * is in front (where an app's own mapping wins and an unset press falls back to everywhere).
 */
internal fun LauncherActivity.buttonPage(keyCode: Int, app: String? = null): PanelPage {
    fun get(p: Press) = KeyRemap.find(this, keyCode, p, app, exact = true)
    val short = get(Press.SHORT)
    val long = get(Press.LONG)
    val double = get(Press.DOUBLE)
    // Back, Home and the gear keep their normal short press while a hold is set; other buttons cannot be replayed.
    val keepsNormal = keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_HOME ||
        keyCode == KeyEvent.KEYCODE_SETTINGS || keyCode == KeyEvent.KEYCODE_BUTTON_6
    val fallback = if (app == null) null else getString(R.string.remote_action_everywhere)
    fun value(a: KeyAction?) = if (a == null && fallback != null) fallback else actionLabel(a)
    val items = buildList {
        add(PanelItem(getString(R.string.remote_press), value = value(short),
            meta = if (app == null && short == null && (long != null || double != null) && !keepsNormal) getString(R.string.remote_press_lost) else null) {
            panel.push { actionPage(keyCode, Press.SHORT, app) }
        })
        add(PanelItem(getString(R.string.remote_double), value = value(double), meta = getString(R.string.remote_double_meta)) {
            panel.push { actionPage(keyCode, Press.DOUBLE, app) }
        })
        add(PanelItem(getString(R.string.remote_hold), value = value(long), meta = getString(R.string.remote_hold_meta)) {
            panel.push { actionPage(keyCode, Press.LONG, app) }
        })
        if (app == null) {
            val section = getString(R.string.remote_section_apps)
            KeyRemap.apps(this@buttonPage, keyCode).sortedBy { appLabel(it).lowercase(Locale.getDefault()) }.forEachIndexed { i, pkg ->
                add(PanelItem(appLabel(pkg), meta = pressSummary(keyCode, pkg), kind = ItemKind.NAV,
                    art = apps.firstOrNull { it.packageName == pkg }?.art, section = if (i == 0) section else null) {
                    panel.push { buttonPage(keyCode, pkg) }
                })
            }
            add(PanelItem(getString(R.string.remote_add_app), meta = getString(R.string.remote_add_app_meta), kind = ItemKind.NAV,
                section = if (KeyRemap.apps(this@buttonPage, keyCode).isEmpty()) section else null) {
                panel.push { remoteAppPickPage(keyCode) }
            })
        }
        add(PanelItem(getString(if (app == null) R.string.remote_reset_button else R.string.remote_reset_app)) {
            if (app == null) KeyRemap.apps(this@buttonPage, keyCode).forEach { KeyRemap.reset(this@buttonPage, keyCode, it) }
            KeyRemap.reset(this@buttonPage, keyCode, app)
            panel.back()
        })
    }
    return if (app == null) page(KeyRemap.keyName(keyCode), items, body = getString(R.string.remote_button_body))
    else PanelPage(eyebrow = KeyRemap.keyName(keyCode).uppercase(Locale.getDefault()), title = getString(R.string.remote_in_app, appLabel(app)),
        items = items, body = getString(R.string.remote_app_body, appLabel(app)))
}

/** Picks the app whose own mappings [keyCode] gets. */
internal fun LauncherActivity.remoteAppPickPage(keyCode: Int): PanelPage {
    val have = KeyRemap.apps(this, keyCode).toSet()
    val items = apps.filterNot { it.packageName in have || it.packageName == packageName }
        .sortedBy { it.label.lowercase(Locale.getDefault()) }
        .map { app -> PanelItem(app.label, art = app.art) { panel.back(); panel.push { buttonPage(keyCode, app.packageName) } } }
    return PanelPage(eyebrow = KeyRemap.keyName(keyCode).uppercase(Locale.getDefault()), title = getString(R.string.remote_add_app), items = items)
}

internal fun LauncherActivity.actionPage(keyCode: Int, press: Press, app: String? = null): PanelPage {
    val current = KeyRemap.find(this, keyCode, press, app, exact = true)
    fun choose(action: KeyAction?) {
        KeyRemap.set(this, keyCode, press, action, app)
        panel.back()
    }
    val items = buildList {
        add(PanelItem(getString(if (app == null) R.string.remote_action_normal else R.string.remote_action_everywhere), selected = current == null) { choose(null) })
        KeyAction.SIMPLE.filter { it != KeyAction.RecentApps || KeyRemap.systemRecents(this@actionPage) || current == it }.forEach { action -> add(PanelItem(actionLabel(action), selected = current == action) { choose(action) }) }
        TvInputs.hdmi(this@actionPage).forEach { input ->
            val action = KeyAction.Input(input.id)
            add(PanelItem(TvInputs.cecDevice(input) ?: input.label, meta = input.label, selected = current == action) { choose(action) })
        }
        apps.sortedBy { it.label.lowercase(Locale.getDefault()) }.forEach { a ->
            val action = KeyAction.OpenApp(a.packageName)
            add(PanelItem(a.label, art = a.art, selected = current == action) { choose(action) })
        }
    }
    val title = getString(when (press) { Press.SHORT -> R.string.remote_press; Press.LONG -> R.string.remote_hold; Press.DOUBLE -> R.string.remote_double })
    val eyebrow = KeyRemap.keyName(keyCode) + (app?.let { " \u00B7 " + appLabel(it) } ?: "")
    return PanelPage(eyebrow = eyebrow.uppercase(Locale.getDefault()), title = title, items = items)
}

internal fun LauncherActivity.actionLabel(action: KeyAction?): String = when (action) {
    null -> getString(R.string.remote_action_normal)
    KeyAction.Nothing -> getString(R.string.remote_action_nothing)
    KeyAction.CoreHome -> getString(R.string.remote_action_home)
    KeyAction.QuickSettings -> getString(R.string.qs_title)
    KeyAction.Customise -> getString(R.string.customise_title)
    KeyAction.AppSwitcher -> getString(R.string.switcher_title)
    KeyAction.LiveGuide -> getString(R.string.live_title)
    KeyAction.Back -> getString(R.string.remote_action_back)
    KeyAction.RecentApps -> getString(R.string.remote_action_recents)
    KeyAction.Notifications -> getString(R.string.remote_action_notifications)
    KeyAction.PlayPause -> getString(R.string.remote_action_playpause)
    KeyAction.Mute -> getString(R.string.remote_action_mute)
    is KeyAction.OpenApp -> apps.firstOrNull { it.packageName == action.packageName }?.label ?: action.packageName
    is KeyAction.Input -> TvInputs.hdmi(this).firstOrNull { it.id == action.id }?.let { it.device ?: it.label } ?: getString(R.string.row_inputs)
    else -> ""
}
