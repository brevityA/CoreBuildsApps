package dev.corebuilds.line

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.Calendar
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream

/**
 * Imports the viewer's playlist and TV guide on the device.
 *
 * The web build reads a playlist through the dev server's /api/playlist; the
 * TV has no such server (LineWebClient answers 404 for it) and a provider
 * playlist or guide is far past the 1.5 MB proxy cap anyway. So the import
 * runs here, off the UI thread, one job at a time: stream the download, parse
 * it as it arrives, and write a compact JSON file the web UI reads back.
 *
 * Provider links carry the account (`username=…&password=…`). Nothing here
 * logs a URL, and every error the web UI can see is a fixed phrase.
 */
class Importer(
    private val dir: File,
    private val open: Opener = HttpOpener(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun interface Opener {
        /** A stream of the body at [url], never more than [maxBytes], or an [ImportError]. */
        fun open(url: String, maxBytes: Long, cancelled: () -> Boolean): InputStream
    }

    /** A failure the viewer may read: a fixed phrase, never a URL or a server's words. */
    class ImportError(message: String) : IOException(message)

    enum class Kind(val key: String) { PLAYLIST("playlist"), GUIDE("guide") }

    private val executor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "coreline-import").apply { isDaemon = true }
    }

    private val lock = Any()
    private var state = "idle"
    private var kind: Kind? = null
    private var message = ""
    private var count = 0
    private var finishedAt = 0L
    @Volatile private var cancelled = false
    /** Bytes the running job has downloaded so far, so the page can tell a slow job from a stuck one. */
    @Volatile private var progressBytes = 0L

    val playlistFile get() = File(dir, "playlist.json")
    val guideFile get() = File(dir, "guide.json")

    /** Start a playlist import. False when one is already running or the link is not allowed. */
    fun startPlaylist(url: String): Boolean {
        val safe = SafeUrl.check(url)
        if (!safe.ok) {
            refuse(Kind.PLAYLIST, "That link isn't a web address Core Line can open.")
            return false
        }
        return launch(Kind.PLAYLIST) { importPlaylist(safe.url) }
    }

    /** Start a guide import from up to four links (the playlist's own, or one typed in). */
    fun startGuide(urls: List<String>): Boolean {
        val safe = urls.asSequence().map { SafeUrl.check(it) }.filter { it.ok }.map { it.url }
            .distinct().take(MAX_GUIDE_URLS).toList()
        if (safe.isEmpty()) {
            refuse(Kind.GUIDE, "No guide link Core Line can open.")
            return false
        }
        return launch(Kind.GUIDE) { importGuide(safe) }
    }

    /** `{state, kind, message, count, at, bytes}` — state is idle, running, done or error. */
    fun status(): String = synchronized(lock) {
        JSONObject()
            .put("state", state)
            .put("kind", kind?.key ?: "")
            .put("message", message)
            .put("count", count)
            .put("at", finishedAt)
            .put("bytes", progressBytes)
            .toString()
    }

    fun read(kind: Kind): String {
        val f = if (kind == Kind.PLAYLIST) playlistFile else guideFile
        return try { if (f.isFile) f.readText() else "" } catch (_: IOException) { "" }
    }

    /** Forget both imports and stop a running one. */
    fun clear() {
        cancelled = true
        playlistFile.delete()
        guideFile.delete()
        synchronized(lock) {
            if (state != "running") { state = "idle"; kind = null; message = ""; count = 0 }
        }
    }

    fun shutdown() {
        cancelled = true
        executor.shutdownNow()
    }

    private fun launch(k: Kind, job: () -> Int): Boolean {
        synchronized(lock) {
            if (state == "running") return false
            state = "running"; kind = k; message = ""; count = 0
            cancelled = false
            progressBytes = 0L
        }
        executor.execute {
            try {
                val n = job()
                if (cancelled) finish(k, "idle", "", 0)
                else finish(k, "done", "", n)
            } catch (e: ImportError) {
                // A cancel surfaces as a read failure; it is not an error.
                if (cancelled) finish(k, "idle", "", 0)
                else finish(k, "error", e.message ?: GENERIC, 0)
            } catch (_: SocketTimeoutException) {
                finish(k, "error", "The server stopped sending for a minute. Try again later.", 0)
            } catch (_: IOException) {
                finish(k, "error", "Couldn't download it. Check the link and your connection.", 0)
            } catch (_: OutOfMemoryError) {
                finish(k, "error", "Too big for this device to read.", 0)
            } catch (_: Exception) {
                // Parser and JSON exceptions quote the input; never pass them on.
                finish(k, "error", GENERIC, 0)
            }
        }
        return true
    }

    /** A start refused up front. Recorded only when idle: never over a running job's status. */
    private fun refuse(k: Kind, msg: String) = synchronized(lock) {
        if (state != "running") { state = "error"; kind = k; message = msg; count = 0; finishedAt = now() }
    }

    private fun finish(k: Kind, s: String, msg: String, n: Int) = synchronized(lock) {
        state = s; kind = k; message = msg; count = n; finishedAt = now()
    }

    /* ---- Playlist -------------------------------------------------------- */

    internal fun importPlaylist(url: String): Int {
        // A provider login lists its live channels on their own; the full M3U is the fallback.
        val result = Xtream.detect(url)?.let { liveFromLogin(it) } ?: run {
            if (cancelled) return 0
            progressBytes = 0L
            fetch(url, MAX_PLAYLIST_BYTES).use { raw ->
                val body = ContentGuard(maybeGunzip(raw), MAX_PLAYLIST_TEXT_BYTES, xml = false)
                PlaylistParser.parse(BoundedLineReader(InputStreamReader(body, Charsets.UTF_8))) { cancelled }
            }
        }
        if (cancelled) return 0
        if (result.channels.isEmpty()) {
            throw ImportError(
                if (result.vodSkipped > 0) "That playlist only has movies and series, no live channels."
                else "No channels found. Is that an M3U playlist link?",
            )
        }
        val channels = JSONArray()
        for (c in result.channels) {
            channels.put(
                JSONObject().put("name", c.name).put("url", c.url).put("group", c.group)
                    .put("tvgId", c.tvgId).put("tvgName", c.tvgName),
            )
        }
        val json = JSONObject()
            .put("v", 1)
            .put("fetchedAt", now())
            .put("ok", true)
            .put("count", result.channels.size)
            .put("channels", channels)
            .put("guideUrls", JSONArray(result.guideUrls))
            .put("vodSkipped", result.vodSkipped)
            .put("truncated", result.channels.size >= PlaylistParser.MAX_CHANNELS)
        writeAtomic(playlistFile, json.toString())
        return result.channels.size
    }

    /**
     * The live channels of an Xtream login, in the provider's category order, or null to fall back
     * to the M3U: API turned off, login refused (that answer is an object, not a list), nothing
     * live, or anything unreadable. A cancel is passed on rather than swallowed.
     */
    internal fun liveFromLogin(login: Xtream.Login): PlaylistParser.Result? {
        if (!SafeUrl.check(login.streamsUrl()).ok) return null
        return try {
            val cats = fetch(login.categoriesUrl(), MAX_XTREAM_BYTES).use { raw ->
                Xtream.readCategories(InputStreamReader(maybeGunzip(raw), Charsets.UTF_8)) { cancelled }
            }
            if (cancelled || cats.isEmpty()) return null
            val streams = fetch(login.streamsUrl(), MAX_XTREAM_BYTES).use { raw ->
                Xtream.readStreams(InputStreamReader(maybeGunzip(raw), Charsets.UTF_8), PlaylistParser.MAX_CHANNELS) { cancelled }
            }
            if (cancelled || streams.isEmpty()) return null
            val order = HashMap<String, Int>()
            cats.keys.forEachIndexed { i, id -> order[id] = i }
            val seen = HashSet<String>()
            val channels = streams.sortedBy { order[it.categoryId] ?: Int.MAX_VALUE }.mapNotNull { st ->
                val url = login.streamUrl(st.id)
                if (!seen.add(url)) return@mapNotNull null
                val name = PlaylistParser.cleanName(st.name).ifEmpty { "Channel ${seen.size}" }
                PlaylistParser.Channel(
                    name = name,
                    url = url.take(PlaylistParser.MAX_URL),
                    group = cats[st.categoryId].orEmpty().trim().take(40),
                    tvgId = st.epgId.trim().take(PlaylistParser.MAX_ID),
                    tvgName = name,
                )
            }
            PlaylistParser.Result(channels, listOf(login.guideUrl()), vodSkipped = 0)
        } catch (e: ImportError) {
            if (cancelled) throw e
            null
        } catch (e: IOException) {
            if (cancelled) throw ImportError("Cancelled.")
            null
        }
    }

    /**
     * The opener's stream, counted into [progressBytes]. No mark/reset: a rewind would count bytes
     * twice, so maybeGunzip buffers on top instead.
     */
    private fun fetch(url: String, maxBytes: Long): InputStream =
        object : FilterInputStream(open.open(url, maxBytes) { cancelled }) {
            override fun markSupported() = false

            override fun read(): Int {
                val b = super.read()
                if (b >= 0) progressBytes += 1
                return b
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = super.read(b, off, len)
                if (n > 0) progressBytes += n
                return n
            }
        }

    /* ---- Guide ------------------------------------------------------------ */

    internal fun importGuide(urls: List<String>): Int {
        val (wStart, wEnd) = window(now())
        val channels = HashMap<String, String>()
        val programmes = ArrayList<GuideParser.Programme>()
        var truncated = false
        var lastError: Exception? = null
        var parsedAny = false

        val budgetEnd = now() + GUIDE_BUDGET_MS
        for (url in urls) {
            if (cancelled) return 0
            // Never start another link past the budget: the page stops waiting at 7 min.
            if (now() > budgetEnd) { lastError = ImportError("The guide took too long."); break }
            try {
                val room = GuideParser.MAX_PROGRAMMES - programmes.size
                if (room <= 0) { truncated = true; break }
                val r = fetch(url, MAX_GUIDE_BYTES).use { raw ->
                    GuideParser.parse(ContentGuard(maybeGunzip(raw), MAX_GUIDE_XML_BYTES, xml = true), wStart, wEnd, room) { cancelled }
                }
                parsedAny = true
                for ((id, name) in r.channels) channels.putIfAbsent(id, name)
                programmes.addAll(r.programmes)
                truncated = truncated || r.truncated
            } catch (e: GuideParser.NotAGuide) {
                lastError = ImportError("That link isn't an XMLTV guide.")
            } catch (e: org.xmlpull.v1.XmlPullParserException) {
                lastError = ImportError("The guide file is damaged or incomplete.")
            } catch (e: Exception) {
                lastError = e
            }
        }
        if (cancelled) return 0
        if (!parsedAny) throw lastError ?: ImportError(GENERIC)

        // Keep only the channels a kept programme is on; a guide lists thousands.
        val used = programmes.mapTo(HashSet()) { it.channel }
        val chJson = JSONObject()
        for (id in used) chJson.put(id, JSONObject().put("name", channels[id] ?: id))
        val progJson = JSONArray()
        for (p in programmes.sortedBy { it.start }) {
            val o = JSONObject().put("c", p.channel).put("s", p.start).put("e", p.stop).put("t", p.title)
            if (p.subTitle.isNotEmpty()) o.put("st", p.subTitle)
            if (p.categories.isNotEmpty()) o.put("cat", JSONArray(p.categories))
            if (p.live) o.put("live", true)
            if (p.rerun) o.put("rerun", true)
            progJson.put(o)
        }
        val json = JSONObject()
            .put("v", 1)
            .put("fetchedAt", now())
            .put("windowStart", wStart)
            .put("windowEnd", wEnd)
            .put("truncated", truncated)
            .put("partial", lastError != null)
            .put("channels", chJson)
            .put("programmes", progJson)
        writeAtomic(guideFile, json.toString())
        return programmes.size
    }

    private fun writeAtomic(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) throw ImportError("Couldn't save it on this device.")
        }
    }

    companion object {
        const val MAX_GUIDE_URLS = 4
        /**
         * A provider's full M3U, movies and series included, is commonly well
         * past 64 MB (1.5.0 refused one with "too large"). The parser streams
         * line by line, keeps at most MAX_CHANNELS live channels and stops once
         * it has them, so the size costs download time, not memory: the cap
         * is the guide's. A provider login skips that download altogether (Xtream.kt).
         */
        const val MAX_PLAYLIST_BYTES = 512L * 1024 * 1024
        /** A live list or category list from a provider's API: a few MB even for big providers. */
        const val MAX_XTREAM_BYTES = 64L * 1024 * 1024
        const val MAX_GUIDE_BYTES = 400L * 1024 * 1024
        /** Decompressed ceilings: a gzip bomb passes the download cap. */
        const val MAX_PLAYLIST_TEXT_BYTES = 1536L * 1024 * 1024
        const val MAX_GUIDE_XML_BYTES = 1536L * 1024 * 1024
        private const val GUIDE_BUDGET_MS = 3 * 60_000L
        private const val WINDOW_BEFORE_MS = 4 * 3600_000L
        private const val GENERIC = "Couldn't read it. Check the link and try again."

        /** Same window as guideWindow() in guide.mjs: four hours ago to the end of tomorrow, local. */
        fun window(now: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Pair<Long, Long> {
            val cal = Calendar.getInstance(zone).apply {
                timeInMillis = now
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                add(Calendar.DAY_OF_MONTH, 2)
            }
            return (now - WINDOW_BEFORE_MS) to cal.timeInMillis
        }

        /** Guides are served gzipped as often as not, with or without saying so: go by the magic bytes. */
        fun maybeGunzip(raw: InputStream): InputStream {
            val buf = if (raw.markSupported()) raw else BufferedInputStream(raw, 64 * 1024)
            buf.mark(2)
            val b0 = buf.read()
            val b1 = buf.read()
            buf.reset()
            return if (b0 == 0x1f && b1 == 0x8b) BufferedInputStream(GZIPInputStream(buf, 64 * 1024), 64 * 1024) else buf
        }
    }
}

