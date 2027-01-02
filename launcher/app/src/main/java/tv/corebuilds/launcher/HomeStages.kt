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
    /** Its app is playing something now: a small play mark on its tile. */
    val playing: Boolean = false,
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
        val res = TvInputs.icon(input)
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
    /** The programme's picture; null until it has been fetched ([StageHost.loadArt]). */
    var art: Bitmap? = null,
    /** The app's own art, its logo drawn on the card when there is no programme picture. */
    val mark: CardArt? = null,
    /** What an app reports playing on this TV (true) or has paused (false); null for everything else. */
    val playing: Boolean? = null,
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
    /** Fetches [program]'s picture when it has none yet; it comes back through [HomeStage.artArrived]. */
    fun loadArt(program: StageProgram)
    /** OK on a widget cell that does its own thing (Scores). */
    fun widgetClicked(kind: WidgetKind) {}
    /** Hold OK on a widget cell: its settings (Scores). */
    fun widgetHeld(kind: WidgetKind) {}
    val topInset: Int
    val sideInset: Int
    /** Card size, for the layouts' app tiles: 1 is Standard. */
    val tileScale: Float
    /** The layout's own settings. */
    val look: StageLook
    /** The show to have a large picture of, behind everything when [full], else through [HomeStage.bigArrived]; null for none. */
    fun bigPicture(program: StageProgram?, full: Boolean) {}
}

