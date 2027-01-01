package tv.corebuilds.launcher

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.ZipFile

/**
 * The rules an update offer has to meet, as pure functions a JVM test can hold:
 * the feed and the APK come only from the suite's own repository, and only a
 * strictly newer build is offered. Hash, package, version and signature are
 * checked against the downloaded bytes in [Updates].
 */
internal object UpdateRules {
    const val FEED_URL = "https://raw.githubusercontent.com/brevityA/CoreBuildsApps/main/Latestrelease/launcher-version.json"

    /** Test builds (`0.14.1-test1`) follow their own feed: their Core Keys, and the next test. A full release goes into both. */
    const val TEST_FEED_URL = "https://raw.githubusercontent.com/brevityA/CoreBuildsApps/main/Latestrelease/launcher-test-version.json"
    fun isTest(versionName: String) = "-test" in versionName
    fun feedFor(versionName: String) = if (isTest(versionName)) TEST_FEED_URL else FEED_URL

    /** Whether the build a feed names may be offered: a test only to someone on a test who asked for more of them. */
    fun mayOffer(remoteName: String, installedName: String, wantsTests: Boolean) = !isTest(remoteName) || isTest(installedName) && wantsTests

    /**
     * What a test that waits for the next full release reads: the full release's own feed, with the
     * Core Keys of the test it is on, since the full release's may be older than this Core.
     */
    fun withoutTests(full: JSONObject, test: JSONObject, installed: Long): JSONObject {
        if (test.optLong("versionCode") == installed) test.optJSONObject("addon")?.let { full.put("addon", it) }
        return full
    }
    const val MANIFEST_PREFIX = "https://raw.githubusercontent.com/brevityA/CoreBuildsApps/"
    const val APK_PREFIX = "https://github.com/brevityA/CoreBuildsApps/releases/download/"

    /** Release assets redirect to GitHub's CDN; a redirect anywhere else ends the download. */
    val ALLOWED_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com",
    )

    /**
     * Only the GitHub beta takes updates: it is the build signed with the suite
     * key the feed's APK carries. The private and debug builds are signed on
     * the machine that built them, so Android would refuse the update anyway.
     */
    fun channelFor(packageName: String): Boolean = packageName.endsWith(".beta")

    fun isApprovedManifestUrl(url: String) = url.startsWith(MANIFEST_PREFIX) && url.endsWith(".json")
    fun isApprovedApkUrl(url: String) = url.startsWith(APK_PREFIX)
    fun isSha256(value: String) = value.matches(Regex("^[0-9a-fA-F]{64}$"))
    fun isNewer(remote: Long, installed: Long) = remote > installed

    /** Whether an app whose lowest Android is [minSdk] installs on this TV. A feed that names none (0) is not held back. */
    fun runsHere(minSdk: Int, sdk: Int = Build.VERSION.SDK_INT) = minSdk <= sdk

    /** The name people know an Android version by: 28 is Android 9. */
    fun androidName(sdk: Int): String = when {
        sdk >= 33 -> sdk - 20
        sdk >= 31 -> 12
        sdk >= 28 -> sdk - 19
        sdk >= 26 -> 8
        else -> 7
    }.toString()

    /** Twelve hours between quiet checks on Home; a check the user asks for always runs. */
    const val QUIET_EVERY_MS = 12 * 3_600_000L
    fun quietCheckDue(lastMs: Long, nowMs: Long) = lastMs <= 0L || nowMs - lastMs >= QUIET_EVERY_MS || nowMs < lastMs
}

/**
 * In-app updates for the GitHub beta, the way the icon pack and Core EQ do it:
 * read `Latestrelease/launcher-version.json`, and when it names a newer build,
 * download the APK, prove it is this package, the version the feed named, the
 * feed's SHA-256 and signed by the key that signed this install, then hand it
 * to Android's package installer, which asks the user to confirm.
 *
 * No library, no service, no analytics: one HTTPS GET at most every twelve
 * hours when Home opens (and none when the user turns checks off), and a
 * download only when the user presses Update.
 */
internal object Updates {
    private const val TAG = "CoreUpdate"
    private const val TIMEOUT_MS = 10_000
    private const val MAX_FEED_BYTES = 64 * 1024
    private const val MAX_NOTES = 6
    /** Android will not open an APK made for a newer version than its own, and does not say why. */
    internal const val UNREADABLE = "this TV cannot open the download: it may need a newer Android"
    internal const val PROMPT_AGAIN_MS = 3L * 24 * 60 * 60 * 1000
    private const val MIN_APK_BYTES = 200_000L
    private const val MAX_APK_BYTES = 120L * 1024 * 1024
    private const val ACTION_RESULT = "tv.corebuilds.launcher.UPDATE_RESULT"

