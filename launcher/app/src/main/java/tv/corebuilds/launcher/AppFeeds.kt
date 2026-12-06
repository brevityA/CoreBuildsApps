package tv.corebuilds.launcher

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.util.Log
import java.util.Calendar
import java.util.Locale

/**
 * Home feeds: rows an app hands Core directly, for apps whose content the TV
 * provider will not share with a launcher (Android only lets Core read its own
 * preview channels). An app takes part by exporting a read-only ContentProvider
 * with an intent filter for [ACTION]; Core finds every such provider and reads
 *
 *  - `content://<authority>/items`: one row per card. Every column is optional
 *    except `title`: `_id`, `row` (the shelf it sits on, in the order first
 *    seen), `title`, `subtitle`, `state` (live, upcoming, final or vod),
 *    `start_time` and `end_time` (UTC milliseconds), `poster_uri` (https or
 *    content), `intent_uri` (any URI the app opens, or an intent: URI) and
 *    `progress` (0 to 100).
 *  - `content://<authority>/info`, optional, one row: `title` (the shelf name
 *    when items give none), `guide_title` and `guide_uri` (a card at the end of
 *    the first shelf that opens the app's guide).
 *
 * The app calls notifyChange on its authority when the feed changes; Core
 * reloads a moment later. The spec Core hands to app developers is
 * docs/core-home-feed.md.
 */
internal object AppFeeds {
    const val ACTION = "tv.corebuilds.action.HOME_FEED"
    private const val TAG = "CoreFeeds"
    private const val MAX_ROWS = 6
    private const val MAX_ITEMS = 20

    /** One provider: whose it is and where it lives. */
    data class Source(val packageName: String, val authority: String)

    fun sources(context: Context): List<Source> = try {
        context.packageManager.queryIntentContentProviders(Intent(ACTION), 0)
            .mapNotNull { it.providerInfo }
            .filter { it.exported && it.authority != null }
            .map { Source(it.packageName, it.authority.split(';').first()) }
            .distinct()
    } catch (e: Exception) {
        Log.w(TAG, "feeds not found", e)
        emptyList()
    }

    /** Every feed's shelves, each a stable negative id so the hide switches and the channels' own ids never meet. */
    fun load(context: Context, now: Long = System.currentTimeMillis()): List<AppChannel> =
        sources(context).flatMap { read(context, it, now) }.also { if (it.isNotEmpty()) Log.i(TAG, "${it.size} feed rows") }

    fun rowId(authority: String, row: String): Long = -1L - (("$authority/$row").hashCode().toLong() and 0x7FFFFFFFL)

    private fun read(context: Context, source: Source, now: Long): List<AppChannel> {
        val base = Uri.parse("content://${source.authority}")
        var infoTitle: String? = null
        var guideTitle: String? = null
        var guideUri: String? = null
        try {
            context.contentResolver.query(base.buildUpon().appendPath("info").build(), null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    infoTitle = c.text("title")
                    guideTitle = c.text("guide_title")
                    guideUri = c.text("guide_uri")
                }
            }
        } catch (_: Exception) {
            // A feed may have no info.
        }
        val rows = LinkedHashMap<String, MutableList<Pair<Int, WatchItem>>>()
        try {
            context.contentResolver.query(base.buildUpon().appendPath("items").build(), null, null, null, null)?.use { c ->
                var index = 0
                while (c.moveToNext()) {
                    val title = c.text("title") ?: continue
                    val row = c.text("row") ?: infoTitle ?: ""
                    val state = c.text("state")?.lowercase(Locale.ROOT)
                    val start = c.long("start_time")
                    val end = c.long("end_time")
                    val live = state == "live" || (state == "upcoming" && start in 1..now && (end == 0L || now < end))
                    val line = listOfNotNull(
                        when {
                            live -> null
                            state == "final" -> context.getString(R.string.feed_final)
                            start > now -> whenText(context, start, now)
                            else -> null
                        },
                        c.text("subtitle"),
                    ).joinToString(" · ")
                    val progress = c.long("progress").coerceIn(0, 100)
                    val item = WatchItem(
                        id = c.long("_id").takeIf { it != 0L } ?: (rowId(source.authority, row) * 1000 - index),
                        title = title,
                        season = null,
                        episode = null,
                        episodeTitle = line.ifEmpty { null },
                        positionMs = progress,
                        durationMs = if (progress > 0) 100 else 0,
                        packageName = source.packageName,
                        art = c.text("poster_uri"),
                        intentUri = launchUri(c.text("intent_uri"), source.packageName),
                        badge = when {
                            live -> context.getString(R.string.feed_live)
                            else -> null
                        },
                        live = live,
                    )
                    // Live first, then what starts soonest; finished and on-demand keep the app's order after.
                    val rank = when {
                        live -> 0
                        start > now -> 1
                        else -> 2
                    }
                    rows.getOrPut(row) { ArrayList() } += rank to item.copy(startMs = start, endMs = end)
                    index++
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "feed ${source.authority} unreadable", e)
            return emptyList()
        }
        // A feed that answers with nothing (its app mid-refresh, say, or just opened to play a game) keeps
        // its last rows for half an hour rather than leaving only the guide card. Games that have ended since
        // drop out; results that had already ended stay.
        if (rows.isEmpty()) {
            val kept = synchronized(lastGood) { lastGood[source.authority] }
            if (kept != null && now - kept.first < KEEP_MS) {
                val still = kept.second.map { ch -> ch.copy(items = ch.items.filter { it.endMs == 0L || it.endMs > now || it.endMs <= kept.first }) }
                    .filter { it.items.isNotEmpty() }
                if (still.isNotEmpty()) {
                    Log.i(TAG, "feed ${source.authority} came back empty: keeping its last rows")
                    return withGuide(context, still.toMutableList(), source, infoTitle, guideTitle, guideUri)
                }
            }
        }
        val out = rows.entries.take(MAX_ROWS).map { (name, items) ->
            val sorted = items.sortedWith(compareBy<Pair<Int, WatchItem>> { it.first }
                .thenBy { if (it.first == 1) it.second.startMs else 0L })
                .map { it.second }.take(MAX_ITEMS)
            AppChannel(rowId(source.authority, name), source.packageName, name, sorted)
        }.filter { it.items.isNotEmpty() }.toMutableList()
        if (out.isNotEmpty()) synchronized(lastGood) { lastGood[source.authority] = now to out.toList() }
        return withGuide(context, out, source, infoTitle, guideTitle, guideUri)
    }

