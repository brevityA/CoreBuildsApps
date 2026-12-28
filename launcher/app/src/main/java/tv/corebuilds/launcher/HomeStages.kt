package tv.corebuilds.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How Home is laid out. Rows is every launcher's layout (and Core's up to 0.7); the other three
 * are Core's own: a broadcast switcher, a timeline and a honeycomb.
 */
internal enum class HomeLayout { ROWS, CONTROL_ROOM, NOW_LINE, HIVE }

/** One thing a layout can open: an app, a TV input, or the all-apps page. */
internal class StageSource(
    val key: String,
    val label: String,
    val art: CardArt?,
    val app: LaunchableApp? = null,
    val input: HdmiInput? = null,
    val allApps: Boolean = false,
    /** A one-colour mark drawn in the accent: an input with no picture of its own ([InputMarks]). */
    val glyph: Bitmap? = null,
)

/**
 * What an HDMI input shows on a layout, as its card on Rows does: the picture chosen for it, or a
 * glyph (a console's for a device that names itself over HDMI, the plug otherwise).
 */
internal object InputMarks {
    private const val GLYPH_PX = 192
    private const val PICTURE_PX = 360
    private const val TINT = 0xFF1F5F86.toInt()
    private val glyphs = HashMap<String, Bitmap>()
    private val pictures = HashMap<String, CardArt>()

    /** The label under the mark: the user's own name first, then the device's, then the port's. */
    fun label(input: HdmiInput): String = if (input.named) input.label else TvInputs.cecDevice(input) ?: input.label

    /** [own]: the user's icon for the input, stored as [key]; [oneColour]: it is one of Core's glyphs. */
    fun source(context: Context, input: HdmiInput, own: Drawable?, key: String?, oneColour: Boolean): StageSource {
        val id = "in:" + input.id
        if (own != null && key != null && !oneColour) {
            val art = pictures.getOrPut(key) {
                val bmp = bitmap(own, PICTURE_PX)
                val wide = bmp.width >= bmp.height * 1.5f
                CardArt(bmp.takeIf { wide }, bmp.takeIf { !wide }, TINT, null, ArtSource.CUSTOM)
            }
            return StageSource(id, label(input), art, input = input)
        }
        val res = if (TvInputs.cecDevice(input) != null) R.drawable.qs_game else R.drawable.qs_input
        val glyph = glyphs.getOrPut(if (own != null && key != null) key else "res:$res") {
            bitmap(own ?: requireNotNull(context.getDrawable(res)), GLYPH_PX)
        }
        return StageSource(id, label(input), null, input = input, glyph = glyph)
    }

    /** [glyph] in [colour], for the Program monitor, which draws a mark as it is. */
    fun tinted(glyph: Bitmap, colour: Int): Bitmap = Bitmap.createBitmap(glyph.width, glyph.height, Bitmap.Config.ARGB_8888).also {
        Canvas(it).drawBitmap(glyph, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = android.graphics.PorterDuffColorFilter(colour, android.graphics.PorterDuff.Mode.SRC_IN)
        })
    }

    private fun bitmap(from: Drawable, height: Int): Bitmap {
        val ratio = if (from.intrinsicHeight > 0 && from.intrinsicWidth > 0) from.intrinsicWidth.toFloat() / from.intrinsicHeight else 1f
        val w = (height * ratio.coerceIn(0.25f, 4f)).roundToInt()
        return Bitmap.createBitmap(w, height, Bitmap.Config.ARGB_8888).also {
            val d = from.constantState?.newDrawable()?.mutate() ?: from
            d.setBounds(0, 0, w, height)
            d.draw(Canvas(it))
        }
    }
}

/** A programme: on now, watched before, or coming up. [timeMs] places it on the Now Line. */
internal class StageProgram(
    val eyebrow: String,
    val title: String,
    val meta: String,
    val live: Boolean = false,
    val progress: Float = -1f,
    val timeMs: Long = 0L,
    val packageName: String? = null,
    val item: WatchItem? = null,
    val art: Bitmap? = null,
    /** The app's own art, its logo drawn on the card when there is no programme picture. */
    val mark: CardArt? = null,
)

/** Everything a layout shows, built by the activity from the same data the rows use. */
internal class StageModel(
    val sources: List<StageSource>,
    val now: StageProgram?,
    val past: List<StageProgram>,
    val next: List<StageProgram>,
    val clock: WidgetContent?,
    val stats: WidgetContent?,
    val upNext: WidgetContent?,
    /** The Scores widget, when scores are on and the widget is chosen. */
    val scores: WidgetContent? = null,
    /** The time the layout was built, so a test can hold the clock. */
    val nowMs: Long = System.currentTimeMillis(),
    /** Apps opened from Home in the last day, newest first: what fills a side with nothing on it. */
    val opened: List<StageProgram> = emptyList(),
)

/** What a layout asks of Home. */
internal interface StageHost {
    fun openSource(source: StageSource)
    fun sourceOptions(source: StageSource)
    fun openProgram(program: StageProgram)
    /** The focused source changed: the backdrop and accent follow it, as a focused card's do. */
    fun sourceFocused(source: StageSource)
    /** What a source has on: playing, live, or left half-watched; null for nothing. */
    fun programFor(source: StageSource): StageProgram?
    /** OK on a widget cell that does its own thing (Scores). */
    fun widgetClicked(kind: WidgetKind) {}
    /** Hold OK on a widget cell: its settings (Scores). */
    fun widgetHeld(kind: WidgetKind) {}
    val topInset: Int
    val sideInset: Int
    /** Card size, for the layouts' app tiles: 1 is Standard. */
    val tileScale: Float
}

/** A layout that takes the place of the rows. */
internal abstract class HomeStage(context: Context, protected val host: StageHost) : FrameLayout(context) {
    protected var model: StageModel? = null

    init {
        clipChildren = false
        clipToPadding = false
        descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
    }

    abstract val layout: HomeLayout

    /** For Home's first draw ([FirstDraw]): views of one kind draw with the same GPU programs, so they come in together. */
    fun parts(): List<FirstDraw.Part> = (0 until childCount).map { getChildAt(it) }
        .groupBy { it.javaClass.simpleName }.map { (kind, views) -> FirstDraw.Part("layout $kind", views) }

    open fun bind(m: StageModel) {
        val focusedKey = (findFocus() as? Keyed)?.key
        model = m
        build(m)
        focusedKey?.let { key -> findKeyed(key)?.requestFocus() }
    }

    protected abstract fun build(m: StageModel)

    /**
     * The minute moved on but nothing else did: redraw only the time, without a rebuild, so focus
     * stays where it is. Layouts that show the time override this.
     */
    open fun tick(m: StageModel) { model = m }

    /** Where focus goes when Home comes back to this layout. */
    abstract fun entry(): View?

    /**
     * One arrow from [from]. Returns false when the arrow leaves the layout (Up off its top goes
     * to the top bar, Down off its bottom to the rows below when they are on); an arrow with
     * nowhere to go is kept (true) so focus never jumps away.
     */
    abstract fun move(from: View?, direction: Int): Boolean

    /** [from] in [list], or -1. */
    protected fun <T : View> List<T>.at(from: View?): Int = indexOfFirst { it === from }

    /** The view in [list] whose centre is nearest [from]'s across the screen. */
    protected fun <T : View> nearestX(from: View, list: List<T>): T? {
        val a = IntArray(2); from.getLocationOnScreen(a)
        val cx = a[0] + from.width / 2
        return list.minByOrNull { v -> val b = IntArray(2); v.getLocationOnScreen(b); abs(b[0] + v.width / 2 - cx) }
    }

    /** The views that carry a source or programme name themselves, so focus can be restored to the same one. */
    interface Keyed { val key: String }

    protected fun findKeyed(key: String): View? {
        fun walk(v: View): View? {
            if (v is Keyed && v.key == key && v.isShown) return v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))?.let { return it }
            return null
        }
        return walk(this)
    }

    /** Where [arrange] put each child; measured and laid out from here. */
    private val spots = HashMap<View, Rect>()

    protected fun place(v: View, x: Int, y: Int, w: Int, h: Int) { spots[v] = Rect(x, y, x + max(0, w), y + max(0, h)) }

    /** Puts every child somewhere in a [w] × [h] layout, with [place]. */
    protected abstract fun arrange(w: Int, h: Int)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        spots.clear()
        arrange(w, h)
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            val r = spots[v] ?: NOWHERE
            v.measure(MeasureSpec.makeMeasureSpec(r.width(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(r.height(), MeasureSpec.EXACTLY))
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            val at = spots[v] ?: NOWHERE
            v.layout(at.left, at.top, at.right, at.bottom)
        }
    }

    protected fun dp(v: Float) = context.dp(v).toFloat()
    protected fun dpi(v: Int) = context.dp(v)

    companion object {
        /** A child [arrange] left out: measured and laid out at nothing. */
        private val NOWHERE = Rect()
        const val SLATE = 0xFF141B24.toInt()

        /** Customise › Look › Behind icons, as the layouts' app tiles and cells draw it. */
        var plate = IconPlate.SOLID

        /** A resting tile's fill: slate when Solid, frosted when Glass, none when Transparent or Logo + glow. */
        fun restFill(): Int? = when (plate) {
            IconPlate.SOLID -> SLATE
            IconPlate.GLASS -> Palette.glass(0x8C)
            IconPlate.NONE, IconPlate.LOGO -> null
        }

        /** Customise › Look › Card opacity: how solid a resting tile is; a focused one is always whole. */
        val restAlpha: Float get() = FocusCard.restOpacity
        const val SLATE_LINE = 0xFF22303A.toInt()
        const val TEXT = 0xFFE6EDF3.toInt()
        const val TEXT2 = 0xFF8B949E.toInt()
        const val TEXT3 = 0xFF4A5561.toInt()
        const val AMBER = 0xFFFFB020.toInt()
        const val EMBER = 0xFFC03A20.toInt()
        const val GO = 0xFF2EA043.toInt()

        fun mono(bold: Boolean = false): Typeface = Typeface.create(Voice.mono, if (bold) Typeface.BOLD else Typeface.NORMAL)

        fun create(context: Context, layout: HomeLayout, host: StageHost): HomeStage? = when (layout) {
            HomeLayout.ROWS -> null
            HomeLayout.CONTROL_ROOM -> ControlRoomStage(context, host)
            HomeLayout.NOW_LINE -> NowLineStage(context, host)
            HomeLayout.HIVE -> HiveStage(context, host)
        }
    }
}

// ---------------------------------------------------------------- shared pieces

/**
 * The focus lift on a layout's tile or card. While it moves the view is drawn once into a hardware
 * layer and the layer is scaled, so a weak GPU does not repaint the paths every frame. On Light,
 * or with animations off, it is set at once.
 */
internal fun View.focusLift(to: Float, ms: Long, alphaTo: Float? = null) {
    animate().cancel()
    if (Motion.off || Performance.light) {
        scaleX = to; scaleY = to
        alphaTo?.let { alpha = it }
        return
    }
    animate().scaleX(to).scaleY(to).apply { alphaTo?.let { alpha(it) } }.setDuration(ms).withLayer().start()
}

/** Scratch rectangles for drawing art: Home draws on the main thread only, so one pair serves every view. */
private val artSrc = Rect()
private val artDst = RectF()

/** Draws [bitmap] to fill [dst], cropped from the centre like centerCrop. */
private fun Canvas.drawCover(bitmap: Bitmap, dst: RectF, paint: Paint) {
    if (dst.width() <= 0f || dst.height() <= 0f || bitmap.width <= 0 || bitmap.height <= 0) return
    val scale = max(dst.width() / bitmap.width, dst.height() / bitmap.height)
    val w = dst.width() / scale
    val h = dst.height() / scale
    val l = ((bitmap.width - w) / 2f).roundToInt()
    val t = ((bitmap.height - h) / 2f).roundToInt()
    artSrc.set(l, t, l + w.roundToInt(), t + h.roundToInt())
    drawBitmap(bitmap, artSrc, dst, paint)
}

