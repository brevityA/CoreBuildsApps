package dev.corebuilds.line

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * What the Home feed needs from Core Line's page (lib/home-feed.mjs buildFeedConfig): the
 * leagues and favourite teams chosen there, the broadcaster alias table, and which playlist
 * channel carries each network. Handed over through the bridge whenever it changes and kept
 * here, so the feed works while the page is closed.
 *
 * Before the page has sent anything (Core Line installed, never opened) the feed uses
 * Core Line's out-of-the-box leagues and names broadcasters as ESPN does.
 */
class HomeFeedConfig(
    val leagues: List<League>,
    val favorites: List<String>,
    private val aliases: Map<String, String>,
    private val tiers: Set<String>,
    /** Network (as [normalize] names it) to the playlist channel Core Line picks for it. */
    val channels: Map<String, String>,
) {
    /** A league to read: its ESPN scoreboard path, and the groups asked for apart (college football's two halves). */
    data class League(val id: String, val label: String, val espn: String, val groups: List<String> = emptyList())

    /**
     * A broadcaster's name the way Core Line's page names it: lib/channels.mjs normalizeChannel,
     * with the alias table the page sent. tests/fixtures/channel-names.json holds the page's
     * answers; HomeFeedConfigTest checks these match.
     */
    fun normalize(raw: String): String {
        if (raw.isBlank()) return ""
        val key = raw.trim().lowercase(Locale.ROOT).replace(PUNCT, " ").replace(SPACES, " ")
        aliases[key]?.let { return it }
        val compact = key.replace(SPACES, "")
        aliases[compact]?.let { return it }
        TIER.find(key)?.let { m -> val base = m.groupValues[1].trim(); if (base in tiers) aliases[base]?.let { return it } }
        TSN.find(key)?.let { return "TSN${it.groupValues[1]}" }
        SN.find(key)?.let { return "SN ${it.groupValues[1]}" }
        return raw.trim().uppercase(Locale.ROOT).replace(SPACES, " ")
    }

    /**
     * The name to show for a game's networks: the viewer's own channel when the playlist has
     * one, else the first network as ESPN spells it ("Peacock", not the matcher's "PEACOCK").
     */
    fun channelFor(networks: List<String>): String? {
        val named = networks.map { it.trim() }.filter { it.isNotEmpty() }
        return named.firstNotNullOfOrNull { channels[normalize(it)] } ?: named.firstOrNull()
    }

    companion object {
        const val VERSION = 1
        private const val PREFS = "home_feed"
        private const val KEY = "config"
        /** Far past any real config (about 40 KB with a big playlist): refuse anything bigger. */
        const val MAX_JSON = 256 * 1024

        private val PUNCT = Regex("[_./]+")
        private val SPACES = Regex("\\s+")
        private val TIER = Regex("^(.+?)\\s*\\d+$")
        private val TSN = Regex("^tsn\\s*([1-5])$")
        private val SN = Regex("^(?:sn|sportsnet)\\s*([1-5])$")
        /** An ESPN path segment pair, "hockey/nhl" or "soccer/eng.1": nothing that could point elsewhere. */
        private val ESPN_PATH = Regex("^[a-z0-9-]+/[a-z0-9.-]+$")
        private val GROUP = Regex("^[0-9]{1,4}$")

        /** Core Line's out-of-the-box leagues (lib/scoreboard.mjs DEFAULT_LEAGUES), in its order. */
        val DEFAULT_LEAGUES = listOf(
            League("mlb", "MLB", "baseball/mlb"),
            League("nfl", "NFL", "football/nfl"),
            League("ncaaf", "NCAAF", "football/college-football", listOf("80", "81")),
            League("nba", "NBA", "basketball/nba"),
            League("ncaab", "NCAAB", "basketball/mens-college-basketball"),
            League("nhl", "NHL", "hockey/nhl"),
            League("epl", "EPL", "soccer/eng.1"),
            League("mls", "MLS", "soccer/usa.1"),
            League("wnba", "WNBA", "basketball/wnba"),
        )

        val DEFAULT = HomeFeedConfig(DEFAULT_LEAGUES, emptyList(), emptyMap(), emptySet(), emptyMap())

        /**
         * The page's JSON, or null when it is not one this version can read. Unknown fields are
         * ignored, so a newer page still works; bad entries are dropped one by one.
         */
        fun parse(text: String?): HomeFeedConfig? {
            if (text.isNullOrBlank() || text.length > MAX_JSON) return null
            val o = try { JSONObject(text) } catch (_: Exception) { return null }
            if (o.optInt("v", 0) < VERSION) return null
            val leagues = o.optJSONArray("leagues").objects().mapNotNull { l ->
                val id = l.optString("id").take(16)
                val espn = l.optString("espn")
                if (id.isEmpty() || !ESPN_PATH.matches(espn)) return@mapNotNull null
                League(id, l.optString("label").ifEmpty { id.uppercase(Locale.ROOT) }.take(16), espn,
                    l.optJSONArray("groups").strings().filter { GROUP.matches(it) }.take(4))
            }.distinctBy { it.id }.take(24)
            val favorites = o.optJSONArray("favorites").strings().map { it.trim().uppercase(Locale.ROOT) }.filter { it.isNotEmpty() }.take(50)
            val aliases = LinkedHashMap<String, String>()
            o.optJSONArray("aliases")?.let { a ->
                for (i in 0 until minOf(a.length(), 2000)) {
                    val pair = a.optJSONArray(i) ?: continue
                    val k = pair.optString(0); val v = pair.optString(1)
                    if (k.isNotEmpty() && v.isNotEmpty()) aliases[k] = v
                }
            }
            val tiers = o.optJSONArray("tiers").strings().toSet()
            val channels = LinkedHashMap<String, String>()
            o.optJSONObject("channels")?.let { c ->
                for (k in c.keys()) {
                    if (channels.size >= 400) break
                    val v = c.optString(k)
                    // Names only: a value that looks like a link is not one the page would send.
                    if (k.isNotEmpty() && v.isNotEmpty() && "://" !in v) channels[k.take(48)] = v.take(80)
                }
            }
            return HomeFeedConfig(leagues, favorites, aliases, tiers, channels)
        }

        fun load(context: Context): HomeFeedConfig =
            parse(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)) ?: DEFAULT

        /** Keep what the page sent; false (and nothing kept) when it cannot be read. */
        fun save(context: Context, text: String?): Boolean {
            if (parse(text) == null) return false
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, text).apply()
            return true
        }

        private fun JSONArray?.objects(): List<JSONObject> =
            if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

        private fun JSONArray?.strings(): List<String> =
            if (this == null) emptyList() else (0 until length()).mapNotNull { i -> optString(i).takeIf { it.isNotEmpty() } }
    }
}
