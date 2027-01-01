package tv.corebuilds.iconpack

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.SwitchCompat
import java.io.File
import java.util.Locale
import tv.projectivy.plugin.wallpaperprovider.api.WallpaperProviderContract

/**
 * The stored settings that change what the app does, two launcher tools, and
 * the door to the FAQ.
 *
 * Every row here is wired to a reader: update checks gate [UpdateChecker],
 * reduce motion gates the chip animation in [ChipAdapter], AMOLED chrome
 * repaints the window, and the cache row deletes the directory
 * [WallpaperDownloader.cacheDir] actually writes to. Rows that could only ever
 * store a preference nobody consults were left out of the design rather than
 * shipped inert. The LAUNCHER and HELP rows are actions rather than stored
 * settings, and they earn their place the same way: refresh re-fires the
 * detected launcher's apply contract through [ApplyIconPack], app info opens
 * the system details page where a force stop clears a bitmap cache re-applying
 * cannot reach, and the help row opens [FaqActivity]. All three read their
 * target from detection rather than assumption, and each says plainly when it
 * found nothing to act on.
 *
 * TV focus model: the whole row is the focusable target, not the switch inside
 * it. A SwitchCompat that takes focus separately means two D-pad stops per
 * setting and a thumb that moves without the row looking selected, so the
 * switches here are display-only (`focusable=false`, `clickable=false`) and
 * the row's click drives them.
 *
 * Changing the chrome setting calls [recreate] — the window background is set
 * during onCreate and there is no sane way to repaint a live window's system
 * bars without it.
 *
 * That used to carry the line "the recreate is why this screen keeps no scroll
 * state worth preserving", which stopped being true when the rows moved into a
 * ScrollView. Scroll position and focus survive the recreate anyway, without
 * anything here: [recreate] runs the normal save path, `set_scroll` and every
 * row have ids, ScrollView saves its own scroll offset, and the window restores
 * the focused view by id. Nothing was added to re-implement what the platform
 * already does; the claim was simply wrong and is removed. What the recreate
 * does still cost is a visible rebuild of the window, which is not worth the
 * fragility of repainting a live one.
 */
class SettingsActivity : TvActivity() {