    /** One line of release notes: the changelog bullet's bold lead and its first sentence. */
    data class Note(val title: String, val detail: String?)

    data class Offer(
        val versionName: String,
        val versionCode: Long,
        val apkUrl: String,
        val sha256: String?,
        val highlights: List<String>,
        val packageName: String,
        val added: List<Note> = emptyList(),
        val fixed: List<Note> = emptyList(),
    )

    sealed class Status {
        object Idle : Status()
        object Checking : Status()
        data class UpToDate(val versionName: String) : Status()
        data class Available(val offer: Offer) : Status()
        data class Downloading(val offer: Offer, val percent: Int) : Status()
        data class Installing(val offer: Offer) : Status()
        data class Failed(val reason: String) : Status()
    }

    @Volatile var status: Status = Status.Idle
        private set

    /** The Core Keys add-on the feed names, from the last check (null before one, or when the feed has none). */
    @Volatile var addon: Offer? = null
        private set

    /** Core's newer build from the last check, kept when an install of it fails or this Home starts again. */
    @Volatile private var newest: Offer? = null

    /** The newer Core to offer, unless the user put that version off for good. */
    fun offer(context: Context): Offer? =
        newest?.takeIf { UpdateRules.isNewer(it.versionCode, installedCode(context)) && it.versionCode > dismissed(context) }

    /** A newer Core this TV's Android is too old for: its version, and the lowest Android it needs. */
    @Volatile var outOfReach: Pair<String, Int>? = null
        private set

    /** The add-on to offer: not installed, or older than the feed's. */
    fun addonOffer(context: Context): Offer? =
        addon?.takeIf { UpdateRules.isNewer(it.versionCode, Bridge.addonVersion(context) ?: 0L) }

    /** The Core update waiting for Core Keys to finish installing (see [install]). */
    @Volatile private var pendingCore: Offer? = null

    /**
     * What one Update press installs, in order: Core Keys first when it is installed and the feed
     * has a newer one, then Core. An add-on the user never installed is not pushed on them.
     */
    internal fun installOrder(offer: Offer, ownPackage: String, keys: Offer?, keysInstalled: Boolean): List<Offer> =
        if (offer.packageName == ownPackage && keysInstalled && keys != null) listOf(keys, offer) else listOf(offer)

    /** Core Keys is done, or did not take: Core's own update goes on either way. */
    private fun continueCore(context: Context, why: String? = null) {
        val core = pendingCore ?: return
        pendingCore = null
        set(Status.Idle)
        val app = context.applicationContext
        main.post {
            why?.let { Toast.makeText(app, app.getString(R.string.update_failed, it), Toast.LENGTH_LONG).show() }
            install(app, core)
        }
    }

    /**
     * Android's own question about an install, from when it opens until its answer. Leaving it with Home
     * answers nothing: it waits out of sight, and whatever is in line behind it waits too.
     */
    private class Asked(val pkg: String, val confirm: Intent) { var left = false }
    @Volatile private var asked: Asked? = null

