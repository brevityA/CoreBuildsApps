package tv.corebuilds.launcher

import android.content.Intent
import android.provider.Settings
import java.util.Locale

/**
 * Core's own search: what you type is matched against apps, the TV's settings
 * pages, its HDMI inputs and Core's own pages, worked out as a sum, or read as
 * a Downloader code. The last result always hands the words to Google TV's
 * search, so nothing is lost by searching here first. Pure: no Android calls,
 * so the matching is tested without a device.
 */
internal object SmartSearch {
    enum class Kind { APP, INPUT, SETTING, CORE, SUM, DOWNLOADER, WEB }

    sealed class Target {
        data class App(val packageName: String) : Target()
        data class Input(val id: String) : Target()
        data class SystemPage(val action: String) : Target()
        data class CorePage(val page: CorePageId) : Target()
        /** One row inside Customise: the row picked on each page down to it ([SidePanel.route]). */
        data class CoreSetting(val path: List<Int>, val names: List<String>) : Target()
        data class Downloader(val code: String) : Target()
        data class Web(val query: String) : Target()
        object None : Target()
    }

    /** Core's pages a search can open. */
    enum class CorePageId { CUSTOMISE, QUICK_SETTINGS, COLOURS, LAYOUT, BACKGROUND, REMOTE, TUNE, STATUS, UPDATES }

    data class Result(val kind: Kind, val title: String, val meta: String?, val target: Target, val score: Int)

    data class AppEntry(val packageName: String, val label: String)
    data class InputEntry(val id: String, val label: String, val device: String?)

    /** A TV settings page, found by any of its words. */
    data class SettingEntry(val title: Int, val words: List<String>, val action: String)

    /**
     * A row of Customise, as read by [SidePanel.crawl]: its name and description in the
     * TV's language, the pages above it ("Customise", "Look"), and the route back to it.
     */
    data class SettingRow(val title: String, val meta: String?, val trail: List<String>, val path: List<Int>, val names: List<String>)

    /** Core pages, found by any of their words. */
    data class CoreEntry(val title: Int, val words: List<String>, val page: CorePageId)

