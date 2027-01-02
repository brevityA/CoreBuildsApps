package tv.corebuilds.launcher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import java.util.Date
import java.util.Locale
import tv.corebuilds.launcher.LauncherActivity.Companion.PREVIEW_TAG

/** What the screensaver shows behind the clock. */
internal enum class SaverShow { SHOWS, BACKGROUND, DAY, RAIN, FLOW, HONEYCOMB, DOTS, GLOW, BLACK }

internal enum class SaverClock { LARGE, SMALL, OFF }

/** How much of the screen is lit: less the longer nobody is there. */
internal enum class SaverStage { FULL, DIM, BLACK, OFF }

/** Core's screensaver as it is set up. Times are minutes; 0 is never. */
internal data class SaverLook(
    val show: SaverShow = SaverShow.SHOWS,
    /** Minutes between pictures. */
    val change: Int = 2,
    val clock: SaverClock = SaverClock.LARGE,
    val weather: Boolean = true,
    /** OLED protection: the clock moves every minute, and the screen dims, goes black and then dark. */
    val protect: Boolean = true,
    val dim: Int = 5,
    val black: Int = 10,
    val off: Int = 30,
    /** Minutes Home sits untouched before Core starts it by itself. */
    val start: Int = 5,
) {
    /** Only what differs from the default, as name=value. */
    fun stored(): String {
        val d = SaverLook()
        return listOfNotNull(
            "show=${show.name}".takeIf { show != d.show }, "change=$change".takeIf { change != d.change }, "clock=${clock.name}".takeIf { clock != d.clock },
            "weather=$weather".takeIf { weather != d.weather }, "protect=$protect".takeIf { protect != d.protect }, "dim=$dim".takeIf { dim != d.dim },
            "black=$black".takeIf { black != d.black }, "off=$off".takeIf { off != d.off }, "start=$start".takeIf { start != d.start },
        ).joinToString(",")
    }

    /** What is lit after [ms] of screensaver. The darkest step reached wins, whatever order the times are in. */
    fun stage(ms: Long): SaverStage {
        fun past(minutes: Int) = minutes > 0 && ms >= minutes * 60_000L
        return when {
            !protect -> SaverStage.FULL
            past(off) -> SaverStage.OFF
            past(black) -> SaverStage.BLACK
            past(dim) -> SaverStage.DIM
            else -> SaverStage.FULL
        }
    }

    /** The steps this look goes through, in the order they come. */
    fun stages(): List<SaverStage> = (listOf(0) + listOf(dim, black, off).filter { it > 0 }.sorted()).map { stage(it * 60_000L) }.distinct()

    companion object {
        val CHANGE = listOf(1, 2, 5, 10)
        val DIM = listOf(0, 2, 5, 10)
        val BLACK = listOf(0, 5, 10, 20)
        val OFF = listOf(0, 15, 30, 60)
        val START = listOf(0, 2, 5, 10, 20)

        /** Anything missing, unknown or out of range is the default. */
        fun parse(stored: String?): SaverLook {
            val v = stored.orEmpty().split(',').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
            val d = SaverLook()
            fun minutes(key: String, among: List<Int>, default: Int) = v[key]?.toIntOrNull()?.takeIf { it in among } ?: default
            return SaverLook(
                show = SaverShow.entries.firstOrNull { it.name == v["show"] } ?: d.show,
                change = minutes("change", CHANGE, d.change),
                clock = SaverClock.entries.firstOrNull { it.name == v["clock"] } ?: d.clock,
                weather = v["weather"]?.toBooleanStrictOrNull() ?: d.weather,
                protect = v["protect"]?.toBooleanStrictOrNull() ?: d.protect,
                dim = minutes("dim", DIM, d.dim),
                black = minutes("black", BLACK, d.black),
                off = minutes("off", OFF, d.off),
                start = minutes("start", START, d.start),
            )
        }
    }
}