    /** The last rows each feed gave, and when: what an empty answer falls back to. */
    private val lastGood = HashMap<String, Pair<Long, List<AppChannel>>>()
    private const val KEEP_MS = 30 * 60_000L

    private fun withGuide(context: Context, out: MutableList<AppChannel>, source: Source, infoTitle: String?, guideTitle: String?, guideUri: String?): List<AppChannel> {
        val guide = launchUri(guideUri, source.packageName)
        if (guide != null) {
            val card = WatchItem(
                id = rowId(source.authority, "guide"),
                title = guideTitle ?: context.getString(R.string.feed_guide),
                season = null, episode = null, episodeTitle = null,
                positionMs = 0, durationMs = 0,
                packageName = source.packageName,
                art = null,
                intentUri = guide,
            )
            if (out.isEmpty()) out += AppChannel(rowId(source.authority, ""), source.packageName, infoTitle.orEmpty(), listOf(card))
            else out[0] = out[0].copy(items = out[0].items + card)
        }
        return out
    }

    /** A plain link (sports://events?id=7) opens in the feed's own app, with no chooser; an intent: URI is used as given. */
    fun launchUri(raw: String?, packageName: String): String? {
        val uri = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (uri.startsWith("intent:") || uri.startsWith("#Intent")) return uri
        return try {
            Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(packageName).toUri(Intent.URI_INTENT_SCHEME)
        } catch (_: Exception) { null }
    }

    /** "Today 19:30", "Tomorrow 19:30", "Sat 19:30", then "12 Dec 19:30". */
    fun whenText(context: Context, start: Long, now: Long): String {
        val time = DateFormat.getTimeFormat(context).format(java.util.Date(start))
        val day = Calendar.getInstance().apply { timeInMillis = now; truncate() }
        val then = Calendar.getInstance().apply { timeInMillis = start; truncate() }
        val days = ((then.timeInMillis - day.timeInMillis + 43_200_000L) / 86_400_000L).toInt()
        val locale = context.resources.configuration.locales[0]
        return when {
            days <= 0 -> context.getString(R.string.feed_today, time)
            days == 1 -> context.getString(R.string.feed_tomorrow, time)
            days < 7 -> "${java.text.SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "EEE"), locale).format(java.util.Date(start))} $time"
            else -> "${java.text.SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "dMMM"), locale).format(java.util.Date(start))} $time"
        }
    }

    private fun Calendar.truncate() {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }

    private fun Cursor.text(column: String): String? {
        val i = getColumnIndex(column)
        return if (i < 0 || isNull(i)) null else getString(i)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun Cursor.long(column: String): Long {
        val i = getColumnIndex(column)
        return if (i < 0 || isNull(i)) 0L else try { getLong(i) } catch (_: Exception) { getString(i)?.toLongOrNull() ?: 0L }
    }

    /**
     * Calls [onChange] (on the main thread, at most once a second and a half)
     * whenever a feed says it changed. Returns what to hand to [stop].
     */
    fun watch(context: Context, sources: List<Source>, onChange: () -> Unit): ContentObserver? {
        if (sources.isEmpty()) return null
        val handler = Handler(Looper.getMainLooper())
        val fire = Runnable(onChange)
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                handler.removeCallbacks(fire)
                handler.postDelayed(fire, 1500)
            }
        }
        for (s in sources) try {
            context.contentResolver.registerContentObserver(Uri.parse("content://${s.authority}"), true, observer)
        } catch (_: Exception) {
            // A feed that cannot be watched is still read on every return to Home.
        }
        return observer
    }

    fun stop(context: Context, observer: ContentObserver?) {
        observer?.let { try { context.contentResolver.unregisterContentObserver(it) } catch (_: Exception) {} }
    }
}