/**
 * HTTP(S) with every redirect hop re-checked by SafeUrl, timeouts, a byte cap and an overall ceiling.
 *
 * What ends a slow download is the server going quiet: [READ_TIMEOUT_MS] with no bytes. A fixed
 * clock cut off downloads that were still moving — 150 s in 1.4.4, 5 minutes in 1.4.5 and 1.5.1,
 * both "The download took too long." on a big provider M3U — so [DEADLINE_MS] is only a ceiling
 * for a server that trickles a byte at a time, far past any real download.
 */
class HttpOpener(
    private val deadlineMs: Long = DEADLINE_MS,
) : Importer.Opener {
    override fun open(url: String, maxBytes: Long, cancelled: () -> Boolean): InputStream {
        val deadline = System.currentTimeMillis() + deadlineMs
        var current = url
        repeat(MAX_HOPS + 1) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept-Encoding", "gzip")
            }
            val code = try { conn.responseCode } catch (e: IOException) { conn.disconnect(); throw e }
            if (code in 300..399) {
                val next = conn.getHeaderField("Location")
                conn.disconnect()
                if (next == null) throw Importer.ImportError("The server sent a broken redirect.")
                val safe = SafeUrl.check(URL(URL(current), next).toString())
                if (!safe.ok) throw Importer.ImportError("The link redirects somewhere Core Line won't follow.")
                current = safe.url
                return@repeat
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw Importer.ImportError(
                    when (code) {
                        401, 403 -> "The provider refused the request (HTTP $code). Check the account in the link."
                        404 -> "Nothing at that link (HTTP 404)."
                        else -> "The server answered HTTP $code."
                    },
                )
            }
            val len = conn.contentLengthLong
            if (len > maxBytes) { conn.disconnect(); throw Importer.ImportError("That file is too large (over ${maxBytes / (1024 * 1024)} MB).") }
            return Guarded(conn.inputStream, maxBytes, deadline, cancelled) { conn.disconnect() }
        }
        throw Importer.ImportError("The link redirects too many times.")
    }

    /** Fails the read once past the byte cap or the deadline, and stops on cancel. */
    private class Guarded(
        stream: InputStream,
        private val maxBytes: Long,
        private val deadline: Long,
        private val cancelled: () -> Boolean,
        private val onClose: () -> Unit,
    ) : FilterInputStream(stream) {
        private var total = 0L

        private fun check(n: Int): Int {
            if (n > 0) total += n
            if (total > maxBytes) throw Importer.ImportError("That file is too large (over ${maxBytes / (1024 * 1024)} MB).")
            if (System.currentTimeMillis() > deadline) throw Importer.ImportError("The download ran past 30 minutes.")
            if (cancelled()) throw Importer.ImportError("Cancelled.")
            return n
        }

        override fun read(): Int {
            val b = super.read()
            if (b >= 0) check(1)
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int = check(super.read(b, off, len))

        override fun close() {
            try { super.close() } finally { onClose() }
        }
    }

    companion object {
        private const val MAX_HOPS = 5
        /** Keep under the page's wait (native-import.js MAX_WAIT_MS, with the guide's 3 min budget). */
        const val DEADLINE_MS = 30 * 60_000L
        /** Keep under the page's patience with a job that shows no progress (native-import.js IDLE_MS). */
        const val READ_TIMEOUT_MS = 60_000
        private const val USER_AGENT = "CoreLine/1.0 (+https://github.com/brevityA/CoreBuildsApps)"
    }
}
