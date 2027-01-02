package tv.corebuilds.launcher

import android.content.Context
import android.os.SystemClock
import android.util.Log

/**
 * Keeps Core Keys, and with it the Home button, working while the TV runs, not only after a
 * restart ([BootRepair]).
 *
 * Android loses Core Keys two ways. A force-stop (a cleaner app, OEM firmware) takes it off the
 * accessibility list: [Bridge.Keys.STOPPED], which [Bridge.restoreKeys] puts back. A crash leaves
 * it on the list but unbound, and Android waits up to 30 minutes before starting it again
 * (Settings "Crashed services"; two crashes in two minutes and it stops trying):
 * [Bridge.Keys.STALLED]. Taking it off the list and putting it back binds it again at once.
 *
 * Runs when Home opens, when the screen comes on, every half hour ([CoreRefresh]) and after a
 * restart. Silent when it can fix it (the user chose that); one notice a day when it cannot.
 * Always off the main thread: it waits a few seconds to tell a stall from a service still starting.
 */
internal object HomeHold {
    private const val TAG = "CoreHome"
    private const val PREFS = "home_hold"
    private const val KEY_CHECKED_AT = "checked_at"
    private const val KEY_FIXED_AT = "fixed_at"
    private const val KEY_FIXED_WHY = "fixed_why"
    private const val KEY_TOLD_AT = "told_at"

    /** A service bound this soon after boot may still be starting. */
    const val BOOT_GRACE_MS = 60_000L
    /** Second look before calling it stalled. */
    const val CONFIRM_MS = 5_000L
    /** At most one off-and-on per this long, so a service that crashes on start is not cycled forever. */
    const val FIX_EVERY_MS = 10 * 60_000L
    const val TELL_EVERY_MS = 24 * 60 * 60_000L
    private const val BIND_WAIT_MS = 6_000L
    /** After Home comes up, Core Keys has this long to say it saw Core's window. */
    const val HEAR_MS = 4_000L
    /** Heard this long before Home came up still counts (Core Keys writes at most once a second). */
    private const val HEARD_SLACK_MS = 3_000L
    /**
     * Pauses between switching Core Keys off and on again. Android clears a crashed service's
     * mark only when it reads the list with the service off; a quick off-and-on can be read as
     * one change, leaving it bound but deaf. Measured on Android 14: no pause works every time,
     * so each try is checked and the next one waits longer.
     */
    private val GAPS_MS = longArrayOf(1_500L, 4_000L, 8_000L)
    /** After a try, how long Core Keys has to hear Core's window. */
    private const val PROOF_MS = 8_000L
    private val ASKED = setOf("status", "remote")

    enum class Why { STOPPED, STALLED, DEAF }

    enum class Action {
        /** Core Keys is fine, or not Core's to keep (never on, parked, not installed, restricted). */
        NONE,
        /** Too soon after boot, or a fix ran a moment ago: look again later. */
        LATER,
        /** Put it back: on the list (stopped) or off and on again (stalled). */
        FIX,
        /** Broken and Core may not fix it (no grant, or "Keep Core Keys on" is off): tell the user. */
        TELL,
    }

