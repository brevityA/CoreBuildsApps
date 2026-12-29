package tv.corebuilds.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * The rules for updating an app that was installed from a file, as pure functions a JVM
 * test can hold. A source is a GitHub repository; its latest release names the version and
 * carries the APK. Only a release asset of that same repository is downloaded, and [AppUpdates]
 * installs it only if it is the same package, a higher versionCode, and signed by the key of
 * the copy already on the TV, so a source that is taken over cannot swap in another app.
 */
internal object AppUpdateRules {
    const val API = "https://api.github.com/repos/"
    const val RELEASES = "https://github.com/"

    /** One app the catalog knows: the package on the TV, its repository, and which asset is the TV build. */
    data class Source(
        val packageName: String,
        val name: String,
        val repo: String,
        /** Asset names that are this package's build; when several match, the one for this TV's CPU wins. */
        val asset: Regex,
    )

    /**
     * Open-source TV apps whose releases carry their APKs on GitHub. Package names were
     * read from each project's build file, assets from its latest release (9 Dec 2026).
     */
    val CATALOG = listOf(
        Source("org.smarttube.stable", "SmartTube", "yuliskov/SmartTube", Regex("""^SmartTube_stable_.*\.apk$""")),
        Source("org.jellyfin.androidtv", "Jellyfin for Android TV", "jellyfin/jellyfin-androidtv", Regex("""^jellyfin-androidtv-.*-release\.apk$""")),
        Source("com.limelight", "Moonlight", "moonlight-stream/moonlight-android", Regex("""^app-nonRoot-release\.apk$""")),
        Source("com.fredrikburmester.streamyfin", "Streamyfin", "streamyfin/streamyfin", Regex("""^streamyfin-android-tv-apk\.apk$""")),
    )

    fun sourceFor(packageName: String) = CATALOG.firstOrNull { it.packageName == packageName }

    fun releaseUrl(repo: String) = "$API$repo/releases/latest"

    /** Only this repository's own release downloads; GitHub then redirects to its CDN, which [Updates.download] checks. */
    fun isAssetOf(repo: String, url: String) = url.startsWith("$RELEASES$repo/releases/download/") && url.endsWith(".apk")

    /** "v0.20.2", "32.80s", "12.2" → [0, 20, 2], [32, 80], [12, 2]. Empty when there is no number at all. */
    fun numbers(version: String): List<Int> =
        Regex("""\d+""").findAll(version.substringBefore('+').substringBefore(" ")).mapNotNull { it.value.toIntOrNull() }.toList()

    /** True only when [remote] reads as a strictly higher version than [installed]; anything unreadable is not offered. */
    fun isNewer(remote: String, installed: String): Boolean {
        val r = numbers(remote)
        val i = numbers(installed)
        if (r.isEmpty() || i.isEmpty()) return false
        for (k in 0 until maxOf(r.size, i.size)) {
            val a = r.getOrElse(k) { 0 }
            val b = i.getOrElse(k) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    /** The asset for this TV: its CPU's build, else a universal one, else the only match. */
    fun pickAsset(names: List<String>, source: Source, abis: List<String>): String? {
        val matching = names.filter { source.asset.matches(it) }
        if (matching.size <= 1) return matching.firstOrNull()
        for (abi in abis) matching.firstOrNull { it.contains(abi) }?.let { return it }
        return matching.firstOrNull { it.contains("universal", ignoreCase = true) }
            ?: matching.firstOrNull { name -> listOf("arm64", "armeabi", "x86").none { name.contains(it) } }
    }

    /** What a release offers: its tag and the asset's download URL. */
    data class Release(val tag: String, val apkUrl: String, val bytes: Long)

    fun parseRelease(json: JSONObject, source: Source, abis: List<String>): Release? {
        if (json.optBoolean("draft") || json.optBoolean("prerelease")) return null
        val tag = json.optString("tag_name").takeIf { it.isNotBlank() } ?: return null
        val assets = json.optJSONArray("assets") ?: return null
        val byName = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }.associateBy { it.optString("name") }
        val name = pickAsset(byName.keys.toList(), source, abis) ?: return null
        val asset = byName.getValue(name)
        val url = asset.optString("browser_download_url")
        if (!isAssetOf(source.repo, url)) return null
        return Release(tag, url, asset.optLong("size"))
    }

    /** Once a day on Home; a check the user asks for always runs. 4 repositories a day is far inside GitHub's 60 an hour. */
    const val QUIET_EVERY_MS = 24 * 3_600_000L
}

/**
 * Updates for apps installed from a file. The catalog says where each one's releases are;
 * Customise › Apps › App updates shows what is newer and installs it, one Android confirmation
 * after another (none once Core installed the app itself, on Android 12 and later).
 */
internal object AppUpdates {
    private const val TAG = "CoreAppUpdates"
    private const val PLAY = "com.android.vending"

