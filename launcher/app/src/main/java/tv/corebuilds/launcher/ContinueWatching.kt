package tv.corebuilds.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.media.tv.TvContract
import android.net.Uri
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import java.net.HttpURLConnection
import java.net.URL

/** One "Continue watching" entry from Android TV's Watch Next list. */
internal data class WatchItem(
    val id: Long,
    val title: String,
    val season: String?,
    val episode: String?,
    val episodeTitle: String?,
    val positionMs: Long,
    val durationMs: Long,
    val packageName: String?,
    val art: String?,
    val intentUri: String?,
    /** A word over the artwork, "LIVE" say: from a home feed. */
    val badge: String? = null,
    /** Happening now: the badge is drawn red. */
    val live: Boolean = false,
    /** When it starts (UTC ms), for a feed's upcoming games; 0 when not given. */
    val startMs: Long = 0L,
    /** When it ends (UTC ms), for a feed's games; 0 when not given. */
    val endMs: Long = 0L,
    /** When it was last watched (UTC ms), from Watch Next; 0 for a feed's entries. */
    val engagedMs: Long = 0L,
    /** Started, not just on a watchlist; a feed's entries count as started. */
    val started: Boolean = true,
    /** [art] is a channel's logo, not a picture: fitted whole on the card instead of filling it. */
    val logo: Boolean = false,
    /** [art] is a finished cover with the title on it: once it shows, a card draws no words over it. */
    val cover: Boolean = false,
    /** A home feed's game: its card names the teams a line each, with how it stands on top. */
    val game: GameInfo? = null,
    /** Drawn in place of [art] while that cannot be had: a game's two teams. */
    val standIn: String? = null,
    /** A wide picture of the show, when the app shares one besides [art]: Show art fills the screen with it. */
    val wide: String? = null,
    /** Year, kind, rating and story, when the app shares them. */
    val facts: ShowFacts? = null,
    /** A film or show in an app's row, which Show art can fill the screen with: not a game, a channel or a station. */
    val scene: Boolean = false,
    /** Its tall poster, when the app shares one. */
    val tall: String? = null,
) {
    /** [art] is the tall poster. */
    val isPoster: Boolean get() = tall != null && art == tall
    /** The same title on a tall card: the poster on the card, the wide picture kept for the screen. */
    fun asPoster(): WatchItem = if (tall == null) this else copy(art = tall, wide = wide ?: art?.takeUnless { cover || isPoster }, cover = true)
    /** The full-screen picture's addresses, best first. A wide cover has its title on it, which would stand beside the same title: never that. */
    val screenArt: List<String> get() = listOfNotNull(wide, art?.takeUnless { cover && !isPoster }).distinct()
    /** The card's own picture can fill the screen until the full-size one is in: it is the same picture, or as good. */
    val cardFillsScreen: Boolean get() = if (wide == null) !cover || isPoster else !cover && !isPoster

    val progress: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    /** 0 when unknown: a feed gives a percentage, kept as a [durationMs] of 100, which is no length of time. */
    val remainingMs: Long get() = if (durationMs < 1000) 0 else (durationMs - positionMs).coerceAtLeast(0)

    /** "S1 E6 · The Eye", or whatever part of it the app supplied. */
    fun shortLine(): String = listOfNotNull(
        listOfNotNull(season?.let { "S$it" }, episode?.let { "E$it" }).joinToString(" ").takeIf { it.isNotEmpty() },
        episodeTitle?.takeIf { it.isNotBlank() },
    ).joinToString(" · ")

    /** "Season 1 · Episode 6 — The Eye". */
    fun longLine(): String {
        val numbers = listOfNotNull(season?.let { "Season $it" }, episode?.let { "Episode $it" }).joinToString(" · ")
        return listOfNotNull(numbers.takeIf { it.isNotEmpty() }, episodeTitle?.takeIf { it.isNotBlank() }).joinToString(" — ")
    }

    fun intent(): Intent? = try {
        intentUri?.let { Intent.parseUri(it, Intent.URI_INTENT_SCHEME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    } catch (_: Exception) {
        null
    }
}

/**
 * Reads Watch Next (TvContract.WatchNextPrograms), the list Google TV's own
 * "Continue watching" row shows. Reading other apps' rows needs
 * READ_TV_LISTINGS, which the user grants once, exactly as for Monet.
 */
internal object WatchNext {
    const val PERMISSION = "android.permission.READ_TV_LISTINGS"
    private const val LIMIT = 12
    private const val PER_APP = 4
    /**
     * Artwork by URI, capped by size: channel rows rotate their thumbnails all
     * day, and a launcher runs for weeks, so an unbounded map only ever grows.
     */
    internal val artCache = object : android.util.LruCache<String, Bitmap>(ART_CACHE_BYTES) {
        // A hardware bitmap's bytes are in graphics memory, but they are still bytes.
        override fun sizeOf(key: String, value: Bitmap) = maxOf(value.allocationByteCount, value.width * value.height * 4)
    }
    private const val ART_CACHE_BYTES = 40 * 1024 * 1024

    /** Team badges as downloaded: a team plays in many games, and nothing else caches the download. */
    private val badgeBytes = object : android.util.LruCache<String, ByteArray>(512 * 1024) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }
    /** The most bytes read for one image, whether or not the server says how many it is sending. */
    private const val MAX_ART_BYTES = 6_000_000

    fun granted(context: Context): Boolean = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** Most recently watched first, with [more] from the home feeds among them. Disk/binder work: call off the main thread. */
    fun load(context: Context, more: List<Entry> = emptyList()): List<WatchItem> {
        // Without the permission there is no Watch Next to read, but a feed app's own shows still have their row.
        if (!granted(context)) return pick(more)
        val c = TvContract.WatchNextPrograms.CONTENT_URI
        val columns = arrayOf(
            TvContract.WatchNextPrograms._ID,
            TvContract.WatchNextPrograms.COLUMN_TITLE,
            TvContract.WatchNextPrograms.COLUMN_SEASON_DISPLAY_NUMBER,
            TvContract.WatchNextPrograms.COLUMN_EPISODE_DISPLAY_NUMBER,
            TvContract.WatchNextPrograms.COLUMN_EPISODE_TITLE,
            TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS,
            TvContract.WatchNextPrograms.COLUMN_DURATION_MILLIS,
            TvContract.WatchNextPrograms.COLUMN_PACKAGE_NAME,
            TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI,
            TvContract.WatchNextPrograms.COLUMN_THUMBNAIL_URI,
            TvContract.WatchNextPrograms.COLUMN_INTENT_URI,
            TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
            TvContract.WatchNextPrograms.COLUMN_BROWSABLE,
            // 13: read below as "started"; it was missing, so every row logged a CursorWindow error
            // and a CONTINUE entry with no saved position was taken for a watchlist one.
            TvContract.WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE,
        )
        // 14 to 20, for Show art's panel.
        val details = arrayOf(
            TvContract.WatchNextPrograms.COLUMN_RELEASE_DATE,
            TvContract.WatchNextPrograms.COLUMN_CANONICAL_GENRE,
            TvContract.WatchNextPrograms.COLUMN_REVIEW_RATING,
            TvContract.WatchNextPrograms.COLUMN_REVIEW_RATING_STYLE,
            TvContract.WatchNextPrograms.COLUMN_SHORT_DESCRIPTION,
            TvContract.WatchNextPrograms.COLUMN_LONG_DESCRIPTION,
            TvContract.WatchNextPrograms.COLUMN_POSTER_ART_ASPECT_RATIO,
        )
        val out = ArrayList<Entry>()
        try {
            // A TV whose list lacks one of the details still shows the row, without them.
            val cursor = try { context.contentResolver.query(c, columns + details, null, null, null) }
                catch (_: IllegalArgumentException) { null } ?: context.contentResolver.query(c, columns, null, null, null)
            cursor?.use { cur ->
                val more14 = cur.columnCount >= columns.size + details.size
                fun str(i: Int) = if (cur.isNull(i)) null else cur.getString(i)
                while (cur.moveToNext()) {
                    if (!cur.isNull(12) && cur.getInt(12) == 0) continue
                    val title = str(1)?.takeIf { it.isNotBlank() } ?: continue
                    val item = WatchItem(
                        id = cur.getLong(0),
                        title = title,
                        season = str(2),
                        episode = str(3),
                        episodeTitle = str(4),
                        positionMs = if (cur.isNull(5)) 0 else cur.getLong(5),
                        durationMs = if (cur.isNull(6)) 0 else cur.getLong(6),
                        packageName = str(7),
                        art = str(9) ?: str(8),
                        intentUri = str(10),
                        wide = if (more14 && str(9) != null && !cur.isNull(20) && cur.getInt(20) == TvContract.PreviewPrograms.ASPECT_RATIO_16_9) str(8)?.takeIf { it != str(9) } else null,
                        facts = if (more14) ShowFacts.of(str(14), str(15), str(16), if (cur.isNull(17)) null else cur.getInt(17), str(18) ?: str(19)) else null,
                    )
                    // Started: the app says so (type CONTINUE) or a position is saved. Watchlist
                    // and "next episode" entries are not, however recent the app marks them.
                    val started = (!cur.isNull(13) && cur.getInt(13) == TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE) || item.positionMs > 0
                    val engaged = if (cur.isNull(11)) 0L else cur.getLong(11)
                    out += Entry(engaged, item.copy(engagedMs = engaged, started = started), started)
                }
            }
        } catch (_: Exception) {
            return pick(more)
        }
        return pick(out + more)
    }

    internal data class Entry(val engagedMs: Long, val item: WatchItem, val started: Boolean)

    /**
     * What the row shows: shows you have started before ones you have not,
     * newest first, one entry per show, and at most [perApp] from one app
     * while other apps have something to show. One app that publishes its
     * whole watchlist (Strmr did: 12 of 12) no longer hides the rest.
     */
    internal fun pick(entries: List<Entry>, limit: Int = LIMIT, perApp: Int = PER_APP): List<WatchItem> {
        val ranked = entries.sortedWith(compareByDescending<Entry> { it.started }.thenByDescending { it.engagedMs })
            .distinctBy { it.item.title.trim().lowercase(java.util.Locale.ROOT) }.map { it.item }
        val counts = HashMap<String?, Int>()
        val first = ranked.filter { (counts.merge(it.packageName, 1, Int::plus) ?: 0) <= perApp }.take(limit)
        if (first.size >= limit) return first
        val chosen = first.toHashSet()
        val extra = ranked.filterNot { it in chosen }.take(limit - first.size).toHashSet()
        return ranked.filter { it in chosen || it in extra }
    }

    fun cachedArt(item: WatchItem): Bitmap? = item.art?.let { artCache.get(it) }

    /**
     * True when [item]'s art is worth asking [art] for: not drawn yet, or a matchup card drawn with a
     * badge missing (its host down, say) a while ago, which is tried again rather than kept half-drawn.
     */
    fun needsArt(item: WatchItem): Boolean {
        val uri = item.art ?: return false
        return artCache.get(uri) == null || retryDue(uri)
    }

    /** Matchup cards drawn with a badge missing, and when (elapsed time): [needsArt] asks again after [PARTIAL_RETRY_MS]. */
    private val partial = android.util.LruCache<String, Long>(256)
    private const val PARTIAL_RETRY_MS = 2 * 60_000L

    private fun retryDue(uri: String): Boolean =
        partial.get(uri)?.let { android.os.SystemClock.elapsedRealtime() - it >= PARTIAL_RETRY_MS } == true

    /**
     * Android is short of memory: hand back the posters. Hidden, half of them go; running low,
     * or Core in the background, all of them. [shown] are the posters cards still hold: dropping
     * those frees nothing, and they go straight back in, so nothing on screen is fetched again.
     */
    @Suppress("DEPRECATION")
    fun trim(level: Int, shown: Map<String, Bitmap>): Boolean {
        when {
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> { artCache.evictAll(); badgeBytes.evictAll(); bigCache.evictAll() }
            level == android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> { artCache.trimToSize(artCache.maxSize() / 2); bigCache.evictAll() }
            else -> return false
        }
        shown.forEach { (uri, bitmap) -> artCache.put(uri, bitmap) }
        return true
    }

    /** The item's artwork at most [maxWidth] wide, from a content URI or an https URL. */
    fun art(context: Context, item: WatchItem, maxWidth: Int = if (item.cover && item.isPoster) Performance.posterWidth / 2 else Performance.posterWidth): Bitmap? {
        val uri = item.art ?: return null
        artCache.get(uri)?.let { if (!retryDue(uri)) return it }
        val art = fetchArt(context, uri, maxWidth)
        if (art != null || item.standIn == null) return art
        // The game's poster cannot be had: its teams instead, and the poster is tried again later.
        partial.put(uri, android.os.SystemClock.elapsedRealtime())
        return artCache.get(uri) ?: fetchArt(context, item.standIn, maxWidth)?.also { artCache.put(uri, it) }
    }

    /** The last few pictures Show art filled the screen with: a full-size one is about 8 MB, so very few. */
    internal val bigCache = object : android.util.LruCache<String, Bitmap>(BIG_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap) = maxOf(value.allocationByteCount, value.width * value.height * 4)
    }
    private const val BIG_CACHE_BYTES = 18 * 1024 * 1024

    fun cachedBig(item: WatchItem): Bitmap? = item.screenArt.firstOrNull()?.let { bigCache.get(it) }

    /** The item's picture for the whole screen, [Performance.showArtWidth] wide at most. Slow: call off the main thread. */
    fun big(context: Context, item: WatchItem): Bitmap? {
        val uris = item.screenArt.filterNot { Matchup.isMatchup(it) }
        for (uri in uris) {
            bigCache.get(uri)?.let { return it }
            val picture = decode(context, uri, Performance.showArtWidth, maxHeight = Performance.showArtWidth * 9 / 16) ?: continue
            val gpu = GpuBitmaps.of(picture) ?: picture
            bigCache.put(uri, gpu)
            // Kept under the address it was asked for too: a wide picture that is gone is not asked for again.
            uris.first().takeIf { it != uri }?.let { bigCache.put(it, gpu) }
            return gpu
        }
        return null
    }

    private fun fetchArt(context: Context, uri: String, maxWidth: Int): Bitmap? {
        if (Matchup.isMatchup(uri)) {
            val drawn = Matchup.draw(uri, maxWidth) { url, height -> badge(url, height) }
            // Neither badge this time: keep what was drawn before, if anything, and try again later.
            if (drawn == null) return artCache.get(uri)?.also { partial.put(uri, android.os.SystemClock.elapsedRealtime()) }
            if (drawn.complete) partial.remove(uri) else partial.put(uri, android.os.SystemClock.elapsedRealtime())
            val gpu = GpuBitmaps.of(drawn.bitmap) ?: drawn.bitmap
            AppChannels.backdrop(gpu, pixels = drawn.field ?: drawn.bitmap)
            WidgetPictures.note(gpu, drawn.bitmap)
            artCache.put(uri, gpu)
            return gpu
        }
        val bitmap = decode(context, uri, maxWidth) ?: return null
        // The backdrop needs this poster's pixels: take them now, then move the poster to graphics memory.
        val gpu = GpuBitmaps.of(bitmap) ?: bitmap
        AppChannels.backdrop(gpu, pixels = bitmap)
        WidgetPictures.note(gpu, bitmap)
        partial.remove(uri)
        artCache.put(uri, gpu)
        return gpu
    }

    /** The picture at [uri], read or downloaded, and brought down to about [maxWide] wide; one taller than it is wide, to [maxHeight] high. */
    private fun decode(context: Context, uri: String, maxWide: Int, maxHeight: Int = Int.MAX_VALUE): Bitmap? {
        // Posters stay on https (cleartext is allowed only for Live TV's providers): an http link
        // is tried over https, which most image hosts serve.
        val fetch = if (uri.startsWith("http://")) "https://" + uri.removePrefix("http://") else uri
        val bytes = try {
            when {
                uri.startsWith("content://") || uri.startsWith("android.resource://") ->
                    context.contentResolver.openInputStream(Uri.parse(uri))?.use { readCapped(it) }
                // The sharper copy the image host keeps, when there is one; the app's own link if not.
                fetch.startsWith("https://") -> sharper(fetch)?.let { download(it) } ?: download(fetch)
                else -> null
            }
        } catch (e: Exception) {
            android.util.Log.i("CoreWatch", "art failed for ${uri.substringBefore('?').take(120)}: ${e.javaClass.simpleName}")
            null
        } ?: run {
            android.util.Log.i("CoreWatch", "no art bytes for ${uri.substringBefore('?').take(120)}")
            return null
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val maxWidth = if (bounds.outHeight <= bounds.outWidth) maxWide
            else minOf(maxWide.toLong(), maxHeight.toLong() * bounds.outWidth / bounds.outHeight).toInt().coerceAtLeast(1)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidth) sample *= 2
        val decoded = try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (_: OutOfMemoryError) { null } ?: return null
        // Sampling halves, so it can leave twice the width asked for: bring it down the rest of the way.
        return if (decoded.width > maxWidth * 5 / 4) {
            Bitmap.createScaledBitmap(decoded, maxWidth, maxOf(1, decoded.height * maxWidth / decoded.width), true)
                .also { if (it !== decoded) decoded.recycle() }
        } else decoded
    }

    /** A team badge for [Matchup], about [height] tall: https only, as posters are. */
    private fun badge(url: String, height: Int): Bitmap? = try {
        badgeData(url)?.let { bytes ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outHeight / (sample * 2) >= height) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    private val badgeLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()

    /** A badge's bytes: from [badgeBytes], else downloaded once, however many cards ask for it at the same moment. */
    private fun badgeData(url: String): ByteArray? {
        badgeBytes.get(url)?.let { return it }
        val fresh = Any()
        val lock = badgeLocks.putIfAbsent(url, fresh) ?: fresh
        return try {
            synchronized(lock) { badgeBytes.get(url) ?: download(url)?.also { badgeBytes.put(url, it) } }
        } finally {
            badgeLocks.remove(url, lock)
        }
    }

    private fun download(url: String): ByteArray? {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 6000
        conn.readTimeout = 10000
        return try {
            if (conn.responseCode == 200 && conn.contentLengthLong < MAX_ART_BYTES) conn.inputStream.use { readCapped(it) } else null
        } catch (_: java.io.IOException) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private val TMDB = Regex("""^(https://image\.tmdb\.org/t/p/)w(\d+)(/.+)$""")
    private val METAHUB = Regex("""^(https://images\.metahub\.space/[a-z]+/)(small|medium)(/.+)$""")
    private val YOUTUBE = Regex("""^(https://i\.ytimg\.com/vi(?:_webp)?/[^/]+/)(default|mqdefault|hqdefault|sddefault)(\.\w+)$""")

    /**
     * A larger copy of [url] on the hosts streaming apps share: TMDB (w1280),
     * Stremio's metahub (big) and YouTube (maxres). Apps often publish the
     * small size to Continue watching; these hosts keep every size at the same
     * path. Null when [url] is already large or on another host. A size the
     * host lacks fails, and the app's own link is used.
     */
    internal fun sharper(url: String): String? {
        TMDB.find(url)?.let { m -> return if (m.groupValues[2].toInt() < 1280) "${m.groupValues[1]}w1280${m.groupValues[3]}" else null }
        METAHUB.find(url)?.let { m -> return "${m.groupValues[1]}big${m.groupValues[3]}" }
        YOUTUBE.find(url)?.let { m -> return "${m.groupValues[1]}maxresdefault${m.groupValues[3]}" }
        return null
    }

    /** Reads [input] whole, or nothing if it runs past [MAX_ART_BYTES] (a server that sent no length, or lied). */
    private fun readCapped(input: java.io.InputStream): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > MAX_ART_BYTES) return null
            out.write(buffer, 0, n)
        }
    }
}

