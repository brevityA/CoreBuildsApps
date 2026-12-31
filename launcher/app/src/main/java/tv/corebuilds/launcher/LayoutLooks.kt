package tv.corebuilds.launcher

import android.view.View

/** Control Room's arrangements: where the picture sits, and how much of the screen it has. */
internal enum class Arrange { LEFT, RIGHT, WIDE, FULL }

/** The outline of a layout's app tiles, cards and picture. */
internal enum class TileShape { CUT, ROUND, SQUARE }

/**
 * What one of Core's own layouts has been set to. Each layout keeps its own and shows only the
 * choices it has a use for; the defaults are the layout as it comes.
 */
internal data class StageLook(
    val arrange: Arrange = Arrange.LEFT,
    /** Control Room: how many shows sit beside the picture, 0 to [NEXT_MAX]. */
    val next: Int = NEXT_MAX,
    /** Now Line: shows on each side of now, 1 or 2. */
    val sides: Int = 2,
    /** Apps opened lately fill the places shows leave empty. */
    val opened: Boolean = true,
    val shape: TileShape = TileShape.CUT,
    /** How many favourites the layout shows; 0 is all of them. */
    val apps: Int = 0,
    /** HDMI inputs among the apps; the Inputs switch for the whole of Home comes first. */
    val inputs: Boolean = true,
    val numbers: Boolean = true,
    /** Control Room: the name under an app whose picture is wide enough to carry it; the others always have theirs. */
    val names: Boolean = true,
    /** The apps along the top instead of the bottom. */
    val barTop: Boolean = false,
    /** What the app in focus has on, as a picture; off shows the app alone. */
    val art: Boolean = true,
    /** Now Line and Hive: the large title over the layout. */
    val headline: Boolean = true,
    /** Hive: the widget cells left out. */
    val off: Set<WidgetKind> = emptySet(),
) {
    /** Only what differs from the default, as name=value. */
    fun stored(): String {
        val d = StageLook()
        return listOfNotNull(
            "arrange=${arrange.name}".takeIf { arrange != d.arrange }, "next=$next".takeIf { next != d.next }, "sides=$sides".takeIf { sides != d.sides },
            "opened=$opened".takeIf { opened != d.opened }, "shape=${shape.name}".takeIf { shape != d.shape }, "apps=$apps".takeIf { apps != d.apps },
            "inputs=$inputs".takeIf { inputs != d.inputs }, "numbers=$numbers".takeIf { numbers != d.numbers }, "names=$names".takeIf { names != d.names }, "barTop=$barTop".takeIf { barTop != d.barTop },
            "art=$art".takeIf { art != d.art }, "headline=$headline".takeIf { headline != d.headline },
            "off=${off.joinToString("+") { it.name }}".takeIf { off.isNotEmpty() },
        ).joinToString(",")
    }

    companion object {
        const val NEXT_MAX = 3
        val APPS = listOf(0, 3, 4, 5, 6, 8)
        /** The widgets Hive has cells for. */
        val CELLS = listOf(WidgetKind.CLOCK, WidgetKind.STATS, WidgetKind.UP_NEXT, WidgetKind.SCORES)

        /** Anything missing, unknown or out of range is the default. */
        fun parse(stored: String): StageLook {
            val v = stored.split(',').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
            val d = StageLook()
            fun flag(key: String, default: Boolean) = v[key]?.toBooleanStrictOrNull() ?: default
            return StageLook(
                arrange = Arrange.entries.firstOrNull { it.name == v["arrange"] } ?: d.arrange,
                next = v["next"]?.toIntOrNull()?.takeIf { it in 0..NEXT_MAX } ?: d.next,
                sides = v["sides"]?.toIntOrNull()?.takeIf { it in 1..2 } ?: d.sides,
                opened = flag("opened", d.opened),
                shape = TileShape.entries.firstOrNull { it.name == v["shape"] } ?: d.shape,
                apps = v["apps"]?.toIntOrNull()?.takeIf { it in APPS } ?: d.apps,
                inputs = flag("inputs", d.inputs),
                numbers = flag("numbers", d.numbers),
                names = flag("names", d.names),
                barTop = flag("barTop", d.barTop),
                art = flag("art", d.art),
                headline = flag("headline", d.headline),
                off = v["off"].orEmpty().split('+').mapNotNullTo(LinkedHashSet()) { n -> CELLS.firstOrNull { it.name == n } },
            )
        }
    }
}