/** Where [bitmap]'s drawn part goes inside [box], whole, centred (or at the left); false when there is nothing to draw. */
private fun fitInto(bitmap: Bitmap, box: RectF, left: Boolean, balance: Boolean, out: RectF): Boolean {
    if (box.width() <= 0f || box.height() <= 0f || bitmap.width <= 0 || bitmap.height <= 0) return false
    // Icon-pack banners are mostly empty margin around the logo: fit what is drawn, not the margin.
    val src = ArtBounds.of(bitmap).rect
    val fit = min(box.width() / src.width(), box.height() / src.height())
    // Balanced: every logo covers about the same area, so a square icon does not dwarf a wide wordmark beside it.
    val scale = if (!balance) fit else min(fit, ArtBounds.balancedScale(src.width(), src.height(), box.width(), box.height()))
    val w = src.width() * scale
    val h = src.height() * scale
    val x = if (left) box.left else box.centerX() - w / 2
    out.set(x, box.centerY() - h / 2, x + w, box.centerY() + h / 2)
    return true
}

/** Draws [bitmap] inside [box], whole, centred. */
private fun Canvas.drawFit(bitmap: Bitmap, box: RectF, paint: Paint, left: Boolean = false, balance: Boolean = false, ink: Int? = null) {
    if (!fitInto(bitmap, box, left, balance, artDst)) return
    val before = paint.colorFilter
    if (ink != null) paint.colorFilter = android.graphics.PorterDuffColorFilter(ink, android.graphics.PorterDuff.Mode.SRC_IN)
    drawBitmap(bitmap, ArtBounds.of(bitmap).rect, artDst, paint)
    paint.colorFilter = before
}

/** A [StageSource.glyph] in [ink], whole, in [box]. */
internal fun Canvas.drawGlyph(glyph: Bitmap, box: RectF, ink: Int, paint: Paint, left: Boolean = false) =
    drawFit(glyph, box, paint, left = left, ink = ink)

/**
 * An app's mark in a tile, a cell or on a card: its icon or banner ([CardArtFactory] finished it),
 * trimmed and balanced. [onAccent]: drawn on the accent fill of a focused tile, where a logo too
 * close to the accent is drawn in the tile's ink instead.
 */
internal fun Canvas.drawMark(art: CardArt, box: RectF, paint: Paint, left: Boolean = false, onAccent: Boolean = false, balance: Boolean = true) {
    val bmp = art.icon ?: art.banner ?: return
    val ink = if (onAccent && ArtBounds.lostOn(bmp, Accent.primary)) inkOnAccent() else null
    drawFit(bmp, box, paint, left = left, balance = balance, ink = ink)
}

/** An icon with no tile, as Transparent icons draws it: over a soft light in focus, or with the chosen effect, kept inside [room]. */
internal fun Canvas.drawFloating(view: View, art: CardArt, box: RectF, room: RectF, paint: Paint, focused: Boolean, left: Boolean = false, balance: Boolean = true) {
    val bmp = art.icon ?: art.banner ?: return
    if (!IconFx.drawn) {
        if (focused) drawFocusGlow(room, art)
        drawMark(art, box, paint, left = left, balance = balance)
    } else if (fitInto(bmp, box, left, balance, artDst)) IconFx.draw(this, view, bmp, artDst, room, art.tint, if (focused) 1f else 0f)
}

private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)

/**
 * Focus for clear art ([CardArt.clear]), which has no tile to light up: a soft accent bloom
 * centred on [box], fading to nothing inside its edges so no box shows.
 */
internal fun Canvas.drawFocusGlow(box: RectF, art: CardArt) {
    if (box.width() <= 0f || box.height() <= 0f) return
    val a = IconFx.light(art.icon ?: art.banner, art.tint)
    val k = IconFx.strength.factor
    val r = box.height() * 0.62f
    glowPaint.shader = android.graphics.RadialGradient(box.centerX(), box.centerY(), r,
        intArrayOf(Accent.withAlpha(a, (0x8C * k).toInt().coerceAtMost(0xFF)), Accent.withAlpha(a, (0x28 * k).toInt()), 0), floatArrayOf(0f, 0.55f, 1f), android.graphics.Shader.TileMode.CLAMP)
    val saved = save()
    scale(max(1f, box.width() / box.height() * 0.85f), 1f, box.centerX(), box.centerY())
    drawCircle(box.centerX(), box.centerY(), r, glowPaint)
    restoreToCount(saved)
}

/** The part of a picture that is not transparent, found once per bitmap. */
internal object ArtBounds {
    /** Where a picture's drawn part is, its main colour (null when unknown), whether it fills that part, and its brand colour ([vividColor]). */
    class Info(val rect: android.graphics.Rect, val color: Int?, val filled: Boolean = false, val vivid: Int? = null)

    private val known = java.util.WeakHashMap<Bitmap, Info>()

    fun of(bitmap: Bitmap): Info = synchronized(known) {
        known.getOrPut(bitmap) { find(bitmap) }
    }

    /**
     * True when [bitmap] is a logo on a clear ground whose main colour would hardly show on [ground].
     * A picture that fills its own box, such as a banner with its own background, shows on any
     * ground: drawing it in one ink would leave a solid block (Android TV's Live TV banner went black).
     */
    fun lostOn(bitmap: Bitmap, ground: Int): Boolean {
        val info = of(bitmap)
        if (info.filled) return false
        val c = info.color ?: return false
        return Palette.contrast(c or 0xFF000000.toInt(), ground or 0xFF000000.toInt()) < LOST_CONTRAST
    }

    const val LOST_CONTRAST = 1.8

    /** The scale at which a [w] × [h] picture covers [BALANCE] of the box's area (fitting the box is up to the caller). */
    fun balancedScale(w: Int, h: Int, boxW: Float, boxH: Float): Float =
        kotlin.math.sqrt(BALANCE * boxW * boxH / (w.toFloat() * h))

    const val BALANCE = 0.45f

    private fun find(b: Bitmap): Info {
        val whole = android.graphics.Rect(0, 0, b.width, b.height)
        if (b.width * b.height > 1_000_000) return Info(whole, null)
        // Core keeps its art on the GPU, where it cannot be read: read a copy, once.
        val readable = GpuBitmaps.readable(b)
        if (readable.config == Bitmap.Config.HARDWARE) return Info(whole, null)
        val px = IntArray(b.width * b.height)
        try { readable.getPixels(px, 0, b.width, 0, 0, b.width, b.height) } catch (_: RuntimeException) { return Info(whole, null) }
        finally { if (readable !== b) readable.recycle() }
        val box = if (b.hasAlpha()) trimmed(px, b.width, b.height) else null
        val rect = box?.let { android.graphics.Rect(it[0], it[1], it[2], it[3]) } ?: whole
        return Info(rect, mainColor(px), !b.hasAlpha() || filled(px, b.width, rect.left, rect.top, rect.right, rect.bottom), vividColor(px))
    }

    /** True when nearly every pixel in the box (left, top, right, bottom) is opaque: a picture with its own ground, not a logo on a clear one. */
    internal fun filled(px: IntArray, w: Int, left: Int, top: Int, right: Int, bottom: Int): Boolean {
        val area = (right - left).toLong() * (bottom - top)
        if (area <= 0) return false
        val step = maxOf(1, kotlin.math.sqrt(area / 4096.0).toInt())
        var seen = 0; var solid = 0
        var y = top
        while (y < bottom) {
            var x = left
            while (x < right) { seen++; if ((px[y * w + x] ushr 24) > 200) solid++; x += step }
            y += step
        }
        return solid >= seen * FILLED
    }

    /** Rounded corners and a soft edge leave a banner well above this; a logo's own shape leaves it well below. */
    const val FILLED = 0.85f

    /** The mean colour of the clearly visible pixels, sampled; null when there are none. */
    internal fun mainColor(px: IntArray): Int? {
        var r = 0L; var g = 0L; var bl = 0L; var n = 0L
        val step = maxOf(1, px.size / 4096)
        var i = 0
        while (i < px.size) {
            val p = px[i]
            if ((p ushr 24) > 128) { r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; bl += p and 0xFF; n++ }
            i += step
        }
        if (n == 0L) return null
        return (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (bl / n).toInt()
    }

    /**
     * The mean colour weighted by how colourful each pixel is, so white lettering beside a red
     * mark leaves the red; null for a picture with next to no colour.
     */
    internal fun vividColor(px: IntArray): Int? {
        var r = 0.0; var g = 0.0; var b = 0.0; var weight = 0.0; var n = 0
        val step = maxOf(1, px.size / 4096)
        var i = 0
        while (i < px.size) {
            val p = px[i]
            i += step
            if ((p ushr 24) <= 128) continue
            val pr = (p shr 16) and 0xFF; val pg = (p shr 8) and 0xFF; val pb = p and 0xFF
            val chroma = (maxOf(pr, pg, pb) - minOf(pr, pg, pb)) / 255.0
            val w = chroma * chroma
            r += pr * w; g += pg * w; b += pb * w; weight += w; n++
        }
        if (n == 0 || weight / n < 0.01) return null
        return (0xFF shl 24) or ((r / weight).toInt() shl 16) or ((g / weight).toInt() shl 8) or (b / weight).toInt()
    }

    /** The smallest box (left, top, right, bottom) holding every pixel more than faintly visible; null when none is, or nothing would be cut. */
    internal fun trimmed(px: IntArray, w: Int, h: Int): IntArray? {
        var l = w; var t = h; var r = -1; var btm = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) if ((px[row + x] ushr 24) > 24) {
                if (x < l) l = x
                if (x > r) r = x
                if (y < t) t = y
                btm = y
            }
        }
        if (r < 0) return null
        // A little air so anti-aliased edges are not clipped.
        val m = maxOf(1, minOf(w, h) / 40)
        val box = intArrayOf(maxOf(0, l - m), maxOf(0, t - m), minOf(w, r + 1 + m), minOf(h, btm + 1 + m))
        return box.takeIf { it[2] - it[0] < w || it[3] - it[1] < h }
    }
}

/** The art that names a source on a small tile: its icon, else its banner. */
private fun CardArt.mark(): Bitmap? = icon ?: banner

/**
 * A source button: hex-cut, its art top left, a number top right, the name in mono caps along
 * the bottom. Focused, it fills with the accent; [cue] puts a green "preview" bar under it.
 */
