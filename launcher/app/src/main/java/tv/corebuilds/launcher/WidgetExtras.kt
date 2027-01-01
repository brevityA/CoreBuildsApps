package tv.corebuilds.launcher

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.format.DateFormat
import android.view.View
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import tv.corebuilds.launcher.LauncherActivity.Companion.REQUEST_PICK_IMAGE
import tv.corebuilds.launcher.LauncherActivity.Companion.WIDGET_ART

/** What the Countdown widget counts to. NEXT: whatever the home feeds have starting soonest. */
internal data class Countdown(
    val to: To = To.NEXT,
    /** PICKED: when it starts (UTC ms). */
    val at: Long = 0L,
    /** DATE: every year on this day, at this hour. */
    val month: Int = 1,
    val day: Int = 1,
    val hour: Int = 0,
    /** The picked show's title, or the date's own name. */
    val name: String = "",
) {
    enum class To(val label: Int) { NEXT(R.string.countdown_next), PICKED(R.string.countdown_picked), DATE(R.string.countdown_date) }

    /** The name last: it is the user's, and may hold anything. */
    fun stored() = listOf(to.name, at, month, day, hour, name).joinToString(";")

    /** The coming one's start; today's for as long as the day lasts. 29 February is the 28th in other years. */
    fun date(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        fun on(year: Int) = LocalDate.of(year, month, min(day, YearMonth.of(year, month).lengthOfMonth()))
        val day = on(today.year).let { if (it.isBefore(today)) on(today.year + 1) else it }
        return day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
    }

    companion object {
        /** A picked show says it has started for this long, then the widget goes back to what is next. */
        const val STARTED_MS = 3 * 3_600_000L

        /** Days in [month], counting 29 February. */
        fun days(month: Int) = Month.of(month).maxLength()

        fun parse(stored: String?): Countdown {
            val p = stored?.split(';', limit = 6)?.takeIf { it.size == 6 } ?: return Countdown()
            val month = p[2].toIntOrNull()?.takeIf { it in 1..12 } ?: 1
            return Countdown(To.entries.firstOrNull { it.name == p[0] } ?: To.NEXT, p[1].toLongOrNull() ?: 0L, month,
                p[3].toIntOrNull()?.takeIf { it in 1..days(month) } ?: 1, p[4].toIntOrNull()?.takeIf { it in 0..23 } ?: 0, p[5])
        }
    }
}

/** The pictures the Photos widget turns through, by file in [WidgetPictures], and how long each stays. */
internal data class WidgetPhotos(val names: List<String> = emptyList(), val minutes: Int = 5) {
    fun stored() = "$minutes;${names.joinToString("+")}"

    /** The one to show at [now]; [step] is how many times OK has moved on. */
    fun at(now: Long, step: Int, gone: Set<String> = emptySet()): String? =
        names.filter { it !in gone }.let { if (it.isEmpty()) null else it[(now / 60_000L / minutes + step).mod(it.size)] }

    companion object {
        /** Each is a file of its own in Core's storage. */
        const val MAX = 20
        val MINUTES = listOf(1, 5, 15, 60)

        fun parse(stored: String?): WidgetPhotos {
            val p = stored?.split(';') ?: return WidgetPhotos()
            return WidgetPhotos(p.getOrNull(1).orEmpty().split('+').filter(WidgetPictures::named).distinct().take(MAX), p[0].toIntOrNull()?.takeIf { it in MINUTES } ?: 5)
        }
    }
}

