package tv.corebuilds.launcher

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * The card Home shows over itself when a new version is out ("Core 0.3.4 is
 * out", what's new, what's fixed, Update now / Later), and once after an
 * update ("You're on Core 0.3.4"). Focus stays on its buttons: Left and Right
 * walk them, Back is the last one.
 */
internal class UpdatePrompt(context: Context) : FrameLayout(context) {
    data class Action(val label: String, val primary: Boolean, val run: () -> Unit)

    private val card = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        // The focused button grows 4%: let it, instead of shaving its edge.
        clipChildren = false
        clipToPadding = false
        setPadding(context.dp(44), context.dp(36), context.dp(44), context.dp(32))
        background = GradientDrawable().apply {
            cornerRadius = context.dp(24).toFloat()
            setColor(0xF50E1318.toInt())
            setStroke(context.dp(1), 0x6629313D)
        }
    }
    private val buttons = ArrayList<View>()
    private var actions: List<Action> = emptyList()
    /** What had focus before the card: it gets it back. */
    private var before: View? = null

    val isOpen: Boolean get() = visibility == VISIBLE

    /**
     * Home keeps working behind the card: a reload after resume puts focus back
     * on the last app card. While the card is open, focus that lands outside it
     * comes straight back to the first button, and the card returns it to that
     * newer view when it closes.
     */
    private val holdFocus = ViewTreeObserver.OnGlobalFocusChangeListener { _, now ->
        if (!isOpen || buttons.isEmpty() || (now != null && inside(now))) return@OnGlobalFocusChangeListener
        if (now != null) before = now
        post { if (isOpen && buttons.none { it.isFocused }) buttons.firstOrNull()?.requestFocus() }
    }

    private fun inside(v: View): Boolean {
        var p: View? = v
        while (p != null) {
            if (p === this) return true
            p = p.parent as? View
        }
        return false
    }

    init {
        visibility = GONE
        isClickable = true
        setBackgroundColor(0xD905080B.toInt())
        addView(card, LayoutParams(context.dp(CARD_DP), LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    fun show(eyebrow: String, title: String, subtitle: String, added: List<Updates.Note>, fixed: List<Updates.Note>, actions: List<Action>) {
        val c = context
        this.actions = actions
        before = rootView?.findFocus()?.takeIf { it !== this }
        card.removeAllViews()
        buttons.clear()
        card.addView(c.tagChip(eyebrow), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        card.addView(c.text(title, 34f, c.getColor(R.color.cb_text), 700).apply { typeface = Voice.display },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(14) })
        card.addView(c.text(subtitle, 15f, c.getColor(R.color.cb_text2), maxLines = 2),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(8) })

        val columns = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        val lists = listOfNotNull(
            added.takeIf { it.isNotEmpty() }?.let { c.getString(R.string.update_prompt_new) to it },
            fixed.takeIf { it.isNotEmpty() }?.let { c.getString(R.string.update_prompt_fixed) to it },
        )
        if (lists.isEmpty()) {
            columns.addView(c.text(c.getString(R.string.update_prompt_none), 16f, c.getColor(R.color.cb_text)))
        }
        // Two columns hold four notes each at most; one column alone holds six.
        fillNotes(columns, lists, if (lists.size == 2) 4 else 6)
        card.addView(columns, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(26) })

        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false; clipToPadding = false }
        actions.forEach { a ->
            val b = button(a)
            buttons += b
            row.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = c.dp(12) })
        }
        card.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(30) })
        fitNotes(columns, lists)

        visibility = VISIBLE
        alpha = 0f
        card.translationY = c.dp(24).toFloat()
        animate().alpha(1f).setDuration(Motion.ms(220)).start()
        card.animate().translationY(0f).setDuration(Motion.ms(260)).start()
        buttons.firstOrNull()?.requestFocus()
        viewTreeObserver.removeOnGlobalFocusChangeListener(holdFocus)
        viewTreeObserver.addOnGlobalFocusChangeListener(holdFocus)
    }

    /**
     * Takes notes away, the last first, until the card fits the screen. Without this a long
     * release pushed the buttons off it: a button with no height takes no focus, so OK did nothing.
     */
    private fun fitNotes(columns: LinearLayout, lists: List<Pair<String, List<Updates.Note>>>) {
        val screen = rootView?.height?.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val room = screen - context.dp(12) * 2
        val width = MeasureSpec.makeMeasureSpec(context.dp(CARD_DP), MeasureSpec.EXACTLY)
        val any = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        var shown = if (lists.size == 2) 4 else 6
        card.measure(width, any)
        while (lists.isNotEmpty() && card.measuredHeight > room && shown > 0) {
            shown--
            fillNotes(columns, lists, shown)
            card.measure(width, any)
        }
    }

    /** The first [perColumn] notes of each list, and how many more the release notes have. */
    private fun fillNotes(columns: LinearLayout, lists: List<Pair<String, List<Updates.Note>>>, perColumn: Int) {
        if (lists.isEmpty()) return
        val c = context
        columns.removeAllViews()
        lists.forEachIndexed { i, (label, notes) ->
            val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            // Named in words, not only in colour: the label carries the meaning.
            col.addView(c.eyebrow(label, Accent.primary, sizeSp = 12f))
            notes.take(perColumn).forEach { n ->
                col.addView(c.text(n.title, 17f, c.getColor(R.color.cb_text), 600, maxLines = 2),
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(14) })
                n.detail?.let {
                    col.addView(c.text(it, 13f, c.getColor(R.color.cb_text2), maxLines = 2).apply { setLineSpacing(0f, 1.15f) },
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(3) })
                }
            }
            if (notes.size > perColumn) {
                col.addView(c.text(c.getString(R.string.update_prompt_more, notes.size - perColumn), 13f, c.getColor(R.color.cb_text2)),
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(10) })
            }
            columns.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i == 0 && lists.size == 2) marginEnd = c.dp(36)
            })
        }
    }

    fun close() {
        if (!isOpen) return
        viewTreeObserver.removeOnGlobalFocusChangeListener(holdFocus)
        visibility = GONE
        card.removeAllViews()
        buttons.clear()
        before?.takeIf { it.isAttachedToWindow && it.isShown }?.requestFocus()
        before = null
    }

    /** Back: the last action (Later, or OK). */
    fun back() {
        val last = actions.lastOrNull()
        close()
        last?.run?.invoke()
    }

    /** Keeps focus on the card's buttons; true when the key was used. */
    fun handleKey(event: KeyEvent): Boolean {
        val d = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> 0
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                // OK presses the focused button. With focus anywhere else it would
                // open the app card behind the card, so it takes focus back instead.
                if (buttons.any { it.isFocused }) return false
                buttons.firstOrNull()?.requestFocus()
                return true
            }
            else -> return false
        }
        if (event.action == KeyEvent.ACTION_DOWN && d != 0) {
            val at = buttons.indexOfFirst { it.isFocused }.coerceAtLeast(0)
            buttons.getOrNull((at + d).coerceIn(0, buttons.lastIndex))?.requestFocus()
        }
        if (buttons.none { it.isFocused }) buttons.firstOrNull()?.requestFocus()
        return true
    }

    private fun button(action: Action): View {
        val c = context
        val label = c.text(action.label, 18f, c.getColor(R.color.cb_text), 600)
        val box = FrameLayout(c).apply {
            setPadding(c.dp(28), c.dp(12), c.dp(28), c.dp(12))
            isFocusable = true
            isClickable = true
            contentDescription = action.label
            setOnClickListener { close(); action.run() }
            addView(label)
        }
        fun paint(focused: Boolean) {
            box.background = GradientDrawable().apply {
                cornerRadius = c.dp(14).toFloat()
                when {
                    focused -> { setColor((Accent.primary and 0x00FFFFFF) or 0x33000000); setStroke(c.dp(2), Accent.primary) }
                    action.primary -> { setColor(0xCC11161B.toInt()); setStroke(c.dp(1), (Accent.primary and 0x00FFFFFF) or 0x66000000) }
                    else -> { setColor(0x9911161B.toInt()); setStroke(c.dp(1), 0x6629313D) }
                }
            }
        }
        paint(false)
        box.setOnFocusChangeListener { v, has -> paint(has); v.animateFocus(has, 1.04f) }
        return box
    }

    private companion object {
        const val CARD_DP = 800
    }
}
