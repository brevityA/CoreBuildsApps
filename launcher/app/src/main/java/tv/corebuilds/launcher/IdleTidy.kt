package tv.corebuilds.launcher

import android.content.Context
import android.content.pm.ApplicationInfo
import android.media.AudioManager

/**
 * Freeing memory while no one is using the TV: when Home sits untouched, the screen goes off, a
 * screensaver starts, or a little after you come back to Home from an app. It stops background
 * apps through Core's ADB link, as the This TV widget's Free memory does, and leaves alone:
 *
 * - everything [AppSwitcher.keep] keeps (Core, its add-ons, the keyboard, accessibility services,
 *   Home apps, voice search, Core EQ, the Play Store), and every system app;
 * - anything playing (a media session in the playing state), any app running a foreground service
 *   (downloads, radio that shows no media session, VPNs), the last app used, and the apps on the
 *   keep list ("Keep running" on an app's page).
 *
 * With any sound playing it does nothing at all, and it runs at most once every [MIN_GAP_MS].
 * Without the ADB link only Core's own caches are let go.
 */
internal object IdleTidy {
    const val FILE = "idle_tidy"
    private const val LOG = "idle_tidy_log"
    private const val KEY_ON = "on"
    private const val KEY_WAIT = "wait_min"
    private const val KEY_KEEP = "keep"
    const val MIN_GAP_MS = 15 * 60_000L
    const val AFTER_APP_MS = 30_000L
    private const val ADB_WAIT_MS = 4_000
    val WAITS = listOf(5, 10, 20, 30)
    const val DEFAULT_WAIT = 10

    enum class Reason { IDLE, SCREEN_OFF, SCREENSAVER, LEFT_APP }

    data class Report(val at: Long, val reason: Reason, val freedBytes: Long, val apps: Int, val adb: Boolean)

    private const val SERVICES_MARK = "__core_services__"
    private const val SESSIONS_MARK = "__core_sessions__"

    /** One ADB call: recents and processes (as the App switcher reads them), foreground services, media sessions; filtered on the TV so only the lines read come back. */
    val SURVEY = AppSwitcher.RECENTS + " ; echo $SERVICES_MARK ; dumpsys activity services | grep -E 'ServiceRecord|isForeground=true'" +
        " ; echo $SESSIONS_MARK ; dumpsys media_session | grep -E 'package=|state=PlaybackState'"

    private val SERVICE = Regex("""\* ServiceRecord\{\S+ u\d+ ([\w.]+)/""")
    private val SESSION_PACKAGE = Regex("""^\s*package=([\w.]+)""")
    private val PLAYING = Regex("""state=PlaybackState \{state=3[,}]""")

    /** Packages running a foreground service, from `dumpsys activity services`. */
    fun foregroundServices(output: String): Set<String> {
        val out = HashSet<String>()
        var current: String? = null
        for (line in output.lineSequence()) {
            SERVICE.find(line)?.let { current = it.groupValues[1]; return@let }
            if (current != null && line.contains("isForeground=true")) out += current!!
        }
        return out
    }

    /** Packages whose media session is playing, from `dumpsys media_session`. */
    fun playingSessions(output: String): Set<String> {
        val out = HashSet<String>()
        var current: String? = null
        for (line in output.lineSequence()) {
            SESSION_PACKAGE.find(line)?.let { current = it.groupValues[1]; return@let }
            if (current != null && PLAYING.containsMatchIn(line)) out += current!!
        }
        return out
    }

    data class Survey(val open: List<String>, val foreground: Set<String>, val playing: Set<String>)

    fun parseSurvey(output: String): Survey {
        val recents = output.substringBefore(SERVICES_MARK)
        val services = output.substringAfter(SERVICES_MARK, "").substringBefore(SESSIONS_MARK)
        val sessions = output.substringAfter(SESSIONS_MARK, "")
        return Survey(AppSwitcher.parseRecents(recents), foregroundServices(services), playingSessions(sessions))
    }

    /**
     * What gets stopped: the open apps, newest first, less everything kept. [last] (the app used
     * most recently) always stays, so going back to it is instant.
     */
    fun victims(survey: Survey, keep: Set<String>, system: (String) -> Boolean, last: String?): List<String> {
        val newest = last ?: survey.open.firstOrNull()
        return AppSwitcher.stoppable(survey.open, keep)
            .filter { it != newest && it !in survey.foreground && it !in survey.playing && !system(it) }
    }