/**
 * A Continue Watching card. Pill (Monet's): rounded artwork with a progress
 * bar on the left, the show and episode on the right, glass at rest and light
 * on focus. Card: the artwork fills a wide card, the text over a dark fade at
 * the bottom. [info] says which lines show; with no artwork from the app, the
 * app's own banner or icon stands in rather than an empty plate.
 */
@SuppressLint("ViewConstructor")
internal class WatchCard(
    context: Context,
    val item: WatchItem,
    private val info: WatchInfo = WatchInfo(),
    private val fallback: Bitmap? = null,
    appLabel: String? = null,
    /** CONTINUE, or CHANNELS for a programme in an app's channel row. */
    kind: RowKind = RowKind.CONTINUE,
) : FocusCard(context, kind) {
    private val pill = info.layout == WatchLayout.PILL
    override val showsRing: Boolean get() = !pill
    private var litTone: Int? = null
    override val ringTone: Int? get() = litTone
    /** A pill in a hex-cut look is cut like every other card there, its artwork too: no capsule inside the cut. */
    private val cutPill = pill && Look.current.cut
    private val thumb = RoundArt(context, if (info.progress && pill) item.progress else 0f, round = pill && !cutPill, cut = cutPill)
    /** A card's progress bar, over the fade its text sits on: under it, the bar could hardly be seen. */
    private val over = if (!pill && info.progress && item.progress > 0f) RoundArt(context, item.progress, round = false, barOnly = true) else null
    private val full = info.layout == WatchLayout.FULL
    private val game = item.game?.takeIf { !pill && !full }
    private val title: TextView = context.text(game?.home ?: item.title, if (game != null) 13f else if (full) 24f else if (pill) 16f else 15f, context.getColor(R.color.cb_text), weight = 600)
    private val lineText = listOfNotNull(
        item.shortLine().takeIf { info.episode && it.isNotEmpty() },
        appLabel?.takeIf { info.appName },
    ).joinToString(" \u00B7 ")
    private val line: TextView = context.text(lineText, 12f, context.getColor(R.color.cb_text2))
    /** A game's status chip, kept to the minute by [refreshGame]. */
    private var status: TextView? = null
    /** The words on a card, over the art; null on a pill, whose words are beside it. */
    private var words: android.view.View? = null

    init {
        tag = "watch:${item.id}"
        if (pill) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(context.dp(7), context.dp(7), context.dp(22), context.dp(7))
            }
            row.addView(thumb, LinearLayout.LayoutParams(context.dp(108), LinearLayout.LayoutParams.MATCH_PARENT).apply { marginEnd = context.dp(14) })
            val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            column.addView(title)
            if (lineText.isNotEmpty()) column.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(4) })
            row.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        } else {
            addView(thumb, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            val column = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.BOTTOM
                val pad = context.dp(if (full) 20 else 12)
                setPadding(pad, context.dp(if (full || item.logo) 10 else 22), pad, context.dp(if (info.progress && item.progress > 0f) 16 else if (full) 16 else 10))
                background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                    if (full) intArrayOf(0xF2050608.toInt(), 0x99050608.toInt(), 0x00050608) else if (item.logo) intArrayOf(0xE6050608.toInt(), 0x00050608)
                    // Dark behind the first line as well as the last: the fade itself happens above the words.
                    else intArrayOf(0xF2050608.toInt(), 0xD9050608.toInt(), 0x99050608.toInt(), 0x00050608))
            }
            title.setTextColor(0xFFF4F7FA.toInt())
            if (full) {
                // Full art: the app as a small accent label, the show's name in the display face over the art.
                appLabel?.let { column.addView(context.eyebrow(it, Accent.primary, sizeSp = 10f), LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(4) }) }
                title.typeface = Voice.display
                title.letterSpacing = -0.02f
                line.textSize = 13f
            }
            column.addView(title)
            if (game != null) column.addView(context.text(game.away, 13f, 0xFFF4F7FA.toInt(), weight = 600))
            else if (lineText.isNotEmpty()) column.addView(line.apply { setTextColor(0xFFC9D1DA.toInt()) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(2) })
            addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
            words = column
            over?.let { addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) }
        }
        (if (game != null) GameCards.status(context, item, System.currentTimeMillis()) else item.badge)?.let { word ->
            val badge = context.text(word, if (game != null) 10f else 11f, 0xFFFFFFFF.toInt(), weight = 700).apply {
                letterSpacing = if (game != null) 0.03f else 0.08f
                setPadding(context.dp(7), context.dp(2), context.dp(7), context.dp(2))
                background = GradientDrawable().apply {
                    cornerRadius = context.dp(4).toFloat()
                    setColor(chipColour())
                }
            }
            if (game != null) status = badge
            val inset = if (pill) context.dp(12) else context.dp(8)
            addView(badge, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                leftMargin = inset; topMargin = inset
            })
        }
        thumb.bitmap = WatchNext.cachedArt(item) ?: fallback
        thumb.isFallback = WatchNext.cachedArt(item) == null && fallback != null
        thumb.logo = item.logo
        if (item.cover && showArt != null) words?.visibility = GONE
        // Two lines of text and a bar leave a logo less room above them than a name alone.
        if (item.logo && lineText.isNotEmpty()) thumb.room = 0.5f
        paint(false)
        contentDescription = listOfNotNull(status?.text ?: item.badge, item.title, lineText).filter { it.isNotEmpty() }.joinToString(". ")
    }

    private fun chipColour() = if (item.live || game != null && GameCards.live(item, System.currentTimeMillis())) 0xFFE5322D.toInt() else 0xCC0A0D10.toInt()

    /** A game's chip as of [now]: it counts down to the start, then turns LIVE, without the row being read again. */
    fun refreshGame(now: Long) {
        val chip = status ?: return
        val word = GameCards.status(context, item, now)
        if (chip.text.toString() == word) return
        chip.text = word
        (chip.background as? GradientDrawable)?.setColor(chipColour())
        contentDescription = listOf(word, item.title, lineText).filter { it.isNotEmpty() }.joinToString(". ")
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (pill && !cutPill) radius = h / 2f
        paint(isFocused)
    }

    /**
     * The show's own artwork as this card shows it, or null while it has none.
     * Read this, not the art cache: the cache gives old posters up as new ones
     * arrive, while a card on screen keeps its own.
     */
    val showArt: Bitmap? get() = thumb.bitmap.takeIf { !thumb.isFallback }

    fun setArt(bitmap: Bitmap) {
        thumb.isFallback = false
        thumb.bitmap = bitmap
        if (item.cover) words?.visibility = GONE
        // The artwork that sets the colour has arrived.
        if (info.colour == WatchColour.SHOW) paint(isFocused)
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        paint(gainFocus)
    }

    /** The accent this card was last painted with: a theme change (or App accent following focus) repaints it. */
    private var paintedFor = -1

    override fun dispatchDraw(canvas: Canvas) {
        if (paintedFor != Accent.generation) paint(isFocused)
        super.dispatchDraw(canvas)
    }

    /** The colour this card takes: the show's own, leaning a third of the way to the theme; or the theme's. */
    /** The colour the hero takes for this show: the card's own, or the accent when the card is Neutral. */
    fun heroTone(): Int = tone() ?: Accent.primary

    private fun tone(): Int? = when (info.colour) {
        WatchColour.NEUTRAL -> null
        WatchColour.THEME -> Accent.primary
        // Under full-screen art the colour has to be the picture's own, which dark scenes averaged away.
        WatchColour.SHOW -> showArt?.takeIf { info.showArt }?.let { ShowTone.strongest(it) } ?: showArt?.let { CardArtFactory.mix(ShowTone.of(it), Accent.primary, 0.3f) } ?: Accent.primary
    }

    private fun paint(focused: Boolean) {
        paintedFor = Accent.generation
        val tone = tone()
        litTone = if (info.showArt && !pill && showArt != null && tone != null) ShowTone.lift(tone) else null
        thumb.bar = tone?.let { ShowTone.lift(it) } ?: Accent.primary
        over?.bar = thumb.bar
        if (!pill) {
            background = roundedBackground(tone?.let { CardArtFactory.mix(context.getColor(R.color.cb_night), it, 0.18f) } ?: context.getColor(R.color.cb_night))
            return
        }
        background = GradientDrawable().apply {
            // A cut pill is shaped by the card's clip; a rounded stroke would show as a second outline.
            cornerRadius = if (cutPill) 0f else radius
            when {
                tone == null -> setColor(if (focused) 0xFFEEF3F7.toInt() else Palette.glass(0xB3))
                focused -> {
                    // Lit, like every focused thing in Core: the tone brightened, sweeping to its neighbour hue.
                    orientation = GradientDrawable.Orientation.LEFT_RIGHT
                    colors = intArrayOf(ShowTone.lift(tone), ShowTone.lift(ShowTone.neighbour(tone)))
                }
                else -> {
                    setColor(CardArtFactory.mix(Palette.glass(0xB3), tone, 0.22f) and 0x00FFFFFF or 0xB3000000.toInt())
                    if (!cutPill) setStroke(context.dp(1), CardArtFactory.mix(tone, 0xFF000000.toInt(), 0.35f) and 0x00FFFFFF or 0x88000000.toInt())
                }
            }
        }
        title.setTextColor(if (focused) 0xFF0A0D10.toInt() else Palette.onSurface(context))
        line.setTextColor(if (focused) (if (tone == null) 0xFF4A5563.toInt() else 0xCC0A0D10.toInt()) else Palette.onSurface2(context))
    }

    /**
     * The artwork, centre-cropped, with the progress track drawn over its
     * lower edge: a capsule for pills, the whole card for cards. A stand-in
     * app banner is fitted whole on a dark plate instead of cropped. Drawn by
     * hand rather than clipped by an outline so the corners are exact on
     * every renderer.
     */
    private class RoundArt(context: Context, private val progress: Float, private val round: Boolean, private val cut: Boolean = false,
        private val barOnly: Boolean = false) : android.view.View(context) {
        private val cutShape = android.graphics.Path()
        var bitmap: Bitmap? = null
            set(value) { field = value; invalidate() }
        var isFallback = false
        /** The bitmap is a channel's logo: fitted whole, as a stand-in is. */
        var logo = false
        /** How much of a card's height, from the top, a fitted picture may take. */
        var room = 0.64f
        /** The progress bar's fill. */
        var bar = Accent.primary
            set(value) { if (field != value) { field = value; invalidate() } }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val rect = RectF()
        private val matrix = android.graphics.Matrix()
        /** One shader per poster, reused every frame; only its matrix changes with the size. */
        private var shader: android.graphics.BitmapShader? = null
        private var shaderOf: Bitmap? = null

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val r = if (round) h / 2f else 0f
            if (barOnly) { drawBar(canvas, w, h, r); return }
            rect.set(0f, 0f, w, h)
            val art = bitmap
            paint.shader = null
            paint.color = context.getColor(R.color.cb_panel)
            // A hex-cut look: the artwork takes the mark's cut, smaller than the card's so the two nest.
            if (cut) {
                cutPath(cutShape, 0f, 0f, w, h, minOf(h * 0.14f, w * 0.1f))
                canvas.save()
                canvas.clipPath(cutShape)
            }
            canvas.drawRoundRect(rect, r, r, paint)
            if (art != null) {
                // Real artwork fills; an app banner or icon standing in is fitted whole, a little inset.
                // On a card the title sits over the lower third, so a stand-in fits in the space above it.
                val fitted = isFallback || logo
                val roomH = if (fitted && !round) h * room else h
                val scale = if (fitted) minOf(w * 0.78f / art.width, roomH * 0.8f / art.height) else maxOf(w / art.width, h / art.height)
                matrix.setScale(scale, scale)
                matrix.postTranslate((w - art.width * scale) / 2f, (roomH - art.height * scale) / 2f)
                if (fitted) {
                    canvas.save()
                    canvas.concat(matrix)
                    canvas.drawBitmap(art, 0f, 0f, paint)
                    canvas.restore()
                } else {
                    if (shaderOf !== art) {
                        shader = android.graphics.BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                        shaderOf = art
                    }
                    paint.shader = shader?.apply { setLocalMatrix(matrix) }
                    canvas.drawRoundRect(rect, r, r, paint)
                }
            }
            paint.shader = null
            if (cut) canvas.restore()
            drawBar(canvas, w, h, r)
        }

        private fun drawBar(canvas: Canvas, w: Float, h: Float, r: Float) {
            if (progress <= 0f) return
            // Track: inset from the round ends (pills) or the card's edges, just above the bottom.
            val inset = if (round) r * 0.75f else w * 0.05f
            val barH = if (round) h * 0.05f else context.resources.displayMetrics.density * 3f
            val bottom = if (round) h - h * 0.12f else h - barH * 2.2f
            rect.set(inset, bottom - barH, w - inset, bottom)
            paint.color = 0x66FFFFFF
            canvas.drawRoundRect(rect, barH / 2, barH / 2, paint)
            rect.right = inset + (w - inset * 2) * progress
            paint.color = bar
            canvas.drawRoundRect(rect, barH / 2, barH / 2, paint)
        }
    }
}

