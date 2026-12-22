package dev.corebuilds.line

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.TimeZone

/**
 * ESPN's public scoreboard, read on the Android side for the Home feed, so the feed is fresh
 * while Core Line's page is closed. The page reads the same replies in lib/scoreboard.mjs and
 * the Core Builds Launcher in Scores.kt; tests/fixtures/espn-scoreboard.json is the reply all
 * three must read alike (EspnFeedTest, the launcher's SharedFixturesTest, home-feed.test.mjs).
 */
object EspnFeed {
    const val HOST = "site.api.espn.com"
    private const val BASE = "https://$HOST/apis/site/v2/sports/"
    private const val TIMEOUT_MS = 12_000
    /** The page's feed cap: a reply past it is not a scoreboard. */
    private const val MAX_BYTES = 2 * 1024 * 1024

    enum class State { LIVE, UPCOMING, FINAL }

    data class Team(val abbr: String, val name: String, val score: String?)

    data class Game(
        /** ESPN's own event id. */
        val id: String,
        val leagueId: String,
        val league: String,
        val state: State,
        val startMs: Long,
        val detail: String,
        val away: Team?,
        val home: Team?,
        val title: String,
        /** As ESPN wrote them; [HomeFeedConfig.normalize] names them. */
        val networks: List<String>,
    )

