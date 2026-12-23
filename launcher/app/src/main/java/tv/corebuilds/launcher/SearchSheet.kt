package tv.corebuilds.launcher

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * The search sheet over Home: a field at the top, results under it as you
 * type. Down leaves the field for the results, OK runs one, Back closes.
 * The first result runs from the keyboard's Search key too.
 */
internal class SearchSheet(context: Context) : FrameLayout(context) {
    /** What the sheet searches: refreshed by the launcher each time it opens. */
    var source: () -> Pair<List<SmartSearch.AppEntry>, List<SmartSearch.InputEntry>> = { emptyList<SmartSearch.AppEntry>() to emptyList() }
    var artFor: (String) -> CardArt? = { null }
    /** Customise's rows as last read: never waits, and may be empty until [warmSettings] has finished. */
    var settings: () -> List<SmartSearch.SettingRow> = { emptyList() }
    /** Starts reading Customise, a slice per frame; the launcher calls [settingsReady] when it has. */
    var warmSettings: () -> Unit = {}
    var onRun: (SmartSearch.Result) -> Unit = {}
    var onClosed: () -> Unit = {}

    private val card = LinearLayout(context)
    private val field = EditText(context)
    private val list = LinearLayout(context)
    private val scroller = ScrollView(context)
    private var results: List<SmartSearch.Result> = emptyList()

    val isOpen get() = visibility == VISIBLE

