package tv.corebuilds.launcher

/**
 * Make it yours: four questions about how this TV is used, each answer setting several of Home's
 * settings at once. Every answer touches its own settings only, so the four can be answered in
 * any order and an answer can be changed without undoing another. Nothing here changes the
 * theme, fonts or text size (those rebuild Home); the first-run setup asks for the look.
 */
internal object MakeItYours {

    /** What the TV is mostly for: which rows lead and whether inputs show. */
    enum class Use { APPS, LIVE, GAMES, MIXED }

    /** How much Home shows besides your apps. */
    enum class Busy { CALM, BALANCED, FULL }

    /** How Home moves: focus, rows rising in, apps opening, the start-up mark. */
    enum class Moves { LIVELY, SMOOTH, QUICK, STILL }

    /** What sits behind Home. Wallpaper is chosen in its own picker after the questions. */
    enum class Behind { ARTWORK, GLOW, PLAIN, WALLPAPER }

    fun apply(s: HomeSettings, use: Use): HomeSettings {
        // The rows this answer puts first, after the widgets; the rest keep their order.
        val lead = when (use) {
            Use.APPS -> listOf(RowKind.FAVOURITES, RowKind.CONTINUE)
            Use.LIVE -> listOf(RowKind.INPUTS, RowKind.FAVOURITES, RowKind.CONTINUE)
            Use.GAMES -> listOf(RowKind.INPUTS, RowKind.FAVOURITES)
            Use.MIXED -> listOf(RowKind.FAVOURITES, RowKind.CONTINUE, RowKind.INPUTS)
        }
        // Widgets keep their place; the lead rows come first among the rest, the others keep their order.
        val others = s.rowOrder.filter { it != RowKind.WIDGETS }
        val order = (lead + others.filter { it !in lead }).toMutableList()
        val widgetsAt = s.rowOrder.indexOf(RowKind.WIDGETS)
        if (widgetsAt >= 0) order.add(widgetsAt.coerceAtMost(order.size), RowKind.WIDGETS)
        return s.copy(
            rowOrder = order,
            showFavourites = true,
            showContinue = use != Use.GAMES,
            showInputs = use != Use.APPS,
        )
    }

    fun apply(s: HomeSettings, busy: Busy): HomeSettings = when (busy) {
        Busy.CALM -> s.copy(showWidgets = false, showRecents = false, showChannels = false, mediaRows = false,
            glance = false, showHints = false, honeycomb = false)
        Busy.BALANCED -> s.copy(showWidgets = true, showRecents = true, showChannels = false, mediaRows = true,
            glance = true, showHints = true, honeycomb = true)
        Busy.FULL -> s.copy(showWidgets = true, showRecents = true, showChannels = true, mediaRows = true,
            glance = true, showHints = true, honeycomb = true)
    }

    fun apply(s: HomeSettings, moves: Moves): HomeSettings {
        val (level, feel, launch) = when (moves) {
            Moves.LIVELY -> Triple(MotionLevel.FULL, MotionFeel.SPRINGY, LaunchStyle.COVER)
            Moves.SMOOTH -> Triple(MotionLevel.FULL, MotionFeel.LOOK, LaunchStyle.GROW)
            Moves.QUICK -> Triple(MotionLevel.FULL, MotionFeel.SNAPPY, LaunchStyle.FADE)
            Moves.STILL -> Triple(MotionLevel.REDUCED, MotionFeel.CALM, LaunchStyle.FADE)
        }
        return s.copy(bootIntro = moves == Moves.LIVELY || moves == Moves.SMOOTH,
            style = s.style.copy(motion = level, feel = feel, launch = launch))
    }

    fun apply(s: HomeSettings, behind: Behind): HomeSettings = when (behind) {
        Behind.ARTWORK -> s.copy(backdrop = Backdrop.FOCUSED_APP, dim = Dim.MEDIUM)
        Behind.GLOW -> s.copy(backdrop = Backdrop.CORE_BUILDS, dim = Dim.MEDIUM)
        Behind.PLAIN -> s.copy(backdrop = Backdrop.VOID, dim = Dim.MEDIUM)
        Behind.WALLPAPER -> s.copy(backdrop = Backdrop.WALLPAPER, dim = Dim.MEDIUM)
    }

    /** The answer Home already matches, if any: answering it again would change nothing. */
    fun <T> current(s: HomeSettings, answers: List<T>, apply: (HomeSettings, T) -> HomeSettings): T? =
        answers.firstOrNull { apply(s, it) == s }
}