/** A layout that takes the place of the rows. */
internal abstract class HomeStage(context: Context, protected val host: StageHost) : FrameLayout(context) {
    /** An HDMI input's picture is playing on Home: someone may be watching it. */
    open val livePlaying: Boolean get() = false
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
        shape = host.look.shape
        build(m)
        focusedKey?.let { key -> findKeyed(key)?.requestFocus() }
    }

    protected abstract fun build(m: StageModel)

    /** What has focus here, or had it last where the layout keeps that: what [findKeyed] finds again. */
    open fun placeKey(): String? = (findFocus() as? Keyed)?.key

    /**
     * The minute moved on but nothing else did: redraw only the time, without a rebuild, so focus
     * stays where it is. Layouts that show the time override this.
     */
    open fun tick(m: StageModel) { model = m }

    /** A picture asked for has been fetched: put in place where it is shown, without a rebuild. */
    open fun artArrived(uri: String, bitmap: Bitmap) {
        fun walk(g: ViewGroup) {
            for (i in 0 until g.childCount) when (val v = g.getChildAt(i)) {
                is ProgramCard -> if (v.program.item?.art == uri && v.program.art == null) { v.program.art = bitmap; v.artArrived() }
                is ProgramMonitor -> v.artArrived(uri, bitmap)
                is ViewGroup -> walk(v)
            }
        }
        walk(this)
    }

    /** The large picture [StageHost.bigPicture] was asked for. */
    open fun bigArrived(item: WatchItem, bitmap: Bitmap) {}

    /** Asks again for pictures still missing: a request is dropped when Home is rebuilt while it waits, or the network is down. */
    fun askForArt() {
        fun walk(g: ViewGroup) {
            for (i in 0 until g.childCount) when (val v = g.getChildAt(i)) {
                is ProgramCard -> if (v.program.art == null) host.loadArt(v.program)
                is ViewGroup -> walk(v)
            }
        }
        walk(this)
    }

    /** Where focus goes when Home comes back to this layout. */
    abstract fun entry(): View?

    /**
     * One arrow from [from]. Returns false when the arrow leaves the layout (Up off its top goes
     * to the top bar, Down off its bottom to the rows below when they are on); an arrow with
     * nowhere to go is kept (true) so focus never jumps away.
     */
    abstract fun move(from: View?, direction: Int): Boolean

    /** The focus mark on its way between two views here. */
    private val glide by lazy { FocusGlide(this) }
    internal val endNudge = EndNudge()
    /** A press is being handled: a bar of apps scrolls steadily to the next one rather than jumping. */
    protected var stepping = false
        private set

    /** One arrow, as [move], with its movement: the mark glides to the next view, and a row's end leans. */
    fun step(from: View?, direction: Int): Boolean {
        stepping = true
        val kept = try { move(from, direction) } finally { stepping = false }
        val to = findFocus()
        if (from == null || to == null) return kept
        if (to !== from) {
            endNudge.moved()
            // Full animations only: Light and Reduced keep the plain jump.
            if (Motion.full && from is GlideMark && from.marks && to is GlideMark && to.marks) glide.go(from, to, null) else glide.end()
        } else if (kept && (direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT)) endNudge.press(from, right = direction == View.FOCUS_RIGHT)
        return kept
    }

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

    internal fun findKeyed(key: String): View? {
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

        /** The layout's own Tile shape, set as it is built. */
        var shape = TileShape.CUT

        /** The outline of a tile, card or picture in the layout's shape; [cut] is the corner's size. */
        fun outline(p: Path, l: Float, t: Float, r: Float, b: Float, cut: Float) = when (shape) {
            TileShape.CUT -> cutPath(p, l, t, r, b, cut)
            TileShape.ROUND -> { p.reset(); p.addRoundRect(l, t, r, b, cut * 1.1f, cut * 1.1f, Path.Direction.CW) }
            TileShape.SQUARE -> { p.reset(); p.addRect(l, t, r, b, Path.Direction.CW) }
        }

        private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val markPath = Path()

        /** The mark of a tile or card that fills with the accent in focus: its outline while it travels, the fill as it lands. */
        fun travelling(canvas: Canvas, w: Float, h: Float, cut: Float, stroke: Float) {
            outline(markPath, stroke / 2f, stroke / 2f, w - stroke / 2f, h - stroke / 2f, cut)
            markPaint.strokeWidth = stroke
            markPaint.color = Accent.primary
            canvas.drawPath(markPath, markPaint)
        }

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
    class Info(val rect: android.graphics.Rect, val color: Int?, val filled: Boolean = false, val vivid: Int? = null, val badge: Boolean = false)

    private val known = java.util.WeakHashMap<Bitmap, Info>()

    fun of(bitmap: Bitmap): Info = synchronized(known) {
        known.getOrPut(bitmap) { find(bitmap) }
    }

    /** [to] is the same picture as [from], somewhere else: what is known of one holds for the other. */
    fun carry(from: Bitmap, to: Bitmap) = synchronized(known) { known[from]?.let { known[to] = it }; Unit }

    /**
     * True when [bitmap] is a logo on a clear ground whose main colour would hardly show on [ground].
     * A picture that fills its own box, such as a banner with its own background, shows on any
     * ground: drawing it in one ink would leave a solid block (Android TV's Live TV banner went black).
     */
    fun lostOn(bitmap: Bitmap, ground: Int): Boolean {
        val info = of(bitmap)
        if (info.filled || info.badge) return false
        val c = info.color ?: return false
        return Palette.contrast(c or 0xFF000000.toInt(), ground or 0xFF000000.toInt()) < LOST_CONTRAST
    }

    const val LOST_CONTRAST = 1.8

    private const val SOLID = 0.6f

    /**
     * True for a letter or mark on a solid disc or cut square of its own: in one ink it would be a
     * black blob with the letter gone. A plain disc has nothing inside to lose, and is inked.
     */
    private fun badge(px: IntArray, solid: Float, main: Int?): Boolean {
        if (solid < SOLID || solid >= FILLED || main == null) return false
        val step = maxOf(1, px.size / 1024)
        var seen = 0; var apart = 0
        var i = step / 2
        while (i < px.size) {
            val p = px[i]
            if ((p ushr 24) > 200) { seen++; if (Palette.contrast(p or 0xFF000000.toInt(), main) >= 1.5) apart++ }
            i += step
        }
        return seen > 0 && apart >= seen * 0.04f
    }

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
        val solid = if (b.hasAlpha()) solidShare(px, b.width, rect.left, rect.top, rect.right, rect.bottom) else 1f
        val main = mainColor(px)
        return Info(rect, main, solid >= FILLED, vividColor(px), badge(px, solid, main))
    }

    /** True when nearly every pixel in the box (left, top, right, bottom) is opaque: a picture with its own ground, not a logo on a clear one. */
    internal fun filled(px: IntArray, w: Int, left: Int, top: Int, right: Int, bottom: Int): Boolean =
        solidShare(px, w, left, top, right, bottom) >= FILLED

    /** The share of the box's pixels that are opaque. */
    private fun solidShare(px: IntArray, w: Int, left: Int, top: Int, right: Int, bottom: Int): Float {
        val area = (right - left).toLong() * (bottom - top)
        if (area <= 0) return 0f
        val step = maxOf(1, kotlin.math.sqrt(area / 4096.0).toInt())
        var seen = 0; var solid = 0
        var y = top
        while (y < bottom) {
            var x = left
            while (x < right) { seen++; if ((px[y * w + x] ushr 24) > 200) solid++; x += step }
            y += step
        }
        return solid.toFloat() / seen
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
 * A source button: hex-cut, its art over its name, with a number in the corner when it has one.
 */
@SuppressLint("ViewConstructor")
internal class SourceTile(context: Context, val source: StageSource, private val number: Int?, private val banner: Boolean = false, names: Boolean = true) : View(context), HomeStage.Keyed, GlideMark {
    override val key get() = source.key
    /** Control Room › Names under icons, off: a wide picture carries the app's name itself; a square icon, an input and All apps keep theirs. */
    val named = names || source.art?.banner == null
    /** The strip under a banner tile's art: its name, or only the frame. */
    private val strip = if (named) BannerBus.LABEL_DP else BannerBus.FRAME_DP
    private val path = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val art = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val label = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Type.outfit(context, 500) }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Type.outfit(context, 500) }
    private val artRect = RectF()
    private val clip = Path()
    private val markBox = RectF()
    private val numberBox = android.graphics.Rect()

    init {
        isFocusable = true
        isClickable = true
        isLongClickable = true
        contentDescription = source.label
        alpha = HomeStage.restAlpha
        setOnFocusChangeListener { _, has -> invalidate(); lift(has) }
    }

    override val marks get() = true
    override var markAway = false
        set(v) { if (field != v) { field = v; invalidate() } }
    /** While [LaunchMotion.picture] draws this tile: its art alone, with no glow, number or name. */
    var bare = false

    /** The part of the tile its art sits in, centred: what grows when the app opens. */
    fun artWindow(): RectF {
        val w = width.toFloat()
        val h = height.toFloat()
        val d = context.dp(1).toFloat()
        if (banner) return RectF(BannerBus.FRAME_DP * d, BannerBus.FRAME_DP * d, w - BannerBus.FRAME_DP * d, h - strip * d)
        label.textSize = h * 0.19f
        val pad = h * 0.12f
        return RectF(0f, 0f, w, pad + (h - pad - label.descent() * 0.6f + label.ascent() - h * 0.05f))
    }
    private val glowing get() = isFocused && !bare
    /** In focus, with the mark arrived: filled with the accent, or underlined. */
    private val lit get() = isFocused && !markAway

    override fun drawMark(canvas: Canvas, w: Float, h: Float) {
        val d = context.dp(1).toFloat()
        // Clear pack art has no tile: its mark is the line under it.
        if (IconFx.floats(source.art, HomeStage.plate)) { fill.color = Accent.primary; canvas.drawRect(10 * d, h - 3 * d, w - 10 * d, h, fill) }
        else HomeStage.travelling(canvas, w, h, min(10 * d, w * if (banner) 0.08f else 0.12f), 3 * d)
    }

    /** The focus lift, and Card opacity: see-through at rest, whole in focus. */
    fun lift(has: Boolean) = focusLift(if (has) 1.06f else 1f, 160, alphaTo = if (has) 1f else HomeStage.restAlpha)

    private fun drawBanner(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val focused = lit
        val d = context.dp(1).toFloat()
        val art = source.art
        // Clear pack art: no tile, frame or ground, only the art; focus is the lift and a glow.
        val clear = IconFx.floats(art, HomeStage.plate)
        HomeStage.outline(path, 0f, 0f, w, h, min(10 * d, w * 0.08f))
        if (!clear) (if (focused) Accent.primary else HomeStage.restFill())?.let { fill.color = it; canvas.drawPath(path, fill) }
        val ink = when {
            clear -> if (focused) Accent.primary else 0xFFC9D1D9.toInt()
            focused -> inkOnAccent()
            else -> 0xFFC9D1D9.toInt()
        }
        val frame = BannerBus.FRAME_DP * d
        val labelH = strip * d
        artRect.set(frame, frame, w - frame, h - labelH)
        val saved = canvas.save()
        HomeStage.outline(clip, artRect.left, artRect.top, artRect.right, artRect.bottom, min(8 * d, artRect.width() * 0.07f))
        if (!bare) canvas.clipPath(clip)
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
            clear -> { markBox.set(artRect); markBox.inset(artRect.width() * 0.04f, artRect.height() * 0.06f); if (number != null) markBox.top = max(markBox.top, NUMBER_CLEAR_DP * d); canvas.drawFloating(this, art!!, markBox, artRect, this.art, glowing, balance = ban == null) }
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
        number?.takeIf { !bare && !clear }?.let {
            val t = it.toString()
            small.textSize = 11 * d
            val tw = small.measureText(t)
            val tabR = artRect.right - 4 * d
            fill.color = TAB_GROUND
            canvas.drawRoundRect(tabR - tw - 10 * d, artRect.top + 4 * d, tabR, artRect.top + 4 * d + small.textSize + 7 * d, 4 * d, 4 * d, fill)
            small.color = 0xFFE6EDF3.toInt()
            canvas.drawText(t, tabR - tw - 5 * d, artRect.top + 4 * d + small.textSize + 2 * d, small)
        }
        // With no name to sit beside, the play mark has a tab of its own, under the number's.
        if (!named && source.playing && !bare) {
            val side = 9 * d
            val right = artRect.right - 4 * d
            val bottom = artRect.bottom - 4 * d
            fill.color = TAB_GROUND
            canvas.drawRoundRect(right - side - 9 * d, bottom - side - 7 * d, right, bottom, 4 * d, 4 * d, fill)
            drawPlay(canvas, right - side - 4 * d, bottom - (side + 7 * d) / 2f, side, Accent.primary)
        }
        canvas.restoreToCount(saved)
        if (bare) return
        // Clear art has no picture to put a tab on, and a tall logo reaches where the tab goes: the
        // number stands in the tile's very corner instead, over the art's space.
        if (clear) number?.let {
            val t = it.toString()
            small.textSize = 11 * d
            small.color = 0xFFE6EDF3.toInt()
            small.getTextBounds(t, 0, t.length, numberBox)
            canvas.drawText(t, w - 5 * d - small.measureText(t), 0.5f * d - numberBox.top, small)
        }
        if (!named) { if (clear && focused) drawMark(canvas, w, h); return }
        label.textSize = labelH * 0.5f
        label.color = ink
        val inset = 8 * d
        val play = if (source.playing) labelH * 0.34f else 0f
        val room = w - inset * 2 - if (play > 0f) play + 6 * d else 0f
        val mid = h - labelH / 2f
        canvas.drawText(cutShort(source.label, label, room), inset, mid - (label.ascent() + label.descent()) / 2f, label)
        if (play > 0f) drawPlay(canvas, w - inset - play, mid, play, if (focused && !clear) ink else Accent.primary)
        if (clear && focused) drawMark(canvas, w, h)
    }

    /** A small play triangle, [side] tall, its left edge at [x]: this app is playing. */
    private fun drawPlay(canvas: Canvas, x: Float, cy: Float, side: Float, colour: Int) {
        path.reset()
        path.moveTo(x, cy - side / 2f); path.lineTo(x + side * 0.86f, cy); path.lineTo(x, cy + side / 2f); path.close()
        fill.color = colour
        canvas.drawPath(path, fill)
    }

    private companion object {
        /** Behind a logo with no banner of its own, and round a banner that does not fill 16:9. */
        const val BANNER_GROUND = 0xFF0B0F14.toInt()
        /** The number's tab over the art. */
        const val TAB_GROUND = 0xCC07090C.toInt()
        /** Where clear art starts under its number: 11 dp figures are 8 dp tall. */
        const val NUMBER_CLEAR_DP = 9.5f
    }

    override fun onDraw(canvas: Canvas) {
        if (banner) { drawBanner(canvas); return }
        val w = width.toFloat()
        val h = height.toFloat()
        val focused = lit
        val clear = IconFx.floats(source.art, HomeStage.plate)
        HomeStage.outline(path, 0f, 0f, w, h, min(context.dp(10).toFloat(), w * 0.12f))
        if (!clear) (if (focused) Accent.primary else HomeStage.restFill())?.let { fill.color = it; canvas.drawPath(path, fill) }
        val ink = when {
            clear -> if (focused) Accent.primary else 0xFFC9D1D9.toInt()
            focused -> inkOnAccent()
            else -> 0xFFC9D1D9.toInt()
        }
        // The art over the name, both centred: a name keeps the whole width however narrow the tile.
        val pad = h * 0.12f
        label.textSize = h * 0.19f
        label.color = ink
        val play = if (source.playing) label.textSize * 0.62f else 0f
        val nameY = h - pad - label.descent() * 0.6f
        artRect.set(pad, pad, w - pad, nameY + label.ascent() - h * 0.05f)
        val bmp = source.art?.mark()
        if (clear) {
            // The soft light keeps to the art's own space; an effect may use the tile's edges too.
            markBox.set(artRect)
            if (IconFx.drawn) markBox.set(0f, 0f, w, artRect.bottom)
            canvas.drawFloating(this, source.art!!, artRect, markBox, art, glowing)
        } else if (bmp != null) canvas.drawMark(source.art!!, artRect, art, onAccent = focused)
        else if (source.allApps) {
            // All apps: a 3 × 3 grid of small squares in the label's colour.
            fill.color = ink
            val g = artRect.height() * 0.8f / 3f
            val x0 = artRect.centerX() - g * 1.5f
            val y0 = artRect.centerY() - g * 1.5f
            for (r in 0 until 3) for (c in 0 until 3) canvas.drawRect(x0 + c * g + g * 0.18f, y0 + r * g + g * 0.18f, x0 + (c + 1) * g - g * 0.18f, y0 + (r + 1) * g - g * 0.18f, fill)
        } else if (source.glyph != null) canvas.drawGlyph(source.glyph, artRect, if (focused) ink else Accent.primary, art)
        else {
            fill.color = source.art?.tint ?: 0xFF30363D.toInt()
            val half = artRect.height() * 0.4f
            canvas.drawRect(artRect.centerX() - half, artRect.centerY() - half, artRect.centerX() + half, artRect.centerY() + half, fill)
        }
        if (bare) return
        number?.let {
            small.textSize = h * 0.13f
            small.color = if (focused) ink else HomeStage.TEXT2
            val t = it.toString()
            canvas.drawText(t, w - pad - small.measureText(t), pad + small.textSize, small)
        }
        val gap = if (play > 0f) play + context.dp(5) else 0f
        val text = cutShort(source.label, label, w - pad * 1.4f - gap)
        val x = (w - label.measureText(text) - gap) / 2f
        if (play > 0f) drawPlay(canvas, x, nameY + (label.ascent() + label.descent()) / 2f, play, if (focused && !clear) ink else Accent.primary)
        canvas.drawText(text, x + gap, nameY, label)
        if (clear && focused) drawMark(canvas, w, h)
    }
}

