package tv.corebuilds.iconpack

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat

/**
 * A to Z beside Home's grid, for remotes without channel buttons.
 *
 * One focus stop, not twenty-seven: UP and DOWN move the letter while the strip
 * has the cursor, and only leave it at its ends. Letters with no icons are left
 * out, so every step moves the grid.
 */
class LetterStrip @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /** The letters to offer, in order. */
    var letters: List<Char> = emptyList()
        set(value) {
            if (field == value) return
            field = value
            if (current !in value) current = value.firstOrNull() ?: '#'
            invalidate()
        }

    /** The lit letter. */
    var current: Char = '#'
        set(value) {
            if (field == value) return
            field = value
            contentDescription = context.getString(R.string.letters_cd_fmt, value.toString())
            invalidate()
        }

    /** The cursor moved to this letter. */
    var onLetter: (Char) -> Unit = {}

    /** LEFT or OK on this letter; false when there is nowhere to go. */
    var onEnter: (Char) -> Boolean = { false }

    private val density = resources.displayMetrics.density
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = ResourcesCompat.getFont(context, R.font.outfit_medium)
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val idle = ContextCompat.getColor(context, R.color.cb_slate)
    private val cyan = ContextCompat.getColor(context, R.color.cb_signal_cyan)
    private val ink = ContextCompat.getColor(context, R.color.cb_cta_ink)

    private fun rowHeight(): Float =
        (height - paddingTop - paddingBottom) / letters.size.coerceAtLeast(1).toFloat()

    override fun onDraw(canvas: Canvas) {
        if (letters.isEmpty()) return
        val row = rowHeight()
        val centre = width / 2f
        val lit = letters.indexOf(current)
        letters.forEachIndexed { i, letter ->
            // The disc is wider than a row, so its neighbours step aside.
            val covered = isFocused && kotlin.math.abs(i - lit) == 1
            if (i != lit && !covered) drawLetter(canvas, letter, centre, paddingTop + row * (i + 0.5f), row, idle)
        }
        if (lit >= 0) {
            val radius = (if (isFocused) 12f else 8f) * density
            val y = (paddingTop + row * (lit + 0.5f)).coerceIn(radius, height - radius)
            if (isFocused) {
                fill.color = cyan
                canvas.drawCircle(centre, y, radius, fill)
            }
            drawLetter(canvas, letters[lit], centre, y, if (isFocused) 20f * density else row,
                if (isFocused) ink else cyan)
        }
    }

    private fun drawLetter(canvas: Canvas, letter: Char, x: Float, y: Float, row: Float, color: Int) {
        text.color = color
        text.textSize = (row * 0.82f).coerceAtMost(15f * density)
        canvas.drawText(letter.toString(), x, y - (text.ascent() + text.descent()) / 2f, text)
    }

    override fun onFocusChanged(gain: Boolean, direction: Int, from: android.graphics.Rect?) {
        super.onFocusChanged(gain, direction, from)
        invalidate()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_DOWN -> { step(1); true } // the foot of the strip is a stop
        KeyEvent.KEYCODE_DPAD_UP -> step(-1) || super.onKeyDown(keyCode, event)
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
            onEnter(current) || super.onKeyDown(keyCode, event)
        else -> super.onKeyDown(keyCode, event)
    }

    private fun step(by: Int): Boolean {
        val next = letters.getOrNull(letters.indexOf(current) + by) ?: return false
        current = next
        onLetter(next)
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (letters.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val at = ((event.y - paddingTop) / rowHeight()).toInt().coerceIn(letters.indices)
                if (letters[at] != current) {
                    current = letters[at]
                    onLetter(current)
                }
                return true
            }
            MotionEvent.ACTION_UP -> return performClick()
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
