package tv.corebuilds.launcher

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.util.Base64
import android.util.LruCache
import android.view.View
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/** The shape behind every tile's icon in Quick settings. */
internal enum class QsShape { CIRCLE, HEXAGON, NONE }

/** Core's own icons in Quick settings: quiet, or in the accent colour. Apps and pictures keep their own colours. */
internal enum class QsColour { PLAIN, ACCENT }

/**
 * The icon the user picked for one Quick settings tile. Kept as text inside Quick settings' own
 * file, a small copy of the picture included: Core Keys draws the same sheet from another package,
 * which can read that file but none of the launcher's pictures.
 */
internal sealed class QsIcon {
    /** One of Core's own icons, by name ([QsIcons.GLYPHS]). */
    data class Glyph(val name: String) : QsIcon()
    data class Pack(val packageName: String, val drawable: String) : QsIcon()
    /** A small WebP, as Base64. */
    data class Picture(val data: String) : QsIcon()

    fun stored(): String = when (this) {
        is Glyph -> "core|$name"
        is Pack -> "res|$packageName|$drawable"
        is Picture -> "img|$data"
    }

    companion object {
        fun parse(value: String): QsIcon? {
            val parts = value.split('|')
            return when {
                parts.size == 2 && parts[0] == "core" && parts[1] in QsIcons.GLYPHS -> Glyph(parts[1])
                parts.size == 3 && parts[0] == "res" && parts[1].isNotBlank() && parts[2].isNotBlank() -> Pack(parts[1], parts[2])
                parts.size == 2 && parts[0] == "img" && parts[1].isNotBlank() -> Picture(parts[1])
                else -> null
            }
        }
    }
}

internal object QsIcons {
    /** Core's icons a tile can wear: the stored name, the drawing, and what the picker calls it. */
    val GLYPHS: Map<String, Pair<Int, Int>> = linkedMapOf(
        "picture" to (R.drawable.qs_picture to R.string.input_icon_screen),
        "sound" to (R.drawable.qs_volume to R.string.input_icon_sound),
        "eq" to (R.drawable.qs_eq to R.string.qs_core_eq),
        "console" to (R.drawable.qs_game to R.string.input_icon_console),
        "hdmi" to (R.drawable.qs_input to R.string.input_icon_hdmi),
        "keystone" to (R.drawable.qs_keystone to R.string.qs_keystone),
        "network" to (R.drawable.qs_wifi to R.string.qs_network),
        "bluetooth" to (R.drawable.qs_bluetooth to R.string.qs_bluetooth),
        "stats" to (R.drawable.qs_stats to R.string.qs_stats),
        "accessibility" to (R.drawable.qs_accessibility to R.string.qs_accessibility),
        "clock" to (R.drawable.qs_clock to R.string.qs_date_time),
        "settings" to (R.drawable.qs_settings to R.string.qs_all_settings),
        "palette" to (R.drawable.qs_palette to R.string.qs_theme),
        "apps" to (R.drawable.qs_switcher to R.string.switcher_tile),
        "assistant" to (R.drawable.shortcut_assistant to R.string.shortcut_gemini),
        "customise" to (R.drawable.ic_customise to R.string.customise),
        "restart" to (R.drawable.qs_restart to R.string.restart_core),
    )

    /** The side of a kept picture: past the largest badge on a 1080p TV, a few KB each. */
    private const val KEPT_PX = 128

    /** A picture drawn once at badge size. [solid]: it has no clear background, so it fills the badge's shape. */
    class Drawn(val bitmap: Bitmap, val solid: Boolean)

    private val drawn = LruCache<String, Drawn>(48)
    private val loader = Executors.newSingleThreadExecutor { r -> Thread(r, "qs-icons").apply { isDaemon = true } }

    fun cached(key: String, px: Int): Drawn? = drawn.get("$px/$key")

    /** Draws [key]'s picture off the main thread, then hands it to [view] on it. A picture that is gone hands over nothing. */
    fun load(view: View, key: String, px: Int, source: () -> Drawable?, then: (Drawn) -> Unit) {
        cached(key, px)?.let { then(it); return }
        loader.execute {
            val made = make(px, source) ?: return@execute
            drawn.put("$px/$key", made)
            view.post { then(made) }
        }
    }

