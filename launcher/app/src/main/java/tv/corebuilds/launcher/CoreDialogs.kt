package tv.corebuilds.launcher

import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** Core's own short messages and pop-ups, drawn like Customise. */
internal object CorePlate {
    /** Core's panel shape: hex-cut in the Core look, rounded in the others. */
    fun of(context: Context, fill: Int, line: Int, cutDp: Int): Drawable =
        if (Look.current.cut) HexCutDrawable(intArrayOf(fill), line, context.dp(1).toFloat(), context.dp(cutDp).toFloat())
        else GradientDrawable().apply {
            setColor(fill)
            cornerRadius = context.dp(cutDp).toFloat()
            setStroke(context.dp(1), line)
        }

    /** A button: quiet at rest, the accent in focus. */
    fun button(context: Context): Drawable = StateListDrawable().apply {
        val lit = of(context, Accent.primary, Accent.primary, 9)
        addState(intArrayOf(android.R.attr.state_focused), lit)
        addState(intArrayOf(android.R.attr.state_pressed), lit)
        addState(intArrayOf(), of(context, context.getColor(R.color.cb_panel), context.getColor(R.color.cb_line), 9))
    }

    fun buttonText(context: Context) = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_pressed), intArrayOf()),
        intArrayOf(onAccent(), onAccent(), context.getColor(R.color.cb_text)))

    /** Dark or white, whichever reads better on the accent. */
    private fun onAccent(): Int = if (Palette.luminance(Accent.primary) > 0.18) 0xFF04131A.toInt() else 0xFFFFFFFF.toInt()
}

/**
 * A short message, always at the foot of the screen on the left: clear of Customise, which is on
 * the right, and over any pop-up. A new one takes the last one's place instead of waiting for it.
 */
internal object Notice {
    private var last: Toast? = null

    fun show(context: Context, message: CharSequence, long: Boolean = false) {
        last?.cancel()
        val length = if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
        // Android shows only its own plain bubble for an app that is not in front.
        val toast = if (LauncherActivity.inFront) drawn(context, message, length) else Toast.makeText(context, message, length)
        last = toast
        toast.show()
    }

    fun show(context: Context, message: Int) = show(context, context.getString(message))

    @Suppress("DEPRECATION")
    private fun drawn(context: Context, message: CharSequence, length: Int) = Toast(context).apply {
        view = plate(context, message)
        duration = length
        setGravity(Gravity.BOTTOM or Gravity.LEFT, context.dp(SIDE_DP), context.dp(FOOT_DP))
    }

    /** The message as Core draws it; Core Keys puts the same one over other apps. */
    fun plate(context: Context, message: CharSequence): View =
        context.text(message, 15f, context.getColor(R.color.cb_text), weight = 500, maxLines = 4).apply {
            id = android.R.id.message
            maxWidth = context.dp(MAX_W_DP)
            background = CorePlate.of(context, Palette.mix(context.getColor(R.color.cb_night), Accent.primary, 0.12f), Accent.primary, 10)
            setPadding(context.dp(20), context.dp(12), context.dp(20), context.dp(12))
        }

    const val SIDE_DP = 48
    const val FOOT_DP = 28
    private const val MAX_W_DP = 480
}

/** Shows [dialog] in Core's own style: its window, its words and its buttons. */
internal fun Context.showInCore(dialog: android.app.Dialog) {
    dialog.window?.setBackgroundDrawable(android.graphics.drawable.InsetDrawable(
        CorePlate.of(this, getColor(R.color.cb_night), getColor(R.color.cb_line), 18), dp(16)))
    dialog.show()
    CoreWindows.note(dialog.window?.decorView)
    if (dialog !is AlertDialog) return
    dialog.findViewById<TextView>(resources.getIdentifier("alertTitle", "id", "android"))?.apply {
        typeface = Voice.display
        setTextColor(getColor(R.color.cb_text))
    }
    dialog.findViewById<TextView>(android.R.id.message)?.apply {
        typeface = Type.outfit(context, 400)
        setTextColor(getColor(R.color.cb_text2))
    }
    for (which in intArrayOf(DialogInterface.BUTTON_POSITIVE, DialogInterface.BUTTON_NEUTRAL, DialogInterface.BUTTON_NEGATIVE)) dialog.getButton(which)?.apply {
        background = CorePlate.button(context)
        setTextColor(CorePlate.buttonText(context))
        typeface = Type.outfit(context, 600)
        isAllCaps = false
        stateListAnimator = null
        setPadding(dp(20), dp(8), dp(20), dp(8))
        (layoutParams as? LinearLayout.LayoutParams)?.let { it.marginEnd = dp(8); layoutParams = it }
    }
}