/** A show's colour from its poster, for its Continue Watching card. */
internal object ShowTone {
    private val cache = java.util.WeakHashMap<Bitmap, Int>()
    private val strong = java.util.WeakHashMap<Bitmap, Int>()

    /**
     * The colour that stands out in the picture, however dark the rest of it is: green for an
     * aurora, orange for a volcano at night. The hues are counted in twelve groups, vivid and
     * bright pixels for more, and the group that wins is averaged. Null for a picture with
     * next to no colour.
     */
    fun strongest(art: Bitmap): Int? {
        synchronized(strong) { strong[art] }?.let { return it.takeIf { c -> c != 0 } }
        val small = AppChannels.backdrop(art).backdrop ?: return null
        val sums = Array(12) { DoubleArray(4) }
        val hsv = FloatArray(3)
        for (y in 0 until small.height) for (x in 0 until small.width) {
            val p = small.getPixel(x, y)
            android.graphics.Color.colorToHSV(p, hsv)
            val w = (hsv[1] * hsv[1] * hsv[2] * hsv[2]).toDouble()
            val group = sums[((hsv[0] + 15f) / 30f).toInt() % 12]
            group[0] += android.graphics.Color.red(p) * w
            group[1] += android.graphics.Color.green(p) * w
            group[2] += android.graphics.Color.blue(p) * w
            group[3] += w
        }
        val best = sums.maxByOrNull { it[3] }!!
        val colour = if (best[3] < small.width * small.height * 0.002) 0 else {
            // As bright as a colour on a card should be; its hue is what was found.
            android.graphics.Color.colorToHSV(android.graphics.Color.rgb((best[0] / best[3]).toInt(), (best[1] / best[3]).toInt(), (best[2] / best[3]).toInt()), hsv)
            hsv[1] = hsv[1].coerceIn(0.35f, 0.75f)
            hsv[2] = hsv[2].coerceAtLeast(0.8f)
            android.graphics.Color.HSVToColor(hsv)
        }
        synchronized(strong) { strong[art] = colour }
        return colour.takeIf { it != 0 }
    }