    /** Whether a run now is allowed: on, nothing heard playing, and the last one long enough ago. */
    fun due(on: Boolean, soundPlaying: Boolean, lastAt: Long, now: Long): Boolean =
        on && !soundPlaying && (lastAt == 0L || now - lastAt >= MIN_GAP_MS || now < lastAt)

    // ------------------------------------------------------------------ settings

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun log(c: Context) = c.getSharedPreferences(LOG, Context.MODE_PRIVATE)

    fun on(c: Context) = prefs(c).getBoolean(KEY_ON, true)
    fun setOn(c: Context, on: Boolean) = prefs(c).edit().putBoolean(KEY_ON, on).apply()
    fun waitMinutes(c: Context) = prefs(c).getInt(KEY_WAIT, DEFAULT_WAIT).takeIf { it in WAITS } ?: DEFAULT_WAIT
    fun setWaitMinutes(c: Context, m: Int) = prefs(c).edit().putInt(KEY_WAIT, m).apply()
    fun keepList(c: Context): Set<String> = prefs(c).getStringSet(KEY_KEEP, null)?.toSet() ?: emptySet()
    fun kept(c: Context, pkg: String) = pkg in keepList(c)
    fun setKept(c: Context, pkg: String, keep: Boolean) =
        prefs(c).edit().putStringSet(KEY_KEEP, if (keep) keepList(c) + pkg else keepList(c) - pkg).apply()

    fun last(c: Context): Report? {
        val p = log(c)
        val at = p.getLong("at", 0L).takeIf { it > 0 } ?: return null
        val reason = Reason.entries.firstOrNull { it.name == p.getString("reason", null) } ?: Reason.IDLE
        return Report(at, reason, p.getLong("freed", 0L), p.getInt("apps", 0), p.getBoolean("adb", false))
    }

    private fun save(c: Context, r: Report) = log(c).edit().putLong("at", r.at).putString("reason", r.reason.name)
        .putLong("freed", r.freedBytes).putInt("apps", r.apps).putBoolean("adb", r.adb).apply()

    fun soundPlaying(c: Context): Boolean = try {
        c.getSystemService(AudioManager::class.java)?.isMusicActive == true
    } catch (_: RuntimeException) { false }

    private fun isSystem(c: Context, pkg: String): Boolean = try {
        val flags = c.packageManager.getApplicationInfo(pkg, 0).flags
        (flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
    } catch (_: Exception) { true }

    /**
     * Frees memory now, if [due]: call it off the main thread. [trimOwn] lets go of Core's own
     * caches first. Null when nothing ran (off, playing, too soon).
     */
    fun run(c: Context, reason: Reason, lastUsed: String?, now: Long = System.currentTimeMillis(), trimOwn: () -> Unit = {}): Report? {
        val lastAt = last(c)?.at ?: 0L
        if (!due(on(c), soundPlaying(c), lastAt, now)) return null
        val before = AppSwitcher.freeMemory(c)
        trimOwn()
        var apps = 0
        var adb = false
        // Only where the TV already let Core in, and with a short wait: never a prompt on screen.
        val surveyed = if (SelfAdb.trusted(c)) SelfAdb.shell(c, SURVEY, allowWaitMs = ADB_WAIT_MS) else null
        if (surveyed is SelfAdb.Result.Ok) {
            adb = true
            val survey = parseSurvey(surveyed.output)
            val stop = victims(survey, AppSwitcher.keep(c) + keepList(c), { isSystem(c, it) }, lastUsed)
            // Something started playing between the check and now: leave everything.
            if (survey.playing.isEmpty() && !soundPlaying(c)) {
                SelfAdb.shell(c, AppSwitcher.memoryCommand(stop), allowWaitMs = 30_000)
                apps = stop.size
            }
            try { Thread.sleep(900) } catch (_: InterruptedException) { }
        }
        val report = Report(now, reason, (AppSwitcher.freeMemory(c) - before).coerceAtLeast(0L), apps, adb)
        save(c, report)
        return report
    }
}
