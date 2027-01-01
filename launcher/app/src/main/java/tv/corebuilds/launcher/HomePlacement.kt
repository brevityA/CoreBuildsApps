package tv.corebuilds.launcher

/**
 * Widgets sit together as a hub above all the rows (laid out for you, in one line under the
 * top bar), or float anywhere over the wallpaper where you put them.
 */
internal enum class WidgetPlace { HUB, FREE }

/** Where the top bar (wordmark, clock, status and buttons) sits: top or bottom, and where its capsule goes along it. */
internal enum class TopBarPlace(val bottom: Boolean, val align: RowsAlign) {
    TOP_RIGHT(false, RowsAlign.RIGHT), TOP_CENTRE(false, RowsAlign.CENTRE), TOP_LEFT(false, RowsAlign.LEFT),
    BOTTOM_LEFT(true, RowsAlign.LEFT), BOTTOM_CENTRE(true, RowsAlign.CENTRE), BOTTOM_RIGHT(true, RowsAlign.RIGHT);

    /** The arrow keys walk the six places like a 3×2 grid. */
    fun step(dx: Int, dy: Int): TopBarPlace {
        val col = when (align) { RowsAlign.LEFT -> 0; RowsAlign.CENTRE -> 1; RowsAlign.RIGHT -> 2 }
        val c = (col + dx).coerceIn(0, 2)
        val b = when { dy > 0 -> true; dy < 0 -> false; else -> bottom }
        val a = when (c) { 0 -> RowsAlign.LEFT; 1 -> RowsAlign.CENTRE; else -> RowsAlign.RIGHT }
        return entries.first { it.bottom == b && it.align == a }
    }
}

/** How much room a widget takes, and so how much it says. [w] and [h] are dp at 100%. Tall is for widgets placed anywhere: above the rows they share one height. */
internal enum class WidgetSize(val w: Int, val h: Int) { SMALL(140, 140), MEDIUM(260, 140), WIDE(430, 140), TALL(210, 236);

    /** What it is above the rows. */
    val inHub get() = if (this == TALL) MEDIUM else this
}

/**
 * A free widget's place and size. [x] and [y] are its top-left corner in thousandths of the
 * screen, so a moved widget keeps its place on a 720p or 4K output; [scale] is a percentage of
 * the widget's base size. [size] is the widget's own choice ([WidgetLook.size]), put on its spot
 * when that is read and never stored with it.
 */
internal data class WidgetSpot(val x: Int, val y: Int, val scale: Int = 100, val size: WidgetSize = WidgetSize.MEDIUM,
    /** Hub only: how much wider (dp) than its size it is drawn, so its line has no empty end. Never stored. */
    val extra: Int = 0) {
    val wDp get() = size.w * scale / 100 + extra
    val hDp get() = size.h * scale / 100

    companion object {
        const val STEP = 20
        const val MIN_SCALE = 70
        const val MAX_SCALE = 180
        const val SCALE_STEP = 10
        /** The base size of a widget at 100%, in dp. */
        const val BASE_W = 260
        const val BASE_H = 140
        /**
         * Free widgets live above the rows: no widget's foot goes lower than this (thousandths
         * of the screen), and the rows start under the lowest widget, so neither covers the other.
         */
        const val ZONE_BOTTOM = 740
    }
}

internal object Placement {
    /** The space between hub widgets, in dp. */
    const val HUB_GAP = 16

    /** A hub widget's height (dp): a little under the base, every line of text still fits at the hub's narrower widths. */
    const val HUB_H = 124

    /** The smallest a hub widget shrinks to (percent) so the widgets stay on one line: five fit a 960 dp TV. */
    const val HUB_MIN_SCALE = 60

    /** A line of two or three is widened to fill the margins by this much at most (percent): a few words need no more. */
    const val HUB_MAX_GROW = 35

    /**
     * A hub widget's height (dp). On two lines each is as tall as a free widget of its size, not
     * [HUB_H]: two full lines left the rows under them only a strip at the foot of the screen.
     */
    fun hubHeight(spots: List<WidgetSpot>): Int =
        if (spots.distinctBy { it.y }.size > 1) WidgetSpot.BASE_H * maxOf(spots[0].scale, WidgetSpot.MIN_SCALE) / 100 else HUB_H

    /**
     * The hub: [count] widgets in one line starting [topDp] down, lined up to [align] inside the
     * side margins ([sideDp]). They share the base size, narrowed until the line fits but no
     * smaller than [HUB_MIN_SCALE]; past that the line wraps, at [WidgetSpot.MIN_SCALE] or as far under it as two lines need. On one line
     * they keep [HUB_H] whatever their width, so their smaller text still has room for every line.
     */
    fun hubSpots(count: Int, screenW: Int, screenH: Int, topDp: Int, sideDp: Int, align: RowsAlign): List<WidgetSpot> =
        hubSpots(List(count.coerceAtLeast(0)) { WidgetSize.MEDIUM }, screenW, screenH, topDp, sideDp, align)

