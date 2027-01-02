package tv.corebuilds.launcher

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.JsonReader
import android.util.JsonToken
import android.util.Log
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream

/**
 * Live TV inside Core: a provider's channels and guide, from an Xtream Codes login or an
 * M3U playlist (with an XMLTV guide). Core shows the guide and hands the stream to the
 * player the user picks (Stadium Sync, VLC, …); it plays nothing itself.
 *
 * The login stays in Core's private preferences ("live_tv"), which the settings backup
 * file does not include. Stream links carry the password, so none is ever logged.
 */
internal object LiveTv {
    private const val TAG = "CoreLive"
    private const val PREFS = "live_tv"
    const val ALL = "\u0000all"
    const val FAVOURITES = "\u0000fav"
    const val RECENT = "\u0000recent"
    const val SEARCH = "\u0000search"

    /** Lineups older than this are read again when the guide opens or Home loads. */
    const val LINEUP_STALE_MS = 12 * 60 * 60_000L
    /** An M3U source's XMLTV guide is read again after this. */
    const val GUIDE_STALE_MS = 6 * 60 * 60_000L
    /** An Xtream channel's short guide is asked for again after this. */
    private const val SHORT_EPG_TTL_MS = 15 * 60_000L
    private const val MAX_RECENT = 20
    const val MAX_HOME_ROWS = 4

    enum class Kind { XTREAM, M3U }

    data class Source(
        val kind: Kind = Kind.XTREAM,
        val server: String = "",
        val user: String = "",
        val pass: String = "",
        val playlist: String = "",
        val guide: String = "",
    ) {
        val configured: Boolean
            get() = if (kind == Kind.XTREAM) server.isNotBlank() && user.isNotBlank() && pass.isNotBlank() else playlist.isNotBlank()
    }

    data class Category(val id: String, val name: String)

    data class Channel(
        /** Xtream stream_id, or for M3U the stream link's hash: stable across refreshes. */
        val id: String,
        val number: Int,
        val name: String,
        val categoryId: String,
        val logo: String,
        /** The guide's channel id (tvg-id / epg_channel_id); empty when the provider gives none. */
        val epgId: String,
        val url: String,
        /** Days of past programmes the provider keeps to watch again (Xtream tv_archive); 0 for none. */
        val archiveDays: Int = 0,
    )

    data class Programme(val start: Long, val stop: Long, val title: String, val desc: String) {
        fun on(now: Long) = now in start until stop
    }

    /** [zone]: the Xtream server's time zone (its catch-up links name local times); empty when it gave none. */
    class Lineup(val categories: List<Category>, val channels: List<Channel>, val fetchedAt: Long, val zone: String = "") {
        private val byCategory: Map<String, List<Channel>> by lazy { channels.groupBy { it.categoryId } }
        private val byId: Map<String, Channel> by lazy { channels.associateBy { it.id } }
        fun inCategory(id: String): List<Channel> = if (id == ALL) channels else byCategory[id].orEmpty()
        fun channel(id: String): Channel? = byId[id]
        fun count(id: String): Int = if (id == ALL) channels.size else byCategory[id]?.size ?: 0
    }

    sealed class Status {
        object Idle : Status()
        object Loading : Status()
        data class Ready(val channels: Int, val categories: Int, val at: Long) : Status()
        data class Failed(val why: String) : Status()
    }

    class LiveError(message: String) : Exception(message)

    @Volatile var status: Status = Status.Idle
        private set

    /** Told on the main thread when the lineup or a guide changes (Home reloads its Live rows). */
    val listeners = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()

    private val io = Executors.newSingleThreadExecutor()
    private val epgIo = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var lineup: Lineup? = null
    /** Programmes by channel id: an M3U source's whole guide, or the Xtream short guides asked for so far. */
    private val guide = java.util.concurrent.ConcurrentHashMap<String, List<Programme>>()
    private val shortEpgAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val shortEpgAsked = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun dir(context: Context) = File(context.filesDir, "live").apply { mkdirs() }

    // ------------------------------------------------------------ source

    fun source(context: Context): Source {
        val p = prefs(context)
        return Source(
            kind = runCatching { Kind.valueOf(p.getString("kind", null) ?: "XTREAM") }.getOrDefault(Kind.XTREAM),
            server = p.getString("server", "").orEmpty(),
            user = p.getString("user", "").orEmpty(),
            pass = p.getString("pass", "").orEmpty(),
            playlist = p.getString("playlist", "").orEmpty(),
            guide = p.getString("guide", "").orEmpty(),
        )
    }

    /** Saves [next]; a different provider drops the old lineup and guide. */
    fun saveSource(context: Context, next: Source) {
        val before = source(context)
        // A pasted Xtream M3U link (get.php?username=…&password=…) is an Xtream login: use the API.
        val asXtream = if (next.kind == Kind.M3U) xtreamFromLink(next.playlist)?.let { next.copy(kind = Kind.XTREAM, server = it.server, user = it.user, pass = it.pass, playlist = "") } else null
        val s = asXtream ?: next
        prefs(context).edit()
            .putString("kind", s.kind.name)
            .putString("server", s.server.trim())
            .putString("user", s.user.trim())
            .putString("pass", s.pass)
            .putString("playlist", s.playlist.trim())
            .putString("guide", s.guide.trim())
            .apply()
        if (s != before) forget(context)
    }

    /** Removes the login, lineup and guide. Favourites and Home rows go too: they belong to that provider. */
    fun remove(context: Context) {
        prefs(context).edit().clear().apply()
        forget(context)
        status = Status.Idle
        notifyChanged()
    }