/** What a [SaverView] draws from. Everything here is asked for off the main thread. */
internal class SaverSource(
    /** The shows to take pictures from, best first. */
    val shows: () -> List<WatchItem>,
    val wallpaper: () -> Bitmap?,
    /** The Core Motion loop that is Home's background, if one is. */
    val motion: String?,
    val unit: TempUnit,
    /** Whether the user has weather on at all: Core asks for none otherwise. */
    val weather: Boolean,
    /** Where the weather is for, which is also where the sun rises; null when Core has no place. */
    val place: () -> WeatherSpot? = { null },
    /** The weather now, as its code; null when Core has none. */
    val sky: () -> Int? = { null },
    /** The animation that is Home's background, if one is: what "Your background" shows then. */
    val live: SaverShow? = null,
)

/**
 * The screensaver: a picture, the time, and what to watch next. The same view is Core's own over
 * an idle Home ([SaverHost]), the TV's screensaver ([CoreDream]) and the small one in Customise.
 *
 * Every size is a share of this view's width, so it looks the same in all three.
 */
internal class SaverView(context: Context) : FrameLayout(context) {
    private val ui = Handler(Looper.getMainLooper())
    private var look = SaverLook()
    private var source: SaverSource? = null
    private var running = false
    private var startedAt = 0L

    var stage = SaverStage.FULL
        private set
    /** Which of [SPOTS] the clock is in. */
    var spot = 0
        private set
    /** The show on screen, if the picture is one. */
    var item: WatchItem? = null
        private set
    /** Called when a preview has shown each step. */
    var onDone: (() -> Unit)? = null

    /** The time of day; a test moves it on by itself. */
    internal var clock: () -> Long = System::currentTimeMillis

    private var steps: List<SaverStage>? = null
    private var step = 0

    private class Picture(val bitmap: Bitmap, val item: WatchItem?)
    private var now: Picture? = null
    private var before: Picture? = null
    private var shows: List<WatchItem> = emptyList()
    private var showAt = -1
    private var changedAt = 0L
    private var loading = false
    /** Bumped at each start and stop: a picture asked for before then is not shown after. */
    private var turn = 0

    private var fade = 1f
    private var fader: ValueAnimator? = null
    /** How bright the picture and the words are, 0..1; eased between stages. */
    private var picLevel = level(SaverStage.FULL)
    private var wordLevel = words(SaverStage.FULL)
    private var dimmer: ValueAnimator? = null
    private var wordFade = 1f
    private var mover: ValueAnimator? = null

    private var phase = 0f
    private var driftAt = 0L
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val src = Rect()
    private val dst = RectF()
    private var scene: SaverScene? = null
    private var sceneFor = 0
    /** An animation of Core's own is what is showing: chosen, or because there is no picture to show. */
    var flowing = false
        private set

    /** The motion loop sits in a layer of its own: [MotionView] fades itself in and out, this one is dimmed. */
    private val motionLayer = FrameLayout(context)
    private var motion: MotionView? = null
    private val wordsView = Words(context)

