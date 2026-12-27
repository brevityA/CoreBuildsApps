package tv.corebuilds.launcher

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.ViewGroup
import tv.corebuilds.launcher.LauncherActivity.Companion.ASKED_FILE
import tv.corebuilds.launcher.LauncherActivity.Companion.KEY_LISTINGS_ASKED
import tv.corebuilds.launcher.LauncherActivity.Companion.REQUEST_LISTINGS
import tv.corebuilds.launcher.LauncherActivity.Companion.UNDO_FILES

// Make it yours, and the first-run setup.
// Part of [LauncherActivity], which holds the state these pages show and change.

// ---------------------------------------------------------------- make it yours

/** Four questions on the setup screen; each answer applies at once and moves on. */
internal fun LauncherActivity.openMakeItYours() {
    if (panel.isOpen) panel.close()
    if (quick.isOpen) quick.close()
    shelves.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    topBar.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    yoursSnapshot = SettingsSnapshot.take(applicationContext, UNDO_FILES)
    yoursBefore = state.settings
    yoursWallpaper = false
    setup.onFinish = { yoursFinished() }
    setup.open(listOf(this@openMakeItYours::yoursUse, this@openMakeItYours::yoursBusy, this@openMakeItYours::yoursMoves, this@openMakeItYours::yoursBehind), focusSelected = true)
}

internal fun LauncherActivity.yoursFinished() {
    setup.onFinish = { setupFinished() }
    shelves.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
    topBar.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
    val before = yoursBefore ?: return
    yoursBefore = null
    val changed = before != state.settings
    // The four answers are one step for Undo.
    yoursSnapshot?.let { undo.record(it, SettingsSnapshot.take(applicationContext, UNDO_FILES), getString(R.string.yours_title)) }
    yoursSnapshot = null
    if (yoursWallpaper && state.settings.backdrop == Backdrop.WALLPAPER) {
        openCustomise()
        panel.push { backgroundGroupPage() }
        panel.push { wallpaperPage() }
    } else {
        goToTop()
        if (changed) toast(getString(R.string.yours_done))
    }
}

internal fun <T> LauncherActivity.yoursStep(title: Int, body: Int, answers: List<T>, apply: (HomeSettings, T) -> HomeSettings,
                          label: (T) -> Pair<Int, Int>, picked: (T) -> Unit = {}): SetupStep {
    val now = MakeItYours.current(state.settings, answers, apply)
    return SetupStep(
        eyebrow = getString(R.string.yours_title),
        title = getString(title),
        body = getString(body),
        choices = answers.map { a ->
            val (t, m) = label(a)
            SetupChoice(getString(t), getString(m), selected = a == now) {
                updateSettings { s -> apply(s, a) }
                picked(a)
                setup.next()
            }
        } + SetupChoice(getString(R.string.yours_keep), getString(R.string.yours_keep_meta), primary = true) { setup.next() },
    )
}

internal fun LauncherActivity.yoursUse() = yoursStep(R.string.yours_use_title, R.string.yours_use_body, MakeItYours.Use.entries, MakeItYours::apply, { u ->
    when (u) {
        MakeItYours.Use.APPS -> R.string.yours_use_apps to R.string.yours_use_apps_meta
        MakeItYours.Use.LIVE -> R.string.yours_use_live to R.string.yours_use_live_meta
        MakeItYours.Use.GAMES -> R.string.yours_use_games to R.string.yours_use_games_meta
        MakeItYours.Use.MIXED -> R.string.yours_use_mixed to R.string.yours_use_mixed_meta
    }
})

internal fun LauncherActivity.yoursBusy() = yoursStep(R.string.yours_busy_title, R.string.yours_busy_body, MakeItYours.Busy.entries, MakeItYours::apply, { b ->
    when (b) {
        MakeItYours.Busy.CALM -> R.string.yours_busy_calm to R.string.yours_busy_calm_meta
        MakeItYours.Busy.BALANCED -> R.string.yours_busy_balanced to R.string.yours_busy_balanced_meta
        MakeItYours.Busy.FULL -> R.string.yours_busy_full to R.string.yours_busy_full_meta
    }
})