/** The App shortcuts widget's apps, as small tiles. The widget keeps focus; the arrows move [at] inside it first. */
internal class AppGrid(context: Context) : View(context) {
    var apps: List<LaunchableApp> = emptyList()
        set(value) {
            if (field == value) return
            // The same app stays chosen when the list round it changes.
            val on = field.getOrNull(at)?.packageName
            field = value
            at = value.indexOfFirst { it.packageName == on }.takeIf { it >= 0 } ?: at.coerceIn(0, (value.size - 1).coerceAtLeast(0))
            invalidate()
        }
    var at = 0
        private set
    /** The widget has focus: the chosen tile is ringed. */
    var lit = false
        set(value) { if (field != value) { field = value; invalidate() } }
    var ringColour = 0
        set(value) { if (field != value) { field = value; invalidate() } }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33000000 }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val smooth = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val tile = RectF()
    private val art = RectF()
    private val clip = Path()

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    private val gap get() = context.dp(8).toFloat()

    /** Room round the tiles for the ring, which would be cut off at the edge. */
    private val edge get() = context.dp(4).toFloat()

    private fun tileWidth(cols: Int): Float {
        val rows = (apps.size + cols - 1) / cols
        return min((width - edge * 2 - gap * (cols - 1)) / cols, (height - edge * 2 - gap * (rows - 1)) / rows * ASPECT)
    }

    /** As many across as makes the tiles largest. */
    val cols: Int get() = if (width == 0 || apps.isEmpty()) MAX / 2 else (1..apps.size).maxBy(::tileWidth)

    fun choose(packageName: String) {
        val i = apps.indexOfFirst { it.packageName == packageName }
        if (i >= 0 && i != at) { at = i; invalidate() }
    }

    /** Moves inside the grid; false when [direction] leads out of it. */
    fun step(direction: Int): Boolean {
        val c = cols
        val next = when (direction) {
            FOCUS_LEFT -> if (at % c > 0) at - 1 else return false
            FOCUS_RIGHT -> if (at % c < c - 1 && at < apps.lastIndex) at + 1 else return false
            FOCUS_UP -> if (at >= c) at - c else return false
            // Under a tile with none below it, the last one of the shorter row.
            FOCUS_DOWN -> if (at / c < apps.lastIndex / c) min(at + c, apps.lastIndex) else return false
            else -> return false
        }
        at = next
        invalidate()
        return true
    }

    /** Focus came in going [direction]: onto the side it came from. */
    fun enter(direction: Int) {
        if (apps.isEmpty()) return
        when (direction) {
            FOCUS_RIGHT -> at = 0
            FOCUS_LEFT -> at = min(cols, apps.size) - 1
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (apps.isEmpty() || width == 0 || height == 0) return
        val c = cols
        val w = tileWidth(c)
        val h = w / ASPECT
        if (w <= 0f) return
        val rows = (apps.size + c - 1) / c
        // A last line that is not full stands in the middle.
        fun left(row: Int) = min(c, apps.size - row * c).let { on -> (width - w * on - gap * (on - 1)) / 2 }
        val top = (height - h * rows - gap * (rows - 1)) / 2
        val round = min(context.dp(8).toFloat(), h / 4)
        apps.forEachIndexed { i, app ->
            val x = left(i / c) + i % c * (w + gap)
            val y = top + i / c * (h + gap)
            tile.set(x, y, x + w, y + h)
            canvas.drawRoundRect(tile, round, round, fill)
            val banner = app.art.banner
            (banner ?: app.art.icon)?.let { picture ->
                canvas.save()
                clip.rewind()
                clip.addRoundRect(tile, round, round, Path.Direction.CW)
                canvas.clipPath(clip)
                val inset = if (banner != null) 0f else h * 0.12f
                val f = min((w - inset * 2) / picture.width, (h - inset * 2) / picture.height)
                val dx = picture.width * f / 2
                val dy = picture.height * f / 2
                art.set(tile.centerX() - dx, tile.centerY() - dy, tile.centerX() + dx, tile.centerY() + dy)
                canvas.drawBitmap(picture, null, art, smooth)
                canvas.restore()
            }
            if (lit && i == at) {
                ring.color = ringColour
                ring.strokeWidth = context.dp(2.5f).toFloat()
                // Just outside the tile, in the gap: it covers none of the picture.
                val o = ring.strokeWidth / 2 + context.dp(1)
                tile.inset(-o, -o)
                canvas.drawRoundRect(tile, round + o, round + o, ring)
            }
        }
    }

    companion object {
        const val MAX = 6
        private const val ASPECT = 16f / 9f
    }
}

