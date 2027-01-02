package tv.corebuilds.eq.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import tv.corebuilds.eq.R
import kotlin.math.ln
import kotlin.math.max

/**
 * Home's curve, drawn to be read from a sofa: the sound without correction and
 * the sound expected with it, or one tone curve for a profile that was never
 * measured. The side being heard is solid, the other dotted. No dB grid and no
 * frequencies in Hz; the exact numbers are in Manual EQ, Profiles and Details.
 *
 * With a target, the curves are drawn against it, so the straight line is the
 * sound being aimed for. Targets ask for more bass and less treble; drawn
 * without that, a room that is exactly right looks wrong.
 *
 * "Expected" is the measurement plus the EQ that was asked for. It is a
 * calculation, not a second measurement.
 */
class RoomCurveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val dp = resources.displayMetrics.density
    private val zeroPaint = Paint().apply {
        color = ContextCompat.getColor(context, R.color.cb_card_focus)
        strokeWidth = dp
    }
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 3.5f * dp
    }
    private val dotted = Paint(solid).apply {
        strokeWidth = 2f * dp
        pathEffect = DashPathEffect(floatArrayOf(dp, 5.5f * dp), 0f)
    }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.cb_slate)
        textSize = resources.getDimension(R.dimen.cb_text_data)
        typeface = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.outfit)
    }
    private val axis = listOf(R.string.curve_bass, R.string.curve_voices, R.string.curve_treble).map(context::getString)
    private val expectedColor = ContextCompat.getColor(context, R.color.cb_signal_cyan)
    private val roomColor = ContextCompat.getColor(context, R.color.cb_ink)
    private val restColor = ContextCompat.getColor(context, R.color.cb_slate)

    private var hz = DoubleArray(0)
    private var room: DoubleArray? = null
    private var expected = DoubleArray(0)
    private var hearingExpected = true
    private val path = Path()

    fun setCurves(hz: DoubleArray, room: DoubleArray?, expected: DoubleArray, hearingExpected: Boolean, target: DoubleArray? = null) {
        require(expected.size == hz.size && (room == null || room.size == hz.size) && (target == null || target.size == hz.size))
        this.hz = hz
        this.room = room?.let { against(it, target) }
        this.expected = against(expected, target)
        this.hearingExpected = hearingExpected
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (hz.size < 2 || width == 0 || height == 0) return
        val inset = solid.strokeWidth
        val bottom = height - axisPaint.textSize - 10f * dp
        val values = (expected.asSequence() + (room?.asSequence() ?: emptySequence())).filter { it.isFinite() }
        // Never zoom in on a nearly flat curve: small steps must look small.
        val top = max(6.0, values.maxOrNull() ?: 0.0)
        val low = minOf(-6.0, values.minOrNull() ?: 0.0)
        fun y(db: Double) = (inset + (top - db) / (top - low) * (bottom - 2 * inset)).toFloat()
        val from = ln(hz.first())
        val span = ln(hz.last()) - from
        fun x(f: Double) = (inset + (ln(f) - from) / span * (width - 2 * inset)).toFloat()

        canvas.drawLine(0f, y(0.0), width.toFloat(), y(0.0), zeroPaint)
        val measured = room
        if (measured == null) {
            curve(canvas, expected, ::x, ::y, if (hearingExpected) solid else dotted, expectedColor)
        } else if (hearingExpected) {
            curve(canvas, measured, ::x, ::y, dotted, restColor)
            curve(canvas, expected, ::x, ::y, solid, expectedColor)
        } else {
            curve(canvas, expected, ::x, ::y, dotted, expectedColor)
            curve(canvas, measured, ::x, ::y, solid, roomColor)
        }
        val base = height - 4f * dp
        canvas.drawText(axis[0], 0f, base, axisPaint)
        canvas.drawText(axis[1], (width - axisPaint.measureText(axis[1])) / 2f, base, axisPaint)
        canvas.drawText(axis[2], width - axisPaint.measureText(axis[2]), base, axisPaint)
    }

    /** Smooth through every point; a missing band leaves a gap, never an invented line. */
    private fun curve(canvas: Canvas, db: DoubleArray, x: (Double) -> Float, y: (Double) -> Float, paint: Paint, color: Int) {
        path.reset()
        var start = 0
        while (start < hz.size) {
            if (!db[start].isFinite()) { start++; continue }
            var end = start
            while (end + 1 < hz.size && db[end + 1].isFinite()) end++
            run(FloatArray(end - start + 1) { x(hz[start + it]) }, FloatArray(end - start + 1) { y(db[start + it]) })
            start = end + 1
        }
        paint.color = color
        canvas.drawPath(path, paint)
    }

    private fun run(px: FloatArray, py: FloatArray) {
        val slope = monotoneSlopes(px, py)
        path.moveTo(px[0], py[0])
        for (i in 1 until px.size) {
            val third = (px[i] - px[i - 1]) / 3f
            path.cubicTo(
                px[i - 1] + third, py[i - 1] + slope[i - 1] * third,
                px[i] - third, py[i] - slope[i] * third,
                px[i], py[i]
            )
        }
    }

    companion object {
        internal fun against(db: DoubleArray, target: DoubleArray?): DoubleArray =
            if (target == null) db else DoubleArray(db.size) { db[it] - target[it] }

        /**
         * Slopes for a cubic through every point that never passes a measured
         * peak or dip: flat where the direction turns, the harmonic mean of the
         * two sides elsewhere.
         */
        internal fun monotoneSlopes(x: FloatArray, y: FloatArray): FloatArray {
            val step = FloatArray(max(0, x.size - 1)) { (y[it + 1] - y[it]) / (x[it + 1] - x[it]) }
            return FloatArray(x.size) { i ->
                when {
                    step.isEmpty() -> 0f
                    i == 0 -> step.first()
                    i == x.size - 1 -> step.last()
                    step[i - 1] * step[i] <= 0f -> 0f
                    else -> 2f * step[i - 1] * step[i] / (step[i - 1] + step[i])
                }
            }
        }
    }
}
