package tv.corebuilds.launcher

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import tv.corebuilds.launcher.LauncherActivity.Companion.REQUEST_PICK_IMAGE
import tv.corebuilds.launcher.LauncherActivity.Companion.WIDGET_ART

/** Pictures put behind widgets: copied here at widget size, and named in [WidgetLook.picture]. */
internal object WidgetPictures {
    /** The widest widget at 1080p; a larger picture is only memory. */
    private const val MAX_W = 960
    private val NAME = Regex("widget-[0-9]{1,19}\\.jpg")

    /** [brightest]: the average colour of its brightest part, which the words must read on. */
    class Loaded(val bitmap: Bitmap, val brightest: Int)

    /** Saved a moment ago and not in any setting yet: another picture's [sweep] leaves these. */
    val fresh: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    fun named(name: String) = NAME.matches(name)

    private fun dir(context: Context) = File(context.filesDir, "custom_art").apply { mkdirs() }

    /** Saves [bytes] scaled down and the right way up; null when it is no picture. Disk work. */
    fun save(context: Context, bytes: ByteArray): String? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_W) sample *= 2
        val raw = if (bounds.outWidth <= 0) null else BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        raw?.let { WallpaperStore.upright(it, bytes) }?.let { full ->
            val sized = if (full.width <= MAX_W) full else Bitmap.createScaledBitmap(full, MAX_W, (full.height * MAX_W / full.width).coerceAtLeast(1), true)
            // Several are saved one after another, some within the same millisecond.
            val name = synchronized(fresh) {
                generateSequence(System.currentTimeMillis()) { it + 1 }.map { "widget-$it.jpg" }.first { it !in fresh && !File(dir(context), it).exists() }.also { fresh += it }
            }
            val tmp = File(dir(context), "$name.tmp")
            val ok = tmp.outputStream().use { sized.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            if (ok && tmp.renameTo(File(dir(context), name))) name else { tmp.delete(); fresh -= name; null }
        }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    /** Null when the file is gone (a look shared from another TV names a picture this one never had). Disk work. */
    fun load(context: Context, name: String): Loaded? = try {
        if (!named(name)) null else BitmapFactory.decodeFile(File(dir(context), name).path)?.let { bitmap ->
            val brightest = brightest(bitmap)
            Loaded(GpuBitmaps.of(bitmap) ?: bitmap, brightest)
        }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    private val pale = java.util.WeakHashMap<Bitmap, Boolean>()

    /** Remembers whether [shown]'s picture has a part as light as a white page; [pixels] is the copy that can be read. Off the main thread. */
    fun note(shown: Bitmap, pixels: Bitmap) = (Palette.luminance(brightest(pixels)) > 0.5).let { p -> synchronized(pale) { pale[shown] = p } }

    /** True for a picture [note] found pale: words over it need it darker. */
    fun pale(shown: Bitmap): Boolean = synchronized(pale) { pale[shown] == true }

    /** Halved until each pixel stands for a patch about as large as a word, then the brightest of them. */
    fun brightest(bitmap: Bitmap): Int {
        var small = bitmap
        while (small.width > 24 && small.height > 2) small = Bitmap.createScaledBitmap(small, small.width / 2, (small.height / 2).coerceAtLeast(1), true)
        val pixels = IntArray(small.width * small.height)
        small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
        return pixels.maxBy(Palette::luminance) or 0xFF000000.toInt()
    }

    /**
     * Every settings file's text; null while one is being saved. Android moves the old file aside
     * and writes the new one in its place, so a file can go between being listed and read (Home
     * closed with an error), and half of one would call a picture unused that a saved look still has.
     */
    internal fun savedSettings(dir: File): List<String>? = try {
        val files = dir.listFiles().orEmpty()
        if (files.any { it.name.endsWith(".bak") }) null
        else files.filter { it.name.endsWith(".xml") }.map { it.readText() }.takeIf { all -> all.all { t -> t.trimEnd().let { it.endsWith("</map>") || it.endsWith("<map />") } } }
    } catch (_: java.io.IOException) {
        null
    }

    /** Deletes pictures no saved setting names (this Home, another profile, a saved look) and [keep] does not either. Disk work. */
    fun sweep(context: Context, keep: (String) -> Boolean) {
        val old = dir(context).listFiles().orEmpty().filter { named(it.name) && it.name !in fresh && !keep(it.name) }
        if (old.isEmpty()) return
        val saved = savedSettings(File(context.dataDir, "shared_prefs")) ?: return
        old.filter { f -> saved.none { f.name in it } }.forEach { it.delete() }
    }
}

/** What goes behind a widget's words: nothing, one of Core Builds' wallpapers, or a picture on this TV. */
internal fun LauncherActivity.widgetPicturePage(kind: WidgetKind): PanelPage {
    if (!panel.crawling) backdrop.preview = null
    val current = widgetLookOf(kind).picture
    return PanelPage(Widgets.name(this, kind).uppercase(java.util.Locale.getDefault()), getString(R.string.widget_picture), body = getString(R.string.widget_picture_body), items = listOf(
        PanelItem(getString(R.string.widget_picture_none), selected = current.isEmpty()) { pictureWall = null; setWidgetPicture(kind, ""); panel.back() },
        PanelItem(getString(R.string.wallpaper_core), meta = getString(R.string.wallpaper_core_meta), kind = ItemKind.NAV) { panel.push { seriesPage(kind) } },
        PanelItem(getString(R.string.art_image)) {
            pendingArtApp = WIDGET_ART + kind.name
            if (!startPicker(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQUEST_PICK_IMAGE, getString(R.string.wallpaper_pick))) {
                pendingArtApp = null
                toast(getString(R.string.art_no_image_picker))
            }
        },
    ))
}

/** Reads a picture off the main thread, keeps a copy and puts it behind [kind]; [wall] says which wallpaper it was, for its row. */
internal fun LauncherActivity.takeWidgetPicture(kind: WidgetKind, wall: String? = null, read: () -> ByteArray?) = if (kind.base == WidgetKind.PHOTOS) { pictureWall = wall; addPhotos(kind, listOf(read)) } else runNet {
    val name = try { read() } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }?.let { WidgetPictures.save(applicationContext, it) }
    runOnUiThread {
        if (isFinishing || isDestroyed) return@runOnUiThread
        if (name == null) { toast(getString(R.string.wallpaper_failed)); return@runOnUiThread }
        previewKey = null
        backdrop.preview = null
        pictureWall = wall
        setWidgetPicture(kind, name)
        if (panel.isOpen) panel.refresh()
        sweepPictures()
    }
}