/** What is left until [at], in the two largest units, rounded up to the minute: it says 1m until it starts. */
internal fun countdownLeft(context: Context, at: Long, now: Long): String {
    val minutes = ((at - now + 59_999L) / 60_000L).coerceAtLeast(1L)
    val d = (minutes / 1440).toInt()
    val h = (minutes / 60 % 24).toInt()
    val m = (minutes % 60).toInt()
    return when {
        d > 0 -> if (h > 0) context.getString(R.string.countdown_days_hours, d, h) else context.resources.getQuantityString(R.plurals.countdown_days, d, d)
        h > 0 -> context.getString(R.string.countdown_hours_minutes, h, m)
        else -> context.getString(R.string.countdown_minutes, m)
    }
}

/** The shows and games a countdown can go to: those with a start still to come, each game once. */
internal fun LauncherActivity.countable(now: Long, max: Int = 40): List<WatchItem> =
    Widgets.upcoming(channels.map { ch -> ch.copy(items = ch.items.filter { !it.live && it.startMs > now }) }, now, max)

/** The feed's own entry for a picked show; the nearest start, when the feed has moved it or has two by that name. */
private fun LauncherActivity.pickedItem(c: Countdown): WatchItem? =
    channels.flatMap { it.items }.filter { it.title == c.name && it.startMs > 0 && abs(it.startMs - c.at) < 86_400_000L }.minByOrNull { abs(it.startMs - c.at) }

/** What each Countdown, Photos and App shortcuts holds: the first's in the settings they always had, the others' in their own. */
internal fun HomeSettings.countdownOf(kind: WidgetKind) = if (kind.number == 1) countdown else countdowns[kind] ?: Countdown()
internal fun HomeSettings.photosOf(kind: WidgetKind) = if (kind.number == 1) widgetPhotos else photoSets[kind] ?: WidgetPhotos()
internal fun HomeSettings.appsOf(kind: WidgetKind) = if (kind.number == 1) widgetApps else appSets[kind].orEmpty()
internal fun HomeSettings.withCountdown(kind: WidgetKind, c: Countdown) = when {
    kind.number == 1 -> copy(countdown = c)
    c == Countdown() -> copy(countdowns = countdowns - kind)
    else -> copy(countdowns = countdowns + (kind to c))
}
internal fun HomeSettings.withPhotos(kind: WidgetKind, p: WidgetPhotos) = when {
    kind.number == 1 -> copy(widgetPhotos = p)
    p == WidgetPhotos() -> copy(photoSets = photoSets - kind)
    else -> copy(photoSets = photoSets + (kind to p))
}
internal fun HomeSettings.withApps(kind: WidgetKind, list: List<String>) = when {
    kind.number == 1 -> copy(widgetApps = list)
    list.isEmpty() -> copy(appSets = appSets - kind)
    else -> copy(appSets = appSets + (kind to list))
}

private fun LauncherActivity.stepOf(kind: WidgetKind) = photoStep[kind] ?: 0

/** One row for each of [kinds] that can be on Home again: it goes in beside its sibling and its page opens, to say what it is for. */
internal fun LauncherActivity.anotherWidgetItems(kinds: List<WidgetKind>): List<PanelItem> = kinds.map { it.base }.distinct().mapNotNull { base ->
    val next = WidgetKind.another(base, state.settings.widgets) ?: return@mapNotNull null
    PanelItem(getString(R.string.widget_another, Widgets.label(this, base)), meta = getString(R.string.widget_another_meta)) {
        if (state.settings.widgets.size >= WidgetKind.MAX) { toast(getString(R.string.widgets_full, WidgetKind.MAX)); return@PanelItem }
        updateSettings { it.copy(widgets = WidgetKind.with(next, it.widgets)) }
        panel.push { widgetPage(next) }
    }
}