    init {
        visibility = GONE
        isClickable = true
        // Solid enough that Home's headings do not show through behind the results.
        setBackgroundColor(0xF705080B.toInt())
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(context.dp(40), context.dp(36), context.dp(40), context.dp(24))
        card.addView(context.eyebrow(context.getString(R.string.search_sheet_eyebrow), Accent.primary, sizeSp = 12f))
        field.apply {
            setSingleLine()
            hint = context.getString(R.string.search_sheet_hint)
            setHintTextColor(context.getColor(R.color.cb_text2))
            setTextColor(context.getColor(R.color.cb_text))
            textSize = 24f
            typeface = Voice.display
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(context.dp(22), context.dp(14), context.dp(22), context.dp(14))
            background = GradientDrawable().apply { cornerRadius = context.dp(16).toFloat(); setColor(0xFF11161B.toInt()); setStroke(context.dp(2), Accent.primary) }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) = render(s?.toString().orEmpty())
            })
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_SEARCH || action == EditorInfo.IME_ACTION_DONE) {
                    results.firstOrNull()?.let { run(it) }
                    true
                } else false
            }
        }
        card.addView(field, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(12) })
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(0, context.dp(6), 0, context.dp(6))
        scroller.isVerticalScrollBarEnabled = false
        scroller.clipToPadding = false
        scroller.addView(list)
        card.addView(scroller, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = context.dp(14) })
        addView(card, LayoutParams(context.dp(640), LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL))
    }

    fun open() {
        visibility = VISIBLE
        field.setText("")
        render("")
        field.requestFocus()
        field.post { context.getSystemService(InputMethodManager::class.java)?.showSoftInput(field, 0) }
        // Read Customise while the keyboard comes up, not on the first letter typed.
        postDelayed({ if (isOpen) warmSettings() }, PREFETCH_MS)
    }

    /** Customise has been read: what is typed is searched again, unless the user is already down in the results. */
    fun settingsReady() {
        val query = field.text?.toString().orEmpty()
        if (isOpen && field.hasFocus() && query.isNotBlank()) render(query)
    }

    fun close() {
        if (!isOpen) return
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(field.windowToken, 0)
        visibility = GONE
        list.removeAllViews()
        onClosed()
    }

    private fun prefs() = context.getSharedPreferences("search", Context.MODE_PRIVATE)

    internal fun recent(): List<SmartSearch.Result> =
        prefs().getString("recent", null).orEmpty().split(LINE).filter { it.isNotBlank() }.mapNotNull { SmartSearch.decode(it) }

    private fun keep(r: SmartSearch.Result) {
        val next = SmartSearch.remember(recent(), r)
        prefs().edit().putString("recent", next.mapNotNull { SmartSearch.encode(it) }.joinToString(LINE)).apply()
    }

    private companion object {
        const val LINE = "\n"
        const val PREFETCH_MS = 350L
    }

    fun forgetRecent() = prefs().edit().remove("recent").apply()

    private fun run(r: SmartSearch.Result) {
        if (r.kind == SmartSearch.Kind.SUM) return
        keep(r)
        close()
        onRun(r)
    }

    internal fun render(query: String) {
        val (apps, inputs) = source()
        val rows = if (query.isBlank()) emptyList() else { warmSettings(); settings() }
        results = SmartSearch.search(context, query, apps, inputs, rows)
        list.removeAllViews()
        if (query.isBlank()) {
            val recent = SmartSearch.stillThere(recent(), apps, inputs)
            results = recent
            if (recent.isNotEmpty()) {
                list.addView(context.eyebrow(context.getString(R.string.search_sheet_recent), context.getColor(R.color.cb_text2), sizeSp = 11f))
                recent.forEach { list.addView(row(it), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(6) }) }
                list.addView(View(context), LinearLayout.LayoutParams(1, context.dp(18)))
            }
            list.addView(context.text(context.getString(R.string.search_sheet_tips), 15f, context.getColor(R.color.cb_text2), maxLines = 6).apply {
                setLineSpacing(0f, 1.3f)
            })
            return
        }
        results.forEach { list.addView(row(it), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(6) }) }
    }

    private fun row(r: SmartSearch.Result): View {
        val c = context
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(c.dp(16), c.dp(10), c.dp(16), c.dp(10))
            isFocusable = r.kind != SmartSearch.Kind.SUM
            isClickable = isFocusable
            contentDescription = r.title
            setOnClickListener { run(r) }
        }
        val art = (r.target as? SmartSearch.Target.App)?.let { artFor(it.packageName) }?.thumbnail(c.dp(30))
        if (art != null) {
            box.addView(ImageView(c).apply { setImageBitmap(art); scaleType = ImageView.ScaleType.FIT_CENTER },
                LinearLayout.LayoutParams(c.dp(54), c.dp(30)).apply { marginEnd = c.dp(14) })
        } else {
            box.addView(c.text(kindTag(r.kind), 10f, Accent.primary, 700).apply { typeface = Voice.mono; gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(c.dp(54), LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = c.dp(14) })
        }
        val words = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        words.addView(c.text(r.title, if (r.kind == SmartSearch.Kind.SUM) 26f else 17f, c.getColor(R.color.cb_text), 600, maxLines = 1))
        r.meta?.let { words.addView(c.text(it, 12f, c.getColor(R.color.cb_text2), maxLines = 1)) }
        box.addView(words, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        fun paint(focused: Boolean) {
            box.background = GradientDrawable().apply {
                cornerRadius = c.dp(14).toFloat()
                if (focused) { setColor((Accent.primary and 0x00FFFFFF) or 0x2E000000); setStroke(c.dp(2), Accent.primary) } else setColor(0x00000000)
            }
        }
        paint(false)
        box.setOnFocusChangeListener { _, has -> paint(has) }
        return box
    }

    private fun kindTag(kind: SmartSearch.Kind) = when (kind) {
        SmartSearch.Kind.APP -> "APP"
        SmartSearch.Kind.INPUT -> "HDMI"
        SmartSearch.Kind.SETTING -> "TV"
        SmartSearch.Kind.CORE -> "CORE"
        SmartSearch.Kind.SUM -> "="
        SmartSearch.Kind.DOWNLOADER -> "CODE"
        SmartSearch.Kind.WEB -> "GTV"
    }

    /** Back closes; Up from the first result returns to the field; focus never leaves the sheet. */
    fun handleKey(event: KeyEvent): Boolean {
        if (!isOpen) return false
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) close()
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_DPAD_UP && list.childCount > 0 && list.getChildAt(0).isFocused) {
            field.requestFocus()
            return true
        }
        // Results are one column: Left and Right go nowhere, and Down stops at the last one.
        val inList = !field.hasFocus()
        if (inList && (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) return true
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && list.childCount > 0 && list.getChildAt(list.childCount - 1).hasFocus()) return true
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && field.hasFocus() && list.childCount == 0) return true
        return false
    }
}
