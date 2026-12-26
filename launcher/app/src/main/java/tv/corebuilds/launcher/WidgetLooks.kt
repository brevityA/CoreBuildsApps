package tv.corebuilds.launcher

import android.graphics.Color
import android.view.View

/** A widget's own colour: its label, edge light, gauge and bars. SAME follows the look, as every widget does until one is picked. */
internal enum class WidgetTint(val argb: Int) {
    SAME(0), CYAN(0xFF22D3EE.toInt()), BLUE(0xFF5AA9FF.toInt()), GREEN(0xFF4ADE80.toInt()), AMBER(0xFFFFB020.toInt()),
    RED(0xFFFF6B6F.toInt()), PINK(0xFFFF7AC6.toInt()), PURPLE(0xFFB58CFF.toInt()), WHITE(0xFFFFFFFF.toInt()),
}

/**
 * One widget's look on top of the one all the widgets share. Every part starts as "same as the others",
 * so a Home nobody changed is drawn as it always was. [box] applies above the rows only: a free widget
 * keeps the box it has in [HomeSettings.widgetStyles], chosen before these existed.
 */
internal data class WidgetLook(
    val box: WidgetStyle? = null,
    val tint: WidgetTint = WidgetTint.SAME,
    /** Percent of the wallpaper let through a card's plate. */
    val through: Int = 0,
    /** Text size, percent of the widget's own. */
    val text: Int = 100,
) {
    val plain get() = this == WidgetLook()

    companion object {
        /** No further than 30: past that, text no longer reads over a white wallpaper (WidgetLooksTest). */
        val THROUGH = listOf(0, 10, 20, 30)
        val TEXT = listOf(85, 100, 115)

        fun stored(looks: Map<WidgetKind, WidgetLook>): String = looks.entries.filter { !it.value.plain }
            .joinToString(",") { (k, l) -> "${k.name}:${l.box?.name.orEmpty()}/${l.tint.name}/${l.through}/${l.text}" }

        /** Unknown widgets are dropped; an unknown part falls back to the shared look. */
        fun parse(stored: String?): Map<WidgetKind, WidgetLook> = stored.orEmpty().split(',').mapNotNull { entry ->
            val kind = WidgetKind.entries.firstOrNull { it.name == entry.substringBefore(':') } ?: return@mapNotNull null
            val part = entry.substringAfter(':', "").split('/')
            val look = WidgetLook(
                box = WidgetStyle.entries.firstOrNull { it.name == part.getOrNull(0) },
                tint = WidgetTint.entries.firstOrNull { it.name == part.getOrNull(1) } ?: WidgetTint.SAME,
                through = part.getOrNull(2)?.toIntOrNull()?.takeIf { it in THROUGH } ?: 0,
                text = part.getOrNull(3)?.toIntOrNull()?.takeIf { it in TEXT } ?: 100,
            )
            if (look.plain) null else kind to look
        }.toMap()
    }
}

/** A line or picture a widget can leave out. What it is for (the time, memory, the first show, the game) always stays. */
internal enum class WidgetPart(val kind: WidgetKind, val label: Int) {
    DATE(WidgetKind.CLOCK, R.string.widget_part_date),
    WEATHER(WidgetKind.CLOCK, R.string.widget_part_weather),
    CPU(WidgetKind.STATS, R.string.widget_part_cpu),
    NETWORK(WidgetKind.STATS, R.string.widget_part_network),
    SCREEN(WidgetKind.STATS, R.string.widget_part_screen),
    HEAT(WidgetKind.STATS, R.string.widget_meter_heat),
    STORAGE(WidgetKind.STATS, R.string.widget_part_storage),
    PICTURE(WidgetKind.UP_NEXT, R.string.widget_part_picture),
}

