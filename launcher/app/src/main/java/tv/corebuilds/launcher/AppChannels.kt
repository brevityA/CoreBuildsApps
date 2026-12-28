package tv.corebuilds.launcher

import android.content.Context
import android.media.tv.TvContract
import android.util.Log

/** One app's preview channel (YouTube's "Recommended", say) and what is in it now. */
internal data class AppChannel(
    val id: Long,
    val packageName: String,
    val name: String,
    val items: List<WatchItem>,
    /** A home feed row's own id, also for the rows split from it by league. */
    val feedBase: Long = id,
    /** Every category (league) the feed row's cards carry, when it has two or more: what Leagues offers. */
    val categories: List<String> = emptyList(),
    /** The row's title as the user renamed it, shown as it is (no app name before it). */
    val label: String? = null,
    /** A row an app's home feed gave (Stadium Sync's, say): the ones with Games settings. */
    val fromFeed: Boolean = false,
    /** A row of an app's live channels, top lists or radio ([FeedLive]): the app, and which of its rows this is. */
    val liveOf: AppFeeds.Source? = null,
    val liveKey: String? = null,
    /** One app's rows gathered into a section ([AppSections]): its tabs. Empty for a plain row. */
    val tabs: List<SectionTab> = emptyList(),
)

/**
 * Google TV's app rows: the preview channels apps publish to the TV provider,
 * read with READ_TV_LISTINGS (the permission Continue Watching already asks
 * for). Each channel becomes a row under the "From your apps" slot.
 */
internal object AppChannels {
    private const val TAG = "CoreChannels"
    /**
     * Rows from apps, Live TV and Scores together. 8 was too few: nine followed leagues and a
     * Live TV row used every slot before an app's own channels (Stadium Sync's leagues) were reached.
     * Rows load their posters only as they scroll in, so more rows cost little until seen.
     */
    private const val MAX_CHANNELS = 24
    private const val MAX_ITEMS = 15
    /** AndroidX apps say this for a 1:1.44 film poster; the framework has no name for it. */
    private const val MOVIE_POSTER = 5

    /** Channels with at least one programme, the app's own order kept. Disk/binder work: off the main thread. */
    fun load(context: Context, hidden: Set<Long>): List<AppChannel> {
        // Home feeds come first: an app that hands Core its rows directly means them for Home.
        // Live channel rows lead: they are there only because the user picked them.
        val settings = LauncherPreferences.readSettings(context)
        val sources = AppFeeds.sources(context)
        val feeds = if (settings.appSections) {
            // Every game before any limit: the section picks from all the leagues at once.
            val now = System.currentTimeMillis()
            AppSections.of(AppFeeds.load(context, now, full = true) + FeedLive.homeRows(context, sources, now),
                sources.mapTo(HashSet()) { AppFeeds.guideId(it.authority) }, hidden, now)
        } else (FeedLive.homeRows(context, sources) + AppFeeds.load(context)).filter { it.id !in hidden }
        // Live TV's rows, the ones picked in Customise › Live TV, come after the apps' own feeds.
        // Then the score rows, one per league followed under Customise › Scores.
        val live = LiveTv.homeChannels(context).filter { it.id !in hidden } + Scores.homeChannels(context).filter { it.id !in hidden }
        if (!WatchNext.granted(context)) return (feeds + live).take(MAX_CHANNELS)
        // The TV's own channels, one row of what is on now, after the apps' rows.
        val guide = listOfNotNull(TvGuide.homeChannel(context)?.takeIf { it.id !in hidden })
        val media = if (settings.mediaRows) MediaRows.homeChannels(context, hidden) else emptyList()
        return (feeds + live + previewChannels(context, hidden) + media + guide).take(MAX_CHANNELS)
    }

