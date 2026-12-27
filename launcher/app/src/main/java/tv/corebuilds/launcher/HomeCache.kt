package tv.corebuilds.launcher

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The last home the launcher drew, kept on disk so a cold start (after a
 * reboot, or after Android reclaimed the process) paints the shelves at once
 * while the real app scan runs. The scan's result replaces it; when nothing
 * changed, the shelves are not even rebuilt.
 */
internal object HomeCache {
    /** 2: icons are finished in [CardArtFactory]; a cache from before holds them unfinished. */
    private const val VERSION = 2

    private fun dir(context: Context) = File(context.cacheDir, "home_cache")

    fun save(context: Context, apps: List<LaunchableApp>) {
        try {
            val tmp = File(context.cacheDir, "home_cache.tmp").apply { deleteRecursively(); mkdirs() }
            val list = JSONArray()
            apps.forEachIndexed { i, app ->
                fun put(name: String, bitmap: Bitmap?): String? = bitmap?.let {
                    val f = File(tmp, "$i-$name.png")
                    f.outputStream().use { out -> GpuBitmaps.readable(it).compress(Bitmap.CompressFormat.PNG, 100, out) }
                    f.name
                }
                list.put(JSONObject()
                    .put("pkg", app.packageName)
                    .put("activity", app.activityName)
                    .put("label", app.label)
                    .put("tv", app.tvOptimized)
                    .put("updated", app.lastUpdateTime)
                    .put("artKey", app.artKey)
                    .put("utility", app.utility)
                    .put("ck", app.artCacheKey)
                    .put("tint", app.art.tint)
                    .put("source", app.art.source.name)
                    .putOpt("banner", put("banner", app.art.banner))
                    .putOpt("icon", put("icon", app.art.icon))
                    .putOpt("backdrop", put("backdrop", app.art.backdrop)))
            }
            File(tmp, "index.json").writeText(JSONObject().put("v", VERSION).put("apps", list).toString())
            val target = dir(context)
            target.deleteRecursively()
            tmp.renameTo(target)
        } catch (_: Exception) {
            dir(context).deleteRecursively()
        }
    }

    /** The cached home, or empty when there is none or it is unreadable. Disk work: call off the main thread. */
    fun load(context: Context): List<LaunchableApp> = try {
        val d = dir(context)
        val root = JSONObject(File(d, "index.json").readText())
        if (root.optInt("v") != VERSION) emptyList() else {
            val list = root.getJSONArray("apps")
            var readAFile = false
            fun entry(i: Int): LaunchableApp {
                val o = list.getJSONObject(i)
                fun bmp(key: String): Bitmap? = o.optString(key).takeIf { it.isNotEmpty() }?.let {
                    readAFile = true
                    BitmapFactory.decodeFile(File(d, it).path)
                }
                // The card art goes straight to graphics memory; the tiny backdrop stays readable for the blur.
                fun gpu(key: String): Bitmap? = GpuBitmaps.of(bmp(key))
                return LaunchableApp(
                    packageName = o.getString("pkg"),
                    activityName = o.getString("activity"),
                    label = o.getString("label"),
                    tvOptimized = o.getBoolean("tv"),
                    lastUpdateTime = o.getLong("updated"),
                    art = CardArt(gpu("banner"), gpu("icon"), o.getInt("tint"), bmp("backdrop"),
                        ArtSource.entries.firstOrNull { it.name == o.optString("source") } ?: ArtSource.APP).also { it.clear },
                    artKey = o.optString("artKey"),
                    utility = o.optBoolean("utility"),
                    artCacheKey = o.optString("ck"),
                )
            }
            // Read on this thread until one picture has come off the disk: decoding a file runs a
            // one-time native setup, and the first time must not happen on four threads at once
            // (Robolectric's desktop graphics aborts the whole test JVM when it does).
            val apps = ArrayList<LaunchableApp>(list.length())
            while (apps.size < list.length() && !readAFile) apps += entry(apps.size)
            // Decoding is most of the time a cold start waits for: spread the rest over the cores.
            val rest = apps.size until list.length()
            if (!rest.isEmpty()) {
                val pool = java.util.concurrent.Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
                try { pool.invokeAll(rest.map { i -> java.util.concurrent.Callable { entry(i) } }).mapTo(apps) { it.get() } } finally { pool.shutdown() }
            }
            apps
        }
    } catch (_: Exception) {
        emptyList()
    }
}

/**
 * Every launcher setting (rows, favourites, hidden apps, theme, Quick
 * settings) as one JSON file in Downloads, and back. Pictures the user picked
 * for cards and the wallpaper image are not included: only their settings.
 */
