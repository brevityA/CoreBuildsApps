package tv.corebuilds.launcher

import android.content.Context
import android.provider.Settings

/** When the start-up action runs: never, when the TV boots, when it wakes from standby, or both. */
internal enum class StartupWhen { OFF, BOOT, WAKE, BOTH }

/**
 * Projectivy's "launch on start-up": open an app, an input or a Core panel when
 * the TV comes on. [CoreKeysService] runs it, so it happens whichever launcher
 * the system shows first.
 */
internal object Startup {
    private const val KEY_WHEN = "startup_when"
    private const val KEY_ACTION = "startup_action"
    private const val KEY_BOOT = "startup_boot_handled"

    private fun prefs(context: Context) = context.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE)

    fun whenRuns(context: Context): StartupWhen =
        StartupWhen.entries.firstOrNull { it.name == prefs(context).getString(KEY_WHEN, null) } ?: StartupWhen.OFF

    fun action(context: Context): KeyAction? = prefs(context).getString(KEY_ACTION, null)?.let { KeyAction.parse(it) }

    fun set(context: Context, runs: StartupWhen = whenRuns(context), action: KeyAction? = action(context)) {
        prefs(context).edit().putString(KEY_WHEN, runs.name).putString(KEY_ACTION, action?.stored).apply()
    }

    /** The action for this boot, once: null if it already ran, or start-up is off for boots. */
    fun forBoot(context: Context): KeyAction? {
        val runs = whenRuns(context)
        if (runs != StartupWhen.BOOT && runs != StartupWhen.BOTH) return null
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        val p = prefs(context)
        if (boot != -1 && p.getInt(KEY_BOOT, -2) == boot) return null
        p.edit().putInt(KEY_BOOT, boot).apply()
        return action(context)
    }

    fun forWake(context: Context): KeyAction? {
        val runs = whenRuns(context)
        return if (runs == StartupWhen.WAKE || runs == StartupWhen.BOTH) action(context) else null
    }
}
