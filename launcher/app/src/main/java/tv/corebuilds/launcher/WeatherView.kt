package tv.corebuilds.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
import android.view.View

/** What the Weather widget draws, already in words: now, the coming hours and the days after today. */
internal data class Forecast(
    val symbol: String, val degrees: String, val sky: String, val hiLo: String, val place: String,
    val hours: List<Slot> = emptyList(), val days: List<Slot> = emptyList(),
) {
    data class Slot(val label: String, val symbol: String, val degrees: String, val low: String = "")
}

/**
 * The Weather widget's inside, drawn for its size: Small the sky and the temperature, Medium adds
 * the words and today's high and low, Wide the next days, Tall the next hours. Every text is made
 * smaller until it fits its place, and cut only after that.
 */
@SuppressLint("ViewConstructor")
internal class WeatherView(context: Context) : View(context) {
    var forecast: Forecast? = null
        set(value) { if (field != value) { field = value; invalidate() } }
    var size = WidgetSize.MEDIUM
        set(value) { if (field != value) { field = value; invalidate() } }
    /** The widget's size and text setting: 1 is a widget at 100%. */
    var scale = 1f
        set(value) { if (field != value) { field = value; invalidate() } }
    private var main = 0
    private var soft = 0
    private var accent = 0
    private var shadow = false
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun colours(main: Int, soft: Int, accent: Int, shadow: Boolean) {
        if (this.main == main && this.soft == soft && this.accent == accent && this.shadow == shadow) return
        this.main = main; this.soft = soft; this.accent = accent; this.shadow = shadow
        invalidate()
    }

    private fun sp(v: Float) = v * scale * resources.displayMetrics.density

    /** [text] with its middle at [cy], from [x] (or round it, [centre]); at most [room] wide. Gives the width it took. */
    private fun put(canvas: Canvas, text: String, x: Float, cy: Float, sp: Float, room: Float, weight: Int, color: Int, centre: Boolean = false): Float {
        if (text.isEmpty() || room <= 0f) return 0f
        paint.typeface = Type.outfit(context, weight)
        paint.color = color
        paint.textSize = sp(sp)
        val wide = paint.measureText(text)
        if (wide > room) paint.textSize *= (room / wide).coerceAtLeast(0.7f)
        val shown = if (paint.measureText(text) <= room + 1f) text else TextUtils.ellipsize(text, paint, room, TextUtils.TruncateAt.END).toString()
        val w = paint.measureText(shown)
        canvas.drawText(shown, if (centre) x - w / 2 else x, cy - (paint.ascent() + paint.descent()) / 2, paint)
        return w
    }

    /** The emoji form of a sky symbol: some of them are plain text signs without it. */
    private fun sky(symbol: String) = if (symbol.isEmpty()) "" else symbol + "\uFE0F"

    override fun onDraw(canvas: Canvas) {
        val f = forecast ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        if (shadow) paint.setShadowLayer(context.dp(6).toFloat(), 0f, context.dp(1).toFloat(), 0xCC000000.toInt()) else paint.clearShadowLayer()
        when (size) {
            WidgetSize.SMALL -> {
                put(canvas, sky(f.symbol), w / 2, h * 0.28f, 34f, w, 400, main, centre = true)
                put(canvas, f.degrees, w / 2, h * 0.74f, 34f, w, 600, main, centre = true)
            }
            WidgetSize.MEDIUM -> now(canvas, f, w, h)
            WidgetSize.WIDE -> if (f.days.isEmpty()) now(canvas, f, w, h) else {
                val left = w * 0.40f
                now(canvas, f, left, h, words = false)
                columns(canvas, f.days.take(5), left + sp(14f), w - left - sp(14f), h)
            }
            WidgetSize.TALL -> {
                val top = (h * 0.40f).coerceAtMost(sp(84f))
                now(canvas, f, w, top, words = false, line = f.hours.isNotEmpty())
                val rows = f.hours.take(5)
                if (rows.isEmpty()) return
                val row = (h - top) / rows.size
                rows.forEachIndexed { i, s ->
                    val y = top + row * (i + 0.5f)
                    put(canvas, s.label, 0f, y, 13f, w * 0.44f, 400, soft)
                    put(canvas, sky(s.symbol), w * 0.60f, y, 14f, w * 0.2f, 400, main, centre = true)
                    put(canvas, s.degrees, w * 0.88f, y, 15f, w * 0.24f, 600, main, centre = true)
                }
            }
        }
    }

    /** The place, the sky and the temperature, then the words and today's range under them. */
    private fun now(canvas: Canvas, f: Forecast, w: Float, h: Float, words: Boolean = true, line: Boolean = true) {
        val notes = listOf(if (words) f.sky else "", if (line || !words) f.hiLo else "").filter { it.isNotEmpty() }
        // What the lines need, so they sit together in the middle whatever is missing.
        val head = sp(42f)
        val note = sp(18f)
        val place = if (f.place.isEmpty()) 0f else sp(16f)
        var y = ((h - place - head - note * notes.size) / 2).coerceAtLeast(0f)
        if (place > 0f) { put(canvas, f.place, 0f, y + place / 2, 11f, w, 500, accent); y += place }
        val icon = put(canvas, sky(f.symbol), 0f, y + head / 2, 30f, w * 0.45f, 400, main)
        val gap = if (icon > 0f) sp(9f) else 0f
        put(canvas, f.degrees, icon + gap, y + head / 2, 36f, w - icon - gap, 600, main)
        y += head
        notes.forEach { put(canvas, it, 0f, y + note / 2, 13f, w, 400, soft); y += note }
    }

    private fun columns(canvas: Canvas, slots: List<Forecast.Slot>, x: Float, w: Float, h: Float) {
        val col = w / slots.size
        val room = col * 0.92f
        val step = (h / 4).coerceAtMost(sp(27f))
        val top = (h - step * 4) / 2
        slots.forEachIndexed { i, s ->
            val cx = x + col * (i + 0.5f)
            put(canvas, s.label, cx, top + step * 0.5f, 13f, room, 500, soft, centre = true)
            put(canvas, sky(s.symbol), cx, top + step * 1.5f, 18f, room, 400, main, centre = true)
            put(canvas, s.degrees, cx, top + step * 2.5f, 15f, room, 600, main, centre = true)
            put(canvas, s.low, cx, top + step * 3.5f, 13f, room, 400, soft, centre = true)
        }
    }
}
