package tv.corebuilds.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.format.DateFormat
import android.text.format.Formatter
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** The widgets the Widgets row can hold, in the order the user put them. */
internal enum class WidgetKind {
    CLOCK, NOW_PLAYING, STATS, UP_NEXT, RADIO, SCORES, WEATHER, COUNTDOWN, PHOTOS, APPS,
    /** Further ones of the same widget. Each has its own contents, look and place, saved under its own name. */
    COUNTDOWN_2, COUNTDOWN_3, PHOTOS_2, PHOTOS_3, APPS_2, APPS_3;

    /** The widget this is one of; itself for the first. */
    val base: WidgetKind get() = when (this) {
        COUNTDOWN_2, COUNTDOWN_3 -> COUNTDOWN
        PHOTOS_2, PHOTOS_3 -> PHOTOS
        APPS_2, APPS_3 -> APPS
        else -> this
    }

    /** 1 for the first of its kind, then 2 and 3. */
    val number: Int get() = if (base == this) 1 else name.last().digitToInt()

    companion object {
        /** Shown when widgets are first switched on. Radio waits until a music app is chosen for it; Scores until scores are on. */
        val DEFAULTS = listOf(CLOCK, NOW_PLAYING, STATS, UP_NEXT)

        /** As many as fit above the rows (HomePlacementTest). */
        const val MAX = 10

        /** The next of [kind]'s siblings not among [chosen]; null when all are, or there is only ever one. */
        fun another(kind: WidgetKind, chosen: List<WidgetKind>): WidgetKind? =
            entries.filter { it.base == kind.base }.takeIf { it.size > 1 }?.firstOrNull { it !in chosen }

        /** [chosen] with [kind] in it, beside the others of its kind. */
        fun with(kind: WidgetKind, chosen: List<WidgetKind>): List<WidgetKind> {
            if (kind in chosen) return chosen
            val at = chosen.indexOfLast { it.base == kind.base }
            return if (at < 0) chosen + kind else chosen.take(at + 1) + kind + chosen.drop(at + 1)
        }

        /** A saved list, unknown names dropped (a widget removed in an update), no repeats. */
        fun parse(stored: String): List<WidgetKind> =
            stored.split(',').mapNotNull { name -> entries.firstOrNull { it.name == name } }.distinct()

        fun stored(list: List<WidgetKind>): String = list.joinToString(",") { it.name }
    }
}

/** How a widget sits on Home: a solid card, frosted glass, or straight on the wallpaper with no box at all. */
internal enum class WidgetStyle {
    CARD, GLASS, BARE;

    companion object {
        /** Before the user picks: the clock bare like a desk clock, the stats on glass, the rest as cards. */
        fun default(kind: WidgetKind): WidgetStyle = when (kind) {
            WidgetKind.CLOCK -> BARE
            WidgetKind.STATS -> GLASS
            else -> CARD
        }

        fun stored(styles: Map<WidgetKind, WidgetStyle>): String = styles.entries.joinToString(",") { (k, v) -> "${k.name}:${v.name}" }

        fun parse(stored: String?): Map<WidgetKind, WidgetStyle> = stored.orEmpty().split(',').mapNotNull { entry ->
            val kind = WidgetKind.entries.firstOrNull { it.name == entry.substringBefore(':') } ?: return@mapNotNull null
            val style = entries.firstOrNull { it.name == entry.substringAfter(':', "") } ?: return@mapNotNull null
            kind to style
        }.toMap()
    }
}

/** One labelled bar on a widget (the stats' memory, heat, storage): [fraction] 0 to 1, [warn] drawn red. */
internal data class Meter(val label: String, val fraction: Float, val warn: Boolean = false)

/**
 * What one widget shows: a small label, one large line, up to three short lines under it,
 * bars for the stats, and whether its media is playing (the level bars move).
 */
internal data class WidgetContent(
    val eyebrow: String,
    val headline: String,
    val lines: List<String> = emptyList(),
    val live: Boolean = false,
    val meters: List<Meter> = emptyList(),
    val playing: Boolean = false,
    /** Next to a gauge (Shapes) the stats say less: the gauge carries the percentage. */
    val gaugeHeadline: String? = null,
    val gaugeLine: String? = null,
    /** A few characters for a small cell (Hive): the score, "71–68", or when it starts. */
    val short: String? = null,
    /** The moment a drawn [ClockFace] shows; 0 for everything else. */
    val at: Long = 0L,
    /** What the Weather widget draws; null while there is none to show. */
    val forecast: Forecast? = null,
    /** What App shortcuts draws; empty for everything else. */
    val apps: List<LaunchableApp> = emptyList(),
    /** The one of [apps] the arrows were last on. */
    val app: String? = null,
)

/** Thin bars, label over bar, for the stats widget. Draws only; no layout of its own. */
@SuppressLint("ViewConstructor")
internal class MeterView(context: Context) : android.view.View(context) {
    var meters: List<Meter> = emptyList()
        set(value) { if (field != value) { field = value; requestLayout(); invalidate() } }
    var textColor = 0
    /** The widget's own colour; 0 follows the accent. */
    var tint = 0
        set(value) { if (field != value) { field = value; invalidate() } }
    var scale = 1f
        set(value) { field = value; requestLayout(); invalidate() }
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val label = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = Voice.mono; letterSpacing = 0.12f }
    private val rect = android.graphics.RectF()
    private fun rowH() = context.dp(19) * scale
    // The bars' accent gradient spans the full width; each bar shows the part it fills. Made once per width and accent.
    private var fillShader: android.graphics.Shader? = null
    private var fillKey = 0L

    private fun fill(): android.graphics.Shader {
        val key = width.toLong() * 100_000 + Accent.generation
        fillShader?.takeIf { fillKey == key }?.let { return it }
        fillKey = key
        return android.graphics.LinearGradient(0f, 0f, width.coerceAtLeast(1).toFloat(), 0f, Accent.primary, Accent.secondary, android.graphics.Shader.TileMode.CLAMP)
            .also { fillShader = it }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (rowH() * meters.size).toInt())
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        val bar = context.dp(4) * scale
        label.textSize = context.dp(9) * scale
        label.color = textColor
        meters.forEachIndexed { i, m ->
            val top = i * rowH()
            canvas.drawText(m.label.uppercase(Locale.getDefault()), 0f, top + label.textSize, label)
            val y = top + label.textSize + context.dp(4) * scale
            rect.set(0f, y, width.toFloat(), y + bar)
            paint.shader = null
            paint.color = Accent.withAlpha(textColor, 0x33)
            canvas.drawRoundRect(rect, bar / 2, bar / 2, paint)
            rect.right = width * m.fraction.coerceIn(0.02f, 1f)
            paint.shader = if (m.warn || tint != 0) null else fill()
            paint.color = if (m.warn) 0xFFFF5A5F.toInt() else if (tint != 0) tint else Accent.primary
            canvas.drawRoundRect(rect, bar / 2, bar / 2, paint)
        }
    }
}

