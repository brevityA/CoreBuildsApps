package tv.corebuilds.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.View
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Customise › Look › Transparent icons: how an icon with nothing behind it is drawn, at rest and in focus. */
internal enum class IconEffect { SOFT, OUTLINE, NEON, LIFTED, ONE_COLOUR, WAKE, GLASS, REFLECTION }

/** The effect's colour: what suits each effect, the accent, the app's own colour, or white. */
internal enum class EffectColour { AUTO, ACCENT, APP, WHITE }

internal enum class EffectStrength(val factor: Float) { SUBTLE(0.6f), STANDARD(1f), STRONG(1.5f) }

/**
 * Draws icons that have no plate. Soft light is the bloom the cards and layouts draw themselves;
 * every other effect is drawn here, the same in rows, folders and the layouts.
 *
 * What an effect needs from an icon's pixels (its blurred shape, its outline, its edges) is worked
 * out once, off the main thread, and kept as small alpha masks for as long as the icon itself.
 * Focus only changes how strongly they are drawn, so nothing runs while Home sits still. Until the
 * masks are ready the icon is drawn without them. Main thread only, except [build].
 */
internal object IconFx {
    var effect = IconEffect.SOFT
    var colour = EffectColour.AUTO
    var strength = EffectStrength.STANDARD

    /** Whether icons with no plate go through [draw]; Soft light does not. */
    val drawn get() = effect != IconEffect.SOFT

    /** Whether the layouts draw [art] with no tile: clear art always, and with an effect on, any icon Behind icons leaves without a plate. */
    fun floats(art: CardArt?, plate: IconPlate): Boolean =
        art != null && (art.clear || drawn && (plate == IconPlate.NONE || plate == IconPlate.LOGO) && isLogo(art))

    /** An icon, or a banner that is a logo on a clear ground; not a picture that fills its card. */
    fun isLogo(art: CardArt) = art.banner?.let { !ArtBounds.of(it).filled } ?: (art.icon != null)

    /** The light a focused icon gets; [tint] is its colour when [mark] has none of its own. */
    fun light(mark: Bitmap?, tint: Int): Int = when (colour) {
        EffectColour.AUTO -> if (effect == IconEffect.WAKE) own(mark, tint) else Accent.primary
        EffectColour.ACCENT -> Accent.primary
        EffectColour.APP -> own(mark, tint)
        EffectColour.WHITE -> WHITE
    }

    /** An app's colour, lifted until it reads on a dark background. */
    private fun own(mark: Bitmap?, tint: Int) = Palette.readable(mark?.let { ArtBounds.of(it).vivid } ?: tint, CardArtFactory.NIGHT, 3.0)

    /** The effect's colour at rest, where it has one of its own. */
    private fun rest(mark: Bitmap, tint: Int): Int = when (colour) {
        EffectColour.AUTO -> when (effect) {
            IconEffect.OUTLINE -> 0xFFBEC8D7.toInt()
            IconEffect.NEON -> own(mark, tint)
            IconEffect.ONE_COLOUR -> Accent.primary
            IconEffect.LIFTED -> 0xFF000000.toInt()
            else -> WHITE
        }
        EffectColour.ACCENT -> Accent.primary
        EffectColour.APP -> own(mark, tint)
        EffectColour.WHITE -> WHITE
    }

    // ------------------------------------------------------------ the masks

    internal data class Key(val effect: IconEffect, val strength: EffectStrength)

    /** One icon's masks. [unit] is 1% of the logo's size in its own pixels; masks reach [REACH] units past the logo. */
    internal class Layers(
        val key: Key, val unit: Float,
        val halo: Bitmap? = null, val line: Bitmap? = null,
        val lit: Bitmap? = null, val shade: Bitmap? = null, val mirror: Bitmap? = null,
        /** The logo's darkest and lightest parts, 0 to 1. */
        val dark: Float = 0f, val bright: Float = 1f,
    )

    private class Waiting(val key: Key) { val views = ArrayList<WeakReference<View>>() }

