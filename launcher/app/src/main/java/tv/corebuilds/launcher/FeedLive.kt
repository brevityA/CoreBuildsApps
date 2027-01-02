package tv.corebuilds.launcher

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.util.Log

/**
 * The live channels and the shows part-way through that a home feed app shares besides its cards
 * ([AppFeeds]), and the rows made from them, from its top lists ([TopLists]) and for its radio
 * ([RadioStations]). Stadium Sync does, from 3.127. All are optional, read by column name, and an app
 * without them answers null:
 *
 *  - `channels`: `_id`, `name`, `logo_uri`, `group_title`, `is_favorite`, in the app's own order.
 *  - `programs`: what is on, for the channel ids given as one comma-separated argument.
 *  - `continue`: `title`, `subtitle`, `poster_uri`, `backdrop_uri`, `progress`, `updated_at`, `intent_uri`.
 *
 * Channel rows are off until picked under App channels: an update never fills a Home by itself. A row
 * is kept by its group's name, as channel ids change whenever the app loads its playlist again.
 */
internal object FeedLive {
    private const val TAG = "CoreFeeds"
    const val ALL = "all"
    const val FAVOURITES = "favourites"
    private const val GROUP = "g:"
    /** Rows on Home from one app, of every kind here. A channel row asks for the guide of the channels it shows. */
    const val MAX_ROWS = 6
    private const val MAX_CHANNELS = 600
    /** The most channel ids one `programs` read takes. */
    private const val PROGRAMME_PAGE = 120
    private const val MAX_CONTINUE = 24

    data class Channel(val id: Long, val name: String, val logo: String?, val group: String?, val favourite: Boolean, val link: String?)
    data class Programme(val channelId: Long, val title: String, val start: Long, val end: Long, val poster: String?)

    /** How a row's cards look: the logo alone, the logo with what is on, or the programme's own picture. */
    enum class Style { LOGO, NOW, ART }

    fun groupKey(group: String) = GROUP + group

    /** The row's name, without the app's: a group's or a list's own, or Core's word for the rest. */
    fun rowName(context: Context, key: String, shelves: List<TopLists.Shelf>): String = when {
        key == ALL -> context.getString(R.string.feed_live_all)
        key == FAVOURITES -> context.getString(R.string.live_favourites)
        key == RadioStations.KEY -> context.getString(R.string.radio_row)
        isList(key) -> shelves.firstOrNull { it.key == key }?.name ?: key.substringAfterLast('/')
        else -> key.removePrefix(GROUP)
    }

    /** The line about a focused card. Its app is left out when the row's own name, shown with it, already says it. */
    fun infoLine(line: String?, app: String?, rowName: String, hint: String?): String =
        listOfNotNull(line, app?.takeUnless { rowName.contains(it, ignoreCase = true) }, hint).joinToString(" \u00B7 ")

    fun isList(key: String) = key.startsWith(TopLists.PREFIX)
    /** A row of live channels, not a top list or the radio. */
    fun isChannels(key: String) = !isList(key) && key != RadioStations.KEY

    fun rowId(authority: String, key: String): Long = AppFeeds.rowId(authority, "\u0000live\u0000$key")

    // ------------------------------------------------------------ reading

    /** The app's channels; empty when it has none or has not let Core read them, null when it shares none at all. */
    fun channels(context: Context, authority: String): List<Channel>? = read(context, authority, "channels", null) { c ->
        val id = c.long("_id")
        val name = c.text("name")
        if (id == 0L || name == null) null
        else Channel(id, name, c.text("logo_uri"), c.text("group_title"), c.long("is_favorite") == 1L, c.text("intent_uri"))
    }?.take(MAX_CHANNELS)

    /** What is on at [now] for each of [ids], by channel. A channel with no guide is simply absent. */
    fun onNow(context: Context, authority: String, ids: List<Long>, now: Long): Map<Long, Programme> =
        ids.distinct().chunked(PROGRAMME_PAGE).flatMap { page ->
            read(context, authority, "programs", page.joinToString(",")) { c ->
                val title = c.text("title")
                val p = Programme(c.long("channel_id"), title.orEmpty(), c.long("start_time"), c.long("end_time"), c.text("poster_uri"))
                p.takeIf { title != null && now >= it.start && now < it.end }
            }.orEmpty()
        }.associateBy { it.channelId }