@SuppressLint("ViewConstructor")
internal class SourceTile(context: Context, val source: StageSource, private val number: Int?, private val banner: Boolean = false) : View(context), HomeStage.Keyed {
    override val key get() = source.key
    var cue = false
        set(v) { field = v; invalidate() }
    private val path = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val art = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = HomeStage.mono(); letterSpacing = 0.12f }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = HomeStage.mono() }
    private val artRect = RectF()
    private val clip = Path()
    private val markBox = RectF()

    init {
        isFocusable = true
        isClickable = true
        isLongClickable = true
        contentDescription = source.label
        alpha = HomeStage.restAlpha
        setOnFocusChangeListener { _, has -> invalidate(); lift(has) }
    }

    /** The focus lift, and Card opacity: see-through at rest, whole in focus. */
    fun lift(has: Boolean) = focusLift(if (has) 1.06f else 1f, 160, alphaTo = if (has) 1f else HomeStage.restAlpha)

    private fun drawBanner(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val focused = isFocused
        val d = context.dp(1).toFloat()
        val art = source.art
        // Clear pack art: no tile, frame or ground, only the art; focus is the lift and a glow.
        val clear = IconFx.floats(art, HomeStage.plate)
        cutPath(path, 0f, 0f, w, h, min(10 * d, w * 0.08f))
        if (!clear) (if (focused) Accent.primary else HomeStage.restFill())?.let { fill.color = it; canvas.drawPath(path, fill) }
        val ink = when {
            clear -> if (focused) Accent.primary else 0xFFC9D1D9.toInt()
            focused -> inkOnAccent()
            else -> 0xFFC9D1D9.toInt()
        }
        val frame = BannerBus.FRAME_DP * d
        val labelH = BannerBus.LABEL_DP * d
        artRect.set(frame, frame, w - frame, h - labelH)
        val saved = canvas.save()
        cutPath(clip, artRect.left, artRect.top, artRect.right, artRect.bottom, min(8 * d, artRect.width() * 0.07f))
        canvas.clipPath(clip)
        // Transparent and Logo + glow leave a resting tile clear, here as in the frame.
        if (!clear && (focused || HomeStage.restFill() != null)) {
            fill.color = BANNER_GROUND
            canvas.drawRect(artRect, fill)
        }
        val ban = art?.banner
        val pad = artRect.height() * 0.18f
        markBox.set(artRect.left + pad, artRect.top + pad, artRect.right - pad, artRect.bottom - pad)
        when {
            // A banner with its own ground fills the window; a pack's logo on a clear ground is fitted.
            clear -> { markBox.set(artRect); markBox.inset(artRect.width() * 0.04f, artRect.height() * 0.06f); canvas.drawFloating(this, art!!, markBox, artRect, this.art, focused, balance = ban == null) }
            ban != null && ArtBounds.of(ban).filled -> canvas.drawCover(ban, artRect, this.art)
            art != null && (ban != null || art.icon != null) -> canvas.drawMark(art, markBox, this.art)
            source.allApps -> {
                fill.color = 0xFFC9D1D9.toInt()
                val box = markBox.height()
                val g = box / 3f
                val x0 = markBox.centerX() - box / 2f
                for (r in 0 until 3) for (c in 0 until 3) canvas.drawRect(x0 + c * g + g * 0.18f, markBox.top + r * g + g * 0.18f,
                    x0 + (c + 1) * g - g * 0.18f, markBox.top + (r + 1) * g - g * 0.18f, fill)
            }
            source.glyph != null -> canvas.drawGlyph(source.glyph, markBox, Accent.primary, this.art)
            else -> {
                fill.color = art?.tint ?: 0xFF30363D.toInt()
                val side = markBox.height() * 0.7f
                canvas.drawRect(markBox.centerX() - side / 2, markBox.centerY() - side / 2, markBox.centerX() + side / 2, markBox.centerY() + side / 2, fill)
            }
        }
        number?.let {
            val t = String.format(Locale.ROOT, "%02d", it)
            small.textSize = 11 * d
            val tw = small.measureText(t)
            val tabR = artRect.right - 4 * d
            fill.color = TAB_GROUND
            canvas.drawRoundRect(tabR - tw - 10 * d, artRect.top + 4 * d, tabR, artRect.top + 4 * d + small.textSize + 7 * d, 4 * d, 4 * d, fill)
            small.color = 0xFFE6EDF3.toInt()
            canvas.drawText(t, tabR - tw - 5 * d, artRect.top + 4 * d + small.textSize + 2 * d, small)
        }
        canvas.restoreToCount(saved)
        label.textSize = labelH * 0.46f
        label.color = ink
        var text = source.label.uppercase(Locale.getDefault())
        val room = w - frame * 4
        if (label.measureText(text) > room) {
            while (text.length > 1 && label.measureText("$text…") > room) text = text.dropLast(1)
            text = "$text…"
        }
        canvas.drawText(text, frame * 2, h - (labelH - label.textSize) / 2f - d, label)
        if (cue && !focused) {
            fill.color = HomeStage.GO
            canvas.drawRect(10 * d, h - 3 * d, w - 10 * d, h, fill)
        }
    }

    private companion object {
        /** Behind a logo with no banner of its own, and round a banner that does not fill 16:9. */
        const val BANNER_GROUND = 0xFF0B0F14.toInt()
        /** The number's tab over the art. */
        const val TAB_GROUND = 0xCC07090C.toInt()
    }

    override fun onDraw(canvas: Canvas) {
        if (banner) { drawBanner(canvas); return }
        val w = width.toFloat()
        val h = height.toFloat()
        val focused = isFocused
        val clear = IconFx.floats(source.art, HomeStage.plate)
        cutPath(path, 0f, 0f, w, h, min(context.dp(10).toFloat(), w * 0.12f))
        if (!clear) (if (focused) Accent.primary else HomeStage.restFill())?.let { fill.color = it; canvas.drawPath(path, fill) }
        val ink = when {
            clear -> if (focused) Accent.primary else 0xFFC9D1D9.toInt()
            focused -> inkOnAccent()
            else -> 0xFFC9D1D9.toInt()
        }
        val pad = h * 0.13f
        val box = h * 0.36f
        small.textSize = h * 0.11f
        label.textSize = h * 0.13f
        // The art takes the space left of the number and above the name.
        val numberRoom = if (number != null) small.measureText("00") + pad * 0.5f else 0f
        artRect.set(pad, pad, w - pad - numberRoom, h - pad - label.textSize - h * 0.1f)
        val bmp = source.art?.mark()
        if (clear) {
            // The soft light keeps to the art's own space; an effect may use the tile's edges too.
            markBox.set(artRect)
            if (IconFx.drawn) markBox.set(0f, 0f, w, h - pad - label.textSize)
            canvas.drawFloating(this, source.art!!, artRect, markBox, art, focused, left = true)
        } else if (bmp != null) canvas.drawMark(source.art!!, artRect, art, left = true, onAccent = focused)
        else if (source.allApps) {
            // All apps: a 3 × 3 grid of small hex-cut squares in the label's colour.
            fill.color = ink
            val g = box / 3f
            for (r in 0 until 3) for (c in 0 until 3) canvas.drawRect(pad + c * g + g * 0.18f, pad + r * g + g * 0.18f, pad + (c + 1) * g - g * 0.18f, pad + (r + 1) * g - g * 0.18f, fill)
        } else if (source.glyph != null) canvas.drawGlyph(source.glyph, artRect, if (focused) ink else Accent.primary, art, left = true)
        else {
            fill.color = source.art?.tint ?: 0xFF30363D.toInt()
            canvas.drawRect(pad, pad, pad + box, pad + box, fill)
        }
        number?.let {
            small.textSize = h * 0.11f
            small.color = if (focused) ink else HomeStage.TEXT3
            val t = String.format(Locale.ROOT, "%02d", it)
            canvas.drawText(t, w - pad - small.measureText(t), pad + small.textSize, small)
        }
        label.textSize = h * 0.13f
        label.color = ink
        var text = source.label.uppercase(Locale.getDefault())
        val room = w - pad * 2
        if (label.measureText(text) > room) {
            while (text.length > 1 && label.measureText("$text…") > room) text = text.dropLast(1)
            text = "$text…"
        }
        canvas.drawText(text, pad, h - pad, label)
        if (cue && !focused) {
            fill.color = HomeStage.GO
            canvas.drawRect(context.dp(10).toFloat(), h - context.dp(3).toFloat(), w - context.dp(10).toFloat(), h, fill)
        }
    }
}

/** Now Line's app tiles, at Card size Standard. */
private const val DOCK_DP = 56

/**
 * The banner bus's tile, drawn by [SourceTile] with banner = true: the source's 16:9 art (the
 * Artwork setting's banner, Core Builds banners included) in a hex-cut window over the name, the
 * number on a dark tab in the art's corner. A logo with no banner of its own sits centred on the
 * dark ground; All apps and HDMI inputs keep their marks.
 */
internal object BannerBus {
    const val MIN_DP = 120
    const val MAX_DP = 160
    const val GAP_DP = 10
    /** The name's strip under the art. */
    const val LABEL_DP = 26
    /** The frame round the art: the accent shows through it in focus. */
    const val FRAME_DP = 3

    /** A tile [tileW] px wide: 16:9 art inside the frame, and the name's strip under it. */
    fun height(tileW: Int, frame: Int, label: Int): Int = (tileW - frame * 2) * 9 / 16 + frame + label
}

/** A programme card: hex-cut slate, a mono eyebrow, the title, one meta line, and a time or figure top right. */
@SuppressLint("ViewConstructor")
internal class ProgramCard(context: Context, val program: StageProgram, private val corner: String?, private val dimmed: Boolean = false) :
    LinearLayout(context), HomeStage.Keyed {
    override val key get() = "p:" + program.title + ":" + program.packageName
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = HomeStage.mono(); letterSpacing = 0.08f }
    private val whole = RectF()
    private val markBox = RectF()
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val showsMark get() = program.art == null && program.mark != null
    /** A wide card puts the logo large at the right; a narrow one small in the top corner, beside the eyebrow. */
    private var wideMark = true
    /** A narrow card with a time in its corner has no room for the logo as well: the title comes first. */
    private var roomForMark = true
    private var eyebrowClear = 0
    private val eyebrow: TextView
    private val title: TextView
    private val meta: TextView

    init {
        orientation = VERTICAL
        gravity = Gravity.BOTTOM
        isFocusable = true
        isClickable = true
        setWillNotDraw(false)
        val pad = context.dp(12)
        setPadding(pad, context.dp(10), pad, context.dp(10))
        eyebrow = context.text(program.eyebrow.uppercase(Locale.getDefault()), 10f, if (program.live) HomeStage.AMBER else Accent.primary, maxLines = 1, tracking = 0.16f).apply {
            typeface = HomeStage.mono(); ellipsize = android.text.TextUtils.TruncateAt.END
        }
        title = context.text(program.title, 16f, HomeStage.TEXT, weight = 600, maxLines = 1).apply { ellipsize = android.text.TextUtils.TruncateAt.END }
        meta = context.text(program.meta, 12f, HomeStage.TEXT2, maxLines = 1).apply { ellipsize = android.text.TextUtils.TruncateAt.END }
        // The eyebrow stops short of the time or figure drawn in the top corner.
        cornerPaint.textSize = context.dp(11).toFloat()
        val clear = corner?.let { cornerPaint.measureText(it).roundToInt() + context.dp(8) } ?: 0
        eyebrowClear = clear
        addView(eyebrow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = clear })
        addView(title, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(3) })
        if (program.meta.isNotBlank()) addView(meta, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(2) })
        alpha = if (dimmed) 0.6f else 1f
        contentDescription = listOf(program.eyebrow, program.title, program.meta).filter { it.isNotBlank() }.joinToString(". ")
        setOnFocusChangeListener { _, has ->
            paintText(has)
            invalidate()
            focusLift(if (has) 1.04f else 1f, 160, alphaTo = if (has || !dimmed) 1f else 0.6f)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!showsMark) return
        val wide = w >= context.dp(220)
        wideMark = wide
        roomForMark = wide || corner == null
        val pad = context.dp(12)
        val end = if (wide) pad + context.dp(MARK_W + 10) else pad
        val clear = eyebrowClear + if (wide || !roomForMark) 0 else context.dp(MARK_SMALL_W + 6)
        val lp = eyebrow.layoutParams as LayoutParams
        if (paddingRight != end || lp.marginEnd != clear) post {
            setPadding(pad, paddingTop, end, paddingBottom)
            eyebrow.layoutParams = lp.apply { marginEnd = clear }
        }
    }

    /**
     * Control Room shares its Preview column's height between the cards, which can leave less than
     * the three lines and their padding need: the padding gives way first, then the last line goes.
     * Without this the last line was drawn with its lower half cut off.
     */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = MeasureSpec.getSize(heightMeasureSpec)
        if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY && h > 0) {
            val any = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            fun need(v: View): Int { v.measure(any, any); return v.measuredHeight + (v.layoutParams as LayoutParams).topMargin }
            val head = need(eyebrow) + need(title)
            val line = if (meta.parent == null) 0 else need(meta)
            val least = context.dp(3)
            val fits = head + line + least * 2 <= h
            if (meta.parent != null) meta.visibility = if (fits) VISIBLE else GONE
            val pad = ((h - head - if (fits) line else 0) / 2).coerceIn(least, context.dp(10))
            if (paddingTop != pad || paddingBottom != pad) setPadding(paddingLeft, pad, paddingRight, pad)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun paintText(focused: Boolean) {
        val ink = inkOnAccent()
        eyebrow.setTextColor(if (focused) ink else if (program.live) HomeStage.AMBER else Accent.primary)
        title.setTextColor(if (focused) ink else HomeStage.TEXT)
        meta.setTextColor(if (focused) ink else HomeStage.TEXT2)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        cutPath(path, 0f, 0f, w, h, min(context.dp(12).toFloat(), h * 0.2f))
        if (isFocused) {
            paint.shader = null
            paint.color = Accent.primary
        } else {
            paint.color = HomeStage.SLATE
            paint.shader = null
        }
        canvas.drawPath(path, paint)
        program.art?.takeIf { !isFocused }?.let { bmp ->
            canvas.save()
            canvas.clipPath(path)
            paint.alpha = 70
            whole.set(0f, 0f, w, h)
            canvas.drawCover(bmp, whole, paint)
            paint.alpha = 255
            canvas.restore()
        }
        if (showsMark && roomForMark) program.mark?.let { art ->
            val right = (w - context.dp(12)).toFloat()
            // Under the time or figure, when there is one: the two were drawn over each other.
            val top = if (corner == null) h * 0.25f else context.dp(26).toFloat()
            if (wideMark) markBox.set(right - context.dp(MARK_W), top, right, if (corner == null) h * 0.75f else h - context.dp(9))
            else markBox.set(right - context.dp(MARK_SMALL_W), eyebrow.top.toFloat(), right, eyebrow.bottom.toFloat())
            // Alone in its corner, the small logo fills its box; balance is for logos side by side.
            canvas.drawMark(art, markBox, markPaint, onAccent = isFocused, balance = wideMark)
        }
        if (program.progress in 0f..1f) {
            paint.color = if (isFocused) inkOnAccent() else 0xFF1C2530.toInt()
            val y = h - context.dp(4).toFloat()
            canvas.drawRect(context.dp(12).toFloat(), y, w - context.dp(12), y + context.dp(2), paint)
            paint.color = if (isFocused) inkOnAccent() else Accent.primary
            canvas.drawRect(context.dp(12).toFloat(), y, context.dp(12) + (w - context.dp(24)) * program.progress, y + context.dp(2), paint)
        }
        corner?.let {
            cornerPaint.textSize = context.dp(11).toFloat()
            cornerPaint.color = if (isFocused) inkOnAccent() else HomeStage.AMBER
            canvas.drawText(it, w - context.dp(12) - cornerPaint.measureText(it), context.dp(10) + cornerPaint.textSize, cornerPaint)
        }
    }
}

