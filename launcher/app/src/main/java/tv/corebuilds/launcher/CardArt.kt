package tv.corebuilds.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Rect
import android.graphics.drawable.Drawable

/**
 * What a card draws, decided once per app per scan and kept at card size:
 * a 16:9 [banner] that fills the card, or a square [icon] on a plate tinted
 * from the icon itself. [backdrop] is a tiny softened copy the background
 * scales up behind the home screen; scaling a 48 x 27 image to full screen
 * is the blur, so it costs the same on Android 11 as on 15.
 */
internal class CardArt(
    val banner: Bitmap?,
    val icon: Bitmap?,
    /** The art's average colour: the plate behind an icon, and the glow behind it on the backdrop. */
    val tint: Int,
    val backdrop: Bitmap?,
    /** Where the art came from: the app itself, the chosen icon pack, or the user's pick for this app. */
    val source: ArtSource,
    /**
     * An adaptive icon's logo layer on its own, transparent around it: what the layouts' tiles
     * draw on a plate of [plate], Core's shape instead of the TV's icon mask.
     */
    val glyph: Bitmap? = null,
    /** The adaptive icon's background colour, behind [glyph]. */
    val plate: Int? = null,
) {
    @Volatile private var small: Bitmap? = null

    /**
     * An icon pack's or the user's own art on a clear ground (a cut-out logo, not a picture with its
     * own background): every layout draws it as it is, with no tile, plate, frame, edge light or
     * shadow behind it, whatever Behind icons says. Focus shows as the lift and a soft glow. An
     * app's own art keeps its plate: its transparent corners are the TV's icon mask, not a design.
     */
    val clear: Boolean by lazy {
        source != ArtSource.APP && (banner ?: icon)?.let { !ArtBounds.of(it).filled } == true
    }

    /**
     * The art at [height] px tall for the side panel's small thumbnails (the
     * favourites picker, per-app pages). Card-size art squeezed into 32 dp in
     * one step looked pixelated: a hardware bitmap is sampled without mipmaps,
     * so most of its pixels are skipped. This halves it a step at a time, each
     * step filtered, and keeps the result.
     */
    fun thumbnail(height: Int): Bitmap? {
        val src = banner ?: icon ?: return null
        small?.takeIf { it.height == height }?.let { return it }
        if (height <= 0 || src.height <= height * 2) return src
        return try {
            var cur = GpuBitmaps.readable(src)
            while (cur.height / 2 >= height) {
                val next = Bitmap.createScaledBitmap(cur, cur.width / 2, cur.height / 2, true)
                if (cur !== src) cur.recycle()
                cur = next
            }
            val width = (cur.width * height.toFloat() / cur.height).toInt().coerceAtLeast(1)
            val done = Bitmap.createScaledBitmap(cur, width, height, true)
            if (cur !== src && cur !== done) cur.recycle()
            (GpuBitmaps.of(done) ?: done).also { small = it }
        } catch (_: RuntimeException) {
            src
        }
    }
}

internal enum class ArtSource { APP, PACK, CUSTOM }

/**
 * Card artwork kept as hardware bitmaps, the way Android's own launcher keeps
 * its icons: the pixels live in graphics memory, already on the GPU. Ordinary
 * bitmaps sit in the app's heap, which a TV with little RAM swaps out while you
 * watch something else, so Home would have to page them back in, and upload
 * them again, before its icons could show. Hardware bitmaps cannot be read or
 * drawn into, so make one only once every pixel read (tint, backdrop) is done.
 */
internal object GpuBitmaps {
    /** Off under Robolectric, whose software renders cannot draw hardware bitmaps. */
    @JvmField var enabled = android.os.Build.FINGERPRINT != "robolectric"

    fun of(bitmap: Bitmap?): Bitmap? {
        if (!enabled || bitmap == null || bitmap.config == Bitmap.Config.HARDWARE) return bitmap
        return try { bitmap.copy(Bitmap.Config.HARDWARE, false) ?: bitmap } catch (_: Exception) { bitmap }
    }

    /** A readable copy of [bitmap], for code that needs its pixels. */
    fun readable(bitmap: Bitmap): Bitmap =
        if (bitmap.config != Bitmap.Config.HARDWARE) bitmap
        else try { bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap } catch (_: Exception) { bitmap }
}

