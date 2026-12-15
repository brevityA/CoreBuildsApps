package tv.corebuilds.launcher

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.InputStream
import java.util.Calendar
import java.util.TimeZone

/**
 * XMLTV for Live TV's guide. A provider's guide is often 100–300 MB for a week of every
 * channel; this streams it and keeps only programmes inside the window, for channels in the
 * lineup, so memory holds the part the guide shows and nothing else.
 *
 * Guide channels match lineup channels by id (tvg-id / epg_channel_id), or failing that by
 * display name, both case-blind. [wanted] maps that lowercased key to the lineup channel ids.
 */
internal object Xmltv {
    const val MAX_PROGRAMMES = 80_000
    private const val MAX_TITLE = 120
    private const val MAX_DESC = 300

    fun parse(
        input: InputStream,
        wanted: Map<String, List<String>>,
        windowStart: Long,
        windowEnd: Long,
        maxProgrammes: Int = MAX_PROGRAMMES,
    ): Map<String, List<LiveTv.Programme>> {
        val xpp = XmlPullParserFactory.newInstance().newPullParser()
        xpp.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        xpp.setInput(input, null)
        // A guide channel id → the lineup channels it feeds, found by id or by display name.
        val route = HashMap<String, List<String>>()
        val out = HashMap<String, MutableList<LiveTv.Programme>>()
        var kept = 0
        var sawTv = false
        var ev = xpp.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) when (xpp.name) {
                "tv" -> sawTv = true
                "channel" -> {
                    val id = xpp.getAttributeValue(null, "id")?.trim().orEmpty()
                    val names = ArrayList<String>(2)
                    while (true) {
                        val e = xpp.next()
                        if (e == XmlPullParser.END_DOCUMENT || (e == XmlPullParser.END_TAG && xpp.name == "channel")) break
                        if (e == XmlPullParser.START_TAG && xpp.name == "display-name") names += readText(xpp, "display-name")
                    }
                    if (id.isNotEmpty() && id !in route) {
                        val hit = wanted[id.lowercase()] ?: names.firstNotNullOfOrNull { wanted[it.lowercase()] }
                        if (hit != null) route[id] = hit
                    }
                }
                "programme" -> {
                    val ch = xpp.getAttributeValue(null, "channel")?.trim().orEmpty()
                    val targets = route[ch] ?: wanted[ch.lowercase()]
                    val start = time(xpp.getAttributeValue(null, "start"))
                    val stop = time(xpp.getAttributeValue(null, "stop"))
                    if (targets == null || start == null || stop == null || stop <= windowStart || start >= windowEnd || kept >= maxProgrammes) {
                        skip(xpp)
                    } else {
                        var title = ""
                        var desc = ""
                        while (true) {
                            val e = xpp.next()
                            if (e == XmlPullParser.END_DOCUMENT || (e == XmlPullParser.END_TAG && xpp.name == "programme")) break
                            if (e == XmlPullParser.START_TAG) when (xpp.name) {
                                "title" -> if (title.isEmpty()) title = readText(xpp, "title")
                                "desc" -> if (desc.isEmpty()) desc = readText(xpp, "desc")
                                else -> skip(xpp)
                            }
                        }
                        if (title.isNotBlank()) {
                            val p = LiveTv.Programme(start, stop, title.take(MAX_TITLE), desc.take(MAX_DESC))
                            for (t in targets) out.getOrPut(t) { ArrayList() }.add(p)
                            kept++
                        }
                    }
                }
            }
            ev = xpp.next()
        }
        if (!sawTv) throw LiveTv.LiveError("The guide link isn't an XMLTV guide.")
        return out.mapValues { (_, list) -> list.sortedBy { it.start }.distinctBy { it.start } }
    }

    private fun readText(xpp: XmlPullParser, tag: String): String {
        val sb = StringBuilder()
        while (true) {
            val e = xpp.next()
            if (e == XmlPullParser.END_DOCUMENT || (e == XmlPullParser.END_TAG && xpp.name == tag)) break
            if ((e == XmlPullParser.TEXT || e == XmlPullParser.ENTITY_REF) && sb.length < MAX_DESC * 2) sb.append(xpp.text)
        }
        return sb.toString().replace(SPACES, " ").trim()
    }

    /** Skips the element the parser is on, children and all. */
    private fun skip(xpp: XmlPullParser) {
        var depth = 1
        while (depth > 0) {
            when (xpp.next()) {
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> return
            }
        }
    }

    private val SPACES = Regex("\\s+")
    private val PATTERN = Regex("""^(\d{4})(\d{2})(\d{2})(\d{2})?(\d{2})?(\d{2})?\s*(?:([+-])(\d{2}):?(\d{2}))?""")

    /** XMLTV time (`YYYYMMDDhhmmss +hhmm`, offset optional, UTC when missing) in UTC ms; from Core Line's XmltvTime. */
    fun time(raw: String?): Long? {
        val m = PATTERN.find(raw?.trim() ?: return null) ?: return null
        val g = m.groupValues
        val month = g[2].toInt(); val day = g[3].toInt()
        val hour = g[4].ifEmpty { "0" }.toInt(); val minute = g[5].ifEmpty { "0" }.toInt(); val second = g[6].ifEmpty { "0" }.toInt()
        if (month !in 1..12 || day !in 1..31 || hour > 23 || minute > 59 || second > 60) return null
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear(); isLenient = false
            set(g[1].toInt(), month - 1, day, hour, minute, second)
        }
        var ms = try { cal.timeInMillis } catch (_: IllegalArgumentException) { return null }
        if (g[7].isNotEmpty()) {
            val offH = g[8].toInt(); val offM = g[9].toInt()
            if (offH > 14 || offM > 59) return null
            val off = (offH * 60 + offM) * 60_000L
            ms -= if (g[7] == "+") off else -off
        }
        return ms
    }
}