/** Now Line's app tiles, at Card size Standard. */
private const val DOCK_DP = 66

/**
 * The banner bus's tile, drawn by [SourceTile] with banner = true: the source's 16:9 art (the
 * Artwork setting's banner, Core Builds banners included) in a hex-cut window over the name, the
 * number on a dark tab in the art's corner. A logo with no banner of its own sits centred on the
 * dark ground; All apps and HDMI inputs keep their marks.
 */
internal object BannerBus {
    const val MIN_DP = 120
    /** Four tiles fill a 960 dp screen between its margins. */
    const val MAX_DP = 210
    /** Under Control Room's Wide picture, where the cards need a row of their own. */
    const val WIDE_MAX_DP = 170
    const val GAP_DP = 10
    /** The name's strip under the art. */
    const val LABEL_DP = 26
    /** The frame round the art: the accent shows through it in focus. */
    const val FRAME_DP = 3

    /** A tile [tileW] px wide: 16:9 art inside the frame, and the name's strip under it. */
    fun height(tileW: Int, frame: Int, label: Int): Int = (tileW - frame * 2) * 9 / 16 + frame + label
}

/** What a layout says about a programme, in plain words: when it is on, whose it is, and one line for the large picture. */
internal object StageWords {
    fun clock(context: Context, ms: Long): String = CoreTime.format(context).format(java.util.Date(ms))

    private fun left(context: Context, p: StageProgram): String? =
        p.item?.takeIf { p.progress in 0f..1f && it.remainingMs > 0 }?.let { context.getString(R.string.watch_left, ((it.remainingMs + 59_999) / 60_000).toInt()) }

    /** The short line over a card's title: "Live", "Starts 9:15", "31 min left", "Playing now", "Opened". */
    fun cue(context: Context, p: StageProgram, nowMs: Long): String? = when {
        p.playing != null -> context.getString(if (p.playing) R.string.stage_playing else R.string.stage_paused)
        p.live -> context.getString(R.string.stage_live)
        p.item == null -> p.eyebrow
        p.timeMs > nowMs -> if (sameDay(p.timeMs, nowMs)) context.getString(R.string.stage_starts, clock(context, p.timeMs)) else p.meta
        else -> left(context, p)
    }

    /** The line under a card's title: the app, with the episode or the artist when there is one. */
    fun detail(p: StageProgram, nowMs: Long): String = when {
        p.playing != null -> joined(p.eyebrow, p.meta)
        p.item == null -> p.meta
        p.live || p.timeMs > nowMs -> p.eyebrow
        else -> joined(p.eyebrow, p.meta)
    }

    /** The line under the title on the large picture, which names the app above it. */
    fun line(context: Context, p: StageProgram, nowMs: Long): String = when {
        p.playing != null -> joined(cue(context, p, nowMs), p.meta)
        p.live -> {
            val ago = (nowMs - (p.item?.startMs ?: 0L)) / 60_000L
            when {
                p.item == null || p.item.startMs <= 0L || ago < 1 -> context.getString(R.string.stage_live)
                ago < 60 -> context.getString(R.string.stage_started_ago, ago.toInt())
                else -> context.getString(R.string.stage_started_at, clock(context, p.item.startMs))
            }
        }
        p.item == null -> p.meta
        p.timeMs > nowMs -> cue(context, p, nowMs).orEmpty()
        else -> joined(p.meta, left(context, p))
    }

    private fun sameDay(a: Long, b: Long): Boolean {
        val x = java.util.Calendar.getInstance().apply { timeInMillis = a }
        val y = java.util.Calendar.getInstance().apply { timeInMillis = b }
        return x.get(java.util.Calendar.DAY_OF_YEAR) == y.get(java.util.Calendar.DAY_OF_YEAR) && x.get(java.util.Calendar.YEAR) == y.get(java.util.Calendar.YEAR)
    }

    fun greeting(context: Context, nowMs: Long): String {
        val hour = java.util.Calendar.getInstance().apply { timeInMillis = nowMs }.get(java.util.Calendar.HOUR_OF_DAY)
        return context.getString(when (hour) { in 5..11 -> R.string.stage_good_morning; in 12..17 -> R.string.stage_good_afternoon; else -> R.string.stage_good_evening })
    }

    private fun joined(vararg parts: String?) = parts.filterNot { it.isNullOrBlank() }.joinToString(" · ")
}

/**
 * A programme card: its picture, when it is on, its title and whose it is. The picture is beside the
 * words, or above them when [stacked]. A programme with no picture shows its app's logo in its place.
 */
@SuppressLint("ViewConstructor")
internal class ProgramCard(context: Context, val program: StageProgram, cue: String?, detail: String = program.meta,
    private val dimmed: Boolean = false, private val stacked: Boolean = false) : LinearLayout(context), HomeStage.Keyed, GlideMark {
    override val key get() = "p:" + program.title + ":" + program.packageName
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val picture = RectF()
    private val markBox = RectF()
    private val clip = Path()
    private val pictured = program.art != null || program.mark != null || program.item?.art != null
    private val cueText = context.text(cue.orEmpty(), 12f, HomeStage.AMBER, weight = 500)
    private val title = context.text(program.title, 15f, HomeStage.TEXT, weight = 600, maxLines = 2)
    private val detailText = context.text(detail, 12f, HomeStage.TEXT2)

    init {
        orientation = VERTICAL
        gravity = if (stacked) Gravity.TOP else Gravity.CENTER_VERTICAL
        isFocusable = true
        isClickable = true
        setWillNotDraw(false)
        for (t in listOf(cueText, title, detailText)) {
            t.ellipsize = android.text.TextUtils.TruncateAt.END
            if (t.text.isNotBlank()) addView(t, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        alpha = if (dimmed) DIMMED else 1f
        contentDescription = listOfNotNull(cue, program.title, detail).filter { it.isNotBlank() }.joinToString(". ")
        setOnFocusChangeListener { _, has ->
            relight()
            focusLift(if (has) 1.04f else 1f, 160, alphaTo = if (has || !dimmed) 1f else DIMMED)
        }
    }

    override val marks get() = true
    override var markAway = false
        set(v) { if (field != v) { field = v; relight() } }
    private val lit get() = isFocused && !markAway

    private fun relight() {
        val ink = inkOnAccent()
        cueText.setTextColor(if (lit) ink else HomeStage.AMBER)
        title.setTextColor(if (lit) ink else HomeStage.TEXT)
        detailText.setTextColor(if (lit) ink else HomeStage.TEXT2)
        invalidate()
    }

    override fun drawMark(canvas: Canvas, w: Float, h: Float) =
        HomeStage.travelling(canvas, w, h, min(context.dp(10).toFloat(), h * 0.2f), context.dp(3).toFloat())

    /** The programme's picture has arrived. */
    fun artArrived() = invalidate()

    /** The most [lines] lines of [v] can take, so what is kept is never cut through. */
    private fun need(v: TextView, lines: Int): Int = v.paint.fontMetricsInt.let { (it.bottom - it.top) * lines }

    /**
     * Sized by the layout, which can leave less than every line needs: the last line goes first,
     * then the title's second, then the first. Decided from the font, not by trying: changing a
     * view on every measure would ask for another one, for ever.
     */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY && h > 0 && w > 0) {
            val inset = context.dp(if (stacked) 6 else 7)
            val side = context.dp(11)
            var left = side
            var top = 0
            picture.setEmpty()
            if (pictured && stacked) {
                val ph = (w - inset * 2) * 9 / 16
                if (h - ph - inset >= need(title, 1)) { picture.set(inset.toFloat(), inset.toFloat(), (w - inset).toFloat(), (inset + ph).toFloat()); top = inset + ph + context.dp(4) }
            } else if (pictured && w >= context.dp(180)) {
                val ph = h - inset * 2
                val pw = min(ph * 16 / 9, (w * 0.4f).roundToInt())
                // Two cards to the column are tall: the picture stays a picture, not a strip.
                val shownH = min(ph, pw * 3 / 4)
                val y = (h - shownH) / 2
                picture.set(inset.toFloat(), y.toFloat(), (inset + pw).toFloat(), (y + shownH).toFloat())
                left = inset + pw + side
            }
            val room = h - top - context.dp(4)
            val wraps = title.paint.measureText(program.title) > w - left - side
            var lines = if (wraps) 2 else 1
            var showCue = cueText.parent != null
            var showDetail = detailText.parent != null
            fun total() = need(title, lines) + (if (showCue) need(cueText, 1) else 0) + if (showDetail) need(detailText, 1) else 0
            if (total() > room) showDetail = false
            if (total() > room) lines = 1
            if (total() > room) showCue = false
            if (title.maxLines != lines) title.maxLines = lines
            val cueAt = if (showCue) VISIBLE else GONE
            val detailAt = if (showDetail) VISIBLE else GONE
            if (cueText.visibility != cueAt) cueText.visibility = cueAt
            if (detailText.visibility != detailAt) detailText.visibility = detailAt
            if (paddingLeft != left || paddingTop != top || paddingRight != side) setPadding(left, top, side, 0)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        HomeStage.outline(path, 0f, 0f, w, h, min(context.dp(10).toFloat(), h * 0.2f))
        paint.color = if (lit) Accent.primary else HomeStage.SLATE
        canvas.drawPath(path, paint)
        if (picture.isEmpty) return
        val r = context.dp(4).toFloat()
        val saved = canvas.save()
        clip.rewind()
        clip.addRoundRect(picture, r, r, Path.Direction.CW)
        canvas.clipPath(clip)
        paint.color = 0xFF0B0F14.toInt()
        canvas.drawRect(picture, paint)
        paint.color = -1
        val art = program.art
        if (art != null) canvas.drawCover(art, picture, paint)
        else program.mark?.let {
            val banner = it.banner
            // A banner with its own ground fills the picture's place; a logo is fitted in it.
            if (banner != null && ArtBounds.of(banner).filled) canvas.drawCover(banner, picture, paint)
            else {
                markBox.set(picture)
                markBox.inset(picture.width() * 0.12f, picture.height() * 0.16f)
                canvas.drawMark(it, markBox, paint)
            }
        }
        if (program.progress in 0f..1f) {
            val pad = context.dp(6).toFloat()
            val y = picture.bottom - context.dp(7)
            val end = picture.right - pad
            paint.color = 0x99000000.toInt()
            canvas.drawRect(picture.left, y - context.dp(4), picture.right, picture.bottom, paint)
            paint.color = 0x66FFFFFF
            canvas.drawRect(picture.left + pad, y, end, y + context.dp(3), paint)
            paint.color = Accent.primary
            canvas.drawRect(picture.left + pad, y, picture.left + pad + (end - picture.left - pad) * program.progress, y + context.dp(3), paint)
        }
        canvas.restoreToCount(saved)
    }

    private companion object { const val DIMMED = 0.72f }
}

/** A row of source tiles that scrolls sideways when there are more than fit, and keeps the focused one in view. */
private class SourceBus(context: Context, private val stepping: () -> Boolean) : HorizontalScrollView(context) {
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

    private val spring = ScrollSpring(this, vertical = false) {}

    /** The apps are about to be made again: the scroll stays where it is. */
    fun clear() {
        spring.stop()
        strip.removeAllViews()
    }

    /** Android jumps to the focused child. For a press the bar glides there instead, from wherever it is on its way to. */
    override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect): Int {
        if (!stepping() || Motion.off || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
            spring.stop()
            return super.computeScrollDeltaToGetChildRectOnScreen(rect)
        }
        val at = if (spring.running) spring.target else scrollX
        val left = rect.left - strip.paddingLeft
        val right = rect.right + strip.paddingRight
        val to = when {
            left < at -> left
            right > at + width -> right - width
            else -> return 0
        }
        spring.go(to.coerceIn(0, max(0, strip.width - width)), step = rect.width())
        return 0
    }

    val tiles: List<SourceTile> get() = (0 until strip.childCount).mapNotNull { strip.getChildAt(it) as? SourceTile }

    /** Adds [tile] with [gap] after the one before it: none after the last, or a full row would scroll by one gap. */
    fun add(tile: SourceTile, w: Int, h: Int, gap: Int) =
        strip.addView(tile, LinearLayout.LayoutParams(w, h).apply { if (strip.childCount > 0) marginStart = gap })
}

