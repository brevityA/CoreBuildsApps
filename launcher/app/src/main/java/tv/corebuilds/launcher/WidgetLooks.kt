package tv.corebuilds.launcher

import android.graphics.Color
import android.view.View

/** A widget's own colour: its label, edge light, gauge and bars. SAME follows the look, as every widget does until one is picked. */
internal enum class WidgetTint(val argb: Int) {
    SAME(0), CYAN(0xFF22D3EE.toInt()), BLUE(0xFF5AA9FF.toInt()), GREEN(0xFF4ADE80.toInt()), AMBER(0xFFFFB020.toInt()),
    RED(0xFFFF6B6F.toInt()), PINK(0xFFFF7AC6.toInt()), PURPLE(0xFFB58CFF.toInt()), WHITE(0xFFFFFFFF.toInt()),
    /** Any other colour, kept in [WidgetLook.colour]. */
    OWN(0),
}

/** The line round a widget at rest. SAME is the look's own edge. */
internal enum class WidgetBorder(val dp: Float, val label: Int) {
    SAME(0f, R.string.widget_same), NONE(0f, R.string.widget_border_none), THIN(1.5f, R.string.widget_border_thin), THICK(3f, R.string.widget_border_thick),
}

/** A widget's corners. SAME follows the look's cards. */
internal enum class WidgetCorners(val radiusDp: Int, val label: Int) {
    SAME(0, R.string.widget_same), SQUARE(3, R.string.widget_corners_square), ROUND(16, R.string.widget_corners_round),
    EXTRA(28, R.string.widget_corners_extra), CUT(2, R.string.widget_corners_cut),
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
    /** The clock only. */
    val face: ClockFace = ClockFace.STANDARD,
    val size: WidgetSize = WidgetSize.MEDIUM,
    val border: WidgetBorder = WidgetBorder.SAME,
    val corners: WidgetCorners = WidgetCorners.SAME,
    /** The card itself in a shade of the widget's colour. */
    val fill: Boolean = false,
    /** With [WidgetTint.OWN] only; 0 otherwise. */
    val colour: Int = 0,
    /** A picture behind the words: its file in [WidgetPictures], or empty. */
    val picture: String = "",
) {
    val plain get() = this == WidgetLook()

    /** The widget's own colour, 0 when it follows the look. */
    val argb get() = if (tint == WidgetTint.OWN) colour else tint.argb

    /** Parts after the first four are written only as far as the last one changed, so what older versions wrote stays the same. */
    private fun stored(): String {
        val d = WidgetLook()
        val more = listOf(face.name, size.name, border.name, corners.name, if (fill) "1" else "0", if (tint == WidgetTint.OWN) "%06X".format(java.util.Locale.ROOT, colour and 0xFFFFFF) else "", picture)
        val last = listOf(face != d.face, size != d.size, border != d.border, corners != d.corners, fill, tint == WidgetTint.OWN, picture.isNotEmpty()).lastIndexOf(true)
        return (listOf(box?.name.orEmpty(), tint.name, through.toString(), text.toString()) + more.take(last + 1)).joinToString("/")
    }

    companion object {
        /** No further than 30: past that, text no longer reads over a white wallpaper (WidgetLooksTest). */
        val THROUGH = listOf(0, 10, 20, 30)
        val TEXT = listOf(85, 100, 115)

        fun stored(looks: Map<WidgetKind, WidgetLook>): String = looks.entries.filter { !it.value.plain }
            .joinToString(",") { (k, l) -> "${k.name}:${l.stored()}" }

        /** Unknown widgets are dropped; an unknown part falls back to the shared look. */
        fun parse(stored: String?): Map<WidgetKind, WidgetLook> = stored.orEmpty().split(',').mapNotNull { entry ->
            val kind = WidgetKind.entries.firstOrNull { it.name == entry.substringBefore(':') } ?: return@mapNotNull null
            val part = entry.substringAfter(':', "").split('/')
            val tint = WidgetTint.entries.firstOrNull { it.name == part.getOrNull(1) } ?: WidgetTint.SAME
            val colour = part.getOrNull(9)?.takeIf { tint == WidgetTint.OWN && it.length == 6 }?.toIntOrNull(16)
            val look = WidgetLook(
                box = WidgetStyle.entries.firstOrNull { it.name == part.getOrNull(0) },
                tint = if (tint == WidgetTint.OWN && colour == null) WidgetTint.SAME else tint,
                through = part.getOrNull(2)?.toIntOrNull()?.takeIf { it in THROUGH } ?: 0,
                text = part.getOrNull(3)?.toIntOrNull()?.takeIf { it in TEXT } ?: 100,
                face = ClockFace.entries.firstOrNull { it.name == part.getOrNull(4) } ?: ClockFace.STANDARD,
                size = WidgetSize.entries.firstOrNull { it.name == part.getOrNull(5) } ?: WidgetSize.MEDIUM,
                border = WidgetBorder.entries.firstOrNull { it.name == part.getOrNull(6) } ?: WidgetBorder.SAME,
                corners = WidgetCorners.entries.firstOrNull { it.name == part.getOrNull(7) } ?: WidgetCorners.SAME,
                fill = part.getOrNull(8) == "1",
                colour = colour?.let { it or 0xFF000000.toInt() } ?: 0,
                picture = part.getOrNull(10)?.takeIf(WidgetPictures::named).orEmpty(),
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

/** A change that needs a card to be seen on (its colour, a picture): a widget with no box is given one. */
private fun LauncherActivity.setWidgetLookOnCard(kind: WidgetKind, change: (WidgetLook) -> WidgetLook) {
    val boxed = widgetCard(kind)?.showsEdge ?: (widgetStyleOf(kind) != WidgetStyle.BARE)
    val hub = state.settings.widgetPlace == WidgetPlace.HUB
    updateSettings { s ->
        val next = change(s.widgetLooks[kind] ?: WidgetLook()).let { if (!boxed && hub) it.copy(box = WidgetStyle.CARD) else it }
        s.copy(widgetLooks = if (next.plain) s.widgetLooks - kind else s.widgetLooks + (kind to next),
            widgetStyles = if (!boxed && !hub) s.widgetStyles + (kind to WidgetStyle.CARD) else s.widgetStyles)
    }
}

internal fun LauncherActivity.setWidgetPicture(kind: WidgetKind, name: String) = recorded(getString(R.string.widget_picture)) {
    if (name.isEmpty()) setWidgetLook(kind) { it.copy(picture = "") } else setWidgetLookOnCard(kind) { it.copy(picture = name) }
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
    // A picture fills the Photos widget: it has no box, words or plate to choose.
    val photos = kind.base == WidgetKind.PHOTOS
    if (!photos) items += (if (s.widgetPlace == WidgetPlace.HUB) {
        cycle(getString(R.string.widget_box), listOf<WidgetStyle?>(null) + WidgetStyle.entries, look.box, { it?.let(::widgetStyleLabel) ?: same }) { v -> setWidgetLook(kind) { it.copy(box = v) } }
            .copy(changed = look.box != null, reset = look.box?.let { { setWidgetLook(kind) { l -> l.copy(box = null) } } })
    } else cycle(getString(R.string.widget_box), WidgetStyle.entries, widgetStyleOf(kind), ::widgetStyleLabel, default = WidgetStyle.default(kind)) { v ->
        updateSettings { it.copy(widgetStyles = it.widgetStyles + (kind to v)) }
    }).copy(section = getString(R.string.widget_section_look))
    if (kind == WidgetKind.CLOCK) items += clockFaceItem()
    items += widgetSizeItem(kind).let { if (photos) it.copy(section = getString(R.string.widget_section_look)) else it }
    items += cycle(getString(R.string.colour_custom), WidgetTint.entries, look.tint, { widgetTintLabel(it) }, default = WidgetTint.SAME) { v ->
        setWidgetLook(kind) { it.copy(tint = v, colour = if (v == WidgetTint.OWN) ownStart(it.argb) else 0) }
    }
    if (look.tint == WidgetTint.OWN) items += ownColourItems(kind, look.colour)
    if (!photos) items += toggle(getString(R.string.widget_fill), look.fill, getString(R.string.widget_fill_meta), default = false) { v ->
        if (v) setWidgetLookOnCard(kind) { it.copy(fill = true) } else setWidgetLook(kind) { it.copy(fill = false) }
    }
    if (!photos) items += PanelItem(getString(R.string.widget_picture), value = getString(if (look.picture.isEmpty()) R.string.widget_picture_none else R.string.widget_picture_chosen),
        kind = ItemKind.NAV, changed = look.picture.isNotEmpty(), reset = if (look.picture.isEmpty()) null else { { setWidgetPicture(kind, "") } }) { panel.push { widgetPicturePage(kind) } }
    items += cycle(getString(R.string.widget_border), WidgetBorder.entries, look.border, { getString(it.label) }, default = WidgetBorder.SAME) { v -> setWidgetLook(kind) { it.copy(border = v) } }
    items += cycle(getString(R.string.widget_corners), WidgetCorners.entries, look.corners, { getString(it.label) }, default = WidgetCorners.SAME) { v -> setWidgetLook(kind) { it.copy(corners = v) } }
    // Only a card with no picture has a plate the wallpaper can show through.
    if (!photos && widgetCard(kind)?.takesThrough != false || look.through > 0) {
        items += cycle(getString(R.string.widget_through), WidgetLook.THROUGH, look.through, { if (it == 0) getString(R.string.widget_through_none) else "$it%" },
            meta = getString(R.string.widget_through_meta), default = 0) { v -> setWidgetLook(kind) { it.copy(through = v) } }
    }
    // Photos and App shortcuts are pictures: no text to size.
    if (!photos && kind.base != WidgetKind.APPS) items += cycle(getString(R.string.text_size), WidgetLook.TEXT, look.text, { "$it%" }, default = 100) { v -> setWidgetLook(kind) { it.copy(text = v) } }

    val content = ArrayList<PanelItem>()
    // Big is the time alone: nothing to leave out.
    WidgetPart.entries.filter { it.kind == kind && !look.face.alone }.forEach { part ->
        content += toggle(getString(part.label), shows.has(part), default = true) { v -> setWidgetShows { it.copy(off = if (v) it.off - part else it.off + part) } }
    }
    content += ownWidgetItems(kind)
    if (kind == WidgetKind.WEATHER) content += weatherWidgetItems()
    if (kind == WidgetKind.CLOCK) content += if (s.weather && !shows.has(WidgetPart.WEATHER)) listOf(hourFormatItem()) else clockItems()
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
    if (content.isNotEmpty()) {
        content[0] = content[0].copy(section = getString(R.string.widget_section_shows))
        // What these hold is the first thing to choose, and the only thing that tells two of them apart.
        if (ownWidgetItems(kind).isNotEmpty()) items.addAll(0, content) else items += content
    }

    if (!look.plain || shows != shows.without(kind) || s != s.withoutContents(kind)) items += PanelItem(getString(R.string.widget_reset), meta = getString(R.string.widget_reset_meta)) {
        updateSettings { it.copy(widgetLooks = it.widgetLooks - kind, widgetShows = it.widgetShows.without(kind)).withoutContents(kind) }
    }
    return page(Widgets.name(this, kind), items)
}

/** What the newer widgets show, on their page and in their own menu. */
internal fun LauncherActivity.ownWidgetItems(kind: WidgetKind): List<PanelItem> = when (kind.base) {
    WidgetKind.COUNTDOWN -> countdownItems(kind)
    WidgetKind.PHOTOS -> photosItems(kind)
    WidgetKind.APPS -> listOf(widgetAppsItem(kind))
    else -> emptyList()
}

/** [kind]'s contents as they came. The pictures added to Photos stay: they are the user's, not a setting. */
internal fun HomeSettings.withoutContents(kind: WidgetKind): HomeSettings = when (kind.base) {
    WidgetKind.COUNTDOWN -> withCountdown(kind, Countdown())
    WidgetKind.PHOTOS -> withPhotos(kind, photosOf(kind).copy(minutes = WidgetPhotos().minutes))
    WidgetKind.APPS -> withApps(kind, emptyList())
    else -> this
}

/** Your own starts from the colour the widget [had]; from the accent when that was none or white, which have no hue to turn. */
internal fun ownStart(had: Int): Int {
    fun hued(c: Int) = c != 0 && FloatArray(3).also { Color.colorToHSV(c, it) }[1] >= 0.1f
    return listOf(had, Accent.primary).firstOrNull(::hued) ?: WidgetTint.BLUE.argb
}

private fun LauncherActivity.ownColourItems(kind: WidgetKind, colour: Int): List<PanelItem> {
    val hsv = FloatArray(3).also { Color.colorToHSV(colour, it) }
    fun set(h: Float = hsv[0], sat: Float = hsv[1], v: Float = hsv[2]) = setWidgetLook(kind) { it.copy(colour = Color.HSVToColor(floatArrayOf(h, sat, v))) }
    return listOf(
        slider(getString(R.string.colour_hue), Math.round(hsv[0] / 10f) * 10 % 360, 0, 350, 10, getString(R.string.colour_hue_meta), label = { "$it°" }) { set(h = it.toFloat()) },
        // Not down to 0: grey has no hue to come back to. White is a colour of its own above.
        slider(getString(R.string.colour_saturation), Math.round(hsv[1] * 10f) * 10, 10, 100, 10, null) { set(sat = it / 100f) },
        slider(getString(R.string.colour_brightness), Math.round(hsv[2] * 10f) * 10, 30, 100, 10, getString(R.string.colour_brightness_meta)) { set(v = it / 100f) },
    )
}

/** Small to Wide for every widget; Tall only for the weather, which has the hours to fill it, and only where a widget has a height of its own. */
internal fun LauncherActivity.widgetSizeItem(kind: WidgetKind): PanelItem {
    val hub = state.settings.widgetPlace == WidgetPlace.HUB
    val sizes = WidgetSize.entries.filter { it != WidgetSize.TALL || kind == WidgetKind.WEATHER && !hub }
    val now = widgetLookOf(kind).size.let { if (it in sizes) it else it.inHub }
    return cycle(getString(R.string.widget_size), sizes, now, { getString(when (it) {
        WidgetSize.SMALL -> R.string.widget_size_small
        WidgetSize.MEDIUM -> R.string.widget_size_medium
        WidgetSize.WIDE -> R.string.widget_size_wide
        WidgetSize.TALL -> R.string.widget_size_tall
    }) }, default = WidgetSize.MEDIUM) { v -> setWidgetLook(kind) { it.copy(size = v) } }
}

/** The Weather widget's own settings; with weather off, the switch that starts it. */
internal fun LauncherActivity.weatherWidgetItems(): List<PanelItem> = if (state.settings.weather) weatherItems().reversed()
    else listOf(toggle(getString(R.string.setting_weather), false, getString(R.string.setting_weather_meta), default = HomeSettings().weather) { v ->
        updateSettings { it.copy(weather = v) }
        refreshWidgets()
    })

internal fun LauncherActivity.clockFaceItem() = cycle(getString(R.string.widget_face), ClockFace.entries, widgetLookOf(WidgetKind.CLOCK).face, { getString(it.label) },
    default = ClockFace.STANDARD) { v -> setWidgetLook(WidgetKind.CLOCK) { it.copy(face = v) } }

/** What people look for on the clock itself: its unit, place and hours. Weather off, its switch comes first. */
internal fun LauncherActivity.clockItems(): List<PanelItem> {
    val s = state.settings
    return listOf(hourFormatItem()) + if (s.weather && s.widgetShows.has(WidgetPart.WEATHER)) weatherItems().reversed()
        else listOf(toggle(getString(R.string.setting_weather), false, getString(R.string.setting_weather_meta), default = HomeSettings().weather) { v ->
            updateSettings { it.copy(weather = it.weather || v, widgetShows = it.widgetShows.copy(off = it.widgetShows.off - WidgetPart.WEATHER)) }
            refreshWidgets()
        })
}

internal fun LauncherActivity.widgetCard(kind: WidgetKind): WidgetCard? =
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
    WidgetTint.OWN -> R.string.tint_own
})
