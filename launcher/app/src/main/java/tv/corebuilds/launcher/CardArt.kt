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
    banner: Bitmap?,
    icon: Bitmap?,
    /** The art's average colour: the plate behind an icon, and the glow behind it on the backdrop. */
    val tint: Int,
    val backdrop: Bitmap?,
    /** Where the art came from: the app itself, the chosen icon pack, or the user's pick for this app. */
    val source: ArtSource,
) {
    @Volatile var banner: Bitmap? = banner
        private set
    @Volatile var icon: Bitmap? = icon
        private set
    /** Its pictures are in graphics memory, or have been tried: [toGpu] has nothing left to do. */
    @Volatile var settled = listOfNotNull(banner, icon).all { it.config == Bitmap.Config.HARDWARE }
        private set
    @Volatile private var small: Bitmap? = null

    /**
     * Moves the pictures to graphics memory ([GpuBitmaps]). Android makes these copies one at a time
     * and waits for the GPU at each, so a cold start draws the ordinary ones and this follows once
     * Home is quiet. Off the main thread. A view that kept the old picture still draws it.
     */
    fun toGpu() {
        if (settled) return
        fun move(from: Bitmap?): Bitmap? = GpuBitmaps.of(from)?.also { if (from != null && it !== from) ArtBounds.carry(from, it) }
        banner = move(banner)
        icon = move(icon)
        settled = true
    }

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

/**
 * Pixel sizes the art is rendered at, from the card size in Customise.
 * [iconsOnly]: the look draws icons, never banners (Line), so app and pack banners give way to the app's icon.
 * [cutIcons]: icons take the hex-cut corners of the look's cards; otherwise rounded ones.
 */
internal data class ArtSpec(
    val cardWidth: Int, val cardHeight: Int, val iconSize: Int, val source: String, val cornerRadius: Float = 0f,
    val iconsOnly: Boolean = false, val cutIcons: Boolean = true,
)

internal object CardArtFactory {
    /** Pack art this much wider than tall is a banner; anything squarer is an icon. */
    private const val BANNER_ASPECT = 1.4f
    /** A banner loses at most this much of itself to the card's crop before it is shown whole instead. */
    private const val CROP_KEEPS = 0.94f
    /** A plain icon drawn smaller than this share of its square has margins worth cutting... */
    private const val SMALL_INK = 0.7f
    /** ...and is brought up to this share, about what other icons fill. */
    private const val INK = 0.86f
    /** An adaptive icon's logo covers at least this share of its plate. */
    private const val LOGO = 0.66f
    private const val MAX_ZOOM = 3f
    /** Behind art too dark for Core's cards. */
    const val LIGHT_PLATE = 0xFFE6EDF3.toInt()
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

    /**
     * A 16:9 picture that fills the card. Art of another shape is cropped only when that costs next
     * to nothing; else it is shown whole, its own edge colour carried on to the card's sides. A
     * picture the user chose always fills the card.
     */
    private fun bannerArt(spec: ArtSpec, drawable: Drawable, source: ArtSource): CardArt {
        val w = spec.cardWidth.coerceAtLeast(1)
        val h = spec.cardHeight.coerceAtLeast(1)
        val shape = drawable.intrinsicWidth.toFloat() / drawable.intrinsicHeight / (w.toFloat() / h)
        val whole = source != ArtSource.CUSTOM && shape > 0f && minOf(shape, 1 / shape) < CROP_KEEPS
        // Rounded in the bitmap itself, so the corners match the card wherever it is drawn.
        var banner = render(drawable, w, h, crop = !whole, cornerRadius = if (whole) 0f else spec.cornerRadius)
        val tint = averageColor(banner)
        val ground = when {
            source == ArtSource.APP && lostOnDark(banner) -> LIGHT_PLATE
            whole -> edgeColor(banner, shape)
            else -> null
        }
        if (whole || ground != null) banner = grounded(banner, ground, spec.cornerRadius)
        return CardArt(GpuBitmaps.of(banner), null, tint, soften(banner), source)
    }

    /**
     * A square icon, finished here so that every place that draws it (rows, layouts, folders, lists)
     * shows the same thing. An adaptive icon is its own two layers in Core's shape, not the TV's
     * mask. An app's plain icon loses wide empty margins, takes that shape when it is a solid
     * square, and gets a light plate when it is too dark to see. Pack and own art is left alone.
     */
    private fun iconArt(spec: ArtSpec, drawable: Drawable, source: ArtSource): CardArt {
        val size = spec.iconSize.coerceAtLeast(1)
        (drawable as? android.graphics.drawable.AdaptiveIconDrawable)?.let { adaptive(it, size, spec.cutIcons) }?.let {
            return CardArt(null, GpuBitmaps.of(it), averageColor(it), null, source)
        }
        var icon = render(drawable, size, size, crop = false)
        val tint = averageColor(icon)
        if (source == ArtSource.APP) {
            val box = inkBox(icon)
            val share = maxOf(box.width(), box.height()).toFloat() / size
            when {
                share < SMALL_INK && share > 0f -> icon = zoomed(drawable, Rect(0, 0, size, size), box, minOf(INK / share, MAX_ZOOM), size)
                solidCorners(icon) -> icon = shaped(icon, spec.cutIcons)
            }
            if (lostOnDark(icon)) icon = onLightPlate(icon, spec.cutIcons)
        }
        return CardArt(null, GpuBitmaps.of(icon), tint, null, source)
    }

    /**
     * An adaptive icon at [size] px. Android draws 108 units of each layer and keeps the middle 72
     * inside its mask, so the middle 72 fill the bitmap; a small logo is brought up to [LOGO] of it.
     * Null when a layer is missing or the logo layer draws nothing.
     */
    private fun adaptive(icon: android.graphics.drawable.AdaptiveIconDrawable, size: Int, cut: Boolean): Bitmap? = try {
        val background = icon.background
        val foreground = icon.foreground
        if (background == null || foreground == null) null else {
            val whole = size * 108 / 72
            val off = (whole - size) / 2
            val frame = Rect(-off, -off, whole - off, whole - off)
            var logo = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            draw(foreground, Canvas(logo), frame)
            if (!hasInk(logo)) null else {
                val box = inkBox(logo)
                val share = maxOf(box.width(), box.height()).toFloat() / size
                if (share < LOGO) logo = zoomed(foreground, frame, box, minOf(LOGO / share, MAX_ZOOM), size)
                val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                draw(background, canvas, frame)
                canvas.drawBitmap(logo, 0f, 0f, null)
                shaped(out, cut)
            }
        }
    } catch (_: RuntimeException) {
        null
    }

    private fun draw(drawable: Drawable, canvas: Canvas, bounds: Rect) {
        val previous = Rect(drawable.bounds)
        drawable.bounds = bounds
        drawable.draw(canvas)
        drawable.bounds = previous
    }

    /** [drawable], drawn in [frame] before, drawn again [by] times larger with [box] in the middle of a [size] px square. */
    private fun zoomed(drawable: Drawable, frame: Rect, box: Rect, by: Float, size: Int): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        fun x(v: Int) = ((v - box.exactCenterX()) * by + size / 2f).toInt()
        fun y(v: Int) = ((v - box.exactCenterY()) * by + size / 2f).toInt()
        draw(drawable, Canvas(out), Rect(x(frame.left), y(frame.top), x(frame.right), y(frame.bottom)))
        return out
    }

    private fun pixels(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }

    private fun inkBox(b: Bitmap): Rect = ArtBounds.trimmed(pixels(b), b.width, b.height)?.let { Rect(it[0], it[1], it[2], it[3]) } ?: Rect(0, 0, b.width, b.height)

    private fun solidCorners(b: Bitmap): Boolean =
        listOf(0, b.width - 1).all { x -> listOf(0, b.height - 1).all { y -> Color.alpha(b.getPixel(x, y)) == 255 } }

    /** A logo on a clear ground whose colour would hardly show on Core's dark cards. */
    private fun lostOnDark(b: Bitmap): Boolean {
        val px = pixels(b)
        val box = inkBox(b)
        if (ArtBounds.filled(px, b.width, box.left, box.top, box.right, box.bottom)) return false
        val colour = ArtBounds.mainColor(px) ?: return false
        return Palette.contrast(colour, NIGHT) < ArtBounds.LOST_CONTRAST
    }

    /** [b] with the corners of an icon: hex-cut, or rounded. */
    private fun shaped(b: Bitmap, cut: Boolean): Bitmap = filledShape(b.width, cut) {
        shader = android.graphics.BitmapShader(b, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
    }

    private fun onLightPlate(icon: Bitmap, cut: Boolean): Bitmap {
        val size = icon.width
        val inset = size * (1 - LOGO) / 2
        val out = filledShape(size, cut) { color = LIGHT_PLATE }
        Canvas(out).drawBitmap(icon, null, RectF(inset, inset, size - inset, size - inset), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private inline fun filledShape(size: Int, cut: Boolean, fill: android.graphics.Paint.() -> Unit): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val s = size.toFloat()
        val path = Path()
        if (cut) cutPath(path, 0f, 0f, s, s, s * 0.2f) else path.addRoundRect(RectF(0f, 0f, s, s), s * 0.22f, s * 0.22f, Path.Direction.CW)
        Canvas(out).drawPath(path, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply(fill))
        return out
    }

    /** [art] on a card-size ground of [ground] (clear when null) with [radius] corners. */
    private fun grounded(art: Bitmap, ground: Int?, radius: Float): Bitmap {
        val out = Bitmap.createBitmap(art.width, art.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.clipPath(Path().apply { addRoundRect(RectF(0f, 0f, art.width.toFloat(), art.height.toFloat()), radius, radius, Path.Direction.CW) })
        ground?.let { canvas.drawColor(it) }
        canvas.drawBitmap(art, 0f, 0f, null)
        return out
    }

    /**
     * The colour along the two edges a banner shown whole stops short at ([shape] below 1: its left
     * and right, else its top and bottom); null when they are clear, for a logo with no ground.
     */
    private fun edgeColor(b: Bitmap, shape: Float): Int? {
        var r = 0; var g = 0; var bl = 0; var n = 0
        fun add(p: Int) { if (Color.alpha(p) > 200) { r += Color.red(p); g += Color.green(p); bl += Color.blue(p); n++ } }
        val steps = 24
        if (shape < 1f) {
            val gap = ((b.width - b.width * shape) / 2).toInt() + 1
            for (i in 0 until steps) { val y = b.height * i / steps; add(b.getPixel(gap.coerceIn(0, b.width - 1), y)); add(b.getPixel((b.width - 1 - gap).coerceAtLeast(0), y)) }
        } else {
            val gap = ((b.height - b.height / shape) / 2).toInt() + 1
            for (i in 0 until steps) { val x = b.width * i / steps; add(b.getPixel(x, gap.coerceIn(0, b.height - 1))); add(b.getPixel(x, (b.height - 1 - gap).coerceAtLeast(0))) }
        }
        return if (n < steps) null else Color.rgb(r / n, g / n, bl / n)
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
