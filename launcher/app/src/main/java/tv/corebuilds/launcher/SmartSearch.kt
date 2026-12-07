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
    data class SettingEntry(val title: String, val words: List<String>, val action: String)

    /** Core pages, found by any of their words. */
    data class CoreEntry(val title: String, val words: List<String>, val page: CorePageId)

    val SETTINGS = listOf(
        SettingEntry("Bluetooth", listOf("bluetooth", "bt", "pair", "remote", "headphones", "controller"), Settings.ACTION_BLUETOOTH_SETTINGS),
        SettingEntry("Wi-Fi and network", listOf("wifi", "wi-fi", "network", "internet", "ethernet"), Settings.ACTION_WIFI_SETTINGS),
        SettingEntry("Display", listOf("display", "resolution", "hdr", "screen", "picture"), Settings.ACTION_DISPLAY_SETTINGS),
        SettingEntry("Sound", listOf("sound", "audio", "volume", "speaker", "arc", "earc"), Settings.ACTION_SOUND_SETTINGS),
        SettingEntry("Date and time", listOf("date", "time", "clock", "timezone"), Settings.ACTION_DATE_SETTINGS),
        SettingEntry("Apps", listOf("apps", "applications", "uninstall", "storage"), Settings.ACTION_APPLICATION_SETTINGS),
        SettingEntry("Accessibility", listOf("accessibility", "captions", "subtitles", "talkback"), Settings.ACTION_ACCESSIBILITY_SETTINGS),
        SettingEntry("Screensaver", listOf("screensaver", "ambient", "dream", "sleep"), Settings.ACTION_DREAM_SETTINGS),
        SettingEntry("About this TV", listOf("about", "version", "update", "system", "android"), Settings.ACTION_DEVICE_INFO_SETTINGS),
        SettingEntry("Keyboard", listOf("keyboard", "input method", "language"), Settings.ACTION_INPUT_METHOD_SETTINGS),
        SettingEntry("Developer options", listOf("developer", "adb", "debugging"), Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
        SettingEntry("All settings", listOf("settings", "setting", "options"), Settings.ACTION_SETTINGS),
    )

    val CORE = listOf(
        CoreEntry("Customise Core", listOf("customise", "customize", "core", "launcher"), CorePageId.CUSTOMISE),
        CoreEntry("Quick settings", listOf("quick", "qs", "panel"), CorePageId.QUICK_SETTINGS),
        CoreEntry("Colours", listOf("colour", "color", "theme", "accent", "colour blind", "color blind"), CorePageId.COLOURS),
        CoreEntry("Layout and rows", listOf("layout", "rows", "row", "favourites", "favorites"), CorePageId.LAYOUT),
        CoreEntry("Background and wallpaper", listOf("background", "wallpaper", "motion"), CorePageId.BACKGROUND),
        CoreEntry("Remote buttons", listOf("remote", "buttons", "button", "remap", "keys"), CorePageId.REMOTE),
        CoreEntry("Tune this box", listOf("tune", "speed", "faster", "memory", "ram", "clean", "slow"), CorePageId.TUNE),
        CoreEntry("Core on this TV", listOf("home", "default", "setup", "status"), CorePageId.STATUS),
        CoreEntry("Core updates", listOf("update", "updates", "version", "new"), CorePageId.UPDATES),
    )

    private const val MAX = 12

    fun search(query: String, apps: List<AppEntry>, inputs: List<InputEntry>): List<Result> {
        val q = normal(query)
        if (q.isEmpty()) return emptyList()
        val out = ArrayList<Result>()

        downloaderCode(q)?.let { out += Result(Kind.DOWNLOADER, "Downloader code $it", "Opens Downloader with this code", Target.Downloader(it), 95) }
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
            val s = e.words.maxOf { score(q, it) }.coerceAtLeast(score(q, normal(e.title)))
            if (s > 0) out += Result(Kind.SETTING, e.title, "TV settings", Target.SystemPage(e.action), s - 2)
        }
        for (e in CORE) {
            val s = e.words.maxOf { score(q, it) }.coerceAtLeast(score(q, normal(e.title)))
            if (s > 0) out += Result(Kind.CORE, e.title, "Core", Target.CorePage(e.page), s - 3)
        }
        val best = out.sortedWith(compareByDescending<Result> { it.score }.thenBy { it.title.lowercase(Locale.ROOT) })
            .distinctBy { it.kind to it.title }.take(MAX - 1)
        return best + Result(Kind.WEB, "Search Google TV for “${query.trim()}”", "Shows, films and the web", Target.Web(query.trim()), 0)
    }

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

    /** Unit separator: no title, meta or package name contains it. */
    private const val SEP = "\u001F"
}
