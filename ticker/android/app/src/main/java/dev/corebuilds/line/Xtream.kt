package dev.corebuilds.line

import java.io.Reader

/**
 * Live channels straight from a provider's login, instead of its full M3U.
 *
 * Most provider links are an Xtream-style login, `…/get.php?username=…&password=…&type=m3u_plus`.
 * That M3U carries every movie and series episode too: often hundreds of MB that Core Line reads
 * only to skip, and on a slow provider the download alone can run past 10 minutes. The same login
 * answers `player_api.php?action=get_live_streams` with the live channels only — usually a few MB —
 * and the stream links follow a fixed pattern, `…/live/<user>/<pass>/<id>.<ext>`, which is what
 * the M3U itself lists for them.
 *
 * Any failure here is quiet: the importer falls back to the M3U, so a provider that turned the API
 * off imports exactly as before. Nothing here logs a URL; the login is in every one of them.
 */
object Xtream {
    data class Login(
        /** `scheme://host[:port]/[prefix/]`, always ending in `/`. */
        val base: String,
        /** The query's own `username=…&password=…`, still percent-encoded, for API calls. */
        val authQuery: String,
        /** Decoded, for the stream path. */
        val user: String,
        val pass: String,
        /** `ts` unless the link asked for HLS. */
        val ext: String,
    ) {
        fun streamsUrl() = "${base}player_api.php?$authQuery&action=get_live_streams"
        fun categoriesUrl() = "${base}player_api.php?$authQuery&action=get_live_categories"
        fun guideUrl() = "${base}xmltv.php?$authQuery"
        fun streamUrl(id: String) = "${base}live/${segment(user)}/${segment(pass)}/$id.$ext"
    }

    data class Stream(val id: String, val name: String, val categoryId: String, val epgId: String)

    /** The login in [url], or null when it is not a `get.php` link with a user and a password. */
    fun detect(url: String): Login? {
        val m = LINK.matchEntire(url.trim()) ?: return null
        val (origin, prefix, query) = m.destructured
        var userRaw: String? = null
        var passRaw: String? = null
        var output = ""
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val key = pair.substring(0, eq).lowercase()
            val value = pair.substring(eq + 1)
            when (key) {
                "username" -> if (userRaw == null) userRaw = value
                "password" -> if (passRaw == null) passRaw = value
                "output" -> output = value.lowercase()
            }
        }
        val u = userRaw?.takeIf { it.isNotEmpty() } ?: return null
        val p = passRaw?.takeIf { it.isNotEmpty() } ?: return null
        val user = decode(u) ?: return null
        val pass = decode(p) ?: return null
        val ext = if (output == "m3u8" || output == "hls") "m3u8" else "ts"
        return Login("$origin$prefix", "username=$u&password=$p", user, pass, ext)
    }

    /** `[{category_id, category_name}, …]` as id → name, at most [max]. Not an array: empty. */
    fun readCategories(reader: Reader, max: Int = 2000, cancelled: () -> Boolean = { false }): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        FlatJson(reader).eachObject(cancelled) { o ->
            val id = o["category_id"].orEmpty()
            if (id.isNotEmpty() && out.size < max) out.putIfAbsent(id, o["category_name"].orEmpty())
            out.size < max
        }
        return out
    }

    /** Live entries of `get_live_streams`, at most [max]; anything that isn't a live stream is skipped. */
    fun readStreams(reader: Reader, max: Int, cancelled: () -> Boolean = { false }): List<Stream> {
        val out = ArrayList<Stream>()
        FlatJson(reader).eachObject(cancelled) { o ->
            val type = o["stream_type"].orEmpty()
            val id = o["stream_id"].orEmpty()
            if ((type.isEmpty() || type == "live" || type == "created_live") && ID.matches(id)) {
                out.add(Stream(id, o["name"].orEmpty(), o["category_id"].orEmpty(), o["epg_channel_id"].orEmpty()))
            }
            out.size < max
        }
        return out
    }

    private val LINK = Regex("^(https?://[^/?#]+)(/(?:[^?#]*/)?)get\\.php\\?([^#]*)(?:#.*)?$", RegexOption.IGNORE_CASE)
    private val ID = Regex("^[0-9]{1,12}$")

    private fun decode(s: String): String? = try {
        java.net.URLDecoder.decode(s, "UTF-8")
    } catch (_: IllegalArgumentException) {
        null
    }

    /** One path segment: everything but RFC 3986 unreserved characters percent-encoded. */
    internal fun segment(s: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xff
            if (c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code ||
                c == '-'.code || c == '.'.code || c == '_'.code || c == '~'.code
            ) {
                sb.append(c.toChar())
            } else {
                sb.append('%').append(HEX[c shr 4]).append(HEX[c and 15])
            }
        }
        return sb.toString()
    }

    private const val HEX = "0123456789ABCDEF"
}

