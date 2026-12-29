package tv.corebuilds.launcher

import android.os.Build
import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.FrameMetrics
import android.view.Window

/** How much the home may ask of this TV, from most to least. */
internal enum class PerfTier { SMOOTH, BALANCED, LIGHT }

/** The setting: Auto picks a tier from the hardware and steps down if frames come slow. */
internal enum class PerfMode { AUTO, SMOOTH, BALANCED, LIGHT }

/**
 * One launcher for any TV: a 4 GB streamer and a 1 GB projector run the same
 * build, so the costly parts scale with the hardware.
 *
 * - Smooth: everything.
 * - Balanced: no ambient drift (the backdrop redrawing every frame while you
 *   do nothing is the effect a modest GPU feels most).
 * - Light: also animations at Reduced, wallpaper blur at most Low, the Core
 *   Motion video replaced by the still Core Builds backdrop, and a smaller
 *   artwork cache with smaller posters.
 *
 * Auto starts from RAM and cores, then [Watch] measures real frames and steps
 * down one tier, once and remembered, if more than a third of them miss.
 */
internal object Performance {
    private const val TAG = "CorePerf"
    private const val KEY_MODE = "perf_mode"
    private const val KEY_AUTO = "perf_auto_tier"

    /** The tier in force. Set by [apply]; read wherever an effect is costly. */
    @Volatile var tier = PerfTier.SMOOTH
        private set

    val drift get() = tier == PerfTier.SMOOTH
    /**
     * The effects a weak GPU pays for on every frame: the light sweep over a focused card, the
     * lifted card's shadow, and the soft fading edge over the rows. Measured on a Chromecast HD
     * (Balanced): 98% of scroll frames janky, the time almost all in drawing, not in Core's code.
     */
    val richEffects get() = tier == PerfTier.SMOOTH
    val light get() = tier == PerfTier.LIGHT

    /** Caps the user's Animations choice: Light keeps them at Reduced. */
    fun motion(chosen: MotionLevel): MotionLevel =
        if (light && chosen == MotionLevel.FULL) MotionLevel.REDUCED else chosen

    fun blur(chosen: Int): Int = if (light) chosen.coerceAtMost(1) else chosen

    val artCacheBytes get() = when (tier) {
        PerfTier.SMOOTH -> 40 * 1024 * 1024
        // A 2 GB TV lands here: its streaming app needs the memory more than a poster does.
        PerfTier.BALANCED -> 20 * 1024 * 1024
        PerfTier.LIGHT -> 14 * 1024 * 1024
    }

    /**
     * Posters are decoded no wider than this. A focused Continue watching card
     * is about 600 px wide on a 1080p screen, so Smooth keeps enough to stay
     * sharp there; Light keeps memory down instead.
     */
    val posterWidth get() = when (tier) {
        PerfTier.SMOOTH -> 960
        PerfTier.BALANCED -> 640
        PerfTier.LIGHT -> 420
    }

    /** Show art fills the screen: sharp on a fast TV, a little softer where memory is short. Light keeps the hero instead. */
    val showArtWidth get() = if (tier == PerfTier.SMOOTH) 1920 else 1280

    /** What the hardware suggests, before any frames are measured. */
    fun detect(context: Context): PerfTier {
        // Robolectric reports no memory at all; its renders are checked at the full look.
        if (android.os.Build.FINGERPRINT == "robolectric") return PerfTier.SMOOTH
        val am = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        val gb = info.totalMem / (1024.0 * 1024 * 1024)
        val cores = Runtime.getRuntime().availableProcessors()
        return when {
            am?.isLowRamDevice == true || gb < 1.2 || cores <= 2 -> PerfTier.LIGHT
            gb < 2.8 || cores <= 4 -> PerfTier.BALANCED
            else -> PerfTier.SMOOTH
        }
    }

    fun mode(context: Context): PerfMode = prefs(context).getString(KEY_MODE, null)
        ?.let { v -> PerfMode.entries.firstOrNull { it.name == v } } ?: PerfMode.AUTO

