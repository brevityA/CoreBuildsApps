package tv.corebuilds.launcher

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/**
 * The film and show lists picked in a home feed app (Stadium Sync's TOP X lists), as rows for Home.
 *
 * The app's `topx` answers with one address, a Stremio add-on's `manifest.json`, whose catalogs are the
 * lists; it is null until the viewer picks some. The app names the server, not Core: a plain GET over
 * https, nothing sent. Home draws only what was saved last time ([rows]); [refresh] fetches, off to the
 * side, so a slow server never holds Home up. The address holds the viewer's choice of lists, so it is
 * neither logged nor saved: only its hash is.
 */
internal object TopLists {
    private const val TAG = "CoreFeeds"
    const val PREFIX = "t:"
    private const val MAX_LISTS = 24
    private const val MAX_TITLES = 20
    private const val MAX_BYTES = 1L shl 20
    private const val LIST_MS = 60 * 60_000L
    private const val MANIFEST_MS = 12 * 60 * 60_000L
    private const val RETRY_MS = 5 * 60_000L

    /** One list. [at] is when its [titles] were fetched, 0 for never. */
    data class Shelf(val type: String, val id: String, val name: String, val at: Long = 0L, val titles: List<Title> = emptyList()) {
        val key: String get() = "$PREFIX$type/$id"
    }

    /** [cover]: the picture is finished art with the title on it, so the card draws none over it. */
    data class Title(val type: String, val id: String, val name: String, val year: String?, val art: String?, val cover: Boolean,
        /** The plain picture without a title on it and the tall poster, where they are not [art] already; and what else the list says: for Show art. */
        val wide: String? = null, val tall: String? = null, val facts: ShowFacts? = null)

    data class Saved(val source: String, val at: Long, val shelves: List<Shelf>)

    // ------------------------------------------------------------ what Home shows

    /** The lists saved for an app; none when it no longer shares any. Disk and binder work. */
    fun shelves(context: Context, authority: String): List<Shelf> =
        if (manifestUrl(context, authority) == null) emptyList() else saved(context, authority)?.shelves.orEmpty()

    fun card(source: AppFeeds.Source, shelf: Shelf, t: Title): WatchItem = WatchItem(
        id = AppFeeds.rowId(source.authority, "\u0000top\u0000${shelf.key}\u0000${t.id}"),
        title = t.name, season = null, episode = null, episodeTitle = t.year,
        positionMs = 0, durationMs = 0,
        packageName = source.packageName,
        art = t.art,
        intentUri = open(source.packageName, t),
        cover = t.cover,
        wide = t.wide, tall = t.tall, facts = t.facts, scene = true,
    )

    /** The title's page in the app: the same address its own Continue watching entries carry. */
    internal fun open(packageName: String, t: Title): String =
        Intent().setClassName(packageName, "com.sportio.tv.MainActivity")
            .putExtra("deeplink_title", JSONObject().put("type", t.type).put("id", t.id).put("name", t.name).toString())
            .toUri(Intent.URI_INTENT_SCHEME)

    // ------------------------------------------------------------ fetching

    /** When each app's lists last failed, so a server that is down is not asked on every return to Home. */
    private val failed = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val busy = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * Fetches what is out of date: the list names, and the titles of the rows in [picked]. True when
     * something changed. Network: never on Home's own loader. [force] is the picker, which wants the
     * names now but still leaves titles an hour old alone.
     */
    fun refresh(context: Context, authority: String, picked: Set<String>, force: Boolean = false, now: Long = System.currentTimeMillis()): Boolean {
        val wanted = picked.filterTo(HashSet()) { it.startsWith(PREFIX) }
        if (wanted.isEmpty() && !force) return false
        val url = manifestUrl(context, authority) ?: return false
        if (!force && now - (failed[authority] ?: 0L) in 0 until RETRY_MS) return false
        if (!busy.add(authority)) return false
        return try {
            val old = saved(context, authority)
            val hash = hash(url)
            val fresh = old != null && old.source == hash && now - old.at in 0 until MANIFEST_MS
            val names = if (fresh) old!!.shelves else parseManifest(fetch(url)).map { s ->
                // A list picked again, or kept while others changed, keeps the titles it had.
                old?.shelves?.firstOrNull { it.key == s.key }?.let { s.copy(at = it.at, titles = it.titles) } ?: s
            }
            var trouble = false
            val next = names.map { s ->
                if (s.key !in wanted || now - s.at in 0 until LIST_MS) s
                else try {
                    s.copy(at = now, titles = parseCatalog(fetch(catalogUrl(url, s))))
                } catch (e: Exception) {
                    // Yesterday's list is better than none.
                    trouble = true
                    Log.w(TAG, "a top list is unreadable: ${e.javaClass.simpleName}")
                    s
                }
            }
            if (trouble) failed[authority] = now else failed.remove(authority)
            save(context, authority, Saved(hash, if (fresh) old!!.at else now, next))
            old == null || old.shelves.map { it.copy(at = 0L) } != next.map { it.copy(at = 0L) }
        } catch (e: Exception) {
            failed[authority] = now
            Log.w(TAG, "top lists unreadable: ${e.javaClass.simpleName}")
            false
        } finally {
            busy.remove(authority)
        }
    }

    /** The app's manifest address, https only; null when it has no lists, is older, or has not let Core read them. */
    internal fun manifestUrl(context: Context, authority: String): String? =
        FeedLive.read(context, authority, "topx", null) { c ->
            val i = c.getColumnIndex("manifest_url")
            if (i < 0 || c.isNull(i)) null else c.getString(i)?.trim()
        }?.firstOrNull()?.takeIf { it.startsWith("https://") && it.substringBefore('?').endsWith("/manifest.json") }

