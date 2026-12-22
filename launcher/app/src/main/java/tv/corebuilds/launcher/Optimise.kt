package tv.corebuilds.launcher

import android.content.Context
import android.util.Log

/**
 * Compiles Core and Core Keys for this TV right after an update.
 *
 * Android compiles an app's startup code ahead of time only for Play installs; a sideloaded
 * one runs interpreted until the TV's overnight maintenance pass. Measured on the XGIMI-shaped
 * emulator: cold start 892-1342 ms as installed, 645-873 ms after this compile. With the trusted
 * adb link the user set up (Pair this TV), Core runs the same compile on itself, silently.
 * Never where adb would put "Allow debugging?" on screen ([SelfAdb.trusted]).
 */
internal object Optimise {
    private const val TAG = "CoreOptimise"
    private const val PREFS = "optimise"
    private const val KEY_FOR = "compiled_for"
    private const val KEY_AT = "compiled_at"

    /** Both installed versions: a change in either asks for a compile. */
    fun stamp(context: Context): String {
        val launcher = try {
            context.packageManager.getPackageInfo(Bridge.launcherPackage(context), 0).longVersionCode
        } catch (_: Exception) { 0L }
        return "$launcher:${Bridge.addonVersion(context) ?: 0L}"
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** When the installed versions were last compiled; 0 when they are not. */
    fun compiledAt(context: Context): Long =
        prefs(context).takeIf { it.getString(KEY_FOR, null) == stamp(context) }?.getLong(KEY_AT, 0L) ?: 0L

    fun due(context: Context): Boolean = !Bridge.isAddon(context) && SelfAdb.trusted(context) && compiledAt(context) == 0L

    /** The adb line, both packages in one session. */
    fun command(context: Context): String = buildList {
        add(Bridge.launcherPackage(context))
        if (Bridge.addonInstalled(context)) add(Bridge.addonPackage(context))
    }.joinToString(" ; ") { "cmd package compile -m speed-profile $it" }

    /** True when Android said Success for each. Takes seconds: never on the main thread. */
    fun run(context: Context): Boolean {
        if (!due(context)) return false
        val stamp = stamp(context)
        val command = command(context)
        val r = SelfAdb.shell(context, command)
        val wanted = command.split(" ; ").size
        val ok = r is SelfAdb.Result.Ok && Regex("Success").findAll(r.output).count() >= wanted
        Log.i(TAG, "compile $stamp: ${r.name()}, ok: $ok")
        if (ok) prefs(context).edit().putString(KEY_FOR, stamp).putLong(KEY_AT, System.currentTimeMillis()).apply()
        return ok
    }
}