/** What the widgets show: parts switched off, how many shows Up next lists, and the leagues Scores keeps to (none = all followed). */
internal data class WidgetShows(
    val off: Set<WidgetPart> = emptySet(),
    val next: Int = NEXT_MAX,
    val leagues: Set<String> = emptySet(),
) {
    fun has(part: WidgetPart) = part !in off

    /** The games the Scores widget turns through; a league no longer followed does not empty it. */
    fun games(all: List<Scores.Game>, followed: List<String>): List<Scores.Game> {
        val keep = leagues.filter { it in followed }.mapNotNull { Scores.league(it)?.label }
        return if (keep.isEmpty()) all else all.filter { it.league in keep }
    }

    fun stored(): String = listOf(off.joinToString("+") { it.name }, next.toString(), leagues.joinToString("+")).joinToString(";")

    /** This widget's own choices put back, the others' left alone. */
    fun without(kind: WidgetKind): WidgetShows = copy(
        off = off.filterTo(LinkedHashSet()) { it.kind != kind },
        next = if (kind == WidgetKind.UP_NEXT) NEXT_MAX else next,
        leagues = if (kind == WidgetKind.SCORES) emptySet() else leagues,
    )

    companion object {
        const val NEXT_MAX = 3

        fun parse(stored: String?): WidgetShows {
            val part = stored?.split(';') ?: return WidgetShows()
            return WidgetShows(
                part.getOrNull(0).orEmpty().split('+').mapNotNullTo(LinkedHashSet()) { n -> WidgetPart.entries.firstOrNull { it.name == n } },
                part.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..NEXT_MAX } ?: NEXT_MAX,
                part.getOrNull(2).orEmpty().split('+').filterTo(LinkedHashSet()) { Scores.league(it) != null },
            )
        }
    }
}

/** [color] moved to white, or to black on a light [ground], until it reads there. */
internal fun legibleOn(color: Int, ground: Int, ratio: Double = 4.5): Int {
    val toward = if (Palette.luminance(ground) > 0.18) Color.BLACK else Color.WHITE
    var c = color or 0xFF000000.toInt()
    var step = 0
    while (Palette.contrast(c, ground) < ratio && step++ < 24) c = Palette.mix(c, toward, 0.12f)
    return c
}

internal fun LauncherActivity.widgetLookOf(kind: WidgetKind) = state.settings.widgetLooks[kind] ?: WidgetLook()

private fun LauncherActivity.setWidgetLook(kind: WidgetKind, change: (WidgetLook) -> WidgetLook) = updateSettings { s ->
    val next = change(s.widgetLooks[kind] ?: WidgetLook())
    s.copy(widgetLooks = if (next.plain) s.widgetLooks - kind else s.widgetLooks + (kind to next))
}

private fun LauncherActivity.setWidgetShows(change: (WidgetShows) -> WidgetShows) = updateSettings { it.copy(widgetShows = change(it.widgetShows)) }

/** Opens [kind]'s own page: its look, then what it shows. */
internal fun LauncherActivity.widgetPageItem(kind: WidgetKind, title: String = getString(R.string.widget_page)) =
    PanelItem(title, meta = getString(R.string.widget_page_meta), kind = ItemKind.NAV) { panel.push { widgetPage(kind) } }

