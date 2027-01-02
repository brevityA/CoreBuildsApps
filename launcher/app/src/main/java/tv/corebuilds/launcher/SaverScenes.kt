package tv.corebuilds.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** What an animation may know about the world outside it. Cheap to ask: nothing here goes to the network. */
internal class SaverFacts(
    val clock: () -> Long = System::currentTimeMillis,
    val place: () -> WeatherSpot? = { null },
    /** The weather's code now. */
    val sky: () -> Int? = { null },
)

/**
 * One of the screensaver's own animations. Each draws its shapes once, when it is made, and a
 * frame only moves them: that keeps the work a few pictures a frame, on any TV. All of them
 * leave most of the screen black, and none leaves one place lit.
 */
internal interface SaverScene {
    /** At [seconds] in, [level] bright. */
    fun draw(canvas: Canvas, seconds: Float, level: Float)

    companion object {
        /** The choices that are drawn, and not a picture. */
        val DRAWN = setOf(SaverShow.DAY, SaverShow.RAIN, SaverShow.FLOW, SaverShow.HONEYCOMB, SaverShow.DOTS, SaverShow.GLOW)

        private val SLOW = setOf(SaverShow.DAY, SaverShow.GLOW, SaverShow.HONEYCOMB)

        /** [show]'s animation in [accent]; anything that is not one gets the flowing lines. */
        fun of(show: SaverShow, width: Int, height: Int, accent: Int, facts: SaverFacts = SaverFacts()): SaverScene {
            val next = ShowTone.neighbour(accent)
            return when (show) {
                SaverShow.DAY -> SaverDay(width, height, accent, next, facts)
                SaverShow.RAIN -> SaverRain(width, height, accent, next, facts)
                SaverShow.HONEYCOMB -> SaverHoneycomb(width, height, accent, next)
                SaverShow.DOTS -> SaverDots(width, height, accent, next)
                SaverShow.GLOW -> SaverGlow(width, height, accent, next)
                else -> SaverFlow(width, height, accent, next)
            }
        }

        /** Between frames: these drift slowly, so 30 a second is smooth, and 15 will do on a light TV or once it has dimmed. The glow and the honeycomb only change in brightness, and the day arc hardly moves, so 15 is enough for them. */
        fun frameMs(show: SaverShow, light: Boolean, dim: Boolean) = if (light || dim || show in SLOW) 66L else 33L

        internal fun wave(seconds: Float, every: Float, from: Float = 0f): Float = sin(2 * PI * (seconds / every + from)).toFloat()
    }
}

/**
 * Honeycomb: Core's hexagons in the dark, lit by two slow bands of light that cross them. The
 * hexagons are one picture of how much; the bands are its colour, and only they move, but for a
 * creep of the whole comb so that no line is always on the same pixels.
 */
internal class SaverHoneycomb(private val width: Int, private val height: Int, from: Int, to: Int) : SaverScene {
    private val cell = width / 26f
    private val comb: Bitmap
    private val scale = max(1f, width / 1920f)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val at = Matrix()
    private val dst = RectF()
    private val one = band(from, 0.62f)
    private val two = band(to, 0.5f)

    init {
        val w = ((width + cell * 2) / scale).toInt()
        val h = ((height + cell * 2) / scale).toInt()
        comb = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        val c = Canvas(comb)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = max(1f, w / 1100f) }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = cell / scale
        val path = Path()
        val random = Random(7)
        val across = r * sqrt(3f)
        var row = 0
        while (row * r * 1.5f <= h + r) {
            var x = if (row % 2 == 0) 0f else across / 2f
            val y = row * r * 1.5f
            while (x <= w + across) {
                path.rewind()
                for (k in 0 until 6) {
                    val a = PI / 180 * (60 * k - 90)
                    val px = x + (r * 0.93f * cos(a)).toFloat()
                    val py = y + (r * 0.93f * sin(a)).toFloat()
                    if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                // Some cells catch the light more than others.
                fill.alpha = (random.nextFloat().let { it * it * it } * 150).toInt()
                line.alpha = 120 + random.nextInt(90)
                c.drawPath(path, fill)
                c.drawPath(path, line)
                x += across
            }
            row++
        }
    }

    private fun band(colour: Int, wide: Float) = LinearGradient(0f, 0f, width * 1.5f, 0f,
        intArrayOf(0, 0, colour, 0, 0), floatArrayOf(0f, 0.5f - wide / 2, 0.5f, 0.5f + wide / 2, 1f), Shader.TileMode.REPEAT)

    override fun draw(canvas: Canvas, seconds: Float, level: Float) {
        val x = -cell + cell * 0.8f * SaverScene.wave(seconds, 97f)
        val y = -cell + cell * 0.8f * SaverScene.wave(seconds, 131f, 0.25f)
        dst.set(x, y, x + comb.width * scale, y + comb.height * scale)
        light(canvas, one, seconds / 34f, 28f, level * 0.8f)
        light(canvas, two, -seconds / 47f, -52f, level * 0.6f)
    }

    private fun light(canvas: Canvas, shader: Shader, turns: Float, angle: Float, level: Float) {
        // In the picture's own place on screen: a whole turn is one band's width, so it never jumps.
        at.setTranslate((turns % 1f) * width * 1.5f, 0f)
        at.postRotate(angle)
        shader.setLocalMatrix(at)
        paint.shader = shader
        paint.alpha = (255 * level).toInt().coerceIn(0, 255)
        canvas.drawBitmap(comb, null, dst, paint)
    }
}