/** Four level bars that rise and fall while the widget's media plays, and rest low when it is paused. */
@SuppressLint("ViewConstructor")
internal class LevelBars(context: Context) : android.view.View(context) {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Accent.primary }
    private val rect = android.graphics.RectF()
    private var anim: android.animation.ValueAnimator? = null
    private var t = 0f
    /** Bar heights (0 to 1) while paused; the default rests them low. */
    var rest: FloatArray = floatArrayOf(0.25f, 0.25f, 0.25f, 0.25f)
    /** The widget's own colour; 0 follows the accent. */
    var tint = 0
        set(value) { if (field != value) { field = value; invalidate() } }
    var playing = false
        set(value) {
            if (field == value) return
            field = value
            restart()
        }

    private fun restart() {
        anim?.cancel(); anim = null
        if (playing && isAttachedToWindow && Motion.full && Performance.richEffects) {
            anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1600
                repeatCount = android.animation.ValueAnimator.INFINITE
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener { t = it.animatedValue as Float; invalidate() }
                start()
            }
        }
        invalidate()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); restart() }
    override fun onDetachedFromWindow() { anim?.cancel(); anim = null; super.onDetachedFromWindow() }
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) { anim?.cancel(); anim = null } else if (anim == null) restart()
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        val n = 4
        val gap = width * 0.12f
        val w = (width - gap * (n - 1)) / n
        paint.color = if (tint != 0) tint else Accent.primary
        for (i in 0 until n) {
            // Each bar on its own phase: a still frame when paused, a gentle bounce when playing.
            val level = if (!playing) rest[i % rest.size] else if (anim == null) 0.6f
                else 0.3f + 0.7f * kotlin.math.abs(kotlin.math.sin((t * 2 + i * 0.37f) * Math.PI.toFloat() * (1 + i % 2)))
            val h = height * level
            rect.set(i * (w + gap), height - h, i * (w + gap) + w, height.toFloat())
            canvas.drawRoundRect(rect, w / 2, w / 2, paint)
        }
    }
}

/**
 * How the hub (widgets above the rows) draws them. Shapes, the default: each widget in a shape
 * of its own (the clock bare, Now playing and Radio with an art tile, This TV around a hexagon
 * gauge, Up next on its poster), one accent hairline under them. Strip: one shared panel with an
 * accent top edge and dividers. Masthead: no boxes, each widget a column after a thin rule.
 * Free widgets keep their own [WidgetStyle].
 */
internal enum class HubLook { SHAPES, STRIP, MASTHEAD }

/** A hexagon (Core's mark) whose outline fills with [fraction], the value in the middle. */
@SuppressLint("ViewConstructor")
internal class HexGauge(context: Context) : android.view.View(context) {
    var fraction = 0f
        set(value) { if (field != value) { field = value; invalidate() } }
    var warn = false
        set(value) { if (field != value) { field = value; invalidate() } }
    /** The widget's own colour; 0 follows the accent. */
    var tint = 0
        set(value) { if (field != value) { field = value; invalidate() } }
    var textColor = 0
        set(value) { if (field != value) { field = value; invalidate() } }
    private val stroke = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND
    }
    private val label = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textAlign = android.graphics.Paint.Align.CENTER }
    private val path = android.graphics.Path()
    private val part = android.graphics.Path()
    private val measure = android.graphics.PathMeasure()

    override fun onDraw(canvas: android.graphics.Canvas) {
        val w = stroke.apply { strokeWidth = minOf(width, height) * 0.09f }.strokeWidth
        val r = minOf(width, height) / 2f - w
        val cx = width / 2f
        val cy = height / 2f
        path.reset()
        for (i in 0..6) {
            val a = Math.toRadians(-90.0 + 60.0 * (i % 6))
            val x = cx + r * kotlin.math.cos(a).toFloat()
            val y = cy + r * kotlin.math.sin(a).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        stroke.color = Accent.withAlpha(textColor, 0x33)
        canvas.drawPath(path, stroke)
        measure.setPath(path, false)
        part.reset()
        measure.getSegment(0f, measure.length * fraction.coerceIn(0f, 1f), part, true)
        stroke.color = if (warn) 0xFFFF5A5F.toInt() else if (tint != 0) tint else Accent.primary
        canvas.drawPath(part, stroke)
        label.color = textColor
        label.textSize = r * 0.52f
        label.typeface = Type.outfit(context, 600)
        canvas.drawText("${(fraction * 100).toInt()}%", cx, cy - (label.descent() + label.ascent()) / 2, label)
    }
}

/**
 * What the hub draws behind and between its widgets, from where they sit ([cells], in pixels):
 * the strip's shared panel and dividers, the masthead's rules, or the hairline under Shapes.
 * Draws only; not focusable.
 */
@SuppressLint("ViewConstructor")
internal class HubBackdrop(context: Context) : android.view.View(context) {
    private var look: HubLook? = null
    private var cells: List<android.graphics.RectF> = emptyList()
    private var bare: List<Boolean> = emptyList()
    private var key = ""
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val rect = android.graphics.RectF()
    private val hex = android.graphics.Path()

    init {
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** [bareCells]: cells drawn with no rule before them in the masthead (the clock leads it). */
    fun show(next: HubLook?, nextCells: List<android.graphics.RectF>, bareCells: List<Boolean>) {
        val k = "$next|$nextCells|$bareCells|${Accent.generation}|${Palette.generation}|${Look.current.radiusDp}"
        if (k == key) return
        key = k; look = next; cells = nextCells; bare = bareCells
        invalidate()
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        if (cells.isEmpty()) return
        val dp = context.resources.displayMetrics.density
        val line = Accent.withAlpha(Palette.text(context), 0x2E)
        paint.shader = null
        when (look ?: return) {
            HubLook.STRIP -> cells.groupBy { it.top }.values.forEach { row ->
                val r = context.dp(Look.current.radiusDp).toFloat()
                rect.set(row.minOf { it.left }, row.minOf { it.top }, row.maxOf { it.right }, row.maxOf { it.bottom })
                paint.style = android.graphics.Paint.Style.FILL
                paint.color = Palette.glass(0xD9)
                canvas.drawRoundRect(rect, r, r, paint)
                paint.style = android.graphics.Paint.Style.STROKE
                paint.strokeWidth = dp
                paint.color = line
                canvas.drawRoundRect(rect, r, r, paint)
                // The accent edge along the top, clear of the corners.
                paint.strokeWidth = 2.5f * dp
                paint.color = Accent.primary
                canvas.drawLine(rect.left + r, rect.top + paint.strokeWidth / 2, rect.right - r, rect.top + paint.strokeWidth / 2, paint)
                paint.strokeWidth = dp
                paint.color = line
                row.sortedBy { it.left }.zipWithNext { a, b ->
                    val x = (a.right + b.left) / 2
                    canvas.drawLine(x, rect.top + 18 * dp, x, rect.bottom - 18 * dp, paint)
                }
            }
            HubLook.MASTHEAD -> {
                paint.style = android.graphics.Paint.Style.STROKE
                var first = true
                cells.forEachIndexed { i, c ->
                    if (bare.getOrElse(i) { false }) return@forEachIndexed
                    paint.strokeWidth = (if (first) 2.5f else 1.5f) * dp
                    paint.color = if (first) Accent.primary else line
                    canvas.drawLine(c.left, c.top + 16 * dp, c.left, c.bottom - 16 * dp, paint)
                    first = false
                }
            }
            HubLook.SHAPES -> {
                // One hairline under the hub, ending in two small hexagons: the widgets read as one set.
                val y = cells.maxOf { it.bottom } + 12 * dp
                val left = cells.minOf { it.left }
                val right = cells.maxOf { it.right }
                paint.style = android.graphics.Paint.Style.STROKE
                paint.strokeWidth = dp
                paint.color = Accent.withAlpha(Accent.primary, 0x8C)
                canvas.drawLine(left, y, right, y, paint)
                paint.style = android.graphics.Paint.Style.FILL
                paint.color = Accent.primary
                listOf(left, right).forEach { x ->
                    hex.reset()
                    for (i in 0..5) {
                        val a = Math.toRadians(-90.0 + 60.0 * i)
                        val px = x + 4 * dp * kotlin.math.cos(a).toFloat()
                        val py = y + 4 * dp * kotlin.math.sin(a).toFloat()
                        if (i == 0) hex.moveTo(px, py) else hex.lineTo(px, py)
                    }
                    hex.close()
                    canvas.drawPath(hex, paint)
                }
            }
        }
    }
}

/**
 * A widget's words. Too tall for the widget they are all drawn a little smaller, so the first and
 * last are never cut; under [SMALLEST] the last of the [spare] lines is left out instead.
 */
@SuppressLint("ViewConstructor")
internal class FitColumn(context: Context, private val spare: List<TextView>) : android.view.ViewGroup(context) {
    val inner = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
    /** How much smaller the words are drawn: 1 when they fit as they are. */
    var fit = 1f
        private set

