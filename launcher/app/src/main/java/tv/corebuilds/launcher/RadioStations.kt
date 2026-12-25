package tv.corebuilds.launcher

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/**
 * The radio stations the user keeps on Home, played by Stadium Sync's radio (3.127 and later). The app
 * takes a station's stream in the link but shares no list of its own, so the list is Core's: found by
 * name in Radio Browser, the public directory, or typed in. Kept with the other row settings, so backup
 * and Undo cover it.
 */
internal object RadioStations {
    const val KEY = "radio"
    const val HOST = "all.api.radio-browser.info"
    private const val BASE = "https://all.api.radio-browser.info/json/stations/search"
    const val MAX = 20
    private const val MAX_BYTES = 1L shl 20
    private const val PREFS = "feed_filters"
    private const val LIST = "radio_stations"

    /** [number] is the station's own steady negative number: the app tells stations apart by it, and keeps playing when it is given the one it has. */
    data class Station(val number: Long, val name: String, val url: String, val logo: String?)
    /** One of Radio Browser's answers, [about] being where it is and its quality. */
    data class Found(val name: String, val url: String, val logo: String?, val about: String)

    /** Whether this app can play a station: it opens the radio link. */
    fun playedBy(context: Context, packageName: String): Boolean =
        context.packageManager.resolveActivity(Intent(Intent.ACTION_VIEW, Uri.parse("sportio://radio")).setPackage(packageName), 0) != null

    fun all(context: Context): List<Station> = try {
        val a = JSONArray(prefs(context).getString(LIST, null) ?: "[]")
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { o ->
            Station(o.getLong("n"), o.getString("name"), o.getString("url"), o.optString("logo").takeIf { it.isNotEmpty() })
        }
    } catch (_: Exception) {
        emptyList()
    }

    /** Adds a station; false when the list is full or the address is not a stream's. One already kept is not added twice. */
    fun add(context: Context, name: String, url: String, logo: String?): Boolean {
        val stream = stream(url) ?: return false
        val now = all(context)
        if (now.any { it.url == stream }) return true
        if (now.size >= MAX) return false
        save(context, now + Station(number(stream), name.trim().take(60).ifEmpty { Uri.parse(stream).host ?: stream }, stream, logo?.takeIf { it.startsWith("https://") }))
        return true
    }

    /** From the address, not counted: a count begun again (Core reinstalled) would give a new station an old one's number. */
    private fun number(stream: String): Long = -1_000_000L - java.util.zip.CRC32().apply { update(stream.toByteArray()) }.value % 1_000_000_000L

    fun remove(context: Context, number: Long) = save(context, all(context).filter { it.number != number })
    fun first(context: Context, number: Long) = save(context, all(context).sortedByDescending { it.number == number })

    /** An address as a stream's: http or https, said in full, with a host. Null when it is not. */
    internal fun stream(raw: String): String? {
        val url = raw.trim()
        if (url.any { it.isWhitespace() }) return null
        val uri = Uri.parse(url)
        return url.takeIf { (uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) && uri.host?.contains('.') == true }
    }

    internal fun link(s: Station): String = Uri.Builder().scheme("sportio").authority("radio")
        .appendQueryParameter("channel", s.number.toString())
        .appendQueryParameter("url", s.url)
        .appendQueryParameter("name", s.name)
        .apply { s.logo?.let { appendQueryParameter("logo", it) } }
        .build().toString()

    /** The row: each station, then the app's own radio page. */
    fun cards(context: Context, source: AppFeeds.Source, opts: FeedFilters.Options): List<WatchItem> {
        val list = all(context).let { l -> if (opts.leagueOrder == FeedFilters.LeagueOrder.NAME) l.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }) else l }
        return list.take(opts.maxCards).map { card(source, it.number.toString(), it.name, it.logo, link(it)) } +
            card(source, "open", context.getString(R.string.radio_open), null, "sportio://radio")
    }

    private fun card(source: AppFeeds.Source, id: String, name: String, logo: String?, link: String) = WatchItem(
        id = AppFeeds.rowId(source.authority, "\u0000radio\u0000$id"), title = name,
        season = null, episode = null, episodeTitle = null, positionMs = 0, durationMs = 0,
        packageName = source.packageName, art = logo, intentUri = AppFeeds.launchUri(link, source.packageName), logo = true,
    )

    // ------------------------------------------------------------ Radio Browser

    /** Stations named like [query], the most played first. Network; throws when the directory can't be reached. */
    fun search(query: String): List<Found> {
        val target = URL("$BASE?limit=40&hidebroken=true&order=clickcount&reverse=true&name=" + Uri.encode(query.trim().take(60)))
        require(target.protocol == "https" && target.host == HOST) { "unexpected host" }
        val conn = target.openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 8000
        conn.readTimeout = 12000
        conn.setRequestProperty("User-Agent", "CoreLauncher-Radio/1.0 (Android TV)")
        conn.setRequestProperty("Accept", "application/json")
        return try {
            check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
            parse(String(Updates.readBounded(conn, MAX_BYTES), Charsets.UTF_8))
        } finally {
            conn.disconnect()
        }
    }

    internal fun parse(json: String): List<Found> {
        val a = JSONArray(json)
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { o ->
            val name = o.optString("name").trim().take(60).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val url = (stream(o.optString("url_resolved")) ?: stream(o.optString("url"))) ?: return@mapNotNull null
            val rate = o.optInt("bitrate")
            Found(name, url, o.optString("favicon").trim().takeIf { it.startsWith("https://") },
                listOfNotNull(o.optString("countrycode").takeIf { it.isNotBlank() }, o.optString("codec").takeIf { it.isNotBlank() && it != "UNKNOWN" },
                    if (rate > 0) "$rate kbps" else null).joinToString(" \u00B7 "))
        }.distinctBy { it.url }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun save(context: Context, list: List<Station>) {
        val a = JSONArray(list.map { JSONObject().put("n", it.number).put("name", it.name).put("url", it.url).put("logo", it.logo ?: "") })
        prefs(context).edit().apply { if (list.isEmpty()) remove(LIST) else putString(LIST, a.toString()) }.apply()
    }
}
