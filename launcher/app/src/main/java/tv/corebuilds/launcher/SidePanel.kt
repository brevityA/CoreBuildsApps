package tv.corebuilds.launcher

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * What a row does, so it can look the part: a page it opens (chevron), a
 * switch, a value stepped with Left/Right (arrows when focused), or a slider
 * (a track under the title). PLAIN rows just run their action.
 */
internal enum class ItemKind { PLAIN, NAV, TOGGLE, CYCLE, SLIDER }

/** One row in a panel. A [value] shows on the right; [selected] marks the current choice. */
internal data class PanelItem(
    val title: String,
    val meta: String? = null,
    val value: String? = null,
    val selected: Boolean = false,
    val art: CardArt? = null,
    /** Runs when the row takes focus (the wallpaper browser previews here). */
    val onFocus: (() -> Unit)? = null,
    /**
     * Arrow keys on this row, before the panel walks the list: return true to
     * keep the key. Sliders take Left/Right; a row being moved takes Up/Down.
     */
    val onDirection: ((Int) -> Boolean)? = null,
    val kind: ItemKind = ItemKind.PLAIN,
    /** A leading icon (drawable resource), drawn in a small accent tile. */
    val icon: Int? = null,
    /** TOGGLE: on or off. */
    val on: Boolean = false,
    /** SLIDER: where the thumb sits, 0..1. CYCLE: the position among [steps] values. */
    val level: Float = 0f,
    val steps: Int = 0,
    /** A small heading drawn above this row, starting a group. */
    val section: String? = null,
    /** On a page with a letter rail: the letter this row files under. */
    val letter: Char? = null,
    /** Set away from Core's default: a small dot by the name. */
    val changed: Boolean = false,
    /** Puts the default back; holding OK on the row runs it. */
    val reset: (() -> Unit)? = null,
    /** What holding OK does there, for the strip at the bottom. */
    val resetHint: Int = R.string.hint_reset,
    /** A NAV row that opens the rest of this same page: settings search counts what is there as being on this one. */
    val more: Boolean = false,
    val onSelect: () -> Unit,
)

internal data class PanelPage(
    val eyebrow: String,
    val title: String,
    val body: String? = null,
    val items: List<PanelItem>,
    val empty: String? = null,
    val footer: String? = null,
    /**
     * An A–Z rail beside the list (Niagara's): the focused row's letter lights,
     * and Left / Right jump a whole letter. Rows say their letter in [PanelItem.letter].
     */
    val rail: Boolean = false,
    /** The row that has focus when the page opens: the current choice, where there is one. */
    val start: Int = 0,
)

/**
 * The right-hand sheet every menu uses: app options, Customise and its lists.
 * Pages stack (Back returns to the previous page, then closes) and are kept as
 * builders, so a page re-reads the current state whenever it is refreshed.
 * While it is open the home behind it cannot take focus, and Up/Down walk its
 * rows and stop at the ends.
 */
internal class SidePanel(context: Context) : FrameLayout(context) {
    /**
     * Runs each thing a row does when pressed, held or moved with Left/Right, given the row's
     * name: Home wraps it to note what changed, for Undo. Unset, the action just runs.
     */
    var around: ((label: String, action: () -> Unit) -> Unit)? = null

    private fun act(label: String, action: () -> Unit) {
        val wrap = around
        if (wrap == null) action() else wrap(label, action)
    }

    private val sheet = LinearLayout(context)
    private val eyebrow: TextView
    private val title: TextView
    private val body: TextView
    private val list = LinearLayout(context)
    private val scroller = ScrollView(context)
    private val footer: TextView
    private val hints = LinearLayout(context)
    private val stack = ArrayList<() -> PanelPage>()
    /** The focused row of each page under the top one, so Back lands where you left. */
    private val focusStack = ArrayList<Int>()
    /** Titles of the pages in [stack], for the breadcrumb. */
    private val titles = ArrayList<String>()
    private val content = LinearLayout(context)
    private val rows = ArrayList<View>()
    private val rail = LinearLayout(context)
    private val railLetters = LinkedHashMap<Char, TextView>()
    private var railPage = false

    /** Where focus goes when the panel closes; asked at close time, so it survives a re-render. */
    var returnFocus: (() -> View?)? = null
    var onClosed: (() -> Unit)? = null
    /** Called when the panel slides in over a Home with no panel. */
    var onOpened: (() -> Unit)? = null

    val isOpen: Boolean get() = visibility == VISIBLE
    val focusedIndex: Int get() = rows.indexOfFirst { it.isFocused }
    private var currentItems: List<PanelItem> = emptyList()

    /** Runs as Back leaves a page (before the page under it is shown): previews end here. */
    var onPop: (() -> Unit)? = null
    val rowCount: Int get() = rows.size

