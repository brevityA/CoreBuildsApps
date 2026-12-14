package tv.corebuilds.launcher

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout

/**
 * A stack opened from its card: the stack's apps in one row on a dark strip
 * across the bottom. Left and Right walk it, OK opens an app, Up or Back
 * closes it and focus goes back to the card it came from.
 */
internal class StackTray(context: Context) : FrameLayout(context) {
    var onLaunch: (LaunchableApp) -> Unit = {}
    var onClosed: () -> Unit = {}

    private val strip = LinearLayout(context)
    private val row = LinearLayout(context)
    private val title = context.text("", 22f, context.getColor(R.color.cb_text), 700).apply { typeface = Voice.display }
    private val cards = ArrayList<View>()
    private var from: View? = null

    val isOpen get() = visibility == VISIBLE

    init {
        visibility = GONE
        isClickable = true
        setBackgroundColor(0x9905080B.toInt())
        strip.orientation = LinearLayout.VERTICAL
        strip.setPadding(context.dp(48), context.dp(24), context.dp(48), context.dp(32))
        strip.background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xF5080B0E.toInt(), 0xE00A0D10.toInt()))
        strip.addView(context.eyebrow(context.getString(R.string.stack_eyebrow), Accent.primary, sizeSp = 11f))
        strip.addView(title, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(6) })
        row.orientation = LinearLayout.HORIZONTAL
        row.clipChildren = false
        row.clipToPadding = false
        row.setPadding(context.dp(8), context.dp(18), context.dp(8), context.dp(10))
        val scroller = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            addView(row)
        }
        strip.addView(scroller)
        addView(strip, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
    }

    fun open(name: String, apps: List<LaunchableApp>, plate: IconPlate, origin: View) {
        if (apps.isEmpty()) return
        from = origin
        title.text = name
        row.removeAllViews()
        cards.clear()
        apps.forEach { app ->
            val card = AppCard(context, app, RowKind.FAVOURITES, showName = true, chosenPlate = plate).apply {
                isFocusable = true
                setOnClickListener { close(); onLaunch(app) }
            }
            cards += card
            row.addView(card, LinearLayout.LayoutParams(context.dp(176), context.dp(99)).apply { marginEnd = context.dp(20) })
        }
        visibility = VISIBLE
        alpha = 0f
        animate().alpha(1f).setDuration(Motion.ms(180)).start()
        cards.first().requestFocus()
    }

    fun close() {
        if (!isOpen) return
        visibility = GONE
        row.removeAllViews()
        cards.clear()
        from?.requestFocus()
        from = null
        onClosed()
    }

    fun handleKey(event: KeyEvent): Boolean {
        if (!isOpen) return false
        when (event.keyCode) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_UP -> { if (event.action == KeyEvent.ACTION_UP) close(); return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> return true
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    val at = cards.indexOfFirst { it.isFocused }.coerceAtLeast(0)
                    val next = (at + if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1).coerceIn(0, cards.lastIndex)
                    cards[next].requestFocus()
                }
                return true
            }
        }
        return false
    }
}
