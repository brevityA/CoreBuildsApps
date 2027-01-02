package tv.corebuilds.launcher

/** For things timed by the TV's own date and time, which can move. */
internal object WallClock {
    /**
     * True when [at] is less than [span] before [now]. A time still to come is not: a TV that starts
     * on a wrong date is put right once the network answers, and anything stamped before that
     * would otherwise count as new until the clock caught up with it, hours or years later.
     */
    fun within(now: Long, at: Long, span: Long): Boolean = now - at in 0 until span
}
