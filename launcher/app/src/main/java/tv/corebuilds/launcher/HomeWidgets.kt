package tv.corebuilds.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Environment
import android.os.StatFs
import android.text.format.DateFormat
import android.text.format.Formatter
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** The widgets the Widgets row can hold, in the order the user put them. */
internal enum class WidgetKind {
    CLOCK, NOW_PLAYING, STATS, UP_NEXT, RADIO;

    companion object {
        /** Shown when widgets are first switched on. Radio waits until a music app is chosen for it. */
        val DEFAULTS = listOf(CLOCK, NOW_PLAYING, STATS, UP_NEXT)

        /** A saved list, unknown names dropped (a widget removed in an update), no repeats. */
        fun parse(stored: String): List<WidgetKind> =
            stored.split(',').mapNotNull { name -> entries.firstOrNull { it.name == name } }.distinct()

        fun stored(list: List<WidgetKind>): String = list.joinToString(",") { it.name }
    }
}

/** How a widget sits on Home: a solid card, frosted glass, or straight on the wallpaper with no box at all. */
internal enum class WidgetStyle {
    CARD, GLASS, BARE;

    companion object {
        /** Before the user picks: the clock bare like a desk clock, the stats on glass, the rest as cards. */
        fun default(kind: WidgetKind): WidgetStyle = when (kind) {
            WidgetKind.CLOCK -> BARE
            WidgetKind.STATS -> GLASS
            else -> CARD
        }

        fun stored(styles: Map<WidgetKind, WidgetStyle>): String = styles.entries.joinToString(",") { (k, v) -> "${k.name}:${v.name}" }

        fun parse(stored: String?): Map<WidgetKind, WidgetStyle> = stored.orEmpty().split(',').mapNotNull { entry ->
            val kind = WidgetKind.entries.firstOrNull { it.name == entry.substringBefore(':') } ?: return@mapNotNull null
            val style = entries.firstOrNull { it.name == entry.substringAfter(':', "") } ?: return@mapNotNull null
            kind to style
        }.toMap()
    }
}

/** One labelled bar on a widget (the stats' memory, heat, storage): [fraction] 0 to 1, [warn] drawn red. */
internal data class Meter(val label: String, val fraction: Float, val warn: Boolean = false)

/**
 * What one widget shows: a small label, one large line, up to three short lines under it,
 * bars for the stats, and whether its media is playing (the level bars move).
 */
internal data class WidgetContent(
    val eyebrow: String,
    val headline: String,
    val lines: List<String> = emptyList(),
    val live: Boolean = false,
    val meters: List<Meter> = emptyList(),
    val playing: Boolean = false,
)

/** Thin bars, label over bar, for the stats widget. Draws only; no layout of its own. */
@SuppressLint("ViewConstructor")
internal class MeterView(context: Context) : android.view.View(context) {
    var meters: List<Meter> = emptyList()
        set(value) { if (field != value) { field = value; requestLayout(); invalidate() } }
    var textColor = 0
    var scale = 1f
        set(value) { field = value; requestLayout(); invalidate() }
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val label = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = Voice.mono; letterSpacing = 0.12f }
    private val rect = android.graphics.RectF()
    private fun rowH() = context.dp(19) * scale
    // The bars' accent gradient spans the full width; each bar shows the part it fills. Made once per width and accent.
    private var fillShader: android.graphics.Shader? = null
    private var fillKey = 0L

    private fun fill(): android.graphics.Shader {
        val key = width.toLong() * 100_000 + Accent.generation
        fillShader?.takeIf { fillKey == key }?.let { return it }
        fillKey = key
        return android.graphics.LinearGradient(0f, 0f, width.coerceAtLeast(1).toFloat(), 0f, Accent.primary, Accent.secondary, android.graphics.Shader.TileMode.CLAMP)
            .also { fillShader = it }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (rowH() * meters.size).toInt())
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        val bar = context.dp(4) * scale
        label.textSize = context.dp(9) * scale
        label.color = textColor
        meters.forEachIndexed { i, m ->
            val top = i * rowH()
            canvas.drawText(m.label.uppercase(Locale.getDefault()), 0f, top + label.textSize, label)
            val y = top + label.textSize + context.dp(4) * scale
            rect.set(0f, y, width.toFloat(), y + bar)
            paint.shader = null
            paint.color = Accent.withAlpha(textColor, 0x33)
            canvas.drawRoundRect(rect, bar / 2, bar / 2, paint)
            rect.right = width * m.fraction.coerceIn(0.02f, 1f)
            paint.shader = if (m.warn) null else fill()
            paint.color = if (m.warn) 0xFFFF5A5F.toInt() else Accent.primary
            canvas.drawRoundRect(rect, bar / 2, bar / 2, paint)
        }
    }
}