/** Pixel sizes the art is rendered at, from the card size in Customise. */
/** [iconsOnly]: the look draws icons, never banners (Line), so app and pack banners give way to the app's icon. */
internal data class ArtSpec(val cardWidth: Int, val cardHeight: Int, val iconSize: Int, val source: String, val cornerRadius: Float = 0f, val iconsOnly: Boolean = false)

internal object CardArtFactory {
    /** Pack art this much wider than tall is a banner; anything squarer is an icon. */
    private const val BANNER_ASPECT = 1.4f
    private const val BACKDROP_WIDTH = 48
    private const val BACKDROP_HEIGHT = 27

    /**
     * The card for one app: [packArt] (the user's pick or the icon pack's) when
     * there is one, else the app's own banner, else its icon. Art at least 1.4x
     * wider than tall fills the card; squarer art sits on a tinted plate.
     */
    fun create(
        spec: ArtSpec,
        packArt: Drawable?,
        appBanner: () -> Drawable?,
        appIcon: () -> Drawable,
        packSource: ArtSource = ArtSource.PACK,
    ): CardArt {
        // A user's own pick stays what they chose; a pack's banner steps aside in an icons-only look.
        if (packArt != null && !(spec.iconsOnly && packSource != ArtSource.CUSTOM && isBanner(packArt))) {
            // [clear] read here, off the main thread, not when the first card is built.
            return (if (isBanner(packArt)) bannerArt(spec, packArt, packSource) else iconArt(spec, packArt, packSource)).also { it.clear }
        }
        if (!spec.iconsOnly) appBanner()?.let { return bannerArt(spec, it, ArtSource.APP) }
        return iconArt(spec, appIcon(), ArtSource.APP)
    }

    private fun isBanner(drawable: Drawable): Boolean {
        val w = drawable.intrinsicWidth
        val h = drawable.intrinsicHeight
        return w > 0 && h > 0 && w.toFloat() / h >= BANNER_ASPECT
    }

    private fun bannerArt(spec: ArtSpec, drawable: Drawable, source: ArtSource): CardArt {
        // Rounded in the bitmap itself, so the corners match the card wherever it is drawn.
        val banner = render(drawable, spec.cardWidth, spec.cardHeight, crop = true, cornerRadius = spec.cornerRadius)
        return CardArt(GpuBitmaps.of(banner), null, averageColor(banner), soften(banner), source)
    }

    private fun iconArt(spec: ArtSpec, drawable: Drawable, source: ArtSource): CardArt {
        val icon = render(drawable, spec.iconSize, spec.iconSize, crop = false)
        val adaptive = drawable as? android.graphics.drawable.AdaptiveIconDrawable
        val glyph = adaptive?.foreground?.let { glyph(it, spec.iconSize) }
        val plate = adaptive?.background?.let { bg ->
            (bg as? android.graphics.drawable.ColorDrawable)?.color ?: averageColor(render(bg, 16, 16, crop = true))
        }
        return CardArt(null, GpuBitmaps.of(icon), averageColor(icon), null, source,
            glyph = glyph?.let { GpuBitmaps.of(it) }, plate = plate?.takeIf { glyph != null })
    }

    /**
     * An adaptive icon's foreground at [size] px: Android draws 108 units of it and keeps the
     * middle 72 inside its mask, so the middle 72 fill the bitmap. Null when it draws nothing.
     */
    private fun glyph(foreground: Drawable, size: Int): Bitmap? = try {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val whole = size * 108 / 72
        val off = (whole - size) / 2
        val previous = Rect(foreground.bounds)
        foreground.setBounds(-off, -off, whole - off, whole - off)
        foreground.draw(Canvas(bitmap))
        foreground.bounds = previous
        bitmap.takeIf { hasInk(it) }
    } catch (_: RuntimeException) {
        null
    }

    private fun hasInk(bitmap: Bitmap): Boolean {
        val small = Bitmap.createScaledBitmap(bitmap, 12, 12, true)
        var any = false
        for (y in 0 until 12) for (x in 0 until 12) if (Color.alpha(small.getPixel(x, y)) >= 128) any = true
        if (small !== bitmap) small.recycle()
        return any
    }

