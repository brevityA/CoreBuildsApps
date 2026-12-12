package tv.corebuilds.launcher

/** Widgets float anywhere over the wallpaper, or sit together as one row among the others. */
internal enum class WidgetPlace { FREE, ROW }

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

/**
 * A free widget's place and size. [x] and [y] are its top-left corner in thousandths of the
 * screen, so a moved widget keeps its place on a 720p or 4K output; [scale] is a percentage of
 * the widget's base size.
 */
internal data class WidgetSpot(val x: Int, val y: Int, val scale: Int = 100) {
    companion object {
        const val STEP = 20
        const val MIN_SCALE = 70
        const val MAX_SCALE = 180
        const val SCALE_STEP = 10
        /** The base size of a widget at 100%, in dp. */
        const val BASE_W = 260
        const val BASE_H = 140
    }
}

internal object Placement {
    /** The spot moved by one press ([dx], [dy] in -1..1) and kept whole on a screen of [screenW]×[screenH] dp. */
    fun nudge(spot: WidgetSpot, dx: Int, dy: Int, screenW: Int, screenH: Int, fast: Boolean = false): WidgetSpot {
        val step = if (fast) WidgetSpot.STEP * 3 else WidgetSpot.STEP
        return clamp(spot.copy(x = spot.x + dx * step, y = spot.y + dy * step), screenW, screenH)
    }

    fun resize(spot: WidgetSpot, delta: Int, screenW: Int, screenH: Int): WidgetSpot =
        clamp(spot.copy(scale = (spot.scale + delta * WidgetSpot.SCALE_STEP).coerceIn(WidgetSpot.MIN_SCALE, WidgetSpot.MAX_SCALE)), screenW, screenH)

    /** Keeps the whole widget on screen: its far edges may not pass the screen's. */
    fun clamp(spot: WidgetSpot, screenW: Int, screenH: Int): WidgetSpot {
        val scale = spot.scale.coerceIn(WidgetSpot.MIN_SCALE, WidgetSpot.MAX_SCALE)
        // Rounded up, so a widget at the far edge never pokes a pixel off screen.
        val wThousandths = if (screenW <= 0) 0 else (WidgetSpot.BASE_W * scale / 100 * 1000 + screenW - 1) / screenW
        val hThousandths = if (screenH <= 0) 0 else (WidgetSpot.BASE_H * scale / 100 * 1000 + screenH - 1) / screenH
        return WidgetSpot(spot.x.coerceIn(0, (1000 - wThousandths).coerceAtLeast(0)), spot.y.coerceIn(0, (1000 - hThousandths).coerceAtLeast(0)), scale)
    }

    /**
     * Where a widget with no saved spot starts: the widgets in a row along the open band under
     * the top bar, from the right, wrapping to a second line when the screen is narrow.
     */
    fun defaultSpot(index: Int, screenW: Int, screenH: Int): WidgetSpot {
        if (screenW <= 0 || screenH <= 0) return WidgetSpot(0, 0)
        val gap = 16
        val perLine = ((screenW - 48 + gap) / (WidgetSpot.BASE_W + gap)).coerceAtLeast(1)
        val line = index / perLine
        val col = index % perLine
        val xDp = screenW - 48 - (col + 1) * WidgetSpot.BASE_W - col * gap
        val yDp = 96 + line * (WidgetSpot.BASE_H + gap)
        return clamp(WidgetSpot(xDp * 1000 / screenW, yDp * 1000 / screenH), screenW, screenH)
    }

    /**
     * A spot for a widget added to free widgets that are already placed: the first open place,
     * reading from the top right, that overlaps none of [taken]; the plain default when none is open.
     */
    fun openSpot(taken: List<WidgetSpot>, index: Int, screenW: Int, screenH: Int): WidgetSpot {
        if (screenW <= 0 || screenH <= 0) return WidgetSpot(0, 0)
        fun w(s: WidgetSpot) = (WidgetSpot.BASE_W * s.scale / 100 * 1000 + screenW - 1) / screenW
        fun h(s: WidgetSpot) = (WidgetSpot.BASE_H * s.scale / 100 * 1000 + screenH - 1) / screenH
        val probe = WidgetSpot(0, 0)
        val margin = 12
        // Below the top bar (its foot is about 15% down a 16:9 screen).
        var y = 165
        while (y + h(probe) <= 1000) {
            var x = 1000 - w(probe) - 25
            while (x >= 0) {
                val clear = taken.none { t ->
                    x < t.x + w(t) + margin && t.x < x + w(probe) + margin && y < t.y + h(t) + margin && t.y < y + h(probe) + margin
                }
                if (clear) return WidgetSpot(x, y)
                x -= 25
            }
            y += 25
        }
        return defaultSpot(index, screenW, screenH)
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

    fun storeGaps(gaps: Map<RowKind, Int>): String =
        gaps.entries.filter { it.value > 0 }.joinToString(",") { (k, v) -> "${k.name}:$v" }

    fun parseGaps(stored: String?): Map<RowKind, Int> = stored.orEmpty().split(',').mapNotNull { entry ->
        val kind = RowKind.entries.firstOrNull { it.name == entry.substringBefore(':') } ?: return@mapNotNull null
        val v = entry.substringAfter(':', "").toIntOrNull() ?: return@mapNotNull null
        kind to v.coerceIn(0, GAP_MAX)
    }.toMap()
}
