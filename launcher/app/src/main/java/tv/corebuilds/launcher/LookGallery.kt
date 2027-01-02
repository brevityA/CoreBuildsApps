package tv.corebuilds.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.File

/** One look in the gallery. [wallpaper] and [motion] are names in Core Builds' own lists, never addresses. */
internal class GalleryLook(
    val id: String,
    val name: String,
    val by: String,
    val rev: Int,
    val wallpaper: String?,
    val motion: String?,
    val settings: JSONObject,
)

/** Home as it was before a gallery look: its look settings, and the picture or loop it had behind it. */
internal class KeptLook(val id: String, val before: String, val at: Long)

/**
 * The look gallery: whole looks for Home that Core Builds has gone through, from one list in the
 * Core Builds repository, read when its page opens. A look is settings from [LookShare]'s fixed
 * list and the name of a Core Builds wallpaper or loop: no code, no addresses and no one's pictures.
 *
 * Home as it was is kept before a look goes on, so trying one never costs anybody their own set-up:
 * the last [OWN_MAX] the user made themself, whatever they try in between.
 */
// Written with commit(): what was kept must be on disk before Home changes.
@SuppressLint("ApplySharedPref")
internal object LookGallery {
    private const val BASE = "https://raw.githubusercontent.com/brevityA/CoreBuildsApps/main/Looks/"
    private const val FEED = BASE + "gallery.json"
    const val FORM = "https://github.com/brevityA/CoreBuildsApps/issues/new?template=4.share_a_look.yml"

    private const val FEED_MAX = 512 * 1024
    private const val PREVIEW_MAX = 600 * 1024
    private const val LOOKS_MAX = 200
    private val ID = Regex("[a-z0-9][a-z0-9-]{0,39}")

    /** How many of the user's own are kept, and how many gallery looks for Undo to go back to. */
    const val OWN_MAX = 3
    const val TRIED_MAX = 2

    private const val PREFS = "look_gallery"
    private const val WORN = "worn"
    private const val WORN_SETTINGS = "worn_settings"
    private const val WORN_PICTURE = "worn_picture"

    /** In an Undo step: which kept look has the picture that went with it. */
    const val UNDO_KEY = "look gallery"

    /**
     * What a gallery look never changes: how well this person can read the screen and how much moves on
     * it, and how far in this TV's picture has to sit.
     */
    val THEIRS = setOf("text_scale", "high_contrast", "bold_focus", "motion_level", "side_margin", "show_hints", "add_card")

    /** The list as last read, kept while Core runs: a look that changes the type rebuilds Home with the page open. */
    @Volatile var looks: List<GalleryLook>? = null

    // ---------------------------------------------------------------- the list

    /** Network: off the main thread. The last good list when offline, or null when there has never been one. */
    fun load(context: Context): List<GalleryLook>? {
        val version = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt()
        val cache = File(context.cacheDir, "look_gallery.json")
        val fresh = try { String(WallpaperStore.fetch(FEED, FEED_MAX)).takeIf { parse(it, version) != null } } catch (_: Exception) { null }
        if (fresh != null) try { cache.writeText(fresh) } catch (_: java.io.IOException) { }
        return try { parse(fresh ?: cache.takeIf { it.isFile }?.readText(), version) } catch (_: java.io.IOException) { null }
    }

    /** Null when [text] is not the list; a look this version cannot wear, or that is not whole, is left out. */
    fun parse(text: String?, version: Int): List<GalleryLook>? = try {
        val root = JSONObject(text ?: "")
        if (root.optString("gallery") != "core-launcher" || root.optInt("v") != 1) null else {
            val all = root.getJSONArray("looks")
            (0 until minOf(all.length(), LOOKS_MAX)).mapNotNull { i ->
                val o = all.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id")
                val name = line(o.optString("name"))
                val settings = o.optJSONObject("settings")
                if (!ID.matches(id) || name.isEmpty() || settings == null || settings.length() == 0 || o.optInt("needs") > version) null
                else GalleryLook(id, name, line(o.optString("by")), o.optInt("rev", 1),
                    o.optString("wallpaper").takeIf { ID.matches(it) }, o.optString("motion").takeIf { ID.matches(it) }, settings)
            }.distinctBy { it.id }
        }
    } catch (_: Exception) {
        null
    }