/** Deletes the pictures nothing uses any more. Undo can still bring back the ones it remembers. */
internal fun LauncherActivity.sweepPictures() {
    val now = state.settings.widgetLooks.values.map { it.picture } + state.settings.widgetPhotos.names + state.settings.photoSets.values.flatMap { it.names }
    WidgetPictures.fresh -= now.toSet()
    val undoable = HashSet<String>().also { all ->
        undo.any { step ->
            step[LauncherPreferences.FILE]?.get("widget_looks")?.let { v -> WidgetLook.parse(v.toString()).values.forEach { all += it.picture } }
            for (k in WidgetKind.entries) if (k.base == WidgetKind.PHOTOS)
                step[LauncherPreferences.FILE]?.get(LauncherPreferences.copyKey(LauncherPreferences.KEY_WIDGET_PHOTOS, k))?.let { v -> all += WidgetPhotos.parse(v.toString()).names }
            false
        }
    }
    runLocal { WidgetPictures.sweep(applicationContext) { it in now || it in undoable } }
}

/** Reads [card]'s own picture when the choice has changed. */
internal fun LauncherActivity.updateWidgetPicture(card: WidgetCard) {
    val name = widgetLookOf(card.widget).picture
    if (name == card.pictureName) return
    card.awaitPicture(name)
    if (name.isEmpty()) return
    runLocal {
        val loaded = WidgetPictures.load(applicationContext, name)
        runOnUiThread { if (!isDestroyed) card.showPicture(name, loaded) }
    }
}