    /**
     * The poster's vivid colour: its pixels averaged, each weighted by how
     * saturated it is and how far from black or white, so a red title on a dark
     * poster counts for more than the dark. A grey poster gives its plain average.
     */
    fun of(art: Bitmap): Int = synchronized(cache) { cache[art] } ?: run {
        // The backdrop's small softened copy is readable even when the poster is a hardware bitmap.
        val small = AppChannels.backdrop(art).backdrop ?: return CardArtFactory.NIGHT
        val hsv = FloatArray(3)
        var r = 0.0; var g = 0.0; var b = 0.0; var weight = 0.0
        var ar = 0L; var ag = 0L; var ab = 0L; var n = 0
        for (y in 0 until small.height) for (x in 0 until small.width) {
            val p = small.getPixel(x, y)
            ar += android.graphics.Color.red(p); ag += android.graphics.Color.green(p); ab += android.graphics.Color.blue(p); n++
            android.graphics.Color.colorToHSV(p, hsv)
            val w = hsv[1] * hsv[1] * (1f - kotlin.math.abs(hsv[2] - 0.6f) / 0.6f).coerceAtLeast(0f)
            r += android.graphics.Color.red(p) * w; g += android.graphics.Color.green(p) * w; b += android.graphics.Color.blue(p) * w; weight += w
        }
        val colour = if (weight > n * 0.02) android.graphics.Color.rgb((r / weight).toInt(), (g / weight).toInt(), (b / weight).toInt())
            else if (n > 0) android.graphics.Color.rgb((ar / n).toInt(), (ag / n).toInt(), (ab / n).toInt()) else CardArtFactory.NIGHT
        synchronized(cache) { cache[art] = colour }
        colour
    }