internal fun LauncherActivity.yoursMoves() = yoursStep(R.string.yours_moves_title, R.string.yours_moves_body, MakeItYours.Moves.entries, MakeItYours::apply, { m ->
    when (m) {
        MakeItYours.Moves.LIVELY -> R.string.yours_moves_lively to R.string.yours_moves_lively_meta
        MakeItYours.Moves.SMOOTH -> R.string.yours_moves_smooth to R.string.yours_moves_smooth_meta
        MakeItYours.Moves.QUICK -> R.string.yours_moves_quick to R.string.yours_moves_quick_meta
        MakeItYours.Moves.STILL -> R.string.yours_moves_still to R.string.yours_moves_still_meta
    }
})

internal fun LauncherActivity.yoursBehind() = yoursStep(R.string.yours_behind_title, R.string.yours_behind_body, MakeItYours.Behind.entries, MakeItYours::apply, { b ->
    when (b) {
        MakeItYours.Behind.ARTWORK -> R.string.yours_behind_artwork to R.string.yours_behind_artwork_meta
        MakeItYours.Behind.GLOW -> R.string.yours_behind_glow to R.string.yours_behind_glow_meta
        MakeItYours.Behind.PLAIN -> R.string.yours_behind_plain to R.string.yours_behind_plain_meta
        MakeItYours.Behind.WALLPAPER -> R.string.yours_behind_wallpaper to R.string.yours_behind_wallpaper_meta
    }
}, picked = { yoursWallpaper = it == MakeItYours.Behind.WALLPAPER })

// ---------------------------------------------------------------- first-run setup

internal fun LauncherActivity.openSetup(start: Int = 0, focusSelected: Boolean = false) {
    if (panel.isOpen) panel.close()
    if (quick.isOpen) quick.close()
    shelves.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    topBar.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    favouritesAfterSetup = false
    yoursWallpaper = false
    setup.onFinish = { setupFinished() }
    // Simple or Full first. Full: Make it yours' four questions; Look and Layout then fine-tune
    // what they set, and profiles made next start from all of it. Simple skips those.
    val fullOnly = listOf(this@openSetup::yoursUse, this@openSetup::yoursBusy, this@openSetup::yoursMoves, this@openSetup::yoursBehind, this@openSetup::setupLook, this@openSetup::setupLayout, this@openSetup::setupWho)
    val steps = listOf(this@openSetup::setupWelcome, this@openSetup::setupHowMuch) + fullOnly + listOf(this@openSetup::setupConnect, this@openSetup::setupTidy, this@openSetup::setupTour)
    setup.open(steps, start, focusSelected, skip = { i -> state.settings.simple && i in 2 until 2 + fullOnly.size })
}

internal fun LauncherActivity.openWhatsNew() {
    if (panel.isOpen) panel.close()
    if (quick.isOpen) quick.close()
    shelves.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    topBar.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    whatsNewOpen = true
    setup.onFinish = { whatsNewFinished() }
    setup.open(listOf(this@openWhatsNew::whatsNewIntro, this@openWhatsNew::setupWho, this@openWhatsNew::setupTidy), 0, focusSelected = false)
}

internal fun LauncherActivity.whatsNewFinished() {
    whatsNewOpen = false
    Setup.markSeenNew(applicationContext)
    setup.onFinish = { setupFinished() }
    shelves.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
    topBar.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
    goToTop()
}