    internal fun ask(context: Context, pkg: String, result: Intent) {
        @Suppress("DEPRECATION")
        val confirm = result.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
        asked = Asked(pkg, confirm)
        if (pkg == context.packageName) Bridge.updating(context, true)
        context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    internal fun answered(pkg: String?) { if (asked?.pkg == pkg) asked = null }

    /** Home came back other than by the question closing: it was left open. */
    fun leftQuestion(context: Context, home: Boolean = true) {
        val a = asked ?: return
        a.left = true
        if (a.pkg != context.packageName) return
        val app = context.applicationContext
        if (home) Bridge.updating(app, false)
        // Android 9's question fills the screen, so answering it looks like this too: Core is ended
        // within seconds of a yes, and still here after a question left open.
        else main.postDelayed({ if (asked === a && a.left) Bridge.updating(app, false) }, ANSWERED_MS)
    }
    private const val ANSWERED_MS = 8_000L

    fun unanswered(pkg: String) = asked?.let { it.pkg == pkg && it.left } == true

    /** Shows the question for [pkg] again; false when it is not waiting for one. */
    fun askAgain(context: Context, pkg: String): Boolean {
        val a = asked?.takeIf { it.pkg == pkg && it.left } ?: return false
        a.left = false
        if (pkg == context.packageName) Bridge.updating(context, true)
        return try { context.startActivity(a.confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }
            catch (e: RuntimeException) { Log.w(TAG, "question not shown again", e); asked = null; false }
    }

    /** Told about every change, on the main thread (the open settings page refreshes). */
    var listener: (() -> Unit)? = null

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun available(context: Context) = UpdateRules.channelFor(context.packageName)

    private fun prefs(context: Context) = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    fun autoCheck(context: Context) = prefs(context).getBoolean("auto", true)
    fun setAutoCheck(context: Context, on: Boolean) = prefs(context).edit().putBoolean("auto", on).apply()

    /** A test build is offered the next test only when its user turns this on; otherwise it waits for the next full release. */
    fun testBuilds(context: Context) = prefs(context).getBoolean("tests", false)
    fun setTestBuilds(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("tests", on).remove("feed").apply()
        newest = null
        check(context)
    }
    fun dismissed(context: Context) = prefs(context).getLong("dismissed", 0L)
    fun dismiss(context: Context, code: Long) = prefs(context).edit().putLong("dismissed", code).apply()

    fun installedCode(context: Context): Long =
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

    fun installedName(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"

    private fun set(s: Status) {
        status = s
        main.post { listener?.invoke() }
    }

    /**
     * Quiet check when Home opens: at most every twelve hours, only on the beta,
     * only with checks on. [onOffer] runs on the main thread for a new offer the
     * user has not already put off with Later.
     */
    fun checkQuietly(context: Context, onOffer: (Offer) -> Unit) {
        val app = context.applicationContext
        if (!available(app) || !autoCheck(app)) return
        if (status is Status.Checking || status is Status.Downloading || status is Status.Installing) return
        val p = prefs(app)
        val now = System.currentTimeMillis()
        if (!UpdateRules.quietCheckDue(p.getLong("last", 0L), now)) {
            if (newest == null && status is Status.Idle) {
                // Started again since the last check: what that one said, read back.
                io.execute {
                    val saved = try { p.getString("feed", null)?.let { savedOffer(app, it) } } catch (e: Exception) { Log.w(TAG, "saved feed unreadable", e); null }
                    if (saved != null && status is Status.Idle) set(Status.Available(saved)) else main.post { listener?.invoke() }
                    if (saved != null) main.post { offer(app)?.let(onOffer) }
                }
                return
            }
            (status as? Status.Available)?.offer?.takeIf { it.versionCode > dismissed(app) }?.let(onOffer)
            return
        }
        p.edit().putLong("last", now).apply()
        check(app) { s -> (s as? Status.Available)?.offer?.takeIf { it.versionCode > dismissed(app) }?.let(onOffer) }
    }

    /** A check the user asked for. [done] gets the outcome on the main thread. */
    fun check(context: Context, done: ((Status) -> Unit)? = null) {
        val app = context.applicationContext
        if (!available(app)) return
        set(Status.Checking)
        io.execute {
            val result = try {
                fetchOffer(app, installedCode(app))?.let { Status.Available(it) } ?: Status.UpToDate(installedName(app))
            } catch (e: Exception) {
                Log.w(TAG, "check failed", e)
                Status.Failed(e.message ?: e.javaClass.simpleName)
            }
            set(result)
            if (done != null) main.post { done(result) }
        }
    }

    /** The last check's answer, unless it names a test this Core is not to be offered: it may have been saved by one that was. */
    internal fun savedOffer(context: Context, body: String): Offer? {
        val json = JSONObject(body)
        if (!UpdateRules.mayOffer(json.optString("versionName"), installedName(context), testBuilds(context))) return null
        return parseFeed(context, json, installedCode(context))
    }

    private fun fetchOffer(context: Context, installed: Long): Offer? {
        val own = installedName(context)
        var json = JSONObject(readFeed(UpdateRules.feedFor(own)))
        if (!UpdateRules.mayOffer(json.optString("versionName"), own, testBuilds(context)))
            json = UpdateRules.withoutTests(JSONObject(readFeed(UpdateRules.FEED_URL)), json, installed)
        val offer = parseFeed(context, json, installed)
        prefs(context).edit().putString("feed", json.toString()).apply()
        return offer
    }

    private fun readFeed(feed: String): String {
        require(UpdateRules.isApprovedManifestUrl(feed)) { "update feed is not the suite's" }
        val conn = URL(feed).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", "CoreLauncher-Updater")
            val code = conn.responseCode
            check(code == 200) { "update feed returned HTTP $code" }
            return String(readBounded(conn, MAX_FEED_BYTES.toLong()), Charsets.UTF_8)
        } finally {
            conn.disconnect()
        }
    }

    /** What the feed offers a Core at version [installed], or null; Core Keys' part goes to [addon]. */
    internal fun parseFeed(context: Context, json: JSONObject, installed: Long): Offer? {
        json.optJSONObject("addon")?.let { a ->
            val url = a.optString("apkUrl")
            val hash = a.optString("apkSha256").takeIf { it.isNotBlank() }
            val code = a.optLong("versionCode")
            // The add-on goes with the Core of the same release, so it needs what that one needs.
            addon = if (code > 0 && UpdateRules.runsHere(json.optInt("minSdk")) && UpdateRules.isApprovedApkUrl(url) && (hash == null || UpdateRules.isSha256(hash))) {
                Offer(a.optString("versionName", json.optString("versionName", "?")), code, url, hash, emptyList(), Bridge.addonPackage(context))
            } else null
        }
        val remote = json.getLong("versionCode")
        val apk = json.optString("apkUrl")
        val sha = json.optString("apkSha256").takeIf { it.isNotBlank() }
        require(remote > 0) { "update feed has no versionCode" }
        require(UpdateRules.isApprovedApkUrl(apk)) { "update feed points outside the suite's releases" }
        if (sha != null) require(UpdateRules.isSha256(sha)) { "update feed has a bad SHA-256" }
        Log.i(TAG, "installed=$installed remote=$remote")
        outOfReach = null
        if (!UpdateRules.isNewer(remote, installed)) { newest = null; return null }
        val needs = json.optInt("minSdk")
        if (!UpdateRules.runsHere(needs)) {
            // Android would only refuse it after the download: say so on the Updates page, and never prompt.
            Log.i(TAG, "remote needs API $needs")
            outOfReach = json.optString("versionName", "?") to needs
            newest = null
            return null
        }
        val (added, fixed) = notesFrom(json)
        return Offer(json.optString("versionName", "?"), remote, apk, sha, added.map { it.title }.take(6), context.packageName, added, fixed).also { newest = it }
    }

    /**
     * The feed's "new" and "fixed" lists (0.3.3 and later). A feed from before
     * them has only "highlights": those count as new, without details.
     */
    internal fun notesFrom(json: JSONObject): Pair<List<Note>, List<Note>> {
        fun list(key: String): List<Note> {
            val arr = json.optJSONArray(key) ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i)
                // Changelog leads end in a full stop; as a list line they read better without.
                val title = (o?.optString("title") ?: arr.optString(i)).trim().removeSuffix(".")
                if (title.isEmpty()) null else Note(title, o?.optString("detail")?.trim()?.ifEmpty { null })
            }.take(MAX_NOTES)
        }
        val added = list("new")
        val fixed = list("fixed")
        if (added.isNotEmpty() || fixed.isNotEmpty()) return added to fixed
        return list("highlights") to emptyList()
    }

