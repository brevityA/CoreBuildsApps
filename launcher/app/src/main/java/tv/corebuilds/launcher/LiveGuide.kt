package tv.corebuilds.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Live TV's guide over Home: categories, the channels in one, and what is on the focused
 * channel now and next. OK watches it in the chosen player; hold OK adds it to Favourites;
 * Right lists the channel's programmes (earlier ones to watch again when the provider keeps
 * catch-up, later ones to be reminded of); number keys jump to a channel number; Last channel
 * (or 0 on its own) goes back to the one before; Search finds channels and programmes; Back
 * steps out, then closes. Locked groups are hidden, or open with the PIN when one is set.
 *
 * Lineups run to tens of thousands of channels, so each list keeps a fixed set of row views
 * and rebinds them as focus moves: nothing scrolls, and the projector's GPU draws a handful
 * of rows per move.
 */
@SuppressLint("ViewConstructor")
internal class LiveGuide(context: Context) : FrameLayout(context) {
    var onPlay: (LiveTv.Channel) -> Unit = {}
    var onCatchUp: (LiveTv.Channel, LiveTv.Programme) -> Unit = { _, _ -> }
    var onClosed: () -> Unit = {}
    var onSettings: () -> Unit = {}
    /** Asks what to search for, starting from [current]; calls back with the answer (empty clears it). */
    var onSearch: (current: String, done: (String) -> Unit) -> Unit = { _, _ -> }
    /** Asks for the PIN; calls back once it was given. */
    var onAskPin: (then: () -> Unit) -> Unit = { it() }

    val isOpen get() = visibility == VISIBLE

    private val main = Handler(Looper.getMainLooper())
    private val text = context.getColor(R.color.cb_text)
    private val text2 = context.getColor(R.color.cb_text2)
    private val timeFormat = android.text.format.DateFormat.getTimeFormat(context)

    private var lineup: LiveTv.Lineup? = null
    private var hasLogos = false
    private var cats: List<Pair<String, String>> = emptyList()
    private var chans: List<LiveTv.Channel> = emptyList()
    private var progs: List<LiveTv.Programme> = emptyList()
    private var catIndex = 0
    private var chanIndex = 0
    /** -1 outside the programmes column: the list there only shows what is next. */
    private var progIndex = -1
    /** 0: categories, 1: channels, 2: the focused channel's programmes. */
    private var column = 1
    private var holdHandled = false
    private var digits = ""
    private var query = ""
    private var hits: List<LiveTv.Channel> = emptyList()
    /** Ids of the locked groups. */
    private var locked: Set<String> = emptySet()
    /** The PIN was given since the guide opened: locked groups stay open until it closes. */
    private var pinGiven = false
    private var allCount = 0

    private val header = context.eyebrow(context.getString(R.string.live_eyebrow), Accent.primary, sizeSp = 12f)
    private val statusLine = context.text("", 13f, text2)
    private val hints = context.text(context.getString(R.string.live_hints), 12f, text2)
    private val catList = Rows(context, 9, context.dp(46)) { v, i, sel -> bindCategory(v, i, sel) }
    private val chanList = Rows(context, 7, context.dp(56)) { v, i, sel -> bindChannel(v, i, sel) }
    private val progList = Rows(context, 7, context.dp(48), numberWidthDp = 104, fill = true) { v, i, sel -> bindProgramme(v, i, sel) }
    private val detailEyebrow = context.eyebrow("", Accent.primary, sizeSp = 12f)
    private val detailTitle = context.text("", 28f, text, weight = 700, maxLines = 2).apply { typeface = Voice.display }
    private val detailTime = context.text("", 14f, text2, maxLines = 2)
    private val detailBar = Progress(context)
    private val detailDesc = context.text("", 15f, text2, maxLines = 5)
    private val nextHead = context.eyebrow(context.getString(R.string.live_next), text2, sizeSp = 11f)
    private val empty = context.text("", 18f, text2, maxLines = 4).apply { gravity = Gravity.CENTER }

    private val listener: () -> Unit = { if (isOpen) reload() }