internal fun LauncherActivity.whatsNewIntro() = SetupStep(
    eyebrow = getString(R.string.new_eyebrow),
    title = getString(R.string.new_title),
    body = getString(R.string.new_body),
    features = listOf(
        R.string.feat_profiles to R.string.feat_profiles_where,
        R.string.feat_undo to R.string.feat_undo_where,
        R.string.feat_tidy to R.string.feat_tidy_where,
    ).map { (t, w) -> SetupFeature(getString(t), getString(w)) },
    wide = true,
    choices = listOf(
        SetupChoice(getString(R.string.new_show), primary = true) { setup.next() },
        SetupChoice(getString(R.string.new_later), getString(R.string.new_later_meta)) { setup.finish() },
    ),
)

/** Who watches: just one person, or a profile each (the top bar's profile button appears). */
internal fun LauncherActivity.setupWho(): SetupStep {
    val all = Profiles.list(this)
    fun addSomeone() = askRowName(null, R.string.setup_who_add_title, R.string.setup_who_add_title, R.string.profile_name_hint, R.string.profile_name_default) { name ->
        if (Profiles.add(applicationContext, name, copyCurrent = true, firstName = getString(R.string.profile_first_name)) == null)
            toast(getString(R.string.profiles_full, Profiles.MAX))
        updateProfileButton(); setup.refresh()
    }
    val choices = if (all.size < 2) listOf(
        SetupChoice(getString(R.string.setup_who_me), getString(R.string.setup_who_me_meta), primary = true) { setup.next() },
        SetupChoice(getString(R.string.setup_who_few), getString(R.string.setup_who_few_meta)) {
            // Your own name first (the set-up made so far becomes yours), then the next person's.
            askRowName(null, R.string.setup_who_you_title, R.string.setup_who_you_title, R.string.profile_name_hint, R.string.profile_first_name) { you ->
                // Asked again after a cancelled second name: the one profile takes the new name.
                Profiles.ensureFirst(applicationContext, you).let { if (it.name != Profiles.cleanName(you)) Profiles.rename(applicationContext, it.id, you) }
                addSomeone()
            }
        },
    ) else all.map { p ->
        SetupChoice(p.name, if (p.id == Profiles.active(this)?.id) getString(R.string.profile_in_use) else null, selected = p.id == Profiles.active(this)?.id) { }
    } + listOfNotNull(
        if (all.size < Profiles.MAX) SetupChoice(getString(R.string.setup_who_another)) { addSomeone() } else null,
        SetupChoice(getString(R.string.setup_next), getString(R.string.setup_who_later), primary = true) { setup.next() },
    )
    return SetupStep(eyebrow = getString(R.string.setup_who_eyebrow), title = getString(R.string.setup_who_title),
        body = getString(R.string.setup_who_body), choices = choices)
}

/** Free memory when idle: on or off, and how long Home waits untouched. */
internal fun LauncherActivity.setupTidy(): SetupStep {
    val on = IdleTidy.on(this)
    val wait = IdleTidy.waitMinutes(this)
    val adb = SelfAdb.trusted(this)
    val choices = listOfNotNull(
        SetupChoice(getString(R.string.tidy_on), getString(if (adb) R.string.tidy_on_meta else R.string.tidy_on_meta_no_adb),
            getString(if (on) R.string.setup_status_on else R.string.setup_status_off), on) {
            IdleTidy.setOn(applicationContext, !on); armIdleTidy(); setup.refresh()
        },
        if (on) SetupChoice(getString(R.string.tidy_wait), getString(R.string.setup_tidy_wait_meta), tidyWaitLabel(wait), true) {
            IdleTidy.setWaitMinutes(applicationContext, IdleTidy.WAITS[(IdleTidy.WAITS.indexOf(wait) + 1) % IdleTidy.WAITS.size]); armIdleTidy(); setup.refresh()
        } else null,
        SetupChoice(getString(R.string.setup_next), primary = true) { setup.next() },
    )
    return SetupStep(eyebrow = getString(R.string.setup_tidy_eyebrow), title = getString(R.string.tidy_title),
        body = getString(R.string.tidy_body), choices = choices)
}