private const val MARK_W = 72
private const val MARK_SMALL_W = 40

/** A row of source tiles that scrolls sideways when there are more than fit, and keeps the focused one in view. */
private class SourceBus(context: Context) : HorizontalScrollView(context) {
    val strip = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false; clipToPadding = false; gravity = Gravity.BOTTOM }

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipChildren = false
        clipToPadding = false
        isFocusable = false
        descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        addView(strip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    val tiles: List<SourceTile> get() = (0 until strip.childCount).mapNotNull { strip.getChildAt(it) as? SourceTile }
}

// ---------------------------------------------------------------- A · Control Room

/**
 * Home as a vision mixer. A large hex-cut Program monitor shows the source in focus (its art,
 * what it has on, ON AIR when it is live); the Preview column lists what is up next; the numbered
 * source bus runs along the bottom. Left and Right cut between sources, OK takes one.
 */
@SuppressLint("ViewConstructor")
internal class ControlRoomStage(context: Context, host: StageHost) : HomeStage(context, host) {
    override val layout = HomeLayout.CONTROL_ROOM
    private val monitor = ProgramMonitor(context)
    private val previewHead = context.text("", 11f, TEXT2, maxLines = 1, tracking = 0.3f).apply { typeface = mono() }
    private val preview = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
    private val busHead = context.text("", 11f, TEXT2, maxLines = 1, tracking = 0.3f).apply { typeface = mono() }
    private val bus = SourceBus(context)

    init {
        addView(monitor)
        addView(previewHead)
        addView(preview)
        addView(busHead)
        addView(bus)
        bus.strip.setPadding(dpi(6), dpi(6), dpi(6), 0)
        previewHead.text = context.getString(R.string.stage_preview).uppercase(Locale.getDefault())
        busHead.text = context.getString(R.string.stage_sources_hint).uppercase(Locale.getDefault())
        previewHead.setCompoundDrawablesRelativeWithIntrinsicBounds(Diamonds.drawable(context), null, null, null)
        previewHead.compoundDrawablePadding = context.dp(10)
    }

    /** The bus's tile height: banner tiles, sized by how many sources share the width. */
    private var tileH = BannerBus.height(dpi(BannerBus.MAX_DP), dpi(BannerBus.FRAME_DP), dpi(BannerBus.LABEL_DP))

    override fun build(m: StageModel) {
        bus.strip.removeAllViews()
        // Few sources get wider tiles; many get narrower ones before they have to scroll.
        val screenW = if (width > 0) width else resources.displayMetrics.widthPixels
        val tileW = TileFit.width(m.sources.size, screenW - host.sideInset * 2 - dpi(12), dpi(BannerBus.GAP_DP), dpi(BannerBus.MIN_DP), dpi(BannerBus.MAX_DP))
            .let { (it * host.tileScale).roundToInt() }
        tileH = BannerBus.height(tileW, dpi(BannerBus.FRAME_DP), dpi(BannerBus.LABEL_DP))
        m.sources.forEachIndexed { i, s ->
            val tile = SourceTile(context, s, i + 1, banner = true)
            tile.setOnClickListener { host.openSource(s) }
            tile.setOnLongClickListener { host.sourceOptions(s); true }
            tile.setOnFocusChangeListener { v, has ->
                v.invalidate()
                (v as SourceTile).lift(has)
                if (has) { lastTile = v; show(s) }
                // Focus gone from the bus (to the Preview column, the top bar, Customise): the input
                // goes too. Posted, so a step from one tile to the next does not stop it in between.
                else post { if (bus.tiles.none { it.isFocused }) livePreview(null) }
            }
            bus.strip.addView(tile, LinearLayout.LayoutParams(tileW, tileH).apply { marginEnd = dpi(BannerBus.GAP_DP) })
        }
        preview.removeAllViews()
        val programmes = (listOfNotNull(m.next.firstOrNull()) + m.past.takeLast(1).reversed() + m.next.drop(1)).take(3)
        // Room left over: the apps last opened from Home, so the column is never empty on a TV whose apps share nothing.
        val shown = (programmes + m.opened.filter { o -> programmes.none { it.packageName == o.packageName } }).take(3)
        for (p in shown) {
            val corner = when {
                p.live -> context.getString(R.string.widget_live)
                p.timeMs > m.nowMs -> clockText(p.timeMs)
                p.progress in 0f..1f -> "${(p.progress * 100).roundToInt()}%"
                else -> null
            }
            val card = ProgramCard(context, p, corner)
            card.setOnClickListener { host.openProgram(p) }
            preview.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { bottomMargin = dpi(9) })
        }
        if (shown.isEmpty()) preview.addView(context.text(context.getString(R.string.stage_nothing_next), 15f, TEXT2, maxLines = 3).apply { setPadding(dpi(4), dpi(8), 0, 0) })
        (bus.tiles.firstOrNull { it.isFocused }?.source ?: m.sources.firstOrNull())?.let { show(it) }
        markCue(m)
        requestLayout()
    }

    /** The source after the one on Program gets the green Preview bar, as on a real switcher. */
    private fun markCue(m: StageModel) {
        val tiles = bus.tiles
        val on = tiles.indexOfFirst { it.isFocused }.coerceAtLeast(0)
        tiles.forEachIndexed { i, t -> t.cue = i == on + 1 }
        if (m.sources.isEmpty()) monitor.show(context.getString(R.string.info_empty_title), null, null, null, false, -1f, null)
    }

    /**
     * The HDMI input in focus, live in the Program monitor: Android's TV view tuned to the
     * input's passthrough channel, after the focus has rested a moment so moving along the
     * bus does not switch the TV's input on every step. Gone as soon as focus leaves it, Home
     * is hidden or stopped (another app in front, the screen off) or Live input preview is
     * switched off: a tuned view keeps the TV's input busy for as long as it lives.
     */
    private var live: android.media.tv.TvView? = null
    private val tuneLater = Runnable { tune() }
    private var tuning: HdmiInput? = null

    private fun livePreview(input: HdmiInput?) {
        removeCallbacks(tuneLater)
        tuning = input?.takeIf { InputPreview.on && bus.tiles.any { t -> t.isFocused && t.source.input == it } }
        if (tuning == null) { stopLive(); return }
        postDelayed(tuneLater, 700)
    }

    /** The input on the focused tile, if it is one. */
    private fun focusedInput(): HdmiInput? = bus.tiles.firstOrNull { it.isFocused }?.source?.input

    /** Live input preview switched in Customise: on starts the focused input, off stops it at once. */
    internal fun previewSwitched() = livePreview(focusedInput())

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        InputPreview.watch(this)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        // Home stopped (an app in front, the screen off): let the input go; back in front, the
        // focused one comes back after the usual pause.
        if (visibility != View.VISIBLE) stopLive() else livePreview(focusedInput())
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isAttachedToWindow && !isShown) stopLive()
    }

    private fun tune() {
        val input = tuning ?: return
        if (!isShown || windowVisibility != View.VISIBLE) return
        val view = live ?: android.media.tv.TvView(context).also { v ->
            live = v
            v.isFocusable = false
            v.setCallback(object : android.media.tv.TvView.TvInputCallback() {
                // No picture (nothing plugged in, or the TV keeps its inputs to itself): back to the logo.
                override fun onVideoUnavailable(inputId: String, reason: Int) {
                    if (reason != android.media.tv.TvInputManager.VIDEO_UNAVAILABLE_REASON_TUNING) v.visibility = View.INVISIBLE
                }
                override fun onVideoAvailable(inputId: String) { v.visibility = View.VISIBLE }
                override fun onConnectionFailed(inputId: String) { v.visibility = View.INVISIBLE }
                override fun onDisconnected(inputId: String) { v.visibility = View.INVISIBLE }
            })
            addView(v)
        }
        view.visibility = View.INVISIBLE
        try {
            view.tune(input.id, android.media.tv.TvContract.buildChannelUriForPassthroughInput(input.id))
        } catch (e: RuntimeException) {
            stopLive()
        }
        requestLayout()
    }

    private fun stopLive() {
        removeCallbacks(tuneLater)
        live?.let { v -> try { v.reset() } catch (_: RuntimeException) {}; removeView(v) }
        live = null
    }

    override fun onDetachedFromWindow() {
        stopLive()
        InputPreview.unwatch(this)
        super.onDetachedFromWindow()
    }

    private fun show(s: StageSource) {
        livePreview(s.input)
        val p = host.programFor(s)
        // A programme's own art fills the monitor; an app with none shows its logo on a glow of its colour.
        monitor.show(s.label, p, p?.art, s.art?.banner ?: s.art?.icon ?: s.glyph?.let { InputMarks.tinted(it, Accent.primary) }, p?.live == true, p?.progress ?: -1f, s.art?.tint)
        host.sourceFocused(s)
        model?.let { markCue(it) }
    }

    private var lastTile: SourceTile? = null

    override fun entry(): View? = bus.tiles.firstOrNull { it.isFocused } ?: lastTile?.takeIf { it.parent != null } ?: bus.tiles.firstOrNull()

    private val previewCards: List<ProgramCard> get() = (0 until preview.childCount).mapNotNull { preview.getChildAt(it) as? ProgramCard }

    override fun move(from: View?, direction: Int): Boolean {
        val tiles = bus.tiles
        val cards = previewCards
        val t = tiles.at(from)
        val c = cards.at(from)
        when {
            t >= 0 -> {
                when (direction) {
                    View.FOCUS_LEFT -> tiles.getOrNull(t - 1)?.requestFocus()
                    View.FOCUS_RIGHT -> tiles.getOrNull(t + 1)?.requestFocus()
                    View.FOCUS_UP -> cards.lastOrNull()?.requestFocus() ?: return false
                    // Off the bottom of the bus: Home goes on to the rows below, when they are on.
                    View.FOCUS_DOWN -> return false
                }
            }
            c >= 0 -> when (direction) {
                View.FOCUS_UP -> cards.getOrNull(c - 1)?.requestFocus() ?: return false
                View.FOCUS_DOWN -> (cards.getOrNull(c + 1) ?: entry())?.requestFocus()
                View.FOCUS_LEFT -> entry()?.requestFocus()
            }
            else -> entry()?.requestFocus()
        }
        return true
    }

    override fun arrange(w: Int, h: Int) {
        val side = host.sideInset
        val top = host.topInset
        val busH = tileH
        val busBottom = h - dpi(26)
        val busTop = busBottom - busH - dpi(6)
        val headH = dpi(16)
        place(busHead, side, busTop - headH - dpi(10), w - side * 2, headH)
        place(bus, side - dpi(6), busTop, w - side * 2 + dpi(6), busH + dpi(12))
        val monBottom = busTop - headH - dpi(22)
        val monH = monBottom - top
        val monW = min(((w - side * 2) * 0.66f).roundToInt(), (monH * 16f / 9f).roundToInt())
        place(monitor, side, top, monW, monH)
        // The live input sits in the monitor's picture area, above its caption bar.
        live?.let { place(it, side + dpi(2), top + dpi(2), monW - dpi(4), (monH * 0.72f).roundToInt()) }
        val px = side + monW + dpi(20)
        place(previewHead, px, top, w - side - px, headH)
        place(preview, px, top + headH + dpi(10), w - side - px, monBottom - top - headH - dpi(10))
    }

    private fun clockText(ms: Long): String =
        android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(ms))
}

