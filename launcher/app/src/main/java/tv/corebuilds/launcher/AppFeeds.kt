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
import org.json.JSONObject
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
    fun load(context: Context, now: Long = System.currentTimeMillis(), full: Boolean = false): List<AppChannel> =
        sources(context).flatMap { read(context, it, now, full) }.also { if (it.isNotEmpty()) Log.i(TAG, "${it.size} feed rows") }

    fun rowId(authority: String, row: String): Long = -1L - (("$authority/$row").hashCode().toLong() and 0x7FFFFFFFL)

    /** The id of the card that opens an app's own guide. */
    fun guideId(authority: String): Long = rowId(authority, "guide")

    /** One app's feed cards as it sends them, before any row's settings: where a score card looks for its game. */
    fun cards(context: Context, packageName: String, now: Long = System.currentTimeMillis()): List<Card> =
        sources(context).filter { it.packageName == packageName }
            .flatMap { readRows(context, it, Uri.parse("content://${it.authority}"), null, now)?.values?.flatten().orEmpty() }

    /**
     * Each card with its rank, its category (a league, say) and its kind, by row; null when the feed can't
     * be read. [saved], when given, gets each row's columns as sent, for [FeedStore].
     */
    private fun readRows(context: Context, source: Source, base: Uri, infoTitle: String?, now: Long, saved: MutableList<JSONObject>? = null): LinkedHashMap<String, MutableList<Card>>? = try {
        context.contentResolver.query(base.buildUpon().appendPath("items").build(), null, null, null, null)
            ?.use { c -> parseRows(context, source, c, infoTitle, now, saved) } ?: LinkedHashMap()
    } catch (e: Exception) {
        Log.w(TAG, "feed ${source.authority} unreadable", e)
        null
    }

    /** [old] marks a copy saved a while ago, whose live games no longer stand as it says. */
    private fun parseRows(context: Context, source: Source, c: Cursor, infoTitle: String?, now: Long, saved: MutableList<JSONObject>?, old: Boolean = false): LinkedHashMap<String, MutableList<Card>> {
        val rows = LinkedHashMap<String, MutableList<Card>>()
        val hideScores = Scores.hidden(context)
        var index = 0
        while (c.moveToNext()) {
            val title = c.text("title") ?: continue
            saved?.add(FeedStore.columns(c))
            val row = c.text("row") ?: infoTitle ?: ""
            val state = c.text("state")?.lowercase(Locale.ROOT)
            val start = c.long("start_time")
            val end = c.long("end_time")
            // Still "live" though the game is over: Stadium 3.136 leaves it so on games it has already moved to its results.
            val stuck = state == "live" && over(row, end, now)
            val live = state == "live" && !stuck || (state == "upcoming" && start in 1..now && (end == 0L || now < end))
            val kind = kindOf(state, live, start, end, now)
            // Still "upcoming" long after its end time: the app has not refreshed its feed since, and a
            // game that ended hours ago does not belong among what is on and what is next.
            if (state == "upcoming" && kind == Kind.RESULT && now - end > ENDED_SHOWN_MS) continue
            if (stuck && !isResults(row) && now - end > OVERRUN_MS + ENDED_SHOWN_MS) continue
            // Not started by the feed's own word, so a score in it is a placeholder: Stadium Sync 3.132 says "NFL · 0 - 0" hours before.
            val subtitle = c.text("subtitle")?.let { if (state == "upcoming" || kind == Kind.UPCOMING) GameCards.unplayed(it) else it }
                // Its score and clock are from while it was on, so they may not be the final ones.
                ?.let { if (stuck) GameCards.unscored(it) else it }
            val line = listOfNotNull(
                when {
                    live -> null
                    state == "final" -> context.getString(R.string.feed_final)
                    start > now -> whenText(context, start, now)
                    // Past its end time but not marked final (a feed not refreshed since, or one with no state).
                    kind == Kind.RESULT -> context.getString(R.string.feed_ended)
                    else -> null
                },
                // "NBA · Final" beside Core's own Final says it twice.
                subtitle?.let { s -> if (state == "final") s.split(" · ").filterNot { it.equals(context.getString(R.string.feed_final), ignoreCase = true) }.joinToString(" · ").ifEmpty { null } else s },
            ).joinToString(" · ")
            // A bar for replays and recordings only, as the feed spec says: Stadium Sync 3.121
            // sends 99 on upcoming games and 100 on results, which drew a nearly full bar.
            val progress = if (kind == Kind.REPLAY) c.long("progress").coerceIn(0, 100) else 0L
            val league = category(c.text("category") ?: c.text("league"), subtitle)
            // Only a card with a start time is a game: a programme's title can have an "at" in it too.
            val teams = if (start > 0) GameCards.teams(c.text("home_name"), c.text("away_name"), title) else null
            val poster = c.text("poster_uri")
            // The art has the teams in the order the title and the score do, each with its own badge and colour.
            val (left, right) = if (teams != null && teams.first == c.text("away_name") && teams.second == c.text("home_name")) "away" to "home" else "home" to "away"
            val matchup = Matchup.uri(c.text("${left}_badge"), c.text("${right}_badge"), c.text("${left}_color"), c.text("${right}_color"), teams?.first, teams?.second)
            val item = WatchItem(
                id = c.long("_id").takeIf { it != 0L } ?: (rowId(source.authority, row) * 1000 - index),
                title = title,
                season = null,
                episode = null,
                episodeTitle = line.ifEmpty { null },
                positionMs = progress,
                durationMs = if (progress > 0) 100 else 0,
                packageName = source.packageName,
                art = poster ?: matchup,
                intentUri = launchUri(c.text("intent_uri"), source.packageName),
                badge = when {
                    live -> context.getString(R.string.feed_live)
                    else -> null
                },
                live = live,
                game = teams?.let { GameInfo(it.first, it.second, league, kind, GameCards.score(subtitle)) },
                standIn = matchup.takeIf { poster != null && teams != null },
            )
            // Live first, then what starts soonest; finished and on-demand keep the app's order after.
            val rank = when {
                live -> 0
                start > now -> 1
                else -> 2
            }
            rows.getOrPut(row) { ArrayList() } += Card(rank, scored(item.copy(startMs = start, endMs = end), old, hideScores), league, kind,
                listOfNotNull(title, subtitle).joinToString(" "))
            index++
        }
        return rows
    }

    private fun scored(item: WatchItem, old: Boolean, hide: Boolean): WatchItem =
        (if (old) GameCards.outdated(item) else item).let { if (hide) GameCards.withoutScore(it) else it }

    /** [full] leaves out the limits on rows and cards, for a section that chooses among them all; a row set to fewer cards keeps to that. */
    private fun read(context: Context, source: Source, now: Long, full: Boolean): List<AppChannel> {
        val memory = if (full) "${source.authority}|full" else source.authority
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
        val saved = ArrayList<JSONObject>()
        var rows = readRows(context, source, base, infoTitle, now, saved) ?: return emptyList()
        var fromDisk = false
        // A feed that answers with nothing (its app mid-refresh, say, or just opened to play a game) keeps
        // its last rows for half an hour rather than leaving only the guide card. Games that have ended since
        // drop out; results that had already ended stay.
        if (rows.isEmpty()) {
            val kept = synchronized(lastGood) { lastGood[memory] }
            if (kept != null && now - kept.first < KEEP_MS) {
                val still = kept.second.map { ch -> ch.copy(items = ch.items.filter { it.endMs == 0L || it.endMs > now || (it.endMs <= kept.first) }.filter { it.game?.league == null || it.game.league !in FeedFilters.hiddenLeagues(context, source.packageName) }
                    .map { scored(it, now - kept.first > FRESH_MS, Scores.hidden(context)) }) }
                    .filter { it.items.isNotEmpty() }
                if (still.isNotEmpty()) {
                    Log.i(TAG, "feed ${source.authority} came back empty: keeping its last rows")
                    return withGuide(context, still.toMutableList(), source, infoTitle, guideTitle, guideUri)
                }
            }
            // Nothing from this feed since Core started (the TV or Core has restarted, and an app's feed can
            // answer empty until the app has run): the copy saved last time, read again at [now], so what has
            // started since is live and what has ended since drops out.
            if (kept == null) FeedStore.load(context, source.authority, now)?.let { (savedAt, cursor) ->
                val back = cursor.use { parseRows(context, source, it, infoTitle, now, null, old = now - savedAt > FRESH_MS) }
                back.values.forEach { cards -> cards.removeAll { it.item.endMs in (savedAt + 1)..now } }
                back.values.removeAll { it.isEmpty() }
                if (back.isNotEmpty()) {
                    Log.i(TAG, "feed ${source.authority} came back empty: showing its rows saved ${(now - savedAt) / 60_000} min ago")
                    rows = back
                    fromDisk = true
                }
            }
        } else FeedStore.save(context, source.authority, now, saved)
        val hiddenLeagues = FeedFilters.hiddenLeagues(context, source.packageName)
        if (hiddenLeagues.isNotEmpty()) {
            rows.values.forEach { cards -> cards.removeAll { it.category in hiddenLeagues } }
            rows.values.removeAll { it.isEmpty() }
        }
        val teams = FeedFilters.teams(context)
        val out = rows.entries.take(if (full) Int.MAX_VALUE else MAX_ROWS).flatMap { (name, all) ->
            val base = rowId(source.authority, name)
            val opts = FeedFilters.options(context, base)
            // The row's own settings run on every card the app sent, before the cap: a row kept to
            // one league, or to live games, still fills with what is left.
            val items = all.filter { card -> keep(card, opts, now) }.map { card ->
                val fav = FeedFilters.isFavourite(card.text, teams)
                if (fav) card.copy(item = card.item.copy(badge = card.item.badge?.let { "\u2605 $it" } ?: "\u2605", game = card.item.game?.copy(favourite = true)), favourite = true) else card
            }.filter { !opts.favouritesOnly || it.favourite }
            val label = opts.name
            val most = if (full && opts.maxCards == FeedFilters.CARD_COUNTS.last()) Int.MAX_VALUE else opts.maxCards
            fun channel(id: Long, title: String, cards: List<Card>, categories: List<String>, custom: String?) =
                AppChannel(id, source.packageName, title, order(cards).map { it.item }.take(most), feedBase = base, categories = categories, label = custom, fromFeed = true)
            val categories = all.mapNotNull { it.category }.distinct()
            if (categories.size < 2) return@flatMap listOf(channel(base, name, items, emptyList(), label))
            val only = FeedFilters.only(context, base).filter { it in categories }.toSet()
            val kept = categories.filter { only.isEmpty() || it in only }
            if (FeedFilters.split(context, base)) {
                // A row per league; cards with no league (a live game showing its score, say) stay under the row's own name.
                leagueOrder(kept, items, opts.leagueOrder).map { cat ->
                    channel(rowId(source.authority, "$name\u0000$cat"), "$name \u00B7 $cat", items.filter { it.category == cat }, categories, label?.let { "$it \u00B7 $cat" })
                } + (if (only.isEmpty()) listOf(channel(base, name, items.filter { it.category == null }, categories, label)) else emptyList())
            } else listOf(channel(base, name, if (only.isEmpty()) items else items.filter { it.category in only }, categories, label))
        }.filter { it.items.isNotEmpty() }.toMutableList()
        if (out.isNotEmpty() && !fromDisk) synchronized(lastGood) { lastGood[memory] = now to out.toList() }
        return withGuide(context, out, source, infoTitle, guideTitle, guideUri)
    }

    /**
     * A card's category: the feed's `category` column, else a subtitle that reads as a league code
     * ("NCAAB", "Premier League"). A subtitle with digits is a score or a time, not a category.
     */
    internal fun category(column: String?, subtitle: String?): String? =
        column?.trim()?.takeIf { it.isNotEmpty() }
            ?: subtitle?.trim()?.takeIf { it.length in 2..16 && it.none(Char::isDigit) }

    /** What a card is, for a row's Show switches. */
    enum class Kind { LIVE, UPCOMING, RESULT, REPLAY }

    /** One card as read, before a row's settings pick and order the cards it shows. */
    internal data class Card(val rank: Int, val item: WatchItem, val category: String?, val kind: Kind, val text: String = item.title, val favourite: Boolean = false)

    /** Live by the feed's word or its times; final is a result, vod a replay; one with no state goes by its times. */
    internal fun kindOf(state: String?, live: Boolean, start: Long, end: Long, now: Long): Kind = when {
        live -> Kind.LIVE
        state == "final" -> Kind.RESULT
        state == "vod" -> Kind.REPLAY
        start > now -> Kind.UPCOMING
        end in 1..now -> Kind.RESULT
        else -> Kind.REPLAY
    }

    /** A row an app keeps for finished games, by its name: "Results", "NBA \u2014 Results". */
    private val RESULTS = Regex("\\bresults?\\b", RegexOption.IGNORE_CASE)
    private fun isResults(row: String) = RESULTS.containsMatchIn(row)

    /**
     * Whether a card its app still marks live is over: past its end time and in the app's own results row, or
     * so long past it that no extra time explains it. Between the two the app's word stands, as games run late.
     */
    internal fun over(row: String, end: Long, now: Long): Boolean =
        end in 1..now && (isResults(row) || now - end > OVERRUN_MS)

    /** A card a row's Show switches and Upcoming window let through. */
    internal fun keep(card: Card, opts: FeedFilters.Options, now: Long): Boolean {
        if (card.kind !in opts.kinds) return false
        if (card.kind == Kind.UPCOMING && opts.windowDays > 0) return card.item.startMs < FeedFilters.windowEnd(now, opts.windowDays)
        return true
    }

    /** Favourite teams' games first; then live, then what starts soonest; finished and on-demand keep the app's order after. */
    internal fun order(cards: List<Card>): List<Card> = cards.sortedWith(
        compareBy<Card> { if (it.favourite) 0 else 1 }.thenBy { it.rank }.thenBy { if (it.rank == 1) it.item.startMs else 0L })

    /** The league rows' order when each league has a row: the app's, A to Z, or most live games first. */
    internal fun leagueOrder(leagues: List<String>, cards: List<Card>, order: FeedFilters.LeagueOrder): List<String> = when (order) {
        FeedFilters.LeagueOrder.APP -> leagues
        FeedFilters.LeagueOrder.NAME -> leagues.sortedWith(String.CASE_INSENSITIVE_ORDER)
        FeedFilters.LeagueOrder.LIVE -> leagues.sortedByDescending { cat -> cards.count { it.category == cat && it.kind == Kind.LIVE } }
    }

    /** The last rows each feed gave, and when: what an empty answer falls back to. */
    private val lastGood = HashMap<String, Pair<Long, List<AppChannel>>>()
    private const val KEEP_MS = 30 * 60_000L
    /** How long a kept copy's live scores are still worth showing. */
    private const val FRESH_MS = 5 * 60_000L
    /** How long a game still marked upcoming after its end time stays on Home, labelled Ended. */
    private const val ENDED_SHOWN_MS = 2 * 3_600_000L
    /** How far past its end time a game marked live is still believed: extra time, a delay, a long final set. */
    private const val OVERRUN_MS = 2 * 3_600_000L

    /** As if Core had just started: for tests of what a restart shows. */
    internal fun forget() {
        synchronized(lastGood) { lastGood.clear() }
        FeedStore.forget()
    }

    private fun withGuide(context: Context, out: MutableList<AppChannel>, source: Source, infoTitle: String?, guideTitle: String?, guideUri: String?): List<AppChannel> {
        val guide = launchUri(guideUri, source.packageName)
        if (guide != null) {
            val card = WatchItem(
                id = guideId(source.authority),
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

/**
 * Leagues, per feed row: the categories kept (none kept means all) and whether each gets a row of
 * its own. Keyed by the row's own id, so they hold however the app reorders its rows.
 */
internal object FeedFilters {
    private const val FILE = "feed_filters"
    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun only(context: Context, row: Long): Set<String> = prefs(context).getStringSet("only:$row", emptySet())!!.toSet()
    fun split(context: Context, row: Long): Boolean = prefs(context).getBoolean("split:$row", false)

    fun setOnly(context: Context, row: Long, keep: Set<String>) {
        prefs(context).edit().apply { if (keep.isEmpty()) remove("only:$row") else putStringSet("only:$row", keep) }.apply()
    }

    fun setSplit(context: Context, row: Long, on: Boolean) {
        prefs(context).edit().putBoolean("split:$row", on).apply()
    }

    enum class LeagueOrder { APP, NAME, LIVE }

    /** Days ahead the Upcoming window offers; 0 is any time. */
    val WINDOWS = listOf(0, 1, 3, 7)
    /** Cards per row offered; the feed's own cap is the last. */
    val CARD_COUNTS = listOf(10, 15, 20)

    /** One feed row's settings beyond its leagues. Every default is what Core showed before they existed. */
    data class Options(
        val kinds: Set<AppFeeds.Kind> = AppFeeds.Kind.entries.toSet(),
        val windowDays: Int = 0,
        val favouritesOnly: Boolean = false,
        val maxCards: Int = CARD_COUNTS.last(),
        val name: String? = null,
        val leagueOrder: LeagueOrder = LeagueOrder.APP,
        /** How a live channel row's cards look. */
        val liveStyle: FeedLive.Style = FeedLive.Style.NOW,
    )

    fun options(context: Context, row: Long): Options {
        val p = prefs(context)
        val d = Options()
        return Options(
            kinds = p.getStringSet("kinds:$row", null)?.mapNotNull { k -> AppFeeds.Kind.entries.firstOrNull { it.name == k } }?.toSet() ?: d.kinds,
            windowDays = p.getInt("window:$row", d.windowDays).takeIf { it in WINDOWS } ?: d.windowDays,
            favouritesOnly = p.getBoolean("favs_only:$row", d.favouritesOnly),
            maxCards = p.getInt("max:$row", d.maxCards).takeIf { it in CARD_COUNTS } ?: d.maxCards,
            name = p.getString("name:$row", null)?.trim()?.takeIf { it.isNotEmpty() },
            leagueOrder = p.getString("order:$row", null)?.let { o -> LeagueOrder.entries.firstOrNull { it.name == o } } ?: d.leagueOrder,
            liveStyle = p.getString("live_style:$row", null)?.let { v -> FeedLive.Style.entries.firstOrNull { it.name == v } } ?: d.liveStyle,
        )
    }

    /** The rows picked for Home from one app ([FeedLive]): channels, top lists, radio; none until the user picks. */
    fun liveRows(context: Context, authority: String): Set<String> = prefs(context).getStringSet("live:$authority", emptySet())!!.toSet()

    fun setLiveRow(context: Context, authority: String, key: String, on: Boolean) {
        val next = liveRows(context, authority).let { if (on) it + key else it - key }
        prefs(context).edit().apply { if (next.isEmpty()) remove("live:$authority") else putStringSet("live:$authority", next) }.apply()
    }

    fun setLiveStyle(context: Context, row: Long, style: FeedLive.Style) { prefs(context).edit().putString("live_style:$row", style.name).apply() }

    /** Shows or hides one kind of card; the last kind shown stays, as a row with none would just disappear. */
    fun setKind(context: Context, row: Long, kind: AppFeeds.Kind, on: Boolean) {
        val now = options(context, row).kinds
        val next = if (on) now + kind else now - kind
        if (next.isEmpty()) return
        prefs(context).edit().apply { if (next.size == AppFeeds.Kind.entries.size) remove("kinds:$row") else putStringSet("kinds:$row", next.mapTo(HashSet()) { it.name }) }.apply()
    }

    fun setWindow(context: Context, row: Long, days: Int) { prefs(context).edit().putInt("window:$row", days).apply() }
    fun setFavouritesOnly(context: Context, row: Long, on: Boolean) { prefs(context).edit().putBoolean("favs_only:$row", on).apply() }
    fun setMaxCards(context: Context, row: Long, n: Int) { prefs(context).edit().putInt("max:$row", n).apply() }
    fun setLeagueOrder(context: Context, row: Long, order: LeagueOrder) { prefs(context).edit().putString("order:$row", order.name).apply() }
    fun setName(context: Context, row: Long, name: String) {
        prefs(context).edit().apply { if (name.isBlank()) remove("name:$row") else putString("name:$row", name.trim().take(40)) }.apply()
    }

    /** The end of the Upcoming window: midnight after today for 1 day, then whole days on from that. */
    fun windowEnd(now: Long, days: Int): Long = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_YEAR, days)
    }.timeInMillis

    /** Leagues hidden from a game's card, by app: they hold in every row it sends, those it has yet to send too. */
    fun hiddenLeagues(context: Context, packageName: String): Set<String> = prefs(context).getStringSet("hidden_leagues:$packageName", emptySet())!!.toSet()

    fun setHiddenLeague(context: Context, packageName: String, league: String, hide: Boolean) {
        val next = hiddenLeagues(context, packageName).let { if (hide) it + league else it - league }
        prefs(context).edit().apply { if (next.isEmpty()) remove("hidden_leagues:$packageName") else putStringSet("hidden_leagues:$packageName", next) }.apply()
    }

    const val TEAMS_MAX = 20

    /** Favourite teams, for every feed row: names typed in Customise, one per line. */
    fun teams(context: Context): List<String> = prefs(context).getString("teams", "").orEmpty().split('\n').map { it.trim() }.filter { it.length >= 2 }

    fun setTeams(context: Context, teams: List<String>) {
        prefs(context).edit().putString("teams", teams.map { it.trim() }.filter { it.length >= 2 }.distinct().take(TEAMS_MAX).joinToString("\n")).apply()
    }

    /** A card naming one of [teams] as a whole word ("Celtics" in "Celtics at Heat"), ignoring case and accents. */
    fun isFavourite(text: String, teams: List<String>): Boolean {
        if (teams.isEmpty()) return false
        val t = LiveTv.fold(text)
        return teams.any { team -> LiveTv.fold(team) in t && Regex("(^|[^\\p{L}\\p{N}])" + Regex.escape(LiveTv.fold(team)) + "($|[^\\p{L}\\p{N}])").containsMatchIn(t) }
    }

    /**
     * [category] switched on or off, from the categories now kept ([only], empty for all) of [all].
     * Every category on again is the same as none chosen, so leagues the app adds later show.
     */
    fun toggled(only: Set<String>, all: List<String>, category: String): Set<String> {
        val shown = if (only.isEmpty()) all.toSet() else only
        val next = if (category in shown) shown - category else shown + category
        // The last league stays on: a row with none would just disappear.
        if (next.isEmpty()) return only
        return if (next.containsAll(all)) emptySet() else next
    }
}