/** Four level bars that rise and fall while the widget's media plays, and rest low when it is paused. */
@SuppressLint("ViewConstructor")
internal class LevelBars(context: Context) : android.view.View(context) {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Accent.primary }
    private val rect = android.graphics.RectF()
    private var anim: android.animation.ValueAnimator? = null
    private var t = 0f
    var playing = false
        set(value) {
            if (field == value) return
            field = value
            restart()
        }

    private fun restart() {
        anim?.cancel(); anim = null
        if (playing && isAttachedToWindow && Motion.full && Performance.richEffects) {
            anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1600
                repeatCount = android.animation.ValueAnimator.INFINITE
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener { t = it.animatedValue as Float; invalidate() }
                start()
            }
        }
        invalidate()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); restart() }
    override fun onDetachedFromWindow() { anim?.cancel(); anim = null; super.onDetachedFromWindow() }
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) { anim?.cancel(); anim = null } else if (anim == null) restart()
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        val n = 4
        val gap = width * 0.12f
        val w = (width - gap * (n - 1)) / n
        paint.color = Accent.primary
        for (i in 0 until n) {
            // Each bar on its own phase: a still frame when paused, a gentle bounce when playing.
            val level = if (!playing) 0.25f else if (anim == null) 0.6f
                else 0.3f + 0.7f * kotlin.math.abs(kotlin.math.sin((t * 2 + i * 0.37f) * Math.PI.toFloat() * (1 + i % 2)))
            val h = height * level
            rect.set(i * (w + gap), height - h, i * (w + gap) + w, height.toFloat())
            canvas.drawRoundRect(rect, w / 2, w / 2, paint)
        }
    }
}

/**
 * A widget on Home, drawn for what it shows: the clock as large type, Now playing and Radio
 * over their app's art with level bars, Up next over its poster, the stats as bars. Each
 * sits as a card, as glass or bare on the wallpaper ([WidgetStyle]), in the current look's
 * corners and colours. It keeps no timer of its own; the activity hands it new
 * [WidgetContent] once a second while Home is in front, and only what changed is set.
 */
@SuppressLint("ViewConstructor")
internal class WidgetCard(context: Context, val widget: WidgetKind) : FocusCard(context, RowKind.WIDGETS) {
    private val artView = android.widget.ImageView(context).apply {
        scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }
    private val scrim = android.view.View(context).apply { visibility = GONE }
    private val levels = LevelBars(context).apply { visibility = if (widget.media) VISIBLE else GONE }
    private val eyebrow: TextView = context.eyebrow("", Accent.primary, sizeSp = 10f, tracking = 0.18f)
    private val headline: TextView = context.text("", HEAD_MAX[widget.ordinal], context.getColor(R.color.cb_text), weight = 600)
    private val lines = List(3) { context.text("", 13f, context.getColor(R.color.cb_text2), weight = 400) }
    private val meterView = MeterView(context).apply { visibility = GONE }
    private var shown: WidgetContent? = null
    private var styleKey: String? = null
    var style: WidgetStyle = WidgetStyle.default(widget)
        private set
    // Declared before init: applyStyle reads them there.
    private var artShown: android.graphics.Bitmap? = null
    private var textScale = 1f