internal fun LauncherActivity.widgetPage(kind: WidgetKind): PanelPage {
    val s = state.settings
    val look = widgetLookOf(kind)
    val shows = s.widgetShows
    val same = getString(R.string.widget_same)
    val items = ArrayList<PanelItem>()
    items += (if (s.widgetPlace == WidgetPlace.HUB) {
        cycle(getString(R.string.widget_box), listOf<WidgetStyle?>(null) + WidgetStyle.entries, look.box, { it?.let(::widgetStyleLabel) ?: same }) { v -> setWidgetLook(kind) { it.copy(box = v) } }
            .copy(changed = look.box != null, reset = look.box?.let { { setWidgetLook(kind) { l -> l.copy(box = null) } } })
    } else cycle(getString(R.string.widget_box), WidgetStyle.entries, widgetStyleOf(kind), ::widgetStyleLabel, default = WidgetStyle.default(kind)) { v ->
        updateSettings { it.copy(widgetStyles = it.widgetStyles + (kind to v)) }
    }).copy(section = getString(R.string.widget_section_look))
    items += cycle(getString(R.string.colour_custom), WidgetTint.entries, look.tint, { widgetTintLabel(it) }, default = WidgetTint.SAME) { v -> setWidgetLook(kind) { it.copy(tint = v) } }
    // Only a card with no picture has a plate the wallpaper can show through.
    if (widgetCard(kind)?.takesThrough != false || look.through > 0) {
        items += cycle(getString(R.string.widget_through), WidgetLook.THROUGH, look.through, { if (it == 0) getString(R.string.widget_through_none) else "$it%" },
            meta = getString(R.string.widget_through_meta), default = 0) { v -> setWidgetLook(kind) { it.copy(through = v) } }
    }
    items += cycle(getString(R.string.text_size), WidgetLook.TEXT, look.text, { "$it%" }, default = 100) { v -> setWidgetLook(kind) { it.copy(text = v) } }

    val content = ArrayList<PanelItem>()
    WidgetPart.entries.filter { it.kind == kind }.forEach { part ->
        content += toggle(getString(part.label), shows.has(part), default = true) { v -> setWidgetShows { it.copy(off = if (v) it.off - part else it.off + part) } }
    }
    if (kind == WidgetKind.UP_NEXT) content += cycle(getString(R.string.widget_next_count), (1..WidgetShows.NEXT_MAX).toList(), shows.next, { it.toString() }, default = WidgetShows.NEXT_MAX) { v ->
        setWidgetShows { it.copy(next = v) }
    }
    if (kind == WidgetKind.SCORES && Scores.enabled(this)) {
        val followed = Scores.leagues(this)
        val kept = shows.leagues.filter { it in followed }.toSet().ifEmpty { followed.toSet() }
        // One league is all of them: nothing to choose.
        if (followed.size > 1) followed.forEach { id ->
            content += toggle(Scores.league(id)?.label ?: id, id in kept, default = true) { v ->
                val next = if (v) kept + id else kept - id
                // The last one stays on; all of them is the same as choosing none.
                if (next.isNotEmpty()) setWidgetShows { it.copy(leagues = if (next.size == followed.size) emptySet() else next) }
            }
        }
    }
    if (content.isNotEmpty()) { content[0] = content[0].copy(section = getString(R.string.widget_section_shows)); items += content }

    if (!look.plain || shows != shows.without(kind)) items += PanelItem(getString(R.string.widget_reset), meta = getString(R.string.widget_reset_meta)) {
        updateSettings { it.copy(widgetLooks = it.widgetLooks - kind, widgetShows = it.widgetShows.without(kind)) }
    }
    return page(Widgets.name(this, kind), items)
}

private fun LauncherActivity.widgetCard(kind: WidgetKind): WidgetCard? =
    (0 until widgetLayer.childCount).map { widgetLayer.getChildAt(it) }.filterIsInstance<WidgetCard>().firstOrNull { it.widget == kind && it.visibility == View.VISIBLE }

private fun LauncherActivity.widgetTintLabel(t: WidgetTint): String = getString(when (t) {
    WidgetTint.SAME -> R.string.widget_same
    WidgetTint.CYAN -> R.string.tint_cyan
    WidgetTint.BLUE -> R.string.tint_blue
    WidgetTint.GREEN -> R.string.tint_green
    WidgetTint.AMBER -> R.string.tint_amber
    WidgetTint.RED -> R.string.tint_red
    WidgetTint.PINK -> R.string.tint_pink
    WidgetTint.PURPLE -> R.string.tint_purple
    WidgetTint.WHITE -> R.string.icon_fx_colour_white
})
