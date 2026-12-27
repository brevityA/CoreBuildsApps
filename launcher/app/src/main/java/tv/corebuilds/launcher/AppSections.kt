package tv.corebuilds.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/** What a section's tab holds, in the order the tabs stand. */
internal enum class SectionTabKind(val label: Int) {
    GAMES(R.string.feed_games), LIVE(R.string.live_title), LISTS(R.string.top_lists), RADIO(R.string.radio_row)
}

/** One tab: its cards, and the row each came from ([from] indexes [rows]), whose settings a held card opens. */
internal data class SectionTab(val kind: SectionTabKind, val rows: List<AppChannel>, val cards: List<WatchItem>, val from: List<Int>) {
    fun rowOf(card: Int): AppChannel = rows[from[card]]
}

/**
 * One app's rows as one framed section: its games from every league in one row, its live channels,
 * its top lists and its radio, a tab each. The rows are still read, hidden and filtered one by one,
 * so every setting a row has goes on working; only how they are shown changes.
 */
internal object AppSections {
    private const val GAMES_MAX = 20
    /** How far ahead a favourite team's game still goes before everyone else's. */
    private const val SOON_MS = 24 * 3_600_000L
    private const val TAB_MAX = 40
    /** The fewest cards each row keeps when several share a tab. */
    private const val SHARE_MIN = 6

    fun id(packageName: String): Long = AppFeeds.rowId(packageName, "\u0000section")

    /** [rows] is every row of every feed app, before any limit; [guides] are the ids of the apps' own guide cards. */
    fun of(rows: List<AppChannel>, guides: Set<Long>, hidden: Set<Long>, now: Long): List<AppChannel> =
        rows.groupBy { it.packageName }.filterKeys { id(it) !in hidden }.mapNotNull { (pkg, all) ->
            val own = all.filter { it.id !in hidden }
            val tabs = listOfNotNull(
                games(own.filter { it.liveKey == null }, guides, now),
                shared(SectionTabKind.LIVE, own.filter { it.liveKey != null && FeedLive.isChannels(it.liveKey) }),
                shared(SectionTabKind.LISTS, own.filter { it.liveKey != null && FeedLive.isList(it.liveKey) }),
                shared(SectionTabKind.RADIO, own.filter { it.liveKey == RadioStations.KEY }),
            )
            if (tabs.isEmpty()) null else AppChannel(id(pkg), pkg, "", tabs.flatMap { it.cards }, tabs = tabs)
        }

    /**
     * Every league together, each game once: your teams' live games, the other live ones, your teams' in the
     * next day, then by start time, then the rest; the app's guide card ends the row. Your teams' games are
     * all kept, however far ahead: only the others give way to the limit.
     */
    internal fun games(rows: List<AppChannel>, guides: Set<Long>, now: Long): SectionTab? {
        val all = rows.flatMapIndexed { i, row -> row.items.map { it to i } }
        val (guide, games) = all.partition { it.first.id in guides }
        fun mine(item: WatchItem) = item.badge?.startsWith("\u2605") == true
        fun rank(item: WatchItem) = when {
            GameCards.live(item, now) -> if (mine(item)) 0 else 1
            item.startMs > now -> if (mine(item) && item.startMs - now <= SOON_MS) 2 else 3
            else -> 4
        }
        val sorted = GameCards.once(games.distinctBy { (item, _) -> item.intentUri ?: item.id }) { it.first }
            .sortedWith(compareBy<Pair<WatchItem, Int>> { rank(it.first) }.thenBy { (item, _) -> if (rank(item) in 2..3) item.startMs else if (mine(item)) 0L else 1L })
        var room = GAMES_MAX - sorted.count { mine(it.first) }
        val kept = sorted.filter { mine(it.first) || room-- > 0 }.take(GAMES_MAX)
        return tab(SectionTabKind.GAMES, rows, kept + guide)
    }

    /** Rows one after another; when they are many each gives its first cards, so the last row is never left out. */
    private fun shared(kind: SectionTabKind, rows: List<AppChannel>): SectionTab? {
        if (rows.isEmpty()) return null
        val each = (TAB_MAX / rows.size).coerceAtLeast(SHARE_MIN)
        return tab(kind, rows, rows.flatMapIndexed { i, row -> row.items.take(each).map { it to i } }.distinctBy { (item, _) -> item.intentUri ?: item.id })
    }

    // The rows go without their cards: a game far down a league must not rebuild the section when it changes.
    private fun tab(kind: SectionTabKind, rows: List<AppChannel>, cards: List<Pair<WatchItem, Int>>): SectionTab? =
        if (cards.isEmpty()) null else SectionTab(kind, rows.map { it.copy(items = emptyList()) }, cards.map { it.first }, cards.map { it.second })
}

/** A tab's name in a section's header: filled with the accent in focus, underlined in it while its cards are the ones shown. */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
internal class SectionTabView(context: Context, val sectionId: Long, val tab: SectionTabKind) : TextView(context) {
    private val pill = GradientDrawable()
    private val line = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    var open = false
        set(value) { field = value; isSelected = value; paintPill() }

    init {
        text = context.getString(tab.label)
        textSize = 14f
        typeface = Type.outfit(context, 600)
        gravity = Gravity.CENTER
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        setPadding(context.dp(14), context.dp(5), context.dp(14), context.dp(6))
        pill.cornerRadius = context.dp(16).toFloat()
        background = pill
        paintPill()
    }

    override fun onFocusChanged(focused: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(focused, direction, previouslyFocusedRect)
        paintPill()
    }

    private fun paintPill() {
        pill.setColor(if (isFocused) Accent.primary else 0)
        setTextColor(if (isFocused) inkOnAccent() else if (open) 0xFFFFFFFF.toInt() else 0xB3FFFFFF.toInt())
        invalidate()
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        super.onDraw(canvas)
        if (!open || isFocused) return
        line.color = Accent.primary
        val h = context.dp(2).toFloat()
        canvas.drawRoundRect(paddingLeft.toFloat(), height - h, (width - paddingRight).toFloat(), height.toFloat(), h / 2, h / 2, line)
    }
}

/** A section as built on Home: which tab is open, and the views its cards sit in. */
internal class SectionView(val channel: AppChannel, val app: LaunchableApp?, val row: LinearLayout, val scroller: HorizontalScrollView,
    val tabs: List<SectionTabView>, val cardW: Int, val cardH: Int, val gap: Int) {
    var open: SectionTabKind = channel.tabs.first().kind
    val openTab: SectionTabView? get() = tabs.firstOrNull { it.tab == open }
}

/** An app's colour, lifted until it shows on dark glass: a mostly black or navy banner averages to nearly nothing. Greys take the accent. */
internal fun frameColour(tint: Int): Int {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(tint, hsv)
    if (hsv[1] < 0.12f) return Accent.primary
    hsv[1] = hsv[1].coerceIn(0.35f, 0.8f)
    hsv[2] = hsv[2].coerceIn(0.7f, 0.85f)
    return android.graphics.Color.HSVToColor(hsv)
}

/** The section's frame: dark glass with the app's own colour washed in from the left, and a rim of it. */
internal fun Context.sectionBackground(tint: Int): LayerDrawable {
    val r = dp(24).toFloat()
    val wash = frameColour(tint)
    return LayerDrawable(arrayOf(
        GradientDrawable().apply { cornerRadius = r; setColor(0xB30A0E13.toInt()) },
        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Accent.withAlpha(wash, 0x57), Accent.withAlpha(wash, 0x1F))).apply {
            cornerRadius = r
            setStroke(dp(1), Accent.withAlpha(wash, 0xA6))
        },
    ))
}