/**
 * Digits for a PIN, so no keyboard covers the screen: the arrows and OK, the remote's number keys,
 * or a keyboard. [field] holds what is typed, as dots.
 */
internal class PinPad(context: Context, maxDigits: Int, private val onDone: () -> Unit) : LinearLayout(context) {
    val field = EditText(context).apply {
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        filters = arrayOf(InputFilter.LengthFilter(maxDigits))
        isFocusable = false
        isCursorVisible = false
        showSoftInputOnFocus = false
        gravity = Gravity.CENTER
        textSize = 26f
        letterSpacing = 0.3f
        includeFontPadding = false
        // Dots from the start: Android shows the last digit for a moment, to whoever is watching.
        transformationMethod = Dots
        setTextColor(Accent.primary)
        background = CorePlate.of(context, context.getColor(R.color.cb_background), context.getColor(R.color.cb_line), 9)
        setPadding(0, 0, 0, 0)
    }
    private val first: View
    /** The last digit came from a number key: Enter on that keyboard means done, not the pad's focused digit. */
    private var typed = false

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        // 1 2 3 reads left to right in every language.
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        addView(field, LayoutParams(context.dp(KEY_W * 3 + GAP * 2), context.dp(44)).apply { bottomMargin = context.dp(10) })
        for (line in listOf("123", "456", "789")) addRow(line.map { digit(it) })
        addRow(listOf(
            ImageView(context).apply {
                setImageResource(R.drawable.pin_delete)
                imageTintList = CorePlate.buttonText(context)
                scaleType = ImageView.ScaleType.CENTER
                contentDescription = context.getString(R.string.pin_delete)
                key(this) { erase() }
            },
            digit('0'),
            label(context.getString(android.R.string.ok)).also { key(it) { onDone() } },
        ))
        first = (getChildAt(1) as LinearLayout).getChildAt(0)
    }

    private fun label(text: String) = context.text(text, 18f, context.getColor(R.color.cb_text), weight = 600).apply {
        gravity = Gravity.CENTER
        setTextColor(CorePlate.buttonText(context))
    }

    private fun digit(d: Char) = label(d.toString()).also { key(it) { typed = false; field.append(d.toString()) } }

    private fun key(view: View, press: () -> Unit) {
        view.background = CorePlate.button(context)
        view.isFocusable = true
        view.isClickable = true
        view.setOnClickListener { press() }
    }

    private fun addRow(keys: List<View>) = addView(LinearLayout(context).apply {
        keys.forEachIndexed { i, k -> addView(k, LayoutParams(context.dp(KEY_W), context.dp(40)).apply { if (i > 0) leftMargin = context.dp(GAP) }) }
    }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(6) })

    private fun erase() { field.text.let { if (it.isNotEmpty()) it.delete(it.length - 1, it.length) } }

    fun start() { first.requestFocus() }

    /** A key pressed while the pad is open; true when it was the pad's. */
    fun onKey(code: Int, event: KeyEvent): Boolean {
        val digit = when (code) {
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> code - KeyEvent.KEYCODE_0
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> code - KeyEvent.KEYCODE_NUMPAD_0
            else -> -1
        }
        val down = event.action == KeyEvent.ACTION_DOWN
        return when {
            digit >= 0 -> { if (down && event.repeatCount == 0) { typed = true; field.append(digit.toString()) }; true }
            code == KeyEvent.KEYCODE_DEL -> { if (down) erase(); true }
            typed && (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER) -> { if (down && event.repeatCount == 0) onDone(); true }
            else -> {
                // Moved with the arrows: Enter is the focused key's again.
                if (code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) typed = false
                false
            }
        }
    }

    private object Dots : android.text.method.PasswordTransformationMethod() {
        override fun getTransformation(source: CharSequence, view: View): CharSequence = object : CharSequence {
            override val length get() = source.length
            override fun get(index: Int) = '•'
            override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = "•".repeat(endIndex - startIndex)
            override fun toString() = "•".repeat(length)
        }
    }

    private companion object {
        const val KEY_W = 76
        const val GAP = 6
    }
}