/** The three layouts' own settings, stored together under one key. */
internal data class LayoutLooks(private val looks: Map<HomeLayout, StageLook> = emptyMap()) {
    fun of(layout: HomeLayout): StageLook = looks[layout] ?: StageLook()

    /** A layout back at its defaults is not kept, so putting everything back leaves nothing changed. */
    fun with(layout: HomeLayout, look: StageLook) = LayoutLooks(if (look == StageLook()) looks - layout else looks + (layout to look))

    fun stored(): String = looks.entries.joinToString(";") { "${it.key.name}:${it.value.stored()}" }

    companion object {
        fun parse(stored: String?): LayoutLooks = stored.orEmpty().split(';').fold(LayoutLooks()) { all, part ->
            val at = part.indexOf(':')
            val layout = if (at > 0) HomeLayout.entries.firstOrNull { it.name == part.substring(0, at) } else null
            if (layout == null || layout == HomeLayout.ROWS) all else all.with(layout, StageLook.parse(part.substring(at + 1)))
        }
    }
}

/** Customise › Layout › the layout in use: everything about it that can be changed. Home shows each change as it is made. */
internal fun LauncherActivity.stageLookPage(layout: HomeLayout): PanelPage {
    val s = state.settings
    val look = s.layoutLooks.of(layout)
    val d = StageLook()
    val control = layout == HomeLayout.CONTROL_ROOM
    val line = layout == HomeLayout.NOW_LINE
    val hive = layout == HomeLayout.HIVE
    fun set(change: (StageLook) -> StageLook) = updateSettings { it.copy(layoutLooks = it.layoutLooks.with(layout, change(it.layoutLooks.of(layout)))) }
    val items = buildList {
        if (control) {
            add(cycle(getString(R.string.stage_arrange), Arrange.entries, look.arrange, { getString(when (it) {
                Arrange.LEFT -> R.string.stage_arrange_left
                Arrange.RIGHT -> R.string.stage_arrange_right
                Arrange.WIDE -> R.string.stage_arrange_wide
                Arrange.FULL -> R.string.stage_arrange_full
            }) }, getString(R.string.stage_arrange_meta), default = d.arrange) { v -> set { it.copy(arrange = v) } })
            add(cycle(getString(R.string.stage_next), (0..StageLook.NEXT_MAX).toList(), look.next, { if (it == 0) getString(R.string.value_off) else it.toString() },
                getString(R.string.stage_next_meta), default = d.next) { v -> set { it.copy(next = v) } })
        }
        if (line) add(cycle(getString(R.string.stage_sides), listOf(1, 2), look.sides, { it.toString() },
            getString(R.string.stage_sides_meta), default = d.sides) { v -> set { it.copy(sides = v) } })
        if (!hive) add(toggle(getString(R.string.stage_fill_opened), look.opened, getString(R.string.stage_fill_opened_meta), default = d.opened) { v -> set { it.copy(opened = v) } })
        if (!line) add(toggle(getString(if (hive) R.string.stage_cell_art else R.string.stage_art), look.art,
            getString(R.string.stage_art_meta), default = d.art) { v -> set { it.copy(art = v) } })
        if (!control) add(toggle(getString(R.string.stage_headline), look.headline, getString(R.string.stage_headline_meta), default = d.headline) { v -> set { it.copy(headline = v) } })
        if (hive) StageLook.CELLS.forEachIndexed { i, kind ->
            // The Scores cell needs Scores on and its widget chosen; its own page says how.
            val item = toggle(if (kind == WidgetKind.STATS) getString(R.string.widget_meter_memory) else Widgets.name(this@stageLookPage, kind), kind !in look.off, default = true) { v -> set { it.copy(off = if (v) it.off - kind else it.off + kind) } }
            add(if (i == 0) item.copy(section = getString(R.string.stage_section_cells)) else item)
        }
        add(cycle(getString(R.string.stage_apps), StageLook.APPS, look.apps, { if (it == 0) getString(R.string.watch_apps_all) else it.toString() },
            getString(R.string.stage_apps_meta), default = d.apps) { v -> set { it.copy(apps = v) } }.copy(section = getString(R.string.stage_section_apps)))
        // On here and off for all of Home would show nothing: turning it on turns both on.
        val inputsOn = look.inputs && s.showInputs
        add(PanelItem(getString(R.string.row_inputs), kind = ItemKind.TOGGLE, on = inputsOn) {
            updateSettings { it.copy(showInputs = it.showInputs || !inputsOn, layoutLooks = it.layoutLooks.with(layout, it.layoutLooks.of(layout).copy(inputs = !inputsOn))) }
        })
        if (!hive) {
            add(cycle(getString(R.string.stage_bar), listOf(false, true), look.barTop, { getString(if (it) R.string.stage_bar_top else R.string.place_bottom) },
                default = d.barTop) { v -> set { it.copy(barTop = v) } })
            val row = s.style.row(RowKind.FAVOURITES)
            add(cycle(getString(R.string.stage_tile_size), RowSize.entries - RowSize.FIT, row.size, { if (it == row.size) rowSizeValue(row) else rowSizeLabel(it) },
                getString(R.string.stage_tile_size_meta)) { v -> updateStyle { it.withRow(RowKind.FAVOURITES, it.row(RowKind.FAVOURITES).copy(size = v, scale = 0)) } })
            add(cycle(getString(R.string.stage_shape), TileShape.entries, look.shape, { getString(when (it) {
                TileShape.CUT -> R.string.shape_hex
                TileShape.ROUND -> R.string.shape_rounded
                TileShape.SQUARE -> R.string.shape_sharp
            }) }, default = d.shape) { v -> set { it.copy(shape = v) } })
        }
        if (control) {
            add(toggle(getString(R.string.stage_numbers), look.numbers, default = d.numbers) { v -> set { it.copy(numbers = v) } })
            add(toggle(getString(R.string.stage_names), look.names, getString(R.string.stage_names_meta), default = d.names) { v -> set { it.copy(names = v) } })
        }
        if (look != d || panel.crawling) add(PanelItem(getString(R.string.stage_reset), meta = getString(R.string.stage_reset_meta)) {
            set { StageLook() }
            toast(getString(R.string.page_reset_done, homeLayoutLabel(layout)))
        })
    }
    return page(homeLayoutLabel(layout), items, body = getString(R.string.stage_look_body))
}

