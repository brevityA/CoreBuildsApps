package tv.corebuilds.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * A folder on Home: one card showing its first four apps as a 2x2 mosaic (or the artwork chosen
 * for it), its name beneath. The same FocusCard as every other card, so it lifts and rings alike.
 */
@SuppressLint("ViewConstructor")
internal class FolderCard(
    context: Context,
    val folder: Folder,
    /** The members that show: installed and not hidden, in folder order. */
    val shown: List<LaunchableApp>,
    kind: RowKind,
    art: Drawable?,
    showName: Boolean,
) : FocusCard(context, kind) {
    init {
        tag = Folders.key(folder)
        background = roundedBackground(Palette.glass(0xB3))
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(context.dp(8), context.dp(6), context.dp(8), context.dp(6))
        }
        if (art != null) {
            column.addView(ImageView(context).apply {
                setImageDrawable(art)
                scaleType = ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            column.addView(mosaic(context, shown.take(4).map { it.art }), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        val nameColour = Palette.onSurface(context)
        // A folder always shows its name: nothing else on the card says what it holds.
        column.addView(context.text(folder.name, 12f, nameColour, weight = 600).apply {
            gravity = Gravity.CENTER
            ellipsize = android.text.TextUtils.TruncateAt.END
            tag = AppCard.CARD_LABEL
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(4) })
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        describe()
    }

    fun describe() {
        contentDescription = context.resources.getQuantityString(R.plurals.folder_description, shown.size, folder.name, shown.size)
    }

    companion object {
        /**
         * Up to four apps, two by two, as mini tiles that share the card: each shows the app's
         * banner, or its icon where it has none. Empty places are faint outlines.
         */
        fun mosaic(context: Context, arts: List<CardArt?>): View {
            val gap = context.dp(4)
            val grid = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            for (r in 0 until 2) {
                val line = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                for (c in 0 until 2) {
                    val art = arts.getOrNull(r * 2 + c)
                    val tile = ImageView(context).apply {
                        background = GradientDrawable().apply {
                            cornerRadius = context.dp(6).toFloat()
                            if (art == null) setStroke(context.dp(1), 0x40FFFFFF) else setColor(0x33000000)
                        }
                        clipToOutline = true
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        val picture = art?.banner ?: art?.icon ?: art?.glyph
                        if (picture != null) setImageBitmap(picture)
                        if (art?.banner == null && picture != null) setPadding(context.dp(4), context.dp(4), context.dp(4), context.dp(4))
                    }
                    line.addView(tile, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                        if (c == 1) marginStart = gap
                    })
                }
                grid.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { if (r == 1) topMargin = gap })
            }
            return grid
        }
    }
}

/**
 * An open folder: its apps in a grid on a dark sheet. Every arrow is decided here, never by
 * Android's focus search: arrows stop at the ends of a row and at the top and bottom, so focus
 * can't leave the folder. OK opens an app, Back closes the folder and focus goes back to its card.
 */
internal class FolderOverlay(context: Context) : FrameLayout(context) {
    var onLaunch: (LaunchableApp) -> Unit = {}
    var onOptions: (LaunchableApp, Folder) -> Unit = { _, _ -> }
    /** Home takes focus back; [noOrigin] when there is no card to return to (opened from a list). */
    var onClosed: (noOrigin: Boolean) -> Unit = {}
    var onOpened: () -> Unit = {}

    private val sheet = LinearLayout(context)
    private val title = context.text("", 26f, context.getColor(R.color.cb_text), 700).apply { typeface = Voice.display }
    private val count = context.text("", 13f, context.getColor(R.color.cb_muted), 500)
    private val empty = context.text(context.getString(R.string.folder_empty), 15f, context.getColor(R.color.cb_muted), 500)
    private val grid = LinearLayout(context)
    private val scroller = ScrollView(context)
    private val cards = ArrayList<AppCard>()
    private var columns = COLUMNS
    private var from: View? = null
    var folder: Folder? = null
        private set

    val isOpen get() = visibility == VISIBLE

    init {
        visibility = GONE
        isClickable = true
        setBackgroundColor(0xB305080B.toInt())
        sheet.orientation = LinearLayout.VERTICAL
        sheet.setPadding(context.dp(56 - LIFT_ROOM_DP), context.dp(36), context.dp(56 - LIFT_ROOM_DP), context.dp(32))
        sheet.background = GradientDrawable().apply {
            cornerRadius = context.dp(22).toFloat()
            setColor(0xF20A0D10.toInt())
            setStroke(context.dp(1), context.getColor(R.color.cb_line))
        }
        val indent = context.dp(LIFT_ROOM_DP)
        sheet.addView(context.eyebrow(context.getString(R.string.folder_eyebrow), Accent.primary, sizeSp = 11f), LinearLayout.LayoutParams(-2, -2).apply { marginStart = indent })
        sheet.addView(title, LinearLayout.LayoutParams(-2, -2).apply { topMargin = context.dp(6); marginStart = indent })
        sheet.addView(count, LinearLayout.LayoutParams(-2, -2).apply { topMargin = context.dp(2); marginStart = indent })
        grid.orientation = LinearLayout.VERTICAL
        grid.clipChildren = false
        grid.clipToPadding = false
        // Room for the 1.1x lift at every edge, so no focused card is cut by the sheet.
        grid.setPadding(context.dp(LIFT_ROOM_DP), context.dp(6), context.dp(LIFT_ROOM_DP), context.dp(6))
        scroller.apply {
            isVerticalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            isFocusable = false
            descendantFocusability = FOCUS_AFTER_DESCENDANTS
            addView(grid)
        }
        sheet.addView(scroller, LinearLayout.LayoutParams(-2, -2).apply { topMargin = context.dp(16) })
        sheet.addView(empty, LinearLayout.LayoutParams(-2, -2).apply { topMargin = context.dp(24); marginStart = indent; marginEnd = indent })
        addView(sheet, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    /** Opens [folder] showing [apps]; [origin] gets focus back on close. */
    fun open(folder: Folder, apps: List<LaunchableApp>, plate: IconPlate, origin: View?, focusPkg: String? = null) {
        this.folder = folder
        if (origin != null) from = origin
        title.text = folder.name
        count.text = context.resources.getQuantityString(R.plurals.folder_count, apps.size, apps.size)
        grid.removeAllViews()
        cards.clear()
        columns = when {
            apps.size <= 4 -> apps.size.coerceAtLeast(1)
            apps.size <= 6 -> 3
            apps.size <= 8 -> 4
            else -> COLUMNS
        }
        // As wide as Home's cards, narrower when that many don't fit across the screen.
        val inner = context.resources.configuration.screenWidthDp - 2 * SCREEN_MARGIN_DP - 2 * 56
        val wDp = minOf(CARD_W_DP, (inner - CARD_GAP_DP * (columns - 1)) / columns)
        val w = context.dp(wDp)
        val h = context.dp(wDp * 9 / 16)
        apps.chunked(columns).forEach { chunk ->
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false; clipToPadding = false; setPadding(0, context.dp(10), 0, context.dp(10)) }
            chunk.forEach { app ->
                val card = AppCard(context, app, RowKind.ALL_APPS, showName = true, chosenPlate = plate).apply {
                    isFocusable = true
                    setOnClickListener { onLaunch(app) }
                    setOnLongClickListener { onOptions(app, folder); true }
                    setOnFocusChangeListener { v, has -> if (has) lastFocused = cards.indexOf(v) }
                }
                cards += card
                row.addView(card, LinearLayout.LayoutParams(w, h).apply { if (row.childCount > 0) marginStart = context.dp(CARD_GAP_DP) })
            }
            grid.addView(row)
        }
        empty.visibility = if (apps.isEmpty()) VISIBLE else GONE
        scroller.visibility = if (apps.isEmpty()) GONE else VISIBLE
        // Rows past three scroll inside the sheet.
        scroller.layoutParams = (scroller.layoutParams as LinearLayout.LayoutParams).apply {
            height = if (apps.size > columns * VISIBLE_ROWS) (h + context.dp(20)) * VISIBLE_ROWS else LinearLayout.LayoutParams.WRAP_CONTENT
        }
        // The overlay speaks once on opening: the folder's name and how many apps it holds.
        contentDescription = context.getString(R.string.folder_opened, folder.name, count.text)
        if (!isOpen) {
            onOpened()
            visibility = VISIBLE
            alpha = 0f
            animate().alpha(1f).setDuration(Motion.ms(180)).start()
            announceForAccessibility(contentDescription)
        }
        val target = cards.firstOrNull { it.app.packageName == focusPkg } ?: cards.firstOrNull()
        if (target != null) target.requestFocus() else { isFocusable = true; requestFocus() }
    }

    fun close() {
        if (!isOpen) return
        visibility = GONE
        grid.removeAllViews()
        cards.clear()
        isFocusable = false
        folder = null
        val back = from?.takeIf { it.isAttachedToWindow }
        from = null
        onClosed(back == null)
        back?.requestFocus()
    }

    private var lastFocused = 0

    /** Where focus goes back to inside the folder, after a panel over it closes. */
    fun focusTarget(): View = cards.getOrNull(lastFocused) ?: cards.firstOrNull() ?: this

    /** The card the folder was opened from; Home re-renders while it is open, so this is updated. */
    fun retarget(origin: View?) { if (origin != null) from = origin }

    fun handleKey(event: KeyEvent): Boolean {
        if (!isOpen) return false
        val at = cards.indexOfFirst { it.isFocused }
        when (event.keyCode) {
            KeyEvent.KEYCODE_BACK -> { if (event.action == KeyEvent.ACTION_UP) close(); return true }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (event.action == KeyEvent.ACTION_DOWN && at >= 0) {
                    val next = step(at, event.keyCode, cards.size, columns)
                    if (next != at) {
                        cards[next].requestFocus()
                        scroller.post { scroller.requestChildRectangleOnScreen(cards[next], android.graphics.Rect(0, -context.dp(12), cards[next].width, cards[next].height + context.dp(12)), false) }
                    }
                }
                return true
            }
        }
        return false
    }

    companion object {
        const val COLUMNS = 5
        const val VISIBLE_ROWS = 3
        const val CARD_W_DP = 176
        const val CARD_GAP_DP = 18
        /** The least room left between the sheet and the screen's edges. */
        const val SCREEN_MARGIN_DP = 40
        /** Half the lift a focused card grows by (10% of its width), with a little to spare. */
        const val LIFT_ROOM_DP = 14

        /**
         * Where an arrow goes from [at] in a grid of [n] cards, [columns] wide. Left and Right
         * stop at the ends of a row; Up stops at the top row; Down from a row above a short last
         * row lands on that row's last card, and stops at the bottom.
         */
        fun step(at: Int, key: Int, n: Int, columns: Int): Int {
            if (n <= 0) return at
            val col = at % columns
            return when (key) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (col == 0) at else at - 1
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (col == columns - 1 || at + 1 >= n) at else at + 1
                KeyEvent.KEYCODE_DPAD_UP -> if (at - columns < 0) at else at - columns
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    val below = at + columns
                    when {
                        below < n -> below
                        (at / columns) < (n - 1) / columns -> n - 1
                        else -> at
                    }
                }
                else -> at
            }
        }
    }
}