/** The entry the countdown is on, for OK; null for a date, or with nothing coming up. */
internal fun LauncherActivity.countdownItem(now: Long, kind: WidgetKind = WidgetKind.COUNTDOWN): WatchItem? {
    val c = state.settings.countdownOf(kind)
    if (c.to == Countdown.To.DATE) return null
    if (c.to == Countdown.To.PICKED) {
        val item = pickedItem(c)
        if (now - (item?.startMs ?: c.at) < Countdown.STARTED_MS) return item
    }
    return countable(now, 1).firstOrNull()
}

internal fun LauncherActivity.countdownContent(now: Long, kind: WidgetKind = WidgetKind.COUNTDOWN): WidgetContent {
    val eyebrow = Widgets.label(this, WidgetKind.COUNTDOWN)
    val c = state.settings.countdownOf(kind)
    if (c.to == Countdown.To.DATE) {
        val at = c.date(now)
        val name = c.name.ifBlank { getString(R.string.countdown_date_name) }
        val day = DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM"), Date(at)).toString()
        return WidgetContent(eyebrow, if (at <= now) getString(R.string.countdown_today) else countdownLeft(this, at, now), listOf(name, day), live = at <= now)
    }
    val item = countdownItem(now, kind)
    // A picked show its feed no longer lists still counts down: its name and start are kept.
    val kept = c.to == Countdown.To.PICKED && item == null && now - c.at < Countdown.STARTED_MS
    if (item == null && !kept) return WidgetContent(eyebrow, getString(R.string.countdown_nothing), listOf(getString(R.string.countdown_none)))
    val at = item?.startMs ?: c.at
    val started = at <= now
    return WidgetContent(eyebrow, if (started) getString(R.string.countdown_started) else countdownLeft(this, at, now),
        listOf(item?.title ?: c.name, AppFeeds.whenText(this, at, now)), live = started)
}

private fun LauncherActivity.setCountdown(kind: WidgetKind, change: (Countdown) -> Countdown) = updateSettings { it.withCountdown(kind, change(it.countdownOf(kind))) }

internal fun LauncherActivity.countdownItems(kind: WidgetKind = WidgetKind.COUNTDOWN): List<PanelItem> {
    val c = state.settings.countdownOf(kind)
    val items = ArrayList<PanelItem>()
    items += cycle(getString(R.string.countdown_to), Countdown.To.entries.filter { it != Countdown.To.PICKED || c.to == it }, c.to, { getString(it.label) }, default = Countdown.To.NEXT) { v ->
        setCountdown(kind) { it.copy(to = v, name = if (v == it.to) it.name else "") }
    }
    items += PanelItem(getString(R.string.countdown_pick), value = c.name.takeIf { c.to == Countdown.To.PICKED }, kind = ItemKind.NAV) { panel.push { countdownPickPage(kind) } }
    if (c.to == Countdown.To.DATE) {
        items += PanelItem(getString(R.string.countdown_name), value = c.name.ifBlank { getString(R.string.countdown_date_name) }) {
            askRowName(c.name, R.string.countdown_name, R.string.countdown_name, R.string.countdown_name_hint, R.string.countdown_date_name) { name ->
                setCountdown(kind) { it.copy(name = name) }
                if (panel.isOpen) panel.refresh()
            }
        }
        items += cycle(getString(R.string.countdown_month), (1..12).toList(), c.month, { Month.of(it).getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault()) }) { v ->
            setCountdown(kind) { it.copy(month = v, day = min(it.day, Countdown.days(v))) }
        }
        items += cycle(getString(R.string.countdown_day), (1..Countdown.days(c.month)).toList(), c.day, { it.toString() }) { v -> setCountdown(kind) { it.copy(day = v) } }
        items += cycle(getString(R.string.countdown_hour), (0..23).toList(), c.hour, { Widgets.hourLabel(this, it) }) { v -> setCountdown(kind) { it.copy(hour = v) } }
    }
    return items
}