    init { addView(inner) }

    /**
     * The smallest and largest each text may be, in pixels. The size is worked out here from the
     * width alone: Android's own auto-sizing also looks at the last height, so measured more than
     * once it only ever shrinks.
     */
    private val sizes = LinkedHashMap<TextView, Pair<Float, Float>>()

    fun size(view: TextView, minSp: Float, maxSp: Float) {
        val px = { sp: Float -> android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics) }
        val next = px(minSp) to px(maxOf(minSp, maxSp))
        if (sizes.put(view, next) != next) requestLayout()
    }

    /**
     * After new words: a text as tall as before is not laid out again by Android, so it would keep the
     * size worked out for the old words and a longer one would lose its end. Only when its size changes.
     */
    fun refit() {
        val width = inner.width
        if (width > 0 && sizes.keys.any { it.visibility == VISIBLE && sizeFor(it, width).let { size -> it.textSize > size || size - it.textSize > 0.4f } }) requestLayout()
    }

    private val ruler = android.text.TextPaint()

    private fun sizeFor(view: TextView, width: Int): Float {
        val (min, max) = sizes.getValue(view)
        ruler.set(view.paint)
        ruler.textSize = max
        val wide = ruler.measureText(view.text, 0, view.text.length)
        if (wide <= width) return max
        val one = oneLine(max, wide, width) { size -> ruler.textSize = size; ruler.measureText(view.text, 0, view.text.length) }
        // Too long for one line at its smallest: over two lines, with a little room for where it breaks.
        return if (one < min && view.maxLines > 1) (max * width * 1.8f / wide).coerceIn(min, max) else maxOf(one, min)
    }

