package tv.corebuilds.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** One Core Builds wallpaper from the icon pack's published manifest. */
internal data class CoreWallpaper(val name: String, val series: String, val url: String, val thumb: String) {
    val key: String get() = url.substringAfterLast('/').substringBeforeLast('.')
}

/**
 * The home background image. A picked image or a downloaded Core Builds
 * wallpaper is decoded once to screen size and kept as one JPEG in files/,
 * so the home never decodes a 4K PNG again. Network use is limited to the
 * suite's own wallpaper feed on raw.githubusercontent.com, only when the user
 * opens the wallpaper browser.
 */
internal object WallpaperStore {
    private const val MANIFEST = "https://raw.githubusercontent.com/brevityA/CoreBuildsApps/main/Wallpapers/manifest.json"
    private const val HOST = "raw.githubusercontent.com"
    private const val MAX_W = 1920
    private const val MAX_H = 1080
    /** 40 MB: a 50-megapixel JPEG fits; a RAW file or a video picked by mistake does not. */
    private const val MAX_PICK_BYTES = 40L * 1024 * 1024

    private fun file(context: Context) = File(context.filesDir, "wallpaper.jpg")
    private fun keyFile(context: Context) = File(context.filesDir, "wallpaper.key")

    /** The Core Builds wallpaper on screen, or null for a picked image. */
    fun currentKey(context: Context): String? = keyFile(context).takeIf { it.isFile }?.readText()
    private fun thumbDir(context: Context) = File(context.cacheDir, "wall_thumbs").apply { mkdirs() }

    /** What the wallpaper is made of, for [LookGallery] to keep a copy. */
    val FILES = listOf("wallpaper.jpg", "wallpaper.key")

    /** Tells one wallpaper from another, a picked image included. */
    fun stamp(context: Context) = file(context).let { if (it.isFile) "${currentKey(context)}:${it.length()}" else "none" }

    fun has(context: Context): Boolean = file(context).isFile

    /** The saved wallpaper at screen size, or null. Disk work: call off the main thread. */
    fun load(context: Context): Bitmap? = file(context).takeIf { it.isFile }?.let { gpu(BitmapFactory.decodeFile(it.path)) }

    /** The wallpaper stays on screen for good, so its 8 MB sit in graphics memory only, not in the heap as well. [bitmap] is given up. */
    private fun gpu(bitmap: Bitmap?): Bitmap? = GpuBitmaps.of(bitmap).also { if (it !== bitmap) bitmap?.recycle() }

    fun clear(context: Context) {
        file(context).delete()
        keyFile(context).delete()
    }

    /** Saves an image the user picked on the TV. */
    fun importUri(context: Context, uri: Uri): Bitmap? = try {
        val bytes = context.contentResolver.openInputStream(uri)?.use { readCapped(it) } ?: return null
        saveBytes(context, bytes)?.also { keyFile(context).delete() }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        // A huge photo on a 1.5 GB TV: no wallpaper is better than Home crashing.
        null
    }

    /** A picked file is read whole for its EXIF; anything over [MAX_PICK_BYTES] is not a wallpaper worth the memory. */
    internal fun readCapped(input: java.io.InputStream, max: Long = MAX_PICK_BYTES): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > max) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** Saves a picture from a wallpaper plugin; [key] says which plugin it came from. */
    fun importBytes(context: Context, bytes: ByteArray, key: String): Bitmap? = try {
        saveBytes(context, bytes)?.also { keyFile(context).writeText(key) }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    /** Downloads a Core Builds wallpaper and saves it. */
    fun importCore(context: Context, wallpaper: CoreWallpaper): Bitmap? = try {
        saveBytes(context, fetch(wallpaper.url))?.also { keyFile(context).writeText(wallpaper.key) }
    } catch (_: Exception) {
        null
    }

    /** The feed's wallpapers in feed order; cached so the browser opens instantly the second time. */
    fun catalog(context: Context): List<CoreWallpaper> {
        val cache = File(context.cacheDir, "wall_manifest.json")
        val text = try {
            String(fetch(MANIFEST)).also { cache.writeText(it) }
        } catch (_: Exception) {
            cache.takeIf { it.isFile }?.readText() ?: return emptyList()
        }
        return try {
            val array = JSONObject(text).getJSONArray("wallpapers")
            (0 until array.length()).mapNotNull { i ->
                val o = array.getJSONObject(i)
                val url = o.optString("url")
                if (url.isEmpty()) null
                else CoreWallpaper(o.optString("name"), o.optString("series"), url, o.optString("thumb"))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** A small preview of [wallpaper], cached on disk after the first fetch. */
    fun thumb(context: Context, wallpaper: CoreWallpaper): Bitmap? = try {
        val cached = File(thumbDir(context), wallpaper.key + ".jpg")
        if (!cached.isFile && wallpaper.thumb.isNotEmpty()) cached.writeBytes(fetch(wallpaper.thumb))
        BitmapFactory.decodeFile(cached.path)
    } catch (_: Exception) {
        null
    }

    /** "series-2-motion" reads as "Motion". */
    fun seriesLabel(series: String): String =
        series.replace(Regex("^series-\\d+-"), "").split('-').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }

    private fun saveBytes(context: Context, bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= MAX_W && bounds.outHeight / (sample * 2) >= MAX_H) sample *= 2
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        // Phones store a portrait photo sideways and say so in EXIF; BitmapFactory ignores that.
        val decoded = upright(raw, bytes)
        val scale = minOf(1f, maxOf(MAX_W.toFloat() / decoded.width, MAX_H.toFloat() / decoded.height))
        val sized = if (scale < 1f) Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt(), (decoded.height * scale).toInt(), true) else decoded
        val target = file(context)
        val tmp = File(target.path + ".tmp")
        tmp.outputStream().use { sized.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        tmp.renameTo(target)
        return gpu(sized)
    }

    /** [bitmap] turned and mirrored as the picture's EXIF orientation says; itself when there is none. */
    internal fun upright(bitmap: Bitmap, bytes: ByteArray): Bitmap {
        val orientation = try {
            android.media.ExifInterface(java.io.ByteArrayInputStream(bytes))
                .getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Exception) {
            android.media.ExifInterface.ORIENTATION_NORMAL
        }
        val m = android.graphics.Matrix()
        when (orientation) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            android.media.ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            android.media.ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
    }

    /** [max]: a longer answer is refused. */
    fun fetch(url: String, max: Int = Int.MAX_VALUE): ByteArray {
        val parsed = URL(url)
        require(parsed.protocol == "https" && parsed.host == HOST) { "unexpected host" }
        val connection = parsed.openConnection() as HttpURLConnection
        connection.connectTimeout = 8000
        connection.readTimeout = 20000
        connection.instanceFollowRedirects = false
        try {
            if (connection.responseCode != 200) error("HTTP ${connection.responseCode}")
            if (max == Int.MAX_VALUE) return connection.inputStream.use(InputStream::readBytes)
            return connection.inputStream.use { readCapped(it, max.toLong()) } ?: error("too long")
        } finally {
            connection.disconnect()
        }
    }
}
