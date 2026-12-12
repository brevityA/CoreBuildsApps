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

/** What one widget shows: a small label, one large line, and up to three short lines under it. */
internal data class WidgetContent(val eyebrow: String, val headline: String, val lines: List<String> = emptyList(), val live: Boolean = false)

/**
 * A widget on Home: a card two cards wide in Core's card language. It keeps no timer of its
 * own; the activity hands it new [WidgetContent] once a second while Home is in front, and
 * only text that changed is set, so an unchanged widget costs no layout.
 */
@SuppressLint("ViewConstructor")
internal class WidgetCard(context: Context, val widget: WidgetKind) : FocusCard(context, RowKind.WIDGETS) {
    private val eyebrow: TextView = context.eyebrow("", Accent.primary, sizeSp = 10f, tracking = 0.18f)
    private val headline: TextView = context.text("", 26f, context.getColor(R.color.cb_text), weight = 600).apply {
        setAutoSizeTextTypeUniformWithConfiguration(15, 26, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
    }
    private val lines = List(3) { context.text("", 13f, context.getColor(R.color.cb_text2), weight = 400) }
    private var shown: WidgetContent? = null

    init {
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(CardArtFactory.mix(context.getColor(R.color.cb_night), context.getColor(R.color.cb_accent), 0.10f), context.getColor(R.color.cb_night)),
        ).apply { cornerRadius = radius }
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(20), context.dp(12), context.dp(20), context.dp(12))
        }
        column.addView(eyebrow)
        column.addView(headline, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(2) })
        lines.forEach { column.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(1) }) }
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    private var textScale = 1f

    /** A resized widget's text grows and shrinks with it ([f] = its size against the base). */
    fun textScale(f: Float) {
        if (f == textScale) return
        textScale = f
        val sp = android.util.TypedValue.COMPLEX_UNIT_SP
        eyebrow.setTextSize(sp, 10f * f)
        headline.setAutoSizeTextTypeUniformWithConfiguration((15 * f).toInt().coerceAtLeast(9), (26 * f).toInt().coerceAtLeast(12), 1, sp)
        lines.forEach { it.setTextSize(sp, 13f * f) }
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
        contentDescription = listOf(content.eyebrow, content.headline).plus(content.lines).joinToString(". ")
    }

    /** Short cards (Compact rows): the third line steps aside before the headline is squeezed. */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (h == 0) return
        val room = h >= context.dp(150)
        post { lines[2].maxLines = if (room) 1 else 0; if (!room) lines[2].visibility = GONE }
    }
}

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
            (if (mine.playing) "▶  " else "❙❙  ") + context.getString(R.string.widget_radio_hint)), live = mine.playing)
    }

    fun stats(context: Context, s: DeviceStats.Snapshot): WidgetContent = WidgetContent(
        name(context, WidgetKind.STATS),
        context.getString(R.string.widget_ram, DeviceStats.ramLine(s), s.ramPercent),
        listOfNotNull(
            listOfNotNull(
                s.cpuMhz?.let { String.format(Locale.ROOT, "CPU %.2f GHz", it / 1000f) },
                s.tempC?.let { String.format(Locale.ROOT, "%.0f °C", it) },
            ).joinToString("  ·  ").takeIf { it.isNotEmpty() },
            if (s.downKbps != null && s.upKbps != null) "↓ ${DeviceStats.rate(s.downKbps)}   ↑ ${DeviceStats.rate(s.upKbps)}" else null,
            freeStorage(context)?.let { context.getString(R.string.widget_storage, it) },
        ),
    )

    private fun freeStorage(context: Context): String? = try {
        Formatter.formatShortFileSize(context, StatFs(Environment.getDataDirectory().path).availableBytes)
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