    /** The height the words need at [width]. */
    private fun needs(width: Int): Int {
        for (view in sizes.keys) {
            val size = sizeFor(view, width)
            if (view.textSize > size || size - view.textSize > 0.4f) view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size)
        }
        inner.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        return inner.measuredHeight
    }

    /** Drawn smaller there is more width too: measured again at it, as a line that wrapped may no longer. */
    private fun fitFor(w: Int, h: Int): Float {
        val first = needs(w)
        if (first <= h) return 1f
        val f = h.toFloat() / first
        return minOf(1f, h.toFloat() / needs((w / f).toInt()).coerceAtLeast(1)).coerceAtMost(f)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        fit = 1f
        if (w > 0 && h > 0) {
            fit = fitFor(w, h)
            for (line in spare.asReversed()) {
                if (fit >= SMALLEST) break
                if (line.visibility != VISIBLE || line === spare[0]) continue
                line.visibility = GONE
                fit = fitFor(w, h)
            }
        }
        inner.measure(MeasureSpec.makeMeasureSpec((w / fit).toInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec((h / fit).toInt(), MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        inner.layout(0, 0, inner.measuredWidth, inner.measuredHeight)
        inner.pivotX = 0f
        inner.pivotY = 0f
        inner.scaleX = fit
        inner.scaleY = fit
    }

    companion object {
        const val SMALLEST = 0.8f

        /**
         * The size a line [wide] at [max] fits [width] at. A TV rounds each letter to whole pixels at every
         * size, so the scaled-down line can come out wider than its share and lose its end: measured again.
         */
        fun oneLine(max: Float, wide: Float, width: Int, measure: (Float) -> Float): Float {
            var size = max * width / wide * 0.99f
            for (i in 0 until 6) {
                val now = measure(size)
                if (now <= width) break
                size *= width / now * 0.99f
            }
            return size
        }
    }
}

/**
 * A widget on Home, drawn for what it shows: the clock as large type, Now playing and Radio
 * over their app's art with level bars, Up next over its poster, the stats as bars. Free, each
 * sits as a card, as glass or bare on the wallpaper ([WidgetStyle]); in the hub the [HubLook]
 * decides. Always in the current look's corners and colours. It keeps no timer of its own; the
 * activity hands it new [WidgetContent] once a second while Home is in front, and only what
 * changed is set.
 */
@SuppressLint("ViewConstructor")
internal class WidgetCard(context: Context, val widget: WidgetKind) : FocusCard(context, RowKind.WIDGETS) {
    private val artView = android.widget.ImageView(context).apply {
        scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }
    private val scrim = android.view.View(context).apply { visibility = GONE }
    private val levels = LevelBars(context).apply { visibility = if (widget.media) VISIBLE else GONE }
    private val eyebrow: TextView = context.eyebrow("", Accent.primary, sizeSp = 10f, tracking = 0.18f)
    private val headline: TextView = context.text("", HEAD_MAX[widget.ordinal], context.getColor(R.color.cb_text), weight = 600)
    // The first line may take two lines (an empty widget's note); the others stay one line each.
    private val lines = List(3) { i -> context.text("", 13f, context.getColor(R.color.cb_text2), weight = 400, maxLines = if (i == 0) 2 else 1) }
    private val meterView = MeterView(context).apply { visibility = GONE }
    // Shapes: what leads the widget, left of its text: the app's art as a tile (media), or the hexagon gauge (stats).
    private val lead = android.widget.FrameLayout(context).apply { visibility = GONE; clipToOutline = true }
    private val tileArt = android.widget.ImageView(context).apply {
        scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val tileBars = LevelBars(context).apply { rest = floatArrayOf(0.4f, 0.85f, 0.6f, 1f) }
    private val gauge = HexGauge(context)
    private val faceView = ClockFaceView(context)
    private val weatherView = WeatherView(context).apply { visibility = GONE }
    private val grid = AppGrid(context).apply { visibility = GONE }
    /** The Photos widget's picture, which [photoName] names. */
    private var photo: android.graphics.Bitmap? = null
    var photoName: String? = null
    /** Pictures whose file is gone. */
    val photosGone = HashSet<String>()
    private lateinit var column: FitColumn
    private var shown: WidgetContent? = null
    private lateinit var body: LinearLayout
    private var styleKey: String? = null
    var style: WidgetStyle = WidgetStyle.default(widget)
        private set
    /** The hub's look while the widget is in the hub; null when it is free. */
    var hub: HubLook? = null
        private set
    // What the widget actually draws as, after the hub's look: its box, and whether a strip panel is under it.
    private var box: WidgetStyle = style
    private var onPanel = false
    // Declared before init: applyStyle reads them there.
    private var artShown: android.graphics.Bitmap? = null
    private var textScale = 1f
    private var own = WidgetLook()
    /** The file [picture] was read from, or is being read from. */
    var pictureName = ""
        private set
    private var picture: WidgetPictures.Loaded? = null
    /** How much of [SHADE] lies over [picture]. */
    private var pictureScrim = 0f
    private var liveTint = LIVE
    private val borderPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE }
    private val borderPath = android.graphics.Path()
    /** Small: the headline and one line under it. */
    private var small = false
    /** The label's colour, readable on this widget's ground. */
    private var label = Accent.primary

    init {
        addView(artView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        body = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(20), context.dp(12), context.dp(20), context.dp(12))
        }
        lead.addView(tileArt, android.widget.FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        lead.addView(tileBars, android.widget.FrameLayout.LayoutParams(context.dp(26), context.dp(24), Gravity.CENTER))
        lead.addView(gauge, android.widget.FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        body.addView(lead, LinearLayout.LayoutParams(context.dp(56), context.dp(56)).apply { marginEnd = context.dp(14) })
        column = FitColumn(context, lines)
        val inner = column.inner
        val top = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(levels, LinearLayout.LayoutParams(context.dp(14), context.dp(11)).apply { marginEnd = context.dp(8) })
        top.addView(eyebrow, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        inner.addView(top)
        inner.addView(headline, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(2) })
        lines.forEach { inner.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(1) }) }
        inner.addView(meterView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(6) })
        body.addView(weatherView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        body.addView(grid, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        body.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        applyStyle(style, force = true)
    }

    override val showsEdge: Boolean get() = box != WidgetStyle.BARE

    /** Core Signal's edge light: each widget in its own brand colour. */
    override val edgeAccent: Int get() = if (own.tint != WidgetTint.SAME) own.argb else when (widget) {
        WidgetKind.NOW_PLAYING, WidgetKind.RADIO -> 0xFFA366FF.toInt()
        WidgetKind.UP_NEXT -> 0xFFFFB020.toInt()
        WidgetKind.SCORES -> 0xFFFF5A5F.toInt()
        WidgetKind.CLOCK, WidgetKind.STATS, WidgetKind.WEATHER, WidgetKind.COUNTDOWN, WidgetKind.COUNTDOWN_2, WidgetKind.COUNTDOWN_3, WidgetKind.PHOTOS, WidgetKind.PHOTOS_2, WidgetKind.PHOTOS_3, WidgetKind.APPS, WidgetKind.APPS_2, WidgetKind.APPS_3 -> Accent.primary
    }
    override val castsShadow: Boolean get() = box == WidgetStyle.CARD && super.castsShadow

    override fun drawBorder(canvas: android.graphics.Canvas): Boolean {
        if (own.border == WidgetBorder.SAME) return false
        if (own.border == WidgetBorder.NONE) return true
        borderPaint.color = edgeAccent
        borderPaint.strokeWidth = own.border.dp * resources.displayMetrics.density
        outlinePath(borderPath, borderPaint.strokeWidth / 2f)
        canvas.drawPath(borderPath, borderPaint)
        return true
    }

    /** The widget's own picture is on its way from [name]; what it showed before goes. Empty: none. */
    fun awaitPicture(name: String) {
        if (name == pictureName) return
        pictureName = name
        if (picture != null) { picture = null; applyStyle(style, hub, own, force = true) }
    }

    /** Null when the file is gone: the widget is a plain card. */
    fun showPicture(name: String, loaded: WidgetPictures.Loaded?) {
        if (name != pictureName || loaded == null) return
        picture = loaded
        applyStyle(style, hub, own, force = true)
    }

    /** Its own picture is behind the words. */
    val pictured: Boolean get() = picture != null && box != WidgetStyle.BARE

    /** A card with no picture over its plate: the one kind the wallpaper can show through. */
    val takesThrough: Boolean get() = box == WidgetStyle.CARD && artView.visibility != VISIBLE

    /** Shapes gives media widgets an art tile and the stats a gauge; Up next keeps its full poster. */
    private val shapes get() = hub == HubLook.SHAPES

    /**
     * The widget's box, or none, in the current look: its corners, the colour theme's plate or
     * glass, and text that reads on it. In the hub, [nextHub] overrides [next]. Called on every
     * render; does nothing when nothing changed. [look] is this widget's own part, over all of it.
     */
    fun applyStyle(next: WidgetStyle, nextHub: HubLook? = null, ownLook: WidgetLook = own, force: Boolean = false) {
        val look = Look.current
        val key = listOf(next, nextHub, ownLook, look.radiusDp, look.shape, look.edgeLight, look.serif, Accent.generation, Palette.generation).joinToString()
        if (!force && key == styleKey) return
        styleKey = key
        style = next
        hub = nextHub
        own = ownLook
        // A box picked for this widget above the rows is drawn as picked; free widgets are picked in [next].
        val picked = ownLook.box.takeIf { nextHub != null }
        val chosen = when (nextHub) {
            null -> next
            HubLook.STRIP, HubLook.MASTHEAD -> WidgetStyle.BARE
            HubLook.SHAPES -> if (widget == WidgetKind.CLOCK) WidgetStyle.BARE else WidgetStyle.CARD
        }
        // The Glass and None card shapes carry over to widgets drawn as cards, in the hub too.
        box = when {
            // A picture is its own card: there is nothing of it to see without one.
            widget.base == WidgetKind.PHOTOS -> WidgetStyle.CARD
            picked != null -> picked
            chosen != WidgetStyle.CARD -> chosen
            look.shape == CardShape.GLASS -> WidgetStyle.GLASS
            // A colour or picture picked for this card needs the card.
            look.shape == CardShape.NONE && !ownLook.fill && ownLook.picture.isEmpty() -> WidgetStyle.BARE
            else -> chosen
        }
        onPanel = nextHub == HubLook.STRIP && box == WidgetStyle.BARE
        val corners = ownLook.corners
        radius = context.dp(if (corners == WidgetCorners.SAME) look.radiusDp else corners.radiusDp).toFloat()
        cutCorners(if (corners == WidgetCorners.SAME) null else corners == WidgetCorners.CUT)
        val tint = Accent.primary
        val fill = if (!ownLook.fill || box == WidgetStyle.BARE) 0 else if (ownLook.tint != WidgetTint.SAME) ownLook.argb else tint
        background = when (box) {
            // Core Signal: a Panel Ink plate falling to Night; the colour arrives as the edge light.
            WidgetStyle.CARD -> GradientDrawable(if (look.edgeLight) GradientDrawable.Orientation.TOP_BOTTOM else GradientDrawable.Orientation.TL_BR, plate(tint, look.edgeLight, ownLook.through, fill))
                .apply { cornerRadius = radius; alpha = 255 * (100 - ownLook.through) / 100 }
            WidgetStyle.GLASS -> GradientDrawable().apply { cornerRadius = radius; setColor(if (fill != 0) Accent.withAlpha(plate(tint, false, 0, fill)[1], 255 * (100 - GLASS_THROUGH) / 100) else Palette.glass(0x8C)) }
            // Nothing behind it: the wallpaper (or the strip's panel) is the widget's ground; a faint fill shows only while it has focus.
            WidgetStyle.BARE -> android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply { cornerRadius = radius; setColor(0x4D11161B) })
                addState(intArrayOf(), GradientDrawable().apply { cornerRadius = radius; setColor(android.graphics.Color.TRANSPARENT) })
            }
        }
        val onWallpaper = box == WidgetStyle.BARE && !onPanel
        val shot = picture?.takeIf { box != WidgetStyle.BARE }
        // Over a picture the words are light whatever the cards are: the picture is darkened under them.
        val main = if (onWallpaper || shot != null) Palette.text(context) else Palette.onSurface(context)
        // With the wallpaper showing through, the smaller lines take the main colour: the softer one no longer reads over a white one.
        val through = box == WidgetStyle.CARD && ownLook.through > 0 && shot == null
        val tinted = ownLook.tint != WidgetTint.SAME
        val light = Palette.surface == SurfaceTone.LIGHT && !onWallpaper && !onPanel && shot == null
        val shade = shot?.let { pictureShade(it.brightest, main) } ?: 0f
        // A colour of its own is moved until it reads on what is under it, on dark and light cards alike.
        val ground = if (shot != null) Palette.mix(shot.brightest, SHADE, shade) else if (fill != 0) filledGround(fill, if (box == WidgetStyle.GLASS) GLASS_THROUGH else ownLook.through, box == WidgetStyle.GLASS) else if (through || light && box == WidgetStyle.CARD) worstGround(tint, ownLook.through) else if (light) 0xFFDCE3EA.toInt() else 0xFF11161B.toInt()
        val quiet = if (onWallpaper) Palette.text2(context) else Palette.onSurface2(context)
        val soft = if (through || shot != null || (fill != 0 || light) && Palette.contrast(quiet, ground) < 4.5) main else quiet
        val ownTint = if (tinted) legibleOn(ownLook.argb, ground) else 0
        liveTint = if (light || shot != null || fill != 0) legibleOn(LIVE, ground) else LIVE
        label = if (tinted) ownTint else if (light || through || shot != null || fill != 0) legibleOn(Accent.primary, ground) else Accent.primary
        meterView.tint = ownTint
        gauge.tint = ownTint
        levels.tint = ownTint
        tileBars.tint = ownTint
        // The time left is the widget: in its colour, as the drawn clock faces have theirs.
        headline.setTextColor(if (widget.base == WidgetKind.COUNTDOWN) label else main)
        grid.ringColour = label
        lines.forEach { it.setTextColor(soft) }
        meterView.textColor = soft
        gauge.textColor = main
        val shadowed = onWallpaper || shot != null || through && !light
        // Text straight on the wallpaper sits on any wallpaper: a soft shadow keeps it readable on a bright one.
        (listOf(headline, eyebrow) + lines).forEach { if (shadowed) it.setShadowLayer(context.dp(6).toFloat(), 0f, context.dp(1).toFloat(), 0xCC000000.toInt()) else it.setShadowLayer(0f, 0f, 0f, 0) }
        // The clock's time in the look's headline face (Core's serif), like the headline over the rows.
        headline.typeface = if (widget == WidgetKind.CLOCK && look.serif) Voice.display else Type.outfit(context, if (widget == WidgetKind.CLOCK) 300 else 600)
        headline.letterSpacing = if (widget == WidgetKind.CLOCK) -0.03f else 0f
        lead.background = GradientDrawable().apply { cornerRadius = context.dp(maxOf(6, look.radiusDp - 6)).toFloat(); setColor(CardArtFactory.mix(tint, 0xFF0A0D10.toInt(), 0.62f)) }
        faceView.colours(main, label, shadowed, if (look.serif) Voice.display else Type.outfit(context, 700), ownLook.text / 100f)
        weatherView.colours(main, soft, label, shadowed)
        weatherView.size = if (nextHub != null) ownLook.size.inHub else ownLook.size
        small = ownLook.size == WidgetSize.SMALL
        placeFace(ownLook.face)
        pictureScrim = shade
        showArt(artShown)
        fill()
        textScale(textScale, force = true)
        invalidate()
    }

    /** What leads the text in Shapes, and the meters the gauge replaces. */
    private fun refreshLead() {
        val tile = shapes && widget.media
        val gaugeOn = shapes && widget == WidgetKind.STATS
        // Small: the gauge says it all, and a tile leaves the title no room.
        lead.visibility = if ((tile || gaugeOn) && !small) VISIBLE else GONE
        lead.background = if (tile) lead.background else null
        tileArt.visibility = if (tile && artShown != null) VISIBLE else GONE
        tileBars.visibility = if (tile && artShown == null) VISIBLE else GONE
        gauge.visibility = if (gaugeOn) VISIBLE else GONE
        levels.visibility = if (widget.media && !tile) VISIBLE else GONE
        val meters = shown?.meters.orEmpty()
        meterView.visibility = if (meters.isEmpty() || gaugeOn || small) GONE else VISIBLE
        meters.firstOrNull()?.let { gauge.fraction = it.fraction; gauge.warn = it.warn }
    }

    /**
     * The art behind Now playing, Radio and Up next: the app's banner or the show's poster,
     * under a scrim so the text reads. Bare widgets draw none, or the art would be a box again;
     * in Shapes, Now playing and Radio show theirs as a tile instead.
     */
    fun showArt(bitmap: android.graphics.Bitmap?) {
        artShown = bitmap
        if (widget.base == WidgetKind.PHOTOS) {
            artView.setImageBitmap(photo)
            artView.alpha = 1f
            artView.visibility = if (photo != null) VISIBLE else GONE
            scrim.visibility = GONE
            body.visibility = if (photo != null) GONE else VISIBLE
            refreshLead()
            return
        }
        val tile = shapes && widget.media
        val on = bitmap != null && box != WidgetStyle.BARE && !tile
        if (tile) {
            if ((tileArt.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap !== bitmap) tileArt.setImageBitmap(bitmap)
        } else tileArt.setImageDrawable(null)
        val shot = picture?.bitmap.takeIf { pictured }
        fun put(b: android.graphics.Bitmap?) { if (artView.drawable == null || (artView.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap !== b) artView.setImageBitmap(b) }
        if (shot != null) {
            // The widget's own picture stands in for the show's or the app's.
            put(shot)
            artView.alpha = 1f
            scrim.background = android.graphics.drawable.ColorDrawable(Accent.withAlpha(SHADE, (pictureScrim * 255).toInt()))
        } else if (on) {
            put(bitmap)
            val poster = shapes && widget == WidgetKind.UP_NEXT
            artView.alpha = if (poster) 0.95f else if (box == WidgetStyle.GLASS) 0.45f else 0.7f
            val ground = if (Palette.surface == SurfaceTone.LIGHT) 0xFFEEF3F7.toInt() else 0xFF0A0D10.toInt()
            // Up next fills its card with text from the top down, over posters that may be white: dark all over.
            scrim.background = if (widget == WidgetKind.UP_NEXT) GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, posterScrim(ground, bitmap != null && WidgetPictures.pale(bitmap)))
            else GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Accent.withAlpha(ground, 0xF0), Accent.withAlpha(ground, 0xB0), Accent.withAlpha(ground, 0x40)))
        } else artView.setImageDrawable(null)
        artView.visibility = if (on || shot != null) VISIBLE else GONE
        scrim.visibility = artView.visibility
        refreshLead()
    }

    /** Photos: the next picture, faded in over the one before; null for none. */
    fun showPhoto(bitmap: android.graphics.Bitmap?) {
        val first = photo == null
        photo = bitmap
        showArt(null)
        artView.animate().cancel()
        if (bitmap != null && !first && Motion.full && isShown) {
            artView.alpha = 0f
            artView.animate().alpha(1f).setDuration(Motion.ms(600L)).start()
        }
    }

    /** App shortcuts: the one the arrows are on. */
    val app: LaunchableApp? get() = if (widget.base == WidgetKind.APPS) grid.apps.getOrNull(grid.at) else null

    /** An arrow key inside the widget; false when it has nowhere to go there. */
    fun step(direction: Int): Boolean = (app != null && grid.step(direction)).also { if (it) describe() }

    fun enter(direction: Int) { if (app != null) { grid.enter(direction); describe() } }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        grid.lit = gainFocus
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
    }

    /** A resized widget's text grows and shrinks with it ([f] = its size against the base). */
    fun textScale(size: Float, force: Boolean = false) {
        if (size == textScale && !force) return
        textScale = size
        val f = size * own.text / 100f
        val sp = android.util.TypedValue.COMPLEX_UNIT_SP
        eyebrow.setTextSize(sp, 10f * f)
        val max = HEAD_MAX[widget.ordinal] * (if (shapes && widget == WidgetKind.CLOCK) 1.35f else 1f)
        // Beside the gauge the stats' headline is one short word: a set size, so it sits snug on the lines under it.
        if (shapes && widget == WidgetKind.STATS) column.size(headline, 20f * f, 20f * f)
        else column.size(headline, (15 * f).coerceAtLeast(9f), (max * f).coerceAtLeast(12f))
        // Padding shrinks with the widget, so a small free widget keeps room for its lines.
        // The app tiles are pictures: they may come nearer the edge than words.
        val tiles = widget.base == WidgetKind.APPS
        val padX = (context.dp(if (tiles) 10 else if (small) 12 else 20) * f.coerceAtMost(1f)).toInt()
        val padY = (context.dp(if (tiles) 8 else 12) * f.coerceAtMost(1f)).toInt()
        if (body.paddingLeft != padX || body.paddingTop != padY) body.setPadding(padX, padY, padX, padY)
        // A line too long for the widget shrinks, down to 10 sp at full size, before it is cut short.
        lines.forEach { column.size(it, (10 * f).coerceAtLeast(8f), (13 * f).coerceAtLeast(9f)) }
        meterView.scale = f
        weatherView.scale = f
        (levels.layoutParams as? LinearLayout.LayoutParams)?.let { it.width = (context.dp(14) * f).toInt(); it.height = (context.dp(11) * f).toInt(); levels.layoutParams = it }
        val side = (context.dp(if (widget == WidgetKind.STATS) 64 else 56) * f).toInt()
        (lead.layoutParams as? LinearLayout.LayoutParams)?.let { if (it.width != side) { it.width = side; it.height = side; lead.layoutParams = it } }
    }

    /** Its face moves every second: the once-a-second tick is kept only for that. */
    val seconds: Boolean get() = widget == WidgetKind.CLOCK && own.face.seconds(Performance.light)

    /** Puts a drawn clock face where it goes: alone, over the date and weather, or beside them. */
    private fun placeFace(next: ClockFace) {
        val face = if (widget == WidgetKind.CLOCK) next else ClockFace.STANDARD
        if (faceView.face != face) {
            (faceView.parent as? android.view.ViewGroup)?.removeView(faceView)
            faceView.face = face
            when {
                face == ClockFace.STANDARD -> Unit
                face.alone -> body.addView(faceView, 0, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
                face.beside -> body.addView(faceView, 0, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT))
                else -> column.inner.addView(faceView, 1, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            }
        }
        val drawn = face != ClockFace.STANDARD
        eyebrow.visibility = if (drawn) GONE else VISIBLE
        headline.visibility = if (drawn) GONE else VISIBLE
    }

    fun show(content: WidgetContent) {
        if (content == shown) return
        // Only the second moved on: the texts are the same, and setting them again would lay the widget out.
        shown?.let { if (it.copy(at = content.at) == content) { shown = content; faceView.at = content.at; return } }
        shown = content
        fill()
    }

    /** Puts [shown] on the widget, as the current look lays it out. */
    private var cramped = false

    /** Under half the widget's inside is left for the words beside a face: this says when that is too little to read. */
    private fun tooNarrow() = width > 0 && (width - body.paddingLeft - body.paddingRight) * (1 - FACE_SHARE) - context.dp(16) < context.dp(52)

    private fun fill() {
        val content = shown ?: return refreshLead()
        val gauged = shapes && content.gaugeHeadline != null
        eyebrow.text = content.eyebrow.uppercase(Locale.getDefault())
        eyebrow.setTextColor(if (content.live) liveTint else label)
        headline.text = if (gauged) content.gaugeHeadline else content.headline
        val shownLines = (if (gauged) listOfNotNull(content.gaugeLine) + content.lines else content.lines).let { if (small) it.take(1) else it }
        lines.forEachIndexed { i, v ->
            val line = shownLines.getOrNull(i)
            v.text = line.orEmpty()
            v.visibility = if (line == null) GONE else VISIBLE
        }
        faceView.at = content.at
        val face = faceView.face
        weatherView.forecast = content.forecast
        weatherView.visibility = if (content.forecast != null) VISIBLE else GONE
        // Small, or many widgets on one line: no width for words beside a face.
        cramped = tooNarrow()
        grid.apps = content.apps
        content.app?.let(grid::choose)
        grid.visibility = if (content.apps.isNotEmpty()) VISIBLE else GONE
        column.visibility = if (content.apps.isNotEmpty() || content.forecast != null || face.alone || face.beside && (small || cramped || shownLines.isEmpty())) GONE else VISIBLE
        faceView.share = if (column.visibility == VISIBLE) FACE_SHARE else 1f
        // With nothing beside it a face stands in the middle.
        body.gravity = if (column.visibility == GONE) Gravity.CENTER else Gravity.CENTER_VERTICAL
        (faceView.layoutParams as? LinearLayout.LayoutParams)?.let { it.marginEnd = if (face.beside && column.visibility == VISIBLE) context.dp(16) else 0; faceView.layoutParams = it }
        meterView.meters = content.meters
        levels.playing = content.playing
        tileBars.playing = content.playing
        refreshLead()
        column.refit()
        describe()
    }

    private fun describe() {
        val content = shown ?: return
        contentDescription = app?.let { "${content.eyebrow}. ${it.label}" } ?: listOf(content.eyebrow, content.headline).plus(content.lines).plus(content.meters.map { "${it.label} ${(it.fraction * 100).toInt()}%" }).joinToString(". ")
    }

    /** Short cards (Compact rows): the third line steps aside before the headline is squeezed. */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (h == 0) return
        val room = h >= context.dp(150)
        if (faceView.face.beside && cramped != tooNarrow()) post { fill() }
        post { lines[2].maxLines = if (room) 1 else 0; if (!room) lines[2].visibility = GONE }
    }

    internal companion object {
        private const val FACE_SHARE = 0.52f
        private const val LIVE = 0xFFFF5A5F.toInt()
        /** Percent of the wallpaper coming through glass in a widget's own colour: less than plain glass, so any colour still reads. */
        const val GLASS_THROUGH = 14
        /** What a picture is darkened with. */
        const val SHADE = 0xFF0A0D10.toInt()

        /** How much of [SHADE] goes over a picture whose brightest part is [brightest]: never less than a third, and as much as [text] needs to read there. */
        fun pictureShade(brightest: Int, text: Int): Float {
            val need = if (Palette.highContrast) 7.0 else 4.5
            var a = 0.34f
            while (a < 0.94f && Palette.contrast(text, Palette.mix(brightest, SHADE, a)) < need) a += 0.04f
            return a
        }

        /** A card's two ends. With the wallpaper coming [through], a dark card is made darker first, so its text still reads over a white one. */
        private fun plate(tint: Int, edgeLight: Boolean, through: Int, fill: Int = 0): IntArray {
            val base = if (Palette.surface == SurfaceTone.LIGHT) 0xFFF1F4F7.toInt() else 0xFF0B0E13.toInt()
            val ends = if (fill != 0) intArrayOf(Palette.mix(fill, base, 0.72f), Palette.mix(fill, base, 0.82f)) else if (edgeLight) intArrayOf(Palette.plateTop(0xFF151923.toInt()), Palette.plateBottom(0xFF0D1117.toInt()))
                else intArrayOf(Palette.plateTop(CardArtFactory.mix(tint, 0xFF11161B.toInt(), 0.7f)), Palette.plateBottom(tint))
            if (through == 0 || Palette.surface == SurfaceTone.LIGHT) return ends
            return IntArray(ends.size) { Palette.mix(ends[it], 0xFF050608.toInt(), 0.85f) }
        }

        /** What a card's plate looks like at its hardest to read on: [through] percent of a white wallpaper (black under a light card) coming through. */
        fun worstGround(tint: Int, through: Int): Int = worst(plate(tint, false, through) + plate(tint, true, through), through)

        /** The same for a card in its widget's colour, or for [glass] in it. */
        fun filledGround(fill: Int, through: Int, glass: Boolean): Int =
            if (glass) worst(intArrayOf(plate(fill, false, 0, fill)[1]), through) else worst(plate(fill, false, through, fill), through)

        private fun worst(plate: IntArray, through: Int): Int {
            val dark = Palette.surface != SurfaceTone.LIGHT
            val behind = if (dark) android.graphics.Color.WHITE else android.graphics.Color.BLACK
            val ends = plate.map { Palette.mix(it, behind, through / 100f) }
            return if (dark) ends.maxBy(Palette::luminance) else ends.minBy(Palette::luminance)
        }

        /**
         * Over Up next's poster, top to bottom: enough that every line reads on the brightest picture.
         * A [pale] one, such as a game's badges on white, would still be a grey haze behind dark cards' words, so it gets more.
         */
        fun posterScrim(ground: Int, pale: Boolean = false): IntArray =
            (if (pale && Palette.surface != SurfaceTone.LIGHT) intArrayOf(0xF0, 0xF0, 0xF4) else intArrayOf(0xD8, 0xD8, 0xE8)).map { Accent.withAlpha(ground, it) }.toIntArray()

        /** The headline's largest size per widget: the clock's time is the big one. */
        private val HEAD_MAX = WidgetKind.entries.map { when (it.base) { WidgetKind.CLOCK -> 46f; WidgetKind.COUNTDOWN -> 38f; else -> 26f } }
    }
}

