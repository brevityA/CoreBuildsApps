package tv.corebuilds.launcher

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.util.Log

/**
 * What Android has compiled, read back from its package service. `cmd package compile` answers
 * "Success" for an app it left alone because there was no profile to compile from: on the XGIMI
 * test emulator 6 of 6 apps answered it and 2 were compiled. Only this says which.
 */
internal object DexState {
    /** dumpsys gives up after 10 s by default; the 1.5 GB test emulator took up to 18 s. */
    const val COMMAND = "dumpsys -t 60 package dexopt"

    /** With `speed-profile` or `speed`, and the smaller-code versions of each. */
    private val COMPILED = setOf("speed-profile", "speed", "space-profile", "space", "everything-profile", "everything")
    private val PACKAGE_LINE = Regex("""^\[([A-Za-z0-9_.]+)]$""")
    private val STATUS = Regex("""\[status=([a-z-]+)]""")

    /**
     * Package to the state of its main APK: the first `path:` under the package, and there the
     * architecture the app runs on (marked from Android 14, listed first before that). Split APKs
     * and code an app loads for itself come later in the block and don't count.
     */
    fun parse(output: String): Map<String, String> {
        val states = HashMap<String, String>()
        var pkg: String? = null
        var paths = 0
        for (raw in output.lineSequence()) {
            val line = raw.trim()
            val named = PACKAGE_LINE.find(line)
            when {
                named != null -> { pkg = named.groupValues[1]; paths = 0 }
                line.startsWith("path: ") -> paths++
                line.startsWith("known secondary dex files") -> pkg = null
                paths == 1 -> {
                    val name = pkg ?: continue
                    val status = STATUS.find(line)?.groupValues?.get(1) ?: continue
                    if (name !in states || "[primary-abi]" in line) states[name] = status
                }
            }
        }
        return states
    }

    fun compiled(state: String?): Boolean = state in COMPILED

    /**
     * Has the app load the startup profile it was built with, the way Android Studio asks for it
     * (androidx.profileinstaller answers only the shell). An app without one doesn't have the
     * receiver, and nothing runs. It replaces what Android recorded so far, so only for an app
     * that a compile has just left uncompiled.
     */
    fun loadProfile(pkg: String): String =
        "am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE -n $pkg/androidx.profileinstaller.ProfileInstallReceiver"
}

/**
 * Compiles Core and Core Keys for this TV right after an update.
 *
 * Android compiles an app's startup code ahead of time only for Play installs; a sideloaded
 * one runs interpreted until the TV's overnight maintenance pass. Measured on the XGIMI-shaped
 * emulator: cold start 892-1342 ms as installed, 645-873 ms after this compile. With the trusted
 * adb link the user set up (Pair this TV), Core runs the same compile on itself, silently.
 * Never where adb would put "Allow debugging?" on screen ([SelfAdb.trusted]).
 *
 * Core ships a startup profile and is compiled from it. Core Keys has none, so `speed-profile`
 * did nothing for it: it is compiled whole, which its 0.7 MB makes cheap (1.6 s on the emulator).
 */
internal object Optimise {
    private const val TAG = "CoreOptimise"
    private const val PREFS = "optimise"
    private const val KEY_FOR = "compiled_for"
    private const val KEY_AT = "compiled_at"
    private const val KEY_TRIED_FOR = "tried_for"
    private const val KEY_TRIES = "tries"
    /** Compiles Android took and did nothing with, for one version, before Core stops asking by itself. */
    private const val MAX_TRIES = 3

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

    private fun tries(context: Context): Int =
        prefs(context).takeIf { it.getString(KEY_TRIED_FOR, null) == stamp(context) }?.getInt(KEY_TRIES, 0) ?: 0