    sealed class State {
        object Idle : State()
        data class Downloading(val percent: Int) : State()
        object Confirming : State()
        data class Failed(val reason: String) : State()
    }

    /** An installed app the catalog has a source for. */
    data class Tracked(
        val source: AppUpdateRules.Source,
        val versionName: String,
        val byPlay: Boolean,
        /** A copy from somewhere else (F-Droid, another store): Android will not put GitHub's over it. */
        val otherKey: Boolean = false,
    )

    @Volatile var releases: Map<String, AppUpdateRules.Release> = emptyMap()
        private set
    @Volatile var checking = false
        private set
    @Volatile var lastError: String? = null
        private set

    private val states = HashMap<String, State>()
    fun state(pkg: String): State = synchronized(states) { states[pkg] } ?: State.Idle

    /** Told about every change, on the main thread. */
    var listener: (() -> Unit)? = null

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<String>()
    @Volatile private var current: String? = null

    private fun prefs(context: Context) = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE)

    fun lastChecked(context: Context) = prefs(context).getLong("checked", 0L)

    private fun set(pkg: String, s: State) {
        synchronized(states) { states[pkg] = s }
        main.post { listener?.invoke() }
    }

    fun handles(pkg: String) = AppUpdateRules.sourceFor(pkg) != null

    private fun versionName(context: Context, pkg: String): String? = try {
        context.packageManager.getPackageInfo(pkg, 0).versionName ?: "?"
    } catch (_: PackageManager.NameNotFoundException) { null }

    private fun versionCode(context: Context, pkg: String): Long? = try {
        context.packageManager.getPackageInfo(pkg, 0).longVersionCode
    } catch (_: PackageManager.NameNotFoundException) { null }

    /** Which app installed [pkg]: the Play Store keeps its own apps current, so Core leaves those alone. */
    fun installer(context: Context, pkg: String): String? = try {
        if (android.os.Build.VERSION.SDK_INT >= 30) context.packageManager.getInstallSourceInfo(pkg).installingPackageName
        else @Suppress("DEPRECATION") context.packageManager.getInstallerPackageName(pkg)
    } catch (_: Exception) { null }

    fun byPlay(context: Context, pkg: String) = installer(context, pkg) == PLAY

    /** Being downloaded or installed, or in line for it. */
    fun busy(pkg: String) = state(pkg).let { it is State.Downloading || it is State.Confirming } || synchronized(queue) { pkg in queue }

    /** Catalog apps on this TV. */
    fun tracked(context: Context): List<Tracked> = AppUpdateRules.CATALOG.mapNotNull { s ->
        val v = versionName(context, s.packageName) ?: return@mapNotNull null
        Tracked(s, v, byPlay(context, s.packageName), refused(context, s.packageName))
    }

    /** The release for [t] when it reads newer than the copy installed. */
    fun update(t: Tracked): AppUpdateRules.Release? =
        if (t.byPlay || t.otherKey) null else releases[t.source.packageName]?.takeIf { AppUpdateRules.isNewer(it.tag, t.versionName) }

