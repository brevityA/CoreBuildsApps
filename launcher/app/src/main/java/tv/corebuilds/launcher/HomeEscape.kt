package tv.corebuilds.launcher

import android.content.Context
import android.content.SharedPreferences

/**
 * The way out when Core cannot start. Core Keys opens Core whenever the TV's own Home comes up,
 * so a Core that crashes as it starts would be opened again for ever, with no way to the TV's
 * Home or its settings. After [LIMIT] failed starts within [WINDOW_MS] Core Keys stops doing
 * that, until the user turns it back on (Core on this TV) or another version of Core is there.
 *
 * Everything here lives in Core Keys and its own [prefs]: Core cannot be asked anything while
 * it is failing. A start fails when Core's process ends while it is opening or in front, or
 * when its Home has not come up in time. One that was only slow is taken back once it shows.
 */
internal class HomeEscape(private val prefs: SharedPreferences, private val coreVersion: () -> Long) {
    /** Home belongs to the TV for now. */
    var escaped = false
        private set
    /** When that began. */
    val since: Long get() = prefs.getLong(KEY_AT, 0L)

    /** Core was asked to open and its Home has not come up yet. */
    var waiting = false
        private set
    private var openedAt = 0L
    /** Failures counted because Core took too long; its Home may still come. */
    private val lates = ArrayList<Long>()

    /** When Core Keys connects, and after Core is replaced: an escape belongs to one version of Core. */
    fun load() {
        val at = prefs.getLong(KEY_VERSION, NONE)
        escaped = at != NONE && at == coreVersion()
        if (at != NONE && !escaped) resume()
    }

    /** Core is being opened and was not in front. True when this start is to be checked with [late]. */
    fun opened(now: Long): Boolean {
        if (escaped || waiting) return false
        waiting = true
        openedAt = now
        return true
    }

    /** Core's Home came up. True when that ended an escape that only slow starts had caused. */
    fun showed(): Boolean {
        waiting = false
        if (lates.isEmpty()) return false
        val left = failures() - lates.toSet()
        lates.clear()
        val was = escaped
        write(left)
        if (was && left.size < LIMIT) resume(left)
        return was && !escaped
    }

    /** The start is off: something else was opened instead, or the TV went to sleep. */
    fun dropped() { waiting = false }

    /** The time for a start is up. True when Home now goes to the TV. */
    fun late(now: Long): Boolean {
        if (!waiting) return false
        waiting = false
        lates += now
        return failed(now)
    }

    /** Core's process ended without being asked to. True when Home now goes to the TV. */
    fun died(now: Long, where: Where, leftAt: Long): Boolean {
        val counts = when (where) {
            // Unless this very start was counted already, as too slow.
            Where.CORE -> waiting || lates.isEmpty()
            // The TV's Home is what shows under a Core that died; its window can be told first.
            Where.TV_HOME -> waiting || now - openedAt in 0 until JUST_MS || now - leftAt in 0 until JUST_MS
            // Android ends apps that are not in front whenever it needs the memory. One it was
            // just asked to open, over an app, is another matter.
            Where.ELSEWHERE -> waiting
        }
        waiting = false
        // Whatever was slow about it, it will not come now.
        lates.clear()
        return counts && failed(now)
    }

    fun resume(keep: List<Long> = emptyList()) {
        escaped = false
        prefs.edit().remove(KEY_VERSION).remove(KEY_AT).putString(KEY_FAILURES, keep.joinToString(",")).apply()
    }

    private fun failed(now: Long): Boolean {
        if (escaped) return false
        val all = failures().filter { now - it in 0 until WINDOW_MS } + now
        write(all)
        if (all.size < LIMIT) return false
        escaped = true
        prefs.edit().putLong(KEY_VERSION, coreVersion()).putLong(KEY_AT, now).commit()
        return true
    }

    private fun failures(): List<Long> = prefs.getString(KEY_FAILURES, "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }

    /** Written at once: Android can end Core Keys together with a Core that crashes. */
    @android.annotation.SuppressLint("ApplySharedPref")
    private fun write(all: List<Long>) { prefs.edit().putString(KEY_FAILURES, all.joinToString(",")).commit() }

    /** What was in front when Core's process ended. */
    enum class Where { CORE, TV_HOME, ELSEWHERE }

    companion object {
        const val LIMIT = 3
        const val WINDOW_MS = 5 * 60_000L
        /** Core's Home is up within this, or the start failed. Slow is not broken: see [showed]. */
        const val SHOW_MS = 8_000L
        /** Android 9 holds an app's request to open Home back for 5 seconds. */
        const val SHOW_OLD_MS = 15_000L
        /** Holding Home this long opens the TV's own Home, whatever Core is doing. */
        const val HOLD_MS = 3_000L
        private const val JUST_MS = 1_500L
        private const val NONE = -1L
        private const val KEY_FAILURES = "core_failures"
        private const val KEY_VERSION = "escaped_version"
        private const val KEY_AT = "escaped_at"

        // ---- what Core knows of it, in the settings the two share ([Bridge.PREFS])
        const val TOLD_AT = "home_escaped_at"
        const val TOLD_VERSION = "home_escaped_version"
        const val RESUMED_AT = "home_resumed_at"

        fun version(context: Context, pkg: String): Long = try {
            context.packageManager.getPackageInfo(pkg, 0).longVersionCode
        } catch (_: Exception) {
            -2L
        }

        /** Core's side: Core Keys has stopped opening this version of Core on Home. */
        fun told(context: Context): Boolean {
            val p = context.getSharedPreferences(Bridge.PREFS, Context.MODE_PRIVATE)
            return p.getLong(TOLD_AT, 0L) > 0L && p.getLong(TOLD_VERSION, NONE) == version(context, context.packageName)
        }

        /** Core's side: the user wants Home to open Core again. Core Keys sees it change. */
        fun turnBackOn(context: Context) {
            context.getSharedPreferences(Bridge.PREFS, Context.MODE_PRIVATE).edit()
                .remove(TOLD_AT).remove(TOLD_VERSION).putLong(RESUMED_AT, System.currentTimeMillis()).apply()
        }
    }
}
