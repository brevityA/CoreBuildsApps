package tv.corebuilds.launcher

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File

/**
 * Why Core last closed when nobody asked it to, for Core on this TV. It stays on the TV:
 * nothing is sent, and the user copies it if they want to show someone.
 *
 * Android 11 and later remember why an app ended, but not the error itself, so Core also
 * writes a short note as it crashes. On Android 9 and 10 that note is all there is.
 */
internal object LastClosed {
    enum class Why { ERROR, FROZE, MEMORY, OTHER }

    /** [error] is the crash's own text, or where Core was stuck; empty when Android gave neither. */
    data class Record(val at: Long, val why: Why, val version: String, val error: String)

    private const val TAG = "CoreLastClosed"
    private const val CAUSE = "Caused by: "
    /** What a release build puts where the file name was; Copy keeps it, as it finds the line. */
    private val BUILD = Regex("\\(r8-map-id-[0-9a-f]+:")
    private const val FILE = "last_crash.txt"
    private const val MAX_CHARS = 6_000
    private const val MAX_TRACE_CHARS = 400_000
    /** Android writes the exit a moment after Core wrote the note. */
    private const val SAME_MS = 15_000L

    private fun file(context: Context) = File(context.filesDir, FILE)

    /** Once per process, before any screen opens. Android's own handler still runs after it. */
    fun install(context: Context) {
        val app = context.applicationContext ?: context
        val before = Thread.getDefaultUncaughtExceptionHandler()
        if (before is Handler) return
        Thread.setDefaultUncaughtExceptionHandler(Handler(app, before))
    }

    private class Handler(private val app: Context, private val before: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            try { note(app, e, System.currentTimeMillis()) } catch (_: Throwable) { /* out of memory, or a full disk */ }
            before?.uncaughtException(t, e)
        }
    }

    internal fun note(context: Context, e: Throwable, at: Long) {
        file(context).writeText("$at\n${version(context)}\n${clean(Log.getStackTraceString(e).ifBlank { e.toString() })}")
    }

    /** An error can carry an address, and an address can carry a password: neither is kept. */
    internal fun clean(text: String): String =
        text.replace(Regex("[a-zA-Z][a-zA-Z0-9+.-]*://[^\\s\"')]+"), "(address)").take(MAX_CHARS)

    private fun noted(context: Context): Record? = try {
        val lines = file(context).takeIf { it.exists() }?.readText()?.split('\n', limit = 3)
        lines?.takeIf { it.size == 3 }?.let { Record(it[0].toLong(), Why.ERROR, it[1], it[2]) }
    } catch (_: Exception) {
        null
    }

    fun read(context: Context): Record? {
        val note = noted(context)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return note
        val exit = try { exits(context) } catch (e: Exception) { Log.w(TAG, "Android would not say", e); null }
        return newest(note, exit)
    }

    /** The note says more than Android does about the same crash. */
    internal fun newest(note: Record?, exit: Record?): Record? = when {
        note == null -> exit
        exit == null || exit.at <= note.at -> note
        exit.why == Why.ERROR && exit.at - note.at < SAME_MS -> note
        else -> exit
    }

    @android.annotation.TargetApi(30)
    private fun exits(context: Context): Record? {
        val am = context.getSystemService(ActivityManager::class.java) ?: return null
        val info = am.getHistoricalProcessExitReasons(context.packageName, 0, 0).firstOrNull { why(it.reason, it.importance) != null } ?: return null
        val why = why(info.reason, info.importance) ?: return null
        val error = when (why) {
            Why.FROZE -> try {
                info.traceInputStream?.bufferedReader()?.use { r -> mainThread(r.lineSequence()) }.orEmpty()
            } catch (_: Exception) { "" }
            else -> info.description.orEmpty()
        }
        return Record(info.timestamp, why, "", clean(error))
    }

    /** Null for an end that is nothing to report: an update, a restart, a clean-up in the background. */
    internal fun why(reason: Int, importance: Int): Why? = when (reason) {
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> Why.ERROR
        ApplicationExitInfo.REASON_ANR -> Why.FROZE
        ApplicationExitInfo.REASON_LOW_MEMORY -> Why.MEMORY.takeIf { importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE }
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> Why.OTHER
        else -> null
    }

    /** What the main thread was doing, out of a report on every thread. */
    internal fun mainThread(lines: Sequence<String>): String {
        var read = 0
        return lines.takeWhile { read += it.length; read < MAX_TRACE_CHARS }
            .dropWhile { !it.startsWith("\"main\"") }.takeWhile { it.isNotBlank() }
            .filter { it.startsWith("\"main\"") || it.trimStart().startsWith("at ") }.take(40).joinToString("\n")
    }

    /** The few lines worth reading on the TV: the error, and Core's own code nearest to it. */
    internal fun short(error: String): String {
        val lines = error.lines().map { it.trim() }.filter { it.isNotEmpty() }
        // Android wraps an error in its own ("Unable to start activity…"); the last cause is the one that says something.
        val from = lines.indexOfLast { it.startsWith(CAUSE) }.coerceAtLeast(0)
        val head = lines.drop(from).firstOrNull { !it.startsWith("\"main\"") && !it.startsWith("at ") }?.removePrefix(CAUSE)?.take(120)
        val ours = lines.drop(from).filter { it.startsWith("at tv.corebuilds.") }.ifEmpty { lines.drop(from).filter { it.startsWith("at ") } }
            .take(2).map { it.removePrefix("at ").removePrefix("tv.corebuilds.launcher.").replace(BUILD, "(line ") }
        return (listOfNotNull(head) + ours).joinToString("\n")
    }

    private fun version(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    } catch (_: Exception) { null } ?: "?"

    /** What Copy puts on the clipboard: in English, for whoever reads the report. */
    fun report(context: Context, r: Record): String = buildString {
        // Android's own record does not say which version it was.
        appendLine(if (r.version.isNotEmpty()) "Core Builds Launcher ${r.version}" else "Core Builds Launcher, now ${version(context)}")
        appendLine("Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(r.at))}, ${r.why.name.lowercase(java.util.Locale.ROOT)}")
        if (r.error.isNotBlank()) append(r.error)
    }
}