    init {
        addView(artView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(20), context.dp(12), context.dp(20), context.dp(12))
        }
        val top = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(levels, LinearLayout.LayoutParams(context.dp(14), context.dp(11)).apply { marginEnd = context.dp(8) })
        top.addView(eyebrow, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        column.addView(top)
        column.addView(headline, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(2) })
        lines.forEach { column.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(1) }) }
        column.addView(meterView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(6) })
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        applyStyle(style, force = true)
    }

    override val showsEdge: Boolean get() = style != WidgetStyle.BARE
    override val castsShadow: Boolean get() = style == WidgetStyle.CARD && super.castsShadow

    /**
     * The widget's box, or none, in the current look: its corners, the colour theme's plate or
     * glass, and text that reads on it. Called on every render; does nothing when nothing changed.
     */
    fun applyStyle(next: WidgetStyle, force: Boolean = false) {
        val look = Look.current
        val key = listOf(next, look.radiusDp, look.serif, Accent.generation, Palette.generation).joinToString()
        if (!force && key == styleKey) return
        styleKey = key
        style = next
        radius = context.dp(look.radiusDp).toFloat()
        val tint = Accent.primary
        background = when (next) {
            WidgetStyle.CARD -> GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Palette.plateTop(CardArtFactory.mix(tint, 0xFF11161B.toInt(), 0.7f)), Palette.plateBottom(tint)))
                .apply { cornerRadius = radius }
            WidgetStyle.GLASS -> GradientDrawable().apply { cornerRadius = radius; setColor(Palette.glass(0x8C)) }
            // Nothing behind it: the wallpaper is the widget's ground; a faint fill shows only while it has focus.
            WidgetStyle.BARE -> android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply { cornerRadius = radius; setColor(0x4D11161B) })
                addState(intArrayOf(), GradientDrawable().apply { cornerRadius = radius; setColor(android.graphics.Color.TRANSPARENT) })
            }
        }
        val bare = next == WidgetStyle.BARE
        val main = if (bare) Palette.text(context) else Palette.onSurface(context)
        val soft = if (bare) Palette.text2(context) else Palette.onSurface2(context)
        headline.setTextColor(main)
        lines.forEach { it.setTextColor(soft) }
        meterView.textColor = soft
        // Bare text sits on any wallpaper: a soft shadow keeps it readable on a bright one.
        (listOf(headline, eyebrow) + lines).forEach { if (bare) it.setShadowLayer(context.dp(6).toFloat(), 0f, context.dp(1).toFloat(), 0xCC000000.toInt()) else it.setShadowLayer(0f, 0f, 0f, 0) }
        // The clock's time in the look's headline face (Core's serif), like the headline over the rows.
        headline.typeface = if (widget == WidgetKind.CLOCK && look.serif) Voice.display else Type.outfit(context, if (widget == WidgetKind.CLOCK) 300 else 600)
        headline.letterSpacing = if (widget == WidgetKind.CLOCK) -0.03f else 0f
        showArt(artShown)
        textScale(textScale, force = true)
        invalidate()
    }

    /**
     * The art behind Now playing, Radio and Up next: the app's banner or the show's poster,
     * under a scrim so the text reads. Bare widgets draw none, or the art would be a box again.
     */
    fun showArt(bitmap: android.graphics.Bitmap?) {
        artShown = bitmap
        val on = bitmap != null && style != WidgetStyle.BARE
        if (on) {
            if (artView.drawable == null || (artView.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap !== bitmap) artView.setImageBitmap(bitmap)
            artView.alpha = if (style == WidgetStyle.GLASS) 0.45f else 0.7f
            val ground = if (Palette.surface == SurfaceTone.LIGHT) 0xFFEEF3F7.toInt() else 0xFF0A0D10.toInt()
            scrim.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Accent.withAlpha(ground, 0xF0), Accent.withAlpha(ground, 0xB0), Accent.withAlpha(ground, 0x40)))
        } else artView.setImageDrawable(null)
        artView.visibility = if (on) VISIBLE else GONE
        scrim.visibility = if (on) VISIBLE else GONE
    }

    /** A resized widget's text grows and shrinks with it ([f] = its size against the base). */
    fun textScale(f: Float, force: Boolean = false) {
        if (f == textScale && !force) return
        textScale = f
        val sp = android.util.TypedValue.COMPLEX_UNIT_SP
        eyebrow.setTextSize(sp, 10f * f)
        val max = HEAD_MAX[widget.ordinal]
        headline.setAutoSizeTextTypeUniformWithConfiguration((15 * f).toInt().coerceAtLeast(9), (max * f).toInt().coerceAtLeast(12), 1, sp)
        lines.forEach { it.setTextSize(sp, 13f * f) }
        meterView.scale = f
        (levels.layoutParams as? LinearLayout.LayoutParams)?.let { it.width = (context.dp(14) * f).toInt(); it.height = (context.dp(11) * f).toInt(); levels.layoutParams = it }
    }

    fun show(content: WidgetContent) {
        if (content == shown) return
        shown = content
        eyebrow.text = content.eyebrow.uppercase(Locale.getDefault())
        eyebrow.setTextColor(if (content.live) 0xFFFF5A5F.toInt() else Accent.primary)
        headline.text = content.headline
        lines.forEachIndexed { i, v ->
            val line = content.lines.getOrNull(i)
            v.text = line.orEmpty()
            v.visibility = if (line == null) GONE else VISIBLE
        }
        meterView.meters = content.meters
        meterView.visibility = if (content.meters.isEmpty()) GONE else VISIBLE
        levels.playing = content.playing
        contentDescription = listOf(content.eyebrow, content.headline).plus(content.lines).plus(content.meters.map { "${it.label} ${(it.fraction * 100).toInt()}%" }).joinToString(". ")
    }

    /** Short cards (Compact rows): the third line steps aside before the headline is squeezed. */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (h == 0) return
        val room = h >= context.dp(150)
        post { lines[2].maxLines = if (room) 1 else 0; if (!room) lines[2].visibility = GONE }
    }

    private companion object {
        /** The headline's largest size per widget: the clock's time is the big one. */
        val HEAD_MAX = WidgetKind.entries.map { if (it == WidgetKind.CLOCK) 46f else 26f }
    }
}