    /** The prompt on Home: once per version, again after [PROMPT_AGAIN_MS] if the user chose Later, never after Customise's Later. */
    fun promptDue(context: Context, offer: Offer, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (offer.versionCode <= dismissed(context)) return false
        val p = prefs(context)
        if (offer.versionCode > p.getLong("prompted_code", 0L)) return true
        val at = p.getLong("prompted_at", 0L)
        return nowMs - at >= PROMPT_AGAIN_MS || nowMs < at
    }

    fun markPrompted(context: Context, offer: Offer, nowMs: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong("prompted_code", offer.versionCode).putLong("prompted_at", nowMs).apply()
    }

    /** Kept when an install starts, so the first Home after it can say what changed. */
    fun rememberNotes(context: Context, offer: Offer) {
        fun arr(notes: List<Note>) = org.json.JSONArray().apply { notes.forEach { put(JSONObject().put("title", it.title).put("detail", it.detail ?: "")) } }
        val json = JSONObject().put("versionCode", offer.versionCode).put("versionName", offer.versionName)
            .put("new", arr(offer.added)).put("fixed", arr(offer.fixed))
        prefs(context).edit().putString("installing_notes", json.toString()).apply()
    }

    /** The notes of the version now installed, once: null when there are none or they were shown. */
    fun takeUpdatedNotes(context: Context): Offer? {
        val p = prefs(context)
        val raw = p.getString("installing_notes", null) ?: return null
        val json = try { JSONObject(raw) } catch (_: Exception) { p.edit().remove("installing_notes").apply(); return null }
        val code = json.optLong("versionCode")
        val installed = installedCode(context)
        if (installed < code) return null // not installed yet: the user may still confirm it
        p.edit().remove("installing_notes").apply()
        if (installed != code) return null
        val (added, fixed) = notesFrom(json)
        return Offer(json.optString("versionName", installedName(context)), code, "", null, added.map { it.title }, context.packageName, added, fixed)
    }