    val SETTINGS = listOf(
        SettingEntry(R.string.search_bluetooth, listOf("bluetooth", "bt", "pair", "remote", "headphones", "controller"), Settings.ACTION_BLUETOOTH_SETTINGS),
        SettingEntry(R.string.search_network, listOf("wifi", "wi-fi", "network", "internet", "ethernet"), Settings.ACTION_WIFI_SETTINGS),
        SettingEntry(R.string.search_display, listOf("display", "resolution", "hdr", "screen", "picture"), Settings.ACTION_DISPLAY_SETTINGS),
        SettingEntry(R.string.search_sound, listOf("sound", "audio", "volume", "speaker", "arc", "earc"), Settings.ACTION_SOUND_SETTINGS),
        SettingEntry(R.string.search_date_time, listOf("date", "time", "clock", "timezone"), Settings.ACTION_DATE_SETTINGS),
        SettingEntry(R.string.search_apps, listOf("apps", "applications", "uninstall", "storage"), Settings.ACTION_APPLICATION_SETTINGS),
        SettingEntry(R.string.search_accessibility, listOf("accessibility", "captions", "subtitles", "talkback"), Settings.ACTION_ACCESSIBILITY_SETTINGS),
        SettingEntry(R.string.search_screensaver, listOf("screensaver", "ambient", "dream", "sleep"), Settings.ACTION_DREAM_SETTINGS),
        SettingEntry(R.string.search_about, listOf("about", "version", "update", "system", "android"), Settings.ACTION_DEVICE_INFO_SETTINGS),
        SettingEntry(R.string.search_keyboard, listOf("keyboard", "input method", "language"), Settings.ACTION_INPUT_METHOD_SETTINGS),
        SettingEntry(R.string.search_developer, listOf("developer", "adb", "debugging"), Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
        SettingEntry(R.string.search_all_settings, listOf("settings", "setting", "options"), Settings.ACTION_SETTINGS),
    )

    val CORE = listOf(
        CoreEntry(R.string.search_customise, listOf("customise", "customize", "core", "launcher"), CorePageId.CUSTOMISE),
        CoreEntry(R.string.search_quick_settings, listOf("quick", "qs", "panel"), CorePageId.QUICK_SETTINGS),
        CoreEntry(R.string.search_colours, listOf("colour", "color", "theme", "accent", "colour blind", "color blind"), CorePageId.COLOURS),
        CoreEntry(R.string.search_layout, listOf("layout", "rows", "row", "favourites", "favorites"), CorePageId.LAYOUT),
        CoreEntry(R.string.search_background, listOf("background", "wallpaper", "motion"), CorePageId.BACKGROUND),
        CoreEntry(R.string.search_remote, listOf("remote", "buttons", "button", "remap", "keys"), CorePageId.REMOTE),
        CoreEntry(R.string.search_tune, listOf("tune", "speed", "faster", "memory", "ram", "clean", "slow"), CorePageId.TUNE),
        CoreEntry(R.string.search_status, listOf("home", "default", "setup", "status"), CorePageId.STATUS),
        CoreEntry(R.string.search_updates, listOf("update", "updates", "version", "new"), CorePageId.UPDATES),
    )

    private const val MAX = 12

    /** Titles come from [context] in the TV's language; the English words still match too, so "blu" finds Bluetooth anywhere. */
    fun search(
        context: android.content.Context,
        query: String,
        apps: List<AppEntry>,
        inputs: List<InputEntry>,
        settings: List<SettingRow> = emptyList(),
    ): List<Result> {
        val q = normal(query)
        if (q.isEmpty()) return emptyList()
        val out = ArrayList<Result>()

        downloaderCode(q)?.let { out += Result(Kind.DOWNLOADER, context.getString(R.string.search_downloader_title, it), context.getString(R.string.search_downloader_meta), Target.Downloader(it), 95) }
        calculate(query)?.let { v ->
            out += Result(Kind.SUM, "= ${format(v)}", query.trim(), Target.None, 100)
        }

        for (app in apps) {
            val s = score(q, normal(app.label))
            if (s > 0) out += Result(Kind.APP, app.label, null, Target.App(app.packageName), s)
        }
        for (input in inputs) {
            val name = listOfNotNull(input.device, input.label).joinToString(" ")
            val s = maxOf(score(q, normal(name)), score(q, normal(input.label.replace(" ", ""))))
            if (s > 0) out += Result(Kind.INPUT, input.device ?: input.label, input.label, Target.Input(input.id), s - 1)
        }
        for (e in SETTINGS) {
            val title = context.getString(e.title)
            val s = e.words.maxOf { score(q, it) }.coerceAtLeast(score(q, normal(title)))
            if (s > 0) out += Result(Kind.SETTING, title, context.getString(R.string.search_meta_tv), Target.SystemPage(e.action), s - 2)
        }
        for (e in CORE) {
            val title = context.getString(e.title)
            val s = e.words.maxOf { score(q, it) }.coerceAtLeast(score(q, normal(title)))
            if (s > 0) out += Result(Kind.CORE, title, context.getString(R.string.search_meta_core), Target.CorePage(e.page), s - 3)
        }
        out += settingResults(q, settings)
        val best = out.sortedWith(compareByDescending<Result> { it.score }.thenBy { it.title.lowercase(Locale.ROOT) })
            .distinctBy { it.kind to it.title }.take(MAX - 1)
        return best + Result(Kind.WEB, context.getString(R.string.search_web_title, query.trim()), context.getString(R.string.search_web_meta), Target.Web(query.trim()), 0)
    }

    /**
     * Customise's own rows: by name first, then by a word of the description ("clock" finds the
     * row that mentions the clock). Below apps and TV pages of the same strength, one result per
     * name and place, and a page's own row wins over the same name inside it.
     */
    internal fun settingResults(q: String, rows: List<SettingRow>): List<Result> {
        if (q.length < 2) return emptyList()
        return rows.mapNotNull { r ->
            val byName = score(q, normal(r.title))
            val byMeta = if (q.length >= 3 && r.meta != null && normal(r.meta).split(' ').any { it.startsWith(q) }) 40 else 0
            val s = maxOf(byName, byMeta)
            if (s == 0) return@mapNotNull null
            Result(Kind.CORE, r.title, r.trail.joinToString(TRAIL), Target.CoreSetting(r.path, r.names), s - 4 - r.trail.size)
        }.distinctBy { it.title.lowercase(Locale.ROOT) to it.meta }
    }

    /** "Customise › Look". */
    const val TRAIL = "  \u203A  "

    /** 0 = no match. Whole word 90, starts with 80, a word starts with 70, initials 60, contains 50. */
    internal fun score(q: String, name: String): Int {
        if (q.isEmpty() || name.isEmpty()) return 0
        if (name == q) return 90
        if (name.startsWith(q)) return 80
        val words = name.split(' ', '-', '.', '+').filter { it.isNotEmpty() }
        if (words.any { it.startsWith(q) }) return 70
        if (q.length >= 2 && words.size >= q.length && words.joinToString("") { it.take(1) }.startsWith(q)) return 60
        if (q.length >= 3 && name.contains(q)) return 50
        return 0
    }

    private fun normal(s: String) = s.lowercase(Locale.ROOT).trim().replace(Regex("\\s+"), " ")

    /** "downloader 9745273", "dl 9745273", or 5 to 8 digits alone. */
    internal fun downloaderCode(q: String): String? {
        Regex("^(?:downloader|dl|code)\\s*(\\d{4,8})$").find(q)?.let { return it.groupValues[1] }
        return Regex("^\\d{5,8}$").find(q)?.value
    }

    private fun format(v: Double): String =
        if (v == Math.floor(v) && !v.isInfinite() && kotlin.math.abs(v) < 1e15) v.toLong().toString()
        else String.format(Locale.ROOT, "%.6f", v).trimEnd('0').trimEnd('.')

    /** A sum: numbers with + - * x / % ^ and brackets. Null when it is not one (or a bare number). */
    internal fun calculate(text: String): Double? {
        val s = text.lowercase(Locale.ROOT).replace("×", "*").replace("÷", "/").replace(" ", "")
            .replace(Regex("(?<=[0-9).])x(?=[0-9(.])"), "*")
        if (s.isEmpty() || !s.all { it.isDigit() || it in "+-*/%^().," } || s.none { it in "+-*/%^" }) return null
        return try {
            val p = Parser(s.replace(',', '.'))
            val v = p.expr()
            if (p.pos != p.s.length || v.isNaN() || v.isInfinite()) null else v
        } catch (_: RuntimeException) {
            null
        }
    }

    private class Parser(val s: String) {
        var pos = 0
        fun expr(): Double {
            var v = term()
            while (pos < s.length && (s[pos] == '+' || s[pos] == '-')) { val op = s[pos++]; val r = term(); v = if (op == '+') v + r else v - r }
            return v
        }
        fun term(): Double {
            var v = power()
            while (pos < s.length && (s[pos] == '*' || s[pos] == '/' || s[pos] == '%')) {
                val op = s[pos++]; val r = power()
                v = when (op) { '*' -> v * r; '/' -> v / r; else -> v % r }
            }
            return v
        }
        fun power(): Double {
            val b = unary()
            if (pos < s.length && s[pos] == '^') { pos++; return Math.pow(b, power()) }
            return b
        }
        fun unary(): Double = if (pos < s.length && s[pos] == '-') { pos++; -unary() } else atom()
        fun atom(): Double {
            if (pos < s.length && s[pos] == '(') {
                pos++; val v = expr()
                if (pos >= s.length || s[pos] != ')') throw IllegalArgumentException("bracket")
                pos++; return v
            }
            val start = pos
            while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
            if (start == pos) throw IllegalArgumentException("number")
            return s.substring(start, pos).toDouble()
        }
    }

    /** Google TV's search, with the words already in. */
    fun webIntent(query: String): Intent =
        Intent(android.app.SearchManager.INTENT_ACTION_GLOBAL_SEARCH).putExtra(android.app.SearchManager.QUERY, query)

    const val DOWNLOADER = "com.esaba.downloader"

    // ------------------------------------------------------------ recent

    /** How many recent results the empty sheet shows. */
    const val RECENT_MAX = 5

    /**
     * One run result as a line for storage: kind, title, meta, target, joined
     * by a unit separator. Sums are never kept; a web search keeps its words.
     */
    fun encode(r: Result): String? {
        val target = when (val t = r.target) {
            is Target.App -> "app:${t.packageName}"
            is Target.Input -> "input:${t.id}"
            is Target.SystemPage -> "sys:${t.action}"
            is Target.CorePage -> "core:${t.page.name}"
            is Target.CoreSetting -> "set:" + t.path.joinToString(",") + ROUTE + t.names.joinToString(ROUTE)
            is Target.Downloader -> "dl:${t.code}"
            is Target.Web -> "web:${t.query}"
            Target.None -> return null
        }
        return listOf(r.kind.name, r.title, r.meta.orEmpty(), target).joinToString(SEP)
    }

    fun decode(line: String): Result? {
        val parts = line.split(SEP)
        if (parts.size != 4) return null
        val kind = Kind.entries.firstOrNull { it.name == parts[0] } ?: return null
        val (type, value) = parts[3].split(":", limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } ?: return null
        if (value.isEmpty()) return null
        val target = when (type) {
            "app" -> Target.App(value)
            "input" -> Target.Input(value)
            "sys" -> Target.SystemPage(value)
            "core" -> CorePageId.entries.firstOrNull { it.name == value }?.let { Target.CorePage(it) } ?: return null
            "set" -> {
                val parts2 = value.split(ROUTE)
                val path = parts2.first().split(",").map { it.toIntOrNull() ?: return null }
                val names = parts2.drop(1)
                if (path.isEmpty() || names.size != path.size) return null
                Target.CoreSetting(path, names)
            }
            "dl" -> Target.Downloader(value)
            "web" -> Target.Web(value)
            else -> return null
        }
        return Result(kind, parts[1], parts[2].ifEmpty { null }, target, 0)
    }

    /** [r] put first in [recent], without repeats, at most [RECENT_MAX]. */
    fun remember(recent: List<Result>, r: Result): List<Result> =
        if (encode(r) == null) recent
        else (listOf(r.copy(score = 0)) + recent.filter { it.target != r.target }).take(RECENT_MAX)

    /** Recent results that can still run: an app or input that has gone is dropped. */
    fun stillThere(recent: List<Result>, apps: List<AppEntry>, inputs: List<InputEntry>): List<Result> = recent.filter { r ->
        when (val t = r.target) {
            is Target.App -> apps.any { it.packageName == t.packageName }
            is Target.Input -> inputs.any { it.id == t.id }
            else -> true
        }
    }

    /** Record separator, between the steps of a remembered Customise route. */
    private const val ROUTE = "\u001E"

    /** Unit separator: no title, meta or package name contains it. */
    private const val SEP = "\u001F"
}