private fun LauncherActivity.countdownPickPage(kind: WidgetKind): PanelPage {
    val now = System.currentTimeMillis()
    val c = state.settings.countdownOf(kind)
    return PanelPage(Widgets.name(this, kind).uppercase(Locale.getDefault()), getString(R.string.countdown_pick), empty = getString(R.string.widget_up_next_none_meta),
        items = countable(now).map { item ->
            PanelItem(item.title, meta = AppFeeds.whenText(this, item.startMs, now), selected = c.to == Countdown.To.PICKED && c.name == item.title && abs(c.at - item.startMs) < 60_000L) {
                setCountdown(kind) { it.copy(to = Countdown.To.PICKED, at = item.startMs, name = item.title) }
                panel.back()
            }
        })
}

// ---------------------------------------------------------------- app shortcuts

/** The apps picked for App shortcuts, or the first favourites until some are; hidden and uninstalled ones are left out. */
internal fun LauncherActivity.widgetApps(kind: WidgetKind = WidgetKind.APPS): List<LaunchableApp> {
    val byPackage = apps.associateBy { it.packageName }
    return state.settings.appsOf(kind).ifEmpty { favouritesShown() }.mapNotNull { byPackage[it] }.filter { it.packageName !in state.hidden }.take(AppGrid.MAX)
}

/** Every app, the chosen ones first and in their order; OK adds or takes away. */
internal fun LauncherActivity.widgetAppsPage(kind: WidgetKind = WidgetKind.APPS): PanelPage {
    val chosen = widgetApps(kind)
    val on = chosen.map { it.packageName }
    val rest = apps.filter { it.packageName !in on && it.packageName !in state.hidden }.sortedBy { it.label.lowercase(Locale.getDefault()) }
    return PanelPage(Widgets.name(this, kind).uppercase(Locale.getDefault()), getString(R.string.widget_apps_choose), body = getString(R.string.widget_apps_body, AppGrid.MAX),
        items = (chosen + rest).map { app ->
            PanelItem(app.label, art = app.art, selected = app.packageName in on) {
                when {
                    app.packageName in on -> if (on.size > 1) updateSettings { it.withApps(kind, on - app.packageName) }
                    on.size >= AppGrid.MAX -> toast(getString(R.string.widget_apps_full, AppGrid.MAX))
                    else -> updateSettings { it.withApps(kind, on + app.packageName) }
                }
            }
        })
}

internal fun LauncherActivity.widgetAppsItem(kind: WidgetKind = WidgetKind.APPS) = PanelItem(getString(R.string.widget_apps_choose), value = widgetApps(kind).size.toString(), kind = ItemKind.NAV) { panel.push { widgetAppsPage(kind) } }

// ---------------------------------------------------------------- photos

internal fun LauncherActivity.photosContent(card: WidgetCard): WidgetContent {
    val p = state.settings.photosOf(card.widget)
    val name = Widgets.label(this, WidgetKind.PHOTOS)
    val at = p.names.indexOf(p.at(System.currentTimeMillis(), stepOf(card.widget), card.photosGone))
    return if (at < 0) WidgetContent(name, getString(R.string.photos_none), listOf(getString(R.string.photos_none_meta)))
        else WidgetContent(name, getString(R.string.photos_one, at + 1), emptyList())
}

/** Puts the picture whose turn it is on [card], read off the main thread; one whose file is gone is passed over. */
internal fun LauncherActivity.updatePhoto(card: WidgetCard) {
    val name = state.settings.photosOf(card.widget).at(System.currentTimeMillis(), stepOf(card.widget), card.photosGone)
    if (name == card.photoName) return
    card.photoName = name
    if (name == null) { card.showPhoto(null); return }
    runLocal {
        val loaded = WidgetPictures.load(applicationContext, name)
        runOnUiThread {
            if (isDestroyed || card.photoName != name) return@runOnUiThread
            if (loaded != null) { card.showPhoto(loaded.bitmap); return@runOnUiThread }
            card.photosGone += name
            updatePhoto(card)
            card.show(photosContent(card))
        }
    }
}

internal fun LauncherActivity.nextPhoto(card: WidgetCard) {
    photoStep[card.widget] = stepOf(card.widget) + 1
    updatePhoto(card)
    card.show(photosContent(card))
}