    /** Android's "install unknown apps" switch for Core; the system installer needs it. */
    fun canInstall(context: Context) = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(context: Context): Boolean = try {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (_: Exception) {
        false
    }

    /**
     * The Core Keys add-on: checks the feed first when it has not been read
     * yet. [done] gets false on the main thread when there is nothing to install.
     */
    fun installAddon(context: Context, done: (Boolean) -> Unit) {
        val app = context.applicationContext
        addonOffer(app)?.let { install(app, it); done(true); return }
        check(app) { main.post { addonOffer(app)?.let { install(app, it); done(true) } ?: done(false) } }
    }

    /** Download, verify, then hand over to Android's installer, which asks the user to confirm. */
    fun install(context: Context, offer: Offer) {
        val app = context.applicationContext
        if (status is Status.Downloading || status is Status.Installing) return
        // Updating Core also updates Core Keys when it is installed and the feed has a newer one.
        // Keys goes first: once Core is replaced its process ends and nothing is left to start Keys.
        val order = installOrder(offer, app.packageName, addonOffer(app), Bridge.addonInstalled(app))
        if (order.size > 1) {
            pendingCore = order[1]
            install(app, order[0])
            return
        }
        set(Status.Downloading(offer, 0))
        if (offer.packageName == app.packageName) rememberNotes(app, offer)
        io.execute {
            try {
                var last = -1
                val file = download(app, offer.apkUrl) { got, total ->
                    val pct = if (total > 0) (got * 100 / total).toInt() else 0
                    if (pct != last) { last = pct; set(Status.Downloading(offer, pct)) }
                }
                verify(app, file, offer)
                set(Status.Installing(offer))
                commit(app, file, offer.packageName)
            } catch (e: Exception) {
                Log.w(TAG, "update failed", e)
                set(Status.Failed(e.message ?: e.javaClass.simpleName))
                if (offer.packageName != app.packageName && pendingCore != null) continueCore(app, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    internal fun download(context: Context, apkUrl: String, name: String = "launcher-update.apk", progress: (Long, Long) -> Unit): File {
        val dest = File(File(context.cacheDir, "updates").apply { mkdirs() }, name)
        dest.delete()
        var url = apkUrl
        var conn: HttpURLConnection? = null
        for (hop in 0 until 6) {
            val next = URL(url)
            check(next.protocol == "https" && next.host in UpdateRules.ALLOWED_HOSTS) { "download left GitHub (${next.host})" }
            val c = (next.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = TIMEOUT_MS
                readTimeout = 30_000
                setRequestProperty("User-Agent", "CoreLauncher-Updater")
            }
            val code = c.responseCode
            if (code in 300..399) {
                val location = c.getHeaderField("Location") ?: error("redirect with no Location")
                c.disconnect()
                url = URL(next, location).toString()
                continue
            }
            check(code == 200) { "download returned HTTP $code" }
            conn = c
            break
        }
        val c = conn ?: error("too many redirects")
        try {
            val total = c.contentLengthLong
            check(total <= MAX_APK_BYTES) { "APK is too large" }
            var got = 0L
            c.inputStream.use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        got += n
                        check(got <= MAX_APK_BYTES) { "APK is too large" }
                        out.write(buf, 0, n)
                        progress(got, total)
                    }
                }
            }
            check(got >= MIN_APK_BYTES) { "download too small to be an APK" }
            ZipFile(dest).use { checkNotNull(it.getEntry("AndroidManifest.xml")) { "not an APK" } }
            return dest
        } finally {
            c.disconnect()
        }
    }

    /** The checks that make an in-app updater safe: the feed's hash, this package, the named version, this install's key. */
    private fun verify(context: Context, file: File, offer: Offer) {
        offer.sha256?.let { want ->
            if (sha256(file) != want.lowercase(Locale.US)) { file.delete(); error("APK checksum does not match the feed") }
        }
        val pm = context.packageManager
        val archive = archiveInfo(pm, file)
            ?: run { file.delete(); error(UNREADABLE) }
        if (archive.packageName != offer.packageName) { file.delete(); error("APK is for ${archive.packageName}") }
        val have = if (offer.packageName == context.packageName) installedCode(context) else Bridge.addonVersion(context) ?: 0L
        if (archive.longVersionCode != offer.versionCode || archive.longVersionCode <= have) {
            file.delete(); error("APK is version ${archive.longVersionCode}, not ${offer.versionCode}")
        }
        val mine = certs(pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES))
        val theirs = certs(archive)
        if (mine.isEmpty() || mine.intersect(theirs).isEmpty()) {
            file.delete()
            error("the update is signed with another key: uninstall this build and install the new one from GitHub")
        }
    }

    /**
     * A downloaded APK's details with its signing key. Android 9 (Fire OS 7) leaves the key out of an
     * APK file unless it is asked the old way too, and then every update looks signed by someone else.
     */
    @Suppress("DEPRECATION", "PackageManagerGetSignatures")
    internal fun archiveInfo(pm: PackageManager, file: File): PackageInfo? =
        pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES)