// ---------------------------------------------------------------- A · Control Room

/**
 * Home as a control room. A large hex-cut picture shows what the app in focus has on; beside it
 * are up to three programmes to go on with; the apps and inputs run along the bottom. With nothing
 * to go on with, the picture takes the full width and greets you.
 */
@SuppressLint("ViewConstructor")
internal class ControlRoomStage(context: Context, host: StageHost) : HomeStage(context, host) {
    override val layout = HomeLayout.CONTROL_ROOM
    private val monitor = ProgramMonitor(context)
    private val preview = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
    private val bus = SourceBus(context) { stepping }

    init {
        addView(monitor)
        addView(preview)
        addView(bus)
        bus.strip.setPadding(dpi(6), dpi(6), dpi(6), 0)
    }

    /** The bus's tile height: banner tiles, sized by how many sources share the width. */
    private var tileH = BannerBus.height(dpi(BannerBus.MAX_DP), dpi(BannerBus.FRAME_DP), dpi(BannerBus.LABEL_DP))

    private var look = StageLook()
    /** Nothing to go on with from any app, whatever Up next is set to. */
    private var nothing = false

    override fun build(m: StageModel) {
        look = host.look
        monitor.full = look.arrange == Arrange.FULL
        bus.clear()
        // Few sources get wider tiles; many get narrower ones before they have to scroll.
        val screenW = if (width > 0) width else resources.displayMetrics.widthPixels
        val tileW = TileFit.width(m.sources.size, screenW - host.sideInset * 2, dpi(BannerBus.GAP_DP), dpi(BannerBus.MIN_DP),
            dpi(if (look.arrange == Arrange.WIDE) BannerBus.WIDE_MAX_DP else BannerBus.MAX_DP))
            .let { (it * host.tileScale).roundToInt() }
        // Without names the bar is lower; a tile that keeps its name makes room for it inside.
        tileH = BannerBus.height(tileW, dpi(BannerBus.FRAME_DP), dpi(if (look.names) BannerBus.LABEL_DP else BannerBus.FRAME_DP))
        m.sources.forEachIndexed { i, s ->
            val tile = SourceTile(context, s, if (look.numbers) i + 1 else null, banner = true, names = look.names)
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
            bus.add(tile, tileW, tileH, dpi(BannerBus.GAP_DP))
        }
        preview.removeAllViews()
        val programmes = listOfNotNull(m.next.firstOrNull()) + m.past.takeLast(1).reversed() + m.next.drop(1)
        // Room left over: the apps last opened from Home, so the column is never empty on a TV whose apps share nothing.
        val all = programmes + (if (look.opened) m.opened.filter { o -> programmes.none { it.packageName == o.packageName } } else emptyList())
        nothing = all.isEmpty()
        // Over a full picture the lines share the height with the title: large app tiles leave room for fewer.
        val screenH = if (height > 0) height else resources.displayMetrics.heightPixels
        val lines = (screenH - host.topInset - dpi(56) - tileH - dpi(WORDS_DP)) / dpi(NextLine.HEIGHT_DP)
        val shown = all.take(if (look.arrange == Arrange.FULL) min(look.next, max(0, lines)) else look.next)
        preview.orientation = if (look.arrange == Arrange.WIDE) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        for (p in shown) {
            val cue = StageWords.cue(context, p, m.nowMs)
            val card = if (look.arrange == Arrange.FULL) NextLine(context, p, cue) else ProgramCard(context, p, cue, StageWords.detail(p, m.nowMs))
            card.setOnClickListener { host.openProgram(p) }
            card.onFocusChangeListener.let { inner ->
                card.setOnFocusChangeListener { v, has -> inner?.onFocusChange(v, has); if (has) show(p) }
            }
            preview.addView(card)
            host.loadArt(p)
        }
        preview.visibility = if (shown.isEmpty()) GONE else VISIBLE
        // What has focus keeps the picture; before anything has, the first app.
        (bus.tiles.firstOrNull { it.isFocused } ?: lastTile?.let { old -> bus.tiles.firstOrNull { it.key == old.key } } ?: bus.tiles.firstOrNull())
            ?.let { lastTile = it; show(it.source) }
            ?: monitor.show(ProgramMonitor.Face(null, context.getString(R.string.info_empty_title), ""))
        requestLayout()
    }

