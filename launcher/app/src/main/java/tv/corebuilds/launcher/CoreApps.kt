package tv.corebuilds.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

/**
 * The other Core Builds apps, installed, updated and opened from Core
 * (System › Core Builds apps). Each one stays its own app with its own
 * package, settings and release; Core only fetches the release asset the
 * suite already publishes and hands it to Android's installer, which asks
 * the user to confirm each one.
 *
 * Safety is the updater's: the feed and the APK come only from the suite's
 * repository, the APK must be the named package (and, where the feed has
 * one, its SHA-256), and it must be signed by the key of the copy already
 * installed, or, for a first install, by the key of a Core Builds app
 * already on this TV (Core itself on the GitHub beta).
 */
internal object CoreApps {
    private const val TAG = "CoreApps"
    private const val FEEDS = "https://raw.githubusercontent.com/brevityA/CoreBuildsApps/main/Latestrelease/"
    private const val ASSETS = UpdateRules.APK_PREFIX

    data class App(
        val key: String,
        val name: String,
        val blurb: Int,
        /** Every package this app ships as; the first is the one Core installs. */
        val packages: List<String>,
        val feed: String?,
        val apk: String,
        /** The lowest Android it installs on, until its feed says otherwise; tests hold it to the app's build file. */
        val minSdk: Int,
    ) {
        val installPackage get() = packages.first()
    }

    val APPS = listOf(
        App("iconpack", "Core Builds Icon Pack", R.string.coreapp_iconpack, IconPacks.CORE_BUILDS_BANNERS + IconPacks.CORE_BUILDS_GLYPHS.take(1),
            "version.json", "iconpack/iconpack-release.apk", 21),
        App("eq", "Core EQ", R.string.coreapp_eq, listOf("tv.corebuilds.eq"), "coreeq-version.json", "coreeq/coreeq-release.apk", 30),
        App("line", "Core Line", R.string.coreapp_line, listOf("dev.corebuilds.line"), "coreline-version.json", "coreline/coreline-release.apk", 24),
        App("shift", "Core Shift", R.string.coreapp_shift, listOf("dev.corebuilds.shift"), "shift-version.json", "shift/coreshift-release.apk", 26),
        App("doctor", "Core Doctor", R.string.coreapp_doctor, listOf("dev.corebuilds.doctor"), null, "doctor/coredoctor-release.apk", 26),
        App("motion", "Core Motion", R.string.coreapp_motion, listOf("tv.corebuilds.motion"), null, "motion/coremotion-release.apk", 26),
    )

    fun isSuite(pkg: String) = APPS.any { pkg in it.packages }

    /** What a feed names. An app with no feed has a version only once installed. */
    data class Remote(val versionName: String, val versionCode: Long, val apkUrl: String, val sha256: String?, val minSdk: Int = 0)

    sealed class State {
        object Idle : State()
        data class Downloading(val percent: Int) : State()
        object Confirming : State()
        data class Failed(val reason: String) : State()
    }

    @Volatile var remote: Map<String, Remote> = emptyMap()
        internal set
    @Volatile var checked = false
        private set
    private val states = HashMap<String, State>()
    fun state(app: App): State = synchronized(states) { states[app.key] } ?: State.Idle

    /** Being downloaded or installed, or in line for it. */
    fun busy(app: App) = state(app).let { it is State.Downloading || it is State.Confirming } || synchronized(queue) { app in queue }

    /** Told about every change, on the main thread. */
    var listener: (() -> Unit)? = null

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<App>()
    @Volatile private var current: App? = null

    private fun set(app: App, s: State) {
        synchronized(states) { states[app.key] = s }
        main.post { listener?.invoke() }
    }

