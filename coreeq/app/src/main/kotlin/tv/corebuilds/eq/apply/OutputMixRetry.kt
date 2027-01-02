package tv.corebuilds.eq.apply

/**
 * When to ask again for the output-mix effect after a TV refused it.
 *
 * Through 1.14.0 one refusal was remembered until the service restarted, so
 * a refusal that would have passed (the audio server restarting, another app
 * briefly holding the effect) left the TV uncorrected until correction was
 * switched off and on. A TV that always refuses must not be asked on every
 * apply either: after each refusal the next timed attempt waits longer, and
 * after [DELAYS_MS] is used up only [reset] opens the way again. The service
 * resets on an output change, on opening Core EQ, and on an explicit re-apply.
 *
 * Times are elapsedRealtime milliseconds. Main thread only.
 */
internal class OutputMixRetry(private val delaysMs: LongArray = DELAYS_MS) {
    private var refusals = 0
    private var nextAtMs = 0L

    /** Records a refusal and returns the wait before the next attempt, or null when none is due. */
    fun refused(nowMs: Long): Long? {
        val wait = delaysMs.getOrNull(refusals)
        refusals++
        nextAtMs = if (wait == null) Long.MAX_VALUE else nowMs + wait
        return wait
    }

    fun mayTry(nowMs: Long): Boolean = refusals == 0 || nowMs >= nextAtMs

    /** Accepted, or something changed that makes the last refusal old news. */
    fun reset() {
        refusals = 0
        nextAtMs = 0L
    }

    companion object {
        val DELAYS_MS = longArrayOf(10_000L, 60_000L, 300_000L)
    }
}