    private lateinit var updateSwitch: SwitchCompat
    private lateinit var motionSwitch: SwitchCompat
    private lateinit var amoledSwitch: SwitchCompat
    private lateinit var bannerSwitch: SwitchCompat
    private lateinit var cacheSize: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        Prefs.applyChrome(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        updateSwitch = findViewById(R.id.set_updates_switch)
        motionSwitch = findViewById(R.id.set_motion_switch)
        amoledSwitch = findViewById(R.id.set_amoled_switch)
        bannerSwitch = findViewById(R.id.set_banner_switch)
        cacheSize = findViewById(R.id.set_cache_size)

        updateSwitch.isChecked = Prefs.updateChecks(this)
        motionSwitch.isChecked = Prefs.reduceMotion(this)
        amoledSwitch.isChecked = Prefs.amoled(this)
        bannerSwitch.isChecked = Prefs.pickerPrefersBanners(this)

        if (Distribution.PLAY) {
            // Google Play updates the Play build; it has no updater to switch.
            findViewById<android.view.View>(R.id.set_updates_row).visibility = android.view.View.GONE
            findViewById<TextView>(R.id.set_menu_updates).setText(R.string.settings_whatsnew_title)
        } else row(R.id.set_updates_row) {
            val next = !updateSwitch.isChecked
            updateSwitch.isChecked = next
            Prefs.set(this, Prefs.KEY_UPDATE_CHECKS, next)
        }

        row(R.id.set_motion_row) {
            val next = !motionSwitch.isChecked
            motionSwitch.isChecked = next
            Prefs.set(this, Prefs.KEY_REDUCE_MOTION, next)
            // This screen was inflated under the old setting: apply the new
            // one here too, so the next press already moves only the ring.
            val root = window.decorView
            if (next) TvActivity.dropFocusLift(root) else TvActivity.restoreFocusLift(root)
        }

        row(R.id.set_amoled_row) {
            val next = !amoledSwitch.isChecked
            amoledSwitch.isChecked = next
            Prefs.set(this, Prefs.KEY_AMOLED, next)
            recreate()
        }

        row(R.id.set_banner_row) {
            val next = !bannerSwitch.isChecked
            bannerSwitch.isChecked = next
            Prefs.set(this, Prefs.KEY_PICK_BANNERS, next)
            // Where there is a companion pack, the art style is also the
            // launcher's: re-apply now so the home screen follows the switch
            // (installing Core Builds Glyphs first if it is not there yet).
            if (GlyphsCompanion.supported()) refreshLauncher()
        }

        row(R.id.set_refresh_row) { refreshLauncher() }

        row(R.id.set_appinfo_row) { openLauncherInfo() }

        row(R.id.set_launchers_row) {
            startActivity(Intent(this, LauncherCompatActivity::class.java))
        }

        row(R.id.set_suite_row) {
            startActivity(Intent(this, SuiteActivity::class.java))
        }

        row(R.id.set_whatsnew_row) {
            startActivity(Intent(this, WhatsNewActivity::class.java))
        }

        row(R.id.set_audit_row) {
            startActivity(Intent(this, AuditorActivity::class.java))
        }

        row(R.id.set_faq_row) {
            startActivity(Intent(this, FaqActivity::class.java))
        }

        row(R.id.set_about_row) {
            startActivity(Intent(this, AboutActivity::class.java))
        }

        row(R.id.set_support_row) {
            startActivity(Intent(this, SupportActivity::class.java))
        }
        // Play's Payments policy: no route to a tip (see MainActivity). The
        // screen stays in the APK — Settings is the only way in, and this is
        // the row that would be it — but the Play build never shows the door.
        if (Distribution.PLAY) {
            findViewById<View>(R.id.set_support_row).visibility = View.GONE
        }

        bindGroups(savedInstanceState)

        // Core Builds Plus extras: Google Play only, and only once Plus is on
        // sale or owned. A locked row opens the Plus card (Plus.unlocked).
        if (Plus.shown(this)) {
            findViewById<View>(R.id.set_menu_plus).visibility = View.VISIBLE
            // Plus is sold through Play Billing, so this is not the tip door
            // above: on Play, SupportActivity renders the Plus card only.
            row(R.id.set_plus_row) {
                startActivity(Intent(this, SupportActivity::class.java))
            }
            row(R.id.set_rotate_row) {
                if (Plus.unlocked(this, Plus.Extra.LOOP)) {
                    Prefs.setLiveRotateHours(this, LoopRotation.nextHours(Prefs.liveRotateHours(this)))
                    showPlusRows()
                }
            }
            row(R.id.set_night_row) {
                if (Plus.unlocked(this, Plus.Extra.NIGHT)) {
                    // Only loops already on the TV: the engine never downloads.
                    val onTv = LiveLoop.LOOPS
                        .filter { LiveLoopDownloader.playable(this, it) != null }
                        .map { it.id }
                    if (onTv.isEmpty()) toast(getString(R.string.settings_night_none))
                    else Prefs.setNightLoopId(this, DayNight.nextNightLoop(Prefs.nightLoopId(this), onTv))
                    showPlusRows()
                }
            }
            row(R.id.set_hours_row) {
                if (Plus.unlocked(this, Plus.Extra.NIGHT)) {
                    Prefs.setNightWindow(this, (Prefs.nightWindow(this) + 1) % DayNight.WINDOWS.size)
                    // The hours also decide Projectivy's night walls.
                    wallsChanged()
                }
            }
            row(R.id.set_walls_row) {
                if (Plus.unlocked(this, Plus.Extra.PROJECTIVY)) {
                    Prefs.setWallsSource(this, ProjectivyWalls.nextSource(Prefs.wallsSource(this), wallsSources()))
                    wallsChanged()
                }
            }
            row(R.id.set_walls_night_row) {
                if (Plus.unlocked(this, Plus.Extra.PROJECTIVY)) {
                    // Off, then each source: the night loop row's cycle.
                    Prefs.setWallsNight(this, DayNight.nextNightLoop(Prefs.wallsNight(this), wallsSources()))
                    wallsChanged()
                }
            }
            row(R.id.set_requests_row) {
                if (Plus.unlocked(this, Plus.Extra.REQUESTS)) startActivity(Intent(this, RequestsActivity::class.java))
            }
            // Opened on one row: from Projectivy's settings button for the
            // wallpaper source, or from an extra's card on the Premium page.
            val asked = when {
                savedInstanceState != null -> null
                intent.component?.className?.endsWith(".WallsProviderSettings") == true -> R.id.set_walls_row
                else -> when (Plus.Extra.byKey(intent.getStringExtra(EXTRA_PLUS_ROW))) {
                    Plus.Extra.LOOP -> R.id.set_rotate_row
                    Plus.Extra.NIGHT -> R.id.set_night_row
                    Plus.Extra.PROJECTIVY -> R.id.set_walls_row
                    else -> null
                }
            }
            if (asked != null) {
                showGroup(R.id.set_menu_plus)
                findViewById<View>(asked).let { it.post { it.requestFocus() } }
            }
        }

        findViewById<View>(R.id.set_cache_clear).setOnClickListener {
            clearCache()
            showCacheSize()
        }

        findViewById<View>(R.id.set_back).setOnClickListener { finish() }

        showCacheSize()

        // What's new's refresh button: do the refresh and leave the cursor
        // on its row, with Icons still wrong? right below. The class check
        // keeps the exported wallpaper-settings alias out of it.
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_REFRESH, false) &&
            intent.component?.className == SettingsActivity::class.java.name
        ) {
            findViewById<View>(R.id.set_refresh_row).let { it.post { it.requestFocus() } }
            refreshLauncher()
        }
    }

    /**
     * The groups on the left. The one under the cursor is the one shown, so the
     * whole of Settings can be looked through without a press.
     *
     * LEFT from a row is named rather than left to the platform: the nearest
     * entry by position is usually another group, and landing on it would swap
     * the rows for ones the user did not ask for.
     */
    private fun bindGroups(savedInstanceState: Bundle?) {
        for ((menu, group) in GROUPS) {
            val entry = findViewById<View>(menu)
            entry.setOnFocusChangeListener { _, focused -> if (focused) showGroup(menu) }
            entry.setOnClickListener {
                showGroup(menu)
                firstRow(group)?.requestFocus()
            }
            val rows = findViewById<LinearLayout>(group)
            for (i in 0 until rows.childCount) rows.getChildAt(i).nextFocusLeftId = menu
        }
        findViewById<View>(R.id.set_cache_clear).nextFocusLeftId = R.id.set_menu_storage
        val saved = savedInstanceState?.getInt(STATE_GROUP, 0) ?: 0
        showGroup(if (saved != 0) saved else R.id.set_menu_icons)
        if (savedInstanceState == null) {
            findViewById<View>(R.id.set_menu_icons).let { it.post { if (shownGroup == it.id) it.requestFocus() } }
        }
    }

    private var shownGroup = 0

    private fun showGroup(menu: Int) {
        if (menu == shownGroup) return
        shownGroup = menu
        for ((entry, group) in GROUPS) {
            findViewById<View>(entry).isActivated = entry == menu
            val shown = entry == menu
            findViewById<View>(group).visibility = if (shown) View.VISIBLE else View.GONE
            if (shown) {
                firstRow(group)?.let { findViewById<View>(entry).nextFocusRightId = it.id }
            }
        }
        findViewById<View>(R.id.set_scroll).scrollTo(0, 0)
    }

    /** The first thing in a group the cursor can land on. */
    private fun firstRow(group: Int): View? {
        val box = findViewById<LinearLayout>(group)
        for (i in 0 until box.childCount) {
            val row = box.getChildAt(i)
            if (row.visibility != View.VISIBLE) continue
            return if (row.isFocusable) row else findViewById(R.id.set_cache_clear)
        }
        return null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_GROUP, shownGroup)
    }

    /** The launcher in use and how many apps have no icon, beside their rows. */
    private fun showIconRows() {
        findViewById<TextView>(R.id.set_launchers_value).apply {
            val home = ApplyIconPack.detectDefault(this@SettingsActivity)
            text = home?.displayName
            visibility = if (home == null) View.GONE else View.VISIBLE
        }
        Thread {
            val missing = runCatching { AppAudit.scan(applicationContext).items.size }.getOrNull()
            runOnUiThread {
                if (isFinishing || isDestroyed || missing == null) return@runOnUiThread
                findViewById<TextView>(R.id.set_audit_value).apply {
                    text = missing.toString()
                    visibility = if (missing == 0) View.GONE else View.VISIBLE
                }
                findViewById<TextView>(R.id.set_audit_sub).text =
                    if (missing == 0) getString(R.string.settings_audit_none)
                    else resources.getQuantityString(R.plurals.settings_audit_count_fmt, missing, missing)
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        showIconRows()
        // A companion install whose result never reached us: apply once the
        // package is really there (see MainActivity.onResume). Declines are
        // reported by the installer's result, in onActivityResult.
        onCompanionOutcome(GlyphsCompanion.takePendingApply(this))
        bannerSwitch.isChecked = Prefs.pickerPrefersBanners(this)
        // Back from the Plus card, the rows may have just unlocked.
        showPlusRows()
    }

    /** Each Plus row's value: its setting when on (bought or on trial), "Premium" while locked. */
    private fun showPlusRows() {
        if (!Plus.shown(this)) return
        val now = System.currentTimeMillis()
        val owned = Plus.active(this, now)
        val trial = Plus.trial(Plus.trialStart(this), now)
        findViewById<TextView>(R.id.set_plus_value).text = when {
            Plus.owned(this) -> getString(R.string.settings_plus_owned)
            trial is Plus.Trial.Running ->
                getString(R.string.settings_plus_trial_fmt, Plus.trialLeftLabel(this, trial.leftMs))
            else -> getString(R.string.settings_plus_buy)
        }
        findViewById<TextView>(R.id.set_rotate_value).text = when {
            !owned -> getString(R.string.settings_plus_locked)
            else -> getString(when (Prefs.liveRotateHours(this)) {
                1 -> R.string.settings_rotate_hour
                6 -> R.string.settings_rotate_6h
                24 -> R.string.settings_rotate_day
                else -> R.string.settings_rotate_off
            })
        }
        findViewById<TextView>(R.id.set_night_value).text = when {
            !owned -> getString(R.string.settings_plus_locked)
            else -> Prefs.nightLoopId(this)?.let { LiveLoop.byId(it).title }
                ?: getString(R.string.settings_rotate_off)
        }
        val (from, to) = DayNight.window(this)
        findViewById<TextView>(R.id.set_hours_value).text =
            if (owned) getString(R.string.settings_hours_fmt, from, to)
            else getString(R.string.settings_plus_locked)
        val walls = wallsPool()
        findViewById<TextView>(R.id.set_walls_value).text =
            if (owned) ProjectivyWalls.label(this, Prefs.wallsSource(this), walls)
            else getString(R.string.settings_plus_locked)
        findViewById<TextView>(R.id.set_walls_night_value).text = when {
            !owned -> getString(R.string.settings_plus_locked)
            else -> Prefs.wallsNight(this)?.let { ProjectivyWalls.label(this, it, walls) }
                ?: getString(R.string.settings_rotate_off)
        }
        findViewById<TextView>(R.id.set_requests_value).setText(
            if (owned) R.string.settings_requests_open else R.string.settings_plus_locked)
    }

    /** Every wall Projectivy's rotation can draw from with Plus: the main collection and the Plus walls. */
    private fun wallsPool(): List<Wallpaper> =
        WallpaperCatalog.load(this) + WallpaperCatalog.loadPlus(this)

    private fun wallsSources(): List<String> = ProjectivyWalls.sources(wallsPool())

    /** Show the new values and have Projectivy fetch the list again now. */
    private fun wallsChanged() {
        showPlusRows()
        ProjectivyWalls.notifyProjectivy(this, WallpaperProviderContract.UpdateReason.PREFS_CHANGED)
    }

    @Deprecated("Deprecated in AndroidX; the installer result still arrives here")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == GlyphsCompanion.INSTALL_REQUEST) {
            onCompanionOutcome(GlyphsCompanion.onInstallResult(this))
            bannerSwitch.isChecked = Prefs.pickerPrefersBanners(this)
        }
    }

    /** Finish the apply the switch asked for, or say it was declined. */
    private fun onCompanionOutcome(pending: GlyphsCompanion.Pending?) {
        when (pending) {
            is GlyphsCompanion.Pending.Ready -> refreshLauncher(pending.launcherKey)
            GlyphsCompanion.Pending.Declined -> toast(getString(R.string.glyphs_declined))
            null -> Unit
        }
    }

    private fun row(id: Int, onSelect: () -> Unit) {
        findViewById<LinearLayout>(id).setOnClickListener { onSelect() }
    }

    /**
     * Total bytes under the wallpaper cache directory.
     *
     * Walked rather than cached: the directory is also written by
     * [WallpaperDownloader] while this screen is not in the foreground, so a
     * remembered figure would be stale exactly when someone came here to check
     * it. The tree is tens of files, so walking it on the main thread is
     * cheaper than the machinery to avoid doing so.
     */
    private fun cacheBytes(): Long {
        val dir = WallpaperDownloader.cacheDir(this)
        if (!dir.isDirectory) return 0L
        return dir.walkTopDown().filter(File::isFile).map(File::length).sum()
    }

    /**
     * Re-fire the detected launcher's apply contract.
     *
     * Launchers cache rendered cards, so a pack update can leave yesterday's
     * bitmaps on the home screen; re-applying is the documented nudge and this
     * row is that nudge, reachable from the sofa. Every outcome is named -
     * applied, manual path, or nothing detected - because a silent no-op is
     * exactly the confusion that ends in rebooting the TV.
     */
    private fun refreshLauncher(launcherKey: String? = null) {
        val launcher = launcherKey
            ?.let { key -> ApplyIconPack.installed(this).firstOrNull { it.key == key } }
            ?: ApplyIconPack.detectApplyTarget(this)
        if (launcher == null) {
            toast(getString(R.string.refresh_no_launcher))
            return
        }
        when (val result = ApplyIconPack.apply(this, launcher)) {
            is ApplyIconPack.Result.Applied ->
                toast(getString(R.string.refresh_applied_fmt, result.launcherName))
            is ApplyIconPack.Result.Manual ->
                toast(getString(R.string.refresh_manual_fmt, result.launcherName, result.instructions))
            is ApplyIconPack.Result.NotInstalled ->
                toast(getString(R.string.refresh_no_launcher))
            is ApplyIconPack.Result.Handoff ->
                // Same walk as the sheet's CTA, reached from Settings instead:
                // one screen, one set of steps, whichever door was used.
                startActivity(
                    Intent(this, LauncherSetupActivity::class.java)
                        .putExtra(LauncherSetupActivity.EXTRA_LAUNCHER, launcher.key)
                )
            ApplyIconPack.Result.NeedsCompanion ->
                GlyphsCompanion.ensure(this, launcher.key) {
                    bannerSwitch.isChecked = Prefs.pickerPrefersBanners(this)
                }
        }
    }

    /**
     * The system app-info page for the detected launcher, the one place a
     * force stop lives. A force stop clears the launcher's in-memory card
     * cache, which re-applying cannot reach; opening the page from here saves
     * a D-pad hunt through the TV's own settings tree.
     */
    private fun openLauncherInfo() {
        val launcher = ApplyIconPack.detectInstalled(this)
        val pkg = launcher?.let { l ->
            with(ApplyIconPack) { l.packages.firstOrNull { isInstalled(it) } }
        }
        if (pkg == null) {
            toast(getString(R.string.appinfo_missing))
            return
        }
        val intent = Intent(
            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$pkg")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
        } catch (_: Exception) {
            toast(getString(R.string.appinfo_missing))
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun clearCache() {
        val dir = WallpaperDownloader.cacheDir(this)
        if (!dir.isDirectory) return
        dir.listFiles()?.forEach { it.deleteRecursively() }
    }

    private fun showCacheSize() {
        val bytes = cacheBytes()
        cacheSize.text = when {
            bytes <= 0L -> getString(R.string.settings_cache_empty)
            bytes < 1_000_000L ->
                String.format(Locale.US, "%.0f kB", bytes / 1_000.0)
            bytes < 1_000_000_000L ->
                String.format(Locale.US, "%.0f MB", bytes / 1_000_000.0)
            else ->
                String.format(Locale.US, "%.1f GB", bytes / 1_000_000_000.0)
        }
    }

    companion object {
        private const val STATE_GROUP = "group"

        /** Refresh the launcher's icons on opening. */
        const val EXTRA_REFRESH = "refresh"

        /** The [Plus.Extra.key] whose row to open on. */
        const val EXTRA_PLUS_ROW = "plus_row"

        /** Each entry on the left and the rows it shows. */
        private val GROUPS = listOf(
            R.id.set_menu_icons to R.id.set_group_icons,
            R.id.set_menu_look to R.id.set_group_look,
            R.id.set_menu_storage to R.id.set_group_storage,
            R.id.set_menu_updates to R.id.set_group_updates,
            R.id.set_menu_apps to R.id.set_group_apps,
            R.id.set_menu_help to R.id.set_group_help,
            R.id.set_menu_plus to R.id.set_plus_group,
        )
    }
}
