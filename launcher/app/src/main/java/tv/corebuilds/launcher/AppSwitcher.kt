package tv.corebuilds.launcher

import android.content.Context
import android.content.Intent
import android.os.Environment
import android.os.StatFs
import android.provider.Settings

/**
 * The app switcher: the apps open on this TV, newest first, to jump between, and one button that
 * stops them all and clears every app's cache. Android keeps other apps' tasks private, so the list
 * and the stopping go through Core's own ADB link to this TV ([SelfAdb]); without it the switcher
 * falls back to the apps Core opened itself.
 *
 * Some apps are always left running, because stopping them would break the TV under you: Core and
 * its key service, the keyboard, every accessibility service, any Home app, the voice assistant and
 * system apps (uid below 10000).
 */
internal object AppSwitcher {
    private const val PROCESSES_MARK = "__core_processes__"
    /**
     * Recent tasks, then every running process. Android keeps a stopped app's task in recents,
     * so only tasks whose app still has a process count as open.
     */
    const val RECENTS = "dumpsys activity recents ; echo $PROCESSES_MARK ; ps -A -o NAME"
    /** Voice search (its mic button stays dead until a restart), Core EQ (the sound would change under you) and the Play Store. */
    private val ALWAYS_KEEP = setOf("com.google.android.katniss", "tv.corebuilds.eq", "com.google.android.tvrecommendations", "com.android.vending")

    private val TASK = Regex("""\* Recent #\d+: Task\{\S+ #\d+ type=(\w+) A=(\d+):([\w.]+)""")

    /**
     * Packages of the user's own apps in recents that are still running, newest first: no Home
     * tasks, no system uids, no repeats. Output without the process list keeps every task.
     */
    fun parseRecents(output: String): List<String> {
        val tasks = output.substringBefore(PROCESSES_MARK)
        val running = output.substringAfter(PROCESSES_MARK, "").lineSequence()
            .map { it.trim().substringBefore(':') }.filter { it.isNotEmpty() }.toSet()
        return TASK.findAll(tasks)
            .filter { it.groupValues[1] == "standard" && (it.groupValues[2].toIntOrNull() ?: 0) >= 10_000 }
            .map { it.groupValues[3] }
            .filter { running.isEmpty() || it in running }
            .distinct()
            .toList()
    }

    /** Packages Core never stops, read from this TV's settings and its Home apps. */
    fun keep(context: Context): Set<String> {
        val r = context.contentResolver
        fun pkgs(raw: String?) = raw.orEmpty().split(':').mapNotNull { it.substringBefore('/').takeIf(String::isNotBlank) }
        val ime = pkgs(Settings.Secure.getString(r, Settings.Secure.DEFAULT_INPUT_METHOD))
        val a11y = pkgs(Settings.Secure.getString(r, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES))
        val homes = context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }
        return (ime + a11y + homes + ALWAYS_KEEP + context.packageName).toSet()
    }

    /** Which of [open] get stopped: everything not in [keep] and not Core. */
    fun stoppable(open: List<String>, keep: Set<String>): List<String> =
        open.filter { it !in keep && !it.startsWith("tv.corebuilds.launcher") }

    /** One shell line: clear every app's cache, stop each app, then let Android drop idle background processes. */
    fun stopAllCommand(packages: List<String>): String = buildList {
        add("pm trim-caches 999G")
        packages.forEach { add("am force-stop $it") }
        add("am kill-all")
    }.joinToString(" ; ")

    /** Memory only, for the This TV widget: no cache trim, so it is quick and costs no app its cache. */
    fun memoryCommand(packages: List<String>): String = (packages.map { "am force-stop $it" } + "am kill-all").joinToString(" ; ")

    fun clearCacheCommand(): String = "pm trim-caches 999G"

    fun stopCommand(packageName: String): String = "am force-stop $packageName"

    /** Free space on the data partition, where app caches live. */
    fun freeBytes(): Long = try { StatFs(Environment.getDataDirectory().path).availableBytes } catch (_: Exception) { 0L }

    /** Memory free for apps right now. */
    fun freeMemory(context: Context): Long {
        val info = android.app.ActivityManager.MemoryInfo()
        context.getSystemService(android.app.ActivityManager::class.java)?.getMemoryInfo(info)
        return info.availMem
    }
}
