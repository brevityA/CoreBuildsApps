package tv.corebuilds.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Rect
import android.graphics.Typeface
import android.view.View
import java.util.Calendar
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** How the clock widget draws the time. Standard is the line of text it always was. */
internal enum class ClockFace(val label: Int) {
    STANDARD(R.string.face_standard), BIG(R.string.face_big), OUTLINE(R.string.face_outline),
    STACKED(R.string.face_stacked), DIAL(R.string.face_dial), HEXAGON(R.string.face_hexagon);

    /** Stands beside the date and weather; the others sit over them, or alone. */
    val beside get() = this == STACKED || this == DIAL || this == HEXAGON

    /** The time and nothing else. */
    val alone get() = this == BIG

    /** Hexagon's outline fills with the seconds, except on a TV on Light effects: there it follows the minutes. */
    fun seconds(light: Boolean) = this == HEXAGON && !light
}

/** Draws every [ClockFace] but Standard, as large as its box lets it. It keeps no timer: [at] is set by the widget's own tick. */
@SuppressLint("ViewConstructor")
internal class ClockFaceView(context: Context) : View(context) {
    var face = ClockFace.STANDARD
        set(value) { if (field != value) { field = value; requestLayout(); invalidate() } }
    var at = 0L
        set(value) { if (field != value) { field = value; invalidate() } }
    /** The most of the widget's width a face takes: with words beside it, about half. */
    var share = 1f
        set(value) { if (field != value) { field = value; requestLayout() } }
    private var main = 0
    private var accent = 0
    private var shadow = false
    private var bold: Typeface = Typeface.DEFAULT
    private var size = 1f

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val path = Path()
    private val part = Path()
    private val measure = PathMeasure()
    private val bounds = Rect()
    private val calendar: Calendar = Calendar.getInstance()

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** [text]: the widget's text size, which only ever makes a face smaller: it already fills its box. */
    fun colours(main: Int, accent: Int, shadow: Boolean, bold: Typeface, text: Float) {
        if (this.main == main && this.accent == accent && this.shadow == shadow && this.bold == bold && size == min(1f, text)) return
        this.main = main; this.accent = accent; this.shadow = shadow; this.bold = bold; size = min(1f, text)
        invalidate()
    }

    /** Beside the text a face is as wide as it is tall (Stacked a little less), and never over its [share]. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val room = MeasureSpec.getSize(widthMeasureSpec)
        val w = if (face.beside && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.EXACTLY) min(if (face == ClockFace.STACKED) h * 4 / 5 else h, (room * share).toInt()) else room
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        calendar.timeZone = java.util.TimeZone.getDefault()
        calendar.timeInMillis = at
        val minute = calendar.get(Calendar.MINUTE)
        if (shadow) paint.setShadowLayer(context.dp(6).toFloat(), 0f, context.dp(1).toFloat(), 0xCC000000.toInt()) else paint.clearShadowLayer()
        when (face) {
            ClockFace.STANDARD -> Unit
            ClockFace.BIG -> { paint.style = Paint.Style.FILL; paint.color = main; text(canvas, time(minute), 0f, 0f, width.toFloat(), height.toFloat()) }
            ClockFace.OUTLINE -> outline(canvas, time(minute))
            ClockFace.STACKED -> {
                paint.style = Paint.Style.FILL
                val gap = height * 0.05f
                val half = (height - gap) / 2
                // One size for both, from the widest digits, so they do not change size as the time does.
                val s = fit("88", width.toFloat(), half)
                paint.color = main
                text(canvas, String.format(Locale.getDefault(), "%02d", hour()), 0f, 0f, width.toFloat(), half, s)
                paint.color = accent
                text(canvas, String.format(Locale.getDefault(), "%02d", minute), 0f, half + gap, width.toFloat(), half, s)
            }
            ClockFace.DIAL -> dial(canvas, minute)
            ClockFace.HEXAGON -> hexagon(canvas, minute)
        }
    }

    private fun hour(): Int = if (CoreTime.is24(context)) calendar.get(Calendar.HOUR_OF_DAY) else calendar.get(Calendar.HOUR).let { if (it == 0) 12 else it }

    /** Without AM or PM, as in the top bar. */
    private fun time(minute: Int) = if (CoreTime.is24(context)) String.format(Locale.getDefault(), "%02d:%02d", hour(), minute) else String.format(Locale.getDefault(), "%d:%02d", hour(), minute)

