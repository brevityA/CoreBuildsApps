package tv.corebuilds.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.View

/**
 * The settings each Customise page owns, so the first page can mark the pages set away from
 * Core's defaults and each page can put only its own settings back. Favourites, app order,
 * widgets and the weather location are the user's own content, never reset from here.
 */
internal enum class SettingsGroup {
    LOOK, BACKGROUND, LAYOUT, TOP_BAR;

    fun reset(s: HomeSettings): HomeSettings {
        val d = HomeSettings()
        return when (this) {
            LOOK -> s.copy(theme = d.theme, accent = d.accent, style = d.style, cardSize = d.cardSize, cardScale = d.cardScale, showNames = d.showNames,
                cardOpacity = d.cardOpacity, iconPlate = d.iconPlate, bootIntro = d.bootIntro, hubLook = d.hubLook, widgetLooks = d.widgetLooks)
            BACKGROUND -> s.copy(artwork = d.artwork, backdrop = d.backdrop, live = d.live, dim = d.dim, wallBlur = d.wallBlur, slideshow = d.slideshow, saver = d.saver)
            LAYOUT -> s.copy(rowsTop = d.rowsTop, sideMargin = d.sideMargin, showHeadline = d.showHeadline, showHints = d.showHints,
                livePreview = d.livePreview, rowSpacing = d.rowSpacing, rowsPlace = d.rowsPlace, rowsAlign = d.rowsAlign,
                scrollMode = d.scrollMode, rowsAbove = d.rowsAbove, edgeFade = d.edgeFade, fadeBottom = d.fadeBottom,
                allAppsGrid = d.allAppsGrid, gridPanel = d.gridPanel, rowGaps = d.rowGaps)
            TOP_BAR -> s.copy(showClock = d.showClock, showSearch = d.showSearch, glance = d.glance, clockStyle = d.clockStyle,
                weatherPlace = d.weatherPlace, tempUnit = d.tempUnit, hourFormat = d.hourFormat, weather = d.weather, nowPlaying = d.nowPlaying,
                statusNetwork = d.statusNetwork, statusBluetooth = d.statusBluetooth, topBarPlace = d.topBarPlace, topBarFade = d.topBarFade)
        }
    }

    fun changed(s: HomeSettings) = reset(s) != s
}

/** What part of the live preview a Customise page is about. */
internal enum class Spot { TOP_BAR, BACKGROUND, ROWS, WIDGETS, SAVER }

/**
 * Over the live preview: everything but [hole] dims, and [hole] gets an accent outline, so a page
 * about the top bar shows you the top bar. A null hole dims nothing.
 */
internal class PreviewSpot(context: Context) : View(context) {
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x8C05080B.toInt() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = context.dp(2).toFloat() }
    private val path = Path()
    private val radius = context.dp(8).toFloat()
    private val shown = RectF()
    /** The preview's own rectangle and the part to light, both in this view's coordinates. */
    var frame: RectF? = null
    var hole: RectF? = null
        set(value) { field = value; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val f = frame ?: return
        // A layer that runs to the screen's edge (the rows) is outlined only where it shows.
        val h = shown.apply { set(hole ?: return); if (!intersect(f.left + ring.strokeWidth, f.top + ring.strokeWidth, f.right - ring.strokeWidth, f.bottom - ring.strokeWidth)) return }
        path.reset()
        path.fillType = Path.FillType.EVEN_ODD
        path.addRect(f, Path.Direction.CW)
        path.addRoundRect(h, radius, radius, Path.Direction.CW)
        canvas.drawPath(path, shade)
        ring.color = Accent.primary
        canvas.drawRoundRect(h, radius, radius, ring)
    }
}

/** The hex cut of the mark, as a path: corners cut [cx] along each edge on the hexagon's 30° slope. */
internal fun cutPath(p: Path, l: Float, t: Float, r: Float, b: Float, cx: Float) {
    val cy = cx * FocusCard.HEX_SLOPE
    p.reset()
    p.moveTo(l + cx, t); p.lineTo(r - cx, t); p.lineTo(r, t + cy); p.lineTo(r, b - cy)
    p.lineTo(r - cx, b); p.lineTo(l + cx, b); p.lineTo(l, b - cy); p.lineTo(l, t + cy); p.close()
}

/**
 * The live preview's frame in Core's own drawing: a hex-cut outline, accent brackets on the cut
 * corners, the edge light along the top, and a mono header strip above it ("◆ LIVE PREVIEW" and
 * the look's name). [screen] is the small screen's rectangle in this view's parent; the header
 * sits above it, so the view itself is [HEADER_DP] taller than the screen.
 */