/**
 * An install from before sections with an app giving it several rows is asked, once, whether to gather
 * them. Only on a Home nobody has touched since Core started: never over something being done.
 */
internal fun LauncherActivity.maybeOfferSections() {
    if (state.settings.appSections || !loaded || userInteracted || paused || setupDue || setup.isOpen || panel.isOpen || quick.isOpen || updatePrompt.isOpen) return
    if (!Setup.done(this) || !Setup.seenNew(this) || Setup.sectionsOffered(this)) return
    val app = channels.filter { it.fromFeed || it.liveOf != null }.groupBy { it.packageName }.values.firstOrNull { it.size >= 2 }?.first() ?: return
    val name = apps.firstOrNull { it.packageName == app.packageName }?.label ?: return
    Setup.markSectionsOffered(applicationContext)
    shelves.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    topBar.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    whatsNewOpen = true
    setup.onFinish = { whatsNewFinished() }
    setup.open(listOf({
        SetupStep(eyebrow = getString(R.string.new_eyebrow), title = getString(R.string.sections_offer_title, name), body = getString(R.string.sections_offer_body, name),
            choices = listOf(
                SetupChoice(getString(R.string.sections_offer_yes), getString(R.string.sections_offer_yes_meta), primary = true) {
                    setAppSections(true, undoLabel = getString(R.string.setting_app_sections)); setup.finish()
                },
                SetupChoice(getString(R.string.sections_offer_no), getString(R.string.sections_offer_no_meta)) { setup.finish() },
            ))
    }), 0, focusSelected = false)
}

internal fun LauncherActivity.setupFinished() {
    // The first setup only, never one run again: an update leaves a Home's rows as they were.
    val first = !Setup.done(applicationContext)
    Setup.markDone(applicationContext)
    if (first) setAppSections(true)
    // Setup now holds everything What's new would show.
    Setup.markSeenNew(applicationContext)
    // Setup offered TV listings as its own choice (or was skipped): Core does not ask again by itself.
    // Turning Continue watching back on in Customise is the way to be asked.
    getSharedPreferences(ASKED_FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY_LISTINGS_ASKED, true).apply()
    shelves.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
    topBar.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
    val wallpaper = yoursWallpaper && state.settings.backdrop == Backdrop.WALLPAPER
    yoursWallpaper = false
    when {
        favouritesAfterSetup -> openFavouritesPicker(asRoot = true)
        // "A wallpaper" was the answer behind Home: its picker opens now.
        wallpaper -> { openCustomise(); panel.push { backgroundGroupPage() }; panel.push { wallpaperPage() } }
        else -> goToTop()
    }
    // A version found while setup was open: offer it now, not at the next visit.
    if (!favouritesAfterSetup) Updates.checkQuietly(this) { offer -> promptUpdate(offer) }
}

/** Simple (a plain Home, the essential settings) or Full (every question). Either can change later in Customise. */
internal fun LauncherActivity.setupHowMuch() = SetupStep(
    eyebrow = getString(R.string.setup_welcome_eyebrow),
    title = getString(R.string.simple_setup_title),
    body = getString(R.string.simple_setup_body),
    choices = listOf(
        SetupChoice(getString(R.string.simple_setup_full), getString(R.string.simple_setup_full_meta), primary = true, selected = !state.settings.simple) {
            if (state.settings.simple) updateSettings { Simple.leave(it) }
            setup.next()
        },
        SetupChoice(getString(R.string.simple_setup_simple), getString(R.string.simple_setup_simple_meta), selected = state.settings.simple) {
            updateSettings { Simple.apply(it) }
            setup.next()
        },
    ),
)

internal fun LauncherActivity.setupWelcome() = SetupStep(
    eyebrow = getString(R.string.setup_welcome_eyebrow),
    title = getString(R.string.setup_welcome_title),
    body = getString(R.string.setup_welcome_body),
    choices = listOf(
        SetupChoice(getString(R.string.setup_start), getString(R.string.setup_start_meta), primary = true) { setup.next() },
        SetupChoice(getString(R.string.setup_skip), getString(R.string.setup_skip_meta)) { setup.finish() },
    ),
)

