package tv.corebuilds.launcher

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** One button on a setup step. [status] reads on the right ("On", "Off"); [selected] marks the current choice. */
internal data class SetupChoice(
    val title: String,
    val meta: String? = null,
    val status: String? = null,
    val statusOn: Boolean = false,
    val selected: Boolean = false,
    val primary: Boolean = false,
    val onSelect: () -> Unit,
)

/** A feature on the rundown: what it is and where to find it. */
internal data class SetupFeature(val title: String, val where: String)

internal data class SetupStep(
    val eyebrow: String,
    val title: String,
    val body: String,
    val choices: List<SetupChoice>,
    val features: List<SetupFeature> = emptyList(),
    /** Use the whole width (the side column steps aside): the feature tour. */
    val wide: Boolean = false,
)

/** Whether first-run setup has been finished or skipped. */
internal object Setup {
    private fun prefs(context: Context) = context.getSharedPreferences("setup", Context.MODE_PRIVATE)
    fun done(context: Context) = prefs(context).getBoolean("done_v1", false)
    fun markDone(context: Context, done: Boolean = true) = prefs(context).edit().putBoolean("done_v1", done).apply()
    /** Whether this install has shown its "What's new" (profiles, Undo everywhere, freeing memory). */
    fun seenNew(context: Context) = prefs(context).getBoolean("new_profiles_v1", false)
    fun markSeenNew(context: Context) = prefs(context).edit().putBoolean("new_profiles_v1", true).apply()
    /** Whether an app's rows in one section were offered (or chosen by hand): once per install. */
    fun sectionsOffered(context: Context) = prefs(context).getBoolean("sections_offered_v1", false)
    fun markSectionsOffered(context: Context, offered: Boolean = true) = prefs(context).edit().putBoolean("sections_offered_v1", offered).apply()
}

/**
 * First-run setup, full screen over Home: the Core mark and the step count on
 * the left, the step on the right. Steps are builders, so a step re-reads the
 * device (is Core the Home app, is the key service on) whenever it is shown
 * again, for instance on return from Android's settings. Up and Down walk the
 * buttons and stop at the ends; Back goes to the previous step, and on the
 * first step leaves setup.
 */
internal class SetupScreen(context: Context, onFinish: () -> Unit) : FrameLayout(context) {
    /** What finishing does: first-run setup's own end, or Make it yours'. */
    var onFinish: () -> Unit = onFinish
    private var steps: List<() -> SetupStep> = emptyList()
    /** Steps this run leaves out, by index (Simple setup skips the fine-tuning). Asked again at each move. */
    private var skip: (Int) -> Boolean = { false }
    var index = 0
        private set
    private val buttons = ArrayList<View>()
    private val stepLabel: TextView
    private val dots = LinearLayout(context)
    private val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
    private lateinit var scroller: android.widget.ScrollView
    private lateinit var side: LinearLayout
    private lateinit var divider: View

    val isOpen: Boolean get() = visibility == VISIBLE

    /** For the first draw after Core starts ([FirstDraw]): the background, the side column, then the step a kind at a time. */
    fun parts(): List<FirstDraw.Part> = listOf(FirstDraw.Part("setup", listOf(this)), FirstDraw.Part("setup side", listOf(side, divider))) +
        (0 until content.childCount).map { content.getChildAt(it) }.groupBy { it.javaClass.simpleName }.map { (kind, views) -> FirstDraw.Part("setup $kind", views) }