    /** The tier Auto is on: the hardware's, or the one it stepped down to. */
    fun autoTier(context: Context): PerfTier = prefs(context).getString(KEY_AUTO, null)
        // Stored as TIER@build: a step measured on another build (a debug one, which runs
        // in ART's slow interpreter, or an older version) says nothing about this one.
        ?.takeIf { it.substringAfter('@', "") == build(context) }
        ?.let { v -> PerfTier.entries.firstOrNull { it.name == v.substringBefore('@') } } ?: detect(context)

    private fun build(context: Context): String {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return "${info.longVersionCode}:${info.lastUpdateTime}"
    }

    /** A debuggable build's frames are slow for reasons of its own; it never steps the tier. */
    private fun debuggable(context: Context) = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /** True when Auto has stepped below what the hardware suggested. */
    fun steppedDown(context: Context) = autoTier(context).ordinal > detect(context).ordinal

    /**
     * Changing the setting keeps what Auto measured: the row cycles through every value, so
     * passing back through Auto (four presses of OK, or Right then Left) used to wipe a step
     * the TV had earned without anyone meaning to. Only [startOver] clears it.
     */
    fun setMode(context: Context, mode: PerfMode) {
        prefs(context).edit().putString(KEY_MODE, mode.name).apply()
        apply(context)
    }

    /** Hold OK on Performance: Auto again, from the hardware's tier, forgetting any step down. */
    fun startOver(context: Context) {
        prefs(context).edit().putString(KEY_MODE, PerfMode.AUTO.name).remove(KEY_AUTO).apply()
        apply(context)
    }

    /** Works out the tier in force and resizes what depends on it. */
    fun apply(context: Context): PerfTier {
        tier = when (mode(context)) {
            PerfMode.AUTO -> autoTier(context)
            PerfMode.SMOOTH -> PerfTier.SMOOTH
            PerfMode.BALANCED -> PerfTier.BALANCED
            PerfMode.LIGHT -> PerfTier.LIGHT
        }
        WatchNext.artCache.resize(artCacheBytes)
        return tier
    }

    /**
     * What counts as a slow frame: two refresh periods of the display Home is on (33 ms at
     * 60 Hz, 40 ms at 50 Hz). A rate Android reports outside 24–144 Hz is not trusted and
     * reads as 60 Hz.
     */
    internal fun slowFrameNs(activity: Activity): Long {
        val hz = try { (if (Build.VERSION.SDK_INT >= 30) activity.display else @Suppress("DEPRECATION") activity.windowManager.defaultDisplay)?.refreshRate } catch (_: Exception) { null }
        return slowFrameNs(hz)
    }

    internal fun slowFrameNs(hz: Float?): Long {
        val rate = hz?.takeIf { it in 24f..144f } ?: 60f
        return (2_000_000_000.0 / rate).toLong()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE)

    /**
     * When Auto steps down: at the second slow window running. The first one after a start or an
     * update is often rows, pictures and code met for the first time, which never comes back;
     * a TV that is too slow fails the next window too. Only a good window someone navigated in
     * clears the first: Home sitting still says nothing about scrolling.
     */
    internal class SlowRun {
        private var strikes = 0

        /** One finished window; true when it is time to step down. */
        fun add(slow: Boolean, moves: Int): Boolean {
            if (slow) { if (++strikes < 2) return false; strikes = 0; return true }
            if (moves > 0) strikes = 0
            return false
        }
    }