internal fun LauncherActivity.setupLook(): SetupStep {
    val current = state.settings.theme
    return SetupStep(
        eyebrow = getString(R.string.setup_look_eyebrow),
        title = getString(R.string.setup_look_title),
        body = getString(R.string.setup_look_body),
        choices = LauncherTheme.entries.map { theme ->
            SetupChoice(themeLabel(theme), themeMeta(theme), selected = theme == current) {
                updateSettings { withLook(it, theme) }
                setup.refresh()
            }
        } + SetupChoice(getString(R.string.setup_next), primary = true) { setup.next() },
    )
}

/** The Home layout, chosen as the look is: each choice applies at once and shows behind setup. */
internal fun LauncherActivity.setupLayout(): SetupStep {
    val current = state.settings.homeLayout
    return SetupStep(
        eyebrow = getString(R.string.setup_look_eyebrow),
        title = getString(R.string.setup_layout_title),
        body = getString(R.string.setup_layout_body),
        choices = HomeLayout.entries.map { l ->
            SetupChoice(homeLayoutLabel(l), homeLayoutMeta(l), selected = l == current) {
                updateSettings { it.copy(homeLayout = l) }
                setup.refresh()
            }
        } + SetupChoice(getString(R.string.setup_next), primary = true) { setup.next() },
    )
}

/**
 * Whether Android's Home role is Core's: what the adb command sets. Google TV's own launcher
 * can still answer the Home button above the role holder, which [isHomeApp] reports.
 */
internal fun LauncherActivity.holdsHomeRole(): Boolean = AdbCommands.holdsHomeRole(this)

internal fun LauncherActivity.isHomeApp(): Boolean = try {
    packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
        ?.activityInfo?.packageName == packageName
} catch (_: Exception) { false }

internal fun LauncherActivity.notificationAccess(): Boolean = Bridge.mediaOn(this)

internal fun LauncherActivity.setupConnect(): SetupStep {
    val on = getString(R.string.setup_status_on)
    val off = getString(R.string.setup_status_off)
    fun status(v: Boolean) = if (v) on else off
    val keysState = Bridge.keys(this)
    val keys = keysState == Bridge.Keys.ON
    // Google TV can keep its own launcher even after Core is chosen as Home; then
    // Core Keys opening Core in its place is what makes Core the Home screen.
    val home = isHomeApp() || (keys && state.settings.homeButton && OnlyHome.otherHome(this, packageName) == null)
    val watch = WatchNext.granted(this)
    val media = notificationAccess()
    val addon = Bridge.addonInstalled(this)
    val needs = getString(R.string.setup_addon_meta)
    val choices = mutableListOf(
        SetupChoice(getString(R.string.setup_home), getString(R.string.setup_home_meta), status(home), home) { openHomeSettings() },
        SetupChoice(getString(R.string.setup_watch), getString(R.string.setup_watch_meta), status(watch), watch) {
            if (!watch) try { requestPermissions(arrayOf(WatchNext.PERMISSION), REQUEST_LISTINGS) } catch (_: Exception) { }
        },
        SetupChoice(getString(R.string.setup_keys), when {
            !addon -> needs
            keysState == Bridge.Keys.STOPPED -> getString(R.string.remote_service_stopped_meta)
            keysState == Bridge.Keys.STALLED -> getString(R.string.remote_service_stalled_meta)
            keysState == Bridge.Keys.RESTRICTED -> getString(R.string.remote_service_restricted_meta)
            else -> getString(R.string.setup_keys_meta)
        }, when (keysState) {
            Bridge.Keys.STOPPED -> getString(R.string.setup_status_stopped)
            Bridge.Keys.STALLED -> getString(R.string.setup_status_stalled)
            Bridge.Keys.RESTRICTED -> getString(R.string.setup_status_blocked)
            else -> status(keys)
        }, keys) {
            if (!addon) startAddon()
            else if (keysState == Bridge.Keys.RESTRICTED) try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + Bridge.addonPackage(this))))
            } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }
            else try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }
        },
        SetupChoice(getString(R.string.setup_media), if (addon) getString(R.string.setup_media_meta) else needs, status(media), media) {
            if (!addon) startAddon()
            else try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (_: ActivityNotFoundException) { toast(getString(R.string.qs_unavailable)) }
        },
    )
    // adb commands with no computer: pair once, Core runs them itself. It switches on
    // the others, so it leads the list until it is done, then drops below them.
    val adbDone = AdbCommands.list(this).all { it.done }
    // Pairing came with Android 11; before it the TV asks "Allow debugging?" once ADB debugging is on.
    val pairs = android.os.Build.VERSION.SDK_INT >= 30
    val adb = SetupChoice(getString(R.string.setup_adb), getString(if (pairs) R.string.setup_adb_meta else R.string.adb_turn_on), status(adbDone), adbDone) {
        if (pairs) pairNext() else runMissingCommands()
    }
    if (adbDone) choices += adb else choices.add(0, adb)
    if (Updates.available(this)) {
        val can = Updates.canInstall(this)
        choices += SetupChoice(getString(R.string.setup_updates), getString(R.string.setup_updates_meta), status(can), can) {
            Updates.openInstallPermission(this)
        }
    }
    choices += SetupChoice(getString(R.string.setup_next), getString(R.string.setup_connect_later), primary = true) { setup.next() }
    return SetupStep(
        eyebrow = getString(R.string.setup_connect_eyebrow),
        title = getString(R.string.setup_connect_title),
        body = getString(R.string.setup_connect_body),
        choices = choices,
    )
}

