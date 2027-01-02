package tv.corebuilds.launcher

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.JsonReader
import android.util.JsonToken
import android.util.Log
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

/**
 * Scores: today's games from ESPN's public scoreboard, the same source Core Line's
 * ticker reads, for the Scores widget and one Home row per league.
 *
 * Off until switched on under Customise › Scores. While on, each chosen league is read
 * only while Home is in front: once a minute while it has a game in progress, every
 * 5 minutes when one starts within the hour, else every 30 minutes; 3 minutes after a
 * failure. The widget shows new scores as they land; the rows, which rebuild Home, take
 * them at most every 2 minutes.
 */
internal object Scores {
    private const val TAG = "CoreScores"
    const val HOST = "site.api.espn.com"
    private const val BASE = "https://site.api.espn.com/apis/site/v2/sports/"
    private const val MAX_BYTES = 2L * 1024 * 1024
    private const val TIMEOUT_MS = 12_000
    private const val PREFS = "scores"

    private const val LIVE_MS = 60_000L
    private const val SOON_MS = 5 * 60_000L
    private const val IDLE_MS = 30 * 60_000L
    private const val RETRY_MS = 3 * 60_000L
    private const val ROWS_EVERY_MS = 2 * 60_000L
    const val MAX_ROWS = 6
    private const val ROW_CARDS = 20

    /** A league Core can follow: its ESPN path, and the groups a league needs asked for apart. */
    data class League(val id: String, val label: String, val path: String, val groups: List<String> = emptyList())

    /** Core Line's leagues, in its order. College football comes in two halves (FBS, FCS): one request is over the cap. */
    val LEAGUES = listOf(
        League("nfl", "NFL", "football/nfl"),
        League("ncaaf", "NCAAF", "football/college-football", listOf("80", "81")),
        League("nba", "NBA", "basketball/nba"),
        League("ncaab", "NCAAB", "basketball/mens-college-basketball"),
        League("wnba", "WNBA", "basketball/wnba"),
        League("mlb", "MLB", "baseball/mlb"),
        League("nhl", "NHL", "hockey/nhl"),
        League("epl", "EPL", "soccer/eng.1"),
        League("mls", "MLS", "soccer/usa.1"),
        League("ucl", "UCL", "soccer/uefa.champions"),
        League("ufc", "UFC", "mma/ufc"),
        League("f1", "F1", "racing/f1"),
    )

    /** Core Line's out-of-the-box set. */
    val DEFAULT_LEAGUES = listOf("nfl", "ncaaf", "nba", "ncaab", "nhl", "mlb", "epl", "mls", "wnba")

    fun league(id: String) = LEAGUES.firstOrNull { it.id == id }

    enum class State { LIVE, UPCOMING, FINAL }

    data class Team(val abbr: String, val name: String, val score: String?, val winner: Boolean)

    data class Game(
        val id: String,
        val league: String,
        val state: State,
        val startMs: Long,
        val detail: String,
        val away: Team?,
        val home: Team?,
        val title: String,
        val networks: List<String>,
    ) {
        /** "DUKE 71 – 68 UNC" once it has started, "DUKE at UNC" before; an event without teams by its name. */
        fun line(): String {
            val a = away ?: return title
            val h = home ?: return title
            return if (state != State.UPCOMING && a.score != null && h.score != null) "${a.abbr} ${a.score} – ${h.score} ${h.abbr}"
            else "${a.abbr} at ${h.abbr}"
        }
    }