/**
 * Streams a JSON array of objects and hands over each object's top-level scalars as strings
 * (numbers as written, `true`/`false`, `null` dropped); nested values are skipped. Built for
 * Xtream answers, which can list tens of thousands of entries: one object is held at a time, and
 * every string is cut at [maxString] characters, so a hostile answer can't fill the heap.
 * A top-level value that isn't an array (a login error is an object) yields nothing.
 */
internal class FlatJson(private val input: Reader, private val maxString: Int = 512) {
    class Malformed : java.io.IOException("malformed JSON")

    private var peeked = -2

    private fun next(): Int {
        if (peeked != -2) { val c = peeked; peeked = -2; return c }
        return input.read()
    }

    private fun peek(): Int {
        if (peeked == -2) peeked = input.read()
        return peeked
    }

    private fun skipWs(): Int {
        while (true) {
            val c = peek()
            if (c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code || c == 0xFEFF) next() else return c
        }
    }

    private fun expect(ch: Char) {
        if (skipWs() != ch.code) throw Malformed()
        next()
    }

    /** Calls [each] per object until it answers false or the array ends. */
    fun eachObject(cancelled: () -> Boolean, each: (Map<String, String>) -> Boolean) {
        if (skipWs() != '['.code) return
        next()
        if (skipWs() == ']'.code) return
        while (true) {
            if (cancelled()) return
            val c = skipWs()
            if (c == '{'.code) {
                if (!each(readObject())) return
            } else {
                skipValue()
            }
            when (skipWs()) {
                ','.code -> next()
                ']'.code -> return
                else -> throw Malformed()
            }
        }
    }

    private fun readObject(): Map<String, String> {
        val out = HashMap<String, String>()
        expect('{')
        if (skipWs() == '}'.code) { next(); return out }
        while (true) {
            if (skipWs() != '"'.code) throw Malformed()
            val key = readString()
            expect(':')
            when (skipWs()) {
                '"'.code -> out[key] = readString()
                '{'.code, '['.code -> skipValue()
                else -> readLiteral()?.let { out[key] = it }
            }
            when (skipWs()) {
                ','.code -> next()
                '}'.code -> { next(); return out }
                else -> throw Malformed()
            }
        }
    }

    private fun readString(): String {
        next() // opening quote
        val sb = StringBuilder()
        while (true) {
            val c = next()
            if (c < 0) throw Malformed()
            if (c == '"'.code) return sb.toString()
            val ch = if (c == '\\'.code) escape() else c.toChar()
            if (sb.length < maxString) sb.append(ch)
        }
    }

    private fun escape(): Char = when (val e = next()) {
        '"'.code -> '"'
        '\\'.code -> '\\'
        '/'.code -> '/'
        'b'.code -> '\b'
        'f'.code -> '\u000C'
        'n'.code -> '\n'
        'r'.code -> '\r'
        't'.code -> '\t'
        'u'.code -> {
            var v = 0
            repeat(4) {
                val h = Character.digit(next(), 16)
                if (h < 0) throw Malformed()
                v = v * 16 + h
            }
            v.toChar()
        }
        else -> if (e < 0) throw Malformed() else e.toChar()
    }

    /** A number, true, false or null; null comes back as null. */
    private fun readLiteral(): String? {
        val sb = StringBuilder()
        while (true) {
            val c = peek()
            if (c < 0 || c == ','.code || c == '}'.code || c == ']'.code || c == ' '.code ||
                c == '\n'.code || c == '\r'.code || c == '\t'.code
            ) break
            next()
            if (sb.length < 64) sb.append(c.toChar())
        }
        val s = sb.toString()
        if (s.isEmpty()) throw Malformed()
        return if (s == "null") null else s
    }

    /** Skips one value of any kind, nesting tracked by count rather than recursion. */
    private fun skipValue() {
        when (skipWs()) {
            '"'.code -> { readString(); return }
            '{'.code, '['.code -> {}
            else -> { readLiteral(); return }
        }
        var depth = 0
        while (true) {
            val c = next()
            when {
                c < 0 -> throw Malformed()
                c == '"'.code -> { peeked = c; readString() }
                c == '{'.code || c == '['.code -> depth++
                c == '}'.code || c == ']'.code -> { depth--; if (depth == 0) return }
            }
        }
    }
}