/** The Program monitor: the source's art under a hex-cut accent frame, ON AIR when live, a lower third. */
internal class ProgramMonitor(context: Context) : View(context) {
    private var name = ""
    private var program: StageProgram? = null
    private var art: Bitmap? = null
    private var live = false
    private var progress = -1f
    private var tint: Int? = null
    private var mark: Bitmap? = null
    private val logoBox = RectF()
    /** The cut between sources: 0 to 1 as the new picture wipes in from the left. */
    private var wipe = 1f
    private var wiper: android.animation.ValueAnimator? = null
    private val path = Path()
    private val inner = Path()
    private val ringHole = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Type.outfit(context, 700) }
    private val whole = RectF()
    private val glow = ShaderSlot()
    private val shade = ShaderSlot()
    private val bar = ShaderSlot()
    private val glowColours = intArrayOf(0, 0xFF07090C.toInt())

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    private companion object {
        val SHADE = intArrayOf(0x00000000, 0xE607090C.toInt())
        /** The mark's gradient: Core blue, violet, Ember. */
        val MARK = BrandFocus.MARK
    }

    fun show(name: String, program: StageProgram?, art: Bitmap?, mark: Bitmap?, live: Boolean, progress: Float, tint: Int?) {
        if (name != this.name || program?.title != this.program?.title) cut()
        this.mark = mark
        this.name = name
        this.program = program
        this.art = art
        this.live = live
        this.progress = progress
        this.tint = tint
        invalidate()
    }

    /** A quick wipe to the new source, as a switcher's cut bar would; none on Light or with animations off. */
    private fun cut() {
        wiper?.cancel()
        if (Motion.off || Performance.light || !isAttachedToWindow || name.isEmpty()) { wipe = 1f; return }
        wiper = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 200
            interpolator = Motion.EASE
            addUpdateListener { wipe = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        wiper?.cancel()
        wipe = 1f
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cut = min(context.dp(17).toFloat(), w * 0.04f)
        val stroke = context.dp(1.5f).toFloat()
        // The accent frame as a ring, not a whole-panel fill the picture then covers. Its hole has
        // the clip's corner cut a pixel further in, so the accent still meets the picture's edge.
        cutPath(path, 0f, 0f, w, h, cut)
        val under = stroke + 1f
        cutPath(ringHole, under, under, w - under, h - under, cut - stroke * 0.6f)
        path.addPath(ringHole)
        path.fillType = Path.FillType.EVEN_ODD
        paint.shader = null
        paint.color = Accent.primary
        canvas.drawPath(path, paint)
        cutPath(inner, stroke, stroke, w - stroke, h - stroke, cut - stroke * 0.6f)
        canvas.save()
        canvas.clipPath(inner)
        val a = art
        // The base only shows through a picture with transparency; the glow colours are opaque.
        if (a != null && a.hasAlpha()) {
            paint.color = 0xFF07090C.toInt()
            canvas.drawRect(0f, 0f, w, h, paint)
        }
        whole.set(0f, 0f, w, h)
        if (a != null) canvas.drawCover(a, whole, paint)
        else {
            // No picture: a glow of the app's colour behind its logo, upper right of the frame.
            val colour = tint ?: 0xFF1B2430.toInt()
            if (Performance.light) {
                paint.color = Palette.mix(0xFF07090C.toInt(), colour, 0.28f)
            } else {
                glowColours[0] = Palette.mix(0xFF07090C.toInt(), colour, 0.75f)
                paint.shader = glow.radial(w * 0.62f, h * 0.38f, w * 0.55f, glowColours)
            }
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = null
            mark?.let { m ->
                val bw = w * 0.34f
                val bh = h * 0.34f
                logoBox.set(w * 0.62f - bw / 2f, h * 0.38f - bh / 2f, w * 0.62f + bw / 2f, h * 0.38f + bh / 2f)
                canvas.drawFit(m, logoBox, paint)
            }
        }
        // Darken toward the lower third so the text reads on any art. Clear above 35%: not drawn there.
        paint.shader = shade.linear(0f, h * 0.35f, 0f, h, SHADE, null)
        canvas.drawRect(0f, h * 0.35f, w, h, paint)
        paint.shader = null
        val pad = h * 0.07f
        // PROGRAM, top left, with the Ember diamond.
        text.typeface = HomeStage.mono(true)
        text.letterSpacing = 0.3f
        text.textSize = context.dp(10).toFloat()
        text.color = Accent.primary
        val d = context.dp(4).toFloat()
        val ty = pad + text.textSize
        paint.color = Diamonds.color
        canvas.save(); canvas.rotate(45f, pad + d, ty - text.textSize * 0.35f)
        canvas.drawRect(pad, ty - text.textSize * 0.35f - d, pad + d * 2, ty - text.textSize * 0.35f + d, paint); canvas.restore()
        canvas.drawText(context.getString(R.string.stage_program).uppercase(Locale.getDefault()), pad + d * 2 + context.dp(10), ty, text)
        // The tally: ON AIR in Ember while the source is live, READY otherwise.
        val tally = context.getString(if (live) R.string.stage_on_air else R.string.stage_ready).uppercase(Locale.getDefault())
        text.color = if (live) 0xFFFFFFFF.toInt() else HomeStage.TEXT2
        val tw = text.measureText(tally)
        val bx = w - pad - tw - context.dp(16)
        if (live) {
            paint.color = HomeStage.EMBER
            canvas.drawRect(bx, pad - context.dp(5), w - pad, ty + context.dp(6), paint)
        }
        canvas.drawText(tally, bx + context.dp(8), ty, text)
        // The name, large, above the lower third.
        val third = h * 0.2f
        big.color = HomeStage.TEXT
        big.textSize = min(h * 0.15f, context.dp(56).toFloat())
        val title = program?.title ?: name
        var shown = title
        while (shown.length > 1 && big.measureText(shown) > w - pad * 2) shown = shown.dropLast(1)
        if (shown != title) shown = shown.dropLast(1) + "…"
        canvas.drawText(shown, pad, h - third - pad * 0.6f, big)
        // Lower third: the source in mono caps, what it has on, a progress bar, LIVE in amber.
        paint.color = 0xD907090C.toInt()
        canvas.drawRect(0f, h - third, w, h, paint)
        paint.color = Accent.withAlpha(Accent.primary, 0x99)
        canvas.drawRect(0f, h - third, w, h - third + context.dp(1), paint)
        val mid = h - third / 2f
        text.typeface = HomeStage.mono(true)
        text.letterSpacing = 0.25f
        text.textSize = min(third * 0.22f, context.dp(15).toFloat())
        text.color = HomeStage.TEXT
        val src = name.uppercase(Locale.getDefault())
        canvas.drawText(src, pad, mid + text.textSize * 0.35f, text)
        var x = pad + text.measureText(src) + context.dp(22)
        // The source is already named on the left: what it has on, else how to open it.
        val metaLine = program?.meta?.takeIf { it.isNotBlank() && !(live && it == context.getString(R.string.widget_live)) }
            ?: context.getString(R.string.stage_ok_to_open)
        text.typeface = Type.outfit(context, 400)
        text.letterSpacing = 0f
        text.textSize = min(third * 0.24f, context.dp(14).toFloat())
        text.color = 0xFF9FB4BF.toInt()
        val liveW = if (live) context.dp(60) else 0
        var metaShown = metaLine
        val metaRoom = w * 0.5f
        while (metaShown.length > 1 && text.measureText(metaShown) > metaRoom) metaShown = metaShown.dropLast(1)
        if (metaShown != metaLine) metaShown = metaShown.dropLast(1) + "…"
        canvas.drawText(metaShown, x, mid + text.textSize * 0.35f, text)
        x += text.measureText(metaShown) + context.dp(22)
        val barEnd = w - pad - liveW
        if (progress in 0f..1f && barEnd - x > context.dp(40)) {
            paint.color = 0xFF1C2530.toInt()
            canvas.drawRect(x, mid - context.dp(1.5f), barEnd, mid + context.dp(1.5f), paint)
            paint.shader = bar.linear(x, 0f, barEnd, 0f, MARK, null)
            canvas.drawRect(x, mid - context.dp(1.5f), x + (barEnd - x) * progress, mid + context.dp(1.5f), paint)
            paint.shader = null
        }
        if (live) {
            text.typeface = HomeStage.mono(true)
            text.letterSpacing = 0.3f
            text.color = HomeStage.AMBER
            val lv = context.getString(R.string.widget_live).uppercase(Locale.getDefault())
            canvas.drawText(lv, w - pad - text.measureText(lv), mid + text.textSize * 0.35f, text)
        }
        if (wipe < 1f) {
            // The part not yet cut to: night, behind an accent bar moving left to right.
            val x = w * wipe
            paint.color = 0xFF07090C.toInt()
            canvas.drawRect(x, 0f, w, h, paint)
            paint.color = Accent.primary
            canvas.drawRect(x - context.dp(2), 0f, x, h, paint)
        }
        canvas.restore()
    }
}

// ---------------------------------------------------------------- B · Now Line

/**
 * Home as a timeline. A NOW line runs down the middle with an Ember diamond on the axis; what
 * was watched sits to the left, what is coming up to the right, each at its time (±3 hours).
 * The focused programme is named large above; the apps sit in a dock underneath.
 */