    init {
        visibility = GONE
        isClickable = true
        // Solid, with the configurator's soft cyan glow top right: Home behind would only muddy it.
        background = android.graphics.drawable.LayerDrawable(arrayOf(
            android.graphics.drawable.ColorDrawable(0xFF0A0D10.toInt()),
            GradientDrawable().apply {
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = context.dp(520).toFloat()
                setGradientCenter(0.85f, 0.1f)
                colors = intArrayOf(0x2222D3EE, 0x0022D3EE)
            },
        ))
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(context.dp(96), context.dp(40), context.dp(96), context.dp(32))
        }
        side = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        side.addView(CoreMark(context), LinearLayout.LayoutParams(context.dp(88), context.dp(88)))
        side.addView(context.text(wordmark(), 30f, context.getColor(R.color.cb_text), 600).apply {
            typeface = Voice.display
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(18) })
        side.addView(context.text(context.getString(R.string.setup_launcher), 16f, context.getColor(R.color.cb_text2)),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(6) })
        stepLabel = context.eyebrow("", context.getColor(R.color.cb_text2), sizeSp = 11f)
        side.addView(stepLabel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(40) })
        side.addView(dots, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(12) })
        row.addView(side, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.34f))
        divider = View(context).apply { setBackgroundColor(0x3329313D) }
        row.addView(divider, LinearLayout.LayoutParams(context.dp(1), LinearLayout.LayoutParams.MATCH_PARENT).apply { marginEnd = context.dp(56) })
        content.gravity = Gravity.CENTER_VERTICAL
        // Long steps scroll: the ScrollView brings the focused button into view.
        scroller = android.widget.ScrollView(context).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(context.dp(32))
            clipToPadding = false
            addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        row.addView(scroller, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.66f))
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    private fun wordmark(): CharSequence = android.text.SpannableString("Core Builds").apply {
        setSpan(GradientSpan(0xFF22D3EE.toInt(), CB_BLUE), 5, 11, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    /** [focusSelected]: land on the step's chosen option (setup reopened after a rebuild), not its first button. */
    fun open(steps: List<() -> SetupStep>, start: Int = 0, focusSelected: Boolean = false, skip: (Int) -> Boolean = { false }) {
        this.steps = steps
        this.skip = skip
        index = start.coerceIn(0, steps.lastIndex)
        while (index < steps.lastIndex && skip(index)) index++
        visibility = VISIBLE
        if (!focusSelected) {
            alpha = 0f
            animate().alpha(1f).setDuration(Motion.SHEET_MS).start()
        }
        render(focus = if (focusSelected) steps[index]().choices.indexOfFirst { it.selected }.coerceAtLeast(0) else 0)
    }

    fun next() {
        val to = (index + 1..steps.lastIndex).firstOrNull { !skip(it) }
        if (to != null) { index = to; render(focus = 0) } else finish()
    }

    /** Back: the previous step, or out of setup from the first. */
    fun back() {
        val to = (index - 1 downTo 0).firstOrNull { !skip(it) }
        if (to != null) { index = to; render(focus = 0) } else finish()
    }

    fun finish() {
        visibility = GONE
        onFinish()
    }

    /** Re-read the current step (after a setting changed or the user came back from Android's settings). */
    fun refresh() {
        if (!isOpen) return
        val focused = buttons.indexOfFirst { it.hasFocus() || it.isFocused }.coerceAtLeast(0)
        render(focused)
    }

    /** Up/Down walk the buttons; OK and Back go through the normal key path. */
    fun handleKey(event: KeyEvent): Boolean {
        val step = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> -1
            KeyEvent.KEYCODE_DPAD_DOWN -> 1
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> 0
            else -> return false
        }
        if (event.action == KeyEvent.ACTION_DOWN && step != 0) {
            val at = buttons.indexOfFirst { it.isFocused }
            val to = (if (at < 0) 0 else at + step).coerceIn(0, buttons.lastIndex)
            buttons.getOrNull(to)?.requestFocus()
        }
        return true
    }

    private fun render(focus: Int) {
        val step = steps[index]()
        val c = context
        // Counted over the steps this run shows: Simple setup is shorter.
        val shown = steps.indices.filter { it == index || !skip(it) }
        stepLabel.text = c.getString(R.string.setup_step, shown.indexOf(index) + 1, shown.size).uppercase(java.util.Locale.getDefault())
        // One question on its own is not a step of anything.
        stepLabel.visibility = if (shown.size > 1) VISIBLE else INVISIBLE
        dots.visibility = stepLabel.visibility
        dots.removeAllViews()
        for (i in shown) {
            // Core Signal's step marks: done and to-come steps as diamonds, this one a cut accent bar.
            dots.addView(View(c).apply {
                background = if (i == index) HexPlate(c, Accent.primary, cutDp = 3f)
                else GradientDrawable().apply { setColor(if (i < index) Accent.withAlpha(Accent.primary, 0x99) else 0x6629313D) }
                if (i != index) rotation = 45f
            }, LinearLayout.LayoutParams(c.dp(if (i == index) 28 else 7), c.dp(if (i == index) 6 else 7)).apply { marginEnd = c.dp(10); gravity = Gravity.CENTER_VERTICAL })
        }
        side.visibility = if (step.wide) GONE else VISIBLE
        divider.visibility = if (step.wide) GONE else VISIBLE
        content.removeAllViews()
        buttons.clear()
        scroller.scrollTo(0, 0)
        content.setPadding(c.dp(8), c.dp(if (step.wide) 4 else 24), c.dp(8), c.dp(if (step.wide) 4 else 24))
        content.addView(c.tagChip(step.eyebrow).apply {
            background = HexPlate(c, 0, Accent.withAlpha(Accent.primary, 0x66), cutDp = 6f)
            setPadding(c.dp(12), c.dp(4), c.dp(12), c.dp(4))
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.core_diamond, 0, 0, 0)
            compoundDrawablePadding = c.dp(8)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        content.addView(c.text(step.title, 36f, c.getColor(R.color.cb_text), 700, maxLines = 2).apply { typeface = Voice.display },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(12) })
        content.addView(c.text(step.body, 16f, c.getColor(R.color.cb_text2), maxLines = 4).apply { setLineSpacing(0f, 1.2f) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(10); bottomMargin = c.dp(20) })
        if (step.features.isNotEmpty()) content.addView(featureGrid(step.features),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = c.dp(20) })
        val list = if (step.features.isNotEmpty()) LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false; clipToPadding = false } else content
        for (choice in step.choices) {
            val b = button(choice)
            buttons += b
            if (list === content) {
                content.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = c.dp(8) })
            } else {
                list.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = c.dp(12) })
            }
        }
        if (list !== content) content.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        // In the rundown the buttons sit side by side, so Left/Right walk them too.
        val across = list !== content
        buttons.forEachIndexed { i, v ->
            v.setOnKeyListener { _, code, e ->
                if (!across || e.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                val d = when (code) { KeyEvent.KEYCODE_DPAD_LEFT -> -1; KeyEvent.KEYCODE_DPAD_RIGHT -> 1; else -> 0 }
                if (d == 0) false else { buttons.getOrNull((i + d).coerceIn(0, buttons.lastIndex))?.requestFocus(); true }
            }
        }
        buttons.getOrNull(focus.coerceIn(0, (buttons.size - 1).coerceAtLeast(0)))?.let { v ->
            v.requestFocus()
            // Not laid out yet, so the ScrollView could not bring it into view: once it is, do.
            scroller.post { if (v.isFocused) v.requestRectangleOnScreen(android.graphics.Rect(0, 0, v.width, v.height), true) }
        }
    }

    private fun featureGrid(features: List<SetupFeature>): View {
        val c = context
        val grid = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val across = if (features.size > 9) 4 else 3
        features.chunked(across).forEach { rowItems ->
            val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
            rowItems.forEach { f ->
                val tile = LinearLayout(c).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(c.dp(14), c.dp(10), c.dp(14), c.dp(10))
                    background = HexPlate(c, 0xE6151923.toInt(), 0x5229313D, edge = Accent.primary, cutDp = 12f)
                }
                tile.addView(c.eyebrow(f.title, c.getColor(R.color.cb_text), sizeSp = 12f, tracking = 0.08f).apply { typeface = android.graphics.Typeface.create(Voice.mono, android.graphics.Typeface.BOLD) })
                tile.addView(c.text(f.where, 12f, c.getColor(R.color.cb_text2), maxLines = 2).apply { setLineSpacing(0f, 1.1f) },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(4) })
                row.addView(tile, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = c.dp(10) })
            }
            repeat(across - rowItems.size) { row.addView(View(c), LinearLayout.LayoutParams(0, 1, 1f).apply { marginEnd = c.dp(10) }) }
            grid.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = c.dp(10) })
        }
        return grid
    }

    private fun button(choice: SetupChoice): View {
        val c = context
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(c.dp(20), c.dp(11), c.dp(20), c.dp(11))
            isFocusable = true
            isClickable = true
            contentDescription = listOfNotNull(choice.title, choice.status, choice.meta).joinToString(". ")
            setOnClickListener { choice.onSelect() }
        }
        val texts = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val title = c.text(choice.title, 18f, c.getColor(R.color.cb_text), 600)
        texts.addView(title)
        val meta = choice.meta?.let { c.text(it, 13f, c.getColor(R.color.cb_text2), maxLines = 2) }
        meta?.let { texts.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(3) }) }
        box.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        if (choice.selected) {
            // The chosen one carries Core's Ember diamond rather than a tick.
            box.addView(android.widget.ImageView(c).apply {
                setImageResource(R.drawable.core_diamond)
                contentDescription = null
            }, LinearLayout.LayoutParams(c.dp(14), c.dp(14)).apply { marginStart = c.dp(12) })
        }
        choice.status?.let {
            box.addView(c.eyebrow(it, if (choice.statusOn) Accent.primary else c.getColor(R.color.cb_text2), sizeSp = 11f).apply {
                setPadding(c.dp(10), c.dp(5), c.dp(10), c.dp(5))
                background = HexPlate(c, 0, if (choice.statusOn) Accent.withAlpha(Accent.primary, 0x88) else 0x6629313D, cutDp = 6f)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = c.dp(12) })
        }
        fun paint(focused: Boolean) {
            // Core Signal cards: hex-cut Panel Ink, the edge light on top; focus traces the cut in the accent.
            box.background = when {
                focused -> HexPlate(c, Accent.withAlpha(Accent.primary, 0x26), Accent.primary, strokeDp = 2f, cutDp = 14f)
                choice.primary -> HexPlate(c, 0xE6151923.toInt(), Accent.withAlpha(Accent.primary, 0x66), edge = Accent.primary, cutDp = 14f)
                else -> HexPlate(c, 0xCC151923.toInt(), 0x5229313D, edge = if (choice.selected) Accent.primary else 0, cutDp = 14f)
            }
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        }
        paint(false)
        box.setOnFocusChangeListener { v, has -> paint(has); v.animateFocus(has, 1.02f) }
        return box
    }
}