    /** The same for widgets of the given [sizes]: each keeps its share of the line. */
    fun hubSpots(sizes: List<WidgetSize>, screenW: Int, screenH: Int, topDp: Int, sideDp: Int, align: RowsAlign): List<WidgetSpot> {
        val count = sizes.size
        if (count <= 0 || screenW <= 0 || screenH <= 0) return emptyList()
        val avail = (screenW - 2 * sideDp).coerceAtLeast(WidgetSpot.BASE_W * WidgetSpot.MIN_SCALE / 100)
        val oneLine = (avail - HUB_GAP * (count - 1)) * 100 / sizes.sumOf { it.inHub.w }
        // Filled line by line: the next widget goes down when it no longer fits.
        fun lined(scale: Int): List<List<WidgetSize>> {
            val lines = ArrayList<MutableList<WidgetSize>>()
            var used = 0
            for (size in sizes.map { it.inHub }) {
                val w = size.w * scale / 100
                if (lines.isEmpty() || used + HUB_GAP + w > avail) { lines += mutableListOf(size); used = w } else { lines.last() += size; used += HUB_GAP + w }
            }
            return lines
        }
        // A third line would push the rows off the screen: that many widgets are narrowed until two hold them.
        val scale = if (oneLine >= HUB_MIN_SCALE) minOf(oneLine, 100) else (WidgetSpot.MIN_SCALE downTo 20).firstOrNull { lined(it).size <= 2 } ?: 20
        val lines = lined(scale).let { if (it.size == 2) evened(sizes.map { s -> s.inHub }, scale, avail) ?: it else it }
        val lineH = if (lines.size > 1) WidgetSpot.BASE_H * maxOf(scale, WidgetSpot.MIN_SCALE) / 100 else HUB_H
        return lines.flatMapIndexed { line, on ->
            val own = on.sumOf { it.w * scale / 100 }
            val spare = (avail - own - (on.size - 1) * HUB_GAP).coerceAtLeast(0)
            val grow = when {
                lines.size > 1 -> spare
                count == 1 -> 0
                else -> minOf(spare, own * HUB_MAX_GROW / 100)
            }
            // Each takes its share; what the division leaves over goes to the last, so the ends line up.
            val extras = on.map { grow * (it.w * scale / 100) / own.coerceAtLeast(1) }.toIntArray().also { it[it.lastIndex] += grow - it.sum() }
            val lineW = own + grow + (on.size - 1) * HUB_GAP
            var x = when (align) {
                RowsAlign.LEFT -> sideDp
                RowsAlign.CENTRE -> (screenW - lineW) / 2
                RowsAlign.RIGHT -> screenW - sideDp - lineW
            }
            on.mapIndexed { i, size ->
                WidgetSpot(x * 1000 / screenW, (topDp + line * (lineH + HUB_GAP)) * 1000 / screenH, scale, size, extras[i]).also { x += it.wDp + HUB_GAP }
            }
        }
    }

    /** [sizes] in two lines as near the same width as their order allows, the longer one first; null when no split fits. */
    private fun evened(sizes: List<WidgetSize>, scale: Int, avail: Int): List<List<WidgetSize>>? {
        fun w(line: List<WidgetSize>) = line.sumOf { it.w * scale / 100 } + (line.size - 1) * HUB_GAP
        return (sizes.size - 1 downTo 1).map { listOf(sizes.take(it), sizes.drop(it)) }
            .filter { it.all { line -> w(line) <= avail } }.minByOrNull { it.maxOf(::w) }
    }

    /** The spot moved by one press ([dx], [dy] in -1..1) and kept whole on a screen of [screenW]×[screenH] dp. */
    fun nudge(spot: WidgetSpot, dx: Int, dy: Int, screenW: Int, screenH: Int, fast: Boolean = false): WidgetSpot {
        val step = if (fast) WidgetSpot.STEP * 3 else WidgetSpot.STEP
        return clamp(spot.copy(x = spot.x + dx * step, y = spot.y + dy * step), screenW, screenH)
    }

    fun resize(spot: WidgetSpot, delta: Int, screenW: Int, screenH: Int): WidgetSpot =
        clamp(spot.copy(scale = (spot.scale + delta * WidgetSpot.SCALE_STEP).coerceIn(WidgetSpot.MIN_SCALE, WidgetSpot.MAX_SCALE)), screenW, screenH)