    private val ready = WeakHashMap<Bitmap, Layers>()
    private val waiting = WeakHashMap<Bitmap, Waiting>()
    private val main = Handler(Looper.getMainLooper())
    private val worker by lazy {
        Executors.newSingleThreadExecutor { r ->
            Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "icon-effects")
        }
    }

    /** Tests draw once and look: the masks are made on the spot there. */
    @JvmField var inline = android.os.Build.FINGERPRINT == "robolectric"

    /** [bitmap]'s masks for the effect in use, or null while they are made; [view] is drawn again when they are. */
    private fun layers(bitmap: Bitmap, view: View): Layers? {
        val key = Key(effect, strength)
        ready[bitmap]?.takeIf { it.key == key }?.let { return it }
        if (inline) return build(bitmap, key)?.also { ready[bitmap] = it }
        val job = waiting[bitmap]?.takeIf { it.key == key } ?: Waiting(key).also { w ->
            waiting[bitmap] = w
            worker.execute {
                val made = build(bitmap, key)
                main.post {
                    // The effect may have been changed while this ran: that asked again, with its own key.
                    if (waiting[bitmap] === w) {
                        waiting.remove(bitmap)
                        ready[bitmap] = made ?: Layers(key, 0f)
                        w.views.forEach { it.get()?.invalidate() }
                    }
                }
            }
        }
        if (job.views.none { it.get() === view }) job.views += WeakReference(view)
        return null
    }

    /** [to] is the same picture as [from]: its masks are not made twice. Main thread. */
    fun carry(from: Bitmap, to: Bitmap) { ready[from]?.let { ready[to] = it } }

    /** How far, in units, a glow reaches past the logo. */
    private const val REACH = 16f
    /** Gaps in a logo up to twice this many units wide (between letters, say) are closed before it is traced. */
    private const val CLOSE = 7f
    /** The traced line's distance from the logo, and its width, in units. */
    private const val LINE_GAP = 3.4f
    private const val LINE_WIDTH = 1.7f
    private const val WORK_MAX = 480f
    /** A reflection shows this share of the logo, from its foot up. */
    private const val MIRROR = 0.42f
    private const val WHITE = 0xFFFFFFFF.toInt()

    internal fun unit(w: Int, h: Int) = sqrt(w.toFloat() * h) / 100f

    /** Safe off the main thread: reads the picture, touches nothing shared. Null when it cannot be read. */
    internal fun build(bitmap: Bitmap, key: Key): Layers? = try {
        val ink = ArtBounds.of(bitmap).rect
        val src = GpuBitmaps.readable(bitmap)
        try {
            val unit = unit(ink.width(), ink.height())
            val pad = REACH * unit
            val k = min(1f, WORK_MAX / (max(ink.width(), ink.height()) + 2 * pad))
            val w = ((ink.width() + 2 * pad) * k).roundToInt().coerceAtLeast(4)
            val h = ((ink.height() + 2 * pad) * k).roundToInt().coerceAtLeast(4)
            val u = unit * k
            val sheet = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Canvas(sheet).drawBitmap(src, ink, RectF(pad * k, pad * k, w - pad * k, h - pad * k), Paint(Paint.FILTER_BITMAP_FLAG))
            val px = IntArray(w * h)
            sheet.getPixels(px, 0, w, 0, 0, w, h)
            sheet.recycle()
            val alpha = FloatArray(px.size) { (px[it] ushr 24) / 255f }
            val f = key.strength.factor
            var line: Bitmap? = null; var lit: Bitmap? = null; var shade: Bitmap? = null; var mirror: Bitmap? = null
            var dark = 0f; var bright = 1f
            when (key.effect) {
                IconEffect.OUTLINE, IconEffect.NEON -> line = mask(outline(alpha, w, h, u, max(1.2f, LINE_WIDTH * f * u)), w, h)
                IconEffect.GLASS -> {
                    val s = max(1, (1.2f * u * f).roundToInt())
                    lit = mask(edge(alpha, w, h, s), w, h)
                    shade = mask(edge(alpha, w, h, -s), w, h)
                }
                IconEffect.REFLECTION -> mirror = mirror(src, ink, k, f)
                else -> Unit
            }
            if (key.effect == IconEffect.ONE_COLOUR || key.effect == IconEffect.WAKE || key.effect == IconEffect.GLASS) range(px).let { dark = it.first; bright = it.second }
            // Outline is a line and no light.
            val halo = if (key.effect == IconEffect.OUTLINE) null else halo(alpha, w, h, pad * k, f)
            Layers(key, unit, halo, line, lit, shade, mirror, dark, bright)
        } finally { if (src !== bitmap) src.recycle() }
    } catch (_: RuntimeException) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    private fun mask(a: FloatArray, w: Int, h: Int): Bitmap {
        val px = IntArray(a.size) { (a[it].coerceIn(0f, 1f) * 255f).roundToInt() shl 24 }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8).apply { setPixels(px, 0, w, 0, 0, w, h) }
    }

    /** The shape at a quarter of the size, blurred until it fades out just inside [reach]. */
    private fun halo(a: FloatArray, w: Int, h: Int, reach: Float, gain: Float): Bitmap {
        val qw = (w + 3) / 4
        val qh = (h + 3) / 4
        var m = FloatArray(qw * qh)
        for (y in 0 until h) for (x in 0 until w) m[y / 4 * qw + x / 4] += a[y * w + x] / 16f
        val r = (reach / 4f / 3f).toInt().coerceAtLeast(1)
        repeat(3) { m = blur(blur(m, qw, qh, r, true), qw, qh, r, false) }
        // As strong for thin lettering as for a solid badge: the brightest point is what is scaled.
        val peak = m.max().coerceAtLeast(0.02f)
        for (i in m.indices) m[i] = m[i] / peak * min(1f, 0.85f * gain)
        return mask(m, qw, qh)
    }

    private fun blur(a: FloatArray, w: Int, h: Int, r: Int, across: Boolean): FloatArray {
        val out = FloatArray(a.size)
        val n = if (across) w else h
        val step = if (across) 1 else w
        for (row in 0 until if (across) h else w) {
            val at = if (across) row * w else row
            var sum = 0f
            for (i in 0..min(r, n - 1)) sum += a[at + i * step]
            for (i in 0 until n) {
                out[at + i * step] = max(0f, sum) / (2 * r + 1)
                if (i + r + 1 < n) sum += a[at + (i + r + 1) * step]
                if (i - r >= 0) sum -= a[at + (i - r) * step]
            }
        }
        return out
    }

    /**
     * A line [width] px wide round the logo's outer edge alone. Tracing every edge filled small
     * lettering, so the gaps between letters are closed first and holes inside are left out.
     */
    private fun outline(a: FloatArray, w: Int, h: Int, u: Float, width: Float): FloatArray {
        val toInk = distance(BooleanArray(a.size) { a[it] >= 0.5f }, w, h)
        val close = CLOSE * u
        // Everything reachable from the border without coming near the logo is outside it.
        val outside = BooleanArray(a.size)
        val stack = IntArray(a.size)
        var top = 0
        fun visit(i: Int) { if (!outside[i] && toInk[i] > close) { outside[i] = true; stack[top++] = i } }
        for (x in 0 until w) { visit(x); visit((h - 1) * w + x) }
        for (y in 0 until h) { visit(y * w); visit(y * w + w - 1) }
        while (top > 0) {
            val i = stack[--top]
            val x = i % w
            if (x > 0) visit(i - 1)
            if (x < w - 1) visit(i + 1)
            if (i >= w) visit(i - w)
            if (i < a.size - w) visit(i + w)
        }
        val fromOutside = distance(outside, w, h)
        val near = close - LINE_GAP * u
        return FloatArray(a.size) { i -> min(fromOutside[i] - near + 0.5f, near + width - fromOutside[i] + 0.5f).coerceIn(0f, 1f) }
    }

    /** Each pixel's distance to the nearest set one (Felzenszwalb and Huttenlocher's two-pass transform). */
    internal fun distance(set: BooleanArray, w: Int, h: Int): FloatArray {
        val far = 1e9f
        val d = FloatArray(set.size) { if (set[it]) 0f else far }
        val n = max(w, h)
        val f = FloatArray(n); val v = IntArray(n); val z = FloatArray(n + 1)
        fun pass(at: Int, step: Int, len: Int) {
            for (i in 0 until len) f[i] = d[at + i * step]
            var k = 0
            v[0] = 0; z[0] = -far; z[1] = far
            for (q in 1 until len) {
                fun cross() = ((f[q] + q * q) - (f[v[k]] + v[k] * v[k])) / (2 * q - 2 * v[k])
                var s = cross()
                while (k > 0 && s <= z[k]) { k--; s = cross() }
                if (s > z[k]) k++
                v[k] = q; z[k] = if (k == 0) -far else s; z[k + 1] = far
            }
            k = 0
            for (q in 0 until len) {
                while (z[k + 1] < q) k++
                val dx = q - v[k]
                d[at + q * step] = dx * dx + f[v[k]]
            }
        }
        for (x in 0 until w) pass(x, w, h)
        for (y in 0 until h) pass(y * w, 1, w)
        for (i in d.indices) d[i] = sqrt(d[i])
        return d
    }

    /** What of the shape the same shape moved [by] px down and right does not cover: a bevel's lit side, or its dark one when negative. */
    private fun edge(a: FloatArray, w: Int, h: Int, by: Int) = FloatArray(a.size) { i ->
        val x = i % w - by
        val y = i / w - by
        a[i] - if (x in 0 until w && y in 0 until h) min(a[i], a[y * w + x]) else 0f
    }

    /** The logo's foot upside down at half size, fading out. */
    private fun mirror(src: Bitmap, ink: Rect, k: Float, strength: Float): Bitmap? {
        val w = (ink.width() * k / 2).roundToInt().coerceAtLeast(1)
        val h = (ink.height() * MIRROR * k / 2).roundToInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.scale(1f, -1f, 0f, h / 2f)
        c.drawBitmap(src, Rect(ink.left, (ink.bottom - ink.height() * MIRROR).roundToInt(), ink.right, ink.bottom), RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        c.scale(1f, -1f, 0f, h / 2f)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
            shader = android.graphics.LinearGradient(0f, 0f, 0f, h.toFloat(), Accent.withAlpha(0, (0x90 * strength).toInt().coerceAtMost(0xFF)), 0, android.graphics.Shader.TileMode.CLAMP)
        })
        return GpuBitmaps.of(out)
    }

    /** How dark and how light the logo's solid parts are, leaving out the 2% at each end. */
    internal fun range(px: IntArray): Pair<Float, Float> {
        val seen = IntArray(256)
        var n = 0
        for (p in px) if ((p ushr 24) > 200) { seen[(((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000]++; n++ }
        if (n == 0) return 0f to 1f
        fun at(share: Float): Float { var left = (n * share).toInt(); for (i in 0..255) { left -= seen[i]; if (left < 0) return i / 255f }; return 1f }
        return at(0.02f) to at(0.98f)
    }

    // ------------------------------------------------------------ drawing

    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val place = RectF()
    private val frame = RectF()
    private val foot = RectF()
    private val matrix = FloatArray(20)

    /**
     * Draws [bitmap]'s logo with the effect: at [at] where it would sit without one, moved or made
     * smaller only as far as its light, shadow or reflection needs to stay inside [room], where a
     * card or a row would cut it off. [focus] runs from 0 at rest to 1 in focus.
     */
    fun draw(canvas: Canvas, view: View, bitmap: Bitmap, at: RectF, room: RectF, tint: Int, focus: Float) {
        if (at.isEmpty || room.isEmpty) return
        val ink = ArtBounds.of(bitmap).rect
        if (ink.isEmpty) return
        fit(at, room, place)
        val l = layers(bitmap, view)
        val u = unit(ink.width(), ink.height()) * place.width() / ink.width()
        frame.set(place)
        frame.inset(-REACH * u, -REACH * u)
        val light = light(bitmap, tint)
        val rest = rest(bitmap, tint)
        markPaint.colorFilter = null
        markPaint.alpha = 255
        when (effect) {
            IconEffect.SOFT -> Unit
            IconEffect.OUTLINE -> {
                val c = if (colour == EffectColour.AUTO) CardArtFactory.mix(rest, WHITE, focus) else rest
                stamp(canvas, l?.line, frame, c, 0.7f + 0.3f * focus)
            }
            IconEffect.NEON -> {
                val c = CardArtFactory.mix(rest, light, focus)
                stamp(canvas, l?.halo, frame, c, 0.35f + 0.65f * focus)
                stamp(canvas, l?.line, frame, c, 0.85f + 0.15f * focus)
            }
            IconEffect.LIFTED -> {
                val drop = (4f + 5f * focus) * u
                frame.offset(drop / 2, drop)
                stamp(canvas, l?.halo, frame, rest, 0.7f + 0.3f * focus)
            }
            IconEffect.ONE_COLOUR -> {
                val lit = if (colour == EffectColour.WHITE) Accent.primary else WHITE
                stamp(canvas, l?.halo, frame, if (colour == EffectColour.WHITE) Accent.primary else light, focus)
                markPaint.colorFilter = mono(CardArtFactory.mix(rest, lit, focus), l, 0f, 0.25f)
            }
            IconEffect.WAKE -> {
                stamp(canvas, l?.halo, frame, light, focus)
                if (focus < 1f) markPaint.colorFilter = mono(0xFFD7DEE8.toInt(), l, focus, 0.45f)
                markPaint.alpha = (255 * (0.6f + 0.4f * focus)).roundToInt()
            }
            IconEffect.GLASS -> {
                stamp(canvas, l?.halo, frame, light, 0.9f * focus)
                stamp(canvas, l?.shade, frame, 0xFF000000.toInt(), 0.55f)
                markPaint.colorFilter = mono(rest, l, 0f, 0.45f)
                markPaint.alpha = (255 * (0.42f + 0.33f * focus)).roundToInt()
            }
            IconEffect.REFLECTION -> {
                stamp(canvas, l?.halo, frame, light, 0.9f * focus)
                l?.mirror?.let {
                    foot.set(place.left, place.bottom + u, place.right, place.bottom + u + place.height() * MIRROR)
                    markPaint.alpha = (255 * (0.7f + 0.3f * focus)).roundToInt()
                    canvas.drawBitmap(it, null, foot, markPaint)
                    markPaint.alpha = 255
                }
            }
        }
        canvas.drawBitmap(bitmap, ink, place, markPaint)
        if (effect == IconEffect.GLASS) stamp(canvas, l?.lit, frame, WHITE, 0.95f)
    }

    private fun stamp(canvas: Canvas, mask: Bitmap?, at: RectF, color: Int, alpha: Float) {
        if (mask == null || alpha <= 0f) return
        maskPaint.color = Accent.withAlpha(color, (255 * alpha).roundToInt().coerceIn(0, 255))
        canvas.drawBitmap(mask, null, at, maskPaint)
    }

    /** Where the logo goes: [at], moved and made smaller only as needed for the effect to stay inside [room]. */
    internal fun fit(at: RectF, room: RectF, out: RectF) {
        val u = sqrt(at.width() * at.height()) / 100f
        val side = when (effect) {
            IconEffect.SOFT -> 0f
            IconEffect.OUTLINE -> LINE_GAP + 1f
            else -> 12f
        } * u
        val below = when (effect) {
            IconEffect.REFLECTION -> max(side, at.height() * MIRROR)
            IconEffect.LIFTED -> side + 6 * u
            else -> side
        }
        val by = min(1f, min(room.width() / (at.width() + 2 * side), room.height() / (at.height() + side + below)))
        val w = at.width() * by
        val h = at.height() * by
        val x = (at.centerX() - w / 2).coerceIn(room.left + side * by, max(room.left + side * by, room.right - side * by - w))
        val y = (at.centerY() - h / 2).coerceIn(room.top + side * by, max(room.top + side * by, room.bottom - below * by - h))
        out.set(x, y, x + w, y + h)
    }

    /**
     * The logo in shades of [color], its own light and dark kept so a play button does not vanish
     * into its badge; [own] mixes the logo's real colours back in, 1 being all of them, and
     * [shades] is how much darker its darkest part is than its lightest.
     */
    private fun mono(color: Int, l: Layers?, own: Float, shades: Float): ColorMatrixColorFilter {
        val span = (l?.bright ?: 1f) - (l?.dark ?: 0f)
        // One flat colour has no shades to keep: all of it is the light one.
        val gain = if (span < 0.08f) 0f else shades / span
        val base = if (span < 0.08f) 1f else 1f - shades - gain * (l?.dark ?: 0f)
        for (c in 0..2) {
            val part = ((color shr (16 - 8 * c)) and 0xFF) / 255f
            for (i in 0..2) matrix[c * 5 + i] = LUMA[i] * gain * part * (1 - own) + if (i == c) own else 0f
            matrix[c * 5 + 3] = 0f
            matrix[c * 5 + 4] = base * part * 255f * (1 - own)
        }
        matrix.fill(0f, 15, 20)
        matrix[18] = 1f
        return ColorMatrixColorFilter(matrix)
    }

    private val LUMA = floatArrayOf(0.299f, 0.587f, 0.114f)
}

/** The logo on a row's card, drawn by [IconFx]; [spot] says where it sits and how far its light may reach. */
@SuppressLint("ViewConstructor")
internal class IconFxView(context: Context, bitmap: Bitmap, private val tint: Int, private val spot: (at: RectF, room: RectF) -> Unit) : View(context) {
    var focus = 0f
        set(value) { if (field != value) { field = value; invalidate() } }
    /** Set again only to the same picture in graphics memory. */
    var bitmap = bitmap
        set(value) { if (field !== value) { IconFx.carry(field, value); field = value; invalidate() } }
    private val at = RectF()
    private val room = RectF()

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun hasOverlappingRendering() = false

    override fun onDraw(canvas: Canvas) {
        room.set(0f, 0f, width.toFloat(), height.toFloat())
        at.set(room)
        spot(at, room)
        // The whole picture fitted into its place, then the part of it that is drawn.
        val scale = min(at.width() / bitmap.width, at.height() / bitmap.height)
        val x = at.centerX() - bitmap.width * scale / 2
        val y = at.centerY() - bitmap.height * scale / 2
        val ink = ArtBounds.of(bitmap).rect
        at.set(x + ink.left * scale, y + ink.top * scale, x + ink.right * scale, y + ink.bottom * scale)
        IconFx.draw(canvas, this, bitmap, at, room, tint, focus)
    }
}
