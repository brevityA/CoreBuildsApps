package tv.corebuilds.iconpack

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.ZipFile

/**
 * Downloads a release APK and only offers it to the system installer after the
 * artifact is proven to be the same package, newer than this build, and signed
 * by the currently-installed signing certificate. apkSha256 in metadata is
 * optional for backwards compatibility, but enforced when present.
 */
object UpdateInstaller {

    // Per-pack, not per-source-tree: :app and :pop compile this same file
    // and two installed packages may not share a FileProvider authority.
    val AUTHORITY: String = BuildConfig.UPDATE_AUTHORITY
    private const val TIMEOUT_MS = 30_000
    private const val MIN_APK_BYTES = 200_000L
    private const val MAX_APK_BYTES = 120L * 1024L * 1024L
    private val ALLOWED_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com",
    )
    private val io = Executors.newSingleThreadExecutor()
    private const val UPDATE_FILE = "core-builds-update.apk"
    private const val COMPANION_FILE = "core-builds-glyphs.apk"

    sealed class Event {
        data class Progress(val received: Long, val total: Long) : Event()
        data class Ready(val file: File) : Event()
        data class Failed(val reason: String) : Event()
    }

    fun download(
        context: Context,
        apkUrl: String,
        expectedVersionCode: Int,
        expectedSha256: String?,
        onEvent: (Event) -> Unit,
    ) {
        val app = context.applicationContext
        val main = android.os.Handler(app.mainLooper)
        io.execute {
            try {
                val file = fetchToCache(app, apkUrl, UPDATE_FILE) { rec, tot ->
                    main.post { onEvent(Event.Progress(rec, tot)) }
                }
                verifyDownloadedApk(app, file, app.packageName, expectedSha256) { code ->
                    code == expectedVersionCode && code > BuildConfig.VERSION_CODE
                }
                main.post { onEvent(Event.Ready(file)) }
            } catch (e: Exception) {
                main.post {
                    onEvent(Event.Failed(e.message ?: e.javaClass.simpleName))
                }
            }
        }
    }

    /**
     * Download the Glyphs companion (see [GlyphsCompanion]).
     *
     * Held to the same bar as a self-update, with the package and version
     * rules swapped for the companion's: it must be [packageName], exactly
     * [versionCode] (the pair ships from one release), and signed by the
     * certificate that signed this installed app. A companion that fails
     * any of those is deleted, never offered to the installer.
     */
    fun downloadCompanion(
        context: Context,
        apkUrl: String,
        packageName: String,
        versionCode: Int,
        onEvent: (Event) -> Unit,
    ) {
        val app = context.applicationContext
        val main = android.os.Handler(app.mainLooper)
        io.execute {
            try {
                val file = fetchToCache(app, apkUrl, COMPANION_FILE) { rec, tot ->
                    main.post { onEvent(Event.Progress(rec, tot)) }
                }
                verifyDownloadedApk(app, file, packageName, null) { it == versionCode }
                main.post { onEvent(Event.Ready(file)) }
            } catch (e: Exception) {
                main.post {
                    onEvent(Event.Failed(e.message ?: e.javaClass.simpleName))
                }
            }
        }
    }

    /** Compatibility for tests/callers; still signature-validates a newer APK. */
    fun download(context: Context, apkUrl: String, onEvent: (Event) -> Unit) {
        download(context, apkUrl, BuildConfig.VERSION_CODE + 1, null, onEvent)
    }

    fun canInstall(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun requestInstallPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun install(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, AUTHORITY, file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    /**
     * Hand [file] to the system installer and have it *answer*: the result
     * comes back to [activity]'s onActivityResult under [requestCode] as
     * RESULT_OK (installed), RESULT_CANCELED (backed out) or RESULT_FIRST_USER
     * (failed). [install] cannot say which - it opens the installer in its
     * own task, so the caller's next resume may come before the install
     * finishes - and a companion install has to know, because a decline
     * reverts the art style and a success applies it.
     *
     * ACTION_INSTALL_PACKAGE is deprecated from API 29 in favour of
     * PackageInstaller sessions but still honoured, and it is the one entry
     * point that reports a result on every Android the pack supports.
     */
    @Suppress("DEPRECATION")
    fun installForResult(activity: Activity, file: File, requestCode: Int) {
        val uri = FileProvider.getUriForFile(activity, AUTHORITY, file)
        val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_RETURN_RESULT, true)
        }
        activity.startActivityForResult(intent, requestCode)
    }

    private fun fetchToCache(
        context: Context,
        apkUrl: String,
        fileName: String,
        onProgress: (Long, Long) -> Unit
    ): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val dest = File(dir, fileName)
        if (dest.exists()) dest.delete()

        val start = URL(apkUrl)
        if (start.protocol != "https") {
            throw IllegalStateException("APK URL must be https")
        }
        if (start.host !in ALLOWED_HOSTS) {
            throw IllegalStateException("APK host ${start.host} is not GitHub")
        }
        var url = apkUrl
        var conn: HttpURLConnection? = null
        for (hop in 0 until 6) {
            val nextUrl = URL(url)
            if (nextUrl.protocol != "https" || nextUrl.host !in ALLOWED_HOSTS) {
                throw IllegalStateException("redirect left GitHub ($url)")
            }
            val nextConn = (nextUrl.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.android.package-archive,*/*")
                setRequestProperty("User-Agent", "CoreBuildsIconPack-Updater")
            }
            conn = nextConn
            val code = nextConn.responseCode
            if (code in 300..399) {
                val next = nextConn.getHeaderField("Location")
                    ?: throw IllegalStateException("redirect $code with no Location")
                nextConn.disconnect()
                url = if (next.startsWith("http")) next else URL(URL(url), next).toString()
            } else if (code == 200) {
                break
            } else {
                throw IllegalStateException("APK download returned HTTP $code")
            }
        }
        val c = conn ?: throw IllegalStateException("could not open $apkUrl")
        try {
            if (c.responseCode != 200) {
                throw IllegalStateException("APK download returned HTTP ${c.responseCode}")
            }
            @Suppress("DEPRECATION")
            val total = c.contentLength.toLong().let { if (it > 0) it else -1L }
            if (total > MAX_APK_BYTES) {
                throw IllegalStateException("APK exceeds ${MAX_APK_BYTES / (1024 * 1024)} MB")
            }
            var received = 0L
            c.inputStream.use { input ->
                dest.outputStream().use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        received += n
                        if (received > MAX_APK_BYTES) {
                            dest.delete()
                            throw IllegalStateException("APK exceeds ${MAX_APK_BYTES / (1024 * 1024)} MB")
                        }
                        output.write(buf, 0, n)
                        onProgress(received, total)
                    }
                }
            }
            if (received < MIN_APK_BYTES) {
                dest.delete()
                throw IllegalStateException("downloaded ${received}B — too small to be an APK")
            }
            val header = dest.inputStream().use { s ->
                val b = ByteArray(2)
                s.read(b)
                b
            }
            if (header[0] != 0x50.toByte() || header[1] != 0x4B.toByte()) {
                dest.delete()
                throw IllegalStateException("not a ZIP/APK (bad magic)")
            }
            ZipFile(dest).use { zip ->
                zip.getEntry("AndroidManifest.xml")
                    ?: throw IllegalStateException("APK missing AndroidManifest.xml")
            }
            return dest
        } finally {
            c.disconnect()
        }
    }

    private fun verifyDownloadedApk(
        context: Context,
        file: File,
        expectedPackage: String,
        expectedSha256: String?,
        versionAccepted: (Int) -> Boolean,
    ) {
        val normalizedSha = expectedSha256?.trim()?.lowercase(Locale.US).orEmpty()
        if (normalizedSha.isNotEmpty()) {
            require(normalizedSha.matches(Regex("^[0-9a-f]{64}$"))) { "invalid apkSha256 in update metadata" }
            val actual = sha256(file)
            if (actual != normalizedSha) {
                file.delete()
                throw IllegalStateException("APK checksum mismatch")
            }
        }

        val pm = context.packageManager
        val archive = archivePackageInfo(pm, file)
            ?: throw IllegalStateException("downloaded file is not an installable APK")
        if (archive.packageName != expectedPackage) {
            file.delete()
            throw IllegalStateException("APK package mismatch: ${archive.packageName}")
        }
        val archiveCode = versionCodeOf(archive)
        if (!versionAccepted(archiveCode)) {
            file.delete()
            throw IllegalStateException("APK version $archiveCode is not the version expected")
        }
        val installed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        }
        val installedCerts = signingCertDigests(installed)
        val archiveCerts = signingCertDigests(archive)
        if (installedCerts.isEmpty() || archiveCerts.isEmpty() || installedCerts.intersect(archiveCerts).isEmpty()) {
            file.delete()
            throw IllegalStateException("APK signature does not match installed app")
        }
    }

    private fun archivePackageInfo(pm: PackageManager, file: File): PackageInfo? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // Android 9 (Fire OS 7) leaves the key out of an APK file unless it is asked the old way too.
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(
                file.absolutePath,
                PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
            )
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNATURES)
        }
    }

    private fun versionCodeOf(info: PackageInfo): Int {
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode.toInt() else info.versionCode
    }

    private fun signingCertDigests(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signing = info.signingInfo ?: return emptySet()
            if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        } ?: return emptySet()
        return signatures.map { sig -> sha256(sig.toByteArray()) }.toSet()
    }

    private fun sha256(file: File): String = file.inputStream().use { input ->
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            md.update(buf, 0, n)
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