    /** The key of the copy on this TV, as one string; empty when Android does not say. */
    private fun keyOf(context: Context, pkg: String): String = try {
        Updates.certs(context.packageManager.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)).sorted().joinToString(",")
    } catch (_: PackageManager.NameNotFoundException) { "" }

    /**
     * True when a download for this very copy turned out to be signed with another key. No later
     * release would install over it either, so none is offered until a copy with another key is here.
     */
    private fun refused(context: Context, pkg: String): Boolean =
        prefs(context).getString("refused:$pkg", null)?.let { it.isNotEmpty() && it == keyOf(context, pkg) } ?: false

    internal fun refuse(context: Context, pkg: String) =
        prefs(context).edit().putString("refused:$pkg", keyOf(context, pkg)).apply()

    fun updates(context: Context) = tracked(context).filter { update(it) != null }

    /** On Home: at most once a day, and only when a catalog app is installed. */
    fun checkQuietly(context: Context) {
        val now = System.currentTimeMillis()
        val last = lastChecked(context)
        if (last > 0 && now - last in 0 until AppUpdateRules.QUIET_EVERY_MS) {
            if (releases.isEmpty()) { loadSaved(context); main.post { listener?.invoke() } }
            return
        }
        check(context)
    }

    /** Asks each installed catalog app's repository for its latest release. */
    fun check(context: Context) {
        val app = context.applicationContext
        if (checking) return
        val wanted = tracked(app).filterNot { it.byPlay }.map { it.source }
        if (wanted.isEmpty()) { releases = emptyMap(); main.post { listener?.invoke() }; return }
        checking = true
        main.post { listener?.invoke() }
        io.execute {
            val found = HashMap<String, AppUpdateRules.Release>()
            var error: String? = null
            for (s in wanted) {
                try {
                    fetch(app, s)?.let { found[s.packageName] = it }
                } catch (e: Exception) {
                    error = "${s.name}: ${e.message ?: e.javaClass.simpleName}"
                    Log.w(TAG, "release of ${s.repo} failed: ${e.message}")
                }
            }
            releases = found
            lastError = error
            checking = false
            if (error == null) prefs(app).edit().putLong("checked", System.currentTimeMillis()).apply()
            Log.i(TAG, "releases: ${found.mapValues { it.value.tag }}")
            main.post { listener?.invoke() }
        }
    }

    private fun loadSaved(context: Context) {
        val abis = Build.SUPPORTED_ABIS.toList()
        val p = prefs(context)
        releases = AppUpdateRules.CATALOG.mapNotNull { s ->
            val body = p.getString("body:${s.repo}", null) ?: return@mapNotNull null
            try { AppUpdateRules.parseRelease(JSONObject(body), s, abis)?.let { s.packageName to it } } catch (_: Exception) { null }
        }.toMap()
    }

    /**
     * GitHub's latest release, sent again only when it changed: the ETag of the last answer
     * goes with each request, and a 304 reuses the saved one.
     */
    private fun fetch(context: Context, s: AppUpdateRules.Source): AppUpdateRules.Release? {
        val p = prefs(context)
        val conn = URL(AppUpdateRules.releaseUrl(s.repo)).openConnection() as HttpURLConnection
        val body = try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "CoreLauncher-Updater")
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            val saved = p.getString("body:${s.repo}", null)
            p.getString("etag:${s.repo}", null)?.takeIf { saved != null }?.let { conn.setRequestProperty("If-None-Match", it) }
            when (val code = conn.responseCode) {
                304 -> saved ?: error("GitHub said unchanged with nothing saved")
                200 -> String(Updates.readBounded(conn, 1024 * 1024L), Charsets.UTF_8).also { text ->
                    p.edit().putString("body:${s.repo}", text).putString("etag:${s.repo}", conn.getHeaderField("ETag")).apply()
                }
                403, 429 -> error("GitHub's hourly limit reached; try again later")
                404 -> error("no release")
                else -> error("GitHub returned HTTP $code")
            }
        } finally {
            conn.disconnect()
        }
        return AppUpdateRules.parseRelease(JSONObject(body), s, Build.SUPPORTED_ABIS.toList())
    }

    fun install(context: Context, pkgs: List<String>) {
        val ctx = context.applicationContext
        synchronized(queue) { pkgs.filter { it !in queue && it != current }.forEach { queue.addLast(it) } }
        if (current == null) next(ctx)
    }

    private fun next(context: Context) {
        val pkg = synchronized(queue) { queue.removeFirstOrNull() } ?: run { current = null; return }
        val source = AppUpdateRules.sourceFor(pkg)
        val release = releases[pkg]
        if (source == null || release == null) { set(pkg, State.Failed("no release known")); next(context); return }
        current = pkg
        set(pkg, State.Downloading(0))
        io.execute {
            try {
                check(AppUpdateRules.isAssetOf(source.repo, release.apkUrl)) { "download is not from ${source.repo}" }
                var last = -1
                val file = Updates.download(context, release.apkUrl, "app-${pkg}.apk") { got, total ->
                    val pct = if (total > 0) (got * 100 / total).toInt() else 0
                    if (pct != last) { last = pct; set(pkg, State.Downloading(pct)) }
                }
                try {
                    verify(context, file, pkg)
                } catch (e: Exception) {
                    file.delete(); throw e
                }
                set(pkg, State.Confirming)
                Updates.commit(context, file, pkg, quiet = true)
            } catch (e: OtherKey) {
                Log.w(TAG, "$pkg: ${e.message}; not offered again for this copy")
                refuse(context, pkg)
                set(pkg, State.Idle)
                main.post {
                    Toast.makeText(context, context.getString(R.string.appupdates_other_key_toast, source.name), Toast.LENGTH_LONG).show()
                    next(context)
                }
            } catch (e: Exception) {
                Log.w(TAG, "update of $pkg failed", e)
                set(pkg, State.Failed(e.message ?: e.javaClass.simpleName))
                main.post { next(context) }
            }
        }
    }

    /** Same package, a higher versionCode, and a key the installed copy is signed with. Nothing else installs. */
    private fun verify(context: Context, file: java.io.File, pkg: String) {
        val pm = context.packageManager
        val archive = Updates.archiveInfo(pm, file)
            ?: error(Updates.UNREADABLE)
        check(archive.packageName == pkg) { "APK is for ${archive.packageName}, not $pkg" }
        val have = versionCode(context, pkg) ?: error("$pkg is no longer installed")
        check(archive.longVersionCode > have) { "that is the version already installed" }
        val mine = Updates.certs(pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES))
        val theirs = Updates.certs(archive)
        check(mine.isNotEmpty() && theirs.isNotEmpty()) { Updates.UNREADABLE }
        val sameKey = theirs.intersect(mine).isNotEmpty()
        if (!sameKey) throw OtherKey()
    }

    private class OtherKey : Exception("signed with a different key from the copy on this TV")

    /** The installer's answer: ask the user, or move on to the next app. */
    fun onInstallerResult(context: Context, pkg: String, intent: Intent) {
        Updates.answered(pkg)
        when (val code = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                Updates.ask(context, pkg, intent)
                return
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Log.i(TAG, "updated $pkg")
                set(pkg, State.Idle)
            }
            else -> {
                val why = if (code == PackageInstaller.STATUS_FAILURE_ABORTED) context.getString(R.string.coreapps_cancelled)
                    else intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $code"
                Log.w(TAG, "update of $pkg failed: $why")
                set(pkg, State.Failed(why))
                val name = AppUpdateRules.sourceFor(pkg)?.name ?: pkg
                Toast.makeText(context, context.getString(R.string.coreapps_failed_toast, name, why), Toast.LENGTH_LONG).show()
            }
        }
        if (current == pkg) main.post { next(context.applicationContext) }
    }
}
