package tv.corebuilds.launcher

/**
 * The last few changes, newest last, each with what it was before and the row that made it.
 * Presses on the same row close together (Left, Left, Left on a cycle or slider) are one change,
 * so one Undo puts the whole run back; a run that ends where it started leaves nothing to undo.
 * Kept in memory only: a restart starts with nothing to undo.
 */
internal class Undo<T>(
    private val max: Int = MAX,
    private val mergeMs: Long = MERGE_MS,
    private val clock: () -> Long = { android.os.SystemClock.uptimeMillis() },
) {
    data class Step<T>(val before: T, val label: String, val at: Long)

    private val steps = ArrayDeque<Step<T>>()

    val size: Int get() = steps.size

    fun record(before: T, after: T, label: String) {
        if (before == after) return
        val now = clock()
        val top = steps.lastOrNull()
        if (top != null && top.label == label && now - top.at < mergeMs) {
            if (top.before == after) steps.removeLast() else steps[steps.lastIndex] = top.copy(at = now)
            return
        }
        steps.addLast(Step(before, label, now))
        while (steps.size > max) steps.removeFirst()
    }

    fun peek(): Step<T>? = steps.lastOrNull()

    fun pop(): Step<T>? = steps.removeLastOrNull()

    fun any(test: (T) -> Boolean) = steps.any { test(it.before) }

    fun clear() = steps.clear()

    companion object {
        const val MAX = 12
        const val MERGE_MS = 4000L
    }
}