@SuppressLint("ViewConstructor")
internal class NowLineStage(context: Context, host: StageHost) : HomeStage(context, host) {
    override val layout = HomeLayout.NOW_LINE
    private var dockH = dpi(DOCK_DP)
    private val axis = AxisView(context)
    private val heroEyebrow = context.text("", 13f, Accent.primary, maxLines = 1, tracking = 0.3f).apply { typeface = mono(true); gravity = Gravity.CENTER }
    private val heroTitle = context.text("", 34f, TEXT, weight = 700, maxLines = 1).apply { gravity = Gravity.CENTER; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val heroMeta = context.text("", 15f, 0xFF9FB4BF.toInt(), maxLines = 1).apply { gravity = Gravity.CENTER }
    private val dockHead = context.text("", 11f, TEXT3, maxLines = 1, tracking = 0.3f).apply { typeface = mono(); gravity = Gravity.CENTER }
    /** Over the axis while nothing is on the line: what fills it. */
    private val emptyNote = context.text("", 15f, TEXT2, maxLines = 2).apply { gravity = Gravity.START or Gravity.BOTTOM }
    private val dock = SourceBus(context)
    private var cards: List<Pair<ProgramCard, Long>> = emptyList()
    private var nowCard: ProgramCard? = null

    init {
        addView(axis)
        addView(heroEyebrow)
        addView(heroTitle)
        addView(heroMeta)
        addView(dockHead)
        addView(dock)
        addView(emptyNote)
        dock.strip.setPadding(dpi(6), dpi(6), dpi(6), 0)
        emptyNote.text = context.getString(R.string.stage_line_empty_meta)
        dockHead.text = context.getString(R.string.stage_now_line_hint).uppercase(Locale.getDefault())
    }

    override fun build(m: StageModel) {
        cards.forEach { removeView(it.first) }
        val list = ArrayList<Pair<ProgramCard, Long>>()
        fun add(p: StageProgram, t: Long, corner: String?, dim: Boolean) {
            val card = ProgramCard(context, p, corner, dimmed = dim)
            card.setOnClickListener { host.openProgram(p) }
            card.onFocusChangeListener.let { inner ->
                card.setOnFocusChangeListener { v, has -> inner?.onFocusChange(v, has); if (has) hero(p) }
            }
            // Over the axis, under the hero text: added after the axis view.
            addView(card, indexOfChild(axis) + 1)
            list += card to t
        }
        // Two a side: a 960 dp screen holds two cards between now and each edge.
        // What was watched; with less than two, the apps last opened from Home fill the left.
        val before = (m.past + m.opened.filter { o -> m.past.none { it.packageName == o.packageName } }).take(2)
        // Kept clear of NOW: something opened a minute ago still sits on the left, not on the line.
        for (p in before.reversed()) add(p, min(p.timeMs, m.nowMs - PAST_GAP_MS), p.progress.takeIf { it in 0f..1f }?.let { "${(it * 100).roundToInt()}%" }, true)
        nowCard = null
        m.now?.let { p -> add(p, m.nowMs, context.getString(if (p.live) R.string.widget_live else R.string.stage_now), false); nowCard = list.last().first }
        for (p in m.next.take(2)) add(p, p.timeMs, if (p.live) context.getString(R.string.widget_live) else clock(p.timeMs), false)
        cards = list
        emptyNote.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        axis.nowMs = m.nowMs
        axis.label = nowLabel(m.nowMs)
        dock.strip.removeAllViews()
        val screenW = if (width > 0) width else resources.displayMetrics.widthPixels
        val tileW = TileFit.width(m.sources.size, screenW - host.sideInset * 2 - dpi(12), dpi(10), dpi(80), dpi(150))
            .let { (it * host.tileScale).roundToInt() }
        // Compact only narrows the tile: any lower and its name could not be read.
        dockH = (dpi(DOCK_DP) * host.tileScale.coerceAtLeast(1f)).roundToInt()
        for (s in m.sources) {
            val tile = SourceTile(context, s, null)
            tile.setOnClickListener { host.openSource(s) }
            tile.setOnLongClickListener { host.sourceOptions(s); true }
            tile.setOnFocusChangeListener { v, has ->
                v.invalidate()
                (v as SourceTile).lift(has)
                if (has) { host.sourceFocused(s); host.programFor(s)?.let { hero(it) } ?: heroSource(s) }
            }
            dock.strip.addView(tile, LinearLayout.LayoutParams(tileW, dockH).apply { marginEnd = dpi(10) })
        }
        (m.now ?: m.next.firstOrNull() ?: before.firstOrNull())?.let { hero(it) }
            ?: heroEmpty()
        requestLayout()
    }

    // The diamond is a mark, not words, and the parts it joins are already translated strings.
    @SuppressLint("SetTextI18n")
    private fun hero(p: StageProgram) {
        rise()
        heroEyebrow.text = Diamonds.prefix + p.eyebrow.uppercase(Locale.getDefault())
        heroEyebrow.setTextColor(if (p.live) AMBER else Accent.primary)
        heroTitle.text = p.title
        heroMeta.text = p.meta
    }

    // The diamond is a mark, not words, and the parts it joins are already translated strings.
    @SuppressLint("SetTextI18n")
    private fun heroSource(s: StageSource) {
        rise()
        heroEyebrow.text = Diamonds.prefix + (if (s.input != null) context.getString(R.string.stage_input) else context.getString(R.string.stage_app)).uppercase(Locale.getDefault())
        heroEyebrow.setTextColor(Accent.primary)
        heroTitle.text = s.label
        heroMeta.text = context.getString(R.string.stage_ok_to_open)
    }

    // The diamond is a mark, not words, and the parts it joins are already translated strings.
    @SuppressLint("SetTextI18n")
    private fun heroEmpty() {
        heroEyebrow.text = Diamonds.prefix + context.getString(R.string.stage_now).uppercase(Locale.getDefault())
        heroTitle.text = context.getString(R.string.stage_line_empty)
        heroMeta.text = context.getString(R.string.stage_line_empty_meta)
    }

    /** The headline rises a little into place as focus moves along the line; none on Light or with animations off. */
    private fun rise() {
        if (Motion.off || Performance.light || !isAttachedToWindow) return
        for ((i, v) in listOf(heroEyebrow, heroTitle, heroMeta).withIndex()) {
            v.animate().cancel()
            v.translationY = dp(10f)
            v.alpha = 0.3f
            v.animate().translationY(0f).alpha(1f).setStartDelay(i * 30L).setDuration(220).setInterpolator(Motion.EASE).start()
        }
    }

    override fun entry(): View? = cards.firstOrNull { it.first.isFocused }?.first ?: nowCard ?: cards.firstOrNull()?.first ?: dock.tiles.firstOrNull()

    override fun move(from: View?, direction: Int): Boolean {
        val line = cards.map { it.first }.sortedBy { it.left }
        val tiles = dock.tiles
        val c = line.at(from)
        val t = tiles.at(from)
        when {
            c >= 0 -> when (direction) {
                View.FOCUS_LEFT -> line.getOrNull(c - 1)?.requestFocus()
                View.FOCUS_RIGHT -> line.getOrNull(c + 1)?.requestFocus()
                View.FOCUS_DOWN -> (nearestX(line[c], tiles) ?: tiles.firstOrNull())?.requestFocus()
                View.FOCUS_UP -> return false
            }
            t >= 0 -> when (direction) {
                View.FOCUS_LEFT -> tiles.getOrNull(t - 1)?.requestFocus()
                View.FOCUS_RIGHT -> tiles.getOrNull(t + 1)?.requestFocus()
                View.FOCUS_UP -> (nearestX(tiles[t], line) ?: return false).requestFocus()
                View.FOCUS_DOWN -> return false
            }
            else -> entry()?.requestFocus()
        }
        return true
    }

    override fun arrange(w: Int, h: Int) {
        val side = host.sideInset
        val top = host.topInset
        // Sized for a 960 × 540 dp screen (1080p at xhdpi): the headline, the cards over the axis, the dock.
        place(heroEyebrow, side, top, w - side * 2, dpi(18))
        place(heroTitle, side, top + dpi(18), w - side * 2, dpi(48))
        place(heroMeta, side, top + dpi(66), w - side * 2, dpi(22))
        val cardW = dpi(150)
        val nowW = dpi(180)
        val cardH = dpi(70)
        val nowH = dpi(84)
        val axisY = top + dpi(96) + nowH + dpi(14)
        place(emptyNote, w / 2 + dpi(36), axisY - dpi(70), w / 2 - side - dpi(36), dpi(50))
        place(axis, 0, 0, w, h)
        axis.axisY = axisY.toFloat()
        axis.left0 = side.toFloat()
        axis.right0 = (w - side).toFloat()
        val xs = NowLineGeometry.xs(cards.map { it.second }, cards.indexOfFirst { it.first === nowCard }, axis.nowMs,
            w.toFloat(), side.toFloat(), cardW.toFloat(), nowW.toFloat(), dpi(12).toFloat())
        axis.stems = ArrayList()
        cards.forEachIndexed { i, (card, _) ->
            val now = card === nowCard
            val cw = if (now) nowW else cardW
            val ch = if (now) nowH else cardH
            val x = (xs[i] - cw / 2f).roundToInt()
            place(card, x, axisY - dpi(14) - ch, cw, ch)
            if (!now) axis.stems.add(xs[i])
        }
        val dockTop = h - dpi(24) - dockH
        place(dockHead, side, dockTop - dpi(28), w - side * 2, dpi(16))
        dock.measure(MeasureSpec.makeMeasureSpec(w - side * 2, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(dockH + dpi(12), MeasureSpec.EXACTLY))
        val dw = min(dock.measuredWidth, w - side * 2)
        place(dock, (w - dw) / 2, dockTop - dpi(6), dw, dockH + dpi(12))
        axis.invalidate()
    }

    private fun clock(ms: Long): String = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(ms))

    private fun nowLabel(ms: Long) = context.getString(R.string.stage_now).uppercase(Locale.getDefault()) + "  " + clock(ms)

    override fun tick(m: StageModel) {
        super.tick(m)
        val label = nowLabel(m.nowMs)
        if (label != axis.label) { axis.label = label; axis.invalidate() }
    }

    /** The axis, its hour ticks, the stems down from each card, and the NOW line with its diamond and time. */
    private class AxisView(context: Context) : View(context) {
        var nowMs = 0L
        var axisY = 0f
        var left0 = 0f
        var right0 = 0f
        var label = ""
        var stems: MutableList<Float> = ArrayList()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono(); letterSpacing = 0.2f }
        private val path = Path()
        private val rule = ShaderSlot()
        private val nowLine = ShaderSlot()
        private val nowColours = IntArray(4)

        private companion object {
            val RULE = intArrayOf(0x002A3A48, 0xFF2A3A48.toInt(), 0xFF2A3A48.toInt(), 0x002A3A48)
            val RULE_STOPS = floatArrayOf(0f, 0.1f, 0.9f, 1f)
            val NOW_STOPS = floatArrayOf(0f, 0.4f, 0.6f, 1f)
            val HOUR_AT = intArrayOf(-3, -2, -1, 1, 2, 3)
            val HOURS = arrayOf("−3H", "−2H", "−1H", "+1H", "+2H", "+3H")
        }

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val line = 0xFF2A3A48.toInt()
            paint.shader = rule.linear(0f, 0f, w, 0f, RULE, RULE_STOPS)
            canvas.drawRect(0f, axisY - context.dp(0.5f), w, axisY + context.dp(0.5f), paint)
            paint.shader = null
            paint.color = line
            for (x in stems) canvas.drawRect(x - context.dp(0.5f), axisY - context.dp(14), x + context.dp(0.5f), axisY, paint)
            // Hour ticks either side of now.
            text.textSize = context.dp(9).toFloat()
            text.color = TEXT3
            val mid = w / 2f
            val half = (w / 2f - left0 - context.dp(88))
            for (i in HOURS.indices) {
                val x = mid + HOUR_AT[i] / 3f * half
                canvas.drawText(HOURS[i], x - text.measureText(HOURS[i]) / 2, axisY + context.dp(18), text)
            }
            // NOW: the accent line through the axis, the Ember diamond on it, the time under it.
            // Short of the headline above and the dock's hint below.
            val up = context.dp(96).toFloat()
            val down = context.dp(84).toFloat()
            nowColours[0] = Accent.withAlpha(Accent.primary, 0); nowColours[1] = Accent.primary
            nowColours[2] = Accent.primary; nowColours[3] = nowColours[0]
            paint.shader = nowLine.linear(0f, axisY - up, 0f, axisY + down, nowColours, NOW_STOPS)
            canvas.drawRect(mid - context.dp(0.75f), axisY - up, mid + context.dp(0.75f), axisY + down, paint)
            paint.shader = null
            val d = context.dp(6).toFloat()
            path.reset(); path.moveTo(mid, axisY - d); path.lineTo(mid + d, axisY); path.lineTo(mid, axisY + d); path.lineTo(mid - d, axisY); path.close()
            paint.color = Diamonds.color
            canvas.drawPath(path, paint)
            text.typeface = mono(true)
            text.textSize = context.dp(10).toFloat()
            val tw = text.measureText(label)
            val ty = axisY + context.dp(30)
            paint.color = Accent.primary
            canvas.drawRect(mid - tw / 2 - context.dp(8), ty - context.dp(13), mid + tw / 2 + context.dp(8), ty + context.dp(5), paint)
            text.color = inkOnAccent()
            canvas.drawText(label, mid - tw / 2, ty, text)
            text.typeface = mono()
        }
    }
}