    private fun line(s: String) = s.filterNot { it.isISOControl() }.trim().take(40)

    /** The look's picture, kept on this TV after the first time. Network: off the main thread. */
    fun preview(context: Context, look: GalleryLook): Bitmap? = try {
        val dir = File(context.cacheDir, "look_previews").apply { mkdirs() }
        val file = File(dir, "${look.id}-${look.rev}.jpg")
        if (!file.isFile) {
            val bytes = WallpaperStore.fetch(BASE + "previews/${look.id}.jpg", PREVIEW_MAX)
            val tmp = File(dir, "${look.id}.tmp")
            tmp.writeBytes(bytes)
            tmp.renameTo(file)
        }
        // A picture cut short would stay broken for good: fetch it again next time.
        BitmapFactory.decodeFile(file.path).also { if (it == null) file.delete() }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    // ---------------------------------------------------------------- wearing one

    private fun home(context: Context) = context.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE)
    private fun own(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The slideshow changes the wallpaper by itself, so it goes off with a look and comes back with the old one. */
    private const val SLIDESHOW = "wall_slideshow"

    /** Whether [key] is a look's to change, here and when the user's own comes back. */
    private fun decides(key: String) = (LookShare.isLookKey(key) && key !in THEIRS) || key == SLIDESHOW

    /** Everything a look decides, as it is now. */
    private fun now(context: Context): Map<String, Any> =
        home(context).all.entries.filter { (k, v) -> v != null && decides(k) }.associate { (k, v) -> k to v!! }

    private fun text(settings: Map<String, Any>) = SettingsSnapshot.toJson(mapOf("look" to settings.toSortedMap()))

    private fun picture(context: Context) = "${WallpaperStore.stamp(context)} ${CoreMotion.currentKey(context)}"

    /** The gallery look on Home, or null: none, or Home has been changed since. */
    fun worn(context: Context): String? {
        val p = own(context)
        val id = p.getString(WORN, null) ?: return null
        return id.takeIf { p.getString(WORN_SETTINGS, null) == text(now(context)) && p.getString(WORN_PICTURE, null) == picture(context) }
    }

    /**
     * Home's look settings with [look] on: Core's defaults, and the look over them. What is the
     * user's own ([THEIRS]) is not in it. Nothing is written.
     */
    fun dressed(context: Context, look: GalleryLook, light: Boolean): Map<String, Any> {
        val before = now(context)
        val worn = LookShare.whole(context, look.settings).toMutableMap()
        worn.keys.removeAll(THEIRS)
        // Which shows are listed is the user's choice; how they are drawn is the look's.
        val mine = WatchInfo.parse(before["watch_info"] as? String)
        worn["watch_info"] = WatchInfo.parse(worn["watch_info"] as? String).copy(age = mine.age, startedOnly = mine.startedOnly).stored()
        // A widget with the user's own picture on it keeps its look.
        val pictured = WidgetLook.parse(before["widget_looks"] as? String).filterValues { it.picture.isNotEmpty() }
        val theirs = WidgetLook.parse(worn["widget_looks"] as? String).mapValues { it.value.copy(picture = "") }
        worn["widget_looks"] = WidgetLook.stored(theirs + pictured)
        when {
            look.motion != null && !light -> worn["backdrop"] = Backdrop.MOTION.name
            look.wallpaper != null -> worn["backdrop"] = Backdrop.WALLPAPER.name
            worn["backdrop"] == Backdrop.WALLPAPER.name || worn["backdrop"] == Backdrop.MOTION.name -> worn["backdrop"] = Backdrop.CORE_BUILDS.name
        }
        worn[SLIDESHOW] = 0
        return worn
    }

    /** What [put] needs to have on hand: fetched before anything on Home changes. */
    class Ready(val look: GalleryLook, val light: Boolean, val wall: ByteArray?, val loop: ByteArray?)

    /** Network: off the main thread. Null when the look's picture cannot be had; nothing has changed then. */
    fun fetch(context: Context, look: GalleryLook, light: Boolean): Ready? = try {
        val loop = look.motion.takeIf { !light }
        when {
            loop != null -> CoreMotion.catalog(context).firstOrNull { it.key == loop }?.let { Ready(look, light, null, WallpaperStore.fetch(it.url, LOOP_MAX)) }
            look.wallpaper != null -> WallpaperStore.catalog(context).firstOrNull { it.key == look.wallpaper }?.let { Ready(look, light, WallpaperStore.fetch(it.url, WALL_MAX), null) }
            else -> Ready(look, light, null, null)
        }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    private const val WALL_MAX = 40 * 1024 * 1024
    private const val LOOP_MAX = 40 * 1024 * 1024

    /**
     * Keeps Home as it is, then puts [ready]'s picture in place. Disk: off the main thread. Returns
     * the kept look's id, or null when it could not be kept or the picture is broken; Home is as it was then.
     */
    fun place(context: Context, ready: Ready): String? {
        val kept = keep(context, ready.look.name) ?: return null
        val ok = when {
            ready.loop != null -> CoreMotion.save(context, ready.look.motion!!, ready.loop)
            ready.wall != null -> WallpaperStore.importBytes(context, ready.wall, ready.look.wallpaper!!) != null
            else -> true
        }
        if (!ok) pictures(context, kept)
        return kept.takeIf { ok }
    }

    /** Writes the look's settings. Main thread: Home's own saves happen there too. */
    fun put(context: Context, ready: Ready) {
        val worn = dressed(context, ready.look, ready.light)
        write(context, worn)
        WallpaperPlugins.select(context, null)
        own(context).edit().putString(WORN, ready.look.id).putString(WORN_SETTINGS, text(now(context))).putString(WORN_PICTURE, picture(context)).commit()
    }

    /** Makes Home's look settings exactly [look]; every other setting stays. */
    private fun write(context: Context, look: Map<String, Any>) {
        val p = home(context)
        val edit = p.edit()
        for (key in p.all.keys) if (decides(key) && key !in look) edit.remove(key)
        for ((key, value) in look) when (value) {
            is Boolean -> edit.putBoolean(key, value)
            is Int -> edit.putInt(key, value)
            is Long -> edit.putLong(key, value)
            is Float -> edit.putFloat(key, value)
            is String -> edit.putString(key, value)
        }
        edit.commit()
    }

    // ---------------------------------------------------------------- what was there before

    private fun root(context: Context) = File(context.filesDir, "kept_looks")
    private const val INFO = "look.json"

    /** Takes [to]'s place in one step; throws when it cannot. */
    private fun File.over(to: File) { java.nio.file.Files.move(toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) }

    private class Entry(val dir: File, val look: KeptLook, val own: Boolean, val settings: String, val plugin: android.content.ComponentName?)

    private fun entries(context: Context): List<Entry> = root(context).listFiles().orEmpty().mapNotNull { dir ->
        try {
            val o = JSONObject(File(dir, INFO).readText())
            Entry(dir, KeptLook(dir.name, o.getString("before"), o.getLong("at")), o.getBoolean("own"), o.getString("settings"),
                android.content.ComponentName.unflattenFromString(o.optString("plugin")))
        } catch (_: Exception) {
            null
        }
    }.sortedWith(compareByDescending<Entry> { it.look.at }.thenByDescending { it.look.id })

    /** The user's own, newest first. */
    fun kept(context: Context): List<KeptLook> = entries(context).filter { it.own }.map { it.look }

    /** Keeps Home as it is now, before [before] goes on. Returns its id, or null when it could not be written. */
    @Synchronized
    fun keep(context: Context, before: String): String? {
        val mine = worn(context) == null
        val settings = text(now(context))
        val all = entries(context)
        // Trying look after look: what was there before is kept once, and moves to the top.
        val same = all.firstOrNull { it.own == mine && it.settings == settings && samePictures(context, it.dir) }
        val id = same?.look?.id ?: ((all.maxOfOrNull { it.look.id.toLongOrNull() ?: 0L } ?: 0L) + 1).toString()
        val dir = File(root(context), id)
        try {
            dir.mkdirs()
            if (same == null) PICTURES.forEach { name -> File(context.filesDir, name).takeIf { it.isFile }?.copyTo(File(dir, name), overwrite = true) }
            val tmp = File(dir, "$INFO.tmp")
            // The same one again keeps the name it is known by.
            tmp.writeText(JSONObject().put("before", before.ifEmpty { same?.look?.before ?: "" }).put("at", System.currentTimeMillis()).put("own", mine).put("settings", settings)
                .put("plugin", WallpaperPlugins.selected(context)?.flattenToString() ?: "").toString())
            tmp.over(File(dir, INFO))
        } catch (_: java.io.IOException) {
            if (same == null) dir.deleteRecursively()
            return null
        }
        val after = entries(context)
        val stay = (after.filter { it.own }.take(OWN_MAX) + after.filter { !it.own }.take(TRIED_MAX)).map { it.dir.name }.toSet()
        root(context).listFiles().orEmpty().filter { it.name !in stay }.forEach { it.deleteRecursively() }
        return id
    }

    private val PICTURES = WallpaperStore.FILES + CoreMotion.FILES

    private fun samePictures(context: Context, dir: File) = PICTURES.all { name ->
        val a = File(context.filesDir, name)
        val b = File(dir, name)
        a.isFile == b.isFile && (!a.isFile || a.length() == b.length() && a.inputStream().buffered().use { x -> b.inputStream().buffered().use { y -> sameBytes(x, y) } })
    }

    private fun sameBytes(a: java.io.InputStream, b: java.io.InputStream): Boolean {
        while (true) {
            val x = a.read()
            if (x != b.read()) return false
            if (x < 0) return true
        }
    }

    /** Puts a kept look's picture and loop back. Disk: off the main thread. False when it is no longer kept. */
    fun pictures(context: Context, id: String): Boolean {
        val dir = entries(context).firstOrNull { it.look.id == id }?.dir ?: return false
        return try {
            // All of them copied first: a full TV then stops this before any has changed.
            val ready = PICTURES.filter { File(dir, it).isFile }.associateWith { File(context.filesDir, "$it.kept") }
            try {
                ready.forEach { (name, tmp) -> File(dir, name).copyTo(tmp, overwrite = true) }
                for (name in PICTURES) ready[name]?.over(File(context.filesDir, name)) ?: File(context.filesDir, name).delete()
            } finally {
                ready.values.forEach { it.delete() }
            }
            true
        } catch (_: java.io.IOException) {
            false
        }
    }

    /** Hands the wallpaper back to the app that was choosing it for a kept look, if that is still here. */
    fun chooser(context: Context, id: String) {
        val plugin = entries(context).firstOrNull { it.look.id == id }?.plugin
        WallpaperPlugins.select(context, plugin?.takeIf { try { context.packageManager.getServiceInfo(it, 0); true } catch (_: Exception) { false } })
    }

    /** Puts a kept look's settings back. Main thread, as [put]. */
    fun restore(context: Context, id: String): Boolean {
        val entry = entries(context).firstOrNull { it.look.id == id } ?: return false
        val settings = SettingsSnapshot.fromJson(entry.settings)?.get("look") ?: return false
        write(context, settings)
        chooser(context, id)
        own(context).edit().clear().commit()
        return true
    }
}