    /**
     * Counts slow frames while [activity] is in front (Android reports each
     * frame's real duration); in Auto, a TV that keeps missing ([SlowRun]) steps
     * down a tier and calls [stepped]. Start-up frames are ignored: every app's
     * first seconds are slow.
     */
    class Watch(private val activity: Activity, private val stepped: () -> Unit) {
        private var thread: HandlerThread? = null
        private var since = 0L
        private var frames = 0
        private var slow = 0
        /** Kept from one visit to Home to the next: a slow TV may only ever be scrolled for a moment. */
        private val run = SlowRun()
        /**
         * Set while Customise is open: its live preview scales and redraws all of Home on every
         * change, heavier than browsing Home ever is, and those frames would step a TV down that
         * browses Home smoothly.
         */
        @Volatile var paused = false
        /** Two refresh periods of this TV's display: at 60 Hz, 33 ms. Set in [start]. */
        private var slowNs = SLOW_NS
        /** D-pad presses since the window began: shadow decisions count only windows the user navigated in. */
        @Volatile private var moves = 0
        private var windowStart = 0L
        private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            if (paused) { frames = 0; slow = 0; moves = 0; since = SystemClock.elapsedRealtime() - IGNORE_MS + SETTLE_MS; return@OnFrameMetricsAvailableListener }
            if (SystemClock.elapsedRealtime() - since < IGNORE_MS) return@OnFrameMetricsAvailableListener
            if (metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return@OnFrameMetricsAvailableListener
            if (frames == 0) { windowStart = SystemClock.elapsedRealtime(); moves = 0 }
            frames++
            if (metrics.getMetric(FrameMetrics.TOTAL_DURATION) > slowNs) slow++
            if (frames >= WINDOW) {
                val ratio = slow.toFloat() / frames
                shadow(ratio, moves, SystemClock.elapsedRealtime() - windowStart)
                frames = 0; slow = 0
                if (run.add(ratio > SLOW_SHARE, moves)) activity.runOnUiThread { stepDown(ratio) }
            }
        }

        /** Called on every key press in Home. */
        fun moved() { moves++ }

        /**
         * Shadow mode: logs what a stricter rule would have decided, and changes nothing.
         * Only windows with D-pad movement count, so idle animation frames do not skew it.
         * Read with `adb logcat -s CorePerf`.
         */
        private fun shadow(ratio: Float, moves: Int, ms: Long) {
            if (moves == 0) return
            val pct = (ratio * 100).toInt()
            val rules = SHADOW_RULES.joinToString(" ") { (name, share) -> "$name=${if (ratio > share) "step" else "stay"}" }
            Log.i(TAG, "shadow: $pct% over ${slowNs / 1_000_000} ms, $frames frames in $ms ms, $moves keys; live 35%=${if (ratio > SLOW_SHARE) "step" else "stay"} $rules")
        }

        fun start() {
            if (thread != null || debuggable(activity)) return
            since = SystemClock.elapsedRealtime()
            frames = 0; slow = 0
            slowNs = slowFrameNs(activity)
            val t = HandlerThread("CorePerfWatch").also { it.start() }
            thread = t
            try { activity.window.addOnFrameMetricsAvailableListener(listener, Handler(t.looper)) } catch (_: Exception) { }
        }

        fun stop() {
            try { activity.window.removeOnFrameMetricsAvailableListener(listener) } catch (_: Exception) { }
            thread?.quitSafely()
            thread = null
        }

        private fun stepDown(ratio: Float) {
            if (activity.isDestroyed || mode(activity) != PerfMode.AUTO) return
            val now = autoTier(activity)
            val next = PerfTier.entries.getOrNull(now.ordinal + 1) ?: return
            Log.i(TAG, "${(ratio * 100).toInt()}% slow frames on $now: stepping down to $next")
            prefs(activity).edit().putString(KEY_AUTO, next.name + "@" + build(activity)).apply()
            apply(activity)
            stepped()
        }

        private companion object {
            const val IGNORE_MS = 20_000L
            /** After Customise closes, the menu sliding away and Home growing back are not counted either. */
            const val SETTLE_MS = 2_000L
            const val WINDOW = 240
            /** Two 60 Hz frames: a frame this long is a visible hitch. */
            const val SLOW_NS = 33_000_000L
            const val SLOW_SHARE = 0.35f
            val SHADOW_RULES = listOf("15%" to 0.15f, "5%" to 0.05f)
        }
    }
}