/** Where the Now Line's cards go across the screen. */
internal object NowLineGeometry {
    /** How far either side of now the line reaches. */
    const val SPAN_MS = 3 * 3_600_000L

    /**
     * Centre x of each card. [times] are in left-to-right order with the one on now at [nowAt]
     * (-1 for none). Each card starts at its time, ±3 hours across the half-screen; then cards
     * are pushed apart, outward from now, to [gap] between them; a side that then runs off the
     * screen is spread evenly instead, so no two cards overlap and none leaves the screen.
     */
    fun xs(times: List<Long>, nowAt: Int, nowMs: Long, w: Float, side: Float, cardW: Float, nowW: Float, gap: Float): List<Float> {
        val mid = w / 2f
        val half = w / 2f - side - cardW / 2f
        val xs = times.mapIndexed { i, t -> if (i == nowAt) mid else mid + ((t - nowMs).toFloat() / SPAN_MS).coerceIn(-1f, 1f) * half }.toMutableList()
        if (xs.isEmpty()) return xs
        val step = cardW + gap
        // The edge of now's card (or the middle, when nothing is on now), each side.
        val innerL = if (nowAt >= 0) mid - nowW / 2f - gap - cardW / 2f else mid
        val innerR = if (nowAt >= 0) mid + nowW / 2f + gap + cardW / 2f else mid
        val left = (0 until (if (nowAt >= 0) nowAt else xs.count { it < mid })).toList()
        val right = ((if (nowAt >= 0) nowAt + 1 else left.size) until xs.size).toList()
        // Left: from the inside out, each at most its time and a step left of its inner neighbour.
        var bound = innerL
        for (i in left.reversed()) { xs[i] = min(xs[i], bound); bound = xs[i] - step }
        bound = innerR
        for (i in right) { xs[i] = max(xs[i], bound); bound = xs[i] + step }
        val minX = side + cardW / 2f
        val maxX = w - side - cardW / 2f
        if (left.isNotEmpty() && xs[left.first()] < minX) left.forEachIndexed { k, i -> xs[i] = if (left.size == 1) minX else minX + (innerL - minX) * k / (left.size - 1) }
        if (right.isNotEmpty() && xs[right.last()] > maxX) right.forEachIndexed { k, i -> xs[i] = if (right.size == 1) maxX else innerR + (maxX - innerR) * k / (right.size - 1) }
        return xs
    }
}

// ---------------------------------------------------------------- C · Hive

/**
 * Home as a honeycomb: every app, input and widget is a cell on the mark's hexagon. The cell in
 * focus grows and takes an Ember diamond; the clock, This TV and Up next are cells too.
 */
@SuppressLint("ViewConstructor")
internal class HiveStage(context: Context, host: StageHost) : HomeStage(context, host) {
    override val layout = HomeLayout.HIVE
    private val capEyebrow = context.text("", 12f, Accent.primary, maxLines = 1, tracking = 0.3f).apply { typeface = mono(true); gravity = Gravity.CENTER }
    private val capTitle = context.text("", 32f, TEXT, weight = 700, maxLines = 1).apply { gravity = Gravity.CENTER }
    private val cells = ArrayList<HexCell>()

    init {
        addView(capEyebrow)
        addView(capTitle)
    }

    override fun build(m: StageModel) {
        cells.forEach { removeView(it) }
        cells.clear()
        val widgets = listOfNotNull(m.clock?.let { HexCell.Widget(it.headline, it.eyebrow, 0xFF0E2233.toInt(), WidgetKind.CLOCK) },
            m.stats?.let { HexCell.Widget(it.gaugeLine?.let { _ -> it.meters.firstOrNull()?.let { mt -> "${(mt.fraction * 100).roundToInt()}%" } } ?: it.headline, it.eyebrow, SLATE, WidgetKind.STATS) },
            // Up next's figure is its eyebrow's when ("Up next · LIVE", "Up next · 4:22 PM").
            m.upNext?.let { HexCell.Widget(it.eyebrow.substringAfter(" · ", "—"), Widgets.name(context, WidgetKind.UP_NEXT), 0xFF2A1D08.toInt(), WidgetKind.UP_NEXT) },
            m.scores?.let { HexCell.Widget(it.short ?: "—", Widgets.name(context, WidgetKind.SCORES), 0xFF2A0E12.toInt(), WidgetKind.SCORES) })
        // Widgets take the first cell, the end of the middle row and the last cell; apps fill the rest.
        val total = m.sources.size + widgets.size
        val slots = MutableList<Any?>(total) { null }
        HiveGeometry.widgetSlots(total, widgets.size).forEachIndexed { i, at -> slots[at] = widgets[i] }
        val apps = m.sources.iterator()
        for (i in slots.indices) if (slots[i] == null && apps.hasNext()) slots[i] = apps.next()
        for (slot in slots) {
            val cell = when (slot) {
                is StageSource -> HexCell(context, slot, null).apply {
                    setOnClickListener { host.openSource(slot) }
                    setOnLongClickListener { host.sourceOptions(slot); true }
                }
                is HexCell.Widget -> HexCell(context, null, slot).apply {
                    setOnClickListener {
                        when (slot.kind) {
                            WidgetKind.UP_NEXT -> (model?.now?.takeIf { it.live } ?: model?.next?.firstOrNull())?.let { host.openProgram(it) }
                            WidgetKind.SCORES -> host.widgetClicked(WidgetKind.SCORES)
                            else -> Unit
                        }
                    }
                    if (slot.kind == WidgetKind.SCORES) setOnLongClickListener { host.widgetHeld(slot.kind); true }
                }
                else -> continue
            }
            cell.onFocused = { caption(it) }
            cells += cell
            addView(cell)
        }
        cells.firstOrNull { it.source != null }?.let { caption(it) }
        requestLayout()
    }

    // The diamond is a mark, not words, and the parts it joins are already translated strings.
    @SuppressLint("SetTextI18n")
    private fun caption(cell: HexCell) {
        val s = cell.source
        if (s != null) {
            host.sourceFocused(s)
            val p = host.programFor(s)
            val on = p?.let { if (it.live) context.getString(R.string.widget_live) else it.meta }?.takeIf { it.isNotBlank() }
            capEyebrow.text = Diamonds.prefix + (on?.let { "${s.label} · $it" } ?: s.label).uppercase(Locale.getDefault())
            capEyebrow.setTextColor(if (p?.live == true) AMBER else Accent.primary)
            capTitle.text = p?.title ?: s.label
        } else cell.widget?.let { wd ->
            val scores = model?.scores?.takeIf { wd.kind == WidgetKind.SCORES }
            capEyebrow.text = Diamonds.prefix + (scores?.eyebrow ?: wd.label).uppercase(Locale.getDefault())
            capEyebrow.setTextColor(if (scores?.live == true) AMBER else Accent.primary)
            capTitle.text = when (wd.kind) {
                WidgetKind.SCORES -> scores?.headline ?: wd.big
                WidgetKind.UP_NEXT -> model?.upNext?.headline ?: wd.big
                WidgetKind.CLOCK -> model?.clock?.lines?.firstOrNull() ?: wd.big
                else -> model?.stats?.headline ?: wd.big
            }
        }
    }

    override fun tick(m: StageModel) {
        super.tick(m)
        // The score cell steps through the games in place, like the clock: no rebuild.
        m.scores?.let { sc ->
            cells.firstOrNull { it.widget?.kind == WidgetKind.SCORES }?.let { cell ->
                val big = sc.short ?: "—"
                if (cell.widget?.big != big) { cell.widget?.big = big; cell.invalidate() }
                if (cell.isFocused) caption(cell)
            }
        }
        val time = m.clock?.headline ?: return
        cells.firstOrNull { it.widget?.kind == WidgetKind.CLOCK }?.let { cell ->
            if (cell.widget?.big != time) { cell.widget?.big = time; cell.invalidate() }
            if (cell.isFocused) caption(cell)
        }
    }

    override fun entry(): View? = cells.firstOrNull { it.isFocused } ?: cells.firstOrNull { it.source != null } ?: cells.firstOrNull()

    /** Left and Right along a row; Up and Down to the nearest cell in the row above or below, half a cell over. */
    override fun move(from: View?, direction: Int): Boolean {
        val i = cells.at(from)
        if (i < 0) { entry()?.requestFocus(); return true }
        val rows = HiveGeometry.rows(cells.size)
        // Off the top or the bottom of the comb: Home takes it (the top bar, or the rows below).
        val target = HiveGeometry.step(rows, i, direction) ?: return direction != View.FOCUS_UP && direction != View.FOCUS_DOWN
        cells.getOrNull(target)?.requestFocus()
        return true
    }

    override fun arrange(w: Int, h: Int) {
        val side = host.sideInset
        val top = host.topInset
        place(capEyebrow, side, top, w - side * 2, dpi(18))
        place(capTitle, side, top + dpi(22), w - side * 2, dpi(44))
        val rows = HiveGeometry.rows(cells.size)
        val areaTop = top + dpi(78)
        val areaH = h - areaTop - dpi(24)
        val r0 = HiveGeometry.radius(rows, w - side * 2, areaH)
        val centres = HiveGeometry.centres(rows, w / 2f, areaTop + areaH / 2f, r0)
        cells.forEachIndexed { i, cell ->
            val (cx, cy) = centres[i]
            val cw = (sqrt(3f) * r0).roundToInt()
            val ch = (2 * r0).roundToInt()
            place(cell, (cx - cw / 2f).roundToInt(), (cy - ch / 2f).roundToInt(), cw, ch)
        }
    }

    private fun clock(ms: Long): String = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(ms))
}

/** Where Hive's cells go: rows alternating long and short, centred, each offset half a cell. */
/** Tile widths for a row of sources that should fill the screen's width rather than scroll. */
internal object TileFit {
    /** The width of each of [n] tiles sharing [room] px with [gap] between them, kept within [min]..[max]. */
    fun width(n: Int, room: Int, gap: Int, min: Int, max: Int): Int =
        if (n <= 0) max else ((room - gap * (n - 1)) / n).coerceIn(min, max)
}