    internal fun catalogUrl(manifest: String, s: Shelf): String =
        manifest.substringBefore('?').removeSuffix("/manifest.json") + "/catalog/" + Uri.encode(s.type) + "/" + Uri.encode(s.id) + ".json"

    /** Tests stand in for the server here. */
    internal var fetch: (String) -> String = ::download

    internal fun download(url: String): String {
        val target = URL(url)
        require(target.protocol == "https") { "https only" }
        val conn = target.openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 12000
        conn.setRequestProperty("User-Agent", "CoreLauncher-Lists/1.0 (Android TV)")
        conn.setRequestProperty("Accept", "application/json")
        return try {
            check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
            String(Updates.readBounded(conn, MAX_BYTES), Charsets.UTF_8)
        } finally {
            conn.disconnect()
        }
    }

    // ------------------------------------------------------------ reading

    internal fun parseManifest(json: String): List<Shelf> {
        val list = JSONObject(json).optJSONArray("catalogs") ?: return emptyList()
        return list.objects().mapNotNull { c ->
            // A list that must be told something first (a search, a genre) is no row.
            if (c.optJSONArray("extra")?.objects().orEmpty().any { it.optBoolean("isRequired") }) return@mapNotNull null
            val type = c.text("type") ?: return@mapNotNull null
            val id = c.text("id") ?: return@mapNotNull null
            Shelf(type, id, c.text("name") ?: id)
        }.distinctBy { it.key }.take(MAX_LISTS)
    }

    internal fun parseCatalog(json: String): List<Title> {
        val metas = JSONObject(json).optJSONArray("metas") ?: throw IllegalStateException("no list")
        return metas.objects().mapNotNull { m ->
            val id = m.text("id") ?: return@mapNotNull null
            val name = m.text("name") ?: return@mapNotNull null
            // Cards are wide: the wide cover, else the poster when it is wide, else the plain backdrop with
            // the title drawn over it. A tall poster is the last resort.
            val poster = m.link("poster")
            val wide = m.link("landscapePoster") ?: poster?.takeIf { m.text("posterShape") == "landscape" }
            val plain = m.link("background")
            val art = wide ?: plain ?: poster
            val year = m.text("releaseInfo")?.take(12)
            Title(m.text("type") ?: "movie", id, name, year, art, cover = wide != null,
                wide = plain?.takeIf { it != art },
                // Stremio's own rule: a poster is tall unless its shape says otherwise.
                tall = poster?.takeIf { (m.text("posterShape") ?: "poster") == "poster" },
                facts = ShowFacts.ofList(year, m.words("genres"), m.text("imdbRating"), m.text("runtime"), m.text("description", 400)))
        }.distinctBy { it.id }.take(MAX_TITLES)
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
    private fun JSONObject.text(key: String, most: Int = 200): String? = if (isNull(key)) null else optString(key).trim().take(most).takeIf { it.isNotEmpty() }
    private fun JSONObject.words(key: String): List<String> = optJSONArray(key)?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) } }.orEmpty()
    private fun JSONObject.link(key: String): String? =
        if (isNull(key)) null else optString(key).trim().takeIf { it.length < 2000 && (it.startsWith("https://") || it.startsWith("http://")) }

    // ------------------------------------------------------------ the saved copy

    private fun file(context: Context, authority: String) = File(context.cacheDir, "toplists-${hash(authority)}.json")
    private fun hash(text: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    internal fun saved(context: Context, authority: String): Saved? = try {
        file(context, authority).takeIf { it.exists() }?.let { f ->
            val o = JSONObject(f.readText())
            Saved(o.getString("source"), o.getLong("at"), o.getJSONArray("shelves").objects().map { s ->
                Shelf(s.getString("type"), s.getString("id"), s.getString("name"), s.getLong("at"), s.getJSONArray("titles").objects().map { t ->
                    Title(t.getString("type"), t.getString("id"), t.getString("name"), t.text("year"), t.link("art"), t.getBoolean("cover"),
                        t.link("wide"), t.link("tall"), t.optJSONObject("facts")?.let { f ->
                            ShowFacts(f.text("year"), f.words("genres"), f.text("rating"), f.text("story", 400), f.optInt("minutes").takeIf { it > 0 })
                        })
                })
            })
        }
    } catch (_: Exception) {
        null
    }

    private fun save(context: Context, authority: String, s: Saved) {
        val o = JSONObject().put("source", s.source).put("at", s.at).put("shelves", JSONArray(s.shelves.map { c ->
            JSONObject().put("type", c.type).put("id", c.id).put("name", c.name).put("at", c.at).put("titles", JSONArray(c.titles.map { t ->
                JSONObject().put("type", t.type).put("id", t.id).put("name", t.name).put("year", t.year).put("art", t.art).put("cover", t.cover)
                    .put("wide", t.wide).put("tall", t.tall)
                    .put("facts", t.facts?.let { f -> JSONObject().put("year", f.year).put("genres", JSONArray(f.genres)).put("rating", f.rating).put("story", f.story).put("minutes", f.minutes) })
            }))
        }))
        val to = file(context, authority)
        val part = File(to.path + ".part")
        part.writeText(o.toString())
        // Whole or not at all: a half-written list would be read on the next start.
        if (!part.renameTo(to)) part.delete()
    }

    /** For tests: as after a restart, but with the saved copy gone too. */
    internal fun forget(context: Context, authority: String) { failed.clear(); file(context, authority).delete() }
}