    /** The installed copy: the package and its version name, or null. */
    fun installed(context: Context, app: App): Pair<String, String>? = app.packages.firstNotNullOfOrNull { p ->
        try {
            p to (context.packageManager.getPackageInfo(p, 0).versionName ?: "?")
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    private fun installedCode(context: Context, pkg: String): Long? = try {
        context.packageManager.getPackageInfo(pkg, 0).longVersionCode
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    /** The feed's build, when it is newer than the copy installed. */
    fun update(context: Context, app: App): Remote? {
        val (pkg, _) = installed(context, app) ?: return null
        val r = remote[app.key] ?: return null
        // A feed speaks for the package Core installs, not for a Play twin.
        if (pkg != app.installPackage) return null
        return r.takeIf { UpdateRules.runsHere(it.minSdk) && UpdateRules.isNewer(it.versionCode, installedCode(context, pkg) ?: 0L) }
    }

    /** The lowest Android [app]'s newest build needs. */
    fun needs(app: App): Int = remote[app.key]?.minSdk?.takeIf { it > 0 } ?: app.minSdk

    fun runsHere(app: App) = UpdateRules.runsHere(needs(app))

    /** Not on this TV, and able to be. */
    fun missing(context: Context) = APPS.filter { installed(context, it) == null && runsHere(it) }

    fun launchIntent(context: Context, app: App): Intent? {
        val pm = context.packageManager
        val pkg = installed(context, app)?.first ?: return null
        return (pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg))?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun prefs(context: Context) = context.getSharedPreferences("core_apps", Context.MODE_PRIVATE)

    /** For the bell on Home: at most once a day, and only the feeds of the Core Builds apps on this TV. Off with Core's own checks. */
    fun checkQuietly(context: Context) {
        val app = context.applicationContext
        if (!Updates.autoCheck(app)) return
        val now = System.currentTimeMillis()
        val last = prefs(app).getLong("checked", 0L)
        if (last > 0 && now - last in 0 until AppUpdateRules.QUIET_EVERY_MS) {
            if (remote.isEmpty()) { remote = saved(app); main.post { listener?.invoke() } }
            return
        }
        read(app, onlyInstalled = true)
    }

    /** Reads the four feeds the suite publishes; apps with no feed are skipped. */
    fun check(context: Context) = read(context.applicationContext, onlyInstalled = false)

    /** What the feeds said last, for a Home that started again since: the read once a day must not leave the bell empty. */
    private fun saved(context: Context): Map<String, Remote> = APPS.mapNotNull { a ->
        val body = prefs(context).getString("feed:${a.key}", null) ?: return@mapNotNull null
        try { parse(JSONObject(body))?.let { a.key to it } } catch (_: org.json.JSONException) { null }
    }.toMap()

    @Volatile private var reading = false
    /** When the bell last asked, answered or not: a feed that is down is not asked again each time Home opens. */
    private var lastQuiet = 0L
    private const val RETRY_MS = 3_600_000L

    private fun read(app: Context, onlyInstalled: Boolean) {
        val at = android.os.SystemClock.elapsedRealtime()
        if (onlyInstalled && (reading || lastQuiet != 0L && at - lastQuiet < RETRY_MS)) return
        if (onlyInstalled) lastQuiet = at
        reading = true
        io.execute {
            // A feed that cannot be had this time keeps what it said before.
            val found = HashMap(remote.ifEmpty { saved(app) })
            val edit = prefs(app).edit()
            var failed = false
            for (a in APPS) {
                val feed = a.feed ?: continue
                if (onlyInstalled && installed(app, a)?.first != a.installPackage) continue
                try {
                    val body = fetch(FEEDS + feed)
                    parse(JSONObject(body))?.let { found[a.key] = it; edit.putString("feed:${a.key}", body) }
                } catch (e: Exception) {
                    failed = true
                    Log.w(TAG, "feed ${a.key} failed: ${e.message}")
                }
            }
            if (!failed) edit.putLong("checked", System.currentTimeMillis())
            edit.apply()
            remote = found
            reading = false
            if (!onlyInstalled) checked = true
            main.post { listener?.invoke() }
            Log.i(TAG, "feeds: ${found.mapValues { it.value.versionName }} on ${app.packageName}")
        }
    }

    private fun fetch(url: String): String {
        require(UpdateRules.isApprovedManifestUrl(url)) { "feed is not the suite's" }
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("User-Agent", "CoreLauncher-Updater")
            check(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
            String(Updates.readBounded(conn, 64 * 1024L), Charsets.UTF_8)
        } finally {
            conn.disconnect()
        }
    }

    internal fun parse(json: JSONObject): Remote? {
        val code = json.optLong("versionCode")
        val apk = json.optString("apkUrl")
        val sha = json.optString("apkSha256").takeIf { it.isNotBlank() }
        if (code <= 0 || !UpdateRules.isApprovedApkUrl(apk) || (sha != null && !UpdateRules.isSha256(sha))) return null
        return Remote(json.optString("versionName", "?"), code, apk, sha, json.optInt("minSdk"))
    }

    /** Install or update one app. */
    fun install(context: Context, app: App) = enqueue(context, listOf(app))

    /** Every app not on this TV, one installer confirmation after another. */
    fun installAll(context: Context) = enqueue(context, missing(context))

    private fun enqueue(context: Context, apps: List<App>) {
        val ctx = context.applicationContext
        synchronized(queue) { apps.filter { it !in queue && it != current }.forEach { queue.addLast(it) } }
        if (current == null) next(ctx)
    }

    private fun next(context: Context) {
        val app = synchronized(queue) { queue.removeFirstOrNull() } ?: run { current = null; return }
        current = app
        set(app, State.Downloading(0))
        io.execute {
            try {
                // What the bell knows can be a day old, and the download's address always gives the newest build.
                val fresh = try { app.feed?.let { parse(JSONObject(fetch(FEEDS + it))) } } catch (e: Exception) { Log.w(TAG, "feed ${app.key} not read again: ${e.message}"); null }
                if (fresh != null) remote = remote + (app.key to fresh)
                val r = fresh ?: remote[app.key]
                val url = r?.apkUrl ?: (ASSETS + app.apk)
                var last = -1
                val file = Updates.download(context, url, "suite-${app.key}.apk") { got, total ->
                    val pct = if (total > 0) (got * 100 / total).toInt() else 0
                    if (pct != last) { last = pct; set(app, State.Downloading(pct)) }
                }
                try {
                    verify(context, file, app, r)
                } catch (e: Exception) {
                    file.delete(); throw e
                }
                set(app, State.Confirming)
                Updates.commit(context, file, app.installPackage)
            } catch (e: Exception) {
                Log.w(TAG, "install ${app.key} failed", e)
                set(app, State.Failed(e.message ?: e.javaClass.simpleName))
                main.post { next(context) }
            }
        }
    }

    private fun verify(context: Context, file: java.io.File, app: App, r: Remote?) {
        r?.sha256?.let { want ->
            check(Updates.sha256(file) == want.lowercase(Locale.US)) { "checksum does not match the feed" }
        }
        val pm = context.packageManager
        val archive = Updates.archiveInfo(pm, file)
            ?: error(Updates.UNREADABLE)
        check(archive.packageName == app.installPackage) { "APK is for ${archive.packageName}" }
        installedCode(context, app.installPackage)?.let { have ->
            check(archive.longVersionCode > have) { "that is the version already installed" }
        }
        val theirs = Updates.certs(archive)
        // The installed copy's key when there is one (Android insists on it anyway);
        // otherwise a key some Core Builds app on this TV, or Core itself, is signed with.
        val trusted = (listOf(app.installPackage).filter { installedCode(context, it) != null }
            .ifEmpty { APPS.flatMap { it.packages }.filter { installedCode(context, it) != null } + context.packageName })
            .flatMap { p -> try { Updates.certs(pm.getPackageInfo(p, PackageManager.GET_SIGNING_CERTIFICATES)) } catch (_: Exception) { emptySet() } }
            .toSet()
        check(theirs.isNotEmpty() && theirs.intersect(trusted).isNotEmpty()) { "signed with a key no Core Builds app on this TV uses" }
    }

    /** The installer's answer for a Core Builds app: ask the user, or move on to the next one. */
    fun onInstallerResult(context: Context, pkg: String, intent: Intent) {
        val app = APPS.firstOrNull { pkg in it.packages } ?: return
        Updates.answered(pkg)
        when (val code = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                Updates.ask(context, pkg, intent)
                return
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Log.i(TAG, "installed ${app.key}")
                set(app, State.Idle)
            }
            else -> {
                val why = if (code == PackageInstaller.STATUS_FAILURE_ABORTED) context.getString(R.string.coreapps_cancelled)
                    else intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $code"
                Log.w(TAG, "install ${app.key} failed: $why")
                set(app, State.Failed(why))
                Toast.makeText(context, context.getString(R.string.coreapps_failed_toast, app.name, why), Toast.LENGTH_LONG).show()
            }
        }
        if (current == app) main.post { next(context.applicationContext) }
    }
}