    // ------------------------------------------------------------ settings

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context) = prefs(context).getBoolean("on", false)

    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("on", on).apply()
        if (!on) { games.clear(); fetchedAt.clear(); failedAt.clear() }
        notifyChanged(rows = true)
    }

    fun leagues(context: Context): List<String> =
        prefs(context).getString("leagues", null)?.split(',')?.filter { league(it) != null } ?: DEFAULT_LEAGUES

    fun setLeagues(context: Context, ids: List<String>) {
        val keep = LEAGUES.map { it.id }.filter { it in ids }
        prefs(context).edit().putString("leagues", keep.joinToString(",")).apply()
        games.keys.retainAll(keep.toSet())
        notifyChanged(rows = true)
        refresh(context)
    }

    fun rowsOn(context: Context) = prefs(context).getBoolean("rows", true)

    fun setRowsOn(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("rows", on).apply()
        notifyChanged(rows = true)
    }

    /** Hide scores: Home says LIVE or Final and never the score, here and in every app's own rows. */
    fun hidden(context: Context) = prefs(context).getBoolean("hide", false)

    fun setHidden(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("hide", on).apply()
        notifyChanged(rows = true)
    }

    /** [list] as Home may show it: without scores or winners while they are hidden. */
    internal fun shown(context: Context, list: List<Game>): List<Game> = if (!hidden(context)) list
        else list.map { g -> g.copy(away = g.away?.copy(score = null, winner = false), home = g.home?.copy(score = null, winner = false)) }

    /** Which sports app OK on a score card opens when the game has no Live TV channel to play. */
    enum class Opener(val packageName: String) { STADIUM("com.sportio.tv"), LINE("dev.corebuilds.line") }

    /** Downloader's code for the latest Stadium Sync build; its maker keeps it pointed at each release. */
    const val STADIUM_DOWNLOADER = "1065209"

    fun opener(context: Context): Opener =
        prefs(context).getString("opener", null)?.let { name -> Opener.entries.firstOrNull { it.name == name } } ?: Opener.STADIUM

    fun setOpener(context: Context, opener: Opener) {
        prefs(context).edit().putString("opener", opener.name).apply()
    }

    /** The app to open: the chosen one if installed, else the other; null when neither is. */
    fun openerPackage(chosen: Opener, installed: Set<String>): String? =
        (listOf(chosen) + Opener.entries.filter { it != chosen }).firstOrNull { it.packageName in installed }?.packageName

    /**
     * The sports app's own card for [game], from its home feed: a finished game's replay (else its result),
     * a live game's stream, an upcoming game's card. Both teams must be named in the card and, when the card
     * has a time, it must be within a day and a half of the game's start. Null when nothing matches.
     */
    fun feedCardFor(game: Game, cards: List<AppFeeds.Card>): AppFeeds.Card? {
        val away = game.away ?: return null
        val home = game.home ?: return null
        val kinds = when (game.state) {
            State.FINAL -> listOf(AppFeeds.Kind.REPLAY, AppFeeds.Kind.RESULT)
            State.LIVE -> listOf(AppFeeds.Kind.LIVE)
            State.UPCOMING -> listOf(AppFeeds.Kind.UPCOMING, AppFeeds.Kind.LIVE)
        }
        val near = { c: AppFeeds.Card -> c.item.startMs <= 0 || game.startMs <= 0 || kotlin.math.abs(c.item.startMs - game.startMs) <= NEAR_MS }
        val matches = cards.filter { it.kind in kinds && it.item.intentUri != null && near(it) && names(it.text, away) && names(it.text, home) }
        return matches.minWithOrNull(compareBy<AppFeeds.Card> { kinds.indexOf(it.kind) }.thenBy { kotlin.math.abs(it.item.startMs - game.startMs) })
    }

    private const val NEAR_MS = 36 * 3_600_000L
    /** Last words too common to tell two clubs apart. */
    private val VAGUE = setOf("city", "united", "state", "town", "county", "club", "sport", "sports")

    /** A team in [text] by its full name, its abbreviation, or its nickname (the full name's last word). */
    private fun names(text: String, team: Team): Boolean {
        val nickname = team.name.trim().substringAfterLast(' ').takeIf { it.length >= 4 && LiveTv.fold(it) !in VAGUE && it != team.name.trim() }
        return FeedFilters.isFavourite(text, listOfNotNull(team.name.takeIf { it.isNotBlank() }, team.abbr.takeIf { it.length >= 2 }, nickname))
    }

    // ------------------------------------------------------------ state

    private val games = ConcurrentHashMap<String, List<Game>>()
    private val fetchedAt = ConcurrentHashMap<String, Long>()
    private val failedAt = ConcurrentHashMap<String, Long>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val io = Executors.newFixedThreadPool(2) { r -> Thread(r, "core-scores").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())

    /** Heard on the main thread: [rows] when Home's score rows should be rebuilt, else the widget only. */
    val listeners = CopyOnWriteArraySet<(rows: Boolean) -> Unit>()
    @Volatile private var rowsNotifiedAt = 0L
    @Volatile private var rowsPending = false

    private fun notifyChanged(rows: Boolean) = main.post { listeners.forEach { it(rows) } }

    /** Every followed league's games, live first, then the soonest, then finished. */
    fun all(context: Context, now: Long = System.currentTimeMillis()): List<Game> =
        shown(context, ordered(current(leagues(context).flatMap { games[it].orEmpty() }, now)))

    /** A day either side: ESPN's NFL and college boards hold the whole week (or the bowls weeks ahead). */
    const val WINDOW_MS = 24 * 60 * 60_000L

    /** What is on now: live games, games starting within a day, and results from the last day. */
    internal fun current(list: List<Game>, now: Long): List<Game> = list.filter { g ->
        when (g.state) {
            State.LIVE -> true
            // Not yet started 6 hours after kick-off is a stale board, not a delay worth showing.
            State.UPCOMING -> g.startMs > 0 && g.startMs in (now - 6 * 60 * 60_000L)..(now + WINDOW_MS)
            State.FINAL -> g.startMs <= 0 || g.startMs >= now - WINDOW_MS
        }
    }

    internal fun ordered(list: List<Game>): List<Game> =
        list.sortedWith(compareBy<Game> { it.state.ordinal }.thenBy { if (it.state == State.FINAL) -it.startMs else it.startMs })

    // ------------------------------------------------------------ refresh

    /**
     * Reads every league that is due. Cheap when none is: call it from Home's once-a-second
     * tick, which runs only while Home is in front.
     */
    fun refresh(context: Context) {
        if (!enabled(context)) return
        val now = System.currentTimeMillis()
        for (id in leagues(context)) {
            if (!due(id, now) || !inFlight.add(id)) continue
            io.execute {
                try {
                    val got = fetch(league(id) ?: return@execute)
                    val before = games.put(id, got)
                    fetchedAt[id] = System.currentTimeMillis()
                    failedAt.remove(id)
                    Log.i(TAG, "$id: ${got.size} games, ${got.count { it.state == State.LIVE }} live")
                    if (before != got) changed()
                } catch (e: Exception) {
                    failedAt[id] = System.currentTimeMillis()
                    Log.w(TAG, "$id failed: ${e.javaClass.simpleName}")
                } finally {
                    inFlight.remove(id)
                }
            }
        }
        // Rows held back by the 2-minute limit go out once it has passed.
        if (rowsPending && !WallClock.within(now, rowsNotifiedAt, ROWS_EVERY_MS)) changed()
    }

    private fun changed() {
        val now = System.currentTimeMillis()
        val rows = !WallClock.within(now, rowsNotifiedAt, ROWS_EVERY_MS)
        if (rows) { rowsNotifiedAt = now; rowsPending = false } else rowsPending = true
        notifyChanged(rows)
    }

    internal fun due(id: String, now: Long): Boolean {
        failedAt[id]?.let { if (WallClock.within(now, it, RETRY_MS)) return false }
        val last = fetchedAt[id] ?: return true
        return !WallClock.within(now, last, interval(games[id].orEmpty(), now))
    }

    internal fun interval(list: List<Game>, now: Long): Long = when {
        list.any { it.state == State.LIVE } -> LIVE_MS
        // A game whose start has passed without ESPN saying it began is about to: keep looking.
        list.any { it.state == State.UPCOMING && it.startMs in 1..(now + 60 * 60_000L) } -> SOON_MS
        else -> IDLE_MS
    }

    private fun fetch(league: League): List<Game> {
        val urls = if (league.groups.isEmpty()) listOf(BASE + league.path + "/scoreboard")
            else league.groups.map { BASE + league.path + "/scoreboard?groups=" + it }
        val seen = HashSet<String>()
        val out = ArrayList<Game>()
        var failure: Exception? = null
        var any = false
        for (url in urls) {
            try {
                open(url).use { input -> parse(input, league.label) }.forEach { if (seen.add(it.id)) out += it }
                any = true
            } catch (e: Exception) {
                failure = e
            }
        }
        // One half failing still shows the other; only both failing is a failure.
        if (!any) throw failure ?: IllegalStateException("no scoreboard")
        return ordered(out)
    }

    private fun open(url: String): InputStream {
        val target = URL(url)
        require(target.protocol == "https" && target.host == HOST) { "unexpected host" }
        val conn = target.openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = false
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        conn.setRequestProperty("User-Agent", "CoreLauncher-Scores/1.0 (Android TV)")
        conn.setRequestProperty("Accept", "application/json")
        val code = conn.responseCode
        if (code != 200) { conn.disconnect(); throw IllegalStateException("HTTP $code") }
        if (conn.contentLengthLong > MAX_BYTES) { conn.disconnect(); throw IllegalStateException("too large") }
        return Capped(conn.inputStream, MAX_BYTES)
    }

    /** Stops reading past [max] bytes: a reply with no length could otherwise be any size. */
    private class Capped(private val inner: InputStream, private val max: Long) : java.io.FilterInputStream(inner) {
        private var count = 0L
        override fun read(): Int = super.read().also { if (it >= 0 && ++count > max) throw IllegalStateException("too large") }
        override fun read(b: ByteArray, off: Int, len: Int): Int =
            super.read(b, off, len).also { if (it > 0) { count += it; if (count > max) throw IllegalStateException("too large") } }
    }

    // ------------------------------------------------------------ ESPN's scoreboard

    /** The events of one ESPN scoreboard reply, reading only what a score card needs. */
    internal fun parse(input: InputStream, leagueLabel: String): List<Game> {
        val out = ArrayList<Game>()
        JsonReader(InputStreamReader(input, Charsets.UTF_8)).use { r ->
            r.beginObject()
            while (r.hasNext()) {
                if (r.nextName() == "events" && r.peek() == JsonToken.BEGIN_ARRAY) {
                    r.beginArray()
                    while (r.hasNext()) readEvent(r, leagueLabel)?.let(out::add)
                    r.endArray()
                } else r.skipValue()
            }
            r.endObject()
        }
        return out
    }

    private class Status(var state: String = "", var detail: String = "", var shortDetail: String = "")

    private fun readEvent(r: JsonReader, leagueLabel: String): Game? {
        if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); return null }
        var id = ""; var date = ""; var name = ""; var shortName = ""
        val status = Status()
        var teams: Pair<Team?, Team?> = null to null
        val networks = LinkedHashSet<String>()
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "id" -> id = str(r)
                "date" -> date = str(r)
                "name" -> name = str(r)
                "shortName" -> shortName = str(r)
                "status" -> readStatus(r, status)
                "competitions" -> {
                    if (r.peek() != JsonToken.BEGIN_ARRAY) { r.skipValue(); continue }
                    r.beginArray()
                    var first = true
                    while (r.hasNext()) {
                        if (first) { teams = readCompetition(r, networks, status); first = false } else r.skipValue()
                    }
                    r.endArray()
                }
                else -> r.skipValue()
            }
        }
        r.endObject()
        if (id.isEmpty()) return null
        // A bowl or playoff slot whose teams aren't known yet ("TBA at TBA") is not a game to show.
        if (placeholder(teams.first) && placeholder(teams.second)) return null
        val state = when (status.state) { "in" -> State.LIVE; "post" -> State.FINAL; else -> State.UPCOMING }
        return Game(
            id = "$leagueLabel/$id",
            league = leagueLabel,
            state = state,
            startMs = time(date),
            detail = status.shortDetail.ifEmpty { status.detail },
            away = teams.first,
            home = teams.second,
            title = shortName.ifEmpty { name },
            networks = networks.toList(),
        )
    }

    private fun readStatus(r: JsonReader, into: Status) {
        if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); return }
        r.beginObject()
        while (r.hasNext()) {
            if (r.nextName() == "type" && r.peek() == JsonToken.BEGIN_OBJECT) {
                r.beginObject()
                while (r.hasNext()) when (r.nextName()) {
                    "state" -> into.state = str(r)
                    "detail" -> into.detail = str(r)
                    "shortDetail" -> into.shortDetail = str(r)
                    else -> r.skipValue()
                }
                r.endObject()
            } else r.skipValue()
        }
        r.endObject()
    }

    /** The first competition: its two teams (away, home), its networks, and its status when the event gave none. */
    private fun readCompetition(r: JsonReader, networks: MutableSet<String>, status: Status): Pair<Team?, Team?> {
        if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); return null to null }
        var away: Team? = null; var home: Team? = null
        val inner = Status()
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "competitors" -> {
                    if (r.peek() != JsonToken.BEGIN_ARRAY) { r.skipValue(); continue }
                    r.beginArray()
                    val unplaced = ArrayList<Team>()
                    while (r.hasNext()) {
                        val (side, team) = readCompetitor(r) ?: continue
                        when (side) { "home" -> home = team; "away" -> away = team; else -> unplaced += team }
                    }
                    r.endArray()
                    // ESPN lists away then home when it does not say.
                    if (away == null && unplaced.isNotEmpty()) away = unplaced.removeAt(0)
                    if (home == null && unplaced.isNotEmpty()) home = unplaced.removeAt(0)
                }
                "broadcasts" -> readArray(r) { readBroadcast(r, networks) }
                "geoBroadcasts" -> readArray(r) { readGeoBroadcast(r, networks) }
                "status" -> readStatus(r, inner)
                else -> r.skipValue()
            }
        }
        r.endObject()
        if (status.state.isEmpty()) { status.state = inner.state; status.detail = inner.detail; status.shortDetail = inner.shortDetail }
        return away to home
    }

    private fun readCompetitor(r: JsonReader): Pair<String, Team>? {
        if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); return null }
        var side = ""; var score: String? = null; var winner = false
        var abbr = ""; var name = ""
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "homeAway" -> side = str(r)
                "score" -> score = if (r.peek() == JsonToken.NULL) { r.nextNull(); null } else if (r.peek() == JsonToken.BEGIN_OBJECT) { r.skipValue(); null } else r.nextString()
                "winner" -> winner = if (r.peek() == JsonToken.BOOLEAN) r.nextBoolean() else { r.skipValue(); false }
                "team", "athlete" -> {
                    if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
                    r.beginObject()
                    while (r.hasNext()) when (r.nextName()) {
                        "abbreviation" -> abbr = str(r)
                        "displayName" -> name = str(r)
                        "shortDisplayName" -> if (name.isEmpty()) name = str(r) else r.skipValue()
                        else -> r.skipValue()
                    }
                    r.endObject()
                }
                else -> r.skipValue()
            }
        }
        r.endObject()
        if (abbr.isEmpty() && name.isEmpty()) return null
        return side to Team(abbr.ifEmpty { name.take(4).uppercase() }, name.ifEmpty { abbr }, score?.takeIf { it.isNotBlank() }, winner)
    }

    private fun readBroadcast(r: JsonReader, into: MutableSet<String>) {
        if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); return }
        r.beginObject()
        while (r.hasNext()) when (r.nextName()) {
            "names" -> readArray(r) { str(r).trim().takeIf { it.isNotEmpty() }?.let(into::add) }
            "station" -> str(r).trim().takeIf { it.isNotEmpty() }?.let(into::add)
            else -> r.skipValue()
        }
        r.endObject()
    }

    private fun readGeoBroadcast(r: JsonReader, into: MutableSet<String>) {
        if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); return }
        r.beginObject()
        while (r.hasNext()) {
            if (r.nextName() == "media" && r.peek() == JsonToken.BEGIN_OBJECT) {
                r.beginObject()
                var short = ""; var long = ""
                while (r.hasNext()) when (r.nextName()) {
                    "shortName" -> short = str(r)
                    "name" -> long = str(r)
                    else -> r.skipValue()
                }
                r.endObject()
                short.ifEmpty { long }.trim().takeIf { it.isNotEmpty() }?.let(into::add)
            } else r.skipValue()
        }
        r.endObject()
    }

    private inline fun readArray(r: JsonReader, each: () -> Unit) {
        if (r.peek() != JsonToken.BEGIN_ARRAY) { r.skipValue(); return }
        r.beginArray()
        while (r.hasNext()) each()
        r.endArray()
    }

    /** A string or number as text; anything else skipped as empty. */
    private fun str(r: JsonReader): String = when (r.peek()) {
        JsonToken.STRING, JsonToken.NUMBER -> r.nextString()
        JsonToken.BOOLEAN -> r.nextBoolean().toString()
        JsonToken.NULL -> { r.nextNull(); "" }
        else -> { r.skipValue(); "" }
    }

    /** ESPN's start time: "2026-12-15T00:00Z", sometimes with seconds. 0 when unreadable. */
    internal fun time(iso: String): Long {
        if (iso.isBlank()) return 0L
        val text = iso.trim().let { if (Regex("""T\d\d:\d\dZ$""").containsMatchIn(it)) it.dropLast(1) + ":00Z" else it }
        return try { java.time.Instant.parse(text).toEpochMilli() } catch (_: Exception) {
            try { java.time.OffsetDateTime.parse(text).toInstant().toEpochMilli() } catch (_: Exception) { 0L }
        }
    }

    // ------------------------------------------------------------ Live TV

    /** "ESPN2", "USA | ESPN 2 FHD", "ESPN2 HD (East)" all to "ESPN2". */
    internal fun channelKey(name: String): String {
        var s = name.uppercase()
        s = s.replace(Regex("""^\s*[A-Z]{2,3}\s*[|:\-]\s*"""), "")
        s = s.replace(Regex("""\((EAST|WEST|E|W|BACKUP|ALT)\)"""), " ")
        s = s.replace(Regex("""\b(FHD|UHD|HD|SD|4K|HEVC|H265|RAW|EAST|WEST|US|USA)\b"""), " ")
        return s.replace(Regex("[^A-Z0-9+]"), "")
    }

    /** The Live TV channel carrying [game]: one whose name, cleaned, is one of the game's networks. */
    fun liveChannel(game: Game, channels: List<LiveTv.Channel>): LiveTv.Channel? {
        val keys = game.networks.map(::channelKey).filter { it.length >= 2 }
        if (keys.isEmpty()) return null
        for (key in keys) channels.firstOrNull { channelKey(it.name) == key }?.let { return it }
        return null
    }

    // ------------------------------------------------------------ Home

    const val CARD_PREFIX = "corescore:"
    fun isCardLink(uri: String?) = uri?.startsWith(CARD_PREFIX) == true
    fun gameForLink(context: Context, uri: String): Game? {
        val id = android.net.Uri.decode(uri.removePrefix(CARD_PREFIX))
        return all(context).firstOrNull { it.id == id }
    }

    /** One row per followed league with games today, from memory: never waits on the network. */
    fun homeChannels(context: Context): List<AppChannel> {
        if (!enabled(context) || !rowsOn(context)) return emptyList()
        refresh(context)
        return leagues(context).mapNotNull { id ->
            val list = shown(context, ordered(current(games[id].orEmpty(), System.currentTimeMillis())).take(ROW_CARDS))
            if (list.isEmpty()) return@mapNotNull null
            val label = league(id)?.label ?: return@mapNotNull null
            AppChannel(rowId(id), context.packageName, context.getString(R.string.scores_row_name, label), list.map { card(context, it) })
        }.take(MAX_ROWS)
    }

    /** A score row's id, as Home's hold-OK sees it. */
    fun isRow(id: Long) = LEAGUES.any { rowId(it.id) == id }

    private fun rowId(leagueId: String) = -1L - (("corescores/$leagueId").hashCode().toLong() and 0x7FFFFFFFL)

    internal fun card(context: Context, g: Game) = WatchItem(
        id = -1L - (("corescore/${g.id}").hashCode().toLong() and 0x7FFFFFFFL),
        title = g.line(),
        season = null, episode = null,
        episodeTitle = subtitle(context, g),
        positionMs = 0, durationMs = 0,
        packageName = null, art = null,
        intentUri = CARD_PREFIX + android.net.Uri.encode(g.id),
        badge = when (g.state) {
            State.LIVE -> context.getString(R.string.widget_live)
            State.FINAL -> context.getString(R.string.scores_final)
            State.UPCOMING -> null
        },
        live = g.state == State.LIVE,
        startMs = if (g.state == State.UPCOMING) g.startMs else 0L,
    )

    /** "2nd 4:12 · ESPN2", "7:30 PM · TNT", "Final". */
    fun subtitle(context: Context, g: Game): String {
        val first = when (g.state) {
            State.UPCOMING -> if (g.startMs > 0) AppFeeds.whenText(context, g.startMs, System.currentTimeMillis()) else g.detail
            else -> g.detail
        }
        return listOfNotNull(first.takeIf { it.isNotBlank() }, g.networks.take(2).joinToString(", ").takeIf { it.isNotBlank() }).joinToString(" · ")
    }

    // ------------------------------------------------------------ the widget

    /** How long the widget shows one game before the next. */
    const val WIDGET_STEP_MS = 6_000L

    /**
     * What the widget shows at [now]: games in progress, one after another; with none,
     * the next to start; with none of those either, the latest results.
     */
    private fun placeholder(t: Team?) = t == null || t.abbr.isBlank() || t.abbr.uppercase() in setOf("TBA", "TBD")

    internal fun widgetGames(all: List<Game>): List<Game> {
        val live = all.filter { it.state == State.LIVE }
        if (live.isNotEmpty()) return live
        val soon = all.filter { it.state == State.UPCOMING }
        if (soon.isNotEmpty()) return soon
        return all.filter { it.state == State.FINAL }
    }

    internal fun widgetIndex(count: Int, now: Long) = if (count <= 0) 0 else ((now / WIDGET_STEP_MS) % count).toInt()

    /** The game the widget shows right now, for OK. */
    fun widgetGame(all: List<Game>, now: Long = System.currentTimeMillis()): Game? {
        val list = widgetGames(all)
        return list.getOrNull(widgetIndex(list.size, now))
    }
}