    /**
     * The scoreboard URLs for [league]: ESPN's default day, which keeps last night's late results
     * until morning, and the next US Eastern day, so a game starting within [HomeFeed.AHEAD_MS]
     * after midnight is there too. ESPN refuses a date range, so each day is its own request.
     */
    internal fun urls(league: HomeFeedConfig.League, now: Long): List<String> {
        val tomorrow = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("America/New_York") }
            .format(java.util.Date(now + HomeFeed.AHEAD_MS))
        val base = "$BASE${league.espn}/scoreboard"
        val queries = if (league.groups.isEmpty()) listOf("") else league.groups.map { "groups=$it" }
        return queries.flatMap { q ->
            listOf(if (q.isEmpty()) base else "$base?$q", "$base?" + (if (q.isEmpty()) "" else "$q&") + "dates=$tomorrow")
        }
    }

    /** One league's games: each group and day asked for apart, merged by game. Only every request failing is a failure. */
    fun fetch(league: HomeFeedConfig.League, now: Long = System.currentTimeMillis()): List<Game> {
        val urls = urls(league, now)
        val seen = HashSet<String>()
        val out = ArrayList<Game>()
        var failure: Exception? = null
        var any = false
        for (url in urls) {
            try {
                parse(download(url), league.id, league.label).forEach { if (seen.add(it.id)) out += it }
                any = true
            } catch (e: Exception) {
                failure = e
            }
        }
        if (!any) throw failure ?: IllegalStateException("no scoreboard")
        return out
    }

    private fun download(url: String): String {
        val target = URL(url)
        require(target.protocol == "https" && target.host == HOST) { "unexpected host" }
        val conn = target.openConnection() as HttpURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.setRequestProperty("User-Agent", "CoreLine-HomeFeed/1.0 (Android)")
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            if (code != 200) throw IllegalStateException("HTTP $code")
            if (conn.contentLengthLong > MAX_BYTES) throw IllegalStateException("too large")
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_BYTES) throw IllegalStateException("too large")
                }
            }
            return out.toString("UTF-8")
        } finally {
            conn.disconnect()
        }
    }

    /** The events of one scoreboard reply. A malformed event is skipped, not the whole reply. */
    fun parse(text: String, leagueId: String, leagueLabel: String): List<Game> {
        val events = JSONObject(text).optJSONArray("events") ?: return emptyList()
        val out = ArrayList<Game>()
        for (i in 0 until events.length()) {
            val ev = events.optJSONObject(i) ?: continue
            try { readEvent(ev, leagueId, leagueLabel)?.let(out::add) } catch (_: Exception) { }
        }
        return out
    }

    private fun readEvent(ev: JSONObject, leagueId: String, leagueLabel: String): Game? {
        val id = ev.optString("id")
        if (id.isEmpty()) return null
        val comp = ev.optJSONArray("competitions")?.optJSONObject(0) ?: JSONObject()
        val type = ev.optJSONObject("status")?.optJSONObject("type") ?: comp.optJSONObject("status")?.optJSONObject("type")
        val competitors = comp.optJSONArray("competitors").objects()
        var home = competitors.firstOrNull { it.optString("homeAway") == "home" }
        var away = competitors.firstOrNull { it.optString("homeAway") == "away" }
        // ESPN lists away then home when it does not say (lib/scoreboard.mjs reads it the same).
        if (home == null) home = competitors.getOrNull(1)
        if (away == null) away = competitors.getOrNull(0)
        val awayTeam = away?.let(::team)
        val homeTeam = home?.let(::team)
        // A bowl or playoff slot whose teams aren't known yet ("TBA at TBA") is not a game to show.
        if (placeholder(awayTeam) && placeholder(homeTeam)) return null
        val state = when (type?.optString("state")) { "in" -> State.LIVE; "post" -> State.FINAL; else -> State.UPCOMING }
        return Game(
            id = id,
            leagueId = leagueId,
            league = leagueLabel,
            state = state,
            startMs = time(ev.optString("date")),
            detail = type?.optString("shortDetail").orEmpty().ifEmpty { type?.optString("detail").orEmpty() },
            away = awayTeam,
            home = homeTeam,
            title = ev.optString("shortName").ifEmpty { ev.optString("name") },
            networks = networks(comp),
        )
    }

    private fun team(c: JSONObject): Team? {
        val t = c.optJSONObject("team") ?: c.optJSONObject("athlete") ?: JSONObject()
        val abbr = t.optString("abbreviation")
        val name = t.optString("displayName").ifEmpty { t.optString("shortDisplayName") }
        if (abbr.isEmpty() && name.isEmpty()) return null
        val score = when (val s = c.opt("score")) {
            is String -> s
            is Number -> s.toString()
            else -> null
        }?.takeIf { it.isNotBlank() }
        return Team(abbr.ifEmpty { name.take(4).uppercase() }, name.ifEmpty { abbr }, score)
    }

    private fun placeholder(t: Team?) = t == null || t.abbr.isBlank() || t.abbr.uppercase() in setOf("TBA", "TBD")

    /** Broadcast names then geo broadcasts, in ESPN's order, once each. */
    private fun networks(comp: JSONObject): List<String> {
        val out = LinkedHashSet<String>()
        for (b in comp.optJSONArray("broadcasts").objects()) {
            b.optJSONArray("names")?.let { names -> for (i in 0 until names.length()) names.optString(i).trim().takeIf { it.isNotEmpty() }?.let(out::add) }
            b.optString("station").trim().takeIf { it.isNotEmpty() }?.let(out::add)
        }
        for (b in comp.optJSONArray("geoBroadcasts").objects()) {
            val media = b.optJSONObject("media")
            val name = media?.optString("shortName").orEmpty().ifEmpty { media?.optString("name").orEmpty() }.ifEmpty { b.optString("station") }
            name.trim().takeIf { it.isNotEmpty() }?.let(out::add)
        }
        return out.toList()
    }

    private val ISO = Regex("""^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2})(?:\.\d+)?)?(Z|[+-]\d{2}:?\d{2})?$""")

    /** ESPN's start time ("2026-12-20T00:00Z", sometimes with seconds or an offset) in UTC ms; 0 when unreadable. */
    fun time(iso: String): Long {
        val m = ISO.matchEntire(iso.trim()) ?: return 0L
        val g = m.groupValues
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].ifEmpty { "0" }.toInt())
        }
        var ms = cal.timeInMillis
        val zone = g[7]
        if (zone.isNotEmpty() && zone != "Z") {
            val digits = zone.substring(1).replace(":", "")
            val offset = (digits.substring(0, 2).toInt() * 60 + digits.substring(2, 4).toInt()) * 60_000L
            ms -= if (zone[0] == '+') offset else -offset
        }
        return ms
    }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
}
