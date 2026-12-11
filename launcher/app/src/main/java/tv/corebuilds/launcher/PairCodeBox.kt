package tv.corebuilds.launcher

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The pairing code box Core Keys draws over the TV's "Pair device with pairing code" screen.
 * Google TV shows the code and its address in the right-hand column (TvSettings'
 * pairing_code_guided_action), so the box sits low on the left, kept short. Any remote works: Up and
 * Down change a digit, Left and Right move, number keys type, OK pairs, Back gives up.
 */
internal class PairCodeBox(context: Context, private val onSubmit: (String) -> Unit, private val onCancel: () -> Unit) : FrameLayout(context) {
    private val digits = IntArray(6)
    private var at = 0
    private var typed = 0
    private val boxes = ArrayList<TextView>()
    private val status: TextView
    private var busy = false

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(20), context.dp(14), context.dp(20), context.dp(14))
            background = GradientDrawable().apply {
                cornerRadius = context.dp(16).toFloat()
                setColor(0xFF11161B.toInt())
                setStroke(context.dp(1), 0xFF29313D.toInt())
            }
            elevation = context.dp(12).toFloat()
        }
        card.addView(context.eyebrow(context.getString(R.string.pair_eyebrow), 0xFF22D3EE.toInt(), sizeSp = 10f))
        card.addView(context.text(context.getString(R.string.pair_body), 15f, 0xFFE6EDF3.toInt(), weight = 500, maxLines = 2).apply {
            setPadding(0, context.dp(6), 0, 0)
        })
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, context.dp(10), 0, context.dp(8)) }
        repeat(6) { i ->
            val box = context.text("0", 24f, 0xFFE6EDF3.toInt(), weight = 600).apply {
                typeface = Voice.mono
                gravity = Gravity.CENTER
            }
            boxes += box
            row.addView(box, LinearLayout.LayoutParams(context.dp(38), context.dp(46)).apply { if (i > 0) marginStart = context.dp(if (i == 3) 14 else 6) })
        }
        card.addView(row)
        status = context.text(context.getString(R.string.pair_hint), 12f, 0xFFAAB4C0.toInt(), maxLines = 3)
        card.addView(status)
        addView(card, LayoutParams(context.dp(340), LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
            setMargins(context.dp(32), 0, 0, context.dp(24))
        })
        paint()
    }

    val code: String get() = digits.joinToString("")

    private fun paint() {
        boxes.forEachIndexed { i, box ->
            box.text = if (i < typed || i == at) digits[i].toString() else "·"
            box.background = GradientDrawable().apply {
                cornerRadius = context.dp(10).toFloat()
                setColor(if (i == at && !busy) 0xFF0F2C35.toInt() else 0xFF182129.toInt())
                setStroke(context.dp(if (i == at && !busy) 2 else 1), if (i == at && !busy) 0xFF22D3EE.toInt() else 0xFF29313D.toInt())
            }
        }
    }

    /** What the launcher says about the pairing: shown under the code. */
    fun show(state: String, detail: String) {
        busy = state == AdbSetup.PAIRING || state == AdbSetup.RUNNING
        status.setTextColor(if (state == AdbSetup.WRONG || state == AdbSetup.FAILED) 0xFFF87171.toInt() else 0xFFAAB4C0.toInt())
        status.text = when (state) {
            AdbSetup.PAIRING -> context.getString(R.string.pair_working)
            AdbSetup.RUNNING -> context.getString(R.string.pair_running)
            AdbSetup.DONE -> detail.split('/').let { context.getString(R.string.pair_done, it.getOrNull(0)?.toIntOrNull() ?: 0, it.getOrNull(1)?.toIntOrNull() ?: 0) }
            AdbSetup.WRONG -> context.getString(R.string.pair_wrong)
            AdbSetup.FAILED -> context.getString(R.string.pair_failed, detail)
            else -> context.getString(R.string.pair_hint)
        }
        if (state == AdbSetup.WRONG) { typed = 0; at = 0; digits.fill(0) }
        paint()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return true
        if (busy) return true
        val k = event.keyCode
        when {
            k in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 || k in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> {
                digits[at] = if (k <= KeyEvent.KEYCODE_9) k - KeyEvent.KEYCODE_0 else k - KeyEvent.KEYCODE_NUMPAD_0
                typed = maxOf(typed, at + 1)
                if (at < 5) at++ else submit()
            }
            k == KeyEvent.KEYCODE_DPAD_UP -> { digits[at] = (digits[at] + 1) % 10; typed = maxOf(typed, at + 1) }
            k == KeyEvent.KEYCODE_DPAD_DOWN -> { digits[at] = (digits[at] + 9) % 10; typed = maxOf(typed, at + 1) }
            k == KeyEvent.KEYCODE_DPAD_LEFT -> if (at > 0) at--
            k == KeyEvent.KEYCODE_DPAD_RIGHT -> if (at < 5) { typed = maxOf(typed, at + 1); at++ }
            k == KeyEvent.KEYCODE_DEL -> { if (at > 0) at--; digits[at] = 0; typed = minOf(typed, at) }
            k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER -> submit()
            k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE -> { onCancel(); return true }
            else -> return false
        }
        paint()
        return true
    }

    private fun submit() {
        typed = 6
        busy = true
        paint()
        onSubmit(code)
    }
}