    /**
     * The HDMI input in focus, live in the Program monitor: Android's TV view tuned to the
     * input's passthrough channel, after the focus has rested a moment so moving along the
     * bus does not switch the TV's input on every step. Gone as soon as focus leaves it, Home
     * is hidden or stopped (another app in front, the screen off) or Live input preview is
     * switched off: a tuned view keeps the TV's input busy for as long as it lives.
     */
    private var live: android.media.tv.TvView? = null
    override val livePlaying get() = live != null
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
        val now = System.currentTimeMillis()
        val p = if (look.art) host.programFor(s) else null
        val mark = s.art?.banner ?: s.art?.icon ?: s.glyph?.let { InputMarks.tinted(it, Accent.primary) }
        monitor.show(when {
            p != null -> { host.loadArt(p); face(p, now, mark, s.art?.tint) }
            s.input != null -> ProgramMonitor.Face(TvInputs.portLabel(s.input).takeIf { it != s.label } ?: context.getString(R.string.stage_input), s.label,
                context.getString(R.string.stage_ok_to_switch), mark = mark, tint = s.art?.tint)
            // Nothing to go on with anywhere: a greeting, with the logo of the app in focus.
            nothing && s.input == null && !s.allApps -> ProgramMonitor.Face(null, StageWords.greeting(context, now), context.getString(R.string.stage_pick_an_app), mark = mark, tint = s.art?.tint)
            else -> ProgramMonitor.Face(null, s.label, context.getString(R.string.stage_ok_to_open), mark = mark, tint = s.art?.tint)
        })
        large(p)
        host.sourceFocused(s)
    }

    /** Wide and Full picture are too big for a card's artwork: the show's large one is asked for. */
    private fun large(p: StageProgram?) =
        host.bigPicture(p.takeIf { look.arrange == Arrange.FULL || look.arrange == Arrange.WIDE && !Performance.light }, look.arrange == Arrange.FULL)

    override fun bigArrived(item: WatchItem, bitmap: Bitmap) = monitor.bigArrived(item, bitmap)

    /** A card beside the picture has focus: the picture shows its programme. */
    private fun show(p: StageProgram) {
        monitor.show(face(p, System.currentTimeMillis(), p.mark?.let { it.banner ?: it.icon }, p.mark?.tint))
        large(p)
    }

    private fun face(p: StageProgram, now: Long, mark: Bitmap?, tint: Int?) =
        ProgramMonitor.Face(p.eyebrow, p.title, StageWords.line(context, p, now), p, mark, tint, p.live)

    private var lastTile: SourceTile? = null

    override fun entry(): View? = bus.tiles.firstOrNull { it.isFocused } ?: lastTile?.takeIf { it.parent != null } ?: bus.tiles.firstOrNull()

    override fun placeKey(): String? = super.placeKey() ?: lastTile?.key

    private val previewCards: List<View> get() = (0 until preview.childCount).map { preview.getChildAt(it) }

    override fun move(from: View?, direction: Int): Boolean {
        val tiles = bus.tiles
        val cards = previewCards
        val t = tiles.at(from)
        val c = cards.at(from)
        if (t < 0 && c < 0) { entry()?.requestFocus(); return true }
        val column = look.arrange != Arrange.WIDE
        val to = if (t >= 0) StageMoves.fromBar(direction, look.barTop, cards.isNotEmpty())
        else StageMoves.fromCard(direction, look.barTop, column, c, cards.size, when (look.arrange) {
            Arrange.LEFT -> View.FOCUS_LEFT
            Arrange.RIGHT -> View.FOCUS_RIGHT
            else -> null
        })
        when (to) {
            StageMoves.To.PREVIOUS -> (if (t >= 0) tiles.getOrNull(t - 1) else cards.getOrNull(c - 1))?.requestFocus()
            StageMoves.To.NEXT -> (if (t >= 0) tiles.getOrNull(t + 1) else cards.getOrNull(c + 1))?.requestFocus()
            StageMoves.To.BAR -> entry()?.requestFocus()
            // Into a column by its nearer end, into a row by the card above or below.
            StageMoves.To.CARDS -> (if (!column) nearestX(tiles[t], cards) else if (look.barTop) cards.first() else cards.last())?.requestFocus()
            StageMoves.To.STAY -> Unit
            StageMoves.To.LEAVE -> return false
        }
        return true
    }

    override fun arrange(w: Int, h: Int) {
        val side = host.sideInset
        val room = w - side * 2
        val barY = if (look.barTop) host.topInset else h - dpi(28) - tileH
        place(bus, side - dpi(6), barY - dpi(6), room + dpi(12), tileH + dpi(12))
        val top = if (look.barTop) barY + tileH + dpi(16) else host.topInset
        val bottom = if (look.barTop) h - dpi(28) else barY - dpi(28)
        val tall = bottom - top
        val cards = previewCards
        val between = dpi(9)
        fun size(card: View, wide: Int, high: Int, i: Int) {
            card.layoutParams = (card.layoutParams as LinearLayout.LayoutParams).apply {
                width = wide; height = high
                topMargin = if (i > 0 && preview.orientation == LinearLayout.VERTICAL) between else 0
                marginStart = if (i > 0 && preview.orientation == LinearLayout.HORIZONTAL) between else 0
            }
        }
        val picture = Rect(side, top, w - side, bottom)
        when (look.arrange) {
            Arrange.LEFT, Arrange.RIGHT -> if (cards.isNotEmpty()) {
                val monW = (room * 0.63f).roundToInt()
                val colW = room - monW - dpi(13)
                if (look.arrange == Arrange.LEFT) picture.right = side + monW else picture.left = w - side - monW
                place(preview, if (look.arrange == Arrange.LEFT) w - side - colW else side, top, colW, tall)
                // As many to the height as were asked for, at least two; fewer keep that size rather than stretch.
                val per = look.next.coerceIn(2, StageLook.NEXT_MAX)
                val cardH = (tall - between * (per - 1)) / per
                cards.forEachIndexed { i, c -> size(c, LinearLayout.LayoutParams.MATCH_PARENT, cardH, i) }
            }
            Arrange.WIDE -> if (cards.isNotEmpty()) {
                val cardH = min(dpi(WIDE_CARD_DP), tall * 2 / 5)
                picture.bottom = bottom - cardH - dpi(12)
                place(preview, side, bottom - cardH, room, cardH)
                val per = look.next.coerceIn(2, StageLook.NEXT_MAX)
                val cardW = (room - between * (per - 1)) / per
                cards.forEachIndexed { i, c -> size(c, cardW, cardH, i) }
            }
            Arrange.FULL -> if (cards.isNotEmpty()) {
                val lineH = dpi(NextLine.HEIGHT_DP)
                val linesH = lineH * cards.size
                picture.bottom = bottom - linesH - dpi(8)
                place(preview, side - dpi(NextLine.PAD_DP), bottom - linesH, (room * 0.62f).roundToInt(), linesH)
                cards.forEachIndexed { i, c -> size(c, LinearLayout.LayoutParams.WRAP_CONTENT, lineH, 0); if (i > 0) (c.layoutParams as LinearLayout.LayoutParams).topMargin = 0 }
            }
        }
        place(monitor, picture.left, picture.top, picture.width(), picture.height())
        live?.let { v ->
            if (look.arrange == Arrange.FULL) {
                // Beside the words, in the input's own shape.
                val lw = min(room / 2, tall * 16 / 9)
                place(v, w - side - lw, top, lw, lw * 9 / 16)
            } else place(v, picture.left + dpi(2), picture.top + dpi(2), picture.width() - dpi(4), (picture.height() * ProgramMonitor.WORDS_FROM).roundToInt())
        }
    }

    private companion object { const val WIDE_CARD_DP = 78; const val WORDS_DP = 128 }
}

/** Up next over Control Room's Full picture: one line, when and what, so the picture stays clear. */
@SuppressLint("ViewConstructor")
internal class NextLine(context: Context, val program: StageProgram, cue: String?) : LinearLayout(context), HomeStage.Keyed, GlideMark {
    override val key get() = "p:" + program.title + ":" + program.packageName
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cueText = context.text(cue.orEmpty(), 13f, HomeStage.AMBER, weight = 500, maxLines = 1)
    private val title = context.text(program.title, 14f, HomeStage.TEXT, weight = 500, maxLines = 1)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true
        isClickable = true
        setWillNotDraw(false)
        setPadding(context.dp(PAD_DP), 0, context.dp(PAD_DP), 0)
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        soften(true)
        if (!cue.isNullOrBlank()) addView(cueText, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = context.dp(10) })
        addView(title, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 1f))
        contentDescription = listOfNotNull(cue, program.title).filter { it.isNotBlank() }.joinToString(". ")
        setOnFocusChangeListener { _, _ -> relight() }
    }

    override val marks get() = true
    override var markAway = false
        set(v) { if (field != v) { field = v; relight() } }
    private val lit get() = isFocused && !markAway

    private fun relight() {
        cueText.setTextColor(if (lit) inkOnAccent() else HomeStage.AMBER)
        title.setTextColor(if (lit) inkOnAccent() else HomeStage.TEXT)
        soften(!lit)
        invalidate()
    }

    override fun drawMark(canvas: Canvas, w: Float, h: Float) =
        HomeStage.travelling(canvas, w, h, context.dp(8).toFloat(), context.dp(3).toFloat())

    override fun onDraw(canvas: Canvas) {
        if (!lit) return
        HomeStage.outline(path, 0f, 0f, width.toFloat(), height.toFloat(), context.dp(8).toFloat())
        paint.color = Accent.primary
        canvas.drawPath(path, paint)
    }

    /** A shadow to read by over a picture; on the accent it would only smudge the words. */
    private fun soften(on: Boolean) {
        for (t in listOf(cueText, title)) if (on) t.setShadowLayer(context.dp(3).toFloat(), 0f, context.dp(1).toFloat(), 0xB3000000.toInt()) else t.setShadowLayer(0f, 0f, 0f, 0)
    }

    companion object { const val HEIGHT_DP = 30; const val PAD_DP = 10 }
}

/** Control Room's large picture: what the app in focus has on, with its name, title and one line over it. */
internal class ProgramMonitor(context: Context) : View(context) {
    /** Everything the picture shows. [program] is kept so its artwork can be put in when it arrives. */
    class Face(val eyebrow: String?, val title: String, val line: String, val program: StageProgram? = null,
        val mark: Bitmap? = null, val tint: Int? = null, val live: Boolean = false)