    /** [colour] brightened to a lit surface that dark text reads on, its hue kept. */
    fun lift(colour: Int): Int {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(colour, hsv)
        hsv[1] = hsv[1].coerceIn(0f, 0.5f)
        hsv[2] = hsv[2].coerceIn(0.9f, 1f)
        return android.graphics.Color.HSVToColor(hsv)
    }

    /** The hue next door, for the far end of a sweep. */
    fun neighbour(colour: Int): Int {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(colour, hsv)
        hsv[0] = (hsv[0] + 24f) % 360f
        return android.graphics.Color.HSVToColor(hsv)
    }
}

/**
 * The Continue Watching hero: when a show in the row has focus, its artwork
 * grows into a billboard over the rows above, with a Core Builds hex shimmer
 * sweeping across it as it arrives. It draws the poster already decoded for
 * the card (no second copy), so it costs a view and a path, not memory.
 */
@SuppressLint("ViewConstructor")
private const val TITLE_SP = 40f
private const val MIN_TITLE_SP = 26f
private const val STORY_LINES = 3

internal class WatchHero(context: Context) : android.widget.FrameLayout(context) {
    private val layer = Layer(context)
    private val kicker: TextView = context.eyebrow(context.getString(R.string.row_continue), Accent.primary, sizeSp = 11f)
    private val title: TextView = context.text("", TITLE_SP, 0xFFF4F7FA.toInt(), weight = 700, maxLines = 2).apply {
        typeface = Voice.display
        letterSpacing = -0.03f
    }
    private val meta: TextView = context.text("", 15f, 0xFFC9D1DA.toInt(), maxLines = 2)
    private val bar = Bar(context)
    /** Show art only: year, kind, length and rating on one line, then the story. */
    private val facts: TextView = context.text("", 15f, 0xFFE3E9EF.toInt(), weight = 500, maxLines = 1).apply { ellipsize = android.text.TextUtils.TruncateAt.END }
    private val story: TextView = context.text("", 15f, 0xFFC9D1DA.toInt(), maxLines = STORY_LINES).apply {
        ellipsize = android.text.TextUtils.TruncateAt.END
        setLineSpacing(0f, 1.15f)
    }
    /** Over full-screen art: no frame and no picture of its own, just the words on the screen's left. */
    private var bare = false
    private val own = OwnFade(this)
    /** The hexagon lines over the picture, and the light that crosses them as it arrives. */
    var honeycomb = true
        set(on) { if (field != on) { field = on; layer.invalidate() } }
    /** The show on the hero now, so a repeat of the same one does not replay the arrival. */
    var showing: Long? = null
        private set