    private fun forget(context: Context) {
        lineup = null
        guide.clear(); shortEpgAt.clear()
        dir(context).listFiles()?.forEach { it.delete() }
        prefs(context).edit().remove("fetched").remove("guide_fetched").remove("tvg_url").remove("favourites").remove("recent").remove("home_rows").remove(LiveReminders.KEY).apply()
        archive.clear(); archiveAt.clear()
        LiveReminders.arm(context)
    }

    data class XtreamLogin(val server: String, val user: String, val pass: String)

    /** An Xtream M3U link's server and login, or null for any other link. */
    fun xtreamFromLink(link: String): XtreamLogin? {
        val uri = try { URI(link.trim()) } catch (_: Exception) { return null }
        val path = uri.path.orEmpty()
        if (!(path.endsWith("/get.php") || path.endsWith("/player_api.php"))) return null
        val q = uri.rawQuery?.split('&')?.mapNotNull { kv ->
            val i = kv.indexOf('=')
            if (i <= 0) null else kv.substring(0, i) to java.net.URLDecoder.decode(kv.substring(i + 1), "UTF-8")
        }?.toMap().orEmpty()
        val user = q["username"]?.takeIf { it.isNotBlank() } ?: return null
        val pass = q["password"]?.takeIf { it.isNotBlank() } ?: return null
        val port = if (uri.port > 0) ":${uri.port}" else ""
        val base = path.substring(0, path.lastIndexOf('/'))
        return XtreamLogin("${uri.scheme}://${uri.host}$port$base", user, pass)
    }

    /** The server as typed, made into a base link: a scheme, no trailing slash, no API file. */
    fun serverBase(raw: String): String {
        var s = raw.trim().trimEnd('/')
        if (s.isEmpty()) return s
        if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "http://$s"
        for (file in listOf("/player_api.php", "/get.php", "/xmltv.php")) {
            val i = s.indexOf(file, ignoreCase = true)
            if (i > 0) s = s.substring(0, i)
        }
        return s.trimEnd('/')
    }

    // ------------------------------------------------------------ favourites, recent, Home rows

    fun favourites(context: Context): Set<String> = prefs(context).getStringSet("favourites", emptySet()).orEmpty()

    fun toggleFavourite(context: Context, id: String): Boolean {
        val now = favourites(context).toMutableSet()
        val added = now.add(id) || run { now.remove(id); false }
        prefs(context).edit().putStringSet("favourites", now).apply()
        notifyChanged()
        return added
    }

    fun recent(context: Context): List<String> = prefs(context).getString("recent", "").orEmpty().split('\n').filter { it.isNotBlank() }

    private fun markWatched(context: Context, id: String) {
        val next = (listOf(id) + recent(context).filter { it != id }).take(MAX_RECENT)
        prefs(context).edit().putString("recent", next.joinToString("\n")).apply()
    }

    /** Category ids shown as Home rows, in order (FAVOURITES and RECENT allowed). */
    fun homeRows(context: Context): List<String> = prefs(context).getString("home_rows", null)?.split('\n')?.filter { it.isNotEmpty() }
        ?: listOf(FAVOURITES)

    fun setHomeRows(context: Context, ids: List<String>) {
        prefs(context).edit().putString("home_rows", ids.distinct().take(MAX_HOME_ROWS).joinToString("\n")).apply()
        notifyChanged()
    }

    // ------------------------------------------------------------ player

    /** The player's package, or "" to ask each time. */
    fun player(context: Context): String = prefs(context).getString("player", "").orEmpty()
    fun setPlayer(context: Context, pkg: String) = prefs(context).edit().putString("player", pkg).apply()

    /** Janky plays IPTV from its own Manage IPTV list and takes no stream link from another app (its 0.95.61
     *  TV build has one activity, with only a launcher filter), so Core can open it but not hand it a channel. */
    const val JANKY = "com.player.janky"

