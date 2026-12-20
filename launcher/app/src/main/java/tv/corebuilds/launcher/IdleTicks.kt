package tv.corebuilds.launcher

/**
 * How often an idle Home wakes. Home in front and nobody pressing anything is most of a TV's
 * day, so every timer here is paid for hours at a time.
 */
internal object IdleTicks {
    /** Widgets whose figures change every second: only these keep the once-a-second tick. */
    private val PER_SECOND = setOf(WidgetKind.STATS)

    fun perSecond(kind: WidgetKind) = kind in PER_SECOND

    /** The wait before the next widget tick: a second while one of [onScreen] needs it, else to just past the next minute. */
    fun next(onScreen: List<WidgetKind>, now: Long): Long =
        if (onScreen.any { it in PER_SECOND }) 1000L else 60_000L - now % 60_000L + 50L

    /** The drift's full there-and-back, as the old 45 s each way. */
    const val DRIFT_CYCLE_MS = 90_000L
    /** Ten redraws a second. */
    const val DRIFT_FRAME_MS = 100L

    /** [phase] (0..2) moved on by [elapsedMs]; a long gap (Home paused) is capped so the picture never jumps. */
    fun driftPhase(phase: Float, elapsedMs: Long): Float {
        val step = elapsedMs.coerceIn(0L, 4 * DRIFT_FRAME_MS) * 2f / DRIFT_CYCLE_MS
        return (phase + step) % 2f
    }

    /** 0..1..0 across [phase] 0..2, slow at both ends (the old accelerate-decelerate curve). */
    fun driftEase(phase: Float): Float {
        val p = if (phase <= 1f) phase else 2f - phase
        return (Math.cos((p + 1) * Math.PI) / 2.0 + 0.5).toFloat()
    }
}