/** The way into [stageLookPage] for the layout in use; null for Rows, which has pages of its own. */
internal fun LauncherActivity.stageLookItem(): PanelItem? {
    val layout = state.settings.homeLayout.takeIf { it != HomeLayout.ROWS } ?: return null
    return PanelItem(getString(R.string.stage_look, homeLayoutLabel(layout)), meta = getString(R.string.stage_look_meta), kind = ItemKind.NAV,
        icon = R.drawable.set_layout, changed = state.settings.layoutLooks.of(layout) != StageLook()) { panel.push { stageLookPage(layout) } }
}

/** One arrow within a layout made of an app bar and a set of cards, whichever way round they are. */
internal object StageMoves {
    enum class To { PREVIOUS, NEXT, BAR, CARDS, STAY, LEAVE }

    /** From a tile on the bar. [cards]: there are any to go to. */
    fun fromBar(direction: Int, barTop: Boolean, cards: Boolean): To = when (direction) {
        View.FOCUS_LEFT -> To.PREVIOUS
        View.FOCUS_RIGHT -> To.NEXT
        if (barTop) View.FOCUS_DOWN else View.FOCUS_UP -> if (cards) To.CARDS else To.LEAVE
        else -> To.LEAVE
    }

    /** From card [at] of [count], stacked in a column ([picture] is the arrow toward the picture) or side by side. */
    fun fromCard(direction: Int, barTop: Boolean, column: Boolean, at: Int, count: Int, picture: Int?): To {
        val toBar = if (barTop) View.FOCUS_UP else View.FOCUS_DOWN
        return if (column) when (direction) {
            View.FOCUS_UP -> if (at > 0) To.PREVIOUS else if (toBar == direction) To.BAR else To.LEAVE
            View.FOCUS_DOWN -> if (at < count - 1) To.NEXT else if (toBar == direction) To.BAR else To.LEAVE
            picture -> To.BAR
            else -> To.STAY
        } else when (direction) {
            View.FOCUS_LEFT -> To.PREVIOUS
            View.FOCUS_RIGHT -> To.NEXT
            toBar -> To.BAR
            else -> To.LEAVE
        }
    }
}