    /** Apps known to share channels: asked once each, as an app that does goes on doing so. */
    private val sharing = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Whether the app shares channels at all, loaded and allowed or not. Binder work: off the main thread. */
    fun shares(context: Context, source: AppFeeds.Source): Boolean =
        source.authority in sharing || (channels(context, source.authority) != null).also { if (it) sharing += source.authority }

    internal fun <T : Any> read(context: Context, authority: String, path: String, arg: String?, row: (Cursor) -> T?): List<T>? = try {
        context.contentResolver.query(Uri.parse("content://$authority/$path"), null, null, arg?.let { arrayOf(it) }, null)?.use { c ->
            buildList { while (c.moveToNext()) row(c)?.let(::add) }
        }
    } catch (e: Exception) {
        Log.w(TAG, "$authority/$path unreadable: ${e.javaClass.simpleName}")
        null
    }

    // ------------------------------------------------------------ Home's rows

    /** The rows picked for Home, from every feed app. Binder work: off the main thread. */
    fun homeRows(context: Context, sources: List<AppFeeds.Source>, now: Long = System.currentTimeMillis()): List<AppChannel> =
        sources.flatMap { homeRows(context, it, now) }

    private fun homeRows(context: Context, source: AppFeeds.Source, now: Long): List<AppChannel> {
        val picked = FeedFilters.liveRows(context, source.authority)
        if (picked.isEmpty()) return emptyList()
        val all = if (picked.any(::isChannels)) channels(context, source.authority).orEmpty() else emptyList()
        val rows = keys(all).filter { it in picked }.map { key ->
            val opts = FeedFilters.options(context, rowId(source.authority, key))
            Triple(key, opts, pick(all, key, opts))
        }.filter { it.third.isNotEmpty() }
        // One guide read for every row, and only for the channels Home shows.
        val asked = rows.filter { it.second.liveStyle != Style.LOGO }.flatMap { r -> r.third.map { it.id } }
        val guide = if (asked.isEmpty()) emptyMap() else onNow(context, source.authority, asked, now)
        val live = rows.map { (key, opts, chans) ->
            row(context, source, key, opts, emptyList(),
                chans.map { card(source, key, it, guide[it.id].takeIf { opts.liveStyle != Style.LOGO }, opts.liveStyle, now) })
        }
        val shelves = if (picked.any(::isList)) TopLists.shelves(context, source.authority) else emptyList()
        val lists = shelves.filter { it.key in picked && it.titles.isNotEmpty() }.map { s ->
            val opts = FeedFilters.options(context, rowId(source.authority, s.key))
            row(context, source, s.key, opts, shelves, s.titles.take(opts.maxCards).map { TopLists.card(source, s, it) })
        }
        val radio = if (RadioStations.KEY in picked && RadioStations.playedBy(context, source.packageName)) {
            val opts = FeedFilters.options(context, rowId(source.authority, RadioStations.KEY))
            listOf(row(context, source, RadioStations.KEY, opts, emptyList(), RadioStations.cards(context, source, opts)))
        } else emptyList()
        return (live + lists + radio).take(MAX_ROWS)
    }

    private fun row(context: Context, source: AppFeeds.Source, key: String, opts: FeedFilters.Options, shelves: List<TopLists.Shelf>, items: List<WatchItem>) =
        AppChannel(rowId(source.authority, key), source.packageName, rowName(context, key, shelves), items, label = opts.name, liveOf = source, liveKey = key)

    /** Every row the channels can make, in order: favourites when there are any, all of them, then each group. */
    fun keys(all: List<Channel>): List<String> = if (all.isEmpty()) emptyList() else buildList {
        if (all.any { it.favourite }) add(FAVOURITES)
        add(ALL)
        all.mapNotNull { it.group }.distinct().forEach { add(groupKey(it)) }
    }

    fun inRow(all: List<Channel>, key: String): List<Channel> = when (key) {
        ALL -> all
        FAVOURITES -> all.filter { it.favourite }
        else -> all.filter { it.group == key.removePrefix(GROUP) }
    }