    /** The text size at which [text] fits [w] by [h]. */
    private fun fit(text: String, w: Float, h: Float): Float {
        paint.typeface = bold
        paint.textSize = 100f
        paint.getTextBounds(text, 0, text.length, bounds)
        return 100f * min(w / bounds.width().coerceAtLeast(1), h / bounds.height().coerceAtLeast(1)) * size * 0.98f
    }

    private fun text(canvas: Canvas, text: String, x: Float, y: Float, w: Float, h: Float, at: Float = fit(text, w, h)) {
        paint.typeface = bold
        paint.textSize = at
        paint.getTextBounds(text, 0, text.length, bounds)
        canvas.drawText(text, x + (w - bounds.width()) / 2 - bounds.left, y + (h - bounds.height()) / 2 - bounds.top, paint)
    }

    private fun outline(canvas: Canvas, text: String) {
        val stroke = (height * 0.035f).coerceIn(context.dp(1).toFloat(), context.dp(3).toFloat())
        paint.style = Paint.Style.FILL
        paint.textSize = fit(text, width - 2 * stroke, height - 2 * stroke)
        paint.getTextBounds(text, 0, text.length, bounds)
        paint.getTextPath(text, 0, text.length, stroke - bounds.left, (height - bounds.height()) / 2f - bounds.top, path)
        // The font draws a digit from parts that overlap: joined, or their edges would cross inside it.
        part.reset()
        part.op(path, Path.Op.UNION)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.color = main
        canvas.drawPath(part, paint)
    }

    private fun dial(canvas: Canvas, minute: Int) {
        val r = min(width, height) / 2f * size * 0.96f
        val cx = width / 2f
        val cy = height / 2f
        paint.style = Paint.Style.STROKE
        for (i in 0 until 12) {
            val quarter = i % 3 == 0
            paint.color = if (quarter) main else Accent.withAlpha(main, 0x99)
            paint.strokeWidth = r * if (quarter) 0.055f else 0.035f
            hand(canvas, cx, cy, i * 30f, r * if (quarter) 0.80f else 0.88f, r * 0.97f)
        }
        paint.color = main
        // Twice: the second time without shadows, or one hand's would grey the other.
        repeat(if (shadow) 2 else 1) {
            paint.strokeWidth = r * 0.095f
            hand(canvas, cx, cy, (calendar.get(Calendar.HOUR) + minute / 60f) * 30f, 0f, r * 0.48f)
            paint.strokeWidth = r * 0.06f
            hand(canvas, cx, cy, minute * 6f, 0f, r * 0.74f)
            paint.clearShadowLayer()
        }
        paint.style = Paint.Style.FILL
        paint.color = accent
        canvas.drawCircle(cx, cy, r * 0.085f, paint)
    }

    private fun hand(canvas: Canvas, cx: Float, cy: Float, degrees: Float, from: Float, to: Float) {
        val a = Math.toRadians(degrees - 90.0)
        val x = cos(a).toFloat()
        val y = sin(a).toFloat()
        canvas.drawLine(cx + x * from, cy + y * from, cx + x * to, cy + y * to, paint)
    }

    private fun hexagon(canvas: Canvas, minute: Int) {
        val stroke = min(width, height) * 0.055f
        val r = min(width, height) / 2f * size - stroke
        val cx = width / 2f
        val cy = height / 2f
        path.reset()
        for (i in 0..6) {
            val a = Math.toRadians(-90.0 + 60.0 * (i % 6))
            val x = cx + r * cos(a).toFloat()
            val y = cy + r * sin(a).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.color = Accent.withAlpha(main, 0x33)
        canvas.drawPath(path, paint)
        val done = (if (face.seconds(Performance.light)) calendar.get(Calendar.SECOND) else minute) / 60f
        if (done > 0f) {
            measure.setPath(path, false)
            part.reset()
            measure.getSegment(0f, measure.length * done, part, true)
            paint.color = accent
            canvas.drawPath(part, paint)
        }
        paint.style = Paint.Style.FILL
        paint.color = main
        val w = r * 1.35f
        // The widest time sets the size, so it holds still from 9:59 to 10:00.
        text(canvas, time(minute), cx - w / 2, cy - r / 2, w, r, fit("88:88", w, r))
    }
}
