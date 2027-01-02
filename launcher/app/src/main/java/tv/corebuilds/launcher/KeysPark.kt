package tv.corebuilds.launcher

import android.content.Context
import android.util.Log

/**
 * Core Keys switches itself off while nothing uses it.
 *
 * Any bound accessibility service turns on the accessibility work of every app that asks
 * whether one is bound: Jetpack Compose apps then keep an accessibility tree in step with
 * the screen on their UI thread, whatever the service actually asks for (key filtering
 * here; event types and package filters do not change it). On the gtv_1080p emulator a
 * bound Core Keys cost Stadium Sync 3.92 +38% cold start and +16% main-thread CPU.
 *
 * So, launcher side, on resume: when Core Keys has been on a day and none of its jobs is
 * set up, the launcher asks it to step aside ([KEY_PARK]); the service calls disableSelf().
 * That state is "parked", told apart from Android stopping it, so neither the resume
 * repair nor the boot notice switches it back. Setting up one of its jobs again unparks
 * it: switched back on at once with the adb grant, else Remote buttons asks for it.
 */
internal object KeysPark {
    private const val TAG = "CoreKeysPark"
    /** Launcher to add-on: step aside now. */
    const val KEY_PARK = "keys_park"
    /** Parked by Core, not stopped by Android. */
    const val KEY_PARKED = "keys_parked"
    /** When the service last connected, from the add-on. */
    const val KEY_ON_SINCE = "keys_on_since"
    /** The remote has sent a Settings key the service caught: Quick settings over apps is in use. */
    const val KEY_SETTINGS_SEEN = "keys_settings_seen"
    /** Auto-switch has switched to an input at least once, from the add-on. */
    const val KEY_SWITCHED = "keys_auto_switched"
    /** Customise › Remote buttons › Switch Core Keys off when unused. */
    const val KEY_AUTO = "keys_auto_park"
    /** On a day before it steps aside: time to set up a remap after switching it on. */
    const val GRACE_MS = 24 * 60 * 60_000L

    enum class Job { SETTINGS_KEY, REMAPS, HOME_BUTTON, START_UP, AUTO_SWITCH, SCENES, STATS_CARD, KIDS }

    private fun prefs(context: Context) = context.getSharedPreferences(Bridge.PREFS, Context.MODE_PRIVATE)

    fun auto(context: Context) = prefs(context).getBoolean(KEY_AUTO, true)
    fun setAuto(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_AUTO, on).apply()
    fun parked(context: Context) = prefs(context).getBoolean(KEY_PARKED, false)

    /** What Core Keys is doing for this TV now; empty when nothing. Launcher side. */
    fun jobs(context: Context): Set<Job> = buildSet {
        val p = prefs(context)
        if (p.getBoolean(KEY_SETTINGS_SEEN, false)) add(Job.SETTINGS_KEY)
        try { if (KeyRemap.all(context).isNotEmpty()) add(Job.REMAPS) } catch (_: RuntimeException) {}
        // The Home takeover works only while another Home is the TV's own (Google TV's): with Core as
        // the system Home the key reaches Core without it, and with a third Home app it stands aside.
        try {
            if (LauncherPreferences.readSettings(context).homeButton && !coreIsSystemHome(context) &&
                OnlyHome.otherHome(context, Bridge.launcherPackage(context)) == null) add(Job.HOME_BUTTON)
        } catch (_: RuntimeException) {}
        try { if (Startup.whenRuns(context) != StartupWhen.OFF && Startup.action(context) != null) add(Job.START_UP) } catch (_: RuntimeException) {}
        try {
            if (autoSwitchJob(AutoInput.read(context), { TvInputs.hdmi(context) }, p.getBoolean(KEY_SWITCHED, false))) add(Job.AUTO_SWITCH)
        } catch (_: RuntimeException) {}
        try { if (Scenes.all(context).isNotEmpty()) add(Job.SCENES) } catch (_: RuntimeException) {}
        if (context.getSharedPreferences(QuickSettings.PREFS, Context.MODE_PRIVATE).getBoolean(QuickSettings.KEY_STATS, false)) add(Job.STATS_CARD)
        if (p.getBoolean(KidsLimits.KEY_ON, false)) add(Job.KIDS)
    }

    private fun coreIsSystemHome(context: Context): Boolean = try {
        context.packageManager.resolveActivity(
            android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME),
            android.content.pm.PackageManager.MATCH_DEFAULT_ONLY,
        )?.activityInfo?.packageName == Bridge.launcherPackage(context)
    } catch (_: RuntimeException) {
        false
    }

    /**
     * Auto-switch is on by default ([AutoSwitch.CONSOLES]), so being on says little: under the
     * default it is a job only with a console plugged in (named over HDMI-CEC) or once it has
     * switched. A console plugged in while parked unparks it at the next return to Home.
     */
    fun autoSwitchJob(s: AutoInputSettings, inputs: () -> List<HdmiInput>, switched: Boolean): Boolean = when (s.mode) {
        AutoSwitch.OFF -> false
        AutoSwitch.CONSOLES -> switched || inputs().any { AutoInput.wants(s, it) }
        AutoSwitch.ANY -> inputs().isNotEmpty()
        AutoSwitch.CHOSEN -> inputs().any { it.id in s.chosen }
    }

    /** Park now? Pure: on, a day old, nothing to do, and not mid-way through learning a button or pairing. */
    fun shouldPark(auto: Boolean, on: Boolean, onSince: Long, now: Long, jobs: Set<Job>, busy: Boolean): Boolean =
        auto && on && !busy && jobs.isEmpty() && onSince > 0 && now - onSince >= GRACE_MS

    /**
     * Launcher side, on resume: park an idle Core Keys, or unpark one that has work again.
     * Returns true when it changed something.
     */
    fun check(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        if (Bridge.isAddon(context) || !Bridge.addonInstalled(context)) return false
        val p = prefs(context)
        val parked = p.getBoolean(KEY_PARKED, false)
        // Most resumes: Core Keys off or never switched on, nothing to read.
        if (!parked && !Bridge.keysOn(context)) return false
        val jobs = jobs(context)
        if (parked) {
            if (jobs.isEmpty()) return false
            unpark(context)
            return true
        }
        val busy = p.getBoolean("learning", false) || p.getBoolean(PhoneLink.KEY_ON, false) || (p.getString(AdbSetup.STATE, AdbSetup.IDLE) ?: AdbSetup.IDLE) != AdbSetup.IDLE
        if (!shouldPark(auto(context), Bridge.keysOn(context), p.getLong(KEY_ON_SINCE, 0L), now, jobs, busy)) return false
        Log.i(TAG, "Core Keys idle for a day: parking it")
        p.edit().putBoolean(KEY_PARKED, true).putBoolean(KEY_PARK, true).apply()
        // With the adb grant the launcher takes it off the list itself; the flag covers the rest.
        if (Bridge.canWriteSecure(context)) Bridge.setKeysListed(context, false)
        return true
    }

    /** A job needs Core Keys again: back on at once with the grant, else it reads as never switched on. */
    fun unpark(context: Context) {
        val p = prefs(context)
        p.edit().putBoolean(KEY_PARKED, false).putBoolean(KEY_PARK, false).apply()
        if (Bridge.canWriteSecure(context) && Bridge.setKeysListed(context, true)) {
            Log.i(TAG, "Core Keys back on for its work")
        } else {
            // Not "stopped by Android": Remote buttons shows the plain switch-it-on step.
            p.edit().remove("keys_seen_on").apply()
        }
    }
}