internal class PreviewFrame(context: Context) : View(context) {
    var look: String = ""
        set(value) { field = value; invalidate() }
    private var flash = 0f
    private var flashAnim: android.animation.ValueAnimator? = null
    private val path = Path()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = context.dp(1.5f).toFloat() }
    private val corner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = context.dp(3).toFloat(); strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = context.dp(2).toFloat() }
    private val diamond = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = EMBER }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = android.graphics.Typeface.create(Voice.mono, android.graphics.Typeface.BOLD)
        textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 11f, context.resources.displayMetrics)
        letterSpacing = 0.22f
    }
    private val live = context.getString(R.string.preview_live).uppercase(java.util.Locale.getDefault())
    private var title = live

    /** The header over a picture shown in the frame instead of Home; null for Home itself. */
    fun picture(label: String?, name: String) {
        title = label?.uppercase(java.util.Locale.getDefault()) ?: live
        look = name
    }
    private var edgeKey = 0

    /** A change on the screen: the outline lights in the accent and fades back. */
    fun pulse() {
        flashAnim?.cancel()
        flashAnim = android.animation.ValueAnimator.ofFloat(1f, 0f).apply {
            duration = Motion.ms(900)
            addUpdateListener { flash = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val a = Accent.primary
        val head = context.dp(HEADER_DP).toFloat()
        val s = line.strokeWidth / 2f
        val l = s
        val t = head + s
        val r = width - s
        val b = height - s
        val cx = context.dp(18).toFloat()
        cutPath(path, l, t, r, b, cx)
        line.color = CardArtFactory.mix(0x40E6EDF3, a, flash)
        canvas.drawPath(path, line)

        // The edge light: the accent along the top, fading out to both ends.
        val key = width * 31 + a
        if (key != edgeKey) {
            edgeKey = key
            edge.shader = android.graphics.LinearGradient(0f, 0f, width.toFloat(), 0f,
                intArrayOf(Accent.withAlpha(a, 0), Accent.withAlpha(a, 0xCC), Accent.withAlpha(a, 0)), null, android.graphics.Shader.TileMode.CLAMP)
        }
        canvas.drawLine(l + cx * 2, t, r - cx * 2, t, edge)

        // Accent brackets over each cut corner: along the cut and a little way down each side.
        corner.color = a
        val cy = cx * FocusCard.HEX_SLOPE
        val arm = context.dp(16).toFloat()
        path.reset()
        path.moveTo(l + cx + arm, t); path.lineTo(l + cx, t); path.lineTo(l, t + cy); path.lineTo(l, t + cy + arm)
        path.moveTo(r - cx - arm, t); path.lineTo(r - cx, t); path.lineTo(r, t + cy); path.lineTo(r, t + cy + arm)
        path.moveTo(l + cx + arm, b); path.lineTo(l + cx, b); path.lineTo(l, b - cy); path.lineTo(l, b - cy - arm)
        path.moveTo(r - cx - arm, b); path.lineTo(r - cx, b); path.lineTo(r, b - cy); path.lineTo(r, b - cy - arm)
        canvas.drawPath(path, corner)

        // The header: an Ember diamond, LIVE PREVIEW in the accent, the look's name quiet on the right.
        val mid = head * 0.42f
        val d = context.dp(4).toFloat()
        path.reset()
        path.moveTo(l + d, mid - d); path.lineTo(l + d * 2, mid); path.lineTo(l + d, mid + d); path.lineTo(l, mid); path.close()
        canvas.drawPath(path, diamond)
        val base = mid - (label.descent() + label.ascent()) / 2f
        label.color = a
        canvas.drawText(title, l + d * 2 + context.dp(10), base, label)
        if (look.isNotEmpty()) {
            label.color = 0xFF8B949E.toInt()
            val text = look.uppercase() // A name of ours: no Turkish İ in "Core Signal".
            canvas.drawText(text, r - label.measureText(text), base, label)
        }
    }

    companion object {
        const val HEADER_DP = 26
        const val EMBER = 0xFFC03A20.toInt()
    }
}

/** The caption plate under the preview: Panel Ink, hex-cut, an Ember diamond and the edge light on top. */
internal class CutPlate(private val context: Context) : android.graphics.drawable.Drawable() {
    private val path = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF2151923.toInt() }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = context.dp(1.5f).toFloat() }
    private val diamond = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PreviewFrame.EMBER }

    override fun draw(canvas: Canvas) {
        val r = bounds
        if (r.isEmpty) return
        val cx = minOf(context.dp(10).toFloat(), r.height() * 0.3f)
        cutPath(path, r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat(), cx)
        canvas.drawPath(path, fill)
        val a = Accent.primary
        edge.color = Accent.withAlpha(a, 0xB3)
        canvas.drawLine(r.left + cx, r.top + edge.strokeWidth / 2f, r.right - cx, r.top + edge.strokeWidth / 2f, edge)
        val d = context.dp(4).toFloat()
        val x = r.left + context.dp(16).toFloat()
        val y = r.exactCenterY()
        path.reset()
        path.moveTo(x, y - d); path.lineTo(x + d, y); path.lineTo(x, y + d); path.lineTo(x - d, y); path.close()
        canvas.drawPath(path, diamond)
    }

    override fun setAlpha(alpha: Int) { fill.alpha = alpha }
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