    internal fun certs(info: PackageInfo): Set<String> {
        val signing = info.signingInfo ?: return emptySet()
        val sigs = if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory
        return sigs.orEmpty().map { sha256(it.toByteArray()) }.toSet()
    }

    /** One session with the system installer; it shows its own confirmation and reports to [ResultReceiver]. */
    /**
     * [quiet]: ask Android not to show its confirmation. It agrees only when Core installed the
     * app the last time (Android 12+), so the first update through Core still asks, and later ones don't.
     */
    internal fun commit(context: Context, file: File, packageName: String, quiet: Boolean = false) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(packageName)
            setSize(file.length())
            if (quiet && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            file.inputStream().use { input ->
                session.openWrite("base.apk", 0, file.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val callback = PendingIntent.getBroadcast(
                context, id,
                resultIntent(context).putExtra(EXTRA_FOR, packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(callback.intentSender)
        }
        file.delete()
    }

    /**
     * The installer's answer goes to [ResultReceiver] by class. 0.3.1 and 0.3.2 addressed it by
     * action and package only; a manifest receiver with no intent filter never matches that, so
     * Android's confirmation never opened and Updates stayed on "Installing…" (emulator, 0.3.1 to 0.3.2).
     */
    /** Which package a session was for: Core Builds apps report to [CoreApps], not to Core's own update row. */
    internal const val EXTRA_FOR = "tv.corebuilds.launcher.extra.FOR"

    internal fun resultIntent(context: Context): Intent =
        Intent(ACTION_RESULT).setClass(context, ResultReceiver::class.java)

    /** Where the installer answers: ask the user to confirm, or say why it did not take. */
    class ResultReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val forPkg = intent.getStringExtra(EXTRA_FOR)
            if (forPkg != null && CoreApps.isSuite(forPkg)) { CoreApps.onInstallerResult(context, forPkg, intent); return }
            if (forPkg != null && AppUpdates.handles(forPkg)) { AppUpdates.onInstallerResult(context, forPkg, intent); return }
            answered(forPkg)
            when (val code = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    ask(context, forPkg ?: context.packageName, intent)
                }
                PackageInstaller.STATUS_SUCCESS -> {
                    Log.i(TAG, "updated $forPkg")
                    if (forPkg == Bridge.addonPackage(context)) continueCore(context)
                }
                else -> {
                    Bridge.updating(context, false)
                    val said = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $code"
                    Log.w(TAG, "install failed: $said")
                    // Someone pressed Cancel: Android's own words for that are not for people.
                    val why = if (code == PackageInstaller.STATUS_FAILURE_ABORTED) context.getString(R.string.coreapps_cancelled) else said
                    if (forPkg == Bridge.addonPackage(context) && pendingCore != null) {
                        continueCore(context, why)
                        return
                    }
                    set(Status.Failed(why))
                    Toast.makeText(context, context.getString(R.string.update_failed, why), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    internal fun readBounded(conn: HttpURLConnection, max: Long): ByteArray {
        check(conn.contentLengthLong <= max) { "update feed is too large" }
        val out = java.io.ByteArrayOutputStream()
        conn.inputStream.use { input ->
            val buf = ByteArray(4096)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
                check(out.size() <= max) { "update feed is too large" }
            }
        }
        return out.toByteArray()
    }

    internal fun sha256(file: File): String = file.inputStream().use { input ->
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            md.update(buf, 0, n)
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