    private var face = Face(null, "", "")
    /** The show's large picture, for the show it belongs to. */
    private var large: Pair<WatchItem, Bitmap>? = null
    /** Over the whole screen: only the words are drawn here, the picture being the background. */
    var full = false
        set(v) { if (field != v) { field = v; titleLayout = null; invalidate() } }
    private val logoBox = RectF()
    /** The change from one app to the next: 0 to 1 as the new picture wipes in from the left. */
    private var wipe = 1f
    private var wiper: android.animation.ValueAnimator? = null
    private val path = Path()
    private val inner = Path()
    private val ringHole = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val small = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Type.outfit(context, 500) }
    private val big = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Type.outfit(context, 700) }
    private var titleLayout: android.text.StaticLayout? = null
    private var titleWidth = 0
    private val whole = RectF()
    private val badge = RectF()
    private val glow = ShaderSlot()
    private val shade = ShaderSlot()
    private val glowColours = intArrayOf(0, 0xFF07090C.toInt())

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    internal companion object {
        private val SHADE = intArrayOf(0x00000000, 0xB307090C.toInt(), 0xF207090C.toInt())
        private val SHADE_STOPS = floatArrayOf(0f, 0.5f, 1f)
        /** Where the words begin, as a share of the height: a live input's picture stays above it. */
        const val WORDS_FROM = 0.6f

        /** Whether a [w] × [h] picture can fill a [boxW] wide box: a tall poster, or one too small, is shown whole instead. */
        fun fills(w: Int, h: Int, boxW: Float): Boolean = w >= h * 1.2f && w >= boxW * 0.35f
    }

    val title: String get() = face.title
    val line: String get() = face.line

    fun show(next: Face) {
        val changed = next.title != face.title || next.eyebrow != face.eyebrow
        if (changed) cut()
        face = next
        // Held only while its show is up: a large picture is several megabytes.
        if (large?.first?.let { sameShow(it, next.program?.item) } != true) large = null
        titleLayout = null
        invalidate()
    }

    /** The picture of what is shown has arrived. */
    fun artArrived(uri: String, bitmap: Bitmap) {
        val p = face.program ?: return
        if (p.item?.art == uri && p.art == null) { p.art = bitmap; invalidate() }
    }

    private fun sameShow(a: WatchItem, b: WatchItem?) = b != null && a.id == b.id && a.title == b.title && a.art == b.art

    fun bigArrived(item: WatchItem, bitmap: Bitmap) {
        if (!sameShow(item, face.program?.item)) return
        large = item to bitmap
        invalidate()
    }

    /** A quick wipe to the next app's picture; none on Light or with animations off. */
    private fun cut() {
        wiper?.cancel()
        if (Motion.off || Performance.light || full || !isAttachedToWindow || face.title.isEmpty()) { wipe = 1f; return }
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

    private fun glowGround(canvas: Canvas, w: Float, h: Float) {
        val colour = face.tint ?: 0xFF1B2430.toInt()
        if (Performance.light) paint.color = Palette.mix(0xFF07090C.toInt(), colour, 0.28f)
        else {
            glowColours[0] = Palette.mix(0xFF07090C.toInt(), colour, 0.5f)
            paint.shader = glow.radial(w * 0.72f, h * 0.38f, w * 0.6f, glowColours)
        }
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        if (full) { overPicture(canvas, w, h); return }
        val cut = min(context.dp(17).toFloat(), w * 0.04f)
        val stroke = context.dp(1.5f).toFloat()
        // The accent frame as a ring, not a whole-panel fill the picture then covers. Its hole has
        // the clip's corner cut a pixel further in, so the accent still meets the picture's edge.
        HomeStage.outline(path, 0f, 0f, w, h, cut)
        val under = stroke + 1f
        HomeStage.outline(ringHole, under, under, w - under, h - under, cut - stroke * 0.6f)
        path.addPath(ringHole)
        path.fillType = Path.FillType.EVEN_ODD
        paint.shader = null
        paint.color = Accent.primary
        canvas.drawPath(path, paint)
        HomeStage.outline(inner, stroke, stroke, w - stroke, h - stroke, cut - stroke * 0.6f)
        canvas.save()
        canvas.clipPath(inner)
        val art = large?.second ?: face.program?.art
        val pad = min(context.dp(24).toFloat(), h * 0.1f)
        whole.set(0f, 0f, w, h)
        if (art != null && fills(art.width, art.height, w)) {
            if (art.hasAlpha()) { paint.color = 0xFF07090C.toInt(); canvas.drawRect(whole, paint) }
            paint.color = -1
            canvas.drawCover(art, whole, paint)
        } else {
            // No picture that can fill it: a glow of the app's colour behind the poster or the logo.
            glowGround(canvas, w, h)
            paint.color = -1
            if (art != null) {
                logoBox.set(w * 0.6f, pad, w - pad, h - pad)
                val scale = min(min(logoBox.width() / art.width, logoBox.height() / art.height), 1.5f)
                val hw = art.width * scale / 2f
                val hh = art.height * scale / 2f
                logoBox.set(logoBox.centerX() - hw, logoBox.centerY() - hh, logoBox.centerX() + hw, logoBox.centerY() + hh)
                canvas.drawBitmap(art, null, logoBox, paint)
            } else face.mark?.let { m ->
                val bw = min(w * 0.3f, h * 0.75f)
                logoBox.set(w * 0.74f - bw / 2f, h * 0.38f - h * 0.17f, w * 0.74f + bw / 2f, h * 0.38f + h * 0.17f)
                canvas.drawFit(m, logoBox, paint)
            }
        }
        // Darkened toward the bottom so the words read on any picture.
        paint.color = -1
        val from = if (art != null) h * 0.3f else h * 0.5f
        paint.shader = shade.linear(0f, from, 0f, h, SHADE, SHADE_STOPS)
        canvas.drawRect(0f, from, w, h, paint)
        paint.shader = null
        words(canvas, w, h, pad)
        if (wipe < 1f) {
            // The part not yet changed: night, behind an accent bar moving left to right.
            val x = w * wipe
            paint.color = 0xFF07090C.toInt()
            canvas.drawRect(x, 0f, w, h, paint)
            paint.color = Accent.primary
            canvas.drawRect(x - context.dp(2), 0f, x, h, paint)
        }
        canvas.restore()
    }

    /** Full picture: the words straight on the background, and the app's logo when there is no show to fill it. */
    private fun overPicture(canvas: Canvas, w: Float, h: Float) {
        if (face.program?.item == null) face.mark?.let { m ->
            paint.shader = null
            paint.color = -1
            val bh = min(h * 0.5f, context.dp(110).toFloat())
            logoBox.set(w - bh * 16f / 9f, h * 0.45f - bh / 2f, w, h * 0.45f + bh / 2f)
            canvas.drawFit(m, logoBox, paint)
        }
        cardArt()?.let { art ->
            val scale = min(w * 0.34f / art.width, h * 0.9f / art.height)
            val aw = art.width * scale
            val ah = art.height * scale
            logoBox.set(w - aw, (h - ah) / 2f, w, (h + ah) / 2f)
            canvas.save()
            HomeStage.outline(path, logoBox.left, logoBox.top, logoBox.right, logoBox.bottom, context.dp(10).toFloat())
            canvas.clipPath(path)
            paint.shader = null
            paint.color = -1
            canvas.drawBitmap(art, null, logoBox, paint)
            canvas.restore()
        }
        words(canvas, w, h, 0f)
    }

    /** The card's own picture, for a show with none that suits a whole screen: a game's badges, a tall poster. */
    fun cardArt(): Bitmap? = face.program?.takeIf { full }?.let { p ->
        p.art.takeIf { p.item?.let { it.screenArt.isEmpty() && !it.cardFillsScreen } == true }
    }

    /** From the bottom up: the progress bar, the line, the title on one or two lines, the app's name. */
    private fun words(canvas: Canvas, w: Float, h: Float, pad: Float) {
        val room = if (full) w * 0.54f else w - pad * 2
        var y = h - pad
        // On a wallpaper of any brightness the words need an edge of their own.
        val soft = if (full) context.dp(4).toFloat() else 0f
        for (t in arrayOf(small, big)) if (soft > 0f) t.setShadowLayer(soft, 0f, context.dp(1).toFloat(), 0xB3000000.toInt()) else t.clearShadowLayer()
        val progress = face.program?.progress ?: -1f
        if (progress in 0f..1f) {
            val bar = min(room, context.dp(260).toFloat())
            paint.color = 0x4DFFFFFF
            canvas.drawRect(pad, y - context.dp(3), pad + bar, y, paint)
            paint.color = Accent.primary
            canvas.drawRect(pad, y - context.dp(3), pad + bar * progress, y, paint)
            y -= context.dp(12)
        }
        if (face.line.isNotBlank()) {
            small.textSize = context.dp(14).toFloat()
            small.color = 0xFFD0D7DE.toInt()
            canvas.drawText(cutShort(face.line, small, room), pad, y - small.fontMetrics.descent, small)
            y -= small.fontSpacing + context.dp(2)
        }
        big.textSize = if (full) context.dp(40).toFloat() else min(h * 0.14f, context.dp(33).toFloat()).coerceAtLeast(context.dp(20).toFloat())
        big.color = HomeStage.TEXT
        val t = titleLayout?.takeIf { titleWidth == room.toInt() } ?: android.text.StaticLayout.Builder
            .obtain(face.title, 0, face.title.length, big, max(1, room.toInt())).setMaxLines(2)
            .setEllipsize(android.text.TextUtils.TruncateAt.END).setIncludePad(false).build().also { titleLayout = it; titleWidth = room.toInt() }
        y -= t.height
        canvas.save()
        canvas.translate(pad, y)
        t.draw(canvas)
        canvas.restore()
        var after = pad
        face.eyebrow?.let {
            small.textSize = context.dp(13).toFloat()
            small.color = Accent.primary
            val name = cutShort(it, small, if (full) room * 0.7f else room)
            // A drawn match-up has its teams' letters where the name would go above a title on two lines: the corner is free.
            val corner = !full && t.lineCount > 1 && face.program?.item?.let { it.standIn != null || it.art?.let(Matchup::isMatchup) == true } == true
            canvas.drawText(name, pad, if (corner) pad * 0.75f + context.dp(11) - (small.ascent() + small.descent()) / 2f else y - context.dp(3) - small.fontMetrics.descent, small)
            after += small.measureText(name) + context.dp(10)
        }
        if (face.live) {
            val word = context.getString(R.string.stage_live)
            small.textSize = context.dp(12).toFloat()
            small.color = -1
            val bw = small.measureText(word) + context.dp(16)
            badge.set(w - pad - bw, pad * 0.75f, w - pad, pad * 0.75f + context.dp(22))
            // With no frame to sit in a corner of, it follows the app's name.
            if (full) badge.offsetTo(after, y - context.dp(24))
            paint.color = HomeStage.EMBER
            canvas.drawRoundRect(badge, context.dp(3).toFloat(), context.dp(3).toFloat(), paint)
            canvas.drawText(word, badge.left + context.dp(8), badge.centerY() - (small.ascent() + small.descent()) / 2f, small)
        }
    }
}