internal fun LauncherActivity.photosItems(kind: WidgetKind = WidgetKind.PHOTOS): List<PanelItem> {
    val p = state.settings.photosOf(kind)
    return listOf(
        PanelItem(getString(R.string.photos_pictures), value = p.names.size.toString(), kind = ItemKind.NAV) { panel.push { photosPage(kind) } },
        cycle(getString(R.string.photos_every), WidgetPhotos.MINUTES, p.minutes, { resources.getQuantityString(R.plurals.photos_minutes, it, it) }, default = WidgetPhotos().minutes) { v ->
            updateSettings { it.withPhotos(kind, it.photosOf(kind).copy(minutes = v)) }
        },
    )
}

internal fun LauncherActivity.photosPage(kind: WidgetKind = WidgetKind.PHOTOS): PanelPage {
    if (!panel.crawling) backdrop.preview = null
    val names = state.settings.photosOf(kind).names
    return PanelPage(Widgets.name(this, kind).uppercase(Locale.getDefault()), getString(R.string.photos_pictures), body = getString(R.string.photos_body, WidgetPhotos.MAX), items = listOf(
        PanelItem(getString(R.string.photos_add)) {
            pendingArtApp = WIDGET_ART + kind.name
            val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            if (!startPicker(pick, REQUEST_PICK_IMAGE, getString(R.string.wallpaper_pick))) {
                pendingArtApp = null
                toast(getString(R.string.art_no_image_picker))
            }
        },
        PanelItem(getString(R.string.wallpaper_core), meta = getString(R.string.wallpaper_core_meta), kind = ItemKind.NAV) { panel.push { seriesPage(kind) } },
    ) + names.mapIndexed { i, name ->
        PanelItem(getString(R.string.photos_one, i + 1), meta = getString(R.string.photos_remove), section = if (i == 0) getString(R.string.photos_added) else null,
            onFocus = { widgetCard(kind)?.let { card -> previewPhoto(card, name) } }) {
            updateSettings { it.withPhotos(kind, it.photosOf(kind).let { p -> p.copy(names = p.names - name) }) }
            panel.refresh()
        }
    })
}

/** Its row in the list has focus: the widget turns to it, so "Picture 3" can be told from the rest. */
private fun LauncherActivity.previewPhoto(card: WidgetCard, name: String) {
    val p = state.settings.photosOf(card.widget)
    val shown = p.names.filter { it !in card.photosGone }
    val want = shown.indexOf(name)
    val now = shown.indexOf(p.at(System.currentTimeMillis(), stepOf(card.widget), card.photosGone))
    if (want < 0 || now < 0 || want == now) return
    photoStep[card.widget] = stepOf(card.widget) + want - now
    updatePhoto(card)
    card.show(photosContent(card))
}

/** Copies each picture [read] gives here and adds it, as far as there is room. */
internal fun LauncherActivity.addPhotos(kind: WidgetKind, read: List<() -> ByteArray?>) {
    val room = WidgetPhotos.MAX - state.settings.photosOf(kind).names.size
    if (room <= 0) { toast(getString(R.string.photos_full, WidgetPhotos.MAX)); return }
    runNet {
        val added = read.take(room).mapNotNull { one ->
            (try { one() } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null })?.let { WidgetPictures.save(applicationContext, it) }
        }
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (added.size < minOf(read.size, room)) toast(getString(R.string.wallpaper_failed)) else if (read.size > room) toast(getString(R.string.photos_full, WidgetPhotos.MAX))
            if (added.isEmpty()) return@runOnUiThread
            previewKey = null
            backdrop.preview = null
            recorded(getString(R.string.photos_add)) {
                updateSettings { s -> s.withPhotos(kind, s.photosOf(kind).let { p -> p.copy(names = (p.names + added).take(WidgetPhotos.MAX)) }) }
            }
            if (panel.isOpen) panel.refresh()
            sweepPictures()
        }
    }
}
