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

/**
 * Every app the user installed, compiled for this TV now instead of at Android's overnight pass,
 * which many TVs never reach: they sleep instead of idling. Asked for by a tester who ran
 * `cmd package compile` by hand and found apps opening faster.
 *
 * `speed-profile`, Android's own choice: each app's hot code, from the profile Android records
 * as it runs. `-m speed` compiles everything and can cost gigabytes on an 8 GB TV. No `-f`: an app
 * already compiled from its current profile is skipped in a moment, so a second run is quick.
 * Apps go five to an adb command: one command per app would turn Wireless debugging on and off
 * for each, and one for all of them would print nothing for minutes. Core and Core Keys are
 * [Optimise]'s, compiled after each update.
 */
internal object SpeedUp {
    private const val TAG = "CoreSpeedUp"
    private const val PREFS = "speed_up"
    private const val BATCH = 5
    /** A big app's compile can be silent this long. */
    private const val QUIET_MS = 300_000
    /** Below this much free storage it doesn't start, and it stops if it gets there. */
    const val MIN_FREE_BYTES = 1536L * 1024 * 1024

    data class Progress(val done: Int, val total: Int)

    enum class Outcome { DONE, NOT_PAIRED, LOW_STORAGE, LINK_LOST, BUSY }

    data class Result(val outcome: Outcome, val compiled: Int = 0, val total: Int = 0)

    @Volatile var progress: Progress? = null
        private set

    private val busy = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** When the last full run finished, and how many apps it compiled; 0 when never. */
    fun lastAt(context: Context): Long = prefs(context).getLong("at", 0L)
    fun lastCount(context: Context): Int = prefs(context).getInt("count", 0)

    fun freeBytes(): Long = try {
        android.os.StatFs(android.os.Environment.getDataDirectory().path).availableBytes
    } catch (_: Exception) { 0L }

    /** Package names from `pm list packages`, minus [skip]; anything that isn't a package name is dropped. */
    fun parsePackages(output: String, skip: Set<String>): List<String> = output.lineSequence()
        .map { it.trim().removePrefix("package:") }
        .filter { PACKAGE.matches(it) && it !in skip }
        .distinct().sorted().toList()

    /** One adb line for a batch. */
    fun command(batch: List<String>): String = batch.joinToString(" ; ") { "cmd package compile -m speed-profile $it" }

    /** Android answers one "Success" per app it compiled or found up to date. */
    fun successes(output: String): Int = Regex("^Success", RegexOption.MULTILINE).findAll(output).count()

    /** Takes minutes: never on the main thread. [onProgress] runs on this thread. */
    fun run(context: Context, onProgress: (Progress) -> Unit = {}): Result {
        if (!SelfAdb.trusted(context)) return Result(Outcome.NOT_PAIRED)
        if (freeBytes() < MIN_FREE_BYTES) return Result(Outcome.LOW_STORAGE)
        if (!busy.compareAndSet(false, true)) return Result(Outcome.BUSY)
        try {
            val list = SelfAdb.shell(context, "pm list packages -3")
            if (list !is SelfAdb.Result.Ok) return Result(Outcome.LINK_LOST)
            val skip = setOf(Bridge.launcherPackage(context), Bridge.addonPackage(context), context.packageName)
            val packages = parsePackages(list.output, skip)
            var done = 0
            var compiled = 0
            progress = Progress(0, packages.size).also(onProgress)
            for (batch in packages.chunked(BATCH)) {
                if (freeBytes() < MIN_FREE_BYTES) return Result(Outcome.LOW_STORAGE, compiled, packages.size)
                val r = SelfAdb.shell(context, command(batch), quietMs = QUIET_MS)
                if (r !is SelfAdb.Result.Ok) {
                    Log.w(TAG, "stopped at $done of ${packages.size}: ${r.name()}")
                    return Result(Outcome.LINK_LOST, compiled, packages.size)
                }
                compiled += minOf(successes(r.output), batch.size)
                done += batch.size
                progress = Progress(done, packages.size).also(onProgress)
            }
            prefs(context).edit().putLong("at", System.currentTimeMillis()).putInt("count", compiled).apply()
            Log.i(TAG, "compiled $compiled of ${packages.size}")
            return Result(Outcome.DONE, compiled, packages.size)
        } finally {
            progress = null
            busy.set(false)
        }
    }

    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
}