    /** The decision, apart from Android, for tests. */
    fun decide(state: Bridge.Keys, canWrite: Boolean, keepOn: Boolean, uptimeMs: Long, sinceFixMs: Long): Action = when (state) {
        Bridge.Keys.STOPPED, Bridge.Keys.STALLED -> when {
            state == Bridge.Keys.STALLED && uptimeMs < BOOT_GRACE_MS -> Action.LATER
            !canWrite || !keepOn -> Action.TELL
            sinceFixMs < FIX_EVERY_MS -> Action.LATER
            else -> Action.FIX
        }
        else -> Action.NONE
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** When Core last looked, and the last fix: for Status. */
    fun checkedAt(c: Context) = prefs(c).getLong(KEY_CHECKED_AT, 0L)
    fun fixedAt(c: Context) = prefs(c).getLong(KEY_FIXED_AT, 0L)
    fun fixedWhy(c: Context): Why? = prefs(c).getString(KEY_FIXED_WHY, null)?.let { runCatching { Why.valueOf(it) }.getOrNull() }

    private val busy = java.util.concurrent.atomic.AtomicBoolean(false)
    /** A check is running now. For tests: one left over moves the next test's clock. */
    internal val running: Boolean get() = busy.get()

    /**
     * [check] on a thread of its own (it may wait seconds), skipped while one runs; [fixed] on that
     * thread. From Home: [shownAt] is when Core's window came up, which Core Keys must have seen,
     * and [poke] makes Core's window send Core Keys an event, to prove a repair worked.
     */
    fun checkAsync(context: Context, from: String, shownAt: Long = 0L, poke: (() -> Unit)? = null, fixed: () -> Unit = {}) {
        val c = context.applicationContext
        if (Bridge.isAddon(c) || busy.get()) return
        Thread({ if (check(c, from, shownAt, poke)) fixed() }, "core-home-hold").start()
    }

    /** Core Keys bound but hearing nothing: it never saw Core's window that came up at [shownAt]. */
    fun deaf(heardAt: Long, shownAt: Long): Boolean = heardAt > 0L && shownAt > 0L && heardAt < shownAt - HEARD_SLACK_MS

    /** Looks and repairs. Blocks for about a minute at worst (three tries, each checked): never on the main thread. True when it fixed something. */
    fun check(context: Context, from: String, shownAt: Long = 0L, poke: (() -> Unit)? = null): Boolean {
        val c = context.applicationContext
        if (Bridge.isAddon(c)) return false
        if (!busy.compareAndSet(false, true)) return false
        return try {
            run(c, from, shownAt, poke)
        } catch (e: RuntimeException) {
            Log.w(TAG, "check from $from failed", e)
            false
        } finally {
            prefs(c).edit().putLong(KEY_CHECKED_AT, System.currentTimeMillis()).apply()
            busy.set(false)
        }
    }

    private fun run(c: Context, from: String, shownAt: Long, poke: (() -> Unit)?): Boolean {
        var state = Bridge.keys(c)
        var why: Why? = null
        if (state == Bridge.Keys.ON && shownAt > 0L && Bridge.heardAt(c) > 0L) {
            // Running, as Android lists it. Did it see Core's window come up? A crashed service
            // can come back bound but get no events and no keys at all.
            val wait = shownAt + HEAR_MS - System.currentTimeMillis()
            if (wait > 0) SystemClock.sleep(wait.coerceAtMost(HEAR_MS))
            // The clock was put back since: the two times say nothing about each other. Home's next return looks again.
            if (System.currentTimeMillis() < shownAt) return false
            if (deaf(Bridge.heardAt(c), shownAt) && Bridge.keys(c) == Bridge.Keys.ON) { state = Bridge.Keys.STALLED; why = Why.DEAF }
        }
        if (state != Bridge.Keys.STOPPED && state != Bridge.Keys.STALLED) return false
        if (state == Bridge.Keys.STALLED && why == null) {
            // Bound a moment later is a service that was starting, not a stalled one.
            SystemClock.sleep(CONFIRM_MS)
            state = Bridge.keys(c)
        }
        val now = System.currentTimeMillis()
        // Asked for on the Status page: no waiting out the last fix.
        val sinceFix = if (from in ASKED) Long.MAX_VALUE else (now - fixedAt(c)).let { if (it < 0) Long.MAX_VALUE else it }
        val action = decide(state, Bridge.canWriteSecure(c), Bridge.keepKeysOn(c), SystemClock.elapsedRealtime(), sinceFix)
        Log.i(TAG, "from $from: Core Keys $state -> $action")
        return when (action) {
            Action.NONE, Action.LATER -> false
            Action.TELL -> { tell(c, state); false }
            Action.FIX -> fix(c, state, why ?: if (state == Bridge.Keys.STOPPED) Why.STOPPED else Why.STALLED, now, poke)
        }
    }

    private fun fix(c: Context, state: Bridge.Keys, why: Why, now: Long, poke: (() -> Unit)?): Boolean {
        prefs(c).edit().putLong(KEY_FIXED_AT, now).putString(KEY_FIXED_WHY, why.name).apply()
        var working = false
        if (state == Bridge.Keys.STOPPED) {
            working = Bridge.restoreKeys(c) && waitBound(c) && heard(c, poke)
        }
        // Off, a pause, on; then proof it hears. Each try waits longer before switching it back on.
        for (gap in GAPS_MS) {
            if (working) break
            if (!Bridge.setKeysListed(c, false)) break
            SystemClock.sleep(gap)
            if (!Bridge.setKeysListed(c, true)) break
            working = waitBound(c) && heard(c, poke)
            Log.i(TAG, "Core Keys ${why.name.lowercase()}: off ${gap} ms and on, working: $working")
        }
        Log.i(TAG, "Core Keys ${why.name.lowercase()}: switched back on, working: $working")
        if (working) RepairNotice.clear(c) else tell(c, Bridge.Keys.STALLED)
        return working
    }

    /** With a [poke], Core Keys must see Core's window within [PROOF_MS]; without one, bound is all Core can know. */
    private fun heard(c: Context, poke: (() -> Unit)?): Boolean {
        if (poke == null) return true
        val since = System.currentTimeMillis()
        val until = SystemClock.elapsedRealtime() + PROOF_MS
        var next = 0L
        while (SystemClock.elapsedRealtime() < until) {
            // A poke a second: Core Keys may still be connecting, and writes at most once a second.
            if (SystemClock.elapsedRealtime() >= next) { poke(); next = SystemClock.elapsedRealtime() + 1_100L }
            SystemClock.sleep(250)
            if (Bridge.heardAt(c) >= since) return true
        }
        return Bridge.heardAt(c) >= since
    }

    private fun waitBound(c: Context): Boolean {
        val until = SystemClock.elapsedRealtime() + BIND_WAIT_MS
        while (SystemClock.elapsedRealtime() < until) {
            if (Bridge.keysBound(c) == true) return true
            SystemClock.sleep(500)
        }
        return Bridge.keysBound(c) == true
    }

    private fun tell(c: Context, state: Bridge.Keys) {
        val p = prefs(c)
        val now = System.currentTimeMillis()
        if (WallClock.within(now, p.getLong(KEY_TOLD_AT, 0L), TELL_EVERY_MS)) return
        val text = if (state == Bridge.Keys.STALLED) R.string.repair_text_stalled else R.string.repair_text_now
        if (RepairNotice.post(c, text)) p.edit().putLong(KEY_TOLD_AT, now).apply()
    }
}