    fun make(px: Int, source: () -> Drawable?): Drawn? = try {
        source()?.let { draw(it, px) }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    /** The picture behind a pick that is not one of Core's own icons. */
    fun drawable(context: Context, icon: QsIcon): Drawable? = when (icon) {
        is QsIcon.Glyph -> null
        is QsIcon.Pack -> CustomArtStore.load(context, CustomArt.PackResource(icon.packageName, icon.drawable))
        is QsIcon.Picture -> try {
            Base64.decode(icon.data, Base64.NO_WRAP).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                ?.let { android.graphics.drawable.BitmapDrawable(context.resources, it) }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun appIcon(context: Context, packageName: String): Drawable? = try {
        context.packageManager.getApplicationIcon(packageName)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    /** What a pack's browser or the image picker gave, as something both of Core's apps can draw. The saved copy goes. */
    fun keep(context: Context, art: CustomArt): QsIcon? = when (art) {
        is CustomArt.PackResource -> QsIcon.Pack(art.packageName, art.drawable)
        is CustomArt.Image -> {
            val made = make(KEPT_PX) { CustomArtStore.load(context, art) }
            CustomArtStore.discard(context, art)
            made?.let { QsIcon.Picture(encode(it.bitmap)) }
        }
    }

    @Suppress("DEPRECATION") // WEBP is the one Android 9 has; it keeps a clear background too.
    private fun encode(bitmap: Bitmap): String = ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.WEBP, 85, out)
        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun draw(d: Drawable, px: Int): Drawn {
        val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        if (d is AdaptiveIconDrawable) {
            // Its layers without the TV's own mask, so it takes Core's shape. They bleed past the edge by design.
            val bleed = (px * AdaptiveIconDrawable.getExtraInsetFraction()).toInt()
            for (layer in listOfNotNull(d.background, d.foreground)) {
                layer.setBounds(-bleed, -bleed, px + bleed, px + bleed)
                layer.draw(canvas)
            }
            return Drawn(out, solid = true)
        }
        val w = d.intrinsicWidth.takeIf { it > 0 } ?: px
        val h = d.intrinsicHeight.takeIf { it > 0 } ?: px
        fun place(scale: Float) {
            val dw = (w * scale).toInt().coerceAtLeast(1)
            val dh = (h * scale).toInt().coerceAtLeast(1)
            d.setBounds((px - dw) / 2, (px - dh) / 2, (px - dw) / 2 + dw, (px - dh) / 2 + dh)
            d.draw(canvas)
        }
        // Cropped to the square first: corners that are filled in mean a photo or a tile.
        place(px / minOf(w, h).toFloat())
        val e = px - 1
        val solid = listOf(out.getPixel(0, 0), out.getPixel(e, 0), out.getPixel(0, e), out.getPixel(e, e)).all { Color.alpha(it) > 200 }
        if (!solid) {
            // A logo on a clear background: whole, however wide.
            out.eraseColor(Color.TRANSPARENT)
            place(px / maxOf(w, h).toFloat())
        }
        return Drawn(out, solid)
    }
}

/** The mark on a Quick settings tile: Core's icon, an app's or a picture, on the chosen shape. */
internal class QsBadge(context: Context, private val shape: QsShape, glyph: Int?) : View(context) {
    private val glyph: Drawable? = glyph?.let { context.getDrawable(it)?.mutate() }
    var picture: QsIcons.Drawn? = null
        set(value) { field = value; invalidate() }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val image = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val from = Rect()
    private val to = Rect()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun paint(back: Int, mark: Int) {
        fill.color = back
        glyph?.setTint(mark)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        outline(w.toFloat(), h.toFloat())
    }

    private fun outline(w: Float, h: Float) {
        path.reset()
        when (shape) {
            QsShape.CIRCLE -> path.addOval(0f, 0f, w, h, Path.Direction.CW)
            QsShape.HEXAGON -> {
                // Point up, as every hexagon of Core's.
                val side = w * 0.067f
                path.moveTo(w / 2f, 0f); path.lineTo(w - side, h * 0.25f); path.lineTo(w - side, h * 0.75f)
                path.lineTo(w / 2f, h); path.lineTo(side, h * 0.75f); path.lineTo(side, h * 0.25f); path.close()
            }
            // Only a picture without a clear background is cut: a soft square.
            QsShape.NONE -> path.addRoundRect(0f, 0f, w, h, w * 0.22f, h * 0.22f, Path.Direction.CW)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val p = picture
        if (shape != QsShape.NONE) canvas.drawPath(path, fill)
        if (p != null) {
            from.set(0, 0, p.bitmap.width, p.bitmap.height)
            if (p.solid) {
                to.set(0, 0, width, height)
                val saved = canvas.save()
                canvas.clipPath(path)
                canvas.drawBitmap(p.bitmap, from, to, image)
                canvas.restoreToCount(saved)
            } else {
                val inset = (width * if (shape == QsShape.NONE) 0f else 0.17f).toInt()
                to.set(inset, inset, width - inset, height - inset)
                canvas.drawBitmap(p.bitmap, from, to, image)
            }
            return
        }
        val g = glyph ?: return
        val inset = (width * if (shape == QsShape.NONE) 0.14f else 0.25f).toInt()
        g.setBounds(inset, inset, width - inset, height - inset)
        g.draw(canvas)
    }
}