/** Widgets that follow a media session: they get level bars and their app's art. */
internal val WidgetKind.media: Boolean get() = this == WidgetKind.NOW_PLAYING || this == WidgetKind.RADIO

/** The content of each widget, from what Core already reads: clock, Open-Meteo, Now playing, the stats card, home feeds. */
internal object Widgets {
    /** A widget's name in Customise and for TalkBack: "Countdown", then "Countdown 2". */
    fun name(context: Context, kind: WidgetKind): String = label(context, kind).let { if (kind.number == 1) it else context.getString(R.string.widget_numbered, it, kind.number) }

    /** What the card itself says over its contents: every countdown is a Countdown. */
    fun label(context: Context, kind: WidgetKind): String = context.getString(when (kind) {
        WidgetKind.CLOCK -> R.string.widget_clock
        WidgetKind.NOW_PLAYING -> R.string.widget_now_playing
        WidgetKind.STATS -> R.string.widget_stats
        WidgetKind.RADIO -> R.string.widget_radio
        WidgetKind.UP_NEXT -> R.string.widget_up_next
        WidgetKind.SCORES -> R.string.widget_scores
        WidgetKind.WEATHER -> R.string.setting_weather
        WidgetKind.COUNTDOWN, WidgetKind.COUNTDOWN_2, WidgetKind.COUNTDOWN_3 -> R.string.widget_countdown
        WidgetKind.PHOTOS, WidgetKind.PHOTOS_2, WidgetKind.PHOTOS_3 -> R.string.widget_photos
        WidgetKind.APPS, WidgetKind.APPS_2, WidgetKind.APPS_3 -> R.string.widget_apps
    })