internal object LauncherBackup {
    const val FILE_NAME = "core-launcher-backup.json"
    // card_extras: each app's own page (name, opening, double press, stack, scene).
    private val FILES = listOf("launcher_private_preferences", QuickSettings.PREFS, "key_remap", "folders", "card_extras")

    fun toJson(context: Context): String {
        val root = JSONObject().put("app", "core-launcher").put("v", 1)
        for (name in FILES) {
            val entries = JSONObject()
            for ((key, value) in context.getSharedPreferences(name, Context.MODE_PRIVATE).all) {
                val typed = when (value) {
                    is Boolean -> JSONObject().put("t", "b").put("v", value)
                    is Int -> JSONObject().put("t", "i").put("v", value)
                    is Long -> JSONObject().put("t", "l").put("v", value)
                    is Float -> JSONObject().put("t", "f").put("v", value.toDouble())
                    is String -> JSONObject().put("t", "s").put("v", value)
                    is Set<*> -> JSONObject().put("t", "ss").put("v", JSONArray(value.map { it.toString() }))
                    else -> continue
                }
                entries.put(key, typed)
            }
            root.put(name, entries)
        }
        return root.toString(2)
    }

    /** Replaces the settings with [json]'s. False when it is not a launcher backup. */
    fun restore(context: Context, json: String): Boolean = try {
        val root = JSONObject(json)
        if (root.optString("app") != "core-launcher") false else {
            val before = JSONObject(toJson(context))
            // An edited or damaged backup must not leave settings Home cannot read on every start:
            // if any part fails, or Home cannot read the result, the settings from before come back.
            val ok = try {
                write(context, root)
                LauncherPreferences.readSettings(context)
                true
            } catch (_: Exception) {
                false
            }
            if (!ok) write(context, before)
            Folders.reset()
            AppTweaks.reset()
            ok
        }
    } catch (_: Exception) {
        false
    }

    private fun write(context: Context, root: JSONObject) {
        for (name in FILES) {
                val entries = root.optJSONObject(name) ?: continue
                val edit = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
                for (key in entries.keys()) {
                    val e = entries.optJSONObject(key) ?: continue
                    if (!e.has("t") || !e.has("v")) continue
                    when (e.getString("t")) {
                        "b" -> edit.putBoolean(key, e.getBoolean("v"))
                        "i" -> edit.putInt(key, e.getInt("v"))
                        "l" -> edit.putLong(key, e.getLong("v"))
                        "f" -> edit.putFloat(key, e.getDouble("v").toFloat())
                        "s" -> edit.putString(key, e.getString("v"))
                        "ss" -> edit.putStringSet(key, e.getJSONArray("v").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() })
                    }
                }
                edit.commit()
            }
    }

    /** Writes the backup to Downloads (replacing this app's earlier one). Returns where, or null. */
    fun saveToDownloads(context: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return OwnFiles.save(context, FILE_NAME, toJson(context))
        return try {
            val resolver = context.contentResolver
            ownBackup(context)?.let { resolver.delete(it, null, null) }
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, FILE_NAME)
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { it.write(toJson(context).toByteArray()) } ?: return null
            "Download/$FILE_NAME"
        } catch (_: Exception) {
            null
        }
    }

    /** The backup this install wrote to Downloads, if it is still there. */
    fun ownBackup(context: Context): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return OwnFiles.saved(context, FILE_NAME)
        return try {
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Downloads._ID),
                "${MediaStore.Downloads.DISPLAY_NAME} = ?",
                arrayOf(FILE_NAME),
                null,
            )?.use { c -> if (c.moveToFirst()) android.content.ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)) else null }
        } catch (_: Exception) {
            null
        }
    }

    fun read(context: Context, uri: Uri): String? = try {
        context.contentResolver.openInputStream(uri)?.use { String(it.readBytes()) }
    } catch (_: Exception) {
        null
    }
}

/**
 * Before Android 10 the shared Downloads folder needs a storage permission Core does not ask for,
 * so the backup and the shared look go to Core's own folder there. Uninstalling Core removes them.
 */
internal object OwnFiles {
    fun save(context: Context, name: String, text: String): String? = try {
        context.getExternalFilesDir(null)?.let { dir ->
            java.io.File(dir, name).writeText(text)
            "Android/data/${context.packageName}/files/$name"
        }
    } catch (_: java.io.IOException) {
        null
    }

    fun saved(context: Context, name: String): Uri? =
        context.getExternalFilesDir(null)?.let { java.io.File(it, name) }?.takeIf { it.isFile }?.let(Uri::fromFile)
}