/** Drifting dots: soft points of light sinking at three depths, the near ones larger and quicker. */
internal class SaverDots(private val width: Int, private val height: Int, from: Int, to: Int) : SaverScene {
    /** [fall] is screens a minute. */
    private class Depth(val sheet: Bitmap, val colour: Int, val fall: Float, val sway: Float, val every: Float, val light: Float)

    private val depths: List<Depth>
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dst = RectF()

    init {
        val random = Random(11)
        val all = listOf(
            Depth(sheet(random, 70, 0.0016f), Palette.mix(to, 0xFFFFFFFF.toInt(), 0.25f), 0.35f, 0.012f, 53f, 0.45f),
            Depth(sheet(random, 34, 0.0032f), from, 0.6f, 0.02f, 41f, 0.7f),
            Depth(sheet(random, 13, 0.0075f), from, 1f, 0.03f, 67f, 0.5f),
        )
        depths = if (Performance.light) all.drop(1) else all
    }

    /** Dots spread over a sheet a little wider than the screen, which joins up with itself top to bottom. */
    private fun sheet(random: Random, count: Int, size: Float): Bitmap {
        val w = (width * WIDE).toInt().coerceAtMost(1440)
        val h = w * height / (width * WIDE).toInt().coerceAtLeast(1)
        val b = Bitmap.createBitmap(w, h.coerceAtLeast(1), Bitmap.Config.ALPHA_8)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(count) {
            val r = w * size * (0.7f + 0.6f * random.nextFloat()) * 2.2f
            val x = random.nextFloat() * w
            val y = random.nextFloat() * h
            val a = 110 + random.nextInt(146)
            for (at in floatArrayOf(y, y - h, y + h)) {
                if (at < -r || at > h + r) continue
                // A bright heart and a soft edge.
                p.shader = RadialGradient(x, at, r, intArrayOf(a shl 24, a * 3 / 4 shl 24, a / 5 shl 24, 0), floatArrayOf(0f, 0.25f, 0.5f, 1f), Shader.TileMode.CLAMP)
                c.drawCircle(x, at, r, p)
            }
        }
        return b
    }

    override fun draw(canvas: Canvas, seconds: Float, level: Float) {
        for (d in depths) {
            val down = (seconds * d.fall / 60f) % 1f * height
            val x = -width * (WIDE - 1f) / 2f + width * d.sway * SaverScene.wave(seconds, d.every)
            paint.colorFilter = null
            paint.color = d.colour
            paint.alpha = (255 * d.light * level * (0.85f + 0.15f * SaverScene.wave(seconds, d.every / 5f))).toInt().coerceIn(0, 255)
            dst.set(x, down - height, x + width * WIDE, down)
            canvas.drawBitmap(d.sheet, null, dst, paint)
            dst.offset(0f, height.toFloat())
            canvas.drawBitmap(d.sheet, null, dst, paint)
        }
    }

    private companion object {
        const val WIDE = 1.08f
    }
}

/** Soft glow: three wide, blurred lights sliding past each other, like northern lights. */
internal class SaverGlow(private val width: Int, private val height: Int, from: Int, to: Int) : SaverScene {
    private class Light(val shader: Shader, val x: Float, val y: Float, val xEvery: Float, val yEvery: Float, val from: Float, val wide: Float, val high: Float, val light: Float)

    /** A light one unit across, stretched to its size as it is drawn. */
    private fun shader(colour: Int): Shader {
        fun a(share: Float) = (255 * share).toInt() shl 24 or (colour and 0xFFFFFF)
        return RadialGradient(0f, 0f, 1f, intArrayOf(a(1f), a(0.72f), a(0.32f), a(0.08f), a(0f)), floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f), Shader.TileMode.CLAMP)
    }

    private val lights = listOf(
        Light(shader(from), 0.34f, 0.42f, 83f, 59f, 0f, 0.52f, 0.34f, 0.5f),
        Light(shader(to), 0.66f, 0.56f, 71f, 97f, 0.4f, 0.46f, 0.40f, 0.45f),
        Light(shader(ShowTone.neighbour(ShowTone.neighbour(to))), 0.5f, 0.5f, 109f, 67f, 0.7f, 0.38f, 0.26f, 0.38f),
    )
    private val paint = Paint(Paint.DITHER_FLAG)
    private val at = Matrix()
    private val src = Rect()

    override fun draw(canvas: Canvas, seconds: Float, level: Float) {
        src.set(0, 0, width, height)
        for (l in lights) {
            val cx = width * (l.x + 0.26f * SaverScene.wave(seconds, l.xEvery, l.from))
            val cy = height * (l.y + 0.2f * SaverScene.wave(seconds, l.yEvery, l.from))
            val swell = 1f + 0.16f * SaverScene.wave(seconds, l.xEvery * 0.6f, l.from)
            at.setScale(width * l.wide * swell, height * l.high / swell)
            at.postRotate(-14f + 10f * SaverScene.wave(seconds, l.yEvery * 1.3f, l.from))
            at.postTranslate(cx, cy)
            l.shader.setLocalMatrix(at)
            paint.shader = l.shader
            paint.alpha = (255 * l.light * level).toInt().coerceIn(0, 255)
            canvas.drawRect(src, paint)
        }
    }
}