    init {
        visibility = GONE
        isClickable = true
        // Opaque: Home underneath is hidden while the guide is open (see LauncherActivity.openLiveGuide).
        setBackgroundColor(0xFF05080B.toInt())
        val pad = context.dp(40)
        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(header)
            addView(statusLine, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = context.dp(18) })
            addView(hints)
        }
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(catList, LinearLayout.LayoutParams(context.dp(230), LinearLayout.LayoutParams.MATCH_PARENT).apply { marginEnd = context.dp(16) })
            addView(chanList, LinearLayout.LayoutParams(context.dp(380), LinearLayout.LayoutParams.MATCH_PARENT))
            val detail = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(context.dp(28), context.dp(6), 0, 0)
                addView(detailEyebrow)
                addView(detailTitle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(10) })
                addView(detailTime, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(10) })
                addView(detailBar, LinearLayout.LayoutParams(-1, context.dp(4)).apply { topMargin = context.dp(10) })
                addView(detailDesc, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(14) })
                addView(nextHead, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(22) })
                addView(progList, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = context.dp(8) })
            }
            addView(detail, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, context.dp(30), pad, context.dp(24))
            addView(top)
            addView(body, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = context.dp(20) })
        }
        addView(col, LayoutParams(-1, -1))
        addView(empty, LayoutParams(context.dp(560), -2, Gravity.CENTER))
    }

    fun open() {
        visibility = VISIBLE
        alpha = 0f
        animate().alpha(1f).setDuration(160).start()
        LiveTv.listeners += listener
        catIndex = 0; chanIndex = 0; column = 1; progIndex = -1
        pinGiven = false
        reload()
        Thread {
            LiveTv.lineup(context)
            LiveTv.refresh(context)
            main.post { if (isOpen) reload() }
        }.start()
    }

    /** Back: from the programmes to the channels, to the categories, then out. */
    fun back() {
        when {
            column == 2 -> { column = 1; render() }
            column == 1 && cats.size > 1 -> { column = 0; render() }
            else -> close()
        }
    }

    fun close() {
        LiveTv.listeners -= listener
        main.removeCallbacks(jump)
        digits = ""
        pinGiven = false
        visibility = GONE
        onClosed()
    }

    private fun reload() {
        val lu = LiveTv.cachedLineup()
        val keepCat = cats.getOrNull(catIndex)?.first
        val keepChan = chans.getOrNull(chanIndex)?.id
        if (lu !== lineup) hasLogos = lu?.channels?.any { it.logo.isNotEmpty() } == true
        lineup = lu
        val st = LiveTv.status
        statusLine.text = when {
            st is LiveTv.Status.Loading -> context.getString(R.string.live_loading)
            st is LiveTv.Status.Failed -> st.why
            lu != null -> context.getString(R.string.live_count, lu.channels.size, lu.categories.size)
            else -> ""
        }
        if (lu == null) {
            cats = emptyList(); chans = emptyList(); progs = emptyList()
            empty.visibility = VISIBLE
            empty.text = when {
                !LiveTv.source(context).configured -> context.getString(R.string.live_empty_setup)
                st is LiveTv.Status.Failed -> st.why
                else -> context.getString(R.string.live_loading)
            }
            catList.bind(0, 0); chanList.bind(0, 0); progList.bind(0, -1); showDetail(null)
            return
        }
        empty.visibility = GONE
        locked = LiveTv.lockedGroups(context, lu)
        allCount = if (locked.isEmpty() || pinGiven) lu.channels.size else lu.channels.count { allowed(it) }
        // With a PIN, locked groups show and open with it; without one they are hidden.
        val behindPin = AppLock.hasPin(context)
        // Search results follow the guide as more of it arrives.
        if (keepCat == LiveTv.SEARCH) runSearch()
        cats = buildList {
            add(LiveTv.SEARCH to if (query.isEmpty()) context.getString(R.string.live_search) else context.getString(R.string.live_search_for, query))
            if (channelsOf(LiveTv.FAVOURITES).isNotEmpty()) add(LiveTv.FAVOURITES to context.getString(R.string.live_favourites))
            if (channelsOf(LiveTv.RECENT).isNotEmpty()) add(LiveTv.RECENT to context.getString(R.string.live_recent))
            add(LiveTv.ALL to context.getString(R.string.live_all))
            lu.categories.forEach { if (it.id !in locked || behindPin || pinGiven) add(it.id to it.name) }
        }
        catIndex = cats.indexOfFirst { it.first == keepCat }.takeIf { it >= 0 } ?: cats.indexOfFirst { it.first == LiveTv.ALL }.coerceAtLeast(0)
        loadChannels(keepChan)
    }

    private fun allowed(ch: LiveTv.Channel) = pinGiven || ch.categoryId !in locked

    private fun channelsOf(id: String): List<LiveTv.Channel> {
        val lu = lineup ?: return emptyList()
        return when (id) {
            LiveTv.SEARCH -> hits
            LiveTv.FAVOURITES -> LiveTv.favourites(context).mapNotNull { lu.channel(it) }.filter { allowed(it) }.sortedBy { it.number }
            LiveTv.RECENT -> LiveTv.recent(context).mapNotNull { lu.channel(it) }.filter { allowed(it) }
            LiveTv.ALL -> if (locked.isEmpty() || pinGiven) lu.channels else lu.channels.filter { allowed(it) }
            else -> if (id in locked && !pinGiven) emptyList() else lu.inCategory(id)
        }
    }

    private fun runSearch() {
        val lu = lineup
        hits = if (lu == null || query.isEmpty()) emptyList()
            else LiveTv.search(channelsOf(LiveTv.ALL), query, System.currentTimeMillis()) { LiveTv.programmes(it) }
    }

    private fun loadChannels(keep: String? = null) {
        chans = channelsOf(cats.getOrNull(catIndex)?.first ?: LiveTv.ALL)
        chanIndex = keep?.let { k -> chans.indexOfFirst { it.id == k } }?.takeIf { it >= 0 } ?: chanIndex.coerceIn(0, (chans.size - 1).coerceAtLeast(0))
        if (chans.isEmpty() && column == 2) column = 1
        render()
    }

    private fun render() {
        catList.visibility = if (column == 2) GONE else VISIBLE
        hints.text = context.getString(if (column == 2) R.string.live_hints_programmes else R.string.live_hints)
        catList.bind(cats.size, catIndex)
        chanList.bind(chans.size, chanIndex)
        val ch = chans.getOrNull(chanIndex)
        val now = System.currentTimeMillis()
        if (column == 2 && ch != null) {
            val keep = progs.getOrNull(progIndex)?.start
            progs = LiveTv.timeline(ch, now)
            progIndex = keep?.let { k -> progs.indexOfFirst { it.start == k } }?.takeIf { it >= 0 }
                ?: progs.indexOfFirst { it.stop > now }.coerceAtLeast(0)
        } else {
            val on = ch?.let { LiveTv.now(it, now) }
            progs = ch?.let { c -> LiveTv.programmes(c).filter { it.stop > now && it !== on }.take(6) }.orEmpty()
            progIndex = -1
        }
        progList.bind(progs.size, progIndex)
        showDetail(ch)
        // Ask for the guide of the channels on screen (Xtream answers per channel).
        LiveTv.wantGuide(context, chanList.visibleRange().mapNotNull { chans.getOrNull(it) })
    }

    private fun showDetail(ch: LiveTv.Channel?) {
        if (ch == null) {
            detailEyebrow.text = ""; detailTitle.text = ""; detailTime.text = ""; detailDesc.text = ""
            detailBar.visibility = INVISIBLE; nextHead.visibility = INVISIBLE
            return
        }
        val now = System.currentTimeMillis()
        detailEyebrow.text = "${ch.number}  ·  ${ch.name}".uppercase(java.util.Locale.getDefault())
        val p = if (column == 2) progs.getOrNull(progIndex) else LiveTv.now(ch, now)
        detailTitle.text = p?.title ?: ch.name
        val action = if (column == 2 && p != null) context.getString(when {
            p.start > now -> if (LiveReminders.has(context, ch.id, p.start)) R.string.live_act_unremind else R.string.live_act_remind
            LiveTv.canCatchUp(ch, p, now) -> if (p.on(now)) R.string.live_act_restart else R.string.live_act_watch
            else -> R.string.live_act_live
        }) else null
        val time = when {
            p == null -> context.getString(R.string.live_no_guide)
            p.on(now) -> context.getString(R.string.live_time_left, timeFormat.format(p.start), timeFormat.format(p.stop), ((p.stop - now) / 60_000L).coerceAtLeast(1))
            else -> listOf(clock(p.start, now), timeFormat.format(p.stop)).joinToString(" – ")
        }
        detailTime.text = listOfNotNull(time, action).joinToString(" · ")
        detailBar.visibility = if (p != null && p.on(now)) VISIBLE else INVISIBLE
        if (p != null && p.on(now)) detailBar.fraction = (now - p.start).toFloat() / (p.stop - p.start)
        detailDesc.maxLines = if (column == 2) 3 else 5
        detailDesc.text = p?.desc.orEmpty()
        nextHead.text = context.getString(if (column == 2) R.string.live_programmes else R.string.live_next)
        nextHead.visibility = if (progs.isEmpty()) INVISIBLE else VISIBLE
    }

    /** The time, with the day when it isn't today. */
    private fun clock(t: Long, now: Long): String {
        val time = timeFormat.format(t)
        val day = { ms: Long -> java.util.Calendar.getInstance().apply { timeInMillis = ms }.let { it.get(java.util.Calendar.YEAR) * 400 + it.get(java.util.Calendar.DAY_OF_YEAR) } }
        if (day(t) == day(now)) return time
        val weekday = android.text.format.DateUtils.formatDateTime(context, t, android.text.format.DateUtils.FORMAT_SHOW_WEEKDAY or android.text.format.DateUtils.FORMAT_ABBREV_WEEKDAY)
        return "$weekday $time"
    }

    // ------------------------------------------------------------ rows

    private fun bindCategory(v: RowView, i: Int, selected: Boolean) {
        val c = cats.getOrNull(i)
        v.title.text = c?.second.orEmpty()
        v.sub.text = ""
        v.sub.visibility = GONE
        v.fav.visibility = GONE
        v.number.text = c?.let { countOf(it.first) }.orEmpty()
        v.logo.visibility = GONE
        v.bar.visibility = GONE
        v.mark(selected, column == 0)
    }

    private fun countOf(id: String): String = when {
        id == LiveTv.SEARCH -> if (query.isEmpty()) "" else "${hits.size}"
        id == LiveTv.FAVOURITES || id == LiveTv.RECENT -> "${channelsOf(id).size}"
        id == LiveTv.ALL -> "$allCount"
        id in locked && !pinGiven -> context.getString(R.string.live_locked_mark)
        else -> "${lineup?.count(id) ?: 0}"
    }

    private fun bindChannel(v: RowView, i: Int, selected: Boolean) {
        val ch = chans.getOrNull(i)
        v.number.text = ch?.number?.toString().orEmpty()
        v.title.text = ch?.name.orEmpty()
        val on = ch?.let { LiveTv.now(it) }
        v.sub.text = on?.title.orEmpty()
        v.sub.visibility = if (on == null) GONE else VISIBLE
        v.bar.visibility = if (on == null) GONE else VISIBLE
        if (on != null) v.bar.fraction = (System.currentTimeMillis() - on.start).toFloat() / (on.stop - on.start)
        // No logo: the slot stays, empty, so names line up down the list.
        v.logo.visibility = if (hasLogos) VISIBLE else GONE
        v.setLogo(ch?.logo)
        v.fav.visibility = if (ch != null && ch.id in LiveTv.favourites(context)) VISIBLE else GONE
        v.mark(selected, column == 1)
    }

    private fun bindProgramme(v: RowView, i: Int, selected: Boolean) {
        val p = progs.getOrNull(i)
        val ch = chans.getOrNull(chanIndex)
        val now = System.currentTimeMillis()
        v.number.text = p?.let { clock(it.start, now) }.orEmpty()
        v.title.text = p?.title.orEmpty()
        val state = when {
            p == null || ch == null -> null
            p.on(now) -> R.string.live_on_now
            p.stop <= now -> if (LiveTv.canCatchUp(ch, p, now)) R.string.live_catchup else null
            LiveReminders.has(context, ch.id, p.start) -> R.string.live_reminder_on
            else -> null
        }
        v.sub.text = state?.let { context.getString(it) }.orEmpty()
        v.sub.visibility = if (state == null) GONE else VISIBLE
        val on = p != null && p.on(now)
        v.bar.visibility = if (on) VISIBLE else GONE
        if (on) v.bar.fraction = (now - p!!.start).toFloat() / (p.stop - p.start)
        v.logo.visibility = GONE
        v.fav.visibility = GONE
        v.mark(selected, column == 2)
    }

    // ------------------------------------------------------------ keys

    fun handleKey(event: KeyEvent): Boolean {
        if (!isOpen) return false
        val code = event.keyCode
        if (event.action == KeyEvent.ACTION_UP) {
            if ((code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) && !holdHandled) press()
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) holdHandled = false
            return true
        }
        when (code) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> back()
            KeyEvent.KEYCODE_DPAD_UP -> move(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> move(1)
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_CHANNEL_UP -> move(-8)
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> move(8)
            KeyEvent.KEYCODE_DPAD_LEFT -> if (column > 0) { column--; render() }
            KeyEvent.KEYCODE_DPAD_RIGHT -> when (column) { 0 -> enter(); 1 -> programmes() }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (event.repeatCount == 1 && column == 1) { holdHandled = true; favourite() }
            KeyEvent.KEYCODE_MENU -> if (column == 1) favourite() else onSettings()
            KeyEvent.KEYCODE_SEARCH -> search()
            KeyEvent.KEYCODE_LAST_CHANNEL -> previous()
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> digit(code - KeyEvent.KEYCODE_0)
            else -> return code != KeyEvent.KEYCODE_HOME
        }
        return true
    }

    private fun move(by: Int) {
        when (column) {
            0 -> {
                if (cats.isEmpty()) return
                val next = (catIndex + by).coerceIn(0, cats.size - 1)
                if (next == catIndex) return
                catIndex = next
                chanIndex = 0
                if (cats[catIndex].first == LiveTv.SEARCH) runSearch()
                loadChannels()
            }
            1 -> {
                if (chans.isEmpty()) return
                val next = (chanIndex + by).coerceIn(0, chans.size - 1)
                if (next == chanIndex) return
                chanIndex = next
                render()
            }
            else -> {
                if (progs.isEmpty()) return
                val next = (progIndex + by).coerceIn(0, progs.size - 1)
                if (next == progIndex) return
                progIndex = next
                progList.bind(progs.size, progIndex)
                showDetail(chans.getOrNull(chanIndex))
            }
        }
    }

    private fun press() {
        when (column) {
            0 -> enter()
            1 -> chans.getOrNull(chanIndex)?.let { onPlay(it) }
            else -> programme()
        }
    }

    /** OK or Right on a category: its channels; Search asks what to find; a locked group asks for the PIN. */
    private fun enter() {
        val id = cats.getOrNull(catIndex)?.first ?: return
        when {
            id == LiveTv.SEARCH -> search()
            id in locked && !pinGiven -> onAskPin {
                pinGiven = true
                reload()
                if (chans.isNotEmpty()) { column = 1; render() }
            }
            chans.isNotEmpty() -> { column = 1; render() }
        }
    }

    /** Right on a channel: its programmes, from the earliest it can be watched again. */
    private fun programmes() {
        val ch = chans.getOrNull(chanIndex) ?: return
        LiveTv.wantArchive(context, ch)
        if (ch.archiveDays == 0 && LiveTv.timeline(ch).isEmpty()) { statusLine.text = context.getString(R.string.live_no_guide); return }
        column = 2
        progIndex = -1
        render()
    }

    /** OK on a programme: earlier, watch it from the start; later, set or clear a reminder; on now without catch-up, watch live. */
    private fun programme() {
        val ch = chans.getOrNull(chanIndex) ?: return
        val p = progs.getOrNull(progIndex) ?: return
        val now = System.currentTimeMillis()
        when {
            p.start > now -> {
                val set = LiveReminders.toggle(context, ch, p)
                android.widget.Toast.makeText(context,
                    if (set) context.getString(R.string.live_reminder_set, p.title, clock(p.start, now), ch.name) else context.getString(R.string.live_reminder_off, p.title),
                    android.widget.Toast.LENGTH_SHORT).show()
                progList.bind(progs.size, progIndex)
                showDetail(ch)
            }
            LiveTv.canCatchUp(ch, p, now) -> onCatchUp(ch, p)
            p.on(now) -> onPlay(ch)
        }
    }

    private fun search() {
        onSearch(query) { typed ->
            if (!isOpen) return@onSearch
            query = typed.trim().take(60)
            catIndex = 0
            chanIndex = 0
            reload()
            catIndex = cats.indexOfFirst { it.first == LiveTv.SEARCH }.coerceAtLeast(0)
            column = if (hits.isEmpty()) 0 else 1
            loadChannels()
            if (query.isNotEmpty() && hits.isEmpty()) statusLine.text = context.getString(R.string.live_search_none, query)
        }
    }

    /** Last channel: the one watched before the last; locked groups' channels only after the PIN. */
    private fun previous() {
        val lu = lineup ?: return
        val ch = LiveTv.previous(context, lu) { allowed(it) }
        if (ch == null) { statusLine.text = context.getString(R.string.live_no_previous); return }
        onPlay(ch)
    }

    private fun favourite() {
        val ch = chans.getOrNull(chanIndex) ?: return
        val added = LiveTv.toggleFavourite(context, ch.id)
        android.widget.Toast.makeText(context, context.getString(if (added) R.string.live_fav_added else R.string.live_fav_removed, ch.name), android.widget.Toast.LENGTH_SHORT).show()
    }

    private val jump = Runnable {
        val typed = digits
        digits = ""
        val lu = lineup ?: return@Runnable
        val all = channelsOf(LiveTv.ALL)
        val n = typed.toIntOrNull()
        val target = all.firstOrNull { it.number == n }
        // 0 on its own, with no channel 0: back to the channel before.
        if (target == null) { if (typed == "0") previous(); return@Runnable }
        catIndex = cats.indexOfFirst { it.first == LiveTv.ALL }.coerceAtLeast(0)
        column = 1
        chans = all
        chanIndex = chans.indexOf(target).coerceAtLeast(0)
        render()
        statusLine.text = context.getString(R.string.live_count, lu.channels.size, lu.categories.size)
    }

    private fun digit(d: Int) {
        if (digits.length >= 5) return
        digits += d
        statusLine.text = context.getString(R.string.live_jump, digits)
        main.removeCallbacks(jump)
        main.postDelayed(jump, 1200)
    }

    // ------------------------------------------------------------ views

    /**
     * A fixed set of [RowView]s over a list of [count] items; the selected one stays in view.
     * With [fill], only as many rows as the height holds are used, so none is cut off.
     */
    private class Rows(
        context: Context,
        private val slots: Int,
        private val rowHeight: Int,
        numberWidthDp: Int = 44,
        private val fill: Boolean = false,
        private val binder: (RowView, Int, Boolean) -> Unit,
    ) : LinearLayout(context) {
        private val gap = context.dp(4)
        private val rows = List(slots) { RowView(context, numberWidthDp) }
        private var first = 0
        private var count = 0
        private var selected = 0
        private var fit = slots

        init {
            orientation = VERTICAL
            rows.forEach { addView(it, LayoutParams(-1, rowHeight).apply { bottomMargin = gap }) }
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (!fill || h <= 0) return
            val n = ((h + gap) / (rowHeight + gap)).coerceIn(1, slots)
            if (n != fit) { fit = n; post { bind(count, selected) } }
        }

        fun bind(count: Int, selected: Int) {
            this.count = count
            this.selected = selected
            // Keep the selection a row in from either edge while there is more beyond it.
            if (selected < first + 1) first = (selected - 1).coerceAtLeast(0)
            if (selected > first + fit - 2) first = (selected - fit + 2).coerceAtMost((count - fit).coerceAtLeast(0))
            first = first.coerceIn(0, (count - fit).coerceAtLeast(0))
            for ((k, row) in rows.withIndex()) {
                val i = first + k
                row.visibility = when { k >= fit -> GONE; i < count -> VISIBLE; else -> INVISIBLE }
                if (k < fit && i < count) binder(row, i, i == selected)
            }
        }

        fun visibleRange(): IntRange = first until (first + fit).coerceAtMost(count)
    }

    private class RowView(context: Context, numberWidthDp: Int = 44) : LinearLayout(context) {
        val number = context.text("", 13f, context.getColor(R.color.cb_text2)).apply { typeface = Voice.mono; gravity = Gravity.END }
        val logo = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        val title = context.text("", 17f, context.getColor(R.color.cb_text), weight = 600)
        val sub = context.text("", 13f, context.getColor(R.color.cb_text2))
        val bar = Progress(context)
        val fav = context.text("★", 14f, Accent.primary)
        private var logoUrl: String? = null
        private val bg = GradientDrawable().apply { cornerRadius = context.dp(12).toFloat() }

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(12), 0, context.dp(14), 0)
            background = bg
            addView(number, LayoutParams(context.dp(numberWidthDp), -2))
            addView(logo, LayoutParams(context.dp(44), context.dp(32)).apply { marginStart = context.dp(10) })
            val col = LinearLayout(context).apply {
                orientation = VERTICAL
                addView(title)
                addView(sub, LayoutParams(-1, -2).apply { topMargin = context.dp(2) })
                addView(bar, LayoutParams(-1, context.dp(3)).apply { topMargin = context.dp(5) })
            }
            addView(col, LayoutParams(0, -2, 1f).apply { marginStart = context.dp(12) })
            addView(fav, LayoutParams(-2, -2).apply { marginStart = context.dp(8) })
            fav.visibility = GONE
        }

        fun mark(selected: Boolean, columnActive: Boolean) {
            when {
                selected && columnActive -> { bg.setColor(0xFF15212A.toInt()); bg.setStroke(context.dp(2), Accent.primary) }
                selected -> { bg.setColor(0xFF11161B.toInt()); bg.setStroke(context.dp(1), 0xFF29313D.toInt()) }
                else -> { bg.setColor(0); bg.setStroke(0, 0) }
            }
        }

        fun setLogo(url: String?) {
            if (url == logoUrl) return
            logoUrl = url
            logo.setImageDrawable(null)
            if (url.isNullOrEmpty()) return
            Logos.get(url) { bmp -> if (logoUrl == url) logo.setImageBitmap(bmp) }
        }
    }

    private class Progress(context: Context) : View(context) {
        var fraction = 0f
            set(v) { field = v.coerceIn(0f, 1f); invalidate() }
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF29313D.toInt() }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            val r = height / 2f
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, track)
            fill.color = Accent.primary
            canvas.drawRoundRect(0f, 0f, width * fraction, height.toFloat(), r, r, fill)
        }
    }

    /** Channel logos: small, downscaled, cached by link; at most two downloads at a time. */
    internal object Logos {
        private val cache = LruCache<String, Bitmap>(240)
        /** Memory is short: the guide downloads a logo again when it is next shown. */
        fun trim() = cache.evictAll()
        private val pending = HashMap<String, MutableList<(Bitmap) -> Unit>>()
        private val io = Executors.newFixedThreadPool(2)
        private val main = Handler(Looper.getMainLooper())
        private const val MAX_BYTES = 512 * 1024

        fun get(url: String, done: (Bitmap) -> Unit) {
            cache.get(url)?.let { done(it); return }
            synchronized(pending) {
                pending[url]?.let { it += done; return }
                pending[url] = mutableListOf(done)
            }
            io.execute {
                val bmp = try { fetch(url) } catch (_: Exception) { null }
                val waiting = synchronized(pending) { pending.remove(url) }.orEmpty()
                if (bmp != null) {
                    cache.put(url, bmp)
                    main.post { waiting.forEach { it(bmp) } }
                }
            }
        }

        private fun fetch(url: String): Bitmap? {
            val target = URL(url)
            if (target.protocol != "http" && target.protocol != "https") return null
            val conn = target.openConnection() as HttpURLConnection
            // Android follows a redirect only within the same scheme.
            conn.connectTimeout = 6000; conn.readTimeout = 8000; conn.instanceFollowRedirects = true
            return try {
                if (conn.responseCode != 200 || conn.contentLengthLong > MAX_BYTES) return null
                // Read no more than the cap: a reply without a length could otherwise be any size.
                val bytes = conn.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > MAX_BYTES) return null
                    }
                    out.toByteArray()
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 96 && bounds.outHeight / (sample * 2) >= 64) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            } finally {
                conn.disconnect()
            }
        }
    }
}