    /** Keeps the whole widget on screen and inside the widget zone: its far edges may not pass either. */
    fun clamp(spot: WidgetSpot, screenW: Int, screenH: Int): WidgetSpot {
        val scale = spot.scale.coerceIn(WidgetSpot.MIN_SCALE, WidgetSpot.MAX_SCALE)
        // Rounded up, so a widget at the far edge never pokes a pixel off screen.
        val wThousandths = if (screenW <= 0) 0 else (spot.size.w * scale / 100 * 1000 + screenW - 1) / screenW
        val hThousandths = if (screenH <= 0) 0 else (spot.size.h * scale / 100 * 1000 + screenH - 1) / screenH
        return WidgetSpot(spot.x.coerceIn(0, (1000 - wThousandths).coerceAtLeast(0)), spot.y.coerceIn(0, (WidgetSpot.ZONE_BOTTOM - hThousandths).coerceAtLeast(0)), scale, spot.size)
    }

    /**
     * Where a widget with no saved spot starts: the widgets in a row along the open band under
     * the top bar, from the right, wrapping to a second line when the screen is narrow.
     */
    fun defaultSpot(index: Int, screenW: Int, screenH: Int, size: WidgetSize = WidgetSize.MEDIUM): WidgetSpot {
        if (screenW <= 0 || screenH <= 0) return WidgetSpot(0, 0)
        val gap = 16
        val perLine = ((screenW - 48 + gap) / (WidgetSpot.BASE_W + gap)).coerceAtLeast(1)
        val line = index / perLine
        val col = index % perLine
        val xDp = screenW - 48 - (col + 1) * WidgetSpot.BASE_W - col * gap
        val yDp = 96 + line * (WidgetSpot.BASE_H + gap)
        return clamp(WidgetSpot(xDp * 1000 / screenW, yDp * 1000 / screenH, size = size), screenW, screenH)
    }

    /**
     * [defaultSpot] for widgets of the given [sizes], each as far left as the ones before it need: all
     * Medium, the same places as ever. Too many to fit are all made smaller together until they do.
     */
    fun defaultSpots(sizes: List<WidgetSize>, screenW: Int, screenH: Int): List<WidgetSpot> {
        if (screenW <= 0 || screenH <= 0) return sizes.map { WidgetSpot(0, 0, size = it) }
        val tries = (100 downTo WidgetSpot.MIN_SCALE step WidgetSpot.SCALE_STEP).asSequence().map { defaultLines(sizes, screenW, screenH, it) }
        return tries.firstOrNull { spots -> spots.indices.none { i -> (0 until i).any { covers(spots[i], spots[it], screenW, screenH) } } } ?: tries.last()
    }

    private fun covers(a: WidgetSpot, b: WidgetSpot, screenW: Int, screenH: Int): Boolean {
        fun x(s: WidgetSpot) = s.x * screenW / 1000
        fun y(s: WidgetSpot) = s.y * screenH / 1000
        return x(a) < x(b) + b.wDp && x(b) < x(a) + a.wDp && y(a) < y(b) + b.hDp && y(b) < y(a) + a.hDp
    }

    private fun defaultLines(sizes: List<WidgetSize>, screenW: Int, screenH: Int, scale: Int): List<WidgetSpot> {
        val gap = 16
        var right = screenW - 48
        var y = 96
        var lineH = 0
        return sizes.map { size ->
            val w = size.w * scale / 100
            if (right < screenW - 48 && right - w < 48) { right = screenW - 48; y += lineH + gap; lineH = 0 }
            lineH = maxOf(lineH, size.h * scale / 100)
            clamp(WidgetSpot((right - w) * 1000 / screenW, y * 1000 / screenH, scale, size), screenW, screenH).also { right -= w + gap }
        }
    }

    /**
     * A spot for a widget added to free widgets that are already placed: the first open place,
     * reading from the top right, that overlaps none of [taken]; the plain default when none is open.
     */
    fun openSpot(taken: List<WidgetSpot>, index: Int, screenW: Int, screenH: Int, size: WidgetSize = WidgetSize.MEDIUM): WidgetSpot =
        findOpen(taken, screenW, screenH, 100, size) ?: defaultSpot(index, screenW, screenH, size)