    /** Draws [drawable] into a [width] x [height] bitmap: centre-cropped, or fitted inside. */
    fun render(drawable: Drawable, width: Int, height: Int, crop: Boolean, cornerRadius: Float = 0f): Bitmap {
        val bitmap = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (cornerRadius > 0f) {
            canvas.clipPath(Path().apply {
                addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), cornerRadius, cornerRadius, Path.Direction.CW)
            })
        }
        val iw = drawable.intrinsicWidth.takeIf { it > 0 } ?: width
        val ih = drawable.intrinsicHeight.takeIf { it > 0 } ?: height
        val scale = if (crop) maxOf(width.toFloat() / iw, height.toFloat() / ih) else minOf(width.toFloat() / iw, height.toFloat() / ih)
        val dw = (iw * scale).toInt()
        val dh = (ih * scale).toInt()
        val left = (width - dw) / 2
        val top = (height - dh) / 2
        val previous = Rect(drawable.bounds)
        drawable.setBounds(left, top, left + dw, top + dh)
        drawable.draw(canvas)
        drawable.bounds = previous
        return bitmap
    }

    /** The mean colour of the visibly opaque pixels; Night when there are none. */
    fun averageColor(bitmap: Bitmap): Int {
        val small = Bitmap.createScaledBitmap(bitmap, 12, 12, true)
        var r = 0L; var g = 0L; var b = 0L; var n = 0L
        for (y in 0 until small.height) for (x in 0 until small.width) {
            val p = small.getPixel(x, y)
            if (Color.alpha(p) < 128) continue
            r += Color.red(p); g += Color.green(p); b += Color.blue(p); n++
        }
        if (small !== bitmap) small.recycle()
        if (n == 0L) return NIGHT
        return Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
    }

    /** A 48 x 27 copy box-blurred twice; the background scales it up with filtering. */
    fun soften(bitmap: Bitmap): Bitmap {
        val small = Bitmap.createScaledBitmap(bitmap, BACKDROP_WIDTH, BACKDROP_HEIGHT, true)
        val out = if (small.isMutable) small else small.copy(Bitmap.Config.ARGB_8888, true).also { small.recycle() }
        repeat(2) { boxBlur(out, radius = 2) }
        return out
    }

    private fun boxBlur(bitmap: Bitmap, radius: Int) {
        val w = bitmap.width
        val h = bitmap.height
        val src = IntArray(w * h)
        bitmap.getPixels(src, 0, w, 0, 0, w, h)
        val tmp = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) tmp[y * w + x] = mean(src, w, h, x, y, radius, horizontal = true)
        for (y in 0 until h) for (x in 0 until w) src[y * w + x] = mean(tmp, w, h, x, y, radius, horizontal = false)
        bitmap.setPixels(src, 0, w, 0, 0, w, h)
    }

    private fun mean(px: IntArray, w: Int, h: Int, x: Int, y: Int, radius: Int, horizontal: Boolean): Int {
        var a = 0; var r = 0; var g = 0; var b = 0; var n = 0
        for (d in -radius..radius) {
            val sx = if (horizontal) (x + d).coerceIn(0, w - 1) else x
            val sy = if (horizontal) y else (y + d).coerceIn(0, h - 1)
            val p = px[sy * w + sx]
            a += Color.alpha(p); r += Color.red(p); g += Color.green(p); b += Color.blue(p); n++
        }
        return Color.argb(a / n, r / n, g / n, b / n)
    }

    /** [color] mixed toward [toward] by [amount] (0 keeps it, 1 replaces it). */
    fun mix(color: Int, toward: Int, amount: Float): Int {
        val t = amount.coerceIn(0f, 1f)
        fun ch(a: Int, b: Int) = (a + (b - a) * t).toInt()
        return Color.rgb(ch(Color.red(color), Color.red(toward)), ch(Color.green(color), Color.green(toward)), ch(Color.blue(color), Color.blue(toward)))
    }

    const val NIGHT = 0xFF11161B.toInt()
    const val VOID = 0xFF0A0D10.toInt()
}
