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
 * number keys jump to a channel number; Back steps out, then closes.
 *
 * Lineups run to tens of thousands of channels, so each list keeps a fixed set of row views
 * and rebinds them as focus moves: nothing scrolls, and the projector's GPU draws a handful
 * of rows per move.
 */
@SuppressLint("ViewConstructor")
internal class LiveGuide(context: Context) : FrameLayout(context) {
    var onPlay: (LiveTv.Channel) -> Unit = {}
    var onClosed: () -> Unit = {}
    var onSettings: () -> Unit = {}

    val isOpen get() = visibility == VISIBLE

    private val main = Handler(Looper.getMainLooper())
    private val text = context.getColor(R.color.cb_text)
    private val text2 = context.getColor(R.color.cb_text2)
    private val timeFormat = android.text.format.DateFormat.getTimeFormat(context)

    private var lineup: LiveTv.Lineup? = null
    private var hasLogos = false
    private var cats: List<Pair<String, String>> = emptyList()
    private var chans: List<LiveTv.Channel> = emptyList()
    private var catIndex = 0
    private var chanIndex = 0
    /** 0: categories, 1: channels. */
    private var column = 1
    private var holdHandled = false
    private var digits = ""

    private val header = context.eyebrow(context.getString(R.string.live_eyebrow), Accent.primary, sizeSp = 12f)
    private val statusLine = context.text("", 13f, text2)
    private val hints = context.text(context.getString(R.string.live_hints), 12f, text2)
    private val catList = Rows(context, 9, context.dp(46)) { v, i, sel -> bindCategory(v, i, sel) }
    private val chanList = Rows(context, 7, context.dp(56)) { v, i, sel -> bindChannel(v, i, sel) }
    private val detailEyebrow = context.eyebrow("", Accent.primary, sizeSp = 12f)
    private val detailTitle = context.text("", 28f, text, weight = 700, maxLines = 2).apply { typeface = Voice.display }
    private val detailTime = context.text("", 14f, text2)
    private val detailBar = Progress(context)
    private val detailDesc = context.text("", 15f, text2, maxLines = 5)
    private val nextHead = context.eyebrow(context.getString(R.string.live_next), text2, sizeSp = 11f)
    private val nextList = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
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
            addView(catList, LinearLayout.LayoutParams(context.dp(230), LinearLayout.LayoutParams.MATCH_PARENT))
            addView(chanList, LinearLayout.LayoutParams(context.dp(380), LinearLayout.LayoutParams.MATCH_PARENT).apply { marginStart = context.dp(16) })
            val detail = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(context.dp(28), context.dp(6), 0, 0)
                addView(detailEyebrow)
                addView(detailTitle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(10) })
                addView(detailTime, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(10) })
                addView(detailBar, LinearLayout.LayoutParams(-1, context.dp(4)).apply { topMargin = context.dp(10) })
                addView(detailDesc, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(14) })
                addView(nextHead, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(22) })
                addView(nextList, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(8) })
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
        catIndex = 0; chanIndex = 0; column = 1
        reload()
        Thread {
            LiveTv.lineup(context)
            LiveTv.refresh(context)
            main.post { if (isOpen) reload() }
        }.start()
    }

    /** Back: from the channels to the categories, then out. */
    fun back() {
        if (column == 1 && cats.size > 1) { column = 0; render() } else close()
    }

    fun close() {
        LiveTv.listeners -= listener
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
            cats = emptyList(); chans = emptyList()
            empty.visibility = VISIBLE
            empty.text = when {
                !LiveTv.source(context).configured -> context.getString(R.string.live_empty_setup)
                st is LiveTv.Status.Failed -> st.why
                else -> context.getString(R.string.live_loading)
            }
            catList.bind(0, 0); chanList.bind(0, 0); showDetail(null)
            return
        }
        empty.visibility = GONE
        val favs = LiveTv.favourites(context)
        val recent = LiveTv.recent(context)
        cats = buildList {
            if (favs.isNotEmpty()) add(LiveTv.FAVOURITES to context.getString(R.string.live_favourites))
            if (recent.isNotEmpty()) add(LiveTv.RECENT to context.getString(R.string.live_recent))
            add(LiveTv.ALL to context.getString(R.string.live_all))
            lu.categories.forEach { add(it.id to it.name) }
        }
        catIndex = cats.indexOfFirst { it.first == keepCat }.takeIf { it >= 0 } ?: cats.indexOfFirst { it.first == LiveTv.ALL }.coerceAtLeast(0)
        loadChannels(keepChan)
    }

    private fun channelsOf(id: String): List<LiveTv.Channel> {
        val lu = lineup ?: return emptyList()
        return when (id) {
            LiveTv.FAVOURITES -> LiveTv.favourites(context).mapNotNull { lu.channel(it) }.sortedBy { it.number }
            LiveTv.RECENT -> LiveTv.recent(context).mapNotNull { lu.channel(it) }
            else -> lu.inCategory(id)
        }
    }

    private fun loadChannels(keep: String? = null) {
        chans = channelsOf(cats.getOrNull(catIndex)?.first ?: LiveTv.ALL)
        chanIndex = keep?.let { k -> chans.indexOfFirst { it.id == k } }?.takeIf { it >= 0 } ?: chanIndex.coerceIn(0, (chans.size - 1).coerceAtLeast(0))
        render()
    }

    private fun render() {
        catList.bind(cats.size, catIndex)
        chanList.bind(chans.size, chanIndex)
        val ch = chans.getOrNull(chanIndex)
        showDetail(ch)
        // Ask for the guide of the channels on screen (Xtream answers per channel).
        LiveTv.wantGuide(context, chanList.visibleRange().mapNotNull { chans.getOrNull(it) })
    }

    private fun showDetail(ch: LiveTv.Channel?) {
        nextList.removeAllViews()
        if (ch == null) {
            detailEyebrow.text = ""; detailTitle.text = ""; detailTime.text = ""; detailDesc.text = ""
            detailBar.visibility = INVISIBLE; nextHead.visibility = INVISIBLE
            return
        }
        val now = System.currentTimeMillis()
        val list = LiveTv.programmes(ch).filter { it.stop > now }
        val on = list.firstOrNull { it.on(now) }
        detailEyebrow.text = "${ch.number}  ·  ${ch.name}".uppercase(java.util.Locale.getDefault())
        detailTitle.text = on?.title ?: ch.name
        if (on != null) {
            val left = ((on.stop - now) / 60_000L).coerceAtLeast(1)
            detailTime.text = context.getString(R.string.live_time_left, timeFormat.format(on.start), timeFormat.format(on.stop), left)
            detailBar.visibility = VISIBLE
            detailBar.fraction = (now - on.start).toFloat() / (on.stop - on.start)
        } else {
            detailTime.text = context.getString(R.string.live_no_guide)
            detailBar.visibility = INVISIBLE
        }
        detailDesc.text = on?.desc.orEmpty()
        val next = list.filter { it !== on }.take(4)
        nextHead.visibility = if (next.isEmpty()) INVISIBLE else VISIBLE
        for (p in next) {
            nextList.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, context.dp(5), 0, context.dp(5))
                addView(context.text(timeFormat.format(p.start), 14f, Accent.primary).apply { typeface = Voice.mono }, LinearLayout.LayoutParams(context.dp(84), -2))
                addView(context.text(p.title, 15f, text), LinearLayout.LayoutParams(0, -2, 1f))
            })
        }
    }

    // ------------------------------------------------------------ rows

    private fun bindCategory(v: RowView, i: Int, selected: Boolean) {
        val c = cats.getOrNull(i)
        v.title.text = c?.second.orEmpty()
        v.sub.text = ""
        v.sub.visibility = GONE
        v.fav.visibility = GONE
        v.number.text = c?.let { "${countOf(it.first)}" }.orEmpty()
        v.logo.visibility = GONE
        v.bar.visibility = GONE
        v.mark(selected, column == 0)
    }

    private fun countOf(id: String) = when (id) {
        LiveTv.FAVOURITES -> LiveTv.favourites(context).size
        LiveTv.RECENT -> LiveTv.recent(context).size
        else -> lineup?.count(id) ?: 0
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
            KeyEvent.KEYCODE_DPAD_LEFT -> if (column == 1) { column = 0; render() }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (column == 0 && chans.isNotEmpty()) { column = 1; render() }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (event.repeatCount == 1 && column == 1) { holdHandled = true; favourite() }
            KeyEvent.KEYCODE_MENU -> if (column == 1) favourite() else onSettings()
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> digit(code - KeyEvent.KEYCODE_0)
            else -> return code != KeyEvent.KEYCODE_HOME
        }
        return true
    }

    private fun move(by: Int) {
        if (column == 0) {
            if (cats.isEmpty()) return
            val next = (catIndex + by).coerceIn(0, cats.size - 1)
            if (next == catIndex) return
            catIndex = next
            chanIndex = 0
            loadChannels()
        } else {
            if (chans.isEmpty()) return
            val next = (chanIndex + by).coerceIn(0, chans.size - 1)
            if (next == chanIndex) return
            chanIndex = next
            render()
        }
    }

    private fun press() {
        if (column == 0) { if (chans.isNotEmpty()) { column = 1; render() }; return }
        chans.getOrNull(chanIndex)?.let { onPlay(it) }
    }

    private fun favourite() {
        val ch = chans.getOrNull(chanIndex) ?: return
        val added = LiveTv.toggleFavourite(context, ch.id)
        android.widget.Toast.makeText(context, context.getString(if (added) R.string.live_fav_added else R.string.live_fav_removed, ch.name), android.widget.Toast.LENGTH_SHORT).show()
    }

    private val jump = Runnable {
        val n = digits.toIntOrNull()
        digits = ""
        val lu = lineup ?: return@Runnable
        val target = lu.channels.firstOrNull { it.number == n } ?: return@Runnable
        catIndex = cats.indexOfFirst { it.first == LiveTv.ALL }.coerceAtLeast(0)
        column = 1
        chans = channelsOf(LiveTv.ALL)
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

    /** A fixed set of [RowView]s over a list of [count] items; the selected one stays in view. */
    private class Rows(context: Context, private val slots: Int, rowHeight: Int, private val binder: (RowView, Int, Boolean) -> Unit) : LinearLayout(context) {
        private val rows = List(slots) { RowView(context) }
        private var first = 0
        private var count = 0

        init {
            orientation = VERTICAL
            rows.forEach { addView(it, LayoutParams(-1, rowHeight).apply { bottomMargin = context.dp(4) }) }
        }

        fun bind(count: Int, selected: Int) {
            this.count = count
            // Keep the selection a row in from either edge while there is more beyond it.
            if (selected < first + 1) first = (selected - 1).coerceAtLeast(0)
            if (selected > first + slots - 2) first = (selected - slots + 2).coerceAtMost((count - slots).coerceAtLeast(0))
            first = first.coerceIn(0, (count - slots).coerceAtLeast(0))
            for ((k, row) in rows.withIndex()) {
                val i = first + k
                row.visibility = if (i < count) VISIBLE else INVISIBLE
                if (i < count) binder(row, i, i == selected)
            }
        }

        fun visibleRange(): IntRange = first until (first + slots).coerceAtMost(count)
    }

    private class RowView(context: Context) : LinearLayout(context) {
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
            addView(number, LayoutParams(context.dp(44), -2))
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