internal object HiveGeometry {
    /**
     * Cells per row for [n] cells. Neighbouring rows differ by one, so the cells interlock (two
     * rows of equal length would stack instead), and the rows come out as even as they can:
     * 13 is 4, 5, 4 and 14 is 5, 4, 5, never a full hive with one cell hanging under it.
     * The search keeps rows of three to five, then the fewest rows, at most five.
     */
    fun rows(n: Int): List<Int> {
        if (n <= 0) return emptyList()
        if (n <= 5) return listOf(n)
        var best: List<Int>? = null
        var bestScore = Int.MAX_VALUE
        val row = IntArray(5)
        fun score(k: Int): Int {
            var lo = 9; var hi = 0; var extremes = 0
            for (i in 0 until k) { lo = min(lo, row[i]); hi = max(hi, row[i]); if (row[i] > 5 || row[i] < 3) extremes++ }
            return (hi - lo) * 4 + k * 2 + extremes * 6
        }
        fun walk(k: Int, left: Int) {
            if (left == 0) {
                val sc = score(k)
                if (sc < bestScore) { bestScore = sc; best = row.take(k) }
                return
            }
            if (k == row.size) return
            for (len in 2..6) {
                if (len > left) break
                if (k > 0 && abs(len - row[k - 1]) != 1) continue
                row[k] = len
                walk(k + 1, left - len)
            }
        }
        walk(0, n)
        return best ?: listOf(n)
    }

    /**
     * Where [count] widget cells go among [total]: the first cell, the middle one, the last, and
     * the next free cell along whenever two would land on one.
     */
    fun widgetSlots(total: Int, count: Int): List<Int> {
        val out = ArrayList<Int>()
        // The fourth (Scores) sits at the end of the first row's worth.
        for (want in listOf(0, total / 2, total - 1, total / 4).take(count)) {
            var at = want.coerceIn(0, max(0, total - 1))
            while (at in out && out.size < total) at = (at + 1) % total
            if (total > 0) out += at
        }
        return out
    }

    /** The largest radius that fits [rows] into [w] × [h]. */
    fun radius(rows: List<Int>, w: Int, h: Int): Float {
        val widest = rows.maxOrNull() ?: 1
        val byW = w / (sqrt(3f) * (widest + 0.5f))
        val byH = h / (1.5f * rows.size + 0.5f)
        return min(byW, byH).coerceAtMost(w / 9f)
    }

    /**
     * The cell an arrow goes to from cell [index], or null at an edge. Rows are centred, so a
     * cell's place across is its column less half its row's length; Up and Down take the nearest,
     * the first of two equally near when going left-to-right reading order.
     */
    fun step(rows: List<Int>, index: Int, direction: Int): Int? {
        var start = 0
        var row = 0
        while (row < rows.size && index >= start + rows[row]) { start += rows[row]; row++ }
        if (row >= rows.size) return null
        val col = index - start
        fun across(r: Int, c: Int) = c - (rows[r] - 1) / 2f
        return when (direction) {
            View.FOCUS_LEFT -> if (col > 0) index - 1 else null
            View.FOCUS_RIGHT -> if (col < rows[row] - 1) index + 1 else null
            View.FOCUS_UP, View.FOCUS_DOWN -> {
                val to = row + if (direction == View.FOCUS_UP) -1 else 1
                if (to !in rows.indices) return null
                val x = across(row, col)
                val best = (0 until rows[to]).minByOrNull { abs(across(to, it) - x) } ?: return null
                rows.take(to).sum() + best
            }
            else -> null
        }
    }

    fun centres(rows: List<Int>, cx: Float, cy: Float, r: Float): List<Pair<Float, Float>> {
        val step = sqrt(3f) * r
        val out = ArrayList<Pair<Float, Float>>()
        rows.forEachIndexed { ri, n ->
            val y = cy + (ri - (rows.size - 1) / 2f) * r * 1.5f
            for (c in 0 until n) out += (cx + (c - (n - 1) / 2f) * step) to y
        }
        return out
    }
}

/** One honeycomb cell: an app or input (its art and name), or a widget (one large figure and its name). */
@SuppressLint("ViewConstructor")
internal class HexCell(context: Context, val source: StageSource?, val widget: Widget?) : View(context), HomeStage.Keyed {
    class Widget(var big: String, val label: String, val fill: Int, val kind: WidgetKind)

    private companion object {
        /** Rows' Transparent cards show the same faint fill in focus. */
        const val FOCUS_VEIL = 0x4D11161B
    }

    override val key get() = source?.key ?: "w:" + widget?.kind
    var onFocused: ((HexCell) -> Unit)? = null
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = HomeStage.mono(); letterSpacing = 0.15f; textAlign = Paint.Align.CENTER }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Type.outfit(context, 700); textAlign = Paint.Align.CENTER }
    private val rect = RectF()
    private val room = RectF()

    init {
        isFocusable = true
        isClickable = true
        isLongClickable = source != null
        contentDescription = source?.label ?: widget?.let { "${it.label}: ${it.big}" }
        // Card opacity is for apps: a widget cell stays whole.
        if (source != null) alpha = HomeStage.restAlpha
        setOnFocusChangeListener { _, has ->
            invalidate()
            translationZ = if (has) 8f else 0f
            focusLift(if (has) 1.14f else 1f, 180, alphaTo = if (has || source == null) 1f else HomeStage.restAlpha)
            if (has) onFocused?.invoke(this)
        }
    }

    /** A pointy-top hexagon filling the view, inset by [inset]. */
    private fun hex(inset: Float) {
        // A little under the cell: the honeycomb's seams.
        val r = height / 2f * 0.94f - inset
        val cx = width / 2f
        val cy = height / 2f
        path.reset()
        for (i in 0 until 6) {
            val a = Math.toRadians((30 + 60 * i).toDouble())
            val x = cx + r * cos(a).toFloat()
            val y = cy + r * sin(a).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
    }

    override fun onDraw(canvas: Canvas) {
        val focused = isFocused
        val stroke = context.dp(if (focused) 3f else 1.5f).toFloat()
        // Clear pack art: no cell, outline or fill, only the art over the name; focus glows.
        val clear = IconFx.floats(source?.art, HomeStage.plate)
        hex(stroke)
        if (!clear) {
            paint.style = Paint.Style.FILL
            // An app's cell follows Behind icons; with no plate, a faint fill marks the focused one.
            (widget?.fill ?: HomeStage.restFill() ?: if (focused) FOCUS_VEIL else null)?.let { paint.color = it; canvas.drawPath(path, paint) }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = stroke
            paint.color = if (focused) Accent.primary else HomeStage.SLATE_LINE
            canvas.drawPath(path, paint)
        }
        paint.style = Paint.Style.FILL
        val cx = width / 2f
        val cy = height / 2f
        val r = height / 2f
        label.textSize = r * 0.13f
        label.color = if (focused) Accent.primary else HomeStage.TEXT2
        if (widget != null) {
            big.textSize = r * 0.38f
            while (big.textSize > r * 0.15f && big.measureText(widget.big) > r * 1.35f) big.textSize *= 0.92f
            big.color = HomeStage.TEXT
            canvas.drawText(widget.big, cx, cy + big.textSize * 0.3f, big)
            canvas.drawText(widget.label.uppercase(Locale.getDefault()), cx, cy + r * 0.42f, label)
        } else if (source != null) {
            val box = r * 0.46f
            val bmp = source.art?.icon ?: source.art?.banner
            // The art takes the cell's width above the name.
            rect.set(cx - r * 0.66f, cy - r * 0.6f, cx + r * 0.66f, cy + r * 0.1f)
            if (clear) {
                room.set(rect)
                if (IconFx.drawn) room.set(0f, 0f, width.toFloat(), cy + r * 0.3f - label.textSize)
                canvas.drawFloating(this, source.art!!, rect, room, paint, focused)
            } else if (bmp != null) canvas.drawMark(source.art!!, rect, paint)
            else if (source.allApps) {
                paint.color = if (focused) Accent.primary else HomeStage.TEXT2
                val g = box / 3f
                val x0 = cx - box / 2
                val y0 = cy - r * 0.48f
                for (rr in 0 until 3) for (c in 0 until 3) canvas.drawRect(x0 + c * g + g * 0.18f, y0 + rr * g + g * 0.18f, x0 + (c + 1) * g - g * 0.18f, y0 + (rr + 1) * g - g * 0.18f, paint)
            } else if (source.glyph != null) canvas.drawGlyph(source.glyph, rect, Accent.primary, paint)
            else {
                paint.color = source.art?.tint ?: 0xFF30363D.toInt()
                canvas.drawRect(cx - box / 2, cy - r * 0.48f, cx + box / 2, cy - r * 0.48f + box, paint)
            }
            var text = source.label.uppercase(Locale.getDefault())
            val room = r * 1.45f
            if (label.measureText(text) > room) {
                while (text.length > 1 && label.measureText("$text…") > room) text = text.dropLast(1)
                text = "$text…"
            }
            canvas.drawText(text, cx, cy + r * 0.3f, label)
        }
        if (focused) {
            val d = r * 0.05f
            val y = cy + r * 0.52f
            path.reset(); path.moveTo(cx, y - d); path.lineTo(cx + d, y); path.lineTo(cx, y + d); path.lineTo(cx - d, y); path.close()
            paint.color = Diamonds.color
            canvas.drawPath(path, paint)
        }
    }
}

/** Text on an accent fill: near-black on a light accent (Core cyan), white on a dark one. */
internal fun inkOnAccent(): Int = if (android.graphics.Color.luminance(Accent.primary) > 0.35f) 0xFF05070A.toInt() else 0xFFFFFFFF.toInt()

/**
 * One gradient, made again only when its ends or colours change, so drawing a frame allocates
 * nothing. Colour arrays may be changed in place between draws: they are compared by content.
 */
internal class ShaderSlot {
    private var shader: Shader? = null
    private val key = FloatArray(4)
    private var colours = 0

    fun linear(x0: Float, y0: Float, x1: Float, y1: Float, colors: IntArray, stops: FloatArray?): Shader {
        val c = colors.contentHashCode()
        shader?.let { if (key[0] == x0 && key[1] == y0 && key[2] == x1 && key[3] == y1 && colours == c) return it }
        key[0] = x0; key[1] = y0; key[2] = x1; key[3] = y1; colours = c
        return LinearGradient(x0, y0, x1, y1, colors, stops, Shader.TileMode.CLAMP).also { shader = it }
    }

    fun radial(cx: Float, cy: Float, r: Float, colors: IntArray): Shader {
        val c = colors.contentHashCode()
        shader?.let { if (key[0] == cx && key[1] == cy && key[2] == r && key[3] == -1f && colours == c) return it }
        key[0] = cx; key[1] = cy; key[2] = r; key[3] = -1f; colours = c
        return android.graphics.RadialGradient(cx, cy, r, colors, null, Shader.TileMode.CLAMP).also { shader = it }
    }
}

/** How far left of NOW the newest watched or opened card sits at least: clear of the line and its label. */
private const val PAST_GAP_MS = 50 * 60_000L

/** Whether Control Room shows an HDMI input live in its monitor (Customise › Inputs). */
internal object InputPreview {
    /** The Control Rooms on screen, told when the setting changes; weak, so none is kept alive. */
    private val stages = java.util.Collections.newSetFromMap(java.util.WeakHashMap<ControlRoomStage, Boolean>())

    /** Set on the main thread (applySettings); a change reaches every Control Room at once. */
    @Volatile var on = true
        set(value) {
            if (field == value) return
            field = value
            stages.toList().forEach { it.previewSwitched() }
        }

    fun watch(stage: ControlRoomStage) { stages += stage }
    fun unwatch(stage: ControlRoomStage) { stages -= stage }
}