    /** The row's channels: favourites only when asked, in its order, no more than it holds. */
    internal fun pick(all: List<Channel>, key: String, opts: FeedFilters.Options): List<Channel> =
        inRow(all, key).filter { !opts.favouritesOnly || it.favourite }
            .let { list -> if (opts.leagueOrder == FeedFilters.LeagueOrder.NAME) list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }) else list }
            .take(opts.maxCards)

    internal fun card(source: AppFeeds.Source, row: String, ch: Channel, on: Programme?, style: Style, now: Long): WatchItem {
        val poster = on?.poster?.takeIf { style == Style.ART }
        return WatchItem(
            // By name, as the app gives a channel a new id each time it loads its playlist; and by row, so
            // focus comes back to the row it left when a channel is in two.
            id = AppFeeds.rowId(source.authority, "\u0000ch\u0000$row\u0000${ch.group}\u0000${ch.name}"),
            title = on?.title ?: ch.name,
            season = null, episode = null,
            episodeTitle = if (on != null) ch.name else null,
            // In tenths, as Live TV's cards are: a card that changed on every read would rebuild its row.
            positionMs = if (on != null) LiveTv.progressTenths(now - on.start, on.end - on.start) else 0,
            durationMs = if (on != null) on.end - on.start else 0,
            packageName = source.packageName,
            art = poster ?: ch.logo,
            intentUri = AppFeeds.launchUri(ch.link ?: link(source.packageName, ch.id), source.packageName),
            startMs = on?.start ?: 0L,
            endMs = on?.end ?: 0L,
            logo = poster == null,
        )
    }

    /** The app's own address for a channel, when its row gives none: Stadium Sync's, the one app that shares channels. */
    private fun link(packageName: String, id: Long): String? =
        if (packageName == STADIUM || packageName == "$STADIUM.debug") "sportio://channels?id=$id" else null

    private const val STADIUM = "com.sportio.tv"

    /**
     * True when Home's rows here are out of date: a programme on one has ended, or it is
     * [REFRESH_MS] since the last read. The app does not say when its channels or guide change.
     */
    fun due(rows: List<AppChannel>, readAt: Long, now: Long): Boolean {
        // A section's live tabs count as the rows they were made from.
        val live = rows.flatMap { r -> r.tabs.filter { it.kind != SectionTabKind.GAMES }.map { r.copy(items = it.cards) } } + rows.filter { it.liveKey != null }
        if (live.isEmpty() || WallClock.within(now, readAt, MIN_REFRESH_MS)) return false
        return !WallClock.within(now, readAt, REFRESH_MS) || live.any { r -> r.items.any { it.endMs in 1..now } }
    }

    private const val REFRESH_MS = 5 * 60_000L
    private const val MIN_REFRESH_MS = 60_000L

    // ------------------------------------------------------------ Continue watching

    /** The shows and films every feed app says are part-way through. Binder work: off the main thread. */
    fun continuing(context: Context, sources: List<AppFeeds.Source>): List<WatchNext.Entry> = sources.flatMap { source ->
        var n = 0
        read(context, source.authority, "continue", null) { c ->
            val title = c.text("title")
            val open = ownIntent(c.text("intent_uri"), source.packageName)
            if (title == null || open == null) return@read null
            val progress = c.long("progress").coerceIn(0, 100)
            val seen = c.long("updated_at")
            val item = WatchItem(
                id = AppFeeds.rowId(source.authority, "\u0000cw\u0000$title"),
                title = title,
                season = null, episode = null,
                episodeTitle = c.text("subtitle"),
                positionMs = progress,
                durationMs = if (progress > 0) 100 else 0,
                packageName = source.packageName,
                art = c.text("backdrop_uri") ?: c.text("poster_uri"),
                intentUri = open,
                engagedMs = seen,
                started = progress > 0,
            )
            WatchNext.Entry(seen, item, item.started).takeIf { n++ < MAX_CONTINUE }
        }.orEmpty()
    }

    /**
     * An `intent:` address, kept only when it names a screen of the app that sent it: a feed may open
     * its own pages through Core, never another app's. Selector, clip and permission grants are dropped.
     */
    internal fun ownIntent(raw: String?, packageName: String): String? {
        val uri = raw ?: return null
        if (!uri.startsWith("intent:") && !uri.startsWith("#Intent")) return AppFeeds.launchUri(uri, packageName)
        return try {
            val intent = Intent.parseUri(uri, Intent.URI_INTENT_SCHEME)
            if (intent.component?.packageName != packageName) return null
            intent.selector = null
            intent.clipData = null
            intent.flags = 0
            intent.toUri(Intent.URI_INTENT_SCHEME)
        } catch (_: Exception) {
            null
        }
    }

    private fun Cursor.text(column: String): String? {
        val i = getColumnIndex(column)
        return if (i < 0 || isNull(i)) null else getString(i)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun Cursor.long(column: String): Long {
        val i = getColumnIndex(column)
        return if (i < 0 || isNull(i)) 0L else try { getLong(i) } catch (_: Exception) { 0L }
    }
}