internal fun LauncherActivity.setupTour() = SetupStep(
    eyebrow = getString(R.string.setup_tour_eyebrow),
    title = getString(R.string.setup_tour_title),
    body = getString(R.string.setup_tour_body),
    features = listOf(
        R.string.feat_looks to R.string.feat_looks_where,
        R.string.feat_background to R.string.feat_background_where,
        R.string.feat_watch to R.string.feat_watch_where,
        R.string.feat_rows to R.string.feat_rows_where,
        R.string.feat_hold to R.string.feat_hold_where,
        R.string.feat_widgets to R.string.feat_widgets_where,
        R.string.feat_move to R.string.feat_move_where,
        R.string.feat_qs to R.string.feat_qs_where,
        R.string.feat_remote to R.string.feat_remote_where,
        R.string.feat_inputs to R.string.feat_inputs_where,
        R.string.feat_top to R.string.feat_top_where,
        R.string.feat_backup to R.string.feat_backup_where,
        R.string.feat_opening to R.string.feat_opening_where,
        R.string.feat_search to R.string.feat_search_where,
        R.string.feat_app_page to R.string.feat_app_page_where,
        R.string.feat_menu to R.string.feat_menu_where,
        R.string.feat_undo to R.string.feat_undo_where,
        R.string.feat_profiles to R.string.feat_profiles_where,
        R.string.feat_tidy to R.string.feat_tidy_where,
    ).map { (t, w) -> SetupFeature(getString(t), getString(w)) },
    wide = true,
    // With no favourites the first row is only an Add card, so picking them comes first.
    choices = if (state.favourites.isEmpty()) listOf(
        SetupChoice(getString(R.string.setup_pick_favourites), primary = true) { favouritesAfterSetup = true; setup.finish() },
        SetupChoice(getString(R.string.setup_finish)) { setup.finish() },
    ) else listOf(
        SetupChoice(getString(R.string.setup_finish), primary = true) { setup.finish() },
        SetupChoice(getString(R.string.setup_pick_favourites)) { favouritesAfterSetup = true; setup.finish() },
    ),
)