    /** Apps that open a video stream link, for the Play with setting. */
    fun players(context: Context): List<Pair<String, String>> {
        val pm = context.packageManager
        // Both types players declare: plain video, and HLS for players that only take .m3u8.
        val probes = listOf(
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("http://example.invalid/live/1.ts"), "video/*"),
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("http://example.invalid/live/1.m3u8"), "application/vnd.apple.mpegurl"),
        )
        // The app's name, not the activity's: a file manager's player activity is labelled "Download" or "None".
        return probes.flatMap { pm.queryActivities(it) }
            .map { it.activityInfo.packageName to it.activityInfo.applicationInfo.loadLabel(pm).toString() }
            // Google TV's stub answers video links with a "not supported" screen: it is no player.
            .filter { it.first != context.packageName && it.first != LauncherActivity.PICKER_STUB }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
    }

    /**
     * The type a player is asked to open [url] as. Players' filters are matched letter for letter
     * and Android lower-cases the type, so HLS goes as the standard all-lowercase
     * application/vnd.apple.mpegurl (VLC and most players declare it); "application/x-mpegurl"
     * misses players that declare it as x-mpegURL. Everything else goes as any video type.
     */
    internal fun streamType(url: String): String =
        if (url.substringBefore('?').endsWith(".m3u8", true)) "application/vnd.apple.mpegurl" else "video/*"

    /** Hands [channel] to the chosen player, or Android's chooser. False when nothing can play it. */
    fun play(context: Context, channel: Channel): Boolean = open(context, channel, channel.url, channel.name)

    /**
     * [programme] from its start, from the provider's catch-up. False when the channel keeps
     * none for that time, or nothing can play it.
     */
    fun playCatchUp(context: Context, channel: Channel, programme: Programme, now: Long = System.currentTimeMillis()): Boolean {
        if (!canCatchUp(channel, programme, now)) return false
        val zone = lineup?.zone.orEmpty().let { if (it.isEmpty()) java.util.TimeZone.getDefault() else java.util.TimeZone.getTimeZone(it) }
        val url = catchUpUrl(channel, programme, zone) ?: return false
        return open(context, channel, url, "${channel.name} · ${programme.title}")
    }

    private fun open(context: Context, channel: Channel, url: String, title: String): Boolean {
        val uri = Uri.parse(url)
        val base = Intent(Intent.ACTION_VIEW).setDataAndTypeAndNormalize(uri, streamType(url))
            .putExtra("title", title)
            .putExtra(Intent.EXTRA_TITLE, title)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pkg = player(context)
        val started = try {
            if (pkg.isNotEmpty()) {
                context.startActivity(Intent(base).setPackage(pkg))
            } else {
                context.startActivity(Intent.createChooser(base, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            true
        } catch (_: ActivityNotFoundException) {
            // The chosen player was removed: ask instead.
            try { context.startActivity(Intent.createChooser(base, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (_: ActivityNotFoundException) { false }
        }
        if (started) { markWatched(context, channel.id); notifyChanged() }
        return started
    }

    /** The channel watched before the last one (Last channel, or 0 on its own), else the last one. */
    fun previous(context: Context, lu: Lineup, allowed: (Channel) -> Boolean = { true }): Channel? =
        recent(context).mapNotNull { lu.channel(it) }.filter(allowed).let { it.getOrNull(1) ?: it.firstOrNull() }

    // ------------------------------------------------------------ catch-up

    private const val DAY_MS = 24 * 60 * 60_000L
    private val XTREAM_LIVE = Regex("""^(.+)/live/([^/]+)/([^/]+)/([^/.]+)\.(\w+)$""")

    /** True when [p] has started and is still inside the days [channel]'s provider keeps. */
    internal fun canCatchUp(channel: Channel, p: Programme, now: Long) =
        channel.archiveDays > 0 && p.start < now && p.start >= now - channel.archiveDays * DAY_MS

    /**
     * Xtream's catch-up link: /timeshift/user/pass/minutes/yyyy-MM-dd:HH-mm/id.ext, the start in
     * the server's own time. Null for a link that isn't an Xtream live link.
     */
    internal fun catchUpUrl(channel: Channel, p: Programme, zone: java.util.TimeZone): String? {
        val m = XTREAM_LIVE.matchEntire(channel.url) ?: return null
        val (base, user, pass, id, ext) = m.destructured
        val minutes = ((p.stop - p.start + 59_999) / 60_000).coerceAtLeast(1)
        val start = java.text.SimpleDateFormat("yyyy-MM-dd:HH-mm", java.util.Locale.US).apply { timeZone = zone }.format(java.util.Date(p.start))
        return "$base/timeshift/$user/$pass/$minutes/$start/$id.$ext"
    }

    /** Past programmes kept for catch-up, by channel id (Xtream's full table for that channel). */
    private val archive = java.util.concurrent.ConcurrentHashMap<String, List<Programme>>()
    private val archiveAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Xtream: asks once in a while for [channel]'s past programmes, when it keeps catch-up. */
    fun wantArchive(context: Context, channel: Channel) {
        val src = source(context)
        if (src.kind != Kind.XTREAM || !src.configured || channel.archiveDays <= 0) return
        val now = System.currentTimeMillis()
        if (WallClock.within(now, archiveAt[channel.id] ?: 0L, SHORT_EPG_TTL_MS)) return
        archiveAt[channel.id] = now
        epgIo.execute {
            try {
                archive[channel.id] = Xtream.table(src, channel.id)
                notifyChanged()
            } catch (e: Exception) {
                Log.w(TAG, "catch-up list failed: ${e.javaClass.simpleName}")
            }
        }
    }

    /**
     * What the guide's programme list shows for [channel]: the past ones its provider keeps
     * (none without catch-up), then what is on and next. Oldest first, one per start time.
     */
    fun timeline(channel: Channel, now: Long = System.currentTimeMillis()): List<Programme> =
        timeline(archive[channel.id].orEmpty(), programmes(channel), now, channel.archiveDays)

    internal fun timeline(past: List<Programme>, ahead: List<Programme>, now: Long, archiveDays: Int): List<Programme> {
        val from = now - archiveDays * DAY_MS
        return (ahead + past)
            .filter { it.stop > now || (archiveDays > 0 && it.start >= from) }
            .distinctBy { it.start }
            .sortedBy { it.start }
    }

    // ------------------------------------------------------------ search

    /** Channels whose name holds [query], then those with a programme still to finish whose title does. */
    internal fun search(channels: List<Channel>, query: String, now: Long, programmesOf: (Channel) -> List<Programme>): List<Channel> {
        val q = fold(query)
        if (q.isEmpty()) return emptyList()
        val byName = channels.filter { fold(it.name).contains(q) }
        val named = byName.mapTo(HashSet()) { it.id }
        val byShow = channels.filter { ch -> ch.id !in named && programmesOf(ch).any { it.stop > now && fold(it.title).contains(q) } }
        return byName + byShow
    }

    /** Lower case without accents: "Fútbol" finds "futbol". */
    internal fun fold(s: String): String {
        val t = s.trim()
        // Plain letters, as most names are, have nothing to take off: Home compares every pair of games this way.
        if (t.all { it.code < 128 }) return t.lowercase(java.util.Locale.ROOT)
        return java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(ACCENTS, "").lowercase(java.util.Locale.ROOT)
    }
    private val ACCENTS = Regex("\\p{Mn}+")

    // ------------------------------------------------------------ locked groups

    /** Groups named for adults: Adult, XXX, Porn, Erotic, 18+. */
    private val ADULT = Regex("""(?i)\b(adults?|x{3,}|porn\w*|erotic\w*)\b|\b18\s*\+|\+\s*18\b""")

    internal fun looksAdult(name: String) = ADULT.containsMatchIn(name)

    /** Lock every group [looksAdult] matches, ones the provider adds later included. Off until turned on. */
    fun lockAdult(context: Context) = prefs(context).getBoolean("lock_adult", false)
    fun setLockAdult(context: Context, on: Boolean) { prefs(context).edit().putBoolean("lock_adult", on).apply(); notifyChanged() }

    internal fun groupLocked(context: Context, c: Category): Boolean {
        val p = prefs(context)
        if (c.id in p.getStringSet("locked_groups", emptySet()).orEmpty()) return true
        return lockAdult(context) && looksAdult(c.name) && c.id !in p.getStringSet("allowed_groups", emptySet()).orEmpty()
    }

    /** Locks or unlocks one group; unlocking one the adult rule matches keeps it unlocked. */
    fun setGroupLocked(context: Context, c: Category, on: Boolean) {
        val p = prefs(context)
        val locked = p.getStringSet("locked_groups", emptySet()).orEmpty().toMutableSet()
        val allowed = p.getStringSet("allowed_groups", emptySet()).orEmpty().toMutableSet()
        if (on) { locked += c.id; allowed -= c.id } else { locked -= c.id; if (looksAdult(c.name)) allowed += c.id }
        p.edit().putStringSet("locked_groups", locked).putStringSet("allowed_groups", allowed).apply()
        notifyChanged()
    }

    /** True when [ch] is in one of [lu]'s locked groups. */
    fun isLocked(context: Context, lu: Lineup, ch: Channel): Boolean = lu.categories.any { it.id == ch.categoryId && groupLocked(context, it) }

    /** Ids of [lu]'s locked groups. */
    fun lockedGroups(context: Context, lu: Lineup): Set<String> = lu.categories.filter { groupLocked(context, it) }.mapTo(HashSet()) { it.id }

    /** Home row cards carry this link; Core opens the channel itself. */
    fun cardLink(channel: Channel) = "corelive:${Uri.encode(channel.id)}"
    fun isCardLink(uri: String?) = uri?.startsWith("corelive:") == true
    fun channelForLink(uri: String): Channel? = lineup?.channel(Uri.decode(uri.removePrefix("corelive:")))
    const val GUIDE_LINK = "corelive-guide:"

    // ------------------------------------------------------------ Home rows

    private const val ROW_CARDS = 20

    /**
     * The Live TV rows picked for Home, from what is cached: never waits on the provider.
     * Asks for a fresh lineup when it is stale, and for the shown channels' guides; when
     * those arrive the listeners reload Home. Disk work: off the main thread.
     */
    fun homeChannels(context: Context): List<AppChannel> {
        if (!source(context).configured) return emptyList()
        val lu = lineup(context)
        refresh(context)
        if (lu == null) return emptyList()
        val now = System.currentTimeMillis()
        val shown = ArrayList<Channel>()
        // Locked groups stay off Home: Home has no PIN to open them with.
        val locked = lockedGroups(context, lu)
        val rows = homeRows(context).mapNotNull { id ->
            if (id in locked) return@mapNotNull null
            val (name, list) = when (id) {
                FAVOURITES -> context.getString(R.string.live_favourites) to favourites(context).mapNotNull { lu.channel(it) }.filter { it.categoryId !in locked }.sortedBy { it.number }
                RECENT -> context.getString(R.string.live_recent) to recent(context).mapNotNull { lu.channel(it) }.filter { it.categoryId !in locked }
                else -> (lu.categories.firstOrNull { it.id == id }?.name ?: return@mapNotNull null) to lu.inCategory(id)
            }
            val chans = list.take(ROW_CARDS)
            if (chans.isEmpty()) return@mapNotNull null
            shown += chans
            val items = chans.map { ch -> card(ch, now(ch, now), now) } + guideCard(context, id)
            AppChannel(rowId(id), context.packageName, context.getString(R.string.live_row_name, name), items)
        }
        wantGuide(context, shown)
        return rows
    }

    internal fun progressTenths(elapsed: Long, length: Long): Long =
        if (length <= 0) 0 else length * (elapsed.coerceIn(0, length) * 10 / length) / 10

    private fun rowId(categoryId: String) = -1L - (("corelive/$categoryId").hashCode().toLong() and 0x7FFFFFFFL)

    private fun card(ch: Channel, on: Programme?, now: Long) = WatchItem(
        id = -1L - (("corelive-ch/${ch.id}").hashCode().toLong() and 0x7FFFFFFFL),
        title = on?.title ?: ch.name,
        season = null, episode = null,
        episodeTitle = if (on != null) ch.name else null,
        // In tenths of the programme: a card that changes on every Home reload rebuilds every row and moves focus.
        positionMs = if (on != null) progressTenths(now - on.start, on.stop - on.start) else 0,
        durationMs = if (on != null) on.stop - on.start else 0,
        packageName = null,
        art = ch.logo.ifEmpty { null },
        intentUri = cardLink(ch),
        startMs = on?.start ?: 0L,
        endMs = on?.stop ?: 0L,
    )

    private fun guideCard(context: Context, categoryId: String) = WatchItem(
        id = -1L - (("corelive-guide/$categoryId").hashCode().toLong() and 0x7FFFFFFFL),
        title = context.getString(R.string.live_open),
        season = null, episode = null, episodeTitle = null,
        positionMs = 0, durationMs = 0,
        packageName = null, art = null,
        intentUri = GUIDE_LINK,
    )

    // ------------------------------------------------------------ lineup and guide

    /** The lineup in memory, else from disk. Disk work: off the main thread. */
    fun lineup(context: Context): Lineup? {
        lineup?.let { return it }
        val file = File(dir(context), "lineup.json")
        if (!file.exists()) return null
        return try {
            file.inputStream().buffered().use { readLineup(it) }.also { lu ->
                lineup = lu
                if (status !is Status.Loading) status = Status.Ready(lu.channels.size, lu.categories.size, lu.fetchedAt)
                if (source(context).kind == Kind.M3U && guide.isEmpty()) loadGuideFile(context)
            }
        } catch (e: Exception) {
            Log.w(TAG, "cached lineup unreadable: ${e.javaClass.simpleName}")
            file.delete()
            null
        }
    }

    fun cachedLineup(): Lineup? = lineup

    /** Reads the lineup again when it is missing or older than [LINEUP_STALE_MS], or always when [force]. */
    fun refresh(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        val src = source(app)
        if (!src.configured || status is Status.Loading) return
        // A failure is not retried on its own for a while: Home reloads often, the provider shouldn't be hit each time.
        if (!force && status is Status.Failed && WallClock.within(System.currentTimeMillis(), failedAt, RETRY_MS)) return
        io.execute {
            val have = lineup(app)
            val fresh = have != null && WallClock.within(System.currentTimeMillis(), have.fetchedAt, LINEUP_STALE_MS)
            if (fresh && !force) {
                if (src.kind == Kind.M3U && guideStale(app)) loadXmltv(app, src, have!!)
                return@execute
            }
            status = Status.Loading
            notifyChanged()
            try {
                val lu = if (src.kind == Kind.XTREAM) Xtream.lineup(src) else M3u.lineup(src)
                if (lu.channels.isEmpty()) throw LiveError("The provider sent no live channels.")
                writeLineup(File(dir(app), "lineup.json"), lu)
                lineup = lu
                guide.clear(); shortEpgAt.clear()
                status = Status.Ready(lu.channels.size, lu.categories.size, lu.fetchedAt)
                Log.i(TAG, "lineup: ${lu.channels.size} channels, ${lu.categories.size} categories")
                notifyChanged()
                if (src.kind == Kind.M3U) {
                    prefs(app).edit().putString("tvg_url", M3u.lastGuideUrl.orEmpty()).apply()
                    loadXmltv(app, src, lu)
                }
            } catch (e: LiveError) {
                fail(e.message ?: "Couldn't read the provider.")
            } catch (_: SocketTimeoutException) {
                fail("The provider took too long to answer.")
            } catch (_: IOException) {
                fail("Couldn't reach the provider. Check the server and your connection.")
            } catch (_: OutOfMemoryError) {
                fail("That list is too big for this TV.")
            } catch (e: Exception) {
                Log.w(TAG, "lineup failed: ${e.javaClass.simpleName}")
                fail("The provider's answer wasn't a channel list.")
            }
        }
    }

    @Volatile private var failedAt = 0L
    private const val RETRY_MS = 10 * 60_000L

    private fun fail(why: String) {
        failedAt = System.currentTimeMillis()
        Log.w(TAG, "lineup failed: $why")
        status = Status.Failed(why)
        notifyChanged()
    }

    /** Six hours old, or about to run out: a short guide (a few hours) is read again before it leaves the guide empty. */
    private fun guideStale(context: Context): Boolean {
        val now = System.currentTimeMillis()
        val age = now - prefs(context).getLong("guide_fetched", 0L)
        if (age !in 0..GUIDE_STALE_MS) return true
        // At most every 30 minutes: a provider whose guide is always short isn't asked on every Home reload.
        return age > 30 * 60_000L && guideRunsOut(guide.values.asSequence().flatten().maxOfOrNull { it.stop }, now)
    }

    /** True when the last programme known ends within the hour; nothing known is left to the six-hour rule (a guide may list none). */
    internal fun guideRunsOut(lastStop: Long?, now: Long) = lastStop != null && lastStop < now + 60 * 60_000L

    /** Programmes known for [channel], now and later, oldest first. */
    fun programmes(channel: Channel): List<Programme> = guide[channel.id].orEmpty()

    fun now(channel: Channel, at: Long = System.currentTimeMillis()): Programme? = programmes(channel).firstOrNull { it.on(at) }

    /**
     * Xtream: asks for these channels' short guides when not asked lately. The
     * answers arrive one by one; listeners hear once the batch is done.
     */
    fun wantGuide(context: Context, channels: List<Channel>) {
        val src = source(context)
        if (src.kind != Kind.XTREAM || !src.configured) return
        val now = System.currentTimeMillis()
        val due = channels.filter { !WallClock.within(now, shortEpgAt[it.id] ?: 0L, SHORT_EPG_TTL_MS) && shortEpgAsked.add(it.id) }
        if (due.isEmpty()) return
        epgIo.execute {
            var changed = false
            for (ch in due) {
                try {
                    val list = Xtream.shortEpg(src, ch.id)
                    guide[ch.id] = list
                    shortEpgAt[ch.id] = System.currentTimeMillis()
                    changed = true
                } catch (e: Exception) {
                    shortEpgAt[ch.id] = System.currentTimeMillis()
                    Log.w(TAG, "short guide failed: ${e.javaClass.simpleName}")
                } finally {
                    shortEpgAsked.remove(ch.id)
                }
            }
            if (changed) notifyChanged()
        }
    }

    private fun loadXmltv(context: Context, src: Source, lu: Lineup) {
        val url = src.guide.ifBlank { prefs(context).getString("tvg_url", "").orEmpty() }
        if (url.isBlank()) return
        // Counted as tried even when it fails, so a broken guide link is not fetched on every Home reload.
        prefs(context).edit().putLong("guide_fetched", System.currentTimeMillis()).apply()
        try {
            val wanted = HashMap<String, MutableList<String>>()
            for (ch in lu.channels) {
                val key = ch.epgId.ifBlank { ch.name }.lowercase()
                wanted.getOrPut(key) { ArrayList(1) }.add(ch.id)
            }
            val now = System.currentTimeMillis()
            val parsed = Net.open(url, Net.MAX_GUIDE_BYTES, deadlineMs = Net.LIST_DEADLINE_MS).use { raw ->
                Xmltv.parse(Net.gunzip(raw), wanted, now - 2 * 60 * 60_000L, now + 24 * 60 * 60_000L)
            }
            guide.clear(); guide.putAll(parsed)
            writeGuideFile(context)
            prefs(context).edit().putLong("guide_fetched", System.currentTimeMillis()).apply()
            Log.i(TAG, "guide: ${parsed.size} channels with programmes")
            notifyChanged()
        } catch (e: Exception) {
            Log.w(TAG, "guide failed: ${e.javaClass.simpleName}")
        }
    }

    private fun writeGuideFile(context: Context) {
        val f = File(dir(context), "guide.tsv")
        f.bufferedWriter().use { w ->
            for ((id, list) in guide) for (p in list) {
                w.write(listOf(id, p.start.toString(), p.stop.toString(), clean(p.title), clean(p.desc)).joinToString("\t")); w.newLine()
            }
        }
    }

    private fun loadGuideFile(context: Context) {
        val f = File(dir(context), "guide.tsv")
        if (!f.exists()) return
        try {
            val map = HashMap<String, MutableList<Programme>>()
            f.bufferedReader().useLines { lines ->
                for (line in lines) {
                    val p = line.split('\t')
                    if (p.size < 5) continue
                    map.getOrPut(p[0]) { ArrayList() }.add(Programme(p[1].toLong(), p[2].toLong(), p[3], p[4]))
                }
            }
            guide.putAll(map)
        } catch (_: Exception) {
            f.delete()
        }
    }

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

    private fun notifyChanged() = main.post { listeners.forEach { it() } }

    // ------------------------------------------------------------ lineup file

    private fun writeLineup(file: File, lu: Lineup) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.bufferedWriter().use { w ->
            val j = android.util.JsonWriter(w)
            j.beginObject()
            j.name("at").value(lu.fetchedAt)
            j.name("tz").value(lu.zone)
            j.name("cats").beginArray(); for (c in lu.categories) { j.beginArray().value(c.id).value(c.name).endArray() }; j.endArray()
            j.name("chs").beginArray()
            for (c in lu.channels) j.beginArray().value(c.id).value(c.number.toLong()).value(c.name).value(c.categoryId).value(c.logo).value(c.epgId).value(c.url).value(c.archiveDays.toLong()).endArray()
            j.endArray()
            j.endObject()
            j.flush()
        }
        tmp.renameTo(file)
    }

    internal fun readLineup(input: InputStream): Lineup {
        val r = JsonReader(InputStreamReader(input, Charsets.UTF_8))
        var at = 0L
        var zone = ""
        val cats = ArrayList<Category>()
        val chs = ArrayList<Channel>()
        r.beginObject()
        while (r.hasNext()) when (r.nextName()) {
            "at" -> at = r.nextLong()
            "tz" -> zone = r.nextString()
            "cats" -> { r.beginArray(); while (r.hasNext()) { r.beginArray(); cats += Category(r.nextString(), r.nextString()); r.endArray() }; r.endArray() }
            "chs" -> {
                r.beginArray()
                while (r.hasNext()) {
                    r.beginArray()
                    chs += Channel(r.nextString(), r.nextInt(), r.nextString(), r.nextString(), r.nextString(), r.nextString(), r.nextString(),
                        // Lineups saved before catch-up have seven fields.
                        archiveDays = if (r.hasNext()) r.nextInt() else 0)
                    while (r.hasNext()) r.skipValue()
                    r.endArray()
                }
                r.endArray()
            }
            else -> r.skipValue()
        }
        r.endObject()
        return Lineup(cats, chs, at, zone)
    }

    // ------------------------------------------------------------ Xtream Codes

    internal object Xtream {
        private const val MAX_API_BYTES = 96L * 1024 * 1024

        private fun api(src: Source, action: String? = null, extra: String = ""): String {
            val base = serverBase(src.server)
            val q = "username=${enc(src.user)}&password=${enc(src.pass)}" + (action?.let { "&action=$it" } ?: "") + extra
            return "$base/player_api.php?$q"
        }

        fun lineup(src: Source): Lineup {
            val (formats, zone) = login(src)
            val cats = ArrayList<Category>()
            Net.open(api(src, "get_live_categories"), MAX_API_BYTES).use { readCategories(it, cats) }
            val ext = if ("ts" in formats || formats.isEmpty()) "ts" else "m3u8"
            val chs = ArrayList<Channel>()
            Net.open(api(src, "get_live_streams"), MAX_API_BYTES).use { readStreams(it, serverBase(src.server), src.user, src.pass, ext, chs) }
            // Categories in the provider's order, only those with channels; channels with no category go last.
            val used = chs.mapTo(HashSet()) { it.categoryId }
            val kept = cats.filter { it.id in used }.toMutableList()
            if (chs.any { c -> kept.none { it.id == c.categoryId } }) kept += Category("", "Other")
            return Lineup(kept, chs, System.currentTimeMillis(), zone)
        }

        /** Checks the login; returns the stream formats the account may use and the server's time zone. */
        private fun login(src: Source): Pair<List<String>, String> {
            val formats = ArrayList<String>()
            var auth: Int? = null
            var state = ""
            var zone = ""
            Net.open(api(src), 1L * 1024 * 1024).use { input ->
                val r = JsonReader(InputStreamReader(Net.gunzip(input), Charsets.UTF_8))
                if (r.peek() != JsonToken.BEGIN_OBJECT) throw LiveError("That server isn't an Xtream Codes panel.")
                r.beginObject()
                while (r.hasNext()) {
                    val section = r.nextName()
                    if (section == "server_info" && r.peek() == JsonToken.BEGIN_OBJECT) {
                        r.beginObject()
                        while (r.hasNext()) if (r.nextName() == "timezone") zone = optString(r).orEmpty().trim().take(64) else r.skipValue()
                        r.endObject()
                        continue
                    }
                    if (section != "user_info" || r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
                    r.beginObject()
                    while (r.hasNext()) when (r.nextName()) {
                        "auth" -> auth = optString(r)?.toIntOrNull()
                        "status" -> state = optString(r).orEmpty()
                        "allowed_output_formats" -> if (r.peek() == JsonToken.BEGIN_ARRAY) { r.beginArray(); while (r.hasNext()) optString(r)?.let { formats += it }; r.endArray() } else r.skipValue()
                        else -> r.skipValue()
                    }
                    r.endObject()
                }
            }
            if (auth != 1) throw LiveError("The provider didn't accept that username and password.")
            if (state.isNotEmpty() && !state.equals("Active", true)) throw LiveError("The provider says this account is $state.")
            return formats to zone
        }

        internal fun readCategories(input: InputStream, out: MutableList<Category>) {
            val r = JsonReader(InputStreamReader(Net.gunzip(input), Charsets.UTF_8))
            if (r.peek() != JsonToken.BEGIN_ARRAY) { r.skipValue(); return }
            r.beginArray()
            while (r.hasNext()) {
                var id = ""; var name = ""
                r.beginObject()
                while (r.hasNext()) when (r.nextName()) {
                    "category_id" -> id = optString(r).orEmpty()
                    "category_name" -> name = optString(r).orEmpty()
                    else -> r.skipValue()
                }
                r.endObject()
                if (id.isNotEmpty()) out += Category(id, name.trim().take(60).ifEmpty { id })
            }
            r.endArray()
        }

        internal fun readStreams(input: InputStream, base: String, user: String, pass: String, ext: String, out: MutableList<Channel>) {
            val r = JsonReader(InputStreamReader(Net.gunzip(input), Charsets.UTF_8))
            if (r.peek() != JsonToken.BEGIN_ARRAY) { r.skipValue(); return }
            r.beginArray()
            var n = 0
            while (r.hasNext()) {
                var id = ""; var name = ""; var cat = ""; var icon = ""; var epg = ""; var num = 0; var type = "live"
                var archive = 0; var archiveDays = 0
                r.beginObject()
                while (r.hasNext()) when (r.nextName()) {
                    "stream_id" -> id = optString(r).orEmpty()
                    "name" -> name = optString(r).orEmpty()
                    "category_id" -> cat = optString(r).orEmpty()
                    "stream_icon" -> icon = optString(r).orEmpty()
                    "epg_channel_id" -> epg = optString(r).orEmpty()
                    "num" -> num = optString(r)?.toIntOrNull() ?: 0
                    "stream_type" -> type = optString(r).orEmpty()
                    "tv_archive" -> archive = optString(r)?.toIntOrNull() ?: 0
                    "tv_archive_duration" -> archiveDays = optString(r)?.toIntOrNull() ?: 0
                    else -> r.skipValue()
                }
                r.endObject()
                n++
                if (id.isEmpty() || (type.isNotEmpty() && type != "live" && type != "created_live")) continue
                out += Channel(
                    id = id,
                    number = if (num > 0) num else n,
                    name = name.trim().take(80).ifEmpty { "Channel $id" },
                    categoryId = cat,
                    logo = icon.takeIf { it.startsWith("http", true) }.orEmpty(),
                    epgId = epg.trim().take(128),
                    url = "$base/live/${enc(user)}/${enc(pass)}/$id.$ext",
                    archiveDays = if (archive == 1) archiveDays.coerceIn(1, 31) else 0,
                )
            }
            r.endArray()
        }

        fun shortEpg(src: Source, streamId: String): List<Programme> {
            val out = ArrayList<Programme>()
            Net.open(api(src, "get_short_epg", "&stream_id=${enc(streamId)}&limit=8"), 2L * 1024 * 1024).use { readShortEpg(it, out) }
            return out.sortedBy { it.start }
        }

        /** The channel's whole listing, past programmes included (the catch-up list). */
        fun table(src: Source, streamId: String): List<Programme> {
            val out = ArrayList<Programme>()
            Net.open(api(src, "get_simple_data_table", "&stream_id=${enc(streamId)}"), 8L * 1024 * 1024).use { readShortEpg(it, out) }
            return out.sortedBy { it.start }
        }

        internal fun readShortEpg(input: InputStream, out: MutableList<Programme>) {
            val r = JsonReader(InputStreamReader(Net.gunzip(input), Charsets.UTF_8))
            if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); return }
            r.beginObject()
            while (r.hasNext()) {
                if (r.nextName() != "epg_listings" || r.peek() != JsonToken.BEGIN_ARRAY) { r.skipValue(); continue }
                r.beginArray()
                while (r.hasNext()) {
                    var title = ""; var desc = ""; var start = 0L; var stop = 0L
                    r.beginObject()
                    while (r.hasNext()) when (r.nextName()) {
                        "title" -> title = b64(optString(r).orEmpty())
                        "description" -> desc = b64(optString(r).orEmpty())
                        "start_timestamp" -> start = (optString(r)?.toLongOrNull() ?: 0L) * 1000
                        "stop_timestamp" -> stop = (optString(r)?.toLongOrNull() ?: 0L) * 1000
                        else -> r.skipValue()
                    }
                    r.endObject()
                    if (start > 0 && stop > start && title.isNotBlank()) out += Programme(start, stop, title.trim().take(120), desc.trim().take(400))
                }
                r.endArray()
            }
            r.endObject()
        }

        private fun b64(s: String): String = try {
            String(Base64.decode(s, Base64.DEFAULT), Charsets.UTF_8)
        } catch (_: IllegalArgumentException) {
            s
        }

        /** Numbers and strings alike, as Xtream panels mix them; null for null. */
        private fun optString(r: JsonReader): String? = when (r.peek()) {
            JsonToken.NULL -> { r.nextNull(); null }
            JsonToken.STRING, JsonToken.NUMBER -> r.nextString()
            JsonToken.BOOLEAN -> r.nextBoolean().toString()
            else -> { r.skipValue(); null }
        }
    }

    // ------------------------------------------------------------ M3U

    internal object M3u {
        /** The url-tvg the last playlist named, for a source with no guide link of its own. */
        @Volatile var lastGuideUrl: String? = null

        fun lineup(src: Source): Lineup {
            val result = Net.open(src.playlist, Net.MAX_PLAYLIST_BYTES, deadlineMs = Net.LIST_DEADLINE_MS).use { raw ->
                LivePlaylist.parse(LivePlaylist.reader(Net.gunzip(raw)))
            }
            lastGuideUrl = result.guideUrls.firstOrNull()
            val cats = LinkedHashMap<String, Category>()
            val chs = ArrayList<Channel>(result.channels.size)
            for ((i, c) in result.channels.withIndex()) {
                val group = c.group.ifBlank { "Other" }
                cats.getOrPut(group) { Category(group, group) }
                chs += Channel(
                    id = Integer.toHexString(c.url.hashCode()) + "-" + Integer.toHexString(c.name.hashCode()),
                    number = i + 1,
                    name = c.name,
                    categoryId = group,
                    logo = c.logo,
                    epgId = c.tvgId.ifBlank { c.tvgName },
                    url = c.url,
                )
            }
            return Lineup(cats.values.toList(), chs.distinctBy { it.id }, System.currentTimeMillis())
        }
    }

    // ------------------------------------------------------------ network

    internal object Net {
        const val MAX_PLAYLIST_BYTES = 96L * 1024 * 1024
        const val MAX_GUIDE_BYTES = 400L * 1024 * 1024
        private const val MAX_HOPS = 5
        private const val USER_AGENT = "CoreLauncher-LiveTV/1.0 (Android TV)"

        /**
         * GET [url] with every redirect checked (http and https only), a byte cap and an overall
         * deadline. The provider is one the user typed in, so local servers (a Threadfin or
         * Dispatcharr on the LAN) are allowed; other schemes are not.
         */
        /**
         * A playlist or guide is read as it arrives, so a big provider list (movies and series the
         * parser skips) on a slow TV can take minutes while still moving. A stalled server fails
         * sooner, on the 60 s read timeout; this is only the ceiling. 4 min cut such lists off.
         */
        const val LIST_DEADLINE_MS = 5 * 60_000L

        fun open(url: String, maxBytes: Long, deadlineMs: Long = 120_000): InputStream {
            val deadline = System.currentTimeMillis() + deadlineMs
            var current = url
            repeat(MAX_HOPS + 1) {
                val u = URL(current)
                if (u.protocol != "http" && u.protocol != "https") throw LiveError("Only http and https links work.")
                val conn = (u.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    // Panels build big answers before the first byte: allow a minute.
                    readTimeout = 60_000
                    setRequestProperty("User-Agent", USER_AGENT)
                    setRequestProperty("Accept-Encoding", "gzip")
                }
                val code = try { conn.responseCode } catch (e: IOException) { conn.disconnect(); throw e }
                if (code in 300..399) {
                    val next = conn.getHeaderField("Location")
                    conn.disconnect()
                    current = URL(u, next ?: throw LiveError("The provider sent a broken redirect.")).toString()
                    return@repeat
                }
                if (code !in 200..299) {
                    conn.disconnect()
                    throw LiveError(
                        when (code) {
                            401, 403 -> "The provider refused the request (HTTP $code). Check the username and password."
                            404 -> "Nothing at that link (HTTP 404). Check the server address."
                            in 520..524 -> "The provider's server didn't answer its own front door (HTTP $code). Try again later."
                            else -> "The provider answered HTTP $code."
                        },
                    )
                }
                val len = conn.contentLengthLong
                if (len > maxBytes) { conn.disconnect(); throw LiveError("That list is too large.") }
                val gz = "gzip".equals(conn.contentEncoding, true)
                val guarded = Guarded(conn.inputStream, maxBytes, deadline) { conn.disconnect() }
                return if (gz) GZIPInputStream(guarded, 64 * 1024) else guarded
            }
            throw LiveError("The link redirects too many times.")
        }

        /** A gzip file served without Content-Encoding (xmltv.gz): unpacked by its magic bytes. */
        fun gunzip(input: InputStream): InputStream {
            val b = if (input.markSupported()) input else java.io.BufferedInputStream(input, 64 * 1024)
            b.mark(2)
            val m1 = b.read(); val m2 = b.read()
            b.reset()
            return if (m1 == 0x1f && m2 == 0x8b) GZIPInputStream(b, 64 * 1024) else b
        }

        private class Guarded(stream: InputStream, private val max: Long, private val deadline: Long, private val onClose: () -> Unit) : FilterInputStream(stream) {
            private var total = 0L
            private fun check(n: Int): Int {
                if (n > 0) total += n
                if (total > max) throw LiveError("That list is too large.")
                if (System.currentTimeMillis() > deadline) throw LiveError("The download took too long.")
                return n
            }
            override fun read(): Int = super.read().also { if (it >= 0) check(1) }
            override fun read(b: ByteArray, off: Int, len: Int): Int = check(super.read(b, off, len))
            override fun close() { try { super.close() } finally { onClose() } }
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