/** [text] cut with "…" to fit [room]. */
private fun cutShort(text: String, paint: android.text.TextPaint, room: Float): String =
    android.text.TextUtils.ellipsize(text, paint, room, android.text.TextUtils.TruncateAt.END).toString()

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
    private val heroEyebrow = context.text("", 14f, Accent.primary, weight = 500, maxLines = 1).apply { gravity = Gravity.CENTER }
    private val heroTitle = context.text("", 34f, TEXT, weight = 700, maxLines = 1).apply { gravity = Gravity.CENTER; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val heroMeta = context.text("", 15f, 0xFF9FB4BF.toInt(), maxLines = 1).apply { gravity = Gravity.CENTER }
    /** Under the line at either end: what that side holds. */
    private val pastHead = context.text("", 12f, TEXT2, weight = 500, maxLines = 1)
    private val nextHead = context.text("", 12f, TEXT2, weight = 500, maxLines = 1).apply { gravity = Gravity.END }
    /** Over the axis while nothing is on the line: what fills it. */
    private val emptyNote = context.text("", 15f, TEXT2, maxLines = 2).apply { gravity = Gravity.START or Gravity.BOTTOM }
    private val dock = SourceBus(context) { stepping }
    private var cards: List<Pair<ProgramCard, Long>> = emptyList()
    private var nowCard: ProgramCard? = null

    init {
        addView(axis)
        addView(heroEyebrow)
        addView(heroTitle)
        addView(heroMeta)
        addView(pastHead)
        addView(nextHead)
        addView(dock)
        addView(emptyNote)
        dock.strip.setPadding(dpi(6), dpi(6), dpi(6), 0)
        emptyNote.text = context.getString(R.string.stage_line_empty_meta)
        pastHead.text = context.getString(R.string.stage_watched)
        nextHead.text = context.getString(R.string.stage_coming_up)
    }

    private var look = StageLook()

    override fun build(m: StageModel) {
        look = host.look
        for (v in listOf(heroEyebrow, heroTitle, heroMeta)) v.visibility = if (look.headline) VISIBLE else GONE
        cards.forEach { removeView(it.first) }
        val list = ArrayList<Pair<ProgramCard, Long>>()
        fun add(p: StageProgram, t: Long, dim: Boolean) {
            val card = ProgramCard(context, p, StageWords.cue(context, p, m.nowMs), StageWords.detail(p, m.nowMs), dimmed = dim, stacked = true)
            card.setOnClickListener { host.openProgram(p) }
            card.onFocusChangeListener.let { inner ->
                card.setOnFocusChangeListener { v, has -> inner?.onFocusChange(v, has); if (has) hero(p) }
            }
            // Over the axis, under the hero text: added after the axis view.
            addView(card, indexOfChild(axis) + 1)
            list += card to t
            host.loadArt(p)
        }
        // Two a side: a 960 dp screen holds two cards between now and each edge.
        // What was watched; with less than two, the apps last opened from Home fill the left.
        val before = (m.past + (if (look.opened) m.opened.filter { o -> m.past.none { it.packageName == o.packageName } } else emptyList())).take(look.sides)
        // Kept clear of NOW: something opened a minute ago still sits on the left, not on the line.
        for (p in before.reversed()) add(p, min(p.timeMs, m.nowMs - PAST_GAP_MS), true)
        nowCard = null
        m.now?.let { p -> add(p, m.nowMs, false); nowCard = list.last().first }
        for (p in m.next.take(look.sides)) add(p, p.timeMs, false)
        cards = list
        pastHead.visibility = if (before.isEmpty()) View.GONE else View.VISIBLE
        nextHead.visibility = if (m.next.isEmpty()) View.GONE else View.VISIBLE
        emptyNote.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        axis.nowMs = m.nowMs
        axis.label = nowLabel(m.nowMs)
        dock.clear()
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
            dock.add(tile, tileW, dockH, dpi(10))
        }
        (m.now ?: m.next.firstOrNull() ?: before.firstOrNull())?.let { hero(it) }
            ?: heroEmpty()
        requestLayout()
    }

    // The diamond is a mark, not words, and the parts it joins are already translated strings.
    @SuppressLint("SetTextI18n")
    private fun hero(p: StageProgram) {
        rise()
        heroEyebrow.text = Diamonds.prefix + p.eyebrow
        heroEyebrow.setTextColor(if (p.live) AMBER else Accent.primary)
        heroTitle.text = p.title
        heroMeta.text = StageWords.line(context, p, System.currentTimeMillis())
    }

    // The diamond is a mark, not words, and the parts it joins are already translated strings.
    @SuppressLint("SetTextI18n")
    private fun heroSource(s: StageSource) {
        rise()
        heroEyebrow.text = if (s.input != null) Diamonds.prefix + context.getString(R.string.stage_input) else ""
        heroEyebrow.setTextColor(Accent.primary)
        heroTitle.text = s.label
        heroMeta.text = context.getString(if (s.input != null) R.string.stage_ok_to_switch else R.string.stage_ok_to_open)
    }

    // The diamond is a mark, not words, and the parts it joins are already translated strings.
    @SuppressLint("SetTextI18n")
    private fun heroEmpty() {
        heroEyebrow.text = Diamonds.prefix + context.getString(R.string.stage_now)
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
        if (c < 0 && t < 0) { entry()?.requestFocus(); return true }
        when (if (t >= 0) StageMoves.fromBar(direction, look.barTop, line.isNotEmpty())
            else StageMoves.fromCard(direction, look.barTop, column = false, c, line.size, null)) {
            StageMoves.To.PREVIOUS -> (if (t >= 0) tiles.getOrNull(t - 1) else line.getOrNull(c - 1))?.requestFocus()
            StageMoves.To.NEXT -> (if (t >= 0) tiles.getOrNull(t + 1) else line.getOrNull(c + 1))?.requestFocus()
            StageMoves.To.BAR -> (nearestX(line[c], tiles) ?: tiles.firstOrNull())?.requestFocus()
            StageMoves.To.CARDS -> nearestX(tiles[t], line)?.requestFocus()
            StageMoves.To.STAY -> Unit
            StageMoves.To.LEAVE -> return false
        }
        return true
    }

    override fun arrange(w: Int, h: Int) {
        val side = host.sideInset
        val dockTop = if (look.barTop) host.topInset else h - dpi(24) - dockH
        val top = if (look.barTop) dockTop + dockH + dpi(14) else host.topInset
        // Sized for a 960 × 540 dp screen (1080p at xhdpi): the headline, the cards over the axis, the dock.
        place(heroEyebrow, side, top, w - side * 2, dpi(18))
        place(heroTitle, side, top + dpi(18), w - side * 2, dpi(48))
        place(heroMeta, side, top + dpi(66), w - side * 2, dpi(22))
        val under = top + dpi(if (look.headline) 96 else 6)
        // The line keeps clear of the apps, so large app tiles make the cards shorter, not the two overlap.
        val lowest = if (look.barTop) h - dpi(56) else dockTop - dpi(44)
        // One show a side leaves the width for larger cards.
        val roomy = look.sides == 1
        var axisY = min(under + dpi(if (roomy) NOW_H_DP + 26 else NOW_H_DP) + dpi(14), lowest)
        val nowH = axisY - dpi(14) - under
        // With no headline over it, the line sits in the middle of the room rather than up against the top bar.
        if (!look.headline) axisY += (lowest - axisY) / 2
        val nowW = dpi(if (roomy) 236 else 184)
        val cardW = dpi(if (roomy) 200 else 152)
        val cardH = min(nowH, dpi(if (roomy) CARD_H_DP + 22 else CARD_H_DP))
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
        place(pastHead, side, axisY + dpi(12), w / 3, dpi(18))
        place(nextHead, w - side - w / 3, axisY + dpi(12), w / 3, dpi(18))
        dock.measure(MeasureSpec.makeMeasureSpec(w - side * 2, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(dockH + dpi(12), MeasureSpec.EXACTLY))
        val dw = min(dock.measuredWidth, w - side * 2)
        place(dock, (w - dw) / 2, dockTop - dpi(6), dw, dockH + dpi(12))
        axis.invalidate()
    }

    private fun nowLabel(ms: Long) = context.getString(R.string.stage_now) + "  " + StageWords.clock(context, ms)

    override fun tick(m: StageModel) {
        super.tick(m)
        val label = nowLabel(m.nowMs)
        if (label != axis.label) { axis.label = label; axis.invalidate() }
    }

    private companion object { const val NOW_H_DP = 186; const val CARD_H_DP = 170 }

    /** The axis, the stems down from each card, and the line at now with its diamond and time. */
    private class AxisView(context: Context) : View(context) {
        var nowMs = 0L
        var axisY = 0f
        var left0 = 0f
        var right0 = 0f
        var label = ""
        var stems: MutableList<Float> = ArrayList()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Type.outfit(context, 600) }
        private val path = Path()
        private val rule = ShaderSlot()
        private val nowLine = ShaderSlot()
        private val nowColours = IntArray(4)

        private companion object {
            val RULE = intArrayOf(0x002A3A48, 0xFF2A3A48.toInt(), 0xFF2A3A48.toInt(), 0x002A3A48)
            val RULE_STOPS = floatArrayOf(0f, 0.1f, 0.9f, 1f)
            val NOW_STOPS = floatArrayOf(0f, 0.4f, 0.6f, 1f)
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
            val mid = w / 2f
            // NOW: the accent line through the axis, the Ember diamond on it, the time under it.
            // Short of the headline above and the apps below.
            val up = context.dp(96).toFloat()
            val down = context.dp(40).toFloat()
            nowColours[0] = Accent.withAlpha(Accent.primary, 0); nowColours[1] = Accent.primary
            nowColours[2] = Accent.primary; nowColours[3] = nowColours[0]
            paint.shader = nowLine.linear(0f, axisY - up, 0f, axisY + down, nowColours, NOW_STOPS)
            canvas.drawRect(mid - context.dp(0.75f), axisY - up, mid + context.dp(0.75f), axisY + down, paint)
            paint.shader = null
            val d = context.dp(6).toFloat()
            path.reset(); path.moveTo(mid, axisY - d); path.lineTo(mid + d, axisY); path.lineTo(mid, axisY + d); path.lineTo(mid - d, axisY); path.close()
            paint.color = Diamonds.color
            canvas.drawPath(path, paint)
            text.textSize = context.dp(12).toFloat()
            val tw = text.measureText(label)
            val ty = axisY + context.dp(30)
            paint.color = Accent.primary
            canvas.drawRect(mid - tw / 2 - context.dp(8), ty - context.dp(15), mid + tw / 2 + context.dp(8), ty + context.dp(6), paint)
            text.color = inkOnAccent()
            canvas.drawText(label, mid - tw / 2, ty, text)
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
        // Clear of now's card, or with nothing on now, of the line itself: half a gap each side of it.
        val clear = if (nowAt >= 0) nowW / 2f + gap + cardW / 2f else step / 2f
        val innerL = mid - clear
        val innerR = mid + clear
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
    private val capEyebrow = context.text("", 14f, Accent.primary, weight = 500, maxLines = 1).apply { gravity = Gravity.CENTER }
    private val capTitle = context.text("", 32f, TEXT, weight = 700, maxLines = 1).apply { gravity = Gravity.CENTER }
    private val cells = ArrayList<HexCell>()

    init {
        addView(capEyebrow)
        addView(capTitle)
    }

    override fun build(m: StageModel) {
        cells.forEach { removeView(it) }
        cells.clear()
        val look = host.look
        for (v in listOf(capEyebrow, capTitle)) v.visibility = if (look.headline) VISIBLE else GONE
        val widgets = listOfNotNull(m.clock?.let { HexCell.Widget(it.headline, it.eyebrow, 0xFF0E2233.toInt(), WidgetKind.CLOCK) },
            m.stats?.let { HexCell.Widget(it.gaugeLine?.let { _ -> it.meters.firstOrNull()?.let { mt -> "${(mt.fraction * 100).roundToInt()}%" } } ?: it.headline, it.meters.firstOrNull()?.label ?: it.eyebrow, SLATE, WidgetKind.STATS) },
            // Up next's figure is its eyebrow's when ("Up next · LIVE", "Up next · 4:22 PM").
            m.upNext?.let { HexCell.Widget(it.eyebrow.substringAfter(" · ", "—"), Widgets.name(context, WidgetKind.UP_NEXT), 0xFF2A1D08.toInt(), WidgetKind.UP_NEXT) },
            m.scores?.let { HexCell.Widget(it.short ?: "—", Widgets.name(context, WidgetKind.SCORES), 0xFF2A0E12.toInt(), WidgetKind.SCORES) }).filter { it.kind !in look.off }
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
            if (p != null) host.loadArt(p)
            cell.program = p.takeIf { host.look.art }
            val on = when {
                p != null -> StageWords.line(context, p, System.currentTimeMillis()).takeIf { it.isNotBlank() }?.let { "${s.label} · $it" } ?: s.label
                s.input != null -> context.getString(R.string.stage_ok_to_switch)
                else -> context.getString(R.string.stage_ok_to_open)
            }
            capEyebrow.text = Diamonds.prefix + on
            capEyebrow.setTextColor(if (p?.live == true) AMBER else Accent.primary)
            capTitle.text = p?.title ?: s.label
        } else cell.widget?.let { wd ->
            val scores = model?.scores?.takeIf { wd.kind == WidgetKind.SCORES }
            capEyebrow.text = Diamonds.prefix + (scores?.eyebrow ?: wd.label)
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
        val areaTop = top + dpi(if (host.look.headline) 78 else 12)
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

    override fun artArrived(uri: String, bitmap: Bitmap) {
        for (c in cells) c.program?.takeIf { it.item?.art == uri && it.art == null }?.let { it.art = bitmap; c.invalidate() }
    }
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
internal class HexCell(context: Context, val source: StageSource?, val widget: Widget?) : View(context), HomeStage.Keyed, GlideMark {
    class Widget(var big: String, val label: String, val fill: Int, val kind: WidgetKind)

    private companion object {
        /** Rows' Transparent cards show the same faint fill in focus. */
        const val FOCUS_VEIL = 0x4D11161B
        const val PICTURE_VEIL = 0x99070A0E.toInt()
    }

    override val key get() = source?.key ?: "w:" + widget?.kind
    var onFocused: ((HexCell) -> Unit)? = null
    /** Only the art, without its cell, name or glow: what an opening takes with it. */
    var bare = false
    /** What its app has on, set as it takes focus: its picture fills the cell behind the logo. */
    var program: StageProgram? = null
        set(v) { field = v; invalidate() }
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val label = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Type.outfit(context, 500); textAlign = Paint.Align.CENTER }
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

    /** Clear pack art has no cell to outline: it glows instead. */
    override val marks get() = !IconFx.floats(source?.art, HomeStage.plate)
    override var markAway = false
        set(v) { if (field != v) { field = v; invalidate() } }

    /** The accent outline and the Ember diamond under the name. */
    override fun drawMark(canvas: Canvas, w: Float, h: Float) {
        val stroke = context.dp(3f).toFloat()
        hex(stroke, w, h)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.color = Accent.primary
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        drawDiamond(canvas, w, h)
    }

    private fun drawDiamond(canvas: Canvas, w: Float, h: Float) {
        val cx = w / 2f
        val d = h / 2f * 0.05f
        val y = h / 2f * 1.52f
        path.reset(); path.moveTo(cx, y - d); path.lineTo(cx + d, y); path.lineTo(cx, y + d); path.lineTo(cx - d, y); path.close()
        paint.color = Diamonds.color
        canvas.drawPath(path, paint)
    }

    /** The part of the cell its art sits in: what grows when the app opens. */
    fun artWindow(): RectF {
        val cx = width / 2f
        val cy = height / 2f
        return RectF(cx - cy * 0.66f, cy - cy * 0.6f, cx + cy * 0.66f, cy + cy * 0.1f)
    }

    /** A pointy-top hexagon filling [w] by [h], inset by [inset]. */
    private fun hex(inset: Float, w: Float = width.toFloat(), h: Float = height.toFloat()) {
        // A little under the cell: the honeycomb's seams.
        val r = h / 2f * 0.94f - inset
        val cx = w / 2f
        val cy = h / 2f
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
        val focused = isFocused && !bare
        val lit = focused && !markAway
        val stroke = context.dp(if (lit) 3f else 1.5f).toFloat()
        // Clear pack art: no cell, outline or fill, only the art over the name; focus glows.
        val clear = IconFx.floats(source?.art, HomeStage.plate)
        hex(stroke)
        if (!clear && !bare) {
            paint.style = Paint.Style.FILL
            // An app's cell follows Behind icons; with no plate, a faint fill marks the focused one.
            (widget?.fill ?: HomeStage.restFill() ?: if (focused) FOCUS_VEIL else null)?.let { paint.color = it; canvas.drawPath(path, paint) }
            program?.art?.takeIf { focused && ProgramMonitor.fills(it.width, it.height, width.toFloat()) }?.let { art ->
                canvas.save()
                canvas.clipPath(path)
                rect.set(0f, 0f, width.toFloat(), height.toFloat())
                paint.color = -1
                canvas.drawCover(art, rect, paint)
                // Darkened so the logo and the name read on any picture.
                canvas.drawColor(PICTURE_VEIL)
                canvas.restore()
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = stroke
            paint.color = if (lit) Accent.primary else HomeStage.SLATE_LINE
            canvas.drawPath(path, paint)
        }
        paint.style = Paint.Style.FILL
        val cx = width / 2f
        val cy = height / 2f
        val r = height / 2f
        label.textSize = r * 0.155f
        label.color = if (focused) HomeStage.TEXT else 0xFFB6BEC7.toInt()
        if (widget != null) {
            big.textSize = r * 0.38f
            while (big.textSize > r * 0.15f && big.measureText(widget.big) > r * 1.35f) big.textSize *= 0.92f
            big.color = HomeStage.TEXT
            canvas.drawText(widget.big, cx, cy + big.textSize * 0.3f, big)
            canvas.drawText(cutShort(widget.label, label, r * 1.45f), cx, cy + r * 0.42f, label)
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
            } else if (source.glyph != null) {
                // As large as All apps' grid beside it: a solid glyph filling the art's box dwarfs every logo.
                rect.set(cx - r * 0.3f, cy - r * 0.48f, cx + r * 0.3f, cy - r * 0.48f + box)
                canvas.drawGlyph(source.glyph, rect, Accent.primary, paint)
            }
            else {
                paint.color = source.art?.tint ?: 0xFF30363D.toInt()
                canvas.drawRect(cx - box / 2, cy - r * 0.48f, cx + box / 2, cy - r * 0.48f + box, paint)
            }
            if (bare) return
            val text = cutShort(source.label, label, r * 1.45f)
            canvas.drawText(text, cx, cy + r * 0.3f, label)
            if (source.playing) {
                val side = r * 0.13f
                val y = cy - r * 0.68f
                path.reset(); path.moveTo(cx - side * 0.4f, y - side / 2); path.lineTo(cx + side * 0.5f, y); path.lineTo(cx - side * 0.4f, y + side / 2); path.close()
                paint.color = Accent.primary
                canvas.drawPath(path, paint)
            }
        }
        if (lit) drawDiamond(canvas, width.toFloat(), height.toFloat())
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