    /** Whether a compile can do anything: Android never compiles a debug build. */
    private fun possible(context: Context): Boolean = !Bridge.isAddon(context) && SelfAdb.trusted(context) &&
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) == 0 && compiledAt(context) == 0L

    fun due(context: Context): Boolean = possible(context) && tries(context) < MAX_TRIES

    private fun packages(context: Context): List<String> =
        listOfNotNull(Bridge.launcherPackage(context), Bridge.addonPackage(context).takeIf { Bridge.addonInstalled(context) })

    /** The adb line, both packages in one session, then what became of them. */
    fun command(context: Context): String = buildList {
        val core = Bridge.launcherPackage(context)
        add(DexState.loadProfile(core))
        add("cmd package compile -m speed-profile $core")
        if (Bridge.addonInstalled(context)) add("cmd package compile -m speed ${Bridge.addonPackage(context)}")
        add(DexState.COMMAND)
    }.joinToString(" ; ")

    /**
     * True when Android compiled each. [asked]: from Status, which tries again however often it
     * failed. Takes seconds: never on the main thread.
     */
    fun run(context: Context, asked: Boolean = false): Boolean {
        if (!(if (asked) possible(context) else due(context))) return false
        val stamp = stamp(context)
        val r = SelfAdb.shell(context, command(context), quietMs = SpeedUp.QUIET_MS)
        if (r !is SelfAdb.Result.Ok) {
            Log.i(TAG, "compile $stamp: ${r.name()}")
            return false
        }
        val states = DexState.parse(r.output)
        val ok = packages(context).all { DexState.compiled(states[it]) }
        Log.i(TAG, "compile $stamp: " + packages(context).joinToString { "$it ${states[it] ?: "not listed"}" })
        prefs(context).edit().apply {
            if (ok) putString(KEY_FOR, stamp).putLong(KEY_AT, System.currentTimeMillis())
            else putInt(KEY_TRIES, tries(context) + 1).putString(KEY_TRIED_FOR, stamp)
        }.apply()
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
 *
 * Android has no profile for an app it hasn't watched long enough, and forgets it at each update.
 * So the apps still not compiled after the first pass load the profile they were built with
 * ([DexState.loadProfile]) and are compiled again. That starts each of them for a moment, unseen:
 * one never opened, or force-stopped, is left alone.
 * Apps go five to an adb command: one command per app would turn Wireless debugging on and off
 * for each, and one for all of them would print nothing for minutes. Core and Core Keys are
 * [Optimise]'s, compiled after each update.
 */
internal object SpeedUp {
    private const val TAG = "CoreSpeedUp"
    private const val PREFS = "speed_up"
    private const val BATCH = 5
    /** A big app's compile can be silent this long. */
    const val QUIET_MS = 300_000
    /** Below this much free storage it doesn't start, and it stops if it gets there. */
    const val MIN_FREE_BYTES = 1536L * 1024 * 1024

    /** [profiles]: the second pass, over the apps that had nothing to compile from. */
    data class Progress(val done: Int, val total: Int, val profiles: Boolean = false)

    /** UNREAD: every app was asked for, but this TV doesn't say which ones it compiled. */
    enum class Outcome { DONE, UNREAD, NOT_PAIRED, LOW_STORAGE, LINK_LOST, BUSY }

    /** [compiled]: apps Android reports as compiled, not how often it answered "Success". [done]: apps finished with. */
    data class Result(val outcome: Outcome, val compiled: Int = 0, val done: Int = 0, val total: Int = 0)

    /** The last full run: when, and how many of how many apps are compiled. */
    data class Last(val at: Long, val compiled: Int, val total: Int)

    @Volatile var progress: Progress? = null
        private set

    private val busy = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Null when never, or when 0.13.0 or older ran it: those counted "Success", which says too much. */
    fun last(context: Context): Last? = prefs(context).takeIf { it.contains("total") }
        ?.let { Last(it.getLong("at", 0L), it.getInt("count", 0), it.getInt("total", 0)) }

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

    /** The same for the second pass: each app loads its profile and is compiled before the next one starts. */
    fun profileCommand(batch: List<String>): String =
        batch.joinToString(" ; ") { DexState.loadProfile(it) + " ; cmd package compile -m speed-profile $it" }

    /**
     * Whether an app may be started to load its profile: opened since it was installed, not
     * force-stopped, and not a debug build, which Android never compiles. An app Core can't see is not.
     */
    private fun wakeable(context: Context, pkg: String): Boolean = try {
        (context.packageManager.getApplicationInfo(pkg, 0).flags and (ApplicationInfo.FLAG_STOPPED or ApplicationInfo.FLAG_DEBUGGABLE)) == 0
    } catch (_: PackageManager.NameNotFoundException) { false }

    /** Takes minutes: never on the main thread. [onProgress] runs on this thread. */
    fun run(context: Context, onProgress: (Progress) -> Unit = {}): Result {
        if (!SelfAdb.trusted(context)) return Result(Outcome.NOT_PAIRED)
        if (freeBytes() < MIN_FREE_BYTES) return Result(Outcome.LOW_STORAGE)
        if (!busy.compareAndSet(false, true)) return Result(Outcome.BUSY)
        try {
            // -e: a disabled app can't be opened, so there is nothing to speed up.
            val list = SelfAdb.shell(context, "pm list packages -3 -e")
            if (list !is SelfAdb.Result.Ok) return Result(Outcome.LINK_LOST)
            val skip = setOf(Bridge.launcherPackage(context), Bridge.addonPackage(context), context.packageName)
            val packages = parsePackages(list.output, skip)
            val total = packages.size

            pass(context, packages, false, ::command, onProgress)?.let { (why, done) -> return Result(why, done = done, total = total) }
            var states = states(context) ?: return Result(Outcome.LINK_LOST, done = total, total = total)
            val first = packages.count { DexState.compiled(states[it]) }
            val left = packages.filter { it in states && !DexState.compiled(states[it]) && wakeable(context, it) }
            if (left.isNotEmpty()) {
                pass(context, left, true, ::profileCommand, onProgress)?.let { (why, done) ->
                    return Result(why, done = total - left.size + done, total = total)
                }
                states = states(context) ?: return Result(Outcome.LINK_LOST, done = total, total = total)
            }
            val compiled = packages.count { DexState.compiled(states[it]) }
            Log.i(TAG, "compiled $compiled of $total: $first at once, ${left.size} asked to load a profile; " +
                "not compiled: " + packages.filter { !DexState.compiled(states[it]) }.joinToString { "$it ${states[it] ?: "not listed"}" })
            if (total > 0 && packages.none { it in states }) return Result(Outcome.UNREAD, done = total, total = total)
            prefs(context).edit().putLong("at", System.currentTimeMillis()).putInt("count", compiled).putInt("total", total).apply()
            return Result(Outcome.DONE, compiled, total, total)
        } finally {
            progress = null
            busy.set(false)
        }
    }

    /** Runs [line] over [packages], a batch at a time. Null when it got through them all, else why it stopped and after how many. */
    private fun pass(
        context: Context, packages: List<String>, profiles: Boolean,
        line: (List<String>) -> String, onProgress: (Progress) -> Unit,
    ): Pair<Outcome, Int>? {
        var done = 0
        progress = Progress(0, packages.size, profiles).also(onProgress)
        for (batch in packages.chunked(BATCH)) {
            if (freeBytes() < MIN_FREE_BYTES) return Outcome.LOW_STORAGE to done
            val r = SelfAdb.shell(context, line(batch), quietMs = QUIET_MS)
            if (r !is SelfAdb.Result.Ok) {
                Log.w(TAG, "stopped at $done of ${packages.size}: ${r.name()}")
                return Outcome.LINK_LOST to done
            }
            done += batch.size
            progress = Progress(done, packages.size, profiles).also(onProgress)
        }
        return null
    }

    private fun states(context: Context): Map<String, String>? =
        (SelfAdb.shell(context, DexState.COMMAND, quietMs = QUIET_MS) as? SelfAdb.Result.Ok)?.let { DexState.parse(it.output) }

    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
}
