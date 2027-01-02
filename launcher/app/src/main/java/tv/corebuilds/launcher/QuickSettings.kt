package tv.corebuilds.launcher

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

/**
 * Material You (Monet) tonal roles for the Quick Settings sheet. [CORE] is the
 * dark scheme Material 3 derives from the Core Builds cyan seed; [SYSTEM] reads
 * the device's own Monet palette (Android 12+), so the sheet follows whatever
 * accent the system has picked.
 */
internal data class MonetScheme(
    val primary: Int,
    val onPrimary: Int,
    val primaryContainer: Int,
    val onPrimaryContainer: Int,
    val surface: Int,
    val surfaceContainer: Int,
    val surfaceContainerHigh: Int,
    val surfaceContainerHighest: Int,
    val onSurface: Int,
    val onSurfaceVariant: Int,
    val outline: Int,
) {
    companion object {
        /** The configurator's tokens: #11161B cards, #29313D lines, #22D3EE signal over an #06B6D4 tint. */
        val CORE = MonetScheme(
            primary = 0xFF22D3EE.toInt(),
            onPrimary = 0xFF04131A.toInt(),
            primaryContainer = 0xFF0F2C35.toInt(),
            onPrimaryContainer = 0xFFCFFAFE.toInt(),
            surface = 0xFF0A0D10.toInt(),
            surfaceContainer = 0xFF11161B.toInt(),
            surfaceContainerHigh = 0xFF182129.toInt(),
            surfaceContainerHighest = 0xFF212B35.toInt(),
            onSurface = 0xFFE6EDF3.toInt(),
            onSurfaceVariant = 0xFFAAB4C0.toInt(),
            outline = 0xFF29313D.toInt(),
        )

        fun system(context: Context): MonetScheme? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
            return try {
                fun c(id: Int) = context.getColor(id)
                MonetScheme(
                    primary = c(android.R.color.system_accent1_200),
                    onPrimary = c(android.R.color.system_accent1_800),
                    primaryContainer = c(android.R.color.system_accent1_700),
                    onPrimaryContainer = c(android.R.color.system_accent1_100),
                    surface = c(android.R.color.system_neutral1_900),
                    surfaceContainer = CardArtFactory.mix(c(android.R.color.system_neutral1_900), c(android.R.color.system_neutral1_800), 0.45f),
                    surfaceContainerHigh = c(android.R.color.system_neutral1_800),
                    surfaceContainerHighest = c(android.R.color.system_neutral1_700),
                    onSurface = c(android.R.color.system_neutral1_100),
                    onSurfaceVariant = c(android.R.color.system_neutral2_200),
                    outline = c(android.R.color.system_neutral2_400),
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

/**
 * The Quick Settings sheet: a Google TV-style panel on the right with the time,
 * a volume slider, the TV's inputs, and tiles for picture, sound, Core EQ,
 * keystone and the usual system pages. Every arrow is decided here: the sheet
 * is a list of lines, Left/Right walk a line (or move the slider), Up/Down
 * change line to the tile in the same column.
 */
/** One place in Quick Settings: a tile of Core's, or an app the user put there. [key] is how it is saved. */
internal sealed interface QsItem {
    val key: String

    companion object {
        const val APP = "app:"
        fun parse(key: String): QsItem? =
            if (key.startsWith(APP)) key.removePrefix(APP).takeIf { it.isNotBlank() }?.let(::QsApp)
            else QsTile.entries.firstOrNull { it.name == key }
    }
}

internal data class QsApp(val packageName: String) : QsItem {
    override val key get() = QsItem.APP + packageName
}

/** Core's own tiles, in the order a new install has them. */
internal enum class QsTile : QsItem { VOLUME, INPUTS, PICTURE, SOUND, CORE_EQ, KEYSTONE, NETWORK, BLUETOOTH, STATS, ACCESSIBILITY, DATE_TIME, ALL_SETTINGS, CUSTOMISE, THEME, SWITCHER, ASSISTANT, RESTART, PHONE;
    override val key get() = name
}

/** Sheet width, tile height and whether tiles carry a second line. */
internal enum class QsSize(val widthDp: Int, val tileDp: Int, val meta: Boolean, val clockSp: Float) {
    SMALL(296, 50, false, 26f), MEDIUM(348, 58, true, 32f), LARGE(420, 68, true, 40f)
}

internal data class QsConfig(
    val size: QsSize = QsSize.SMALL,
    /** The sheet as tall as its tiles (a floating card), or the full screen height. */
    val fit: Boolean = true,
    val clock: Boolean = true,
    val sections: Boolean = false,
    val order: List<QsItem> = QsTile.entries,
    val hidden: Set<QsItem> = setOf(QsTile.ACCESSIBILITY, QsTile.DATE_TIME),
    /** The icons the user picked: a tile's [QsItem.key], or "input:<id>" for one HDMI input. */
    val icons: Map<String, QsIcon> = emptyMap(),
    val shape: QsShape = QsShape.CIRCLE,
    val colour: QsColour = QsColour.PLAIN,
    /**
     * What each added app is called, by package. Kept here because asking an app for its name opens
     * its whole file: Core Keys, which has none of them open, froze doing that as the sheet drew.
     */
    val names: Map<String, String> = emptyMap(),
) {
    val shown: List<QsItem> get() = order.filterNot { it in hidden }
    val apps: List<String> get() = order.filterIsInstance<QsApp>().map { it.packageName }

    /** Puts an app at the end, or takes it and its icon out again. */
    fun toggleApp(packageName: String, name: String = packageName): QsConfig {
        val app = QsApp(packageName)
        return if (app in order) copy(order = order - app, hidden = hidden - app, icons = icons - app.key, names = names - packageName)
        else copy(order = order + app, names = names + (packageName to name.replace(Regex("\\s+"), " ").trim()))
    }

    /** Hides a tile of Core's; an app leaves for good, as it was put there by hand. */
    fun without(item: QsItem): QsConfig = if (item is QsApp) toggleApp(item.packageName) else copy(hidden = hidden + item)

    /** [item] moved next to [target]: in front of it, or after it. */
    fun moved(item: QsItem, target: QsItem, after: Boolean): QsConfig {
        if (item == target || item !in order || target !in order) return this
        val rest = order - item
        return copy(order = rest.toMutableList().apply { add(rest.indexOf(target) + if (after) 1 else 0, item) })
    }

    companion object {
        private const val KEY_SIZE = "qs_size"
        private const val KEY_FIT = "qs_fit"
        private const val KEY_CLOCK = "qs_clock"
        private const val KEY_SECTIONS = "qs_sections"
        private const val KEY_ORDER = "qs_order"
        private const val KEY_HIDDEN = "qs_hidden"
        private const val KEY_ICONS = "qs_icons"
        private const val KEY_NAMES = "qs_app_names"
        private const val KEY_SHAPE = "qs_icon_shape"
        private const val KEY_COLOUR = "qs_icon_colour"

        fun read(context: Context): QsConfig {
            val p = context.getSharedPreferences(QuickSettings.PREFS, Context.MODE_PRIVATE)
            val d = QsConfig()
            fun tiles(raw: String?) = raw.orEmpty().split(',').mapNotNull(QsItem::parse)
            val saved = tiles(p.getString(KEY_ORDER, null)).distinct()
            return QsConfig(
                size = QsSize.entries.firstOrNull { it.name == p.getString(KEY_SIZE, null) } ?: d.size,
                fit = p.getBoolean(KEY_FIT, d.fit),
                clock = p.getBoolean(KEY_CLOCK, d.clock),
                sections = p.getBoolean(KEY_SECTIONS, d.sections),
                order = saved + QsTile.entries.filterNot { it in saved },
                hidden = if (p.contains(KEY_HIDDEN)) tiles(p.getString(KEY_HIDDEN, null)).toSet() else d.hidden,
                icons = p.getString(KEY_ICONS, null).orEmpty().lines().mapNotNull { line ->
                    QsIcon.parse(line.substringAfter('\t', ""))?.let { line.substringBefore('\t') to it }
                }.toMap(),
                shape = QsShape.entries.firstOrNull { it.name == p.getString(KEY_SHAPE, null) } ?: d.shape,
                colour = QsColour.entries.firstOrNull { it.name == p.getString(KEY_COLOUR, null) } ?: d.colour,
                names = p.getString(KEY_NAMES, null).orEmpty().lines().filter { '\t' in it }.associate { it.substringBefore('\t') to it.substringAfter('\t') },
            )
        }

        fun write(context: Context, c: QsConfig) {
            context.getSharedPreferences(QuickSettings.PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_SIZE, c.size.name)
                .putBoolean(KEY_FIT, c.fit)
                .putBoolean(KEY_CLOCK, c.clock)
                .putBoolean(KEY_SECTIONS, c.sections)
                .putString(KEY_ORDER, c.order.joinToString(",") { it.key })
                .putString(KEY_HIDDEN, c.hidden.joinToString(",") { it.key })
                .putString(KEY_ICONS, c.icons.entries.joinToString("\n") { (key, icon) -> "$key\t${icon.stored()}" })
                .putString(KEY_SHAPE, c.shape.name)
                .putString(KEY_COLOUR, c.colour.name)
                .putString(KEY_NAMES, c.names.entries.joinToString("\n") { (pkg, name) -> "$pkg\t$name" })
                .apply()
        }
    }
}

internal class QuickSettings(context: Context) : FrameLayout(context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val sheet = LinearLayout(context)
    private val scroller = ScrollView(context)
    private val content = LinearLayout(context)
    private val lines = ArrayList<List<View>>()
    private var slider: VolumeSlider? = null
    private var scheme = MonetScheme.CORE
    private var config = QsConfig()

    var returnFocus: (() -> View?)? = null
    var onClosed: (() -> Unit)? = null
    /** Opens the launcher's own Customise sheet. */
    var onCustomise: (() -> Unit)? = null
    var onRestart: (() -> Unit)? = null
    var onPhone: (() -> Unit)? = null
    var onSwitcher: (() -> Unit)? = null
    /** Opens an app or input behind the PIN: a package name, or "input:<id>". */
    var onLocked: ((String) -> Unit)? = null
    /** Opens Customise at Quick settings, at one of the [EDIT_PAGE] places. */
    var onEdit: ((String) -> Unit)? = null
    /** Runs once the close animation has finished and the sheet is gone. */
    var onHidden: (() -> Unit)? = null

    /** What a drawn tile stands for: its place in the order, and whose icon it wears. */
    private class Slot(val item: QsItem, val iconKey: String, val name: String)

    /** The tile whose menu is open (hold OK). */
    private var menuFor: Slot? = null
    /** The tile being moved with the arrows. */
    private var moving: Slot? = null

    private var closing = false
    private val scrim = View(context).apply { setBackgroundColor(0x66000000) }

    val isOpen: Boolean get() = visibility == VISIBLE && !closing

    init {
        visibility = GONE
        isClickable = true
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        sheet.orientation = LinearLayout.VERTICAL
        sheet.setPadding(context.dp(12), context.dp(16), context.dp(12), context.dp(8))
        scroller.isVerticalScrollBarEnabled = false
        scroller.overScrollMode = OVER_SCROLL_NEVER
        scroller.isVerticalFadingEdgeEnabled = true
        scroller.setFadingEdgeLength(context.dp(20))
        scroller.clipToPadding = false
        content.orientation = LinearLayout.VERTICAL
        content.clipChildren = false
        content.clipToPadding = false
        // Room for a focused tile's lift, so its edge is never clipped.
        content.setPadding(context.dp(8), context.dp(4), context.dp(8), context.dp(8))
        scroller.addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(sheet, LayoutParams(context.dp(SHEET_WIDTH_DP), LayoutParams.MATCH_PARENT, Gravity.END).apply {
            setMargins(0, context.dp(16), context.dp(16), context.dp(16))
        })
    }

    fun open() {
        menuFor = null
        moving = null
        scheme = if (prefs.getBoolean(KEY_SYSTEM_MONET, false)) MonetScheme.system(context) ?: MonetScheme.CORE else MonetScheme.CORE
        config = QsConfig.read(context)
        (sheet.layoutParams as LayoutParams).apply {
            width = context.dp(config.size.widthDp)
            height = if (config.fit) LayoutParams.WRAP_CONTENT else LayoutParams.MATCH_PARENT
            gravity = Gravity.END or Gravity.TOP
            sheet.layoutParams = this
        }
        closing = false
        sheet.animate().cancel()
        scrim.animate().cancel()
        build()
        visibility = VISIBLE
        sheet.descendantFocusability = FOCUS_AFTER_DESCENDANTS
        // The sheet glides in from the right edge; the scrim fades up under it.
        sheet.translationX = context.dp(config.size.widthDp + 16).toFloat()
        sheet.alpha = 0.4f
        sheet.animate().translationX(0f).alpha(1f).setDuration(Motion.SHEET_MS).setInterpolator(Motion.EASE).start()
        scrim.alpha = 0f
        scrim.animate().alpha(1f).setDuration(Motion.SHEET_MS).start()
        // Then each line rises in, one after another.
        for (i in 0 until content.childCount) {
            content.getChildAt(i).apply {
                alpha = 0f
                translationX = context.dp(28).toFloat()
                animate().alpha(1f).translationX(0f).setStartDelay(60L + i * 28L).setDuration(300).setInterpolator(Motion.EASE).start()
            }
        }
        lines.firstOrNull()?.firstOrNull()?.requestFocus()
    }

    fun close() {
        if (!isOpen) return
        keepMove()
        menuFor = null
        closing = true
        lines.clear()
        slider = null
        sheet.descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        onClosed?.invoke()
        returnFocus?.invoke()?.requestFocus()
        scrim.animate().alpha(0f).setDuration(180).start()
        sheet.animate().translationX(context.dp(config.size.widthDp + 16).toFloat()).alpha(0.3f)
            .setDuration(200).setInterpolator(DecelerateInterpolator())
            .withEndAction {
                if (!closing) return@withEndAction
                closing = false
                visibility = GONE
                content.removeAllViews()
                sheet.removeAllViews()
                onHidden?.invoke()
            }.start()
    }

    /** Back: puts a moving tile down, leaves a tile's menu, else closes. */
    fun back() {
        val held = moving
        val menu = menuFor
        when {
            !isOpen -> Unit
            held != null -> drop()
            menu != null -> { menuFor = null; redraw(menu) }
            else -> close()
        }
    }

    // ------------------------------------------------------------ changing a tile from here

    /** Hold OK on a tile: move it, change its icon, take it away. */
    private fun openMenu(slot: Slot) {
        if (moving != null) return
        // Behind the PIN with the rest of Customise: its page asks for it.
        if (AppLock.customiseLocked(context) && !AppLock.unlocked) { close(); onEdit?.invoke(EDIT_PAGE); return }
        menuFor = slot
        redraw()
    }

    private fun startMove(slot: Slot) {
        menuFor = null
        moving = slot
        redraw(slot)
    }

    private fun drop() {
        val slot = moving ?: return
        keepMove()
        redraw(slot)
    }

    /** The order is written once, when the tile is put down (or the sheet closes with it in hand). */
    private fun keepMove() {
        if (moving == null) return
        moving = null
        QsConfig.write(context, config)
    }

    private fun carry(direction: Int) {
        val slot = moving ?: return
        val (row, col) = position() ?: return
        fun item(v: View?) = (v?.tag as? Slot)?.item?.takeIf { it != slot.item }
        val after = direction == View.FOCUS_RIGHT || direction == View.FOCUS_DOWN
        val step = if (after) 1 else -1
        val target = when (direction) {
            // The inputs move as one, so the next tile that is not one of them is the neighbour.
            View.FOCUS_LEFT, View.FOCUS_RIGHT -> {
                val flat = lines.flatten()
                var i = flat.indexOf(lines[row][col]) + step
                while (i in flat.indices && item(flat[i]) == null) i += step
                item(flat.getOrNull(i))
            }
            else -> {
                var r = row + step
                while (r in lines.indices && item(lines[r][col.coerceAtMost(lines[r].lastIndex)]) == null) r += step
                lines.getOrNull(r)?.let { item(it[col.coerceAtMost(it.lastIndex)]) }
            }
        } ?: return
        config = config.moved(slot.item, target, after)
        redraw(slot)
    }

    private fun takeAway(slot: Slot) {
        val now = config.shown
        val beside = now.indexOf(slot.item).let { now.getOrNull(it + 1) ?: now.getOrNull(it - 1) }
        menuFor = null
        config = config.without(slot.item)
        QsConfig.write(context, config)
        Notice.show(context, context.getString(if (slot.item is QsApp) R.string.qs_removed else R.string.qs_hidden, slot.name))
        redraw(beside?.let { Slot(it, it.key, "") })
    }

    /** Draws the sheet again as it now is, without sliding it in, and goes to [focus]'s tile. */
    private fun redraw(focus: Slot? = null) {
        build()
        val all = lines.flatten()
        val target = focus?.let { f ->
            all.firstOrNull { (it.tag as? Slot)?.iconKey == f.iconKey } ?: all.firstOrNull { (it.tag as? Slot)?.item == f.item }
        } ?: all.firstOrNull() ?: return
        target.requestFocus()
        post { if (target.isAttachedToWindow) reveal(target) }
    }

    /** Arrow keys while open. Always consumed. */
    fun move(direction: Int) {
        if (moving != null) { carry(direction); return }
        val (row, col) = position() ?: run { lines.firstOrNull()?.firstOrNull()?.requestFocus(); return }
        val line = lines[row]
        val focused = line[col]
        when (direction) {
            View.FOCUS_LEFT -> if (focused === slider) slider?.step(-1) else line.getOrNull(col - 1)?.requestFocus()
            View.FOCUS_RIGHT -> if (focused === slider) slider?.step(1) else line.getOrNull(col + 1)?.requestFocus()
            View.FOCUS_UP, View.FOCUS_DOWN -> {
                val next = lines.getOrNull(if (direction == View.FOCUS_UP) row - 1 else row + 1) ?: return
                // Same column when the next line has it, else its last tile.
                val target = next[col.coerceAtMost(next.lastIndex)]
                target.requestFocus()
                reveal(target)
            }
        }
    }

    /** The hardware volume keys move the slider too, so it never shows a stale level. */
    fun syncVolume() = slider?.sync()

    private fun position(): Pair<Int, Int>? {
        lines.forEachIndexed { r, line -> line.forEachIndexed { c, v -> if (v.isFocused) return r to c } }
        return null
    }

    private fun reveal(view: View) {
        val rect = android.graphics.Rect()
        view.getDrawingRect(rect)
        content.offsetDescendantRectToMyCoords(view, rect)
        val pad = context.dp(24)
        val top = rect.top - pad
        val bottom = rect.bottom + pad - scroller.height
        when {
            top < scroller.scrollY -> scroller.smoothScrollTo(0, top.coerceAtLeast(0))
            bottom > scroller.scrollY -> scroller.smoothScrollTo(0, bottom)
        }
    }

    // ------------------------------------------------------------ layout

    private fun build() {
        sheet.removeAllViews()
        content.removeAllViews()
        lines.clear()
        val small = config.size == QsSize.SMALL
        // The configurator's card: its panel colour, a hairline, an 18px-style radius.
        val sheetColour = (scheme.surfaceContainer and 0x00FFFFFF) or (0xF2 shl 24)
        // The Core look's hex cut, as on its cards; the other looks keep the rounded card.
        sheet.background = if (Look.current.cut) HexCutDrawable(intArrayOf(sheetColour), scheme.outline, context.dp(1).toFloat(), context.dp(if (small) 20 else 24).toFloat())
        else GradientDrawable().apply {
            cornerRadius = context.dp(if (small) 20 else 24).toFloat()
            setColor(sheetColour)
            setStroke(context.dp(1), scheme.outline)
        }

        // Header: the time, the date beside it, the configurator's tag on the right.
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(8), 0, context.dp(4), 0)
        }
        if (config.clock) {
            header.addView(CoreClock(context, "h:mm", "HH:mm").apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, config.size.clockSp)
                setTextColor(scheme.onSurface)
                typeface = Type.outfit(context, 500)
                includeFontPadding = false
            })
            header.addView(CoreClock(context, DateFormat.getBestDateTimePattern(Locale.getDefault(), if (small) "EEEdMMM" else "EEEEdMMMM")).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (small) 11f else 13f)
                setTextColor(scheme.onSurfaceVariant)
                typeface = Type.outfit(context, 400)
                includeFontPadding = false
                maxLines = 1
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = context.dp(10) })
        } else {
            header.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        }
        header.addView(context.tagChip(context.getString(R.string.qs_title), sizeSp = 9f))
        sheet.addView(header)
        sheet.addView(scroller, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            if (config.fit) LinearLayout.LayoutParams.WRAP_CONTENT else 0,
            if (config.fit) 0f else 1f,
        ).apply { topMargin = context.dp(10) })
        scroller.scrollTo(0, 0)

        val hint = when {
            moving != null -> context.getString(R.string.qs_moving, moving?.name)
            else -> menuFor?.name
        }
        hint?.let {
            content.addView(context.text(it, if (small) 13f else 15f, scheme.onSurface, weight = 500, maxLines = 2),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = context.dp(4); bottomMargin = context.dp(10)
                })
        }
        menuFor?.let { buildMenu(it); return }

        // Tiles in the user's order, two to a line; the volume slider and section titles take a line each.
        val pending = ArrayList<View>()
        fun flush() {
            if (pending.isNotEmpty()) { line(pending.toList()); pending.clear() }
        }
        fun add(v: View?) {
            v ?: return
            pending += v
            if (pending.size == 2) flush()
        }
        fun header(title: Int) {
            if (!config.sections) return
            flush(); section(title)
        }
        val systemMonet = prefs.getBoolean(KEY_SYSTEM_MONET, false)
        var lastGroup = -1
        for (t in config.shown) {
            val group = when (t) {
                is QsApp -> 5
                QsTile.VOLUME -> 0
                QsTile.INPUTS -> 1
                QsTile.PICTURE, QsTile.SOUND, QsTile.CORE_EQ, QsTile.KEYSTONE -> 2
                QsTile.NETWORK, QsTile.BLUETOOTH, QsTile.STATS, QsTile.ACCESSIBILITY, QsTile.DATE_TIME, QsTile.ALL_SETTINGS -> 3
                QsTile.CUSTOMISE, QsTile.THEME, QsTile.SWITCHER, QsTile.ASSISTANT, QsTile.RESTART, QsTile.PHONE -> 4
            }
            if (group != lastGroup && group != 0) {
                header(when (group) { 1 -> R.string.qs_inputs; 2 -> R.string.qs_display_sound; 3 -> R.string.qs_device; 4 -> R.string.qs_launcher; else -> R.string.group_apps })
            }
            lastGroup = group
            fun tile(icon: Int, label: String, meta: String?, active: Boolean = false, onClick: () -> Unit) =
                tile(Slot(t, t.key, label), icon, meta, active, onClick)
            when (t) {
                // An app that has gone leaves its place empty; it is back when the app is.
                is QsApp -> launchIntent(t.packageName)?.let { app ->
                    add(tile(R.drawable.set_apps, appName(t.packageName), null) {
                        if (AppLock.isLocked(context, t.packageName)) { close(); onLocked?.invoke(t.packageName) } else launch(app)
                    })
                }
                QsTile.VOLUME -> {
                    flush()
                    slider = VolumeSlider(context).also {
                        val slot = Slot(t, t.key, context.getString(R.string.qs_tile_volume))
                        it.tag = slot
                        it.setOnClickListener { drop() }
                        it.setOnLongClickListener { openMenu(slot); true }
                        line(listOf(it), heightDp = if (small) 48 else 56)
                    }
                }
                QsTile.INPUTS -> hdmiInputs().forEach { input ->
                    val key = AppLock.inputKey(input.id)
                    add(tile(Slot(t, key, input.label), TvInputs.icon(input), input.device ?: context.getString(R.string.qs_input_meta)) {
                        if (AppLock.isLocked(context, key)) { close(); onLocked?.invoke(key) } else openInput(input.id)
                    })
                }
                QsTile.PICTURE -> add(tile(R.drawable.qs_picture, context.getString(R.string.qs_picture), context.getString(R.string.qs_picture_meta)) {
                    launch(Intent(Settings.ACTION_DISPLAY_SETTINGS))
                })
                QsTile.SOUND -> add(tile(R.drawable.qs_volume, context.getString(R.string.qs_sound), context.getString(R.string.qs_sound_meta)) {
                    launch(Intent(Settings.ACTION_SOUND_SETTINGS))
                })
                QsTile.CORE_EQ -> launchIntent(CORE_EQ)?.let { eq ->
                    add(tile(R.drawable.qs_eq, context.getString(R.string.qs_core_eq), context.getString(R.string.qs_core_eq_meta)) { launch(eq) })
                }
                QsTile.KEYSTONE -> Intent(ACTION_KEYSTONE).takeIf { resolves(it) }?.let { keystone ->
                    add(tile(R.drawable.qs_keystone, context.getString(R.string.qs_keystone), context.getString(R.string.qs_keystone_meta)) { launch(keystone) })
                }
                QsTile.NETWORK -> add(tile(R.drawable.qs_wifi, context.getString(R.string.qs_network), context.getString(R.string.qs_network_meta)) {
                    launch(Intent(Settings.ACTION_WIFI_SETTINGS))
                })
                QsTile.BLUETOOTH -> add(tile(R.drawable.qs_bluetooth, context.getString(R.string.qs_bluetooth), context.getString(R.string.qs_bluetooth_meta)) {
                    launch(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                })
                QsTile.STATS -> {
                    val on = prefs.getBoolean(KEY_STATS, false)
                    val keys = Bridge.keysOn(context)
                    add(tile(R.drawable.qs_stats, context.getString(R.string.qs_stats),
                        if (keys) DeviceStats.brief(DeviceStats.read(context)) else context.getString(R.string.qs_stats_needs_keys), active = on && keys) {
                        if (!keys) {
                            launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        } else {
                            prefs.edit().putBoolean(KEY_STATS, !on).apply()
                            val (r, c) = position() ?: (0 to 0)
                            open()
                            lines.getOrNull(r)?.getOrNull(c)?.let { it.requestFocus(); post { reveal(it) } }
                        }
                    })
                }
                QsTile.ACCESSIBILITY -> add(tile(R.drawable.qs_accessibility, context.getString(R.string.qs_accessibility), null) {
                    launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                })
                QsTile.DATE_TIME -> add(tile(R.drawable.qs_clock, context.getString(R.string.qs_date_time), null) {
                    launch(Intent(Settings.ACTION_DATE_SETTINGS))
                })
                QsTile.ALL_SETTINGS -> add(tile(R.drawable.qs_settings, context.getString(R.string.qs_all_settings), null) {
                    launch(Intent(Settings.ACTION_SETTINGS))
                })
                QsTile.SWITCHER -> add(tile(R.drawable.qs_switcher, context.getString(R.string.switcher_tile), context.getString(R.string.switcher_tile_meta)) {
                    close(); onSwitcher?.invoke()
                })
                // Google TV's assistant (Shortcuts): only where the TV can open it.
                QsTile.ASSISTANT -> Shortcuts.intent(context, Shortcuts.Kind.ASSISTANT)?.let { voice ->
                    add(tile(R.drawable.shortcut_assistant, Shortcuts.label(context, Shortcuts.Kind.ASSISTANT), context.getString(R.string.shortcut_gemini_meta)) { close(); launch(voice) })
                }
                QsTile.CUSTOMISE -> add(tile(R.drawable.ic_customise, context.getString(R.string.customise), context.getString(R.string.qs_customise_meta)) {
                    close(); onCustomise?.invoke()
                })
                QsTile.RESTART -> add(tile(R.drawable.qs_restart, context.getString(R.string.restart_core), context.getString(R.string.restart_core_meta)) {
                    close(); onRestart?.invoke()
                })
                QsTile.PHONE -> add(tile(R.drawable.phone_link, context.getString(R.string.phone_title), context.getString(R.string.phone_tile_meta)) {
                    close(); onPhone?.invoke()
                })
                QsTile.THEME -> if (MonetScheme.system(context) != null) add(tile(
                    R.drawable.qs_palette,
                    context.getString(R.string.qs_theme),
                    context.getString(if (systemMonet) R.string.qs_theme_system else R.string.qs_theme_core),
                    active = systemMonet,
                ) {
                    prefs.edit().putBoolean(KEY_SYSTEM_MONET, !systemMonet).apply()
                    val (r, c) = position() ?: (0 to 0)
                    open()
                    lines.getOrNull(r)?.getOrNull(c)?.let { it.requestFocus(); post { reveal(it) } }
                })
            }
        }
        flush()
    }

    /** The held tile's menu, in the sheet's own place. Back returns to the tiles. */
    private fun buildMenu(slot: Slot) {
        fun row(icon: Int, title: Int, onClick: () -> Unit) {
            val label = context.getString(title)
            line(listOf(tile(null, icon, label, null, false, onClick)))
        }
        row(R.drawable.qs_move, R.string.option_move) { startMove(slot) }
        // The slider has no icon to change.
        if (slot.item != QsTile.VOLUME) row(R.drawable.set_cards, R.string.input_change_icon) { close(); onEdit?.invoke(EDIT_ICON + slot.iconKey) }
        if (slot.item is QsApp) row(R.drawable.qs_remove, R.string.live_section_remove) { takeAway(slot) }
        else row(R.drawable.qs_remove, R.string.above_hide) { takeAway(slot) }
        row(R.drawable.set_apps, R.string.qs_add_app) { close(); onEdit?.invoke(EDIT_APPS) }
    }

    private fun section(title: Int) {
        content.addView(context.eyebrow(context.getString(title), scheme.onSurfaceVariant, sizeSp = 11f, tracking = 0.18f),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(18); bottomMargin = context.dp(8); marginStart = context.dp(4)
            })
    }

    private fun line(views: List<View>, heightDp: Int = config.size.tileDp) {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        views.forEachIndexed { i, v ->
            row.addView(v, LinearLayout.LayoutParams(0, context.dp(heightDp), 1f).apply {
                if (i > 0) marginStart = context.dp(8)
            })
        }
        // A lone tile keeps half width so tiles line up as a grid.
        if (views.size == 1 && views.first() !is VolumeSlider && menuFor == null) row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = context.dp(8) })
        content.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = context.dp(8)
        })
        lines += views
    }

    private fun tile(slot: Slot, icon: Int, meta: String?, active: Boolean = false, onClick: () -> Unit): View =
        tile(slot, icon, slot.name, meta, active, onClick)

    /** A tonal tile: its icon on the chosen shape, a label and a one-line state. No [slot] for a line of a tile's menu. */
    private fun tile(slot: Slot?, icon: Int, label: String, meta: String?, active: Boolean, onClick: () -> Unit): View {
        val small = config.size == QsSize.SMALL
        val picked = slot?.let { config.icons[it.iconKey] }
        val badge = QsBadge(context, config.shape, (picked as? QsIcon.Glyph)?.let { QsIcons.GLYPHS[it.name]?.first } ?: icon)
        val px = context.dp(if (small) 32 else 40)
        val app = (slot?.item as? QsApp)?.packageName
        when {
            picked != null && picked !is QsIcon.Glyph -> QsIcons.load(badge, picked.stored(), px, { QsIcons.drawable(context, picked) }) { badge.picture = it }
            // Drawn again after an update, which may bring a new icon.
            picked == null && app != null -> {
                val version = context.packageManager.packageInfoOrNull(app)?.lastUpdateTime ?: 0L
                QsIcons.load(badge, "$app/$version", px, { QsIcons.appIcon(context, app) }) { badge.picture = it }
            }
        }
        val held = slot != null && moving?.iconKey == slot.iconKey
        val title = context.text(label, if (small) 13f else 15f, scheme.onSurface, weight = 500)
        fitName(title, when {
            slot == null -> config.size.widthDp - 100
            small -> 68
            else -> (config.size.widthDp - 48) / 2 - 76
        })
        val sub = meta?.takeIf { config.size.meta }?.let { context.text(it, 12f, scheme.onSurfaceVariant) }
        val tile = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(if (small) 8 else 12), 0, context.dp(if (small) 8 else 12), 0)
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            contentDescription = listOfNotNull(label, meta).joinToString(". ")
            val b = if (small) 32 else 40
            addView(badge, LinearLayout.LayoutParams(context.dp(b), context.dp(b)).apply { marginEnd = context.dp(if (small) 8 else 12) })
            val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            column.addView(title)
            sub?.let { column.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(3) }) }
            addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            tag = slot
            setOnClickListener { if (moving != null) drop() else onClick() }
            if (slot != null) setOnLongClickListener { openMenu(slot); true }
        }
        fun paint(focused: Boolean) {
            tile.background = GradientDrawable().apply {
                cornerRadius = context.dp(if (small) 12 else 16).toFloat()
                setColor(if (focused) scheme.primaryContainer else scheme.surfaceContainerHigh)
                setStroke(context.dp(if (held) 3 else if (focused) 2 else 1), if (focused) scheme.primary else scheme.outline)
            }
            val lit = focused || active
            val accent = config.colour == QsColour.ACCENT
            badge.paint(
                back = if (lit) scheme.primary else if (accent) CardArtFactory.mix(scheme.surfaceContainerHigh, scheme.primary, 0.26f) else scheme.surfaceContainerHighest,
                mark = when {
                    config.shape == QsShape.NONE -> if (lit || accent) scheme.primary else scheme.onSurfaceVariant
                    lit -> scheme.onPrimary
                    accent -> scheme.primary
                    else -> scheme.onSurfaceVariant
                },
            )
            title.setTextColor(if (focused) scheme.onPrimaryContainer else scheme.onSurface)
            sub?.setTextColor(if (focused) scheme.onPrimaryContainer else scheme.onSurfaceVariant)
        }
        paint(false)
        tile.setOnFocusChangeListener { v, focused -> paint(focused); v.animateFocus(focused, 1.03f) }
        return tile
    }

    /** A name wider than its tile shrinks a little, then takes two lines between words, before it is cut. */
    private fun fitName(title: TextView, widthDp: Int) {
        val room = context.dp(widthDp).toFloat()
        val name = title.text.toString()
        val least = title.textSize * MIN_NAME
        while (title.paint.measureText(name) > room && title.textSize > least) {
            title.setTextSize(TypedValue.COMPLEX_UNIT_PX, (title.textSize - 1f).coerceAtLeast(least))
        }
        if (title.paint.measureText(name) > room && ' ' in name && name.split(' ').all { title.paint.measureText(it) <= room }) title.maxLines = 2
    }

    // ------------------------------------------------------------ actions

    private fun versionName(): String = try {
        "v" + (context.packageManager.packageInfoOrNull(Bridge.launcherPackage(context))?.versionName ?: "")
    } catch (_: Exception) {
        ""
    }

    private fun hdmiInputs(): List<HdmiInput> = TvInputs.hdmi(context)

    private fun openInput(id: String) = launch(TvInputs.intent(context, id))

    private fun launchIntent(pkg: String): Intent? =
        context.packageManager.getLeanbackLaunchIntentForPackage(pkg) ?: context.packageManager.getLaunchIntentForPackage(pkg)

    /** The name Home shows for it, the user's own one included. */
    private fun appName(pkg: String): String = AppTweaks.names(context)[pkg] ?: config.names[pkg] ?: pkg

    private fun resolves(intent: Intent) = context.packageManager.queryActivities(intent).isNotEmpty()

    private fun launch(intent: Intent) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            close()
        } catch (_: ActivityNotFoundException) {
            Notice.show(context, R.string.qs_unavailable)
        } catch (_: SecurityException) {
            Notice.show(context, R.string.qs_unavailable)
        }
    }

    // ------------------------------------------------------------ volume

    /** A Material 3 slider pill: icon, a filled track and the level. Left/Right step it. */
    private inner class VolumeSlider(context: Context) : FrameLayout(context) {
        private val track = View(context)
        private val fill = View(context)
        private val level = context.text("", 14f, scheme.onSurface, weight = 600)
        private val icon = ImageView(context).apply {
            setImageResource(R.drawable.qs_volume)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        init {
            isFocusable = true
            isFocusableInTouchMode = true
            val trackBox = FrameLayout(context)
            trackBox.addView(track, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            trackBox.addView(fill, LayoutParams(0, LayoutParams.MATCH_PARENT))
            addView(trackBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(context.dp(18), 0, context.dp(18), 0)
            }
            row.addView(icon, LinearLayout.LayoutParams(context.dp(22), context.dp(22)))
            row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            row.addView(level)
            addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            paint(false)
            setOnFocusChangeListener { _, focused -> paint(focused) }
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> sync() }
        }

        private fun paint(focused: Boolean) {
            val r = context.dp(28).toFloat()
            track.background = GradientDrawable().apply {
                cornerRadius = r
                setColor(scheme.surfaceContainerHigh)
                setStroke(context.dp(if (focused) 2 else 1), if (focused) scheme.primary else scheme.outline)
            }
            fill.background = GradientDrawable().apply {
                cornerRadius = r
                setColor(if (focused) scheme.primary else scheme.primaryContainer)
            }
            icon.imageTintList = ColorStateList.valueOf(if (focused) scheme.onPrimary else scheme.onPrimaryContainer)
            sync()
        }

        fun step(delta: Int) {
            audio?.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                if (delta > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                0,
            )
            post { sync() }
        }

        fun sync() {
            val am = audio ?: return
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val now = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val muted = am.isStreamMute(AudioManager.STREAM_MUSIC)
            val fraction = if (muted) 0f else now.toFloat() / max
            level.text = if (muted) context.getString(R.string.qs_muted) else "${(fraction * 100).toInt()}%"
            level.setTextColor(scheme.onSurface)
            contentDescription = context.getString(R.string.qs_volume_description, level.text)
            val w = width
            if (w > 0) {
                // Never narrower than the pill's height, so the icon always sits on the fill.
                val min = height
                val target = (min + (w - min) * fraction).toInt().coerceIn(min, w)
                val lp = fill.layoutParams as LayoutParams
                if (lp.width != target) {
                    lp.width = target
                    fill.layoutParams = lp
                }
            }
        }
    }

    companion object {
        const val SHEET_WIDTH_DP = 420
        /** Where [onEdit] goes: the page itself, the apps to add, or one tile's icon (its key follows). */
        const val EDIT_PAGE = "page"
        const val EDIT_APPS = "apps"
        const val EDIT_ICON = "icon:"
        /** How far a tile's name may shrink: 13sp to 11sp in the small size. */
        private const val MIN_NAME = 0.85f
        const val PREFS = "quick_settings"
        const val KEY_SYSTEM_MONET = "system_monet"
        /** Core Keys draws the stats card over every app while this is on. */
        const val KEY_STATS = "stats_overlay"
        const val CORE_EQ = "tv.corebuilds.eq"
        const val ACTION_KEYSTONE = "com.android.tv.settings.action.KEYSTONE_SETTING"
    }
}