    private val column: LinearLayout

    init {
        visibility = GONE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(layer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(40), context.dp(20), 0, context.dp(20))
        }
        column.addView(kicker)
        column.addView(title, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(10) })
        for (extra in listOf(facts, story)) {
            extra.visibility = GONE
            column.addView(extra, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(10) })
        }
        column.addView(meta, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(8) })
        column.addView(bar, LinearLayout.LayoutParams(context.dp(260), context.dp(4)).apply { topMargin = context.dp(16) })
        addView(column, LayoutParams(0, LayoutParams.MATCH_PARENT).also { columnParams = it })
    }

    private lateinit var columnParams: LayoutParams

    /**
     * The words, centred, but never taller than the hero: a long title wrapping
     * to two lines used to push the app name off the top. Too tall, and the
     * details drop to one line, then the title steps down from 40 to 26 sp.
     * Run after the text or the size changes, not while measuring.
     */
    private fun fit() {
        val room = column.height
        val w = column.width
        if (room <= 0 || w <= 0) return
        var sp = TITLE_SP
        var lines = 2
        fun tall(): Boolean {
            title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp)
            meta.maxLines = lines
            column.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            return column.measuredHeight > room
        }
        fun offer(view: TextView, on: Boolean) { view.visibility = if (on && bare && view.text.isNotEmpty()) VISIBLE else GONE }
        offer(facts, true)
        offer(story, true)
        story.maxLines = STORY_LINES
        // Over full-screen art the story gives way first, then the facts: the title and where you were always stay.
        while (bare && story.visibility == VISIBLE && tall()) if (story.maxLines > 1) story.maxLines -= 1 else offer(story, false)
        if (bare && facts.visibility == VISIBLE && tall()) offer(facts, false)
        if (tall()) {
            lines = 1
            while (tall() && sp > MIN_TITLE_SP) sp -= 2f
        }
        // The trial measures used an open height: lay out again at the real one.
        column.requestLayout()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // The words take the left half; the artwork shows through on the right.
        columnParams.width = (w * 0.5f).toInt()
        post { requestLayout(); post { fit() } }
    }

    /** Shows [item] (or refreshes it, when its artwork arrives). */
    fun show(item: WatchItem, art: Bitmap?, line: String, tone: Int, label: String, bare: Boolean = false) {
        this.bare = bare
        layer.visibility = if (bare) GONE else VISIBLE
        (if (bare) 0 else context.dp(40)).let { if (column.paddingLeft != it) column.setPadding(it, column.paddingTop, 0, column.paddingBottom) }
        facts.text = if (bare) context.factsLine(item) else ""
        story.text = if (bare) item.facts?.story.orEmpty() else ""
        val arriving = visibility != VISIBLE || showing != item.id
        showing = item.id
        title.text = item.title
        meta.text = line
        kicker.text = label.uppercase(java.util.Locale.getDefault())
        kicker.setTextColor(ShowTone.lift(tone))
        bar.set(item.progress, ShowTone.lift(tone))
        layer.set(art, tone)
        post { fit() }
        if (!arriving) return
        visibility = VISIBLE
        own.stop()
        if (Motion.off) {
            alpha = 1f; translationY = 0f
        } else {
            // Up from the row it came from, the hexes sweeping across as it lands.
            alpha = 0f
            translationY = context.dp(36).toFloat()
            own.to(1f, 0f, Motion.ms(320))
        }
        if (!Motion.off && !Performance.light && !bare && honeycomb) layer.shimmer()
    }

    fun hide() {
        if (visibility != VISIBLE) return
        showing = null
        own.stop()
        if (Motion.off) { visibility = GONE; return }
        own.to(0f, context.dp(24).toFloat(), Motion.ms(200)) { visibility = GONE }
    }

    private class Bar(context: Context) : android.view.View(context) {
        private var progress = 0f
        private var colour = Accent.primary
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        fun set(progress: Float, colour: Int) { this.progress = progress; this.colour = colour; visibility = if (progress > 0f) VISIBLE else GONE; invalidate() }
        override fun onDraw(canvas: Canvas) {
            val r = height / 2f
            rect.set(0f, 0f, width.toFloat(), height.toFloat())
            paint.color = 0x40FFFFFF
            canvas.drawRoundRect(rect, r, r, paint)
            rect.right = width * progress
            paint.color = colour
            canvas.drawRoundRect(rect, r, r, paint)
        }
    }

    /** The artwork, the fades that keep the words readable, the hex lattice and the frame. */
    private inner class Layer(context: Context) : android.view.View(context) {
        private var art: Bitmap? = null
        private var tone = Accent.primary
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val hexPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val clip = android.graphics.Path()
        private val hexes = android.graphics.Path()
        private val rect = RectF()
        private val matrix = android.graphics.Matrix()
        private var sweep = -1f
        private var animator: android.animation.ValueAnimator? = null

        fun set(art: Bitmap?, tone: Int) {
            this.art = art
            this.tone = tone
            invalidate()
        }

        fun shimmer() {
            animator?.cancel()
            animator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1100
                interpolator = Motion.EASE
                addUpdateListener { sweep = it.animatedValue as Float; invalidate() }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) { sweep = -1f; invalidate() }
                })
                start()
            }
        }

        override fun onDetachedFromWindow() {
            animator?.cancel()
            super.onDetachedFromWindow()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            heroShape(clip, 0f, w.toFloat(), h.toFloat())
            // A pointy-top hex lattice over the artwork's half: built once per size, drawn as one path.
            hexes.reset()
            val r = resources.displayMetrics.density * 26f
            val dx = r * 1.732f
            val dy = r * 1.5f
            var row = 0
            var y = -r
            while (y < h + r) {
                var x = w * 0.38f + if (row % 2 == 1) dx / 2 else 0f
                while (x < w + dx) {
                    for (k in 0..5) {
                        val a = Math.toRadians((60.0 * k) - 90.0)
                        val px = x + r * 0.92f * Math.cos(a).toFloat()
                        val py = y + r * 0.92f * Math.sin(a).toFloat()
                        if (k == 0) hexes.moveTo(px, py) else hexes.lineTo(px, py)
                    }
                    hexes.close()
                    x += dx
                }
                y += dy
                row++
            }
        }

        /** Shaders built once per poster, size and colour: onDraw runs every frame of the sweep. */
        private var artShader: android.graphics.BitmapShader? = null
        private var artShaderOf: Bitmap? = null
        private var side: Shader? = null
        private var foot: Shader? = null
        private var fadeW = -1f
        private var fadeH = -1f
        private var fadeBase = 0
        private var band: Shader? = null
        private var bandW = -1f
        private var bandH = -1f
        private var bandGlow = 0
        private val bandMatrix = android.graphics.Matrix()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            canvas.save()
            canvas.clipPath(clip)
            canvas.drawColor(CardArtFactory.mix(CardArtFactory.VOID, tone, 0.16f))
            art?.let { bitmap ->
                // Centre-cropped into the right two thirds, so a face or title in the poster stays clear of the words.
                val aw = w * 0.7f
                val scale = maxOf(aw / bitmap.width, h / bitmap.height)
                matrix.setScale(scale, scale)
                matrix.postTranslate(w - aw + (aw - bitmap.width * scale) / 2f, (h - bitmap.height * scale) / 2f)
                if (artShaderOf !== bitmap) {
                    artShader = android.graphics.BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                    artShaderOf = bitmap
                }
                paint.shader = artShader?.apply { setLocalMatrix(matrix) }
                canvas.drawRect(w - aw, 0f, w, h, paint)
                paint.shader = null
            }
            val base = CardArtFactory.mix(CardArtFactory.VOID, tone, 0.12f)
            // The words' side: solid, then the artwork fading in.
            if (side == null || fadeW != w || fadeH != h || fadeBase != base) {
                side = android.graphics.LinearGradient(0f, 0f, w, 0f,
                    intArrayOf(base, base, base and 0x00FFFFFF or 0xB3000000.toInt(), 0x00000000), floatArrayOf(0f, 0.3f, 0.52f, 0.85f), Shader.TileMode.CLAMP)
                foot = android.graphics.LinearGradient(0f, h * 0.55f, 0f, h, 0x00000000, base and 0x00FFFFFF or 0xCC000000.toInt(), Shader.TileMode.CLAMP)
                fadeW = w; fadeH = h; fadeBase = base
            }
            paint.shader = side
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = foot
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = null
            // The lattice: faint at rest; a bright band crosses it as the hero arrives.
            hexPaint.strokeWidth = resources.displayMetrics.density * 1.2f
            hexPaint.shader = null
            hexPaint.color = ShowTone.lift(tone) and 0x00FFFFFF or 0x12000000
            if (honeycomb) canvas.drawPath(hexes, hexPaint)
            if (honeycomb && sweep >= 0f) {
                val band = w * 0.22f
                val at = -band + (w + band * 2) * sweep
                val glow = ShowTone.lift(tone)
                hexPaint.strokeWidth = resources.displayMetrics.density * 1.8f
                // One gradient per size and colour, slid across by its matrix as the sweep moves.
                if (this.band == null || bandW != w || bandH != h || bandGlow != glow) {
                    this.band = android.graphics.LinearGradient(-band, 0f, band, h * 0.35f,
                        intArrayOf(0x00000000, glow and 0x00FFFFFF or 0xCC000000.toInt(), 0x00000000), null, Shader.TileMode.CLAMP)
                    bandW = w; bandH = h; bandGlow = glow
                }
                val shader = this.band!!
                bandMatrix.setTranslate(at, 0f)
                shader.setLocalMatrix(bandMatrix)
                hexPaint.shader = shader
                canvas.drawPath(hexes, hexPaint)
                hexPaint.shader = null
            }
            canvas.restore()
            // The frame: a hairline in the show's colour.
            hexPaint.color = ShowTone.lift(tone) and 0x00FFFFFF or 0x55000000
            hexPaint.strokeWidth = resources.displayMetrics.density
            heroShape(frame, 0.5f, w, h)
            canvas.drawPath(frame, hexPaint)
        }

        private val frame = android.graphics.Path()

        /** The hero's outline at [inset]: the mark's hex cut in a hex-cut look, else a rounded rectangle. */
        private fun heroShape(p: android.graphics.Path, inset: Float, w: Float, h: Float) {
            if (Look.current.cut) {
                cutPath(p, inset, inset, w - inset, h - inset, resources.displayMetrics.density * 26f)
            } else {
                val radius = resources.displayMetrics.density * 22f
                p.reset()
                p.addRoundRect(RectF(inset, inset, w - inset, h - inset), radius, radius, android.graphics.Path.Direction.CW)
            }
        }
    }
}