    private val scrim = View(context)
    private var tuning = false
    /** Home sits beside the sheet as a live preview: nothing over it to lift or dim. */
    var beside = false
        set(value) {
            if (field != value) {
                field = value
                // Beside a live preview the sheet is narrower, so the preview can be bigger.
                sheet.layoutParams = sheet.layoutParams.apply { width = context.dp(sheetWidthDp()) }
            }
            if (isOpen) scrim.alpha = scrimFor(tuning)
        }

    fun sheetWidthDp() = if (beside) BESIDE_WIDTH_DP else SHEET_WIDTH_DP

    /** The row with focus, as it reads now (after a refresh, with its new value). */
    val focusedItem: PanelItem? get() = currentItems.getOrNull(focusedIndex)

    private fun scrimFor(tune: Boolean) = when { beside || peeking -> 0f; tune -> 0.2f; else -> 1f }

    /** Each page as it shows: the live preview lights the part of Home the page is about. */
    var onPage: ((PanelPage) -> Unit)? = null
    /** A row that previews on focus took focus (a wallpaper, a theme): the preview names it. */
    var onItemFocus: ((PanelItem) -> Unit)? = null

    /** Peek: the sheet steps aside and Home shows full size until the next key. */
    var peeking = false
        private set

    fun peek(on: Boolean) {
        if (peeking == on || !isOpen) return
        peeking = on
        scrim.alpha = scrimFor(tuning)
        val away = context.dp(sheetWidthDp() + 32).toFloat()
        sheet.animate().cancel()
        if (Motion.off) { sheet.translationX = if (on) away else 0f; sheet.alpha = if (on) 0f else 1f; return }
        sheet.animate().translationX(if (on) away else 0f).alpha(if (on) 0f else 1f)
            .setDuration(Motion.ms(Motion.SHEET_MS)).setInterpolator(Motion.EASE).start()
    }

    /** Left is free on this row (it changes nothing here), so beside a preview it peeks. */
    fun leftIsFree(): Boolean {
        val item = focusedItem ?: return false
        return beside && !railPage && item.onDirection == null && item.kind != ItemKind.CYCLE && item.kind != ItemKind.SLIDER
    }

    init {
        visibility = GONE
        isClickable = true // swallow touches meant for the home behind
        addView(scrim.apply { setBackgroundColor(context.getColor(R.color.cb_scrim)) },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        sheet.orientation = LinearLayout.VERTICAL
        sheet.defaultFocusHighlightEnabled = false
        sheet.setPadding(context.dp(32), context.dp(36), context.dp(32), context.dp(27))
        restyle()
        eyebrow = context.eyebrow("", Accent.primary, sizeSp = 11f)
        title = context.text("", 28f, context.getColor(R.color.cb_text), weight = 700, maxLines = 2).apply {
            typeface = Voice.display
            letterSpacing = -0.03f
        }
        body = context.text("", 14f, context.getColor(R.color.cb_muted), maxLines = 8).apply {
            setLineSpacing(context.dp(3).toFloat(), 1f)
        }
        content.orientation = LinearLayout.VERTICAL
        content.addView(eyebrow)
        content.addView(title, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = context.dp(8)
        })
        content.addView(body, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = context.dp(10)
        })