/**
 * A hex-cut plate in Core Signal's drawing, for setup and other brand surfaces: a fill, a hairline
 * or accent outline on the cut path, and an optional edge light along the top in [edge].
 */
internal class HexPlate(
    private val context: Context,
    private val fill: Int,
    private val stroke: Int = 0,
    private val strokeDp: Float = 1f,
    private val edge: Int = 0,
    private val cutDp: Float = 12f,
) : android.graphics.drawable.Drawable() {
    private val path = Path()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = stroke; strokeWidth = context.dp(strokeDp).toFloat() }
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = context.dp(1.5f).toFloat() }

    override fun draw(canvas: Canvas) {
        val r = bounds
        if (r.isEmpty) return
        val s = if (stroke != 0) strokePaint.strokeWidth / 2f else 0f
        val cx = minOf(context.dp(cutDp).toFloat(), r.height() * 0.3f, r.width() * 0.3f)
        cutPath(path, r.left + s, r.top + s, r.right - s, r.bottom - s, cx)
        if (fill != 0) canvas.drawPath(path, fillPaint)
        if (stroke != 0) canvas.drawPath(path, strokePaint)
        if (edge != 0) {
            edgePaint.shader = android.graphics.LinearGradient(r.left + cx, 0f, r.right - cx, 0f,
                intArrayOf(Accent.withAlpha(edge, 0), Accent.withAlpha(edge, 0xCC), Accent.withAlpha(edge, 0)), null, android.graphics.Shader.TileMode.CLAMP)
            val y = r.top + s + edgePaint.strokeWidth / 2f
            canvas.drawLine(r.left + cx, y, r.right - cx, y, edgePaint)
        }
    }

    override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha }
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

/**
 * A panel background in the mark's hex cut: a fill (one colour, or [colours] top to bottom),
 * an optional hairline, corners cut [cutPx] along each edge on the hexagon's slope. Used for
 * Customise, Quick settings and dialogs while the look's cards are hex-cut.
 */
internal class HexCutDrawable(
    private val colours: IntArray,
    private val strokeColor: Int = 0,
    private val strokePx: Float = 0f,
    private val cutPx: Float,
) : android.graphics.drawable.Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    private var shaderFor = Rect()
    private var alpha = 255

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val inset = strokePx / 2f
        cutPath(path, b.left + inset, b.top + inset, b.right - inset, b.bottom - inset, cutPx)
        if (colours.size > 1) {
            if (shaderFor != b) {
                shaderFor = Rect(b)
                fill.shader = android.graphics.LinearGradient(0f, b.top.toFloat(), 0f, b.bottom.toFloat(), colours, null, android.graphics.Shader.TileMode.CLAMP)
            }
        } else fill.color = colours.firstOrNull() ?: 0
        fill.alpha = alpha * Color.alpha(colours.first()) / 255
        canvas.drawPath(path, fill)
        if (strokePx > 0f && Color.alpha(strokeColor) > 0) {
            line.color = strokeColor
            line.strokeWidth = strokePx
            line.alpha = alpha * Color.alpha(strokeColor) / 255
            canvas.drawPath(path, line)
        }
    }

    override fun getOutline(outline: android.graphics.Outline) {
        val b = bounds
        cutPath(path, b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), cutPx)
        outline.setShape(path)
        outline.alpha = alpha / 255f
    }

    override fun setAlpha(alpha: Int) { this.alpha = alpha; invalidateSelf() }
    override fun getAlpha(): Int = alpha
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { fill.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}