    init {
        setWillNotDraw(false)
        setBackgroundColor(Color.BLACK)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(motionLayer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(wordsView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /**
     * Starts, or starts over with a new look. A [preview] goes through each step in seconds; [still] keeps to the first one.
     * [since] is when the screensaver it takes over from started ([SaverSpell]), so the screen stays as dark as it was.
     */
    fun start(wanted: SaverLook, source: SaverSource, preview: Boolean = false, still: Boolean = false, since: Long? = null) {
        val look = if (wanted.show == SaverShow.BACKGROUND && source.live != null) wanted.copy(show = source.live) else wanted
        val sameShow = running && this.look.show == look.show
        this.look = if (still) look.copy(dim = 0, black = 0, off = 0) else look
        this.source = source
        steps = if (preview) look.stages() else null
        step = 0
        startedAt = since ?: SystemClock.elapsedRealtime()
        // The clock starts somewhere new each time, so short spells do not all light the same place.
        if (!running && look.protect && !still) spot = ((clock() / 60_000L) % SPOTS.size).toInt() else if (!look.protect) spot = 0
        settle(if (since == null) SaverStage.FULL else this.look.stage(SystemClock.elapsedRealtime() - since))
        running = true
        wordsView.refresh()
        if (!sameShow) { turn++; loading = false; shows = emptyList(); showAt = -1; now = null; before = null; item = null; motion(null); scene = null; flowing = look.show in SaverScene.DRAWN; load(first = true) }
        ui.removeCallbacks(tick)
        ui.postDelayed(tick, wait())
        drift()
        invalidate()
    }

    fun stop() {
        running = false
        turn++
        ui.removeCallbacks(tick)
        removeCallbacks(drifting)
        listOf(fader, dimmer, mover).forEach { it?.cancel() }
        motion(null)
        now = null; before = null; item = null; scene = null; flowing = false
    }

    override fun onDetachedFromWindow() {
        if (running) stop()
        super.onDetachedFromWindow()
    }

    // ------------------------------------------------------------------ time

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            val steps = steps
            if (steps != null) {
                step++
                if (step >= steps.size) { onDone?.invoke(); return }
                shift(steps[step])
            } else shift(look.stage(SystemClock.elapsedRealtime() - startedAt))
            if (look.protect) move() else wordsView.refresh()
            if (look.show == SaverShow.SHOWS && lit() && steps == null && SystemClock.elapsedRealtime() - changedAt >= look.change * 60_000L - 1000L) load()
            ui.postDelayed(this, wait())
        }
    }

    /** To the next minute, when the time changes; a dark screen has no time on it, so it is left alone. */
    private fun wait(): Long = when {
        steps != null -> PREVIEW_MS
        stage == SaverStage.OFF -> DAY_MS
        else -> 60_000L - clock() % 60_000L + 20L
    }

    private fun lit() = stage == SaverStage.FULL || stage == SaverStage.DIM

    private fun settle(to: SaverStage) {
        dimmer?.cancel()
        stage = to
        picLevel = level(to); wordLevel = words(to)
        motionLayer.alpha = picLevel
    }

    private fun shift(next: SaverStage) {
        if (next == stage) return
        val fromPic = picLevel
        val fromWords = wordLevel
        val was = lit()
        stage = next
        dimmer?.cancel()
        dimmer = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (steps != null) 700L else 2_500L
            addUpdateListener {
                val t = it.animatedValue as Float
                picLevel = fromPic + (level(next) - fromPic) * t
                wordLevel = fromWords + (words(next) - fromWords) * t
                motionLayer.alpha = picLevel
                invalidate(); wordsView.invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    // Black: the picture is let go of, and so is the video decoder.
                    if (was && !lit()) { motion(null); now = null; before = null; scene = null; removeCallbacks(drifting) }
                }
            })
            start()
        }
    }

    /** The words fade out, step to the next place with the new time, and fade back in. */
    private fun move() {
        if (stage == SaverStage.OFF) return
        mover?.cancel()
        var stepped = false
        mover = ValueAnimator.ofFloat(0f, 2f).apply {
            duration = 1_400L
            addUpdateListener {
                val t = it.animatedValue as Float
                if (t >= 1f && !stepped) { stepped = true; spot = (spot + 1) % SPOTS.size; wordsView.refresh() }
                wordFade = kotlin.math.abs(1f - t)
                wordsView.invalidate()
            }
            start()
        }
    }

    // ------------------------------------------------------------------ pictures

    private fun load(first: Boolean = false) {
        val source = source ?: return
        if (loading || !lit() || look.show == SaverShow.BLACK || look.show in SaverScene.DRAWN) return
        loading = true
        changedAt = SystemClock.elapsedRealtime()
        val mine = turn
        val wanted = look.show
        val known = shows
        val at = showAt
        val app = context.applicationContext
        Thread({
            var list = known
            var index = at
            var found: Picture? = null
            try {
                if (wanted == SaverShow.SHOWS) {
                    if (first) list = pick(source.shows())
                    // A picture that will not load is passed over; once round without one is no picture.
                    for (i in list.indices) {
                        index = (at + 1 + i).mod(list.size)
                        val art = WatchNext.big(app, list[index]) ?: continue
                        found = Picture(art, list[index])
                        break
                    }
                }
                if (found == null && first && source.motion == null) found = source.wallpaper()?.let { Picture(it, null) }
            } catch (_: Exception) {
            } catch (_: OutOfMemoryError) {
                // Black with a clock is still a screensaver.
            }
            ui.post {
                if (mine != turn) return@post
                loading = false
                shows = list
                if (found != null) { showAt = index; show(found) }
                else if (first && lit()) { motion(source.motion); flowing = source.motion == null; drift(); invalidate() }
            }
        }, "core-saver").start()
    }

    private fun show(next: Picture) {
        if (!running || !lit() || next.bitmap === now?.bitmap) return
        before = now
        now = next
        item = next.item
        fader?.cancel()
        fader = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1_500L
            addUpdateListener { fade = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { before = null }
            })
            start()
        }
        wordsView.refresh()
        drift()
    }

    private fun motion(path: String?) {
        if (path == null) { motion?.suspend(); motionLayer.removeAllViews(); motion = null; return }
        motion = MotionView(context).also { motionLayer.addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)); it.play(path) }
    }

    /** The picture creeps a little, as Home's own does, so no edge in it stays on one pixel. */
    private val drifting = object : Runnable {
        override fun run() {
            if (!running || !lit() || now == null && !flowing) return
            val t = SystemClock.uptimeMillis()
            phase = IdleTicks.driftPhase(phase, t - driftAt)
            driftAt = t
            invalidate()
            postDelayed(this, if (flowing) SaverScene.frameMs(look.show, Performance.light, stage == SaverStage.DIM) else IdleTicks.DRIFT_FRAME_MS)
        }
    }

    private fun drift() {
        removeCallbacks(drifting)
        // Animations off: nothing glides, but each minute still finds it a little further on.
        if (Motion.off || Performance.light && !flowing) return
        driftAt = SystemClock.uptimeMillis()
        post(drifting)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (picLevel <= 0f || look.show == SaverShow.BLACK) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val p = now
        if (flowing) {
            if (scene == null || sceneFor != width) { scene = SaverScene.of(look.show, width, height, Accent.primary, SaverFacts({ clock() }, { source?.place?.invoke() }, { source?.sky?.invoke() })); sceneFor = width }
            scene?.draw(canvas, (SystemClock.elapsedRealtime() - startedAt) / 1000f, picLevel)
            return
        }
        before?.let { picture(canvas, it.bitmap, picLevel, w, h) }
        p?.let { picture(canvas, it.bitmap, picLevel * if (before != null || fade < 1f) fade else 1f, w, h) }
    }

    private fun picture(canvas: Canvas, b: Bitmap, level: Float, w: Float, h: Float) {
        if (b.isRecycled) return
        val t = IdleTicks.driftEase(phase)
        val s = maxOf(w / b.width, h / b.height) * (1.05f + 0.05f * t)
        val bw = b.width * s
        val bh = b.height * s
        val x = (w - bw) / 2f - w * 0.02f * t
        val y = (h - bh) / 2f - h * 0.015f * t
        src.set(0, 0, b.width, b.height)
        dst.set(x, y, x + bw, y + bh)
        paint.alpha = (255 * level).toInt().coerceIn(0, 255)
        canvas.drawBitmap(b, src, dst, paint)
    }

    // ------------------------------------------------------------------ words

    /** The clock and the lines under it, in one block that moves as one. */
    private inner class Words(context: Context) : View(context) {
        private inner class Line(val text: String, val size: Float, val weight: Int, val colour: Int, val gap: Float)
        private var lines: List<Line> = emptyList()
        private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val halo = Paint(Paint.ANTI_ALIAS_FLAG)

        fun refresh() {
            val at = Date(clock())
            val list = ArrayList<Line>()
            if (look.clock != SaverClock.OFF) {
                val size = if (look.clock == SaverClock.LARGE) 85f else 52f
                list += Line(DateFormat.format(if (CoreTime.is24(context)) "HH:mm" else "h:mm", at).toString(), size, 500, SOFT, 0f)
                list += Line(DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM"), at).toString(), 17f, 400, FAINT, 10f)
                weatherLine()?.let { list += Line(it, 15f, 400, FAINT, 5f) }
            }
            if (lit()) item?.let { show ->
                list += Line(context.getString(R.string.saver_next), 13.5f, 400, Accent.primary, 28f)
                list += Line(show.title, 26f, 600, SOFT, 3f)
                show.shortLine().takeIf { it.isNotEmpty() }?.let { list += Line(it, 14f, 400, FAINT, 4f) }
            }
            lines = list
            invalidate()
        }

        private fun weatherLine(): String? {
            val s = source ?: return null
            if (!look.weather || !s.weather || !lit()) return null
            val w = WeatherStore.recent(context) ?: return null
            return listOf("${w.degrees(s.unit)}${w.shortUnit(s.unit)}", w.label(context)).filter { it.isNotEmpty() }.joinToString("  ")
        }

        override fun onDraw(canvas: Canvas) {
            val level = wordLevel * wordFade
            if (level <= 0f || lines.isEmpty() || width == 0) return
            // On black only the clock and date stay; the show belongs to its picture.
            val shown = if (lit()) lines else lines.filter { it.colour != Accent.primary }.take(2)
            val u = width / 960f
            val most = width * 0.42f
            var wide = 0f
            var high = 0f
            shown.forEach { l -> set(l, u); wide = maxOf(wide, minOf(text.measureText(l.text), most)); high += l.gap * u + (text.descent() - text.ascent()) }
            val margin = 52f * u
            val (fx, fy) = if (look.protect) SPOTS[spot] else REST
            val x = margin + (width - margin * 2 - wide).coerceAtLeast(0f) * fx
            var y = margin * 0.8f + (height - margin * 1.6f - high).coerceAtLeast(0f) * fy
            if (picLevel > 0f && look.show != SaverShow.BLACK) {
                // A soft shade under the words, so they read on a bright picture.
                val r = maxOf(wide, high) * 0.95f + 40f * u
                val cx = x + wide / 2f
                val cy = y + high / 2f
                halo.shader = android.graphics.RadialGradient(cx, cy, r, intArrayOf(0xB3000000.toInt(), 0x80000000.toInt(), 0), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
                halo.alpha = (255 * wordFade).toInt()
                canvas.drawCircle(cx, cy, r, halo)
            }
            shown.forEach { l ->
                set(l, u)
                y += l.gap * u - text.ascent()
                text.alpha = (Color.alpha(l.colour) * level).toInt().coerceIn(0, 255)
                canvas.drawText(TextUtils.ellipsize(l.text, text, most, TextUtils.TruncateAt.END).toString(), x, y, text)
                y += text.descent()
            }
        }

        private fun set(l: Line, u: Float) {
            text.typeface = Fonts.body(context, l.weight)
            text.textSize = l.size * u
            text.color = l.colour
        }
    }

    companion object {
        /** Never bright white: the clock is the one thing lit for hours. */
        private const val SOFT = 0xFFD3DAE0.toInt()
        private const val FAINT = 0xD9C5CED7.toInt()
        const val PREVIEW_MS = 5_000L
        private const val DAY_MS = 24 * 3_600_000L

        /** Where the clock goes, as shares of the free room: neighbours in time are far apart on screen. */
        val SPOTS = listOf(0f to 0.35f, 1f to 0.12f, 0.45f to 0.95f, 1f to 0.8f, 0.05f to 0.75f, 0.62f to 0f, 0.8f to 0.5f, 0.3f to 0.15f)
        /** With protection off it stays here, bottom left. */
        val REST = 0f to 1f

        fun level(s: SaverStage) = when (s) { SaverStage.FULL -> 0.92f; SaverStage.DIM -> 0.4f; else -> 0f }
        fun words(s: SaverStage) = when (s) { SaverStage.FULL -> 1f; SaverStage.DIM -> 0.75f; SaverStage.BLACK -> 0.5f; SaverStage.OFF -> 0f }

        /** Shows with a real picture for the whole screen: not a channel's logo or a drawn match-up. */
        fun pick(items: List<WatchItem>): List<WatchItem> =
            items.filter { i -> !i.logo && i.game == null && i.screenArt.any { !Matchup.isMatchup(it) } }.distinctBy { it.title }.take(12)
    }
}

/**
 * One spell of nobody being there. Home's screensaver comes first and the TV's own ([CoreDream])
 * takes over from it, minutes later: the dim, black and off steps count from the first of the two.
 */
internal object SaverSpell {
    /** The TV's screensaver opens within a moment of Home's closing; anything later is a new spell. */
    private const val GAP_MS = 15_000L
    private var since = 0L
    /** When Home's closed under something else; 0 while it is still up. */
    private var left = 0L

    fun began() { since = SystemClock.elapsedRealtime(); left = 0L }
    /** Home's screensaver closed with nobody there: the TV's may be next. */
    fun handedOver() { if (since != 0L) left = SystemClock.elapsedRealtime() }
    fun over() { since = 0L; left = 0L }

    /** When this spell started, or null for a new one. */
    fun ongoing(): Long? = since.takeIf { it != 0L && (left == 0L || SystemClock.elapsedRealtime() - left <= GAP_MS) }
}

/**
 * Core's screensaver over its own Home: starts once Home has sat untouched, with no permission
 * and whatever the TV's own settings say. It never keeps the TV awake, so the TV's sleep timer
 * and its own screensaver still come when they are due. Any button ends it, and does only that.
 */
internal class SaverHost(private val a: LauncherActivity) {
    private val ui = Handler(Looper.getMainLooper())
    var view: SaverView? = null
        private set
    val showing get() = view != null
    /** The key that ended it, until it is let go: Home must not act on it. */
    private var waking = 0

    private val due = Runnable { if (a.saverMayStart()) start() else arm() }

    /** Starts the wait over; every key press calls it. */
    fun arm() {
        ui.removeCallbacks(due)
        val minutes = a.state.settings.saver.start
        if (minutes > 0 && !showing && a.onScreen) ui.postDelayed(due, minutes * 60_000L)
    }

    fun disarm() = ui.removeCallbacks(due)

    @SuppressLint("ClickableViewAccessibility")
    fun start(preview: Boolean = false) {
        if (showing) return
        val root = a.homeRoot ?: return
        disarm()
        val v = SaverView(a).apply {
            // Not one of Home's layers: Customise's live preview must not shrink it.
            tag = PREVIEW_TAG
            alpha = 0f
            setOnTouchListener { _, _ -> end(); true }
            setOnGenericMotionListener { _, _ -> end(); true }
            onDone = { end() }
        }
        view = v
        root.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        // Before its own loop starts: a cheap TV has one video decoder.
        a.homeRests(true)
        v.start(a.state.settings.saver, a.saverSource(), preview)
        if (preview) SaverSpell.over() else SaverSpell.began()
        // Once it covers the screen nothing behind it is drawn.
        v.animate().alpha(1f).setDuration(if (preview) 400L else 1_200L).withEndAction { if (view === v) root.cover = v }.start()
    }

    /** Back to Home. False when it was not showing. */
    fun end(now: Boolean = false): Boolean {
        val v = view ?: return false
        view = null
        a.homeRoot?.cover = null
        v.animate().cancel()
        v.onDone = null
        if (now) SaverSpell.handedOver() else SaverSpell.over()
        fun gone() { v.stop(); (v.parent as? ViewGroup)?.removeView(v) }
        if (now) gone() else v.animate().alpha(0f).setDuration(220L).withEndAction { gone() }.start()
        a.homeRests(false)
        arm()
        return true
    }

    /** True when the screensaver took the key. */
    fun key(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        if (showing) {
            if (!down) return true
            end()
            // Volume and play or pause still do their own thing.
            if (event.keyCode in PASS) return false
            waking = event.keyCode
            return true
        }
        if (waking == 0 || event.keyCode != waking) { if (down) waking = 0; return false }
        // A fresh press of the same button is a new one; a repeat or the release belongs to the waking press.
        if (down && event.repeatCount == 0) { waking = 0; return false }
        if (!down) waking = 0
        return true
    }

    private companion object {
        val PASS = setOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_MUTE,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_STOP)
    }
}