    private fun previewChannels(context: Context, hidden: Set<Long>): List<AppChannel> {
        val channels = ArrayList<Triple<Long, String, String>>()
        try {
            context.contentResolver.query(
                TvContract.Channels.CONTENT_URI,
                arrayOf(TvContract.Channels._ID, TvContract.Channels.COLUMN_PACKAGE_NAME, TvContract.Channels.COLUMN_DISPLAY_NAME, TvContract.Channels.COLUMN_TYPE),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.getString(3) != TvContract.Channels.TYPE_PREVIEW) continue
                    val pkg = c.getString(1) ?: continue
                    channels += Triple(c.getLong(0), pkg, c.getString(2).orEmpty())
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "channels unreadable", e)
            return emptyList()
        }
        return channels.filter { it.first !in hidden }.mapNotNull { (id, pkg, name) ->
            val items = programmes(context, id, pkg)
            if (items.isEmpty()) null else AppChannel(id, pkg, name.ifBlank { pkg }, items)
        }.take(MAX_CHANNELS).also { Log.i(TAG, "${channels.size} preview channels, ${it.size} shown") }
    }

    private val backdrops = java.util.WeakHashMap<android.graphics.Bitmap, CardArt>()

    /** A programme's artwork as the home's backdrop: the tiny softened copy the backdrop scales up. */
    /** [pixels] is a readable copy of [art] when [art] is a hardware bitmap; one is made if not given. Safe from any thread. */
    fun backdrop(art: android.graphics.Bitmap, pixels: android.graphics.Bitmap? = null): CardArt = synchronized(backdrops) { backdrops[art] } ?: run {
        val small = android.graphics.Bitmap.createScaledBitmap(pixels ?: GpuBitmaps.readable(art), 48, 27, true)
        val one = android.graphics.Bitmap.createScaledBitmap(small, 1, 1, true)
        CardArt(null, null, one.getPixel(0, 0), soften(small), ArtSource.APP).also { synchronized(backdrops) { backdrops[art] = it } }
    }

    /** Blurs the tiny copy itself: scaled up as it was, a badge or a word on a poster showed as blocks. */
    internal fun soften(small: android.graphics.Bitmap): android.graphics.Bitmap {
        val w = small.width
        val h = small.height
        var from = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
        var to = IntArray(w * h)
        // Two passes each way of a five-wide average come close to a true blur.
        repeat(4) { pass ->
            val across = pass % 2 == 0
            for (y in 0 until h) for (x in 0 until w) {
                var a = 0; var r = 0; var g = 0; var b = 0
                for (k in -2..2) {
                    val c = if (across) from[y * w + (x + k).coerceIn(0, w - 1)] else from[(y + k).coerceIn(0, h - 1) * w + x]
                    a += c ushr 24; r += c shr 16 and 255; g += c shr 8 and 255; b += c and 255
                }
                to[y * w + x] = (a / 5 shl 24) or (r / 5 shl 16) or (g / 5 shl 8) or (b / 5)
            }
            val swap = from; from = to; to = swap
        }
        return android.graphics.Bitmap.createBitmap(from, w, h, android.graphics.Bitmap.Config.ARGB_8888)
    }

    /** Every preview channel, programmes or not, for the settings list. */
    fun all(context: Context): List<Triple<Long, String, String>> = AppFeeds.load(context).let { rows ->
        // A section taken off Home comes back here, above the rows inside it.
        val sections = if (LauncherPreferences.readSettings(context).appSections) rows.map { it.packageName }.distinct().map { Triple(AppSections.id(it), it, "") } else emptyList()
        sections + rows.map { Triple(it.id, it.packageName, it.name) }
    } + try {
        val out = ArrayList<Triple<Long, String, String>>()
        context.contentResolver.query(
            TvContract.Channels.CONTENT_URI,
            arrayOf(TvContract.Channels._ID, TvContract.Channels.COLUMN_PACKAGE_NAME, TvContract.Channels.COLUMN_DISPLAY_NAME, TvContract.Channels.COLUMN_TYPE),
            null, null, null,
        )?.use { c -> while (c.moveToNext()) if (c.getString(3) == TvContract.Channels.TYPE_PREVIEW) out += Triple(c.getLong(0), c.getString(1).orEmpty(), c.getString(2).orEmpty()) }
        out
    } catch (_: Exception) { emptyList() }

    private fun programmes(context: Context, channel: Long, pkg: String): List<WatchItem> {
        val out = ArrayList<WatchItem>()
        try {
            val from = TvContract.buildPreviewProgramsUriForChannel(channel)
            val columns = arrayOf(
                    TvContract.PreviewPrograms._ID,
                    TvContract.PreviewPrograms.COLUMN_TITLE,
                    TvContract.PreviewPrograms.COLUMN_EPISODE_TITLE,
                    TvContract.PreviewPrograms.COLUMN_POSTER_ART_URI,
                    TvContract.PreviewPrograms.COLUMN_THUMBNAIL_URI,
                    TvContract.PreviewPrograms.COLUMN_INTENT_URI,
                    TvContract.PreviewPrograms.COLUMN_BROWSABLE,
                    TvContract.PreviewPrograms.COLUMN_WEIGHT,
                    TvContract.PreviewPrograms.COLUMN_DURATION_MILLIS,
                    TvContract.PreviewPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS,
            )
            // 10 to 15, for Show art.
            val details = arrayOf(
                    TvContract.PreviewPrograms.COLUMN_RELEASE_DATE,
                    TvContract.PreviewPrograms.COLUMN_CANONICAL_GENRE,
                    TvContract.PreviewPrograms.COLUMN_REVIEW_RATING,
                    TvContract.PreviewPrograms.COLUMN_REVIEW_RATING_STYLE,
                    TvContract.PreviewPrograms.COLUMN_SHORT_DESCRIPTION,
                    TvContract.PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO,
            )
            // A TV whose list lacks one of the details still shows the row, without them.
            val cursor = try { context.contentResolver.query(from, columns + details, null, null, null) }
                catch (_: IllegalArgumentException) { null } ?: context.contentResolver.query(from, columns, null, null, null)
            cursor?.use { c ->
                val detailed = c.columnCount >= columns.size + details.size
                fun str(i: Int) = if (c.isNull(i)) null else c.getString(i)
                val weighted = ArrayList<Pair<Int, WatchItem>>()
                while (c.moveToNext()) {
                    if (!c.isNull(6) && c.getInt(6) == 0) continue
                    val title = str(1)?.takeIf { it.isNotBlank() } ?: continue
                    val poster = str(3)
                    val thumb = str(4)
                    val shape = if (!detailed || c.isNull(15)) -1 else c.getInt(15)
                    weighted += (if (c.isNull(7)) 0 else c.getInt(7)) to WatchItem(
                        id = c.getLong(0),
                        title = title,
                        season = null,
                        episode = null,
                        episodeTitle = str(2),
                        positionMs = if (c.isNull(9)) 0 else c.getLong(9),
                        durationMs = if (c.isNull(8)) 0 else c.getLong(8),
                        packageName = pkg,
                        art = thumb ?: poster,
                        intentUri = str(5),
                        wide = poster?.takeIf { thumb != null && it != thumb && shape == TvContract.PreviewPrograms.ASPECT_RATIO_16_9 },
                        facts = if (detailed) ShowFacts.of(str(10), str(11), str(12), if (c.isNull(13)) null else c.getInt(13), str(14)) else null,
                        scene = true,
                        tall = poster?.takeIf { shape == TvContract.PreviewPrograms.ASPECT_RATIO_2_3 || shape == MOVIE_POSTER },
                    )
                }
                // Heavier weight first, as the provider documents; ties keep the app's order.
                out += weighted.sortedByDescending { it.first }.map { it.second }
            }
        } catch (e: Exception) {
            Log.w(TAG, "programmes of $channel unreadable", e)
        }
        return out.take(MAX_ITEMS)
    }
}