/** Widgets that follow a media session: they get level bars and their app's art. */
internal val WidgetKind.media: Boolean get() = this == WidgetKind.NOW_PLAYING || this == WidgetKind.RADIO

/** The content of each widget, from what Core already reads: clock, Open-Meteo, Now playing, the stats card, home feeds. */
internal object Widgets {
    /** A widget's name, for its eyebrow, Customise and TalkBack. */
    fun name(context: Context, kind: WidgetKind): String = context.getString(when (kind) {
        WidgetKind.CLOCK -> R.string.widget_clock
        WidgetKind.NOW_PLAYING -> R.string.widget_now_playing
        WidgetKind.STATS -> R.string.widget_stats
        WidgetKind.RADIO -> R.string.widget_radio
        WidgetKind.UP_NEXT -> R.string.widget_up_next
    })

    fun clock(context: Context, weather: Weather?, outlook: WeatherStore.Outlook?, unit: TempUnit, now: Long = System.currentTimeMillis()): WidgetContent {
        val date = Date(now)
        val time = DateFormat.getTimeFormat(context).format(date)
        val day = DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM"), date).toString()
        val lines = ArrayList<String>()
        lines += day
        if (weather != null) {
            val now1 = "${weather.symbol()} ${weather.degrees(unit)}°  ${weather.label(context)}".trim()
            val hiLo = outlook?.let { o -> context.getString(R.string.widget_hi_lo, Weather(o.highC, 0).degrees(unit), Weather(o.lowC, 0).degrees(unit)) }
            lines += listOfNotNull(now1, hiLo).joinToString("  ·  ")
            val hours = nextHours(outlook?.hours.orEmpty(), Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY))
            if (hours.isNotEmpty()) lines += hours.joinToString("   ") { (h, c) -> "${hourLabel(context, h)} ${Weather(c, 0).degrees(unit)}°" }
        }
        return WidgetContent(name(context, WidgetKind.CLOCK), time, lines)
    }

    /** The next three hours after [nowHour] from an outlook's (hour of day, °C) list, which starts at the current hour. */
    fun nextHours(hours: List<Pair<Int, Double>>, nowHour: Int): List<Pair<Int, Double>> =
        hours.dropWhile { it.first == nowHour }.take(3)

    private fun hourLabel(context: Context, hour: Int): String =
        if (DateFormat.is24HourFormat(context)) String.format(Locale.ROOT, "%02d:00", hour)
        else DateFormat.format("h a", Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, 0) }).toString()

    fun nowPlaying(context: Context, now: NowPlaying?, allowed: Boolean, appLabel: (String) -> String?): WidgetContent {
        val eyebrow = name(context, WidgetKind.NOW_PLAYING)
        if (!allowed) return WidgetContent(eyebrow, context.getString(R.string.widget_nothing_playing), listOf(context.getString(R.string.widget_needs_media)))
        if (now == null) return WidgetContent(eyebrow, context.getString(R.string.widget_nothing_playing), listOf(context.getString(R.string.widget_play_hint_idle)))
        val app = appLabel(now.packageName)
        return WidgetContent(
            eyebrow + (app?.let { " · $it" } ?: ""),
            now.title,
            listOfNotNull(now.subtitle, (if (now.playing) "▶  " else "❙❙  ") + context.getString(R.string.widget_play_hint)),
            playing = now.playing,
        )
    }

    /**
     * Radio follows one music app (Stadium, Spotify, a radio app): its track while that app is
     * the one playing, else the app's name and how to open it.
     */
    fun radio(context: Context, radioApp: String?, appLabel: String?, now: NowPlaying?, allowed: Boolean): WidgetContent {
        val eyebrow = name(context, WidgetKind.RADIO)
        if (radioApp == null || appLabel == null) return WidgetContent(eyebrow, context.getString(R.string.widget_radio_none), listOf(context.getString(R.string.widget_radio_none_meta)))
        val mine = now?.takeIf { allowed && it.packageName == radioApp }
            ?: return WidgetContent("$eyebrow · $appLabel", appLabel, listOfNotNull(
                if (!allowed) context.getString(R.string.widget_needs_media) else null,
                context.getString(R.string.widget_radio_open, appLabel)))
        return WidgetContent("$eyebrow · $appLabel", mine.title, listOfNotNull(mine.subtitle,
            (if (mine.playing) "▶  " else "❙❙  ") + context.getString(R.string.widget_radio_hint)), live = mine.playing, playing = mine.playing)
    }

    fun stats(context: Context, s: DeviceStats.Snapshot): WidgetContent = WidgetContent(
        name(context, WidgetKind.STATS),
        context.getString(R.string.widget_ram, DeviceStats.ramLine(s), s.ramPercent),
        listOfNotNull(
            listOfNotNull(
                s.cpuMhz?.let { String.format(Locale.ROOT, "CPU %.2f GHz", it / 1000f) },
                if (s.downKbps != null && s.upKbps != null) "↓ ${DeviceStats.rate(s.downKbps)}  ↑ ${DeviceStats.rate(s.upKbps)}" else null,
            ).joinToString("  ·  ").takeIf { it.isNotEmpty() },
        ),
        meters = listOfNotNull(
            Meter(context.getString(R.string.widget_meter_memory), s.ramPercent / 100f, warn = s.ramPercent >= 90),
            s.tempC?.let { Meter(String.format(Locale.ROOT, "%s %.0f °C", context.getString(R.string.widget_meter_heat), it), (it / 90f), warn = it >= 75f) },
            storageUsed(context)?.let { (used, free) -> Meter(context.getString(R.string.widget_storage, free), used) },
        ),
    )

    /** Storage used (0 to 1) and free, as text; null when the data partition can't be read. */
    private fun storageUsed(context: Context): Pair<Float, String>? = try {
        val fs = StatFs(Environment.getDataDirectory().path)
        val total = fs.totalBytes.coerceAtLeast(1)
        (1f - fs.availableBytes.toFloat() / total) to Formatter.formatShortFileSize(context, fs.availableBytes)
    } catch (_: RuntimeException) {
        null
    }

    /**
     * What the home feeds have coming: live items first, then the soonest to start, at most
     * [max]. Items with no start time and ones that have finished are not "up next".
     */
    fun upcoming(channels: List<AppChannel>, now: Long, max: Int = 3): List<WatchItem> =
        channels.flatMap { it.items }
            .filter { it.live || it.startMs > now }
            .distinctBy { it.packageName to it.title }
            .sortedWith(compareBy<WatchItem> { if (it.live) 0 else 1 }.thenBy { it.startMs })
            .take(max)

    fun upNext(context: Context, items: List<WatchItem>, now: Long = System.currentTimeMillis()): WidgetContent {
        val eyebrow = name(context, WidgetKind.UP_NEXT)
        val first = items.firstOrNull() ?: return WidgetContent(eyebrow, context.getString(R.string.widget_up_next_none), listOf(context.getString(R.string.widget_up_next_none_meta)))
        fun whenOf(item: WatchItem) = if (item.live) context.getString(R.string.widget_live) else AppFeeds.whenText(context, item.startMs, now)
        return WidgetContent(
            "$eyebrow · ${whenOf(first)}",
            first.title,
            items.drop(1).map { "${whenOf(it)}  ${it.title}" },
            live = first.live,
        )
    }
}