    /** The Weather widget: drawn from [Forecast]; the words are what a screen reader says, and what it shows until there is a reading. */
    fun weather(context: Context, on: Boolean, now: Weather?, outlook: WeatherStore.Outlook?, place: String?, unit: TempUnit, at: Long, noCity: Boolean = false): WidgetContent {
        val eyebrow = name(context, WidgetKind.WEATHER)
        if (!on) return WidgetContent(eyebrow, context.getString(R.string.value_off), listOf(context.getString(R.string.widget_weather_off)))
        if (now == null) return WidgetContent(eyebrow, "—", listOf(context.getString(if (noCity) R.string.weather_location_no_city else R.string.weather_location_looking)))
        fun deg(c: Double) = Weather(c, 0).degrees(unit)
        val calendar = Calendar.getInstance().apply { timeInMillis = at }
        val today = java.time.LocalDate.of(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH) + 1, calendar.get(Calendar.DAY_OF_MONTH)).toEpochDay()
        val hour = calendar.get(Calendar.HOUR_OF_DAY)
        val codes = outlook?.hours.orEmpty().zip(outlook?.codes.orEmpty()).toMap()
        val forecast = Forecast(
            symbol = now.symbol(), degrees = "${now.degrees(unit)}°", sky = now.label(context),
            hiLo = outlook?.let { context.getString(R.string.widget_hi_lo, deg(it.highC), deg(it.lowC)) }.orEmpty(),
            place = place?.substringBefore(',').orEmpty(),
            hours = outlook?.hours.orEmpty().dropWhile { it.first == hour }.map { Forecast.Slot(hourLabel(context, it.first), Weather(it.second, codes[it] ?: -1).symbol(), "${deg(it.second)}°") },
            days = outlook?.days.orEmpty().filter { it.epochDay > today }.map { d ->
                Forecast.Slot(java.time.LocalDate.ofEpochDay(d.epochDay).dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.getDefault()), Weather(d.highC, d.code).symbol(), "${deg(d.highC)}°", "${deg(d.lowC)}°")
            },
        )
        return WidgetContent(listOf(eyebrow, forecast.place).filter { it.isNotEmpty() }.joinToString(" · "), forecast.degrees,
            listOf(forecast.sky, forecast.hiLo).filter { it.isNotEmpty() } + forecast.days.map { "${it.label} ${it.degrees} ${it.low}" }, forecast = forecast)
    }

    fun clock(context: Context, weather: Weather?, outlook: WeatherStore.Outlook?, unit: TempUnit, now: Long = System.currentTimeMillis(), showDate: Boolean = true): WidgetContent {
        val date = Date(now)
        val time = CoreTime.format(context).format(date)
        val day = DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM"), date).toString()
        val lines = ArrayList<String>()
        if (showDate) lines += day
        if (weather != null) {
            val hiLo = outlook?.let { o -> context.getString(R.string.widget_hi_lo, Weather(o.highC, 0).degrees(unit), Weather(o.lowC, 0).degrees(unit)) }
            // With the high and low beside it, the sky's symbol stands for its name: the words
            // and both figures together ran past a 1080p clock column and were cut at "low …".
            lines += if (hiLo != null) "${weather.symbol()} ${weather.degrees(unit)}°  ·  $hiLo".trim()
                else "${weather.symbol()} ${weather.degrees(unit)}°  ${weather.label(context)}".trim()
            val hours = nextHours(outlook?.hours.orEmpty(), Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY))
            if (hours.isNotEmpty()) lines += hours.joinToString("   ") { (h, c) -> "${hourLabel(context, h)} ${Weather(c, 0).degrees(unit)}°" }
        }
        return WidgetContent(name(context, WidgetKind.CLOCK), time, lines)
    }

    /** The next three hours after [nowHour] from an outlook's (hour of day, °C) list, which starts at the current hour. */
    fun nextHours(hours: List<Pair<Int, Double>>, nowHour: Int): List<Pair<Int, Double>> =
        hours.dropWhile { it.first == nowHour }.take(3)

    fun hourLabel(context: Context, hour: Int): String =
        if (CoreTime.is24(context)) String.format(Locale.ROOT, "%02d:00", hour)
        else DateFormat.format("h a", Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, 0) }).toString()

    fun nowPlaying(context: Context, now: NowPlaying?, allowed: Boolean, appLabel: (String) -> String?): WidgetContent {
        val eyebrow = name(context, WidgetKind.NOW_PLAYING)
        if (!allowed) return WidgetContent(eyebrow, context.getString(R.string.widget_nothing_playing), listOf(context.getString(R.string.widget_needs_media)))
        if (now == null) return WidgetContent(eyebrow, context.getString(R.string.widget_nothing_playing), listOf(context.getString(R.string.widget_play_hint_idle)))
        val app = appLabel(now.packageName)
        return WidgetContent(
            eyebrow + (app?.let { " · $it" } ?: ""),
            now.title,
            listOfNotNull(now.subtitle, (if (now.playing) "▶  " else "❙❙  ") + context.getString(R.string.widget_play_hint)),
            playing = now.playing,
        )
    }

    /**
     * Radio follows one music app (Stadium, Spotify, a radio app): its track while that app is
     * the one playing, else the app's name and how to open it.
     */
    fun radio(context: Context, radioApp: String?, appLabel: String?, now: NowPlaying?, allowed: Boolean): WidgetContent {
        val eyebrow = name(context, WidgetKind.RADIO)
        if (radioApp == null || appLabel == null) return WidgetContent(eyebrow, context.getString(R.string.widget_radio_none), listOf(context.getString(R.string.widget_radio_none_meta)))
        val mine = now?.takeIf { allowed && it.packageName == radioApp }
            ?: return WidgetContent("$eyebrow · $appLabel", appLabel, listOfNotNull(
                if (!allowed) context.getString(R.string.widget_needs_media) else null,
                context.getString(R.string.widget_radio_open, appLabel)))
        return WidgetContent("$eyebrow · $appLabel", mine.title, listOfNotNull(mine.subtitle,
            (if (mine.playing) "▶  " else "❙❙  ") + context.getString(R.string.widget_radio_hint)), live = mine.playing, playing = mine.playing)
    }

    fun stats(context: Context, s: DeviceStats.Snapshot, shows: WidgetShows = WidgetShows()): WidgetContent = WidgetContent(
        name(context, WidgetKind.STATS),
        context.getString(R.string.widget_ram, DeviceStats.ramLine(s), s.ramPercent),
        // The clock and the network each on a line of their own: together they ran past the widget's edge.
        listOfNotNull(
            // First, so it is never the line left out, and said whatever is switched off: it is why the TV is slow.
            if (s.hot) context.getString(R.string.widget_hot) else null,
            s.cpuMhz?.takeIf { shows.has(WidgetPart.CPU) }?.let { String.format(Locale.ROOT, "CPU %.2f GHz", it / 1000f) },
            if (shows.has(WidgetPart.NETWORK) && s.downKbps != null && s.upKbps != null) "↓ ${DeviceStats.rate(s.downKbps)}  ↑ ${DeviceStats.rate(s.upKbps)}" else null,
            s.display?.takeIf { shows.has(WidgetPart.SCREEN) }?.let { DeviceStats.screenLine(it) },
            s.display?.takeIf { it.belowBest && shows.has(WidgetPart.SCREEN) }?.let { context.getString(R.string.widget_screen_below, "${it.bestWidth}×${it.bestHeight}") },
        ),
        meters = listOfNotNull(
            Meter(context.getString(R.string.widget_meter_memory), s.ramPercent / 100f, warn = s.ramPercent >= 90),
            s.tempC?.takeIf { shows.has(WidgetPart.HEAT) }?.let { Meter(String.format(Locale.ROOT, "%s %.0f °C", context.getString(R.string.widget_meter_heat), it), (it / 90f), warn = it >= 75f || s.hot) },
            s.storageUsed?.takeIf { shows.has(WidgetPart.STORAGE) }?.let { used -> Meter(context.getString(R.string.widget_storage, Formatter.formatShortFileSize(context, s.storageFreeBytes ?: 0L)), used) },
        ),
        gaugeHeadline = context.getString(R.string.widget_meter_memory),
        gaugeLine = DeviceStats.ramLine(s),
    )

    /** Storage used (0 to 1) and free, as text; null when the data partition can't be read. */
    /**
     * What the home feeds have coming: live items first, then the soonest to start, at most
     * [max]. Items with no start time and ones that have finished are not "up next".
     */
    fun upcoming(channels: List<AppChannel>, now: Long, max: Int = 3): List<WatchItem> =
        // Scores has its own widget; its live cards would also change Up next on every score.
        channels.flatMap { it.items }.filterNot { Scores.isCardLink(it.intentUri) }
            .filter { it.live || it.startMs > now }
            .distinctBy { it.packageName to it.title }
            .sortedWith(compareBy<WatchItem> { if (it.live) 0 else 1 }.thenBy { it.startMs })
            .let { GameCards.next(it, max) }

    /**
     * Scores: the games in progress one after another, a new one every [Scores.WIDGET_STEP_MS];
     * with none in progress, the next to start; then the latest results.
     */
    fun scores(context: Context, enabled: Boolean, all: List<Scores.Game>, now: Long = System.currentTimeMillis()): WidgetContent {
        val eyebrow = name(context, WidgetKind.SCORES)
        if (!enabled) return WidgetContent(eyebrow, context.getString(R.string.scores_off), listOf(context.getString(R.string.scores_off_meta)))
        val list = Scores.widgetGames(all)
        val i = Scores.widgetIndex(list.size, now)
        val g = list.getOrNull(i) ?: return WidgetContent(eyebrow, context.getString(R.string.scores_none), listOf(context.getString(R.string.scores_none_meta)))
        val state = when (g.state) {
            Scores.State.LIVE -> context.getString(R.string.widget_live)
            Scores.State.FINAL -> context.getString(R.string.scores_final)
            Scores.State.UPCOMING -> null
        }
        val next = list.getOrNull((i + 1) % list.size)?.takeIf { list.size > 1 }
        val short = if (g.state != Scores.State.UPCOMING && g.away?.score != null && g.home?.score != null) "${g.away.score}–${g.home.score}"
            else state ?: if (g.startMs > 0) CoreTime.format(context).format(Date(g.startMs)) else "—"
        return WidgetContent(
            listOfNotNull(eyebrow, g.league, state).joinToString(" · "),
            g.line(),
            listOfNotNull(Scores.subtitle(context, g).takeIf { it.isNotBlank() },
                next?.let { context.getString(R.string.scores_widget_next, it.line(), i + 1, list.size) }),
            live = g.state == Scores.State.LIVE,
            short = short,
        )
    }

    fun upNext(context: Context, items: List<WatchItem>, now: Long = System.currentTimeMillis()): WidgetContent {
        val eyebrow = name(context, WidgetKind.UP_NEXT)
        val first = items.firstOrNull() ?: return WidgetContent(eyebrow, context.getString(R.string.widget_up_next_none), listOf(context.getString(R.string.widget_up_next_none_meta)))
        fun whenOf(item: WatchItem) = if (item.live) context.getString(R.string.widget_live) else AppFeeds.whenText(context, item.startMs, now)
        return WidgetContent(
            "$eyebrow · ${whenOf(first)}",
            first.title,
            items.drop(1).map { "${whenOf(it)}  ${it.title}" },
            live = first.live,
        )
    }
}