    /** The first open place for a widget at [scale], reading from the top right; null when there is none. */
    private fun findOpen(taken: List<WidgetSpot>, screenW: Int, screenH: Int, scale: Int, size: WidgetSize): WidgetSpot? {
        if (screenW <= 0 || screenH <= 0) return null
        fun w(s: WidgetSpot) = (s.wDp * 1000 + screenW - 1) / screenW
        fun h(s: WidgetSpot) = (s.hDp * 1000 + screenH - 1) / screenH
        val probe = WidgetSpot(0, 0, scale, size)
        val margin = 12
        // Below the top bar (its foot is about 15% down a 16:9 screen).
        var y = 165
        while (y + h(probe) <= WidgetSpot.ZONE_BOTTOM) {
            var x = 1000 - w(probe) - 25
            while (x >= 0) {
                val clear = taken.none { t ->
                    x < t.x + w(t) + margin && t.x < x + w(probe) + margin && y < t.y + h(t) + margin && t.y < y + h(probe) + margin
                }
                if (clear) return WidgetSpot(x, y, scale, size)
                x -= 25
            }
            y += 25
        }
        return null
    }

    /** How far down the screen (dp) the lowest of [spots] reaches: the rows start below it. */
    fun floorDp(spots: Collection<WidgetSpot>, screenH: Int): Int =
        spots.maxOfOrNull { s -> s.y * screenH / 1000 + s.hDp } ?: 0

    /**
     * Saved spots made whole: each kept inside the widget zone, and one that would sit on an
     * earlier widget moved to the first open place instead. Earlier in [order] keeps its place.
     */
    fun settle(order: List<WidgetKind>, spots: Map<WidgetKind, WidgetSpot>, screenW: Int, screenH: Int): Map<WidgetKind, WidgetSpot> {
        if (screenW <= 0 || screenH <= 0) return spots
        fun w(s: WidgetSpot) = (s.wDp * 1000 + screenW - 1) / screenW
        fun h(s: WidgetSpot) = (s.hDp * 1000 + screenH - 1) / screenH
        val out = LinkedHashMap<WidgetKind, WidgetSpot>()
        for (kind in order) {
            val spot = clamp(spots[kind] ?: continue, screenW, screenH)
            val hit = out.values.any { t -> spot.x < t.x + w(t) && t.x < spot.x + w(spot) && spot.y < t.y + h(t) && t.y < spot.y + h(spot) }
            // No room at its size: it tries the base size, then shrinks to the smallest before it would overlap.
            out[kind] = if (!hit) spot else listOf(spot.scale, 100, WidgetSpot.MIN_SCALE).distinct().firstNotNullOfOrNull { sc ->
                findOpen(out.values.toList(), screenW, screenH, sc, spot.size)
            } ?: clamp(spot, screenW, screenH)
        }
        spots.forEach { (k, v) -> if (k !in out) out[k] = v }
        return out
    }

    fun storeSpots(spots: Map<WidgetKind, WidgetSpot>): String =
        spots.entries.joinToString(",") { (k, s) -> "${k.name}:${s.x}:${s.y}:${s.scale}" }

    /** Unknown widgets and broken entries are dropped; the rest are kept on screen. */
    fun parseSpots(stored: String?): Map<WidgetKind, WidgetSpot> = stored.orEmpty().split(',').mapNotNull { entry ->
        val p = entry.split(':')
        if (p.size != 4) return@mapNotNull null
        val kind = WidgetKind.entries.firstOrNull { it.name == p[0] } ?: return@mapNotNull null
        val x = p[1].toIntOrNull() ?: return@mapNotNull null
        val y = p[2].toIntOrNull() ?: return@mapNotNull null
        val s = p[3].toIntOrNull() ?: return@mapNotNull null
        kind to WidgetSpot(x.coerceIn(0, 1000), y.coerceIn(0, 1000), s.coerceIn(WidgetSpot.MIN_SCALE, WidgetSpot.MAX_SCALE))
    }.toMap()

    /** Extra space above a row, in dp: how far it has been moved down the screen. */
    const val GAP_STEP = 16
    const val GAP_MAX = 480

    /**
     * Where Home scrolls to for a row moved [gap] down the screen: [gap] short of [usual], where
     * it would land otherwise, so its space stays above it. Never so far that its [bottom] leaves
     * a [window] this tall: a large space puts the row on the screen's bottom edge. All in pixels.
     */
    fun landing(usual: Int, bottom: Int, gap: Int, window: Int): Int =
        if (gap <= 0) usual else minOf(usual, maxOf(usual - gap, bottom - window))

    fun storeGaps(gaps: Map<RowKind, Int>): String =
        gaps.entries.filter { it.value > 0 }.joinToString(",") { (k, v) -> "${k.name}:$v" }

    fun parseGaps(stored: String?): Map<RowKind, Int> = stored.orEmpty().split(',').mapNotNull { entry ->
        val kind = RowKind.entries.firstOrNull { it.name == entry.substringBefore(':') } ?: return@mapNotNull null
        val v = entry.substringAfter(':', "").toIntOrNull() ?: return@mapNotNull null
        kind to v.coerceIn(0, GAP_MAX)
    }.toMap()
}