        list.orientation = LinearLayout.VERTICAL
        scroller.isVerticalScrollBarEnabled = false
        scroller.overScrollMode = OVER_SCROLL_NEVER
        scroller.isVerticalFadingEdgeEnabled = true
        // A long, soft fade: a row half out of view dissolves instead of being sliced.
        scroller.setFadingEdgeLength(context.dp(56))
        scroller.isSmoothScrollingEnabled = true
        // Room for the focused row's ring at the first and last row.
        list.setPadding(0, context.dp(4), 0, context.dp(4))
        list.clipToPadding = false
        scroller.addView(list, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        rail.orientation = LinearLayout.VERTICAL
        rail.gravity = Gravity.CENTER
        rail.visibility = GONE
        rail.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val listArea = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(scroller, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
            addView(rail, LinearLayout.LayoutParams(context.dp(26), LinearLayout.LayoutParams.MATCH_PARENT).apply { marginStart = context.dp(8) })
        }
        content.addView(listArea, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            topMargin = context.dp(18)
        })
        sheet.addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        footer = context.text("", 12f, context.getColor(R.color.cb_muted), maxLines = 3)
        sheet.addView(footer, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = context.dp(14)
        })
        // Remote hints for the focused row: what OK, Left/Right and Back do here.
        hints.orientation = LinearLayout.HORIZONTAL
        hints.gravity = Gravity.CENTER_VERTICAL
        hints.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        sheet.addView(View(context).apply { setBackgroundColor(context.getColor(R.color.cb_line)) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, context.dp(1)).apply { topMargin = context.dp(14) })
        sheet.addView(hints, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = context.dp(12)
        })
        addView(sheet, LayoutParams(context.dp(SHEET_WIDTH_DP), LayoutParams.MATCH_PARENT, Gravity.END).apply {
            setMargins(0, context.dp(16), context.dp(16), context.dp(16))
        })
    }

    /** Opens on [page], replacing whatever was open. */
    fun open(page: () -> PanelPage) {
        if (crawling) throw CrawlStop
        stack.clear()
        titles.clear()
        focusStack.clear()
        stack += page
        val wasOpen = isOpen
        if (!wasOpen) { restyle(); scrim.alpha = scrimFor(false) }
        visibility = VISIBLE
        show(focus = null)
        if (!wasOpen) {
            onOpened?.invoke()
            sheet.translationX = context.dp(SHEET_WIDTH_DP + 16).toFloat()
            sheet.alpha = 0.4f
            sheet.animate().translationX(0f).alpha(1f).setDuration(Motion.ms(Motion.SHEET_MS)).setInterpolator(Motion.EASE).start()
        }
    }

    fun push(page: () -> PanelPage) {
        if (crawling) { captured = page; throw CrawlStop }
        focusStack += focusedIndex.coerceAtLeast(0)
        stack += page
        show(focus = null)
        slideIn(forward = true)
    }

    /** A new page slides in from the side it came from: deeper pages from the right, Back from the left. */
    private fun slideIn(forward: Boolean) {
        if (Motion.off) return
        content.animate().cancel()
        content.translationX = context.dp(if (forward) 28 else -28).toFloat()
        content.alpha = 0f
        content.animate().translationX(0f).alpha(1f).setDuration(220).setInterpolator(Motion.EASE).start()
    }

    /**
     * Where the panel is: the row picked on each page down to this one, then the focused row, and
     * each page's title. Kept across a rebuild of Home so Customise can come back to the same page.
     */
    fun route(): Pair<IntArray, Array<String>> =
        (focusStack + focusedIndex.coerceAtLeast(0)).toIntArray() to titles.toTypedArray()

    /**
     * Walks a [route] back down from the first page, opening each page the way OK did, then focuses
     * the row that had focus. Stops where a page's title no longer matches, so a changed menu leaves
     * you on the last page that does rather than somewhere else. With [navOnly] (a route from
     * settings search, which may be a little older than Customise) it also stops at a row that is
     * not a page link instead of running it.
     */
    fun follow(path: IntArray, names: Array<String>, navOnly: Boolean = false) {
        if (!isOpen || path.isEmpty() || names.size != path.size) return
        for (depth in 0 until path.size - 1) {
            if (titles.getOrNull(depth) != names[depth]) return
            val item = currentItems.getOrNull(path[depth]) ?: return
            if (navOnly && item.kind != ItemKind.NAV) return
            rows.getOrNull(path[depth])?.requestFocus()
            val before = stack.size
            item.onSelect()
            if (stack.size != before + 1) return
        }
        content.animate().cancel()
        content.translationX = 0f
        content.alpha = 1f
        if (titles.lastOrNull() == names.last()) show(focus = path.last())
    }

    /** Re-reads the current page, keeping focus on the same row (or the last one, if it shrank). */
    /** The focused row's name, or null when closed or nothing has focus: what a change is named after for Undo. */
    fun focusedTitle(): String? = if (isOpen && !crawling) currentItems.getOrNull(focusedIndex)?.title else null

    /** The title of the page on top, or null when closed. */
    fun topTitle(): String? = if (isOpen) titles.lastOrNull() else null

    /** The title of the page the one on top came from, or null on the first page. */
    fun parentTitle(): String? = if (isOpen) titles.getOrNull(titles.size - 2) else null

    fun refresh(focus: Int = focusedIndex) {
        if (crawling) throw CrawlStop
        if (!isOpen) return
        show(focus = focus.coerceAtLeast(0))
    }

    /** Back: the previous page, else close. Always handled while open. */
    fun back(): Boolean {
        if (crawling) throw CrawlStop
        if (!isOpen) return false
        if (stack.size > 1) {
            onPop?.invoke()
            stack.removeAt(stack.lastIndex)
            if (titles.size > stack.size) titles.removeAt(titles.lastIndex)
            show(focus = focusStack.removeLastOrNull() ?: 0)
            slideIn(forward = false)
        } else {
            close()
        }
        return true
    }

    fun close() {
        if (crawling) throw CrawlStop
        if (!isOpen) return
        stack.clear()
        titles.clear()
        focusStack.clear()
        rows.clear()
        list.removeAllViews()
        peeking = false; sheet.translationX = 0f; sheet.alpha = 1f
        tuning = false; scrim.alpha = scrimFor(false)
        visibility = GONE
        // Let the home take focus again before handing it back.
        onClosed?.invoke()
        returnFocus?.invoke()?.requestFocus()
    }

    /** One row found by [crawl]: its name, where it sits, and the [route] that leads back to it. */
    class Found(val title: String, val meta: String?, val trail: List<String>, val path: IntArray, val names: Array<String>)

    /** Thrown inside a row's action while [crawl] reads it: whatever came after opening a page does not run. */
    object CrawlStop : RuntimeException(null, null, false, false) {
        private fun readResolve(): Any = CrawlStop
    }

    /** Set while [crawl] reads pages: opening a page hands it back instead of showing it, and nothing else runs. */
    var crawling = false
        private set
    private var captured: (() -> PanelPage)? = null

    /**
     * Every row under [root], read without showing anything: each page is built, and each
     * NAV row's action runs only far enough to say which page it opens. A row that does
     * anything else first is stopped by [CrawlStop] (the launcher throws it from its PIN,
     * picker and settings-app steps). A–Z app lists are listed but not walked into.
     */
    fun crawl(root: () -> PanelPage, maxDepth: Int = 4, maxPages: Int = 160, each: (PanelPage) -> Unit = {}): List<Found> {
        val walk = CrawlWalk(maxDepth, maxPages, each)
        val pages = iterator { with(walk) { page(root, emptyList(), emptyList()) } }
        crawling = true
        try { while (pages.hasNext()) pages.next() } finally { crawling = false; captured = null }
        return walk.out
    }

    /**
     * The same read as [crawl], a few pages at a time so Home keeps drawing and the remote keeps
     * working: each slice runs for at most [SLICE_MS], then the rest waits for the next turn of the
     * main thread. [crawling] is true only inside a slice, so nothing the user does between slices
     * meets a crawl. [done] gets the rows unless the read is cancelled first, and whether it read every
     * page: false when a page failed to build, so what came before it is all there is.
     */
    fun crawlInSlices(root: () -> PanelPage, done: (rows: List<Found>, complete: Boolean) -> Unit): Crawl {
        val walk = CrawlWalk(4, 160)
        return Crawl(iterator { with(walk) { page(root, emptyList(), emptyList()) } }, walk, done).also { slices.post(it) }
    }

    /** The main thread's queue, not the view's: a view's post waits for it to be attached to a window. */
    private val slices = android.os.Handler(android.os.Looper.getMainLooper())

    /** A read started by [crawlInSlices]. */
    inner class Crawl internal constructor(private val pages: Iterator<Unit>, private val walk: CrawlWalk, private val done: (List<Found>, Boolean) -> Unit) : Runnable {
        private var complete = true
        private var cancelled = false
        fun cancel() { cancelled = true; slices.removeCallbacks(this) }
        override fun run() {
            if (cancelled) return
            val until = android.os.SystemClock.uptimeMillis() + SLICE_MS
            var more = true
            crawling = true
            try {
                while (more && android.os.SystemClock.uptimeMillis() < until) {
                    if (pages.hasNext()) pages.next() else more = false
                }
            } catch (e: RuntimeException) {
                android.util.Log.w("CoreSearch", "a Customise page failed to build after ${walk.out.size} rows: settings search has the rows before it", e)
                complete = false
                more = false
            } finally { crawling = false; captured = null }
            if (cancelled) return
            if (more) slices.post(this) else { cancelled = true; done(walk.out, complete && walk.failed == 0) }
        }
    }

    /** One crawl's rows and page count; [page] stops after each page it builds, which is where a slice may end. */
    inner class CrawlWalk(private val maxDepth: Int, private val maxPages: Int, private val each: (PanelPage) -> Unit = {}) {
        val out = ArrayList<Found>()
        /** Pages that failed to build or to open: their rows are missing from [out]. */
        var failed = 0
            private set
        private var pages = 0
        suspend fun SequenceScope<Unit>.page(builder: () -> PanelPage, path: List<Int>, names: List<String>, depth: Int = 1) {
            if (pages >= maxPages) return
            pages++
            val page = try { builder() } catch (e: RuntimeException) {
                failed++
                android.util.Log.w("CoreSearch", "Customise page under ${names.joinToString(" › ")} failed to build: its rows are not searchable", e)
                return
            }
            each(page)
            yield(Unit)
            val here = names + page.title
            page.items.forEachIndexed { i, item ->
                out += Found(item.title, item.meta, here, (path + i).toIntArray(), here.toTypedArray())
                if (item.kind != ItemKind.NAV || page.rail || depth > maxDepth) return@forEachIndexed
                captured = null
                try { item.onSelect() } catch (_: CrawlStop) { } catch (e: RuntimeException) {
                    failed++
                    android.util.Log.w("CoreSearch", "Customise row ${(here + item.title).joinToString(" › ")} failed to open: its page is not searchable", e)
                }
                val next = captured ?: return@forEachIndexed
                captured = null
                page(next, path + i, here, if (item.more) depth else depth + 1)
            }
        }
    }

    /** Up and Down walk the rows and stop at the ends; Left and Right do nothing in a panel. */
    fun move(direction: Int) {
        val index = focusedIndex
        val item = currentItems.getOrNull(index)
        val step = item?.onDirection
        if (step != null) {
            var kept = false
            act(item.title) { kept = step(direction) }
            if (kept) return
        }
        if (railPage && (direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT) && index >= 0) {
            jumpLetter(index, if (direction == View.FOCUS_RIGHT) 1 else -1)
            return
        }
        val next = when (direction) {
            View.FOCUS_UP -> index - 1
            View.FOCUS_DOWN -> index + 1
            else -> return
        }
        if (index < 0) {
            rows.firstOrNull()?.requestFocus()
            return
        }
        rows.getOrNull(next)?.requestFocus()
    }

    /** Draws the page on top with focus on row [focus], or where the page says to start when null. */
    private fun show(focus: Int?) {
        val page: PanelPage = stack[stack.lastIndex].invoke()
        while (titles.size < stack.size) titles += ""
        while (titles.size > stack.size) titles.removeAt(titles.lastIndex)
        titles[titles.lastIndex] = page.title
        // Breadcrumb: where this page sits (Customise › Look), the page's own eyebrow on the first page.
        // The first page's title is the menu itself, which the eyebrow already names.
        // A page and the one it came from can share a name (Background › Background): say it once.
        // Deeper pages show the two pages above them, from the stack; the first page shows its own eyebrow.
        val parents = titles.drop(1).dropLast(1)
            .fold(emptyList<String>()) { acc, t -> if (acc.lastOrNull()?.equals(t, ignoreCase = true) == true) acc else acc + t }
            .takeLast(2)
        val trail = parents.ifEmpty { listOf(page.eyebrow) }
        eyebrow.text = trail.joinToString("  \u203A  ").uppercase(java.util.Locale.getDefault())
        title.text = page.title
        // TalkBack says the page's name when it changes, as it does for a new screen in Settings.
        sheet.accessibilityPaneTitle = page.title
        body.text = page.body.orEmpty()
        body.visibility = if (page.body.isNullOrEmpty()) GONE else VISIBLE
        footer.text = page.footer.orEmpty()
        footer.visibility = if (page.footer.isNullOrEmpty()) GONE else VISIBLE
        onPage?.invoke(page)
        rows.clear()
        list.removeAllViews()
        currentItems = page.items
        if (page.items.isEmpty() && page.empty != null) {
            list.addView(context.text(page.empty, 15f, context.getColor(R.color.cb_text), maxLines = 4).apply {
                setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
            })
        }
        buildRail(page)
        page.items.forEachIndexed { i, item ->
            item.section?.let { heading ->
                // On a rail page a one-letter heading is drawn large, in the accent: the list's index.
                val letterHeading = page.rail && heading.length == 1
                val view = if (letterHeading) context.text(heading, 26f, Accent.primary, weight = 600).apply { typeface = Voice.display }
                    else context.eyebrow(heading, context.getColor(R.color.cb_muted), sizeSp = 10f)
                list.addView(view.apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    leftMargin = context.dp(16)
                    topMargin = context.dp(if (i == 0) 2 else if (letterHeading) 10 else 14)
                    bottomMargin = context.dp(if (letterHeading) 2 else 6)
                })
            }
            val row = row(item)
            list.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = context.dp(4)
            })
            rows += row
        }
        val target = rows.getOrNull((focus ?: page.start).coerceAtMost(rows.lastIndex)) ?: rows.firstOrNull()
        if (target == null) {
            // No rows yet (the app switcher while it asks the TV): the sheet holds focus itself, or OK
            // would press the Home tile behind it.
            sheet.isFocusable = true
            sheet.isFocusableInTouchMode = true
            sheet.requestFocus()
        } else {
            target.requestFocus()
            sheet.isFocusable = false
        }
    }

    private fun buildRail(page: PanelPage) {
        railPage = page.rail
        rail.removeAllViews()
        railLetters.clear()
        rail.visibility = if (page.rail) VISIBLE else GONE
        if (!page.rail) return
        page.items.mapNotNull { it.letter }.distinct().forEach { letter ->
            val view = context.text(letter.toString(), 11f, context.getColor(R.color.cb_muted), weight = 600).apply {
                gravity = Gravity.CENTER
                typeface = Voice.mono
            }
            railLetters[letter] = view
            rail.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { })
        }
        // A short list keeps its letters together in the middle rather than spread down the sheet.
        rail.weightSum = maxOf(railLetters.size.toFloat(), 18f)
    }

    private fun lightRail(letter: Char?) {
        if (!railPage) return
        for ((l, view) in railLetters) {
            val on = l == letter
            view.setTextColor(if (on) Accent.primary else context.getColor(R.color.cb_muted))
            view.animate().scaleX(if (on) 1.5f else 1f).scaleY(if (on) 1.5f else 1f).setDuration(Motion.ms(140)).start()
        }
    }

    /** The first row of the next (or previous) letter. */
    private fun jumpLetter(index: Int, step: Int) {
        val letters = railLetters.keys.toList()
        val at = letters.indexOf(currentItems.getOrNull(index)?.letter)
        val target = letters.getOrNull(at + step) ?: return
        rows.getOrNull(currentItems.indexOfFirst { it.letter == target })?.requestFocus()
    }

    private fun row(item: PanelItem): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(56)
        setPadding(context.dp(14), context.dp(10), context.dp(14), context.dp(10))
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        val accent = Accent.primary
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(
                Palette.mix(NIGHT, accent, 0.22f), Palette.mix(NIGHT, accent, 0.08f),
            )).apply {
                cornerRadius = context.dp(14).toFloat()
                setStroke(context.dp(2), accent)
            })
            addState(intArrayOf(), GradientDrawable().apply {
                cornerRadius = context.dp(14).toFloat()
                setColor(0x00000000)
            })
        }
        item.icon?.let { res -> addView(iconTile(res), LinearLayout.LayoutParams(context.dp(36), context.dp(36)).apply { marginEnd = context.dp(14) }) }
        item.art?.let { art -> addView(thumbnail(art), LinearLayout.LayoutParams(context.dp(56), context.dp(32)).apply {
            marginEnd = context.dp(14)
        }) }
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val name = context.text(item.title, 17f, context.getColor(R.color.cb_text), weight = 500, maxLines = 3)
        // What a value may take and still leave the name's longest word whole: German and Polish have long ones.
        val longest = item.title.split(' ').maxOf { name.paint.measureText(it) } + if (item.changed) context.dp(15) else 0
        val beside = (if (item.icon != null) 50 else 0) + (if (item.art != null) 70 else 0)
        val spare = context.dp(sheetWidthDp() - 64 - 28 - beside) - longest.toInt()
        fun valueWidth(extra: Int) = (spare - context.dp(extra)).coerceIn(context.dp(56), context.dp(130))
        if (item.changed) {
            // A dot after the name: this one is set away from Core's default.
            val line = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            line.addView(name)
            line.addView(View(context).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(accent) }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(context.dp(7), context.dp(7)).apply { marginStart = context.dp(8) })
            column.addView(line)
        } else column.addView(name)
        // A name with no room beside it has its value underneath.
        val under = item.kind != ItemKind.CYCLE && item.kind != ItemKind.SLIDER && item.value != null && spare < context.dp(56 + 32)
        if (under) column.addView(context.text(item.value.orEmpty(), 14f, Palette.mix(accent, context.getColor(R.color.cb_text2), 0.25f), weight = 500, maxLines = 2))
        item.meta?.let {
            column.addView(context.text(it, 13f, context.getColor(R.color.cb_muted), maxLines = 8), LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = context.dp(3) })
        }
        if (item.kind == ItemKind.SLIDER) {
            column.addView(Track(context, item.level.coerceIn(0f, 1f)), LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, context.dp(14),
            ).apply { topMargin = context.dp(8) })
        }
        addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val arrows = ArrayList<View>()
        when {
            item.selected -> addView(context.text("\u2713", 18f, accent, weight = 700), LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = context.dp(12) })
            item.kind == ItemKind.TOGGLE -> addView(Switch(context, item.on), LinearLayout.LayoutParams(context.dp(42), context.dp(24)).apply {
                marginStart = context.dp(12)
            })
            item.kind == ItemKind.CYCLE || item.kind == ItemKind.SLIDER -> {
                // ‹ value ›: the arrows light up on the focused row, where Left and Right step it.
                val box = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
                val left = context.text("\u2039", 18f, accent, weight = 600)
                val right = context.text("\u203A", 18f, accent, weight = 600)
                box.addView(left)
                box.addView(context.text(item.value.orEmpty(), 14f, accent, weight = 500, maxLines = 3).apply {
                    setPadding(context.dp(8), 0, context.dp(8), 0)
                    maxWidth = valueWidth(44) + context.dp(16)
                    gravity = Gravity.CENTER
                })
                box.addView(right)
                arrows += left
                arrows += right
                arrows.forEach { it.alpha = 0f }
                addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = context.dp(8)
                })
            }
            else -> {
                item.value?.takeIf { !under }?.let { v ->
                    addView(context.text(v, 14f, Palette.mix(accent, context.getColor(R.color.cb_text2), 0.25f), weight = 500, maxLines = 3).apply {
                        // A long value wraps in its own column rather than squeezing the description.
                        maxWidth = valueWidth(if (item.kind == ItemKind.NAV) 32 else 14)
                        gravity = Gravity.END
                    }, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { marginStart = context.dp(12) })
                }
                if (item.kind == ItemKind.NAV) {
                    addView(context.text("\u203A", 22f, context.getColor(R.color.cb_muted), weight = 400), LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { marginStart = context.dp(10) })
                }
            }
        }
        contentDescription = listOfNotNull(
            item.title,
            item.meta,
            // A toggle's state comes from isChecked below; saying it here too made TalkBack read it twice.
            if (item.kind == ItemKind.TOGGLE) null else item.value,
            if (item.selected) context.getString(R.string.selected_state) else null,
            if (item.changed) context.getString(R.string.panel_changed) else null,
        ).joinToString(". ")
        // TalkBack: a toggle reads as a switch with its state, a page link as a button.
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                if (item.kind == ItemKind.TOGGLE) {
                    info.className = android.widget.Switch::class.java.name
                    info.isCheckable = true
                    info.isChecked = item.on
                } else {
                    info.className = android.widget.Button::class.java.name
                }
            }
        }
        setOnClickListener { act(item.title) { item.onSelect() } }
        item.reset?.let { reset -> setOnLongClickListener { act(item.title) { reset() }; true } }
        // The list keeps the focused row in the middle (Google TV's settings), so its neighbours are
        // always whole or fading, never cut through the text at the edge.
        revealOnFocusHint = false
        setOnFocusChangeListener { row, focused ->
            arrows.forEach { a -> a.animate().alpha(if (focused) 1f else 0f).setDuration(Motion.ms(160)).start() }
            if (!focused) return@setOnFocusChangeListener
            centre(row)
            lightRail(item.letter)
            setTuning(item.kind == ItemKind.CYCLE || item.kind == ItemKind.SLIDER || item.kind == ItemKind.TOGGLE)
            showHints(item)
            item.onFocus?.invoke()
            if (item.onFocus != null) onItemFocus?.invoke(item)
        }
    }

    /** The bottom strip: OK, Left/Right and Back, each with what it does on this row. */
    private fun showHints(item: PanelItem) {
        hints.removeAllViews()
        val ok = when {
            item.kind == ItemKind.TOGGLE -> R.string.hint_toggle
            item.kind == ItemKind.NAV -> R.string.hint_open
            item.kind == ItemKind.SLIDER -> null
            // A value row with a reset says Left/Right and Hold OK; OK is the same as Right there.
            item.kind == ItemKind.CYCLE && item.reset != null -> null
            else -> R.string.hint_select
        }
        val all = ArrayList<Hint>()
        ok?.let { all += Hint(context.getString(R.string.key_ok), context.getString(it), 2) }
        if (item.kind == ItemKind.CYCLE || item.kind == ItemKind.SLIDER) all += Hint("\u25C0 \u25B6", context.getString(R.string.hint_change), 1)
        if (item.reset == null && beside && !railPage && item.onDirection == null && item.kind != ItemKind.CYCLE && item.kind != ItemKind.SLIDER)
            all += Hint("\u25C0", context.getString(R.string.hint_peek), 3)
        if (item.reset != null) all += Hint(context.getString(R.string.key_hold_ok), context.getString(item.resetHint), 0)
        else if (railPage) all += Hint("\u25C0 \u25B6", context.getString(R.string.hint_letter), 0)
        all += Hint(context.getString(R.string.key_back), context.getString(if (stack.size > 1) R.string.hint_back else R.string.hint_close), 0)
        // The words are longer in some languages: what matters least goes first, so that the last one, Back, is never cut.
        val room = context.dp(sheetWidthDp()) - sheet.paddingLeft - sheet.paddingRight
        val unbounded = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        while (true) {
            hints.removeAllViews()
            all.forEach { hint(it.key, it.label, last = it === all.last()) }
            hints.measure(unbounded, unbounded)
            if (hints.measuredWidth <= room) break
            all.remove(all.filter { it.spare > 0 }.maxByOrNull { it.spare } ?: break)
        }
    }

    /** One key and what it does; when the strip is too long the highest [spare] goes first, and 0 always stays. */
    private class Hint(val key: String, val label: String, val spare: Int)

    private fun hint(key: String, label: String, last: Boolean) {
        hints.addView(context.text(key, 10f, context.getColor(R.color.cb_text), weight = 700).apply {
            typeface = Voice.mono
            setPadding(context.dp(7), context.dp(3), context.dp(7), context.dp(3))
            background = GradientDrawable().apply {
                cornerRadius = context.dp(6).toFloat()
                setColor(0x00000000)
                setStroke(context.dp(1), context.getColor(R.color.cb_line))
            }
        })
        hints.addView(context.text(label, 12f, context.getColor(R.color.cb_muted)), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = context.dp(7); marginEnd = if (last) 0 else context.dp(18) })
    }

    /** A rounded tile behind a row's icon, washed in the accent. */
    private fun iconTile(res: Int): View = FrameLayout(context).apply {
        background = GradientDrawable().apply {
            cornerRadius = context.dp(10).toFloat()
            setColor(Accent.withAlpha(Accent.primary, 0x26))
        }
        addView(ImageView(context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setImageResource(res)
            setColorFilter(Accent.primary)
        }, LayoutParams(context.dp(20), context.dp(20), Gravity.CENTER))
    }

    /** The sheet: deep night with a faint accent wash from the top, re-read each time it opens. */
    /**
     * On a row that changes Home in place, the scrim lifts and the sheet turns to glass, so the
     * change shows on Home while you step through it. Page links bring the full sheet back.
     */
    private fun setTuning(on: Boolean) {
        if (on == tuning) return
        tuning = on
        scrim.animate().alpha(scrimFor(on)).setDuration(Motion.ms(220)).start()
        sheet.background?.alpha = if (on) 0xF0 else 0xFF
    }

    private fun restyle() {
        val wash = intArrayOf(Palette.mix(NIGHT, Accent.primary, 0.09f), NIGHT, NIGHT)
        // The Core look's hex cut, as on its cards; the other looks keep the rounded sheet.
        sheet.background = if (Look.current.cut) HexCutDrawable(wash, context.getColor(R.color.cb_line), context.dp(1).toFloat(), context.dp(26).toFloat())
        else GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, wash).apply {
            cornerRadius = context.dp(22).toFloat()
            setStroke(context.dp(1), context.getColor(R.color.cb_line))
        }
        sheet.elevation = context.dp(12).toFloat()
    }

    /** A Google TV style switch: a pill, the knob on the right and the accent when on. */
    private class Switch(context: Context, private val on: Boolean) : View(context) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: android.graphics.Canvas) {
            val h = height.toFloat()
            val w = width.toFloat()
            paint.color = if (on) Accent.primary else 0xFF39434F.toInt()
            canvas.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, paint)
            paint.color = if (on) NIGHT else 0xFFAAB4C0.toInt()
            val r = h / 2 - context.dp(3)
            canvas.drawCircle(if (on) w - h / 2 else h / 2, h / 2, r, paint)
        }
    }

    /** A slider's track: the filled part in the accent, a knob at the value. */
    private class Track(context: Context, private val level: Float) : View(context) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: android.graphics.Canvas) {
            val r = context.dp(6).toFloat()
            val y = height / 2f
            val t = context.dp(4).toFloat()
            val left = r
            val right = width - r
            val x = left + (right - left) * level
            paint.color = 0xFF2A333D.toInt()
            canvas.drawRoundRect(left, y - t / 2, right, y + t / 2, t / 2, t / 2, paint)
            paint.color = Accent.primary
            canvas.drawRoundRect(left, y - t / 2, x, y + t / 2, t / 2, t / 2, paint)
            canvas.drawCircle(x, y, r, paint)
        }
    }

    private fun centre(row: View) {
        val go = {
            val target = (row.top + row.height / 2 - scroller.height / 2).coerceAtLeast(0)
            if (scroller.isLaidOut && isShown) scroller.smoothScrollTo(0, target) else scroller.scrollTo(0, target)
        }
        if (row.isLaidOut && scroller.height > 0) go() else row.post(go)
    }

    private fun thumbnail(art: CardArt): View = FrameLayout(context).apply {
        outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        clipToOutline = true
        background = GradientDrawable().apply {
            cornerRadius = context.dp(6).toFloat()
            setColor(CardArtFactory.mix(art.tint, CardArtFactory.NIGHT, 0.55f))
        }
        val image = ImageView(context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            if (art.banner != null) {
                setImageBitmap(art.thumbnail(context.dp(32)))
                scaleType = ImageView.ScaleType.CENTER_CROP
            } else {
                setImageBitmap(art.thumbnail(context.dp(24)))
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(context.dp(4), context.dp(4), context.dp(4), context.dp(4))
            }
        }
        addView(image, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    companion object {
        const val SHEET_WIDTH_DP = 420
        /** The sheet beside the live preview: narrower, so Home shows larger. */
        const val BESIDE_WIDTH_DP = 372
        private const val NIGHT = 0xFF0D1217.toInt()
        /** The longest one slice of [crawlInSlices] runs: under a frame at 60 Hz with room to draw it. */
        const val SLICE_MS = 12L
    }
}
