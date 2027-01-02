package tv.corebuilds.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/** How hard it falls in [SaverRain], from the weather's own code (WMO, as Open-Meteo gives it). */
internal enum class RainFall(val sheets: Int, val pace: Float, val ripples: Int) {
    DRY(2, 1f, 5), SNOW(3, 0.45f, 5), LIGHT(3, 1.15f, 9), RAIN(4, 1.45f, 14), STORM(5, 1.9f, 20);

    companion object {
        fun of(code: Int?): RainFall = when (code) {
            in 51..57, 61, 80 -> LIGHT
            in 62..67, 81 -> RAIN
            82, in 95..99 -> STORM
            in 71..77, 85, 86 -> SNOW
            else -> DRY
        }
    }
}

/**
 * Signal rain: thin lines of light that fall down straight tracks, some with a step to the side as
 * on a circuit board, each with Core's diamond at its head, over a dark floor where they land in
 * hexagons. A few fall on a dry day, and more, and faster, when it rains where the TV is.
 *
 * The drops are drawn once, on sheets that join up with themselves top to bottom; a frame only
 * moves the sheets.
 */
internal class SaverRain(private val width: Int, private val height: Int, from: Int, to: Int, private val facts: SaverFacts) : SaverScene {
    /** [fall] is screens a minute on a dry day. */
    private class Sheet(val drops: Bitmap, val colour: Int, val fall: Float, val light: Float)

    private val scale = max(1f, width / 1920f)
    private val sheets: List<Sheet>
    private val ring: Bitmap
    private val near = from
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val glow = Paint(Paint.DITHER_FLAG)
    private val floor = RadialGradient(0f, 0f, 1f, intArrayOf(from, from and 0xFFFFFF or (0x66 shl 24), from and 0xFFFFFF), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
    private val at = Matrix()
    private val dst = RectF()

    private var minute = Long.MIN_VALUE
    private var fall = RainFall.DRY
    /** How far down the sheets are, in screens at a pace of one: kept as a sum, so a change in the weather never makes them jump. */
    private var fallen = 0f
    private var last = Float.NaN

    init {
        val random = Random(17)
        val pale = Palette.mix(from, 0xFFFFFFFF.toInt(), 0.35f)
        val all = listOf(
            Sheet(sheet(random, 22, 1f), from, 5.5f, 0.85f),
            Sheet(sheet(random, 5, 1.1f), EMBER, 4.4f, 0.9f),
            Sheet(sheet(random, 34, 0.7f), to, 3.6f, 0.5f),
            Sheet(sheet(random, 26, 1.2f), pale, 6.8f, 0.7f),
            Sheet(sheet(random, 30, 1.5f), from, 8.5f, 0.75f),
        )
        sheets = if (Performance.light) all.take(3) else all

        ring = Bitmap.createBitmap(320, 80, Bitmap.Config.ALPHA_8)
        val c = Canvas(ring)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 6f }
        val path = Path()
        for (i in 0 until 6) {
            val a = PI / 3 * i
            val x = (160 + 154 * sin(a)).toFloat()
            val y = (40 - 36 * cos(a)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        c.drawPath(path, p)
        // Most are drawn far smaller than this: without it their thin sides break up.
        ring.setHasMipMap(true)
    }

    private fun sheet(random: Random, count: Int, size: Float): Bitmap {
        val w = (width / scale).toInt().coerceAtLeast(1)
        val h = (height / scale).toInt().coerceAtLeast(1)
        val k = w / 1920f
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        val c = Canvas(b)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = max(1f, 2.2f * size * k); strokeJoin = Paint.Join.ROUND }
        val head = Paint(Paint.ANTI_ALIAS_FLAG)
        val path = Path()
        // A track each, so no two drops of a sheet run down the same one.
        val tracks = (1 until TRACKS).shuffled(random).take(count)
        for (track in tracks) {
            val x = track * w / TRACKS.toFloat()
            val long = (110f + random.nextFloat() * 280f) * size * k
            val foot = random.nextFloat() * h
            val bright = 130 + random.nextInt(126)
            val step = if (random.nextFloat() < 0.35f) w / TRACKS.toFloat() * (if (random.nextBoolean()) 1 else -1) else 0f
            for (y in floatArrayOf(foot, foot + h)) {
                if (y - long > h) continue
                line.shader = LinearGradient(0f, y - long, 0f, y, 0, bright * 3 / 4 shl 24, Shader.TileMode.CLAMP)
                path.rewind()
                path.moveTo(x - step, y - long)
                if (step != 0f) { path.lineTo(x - step, y - long * 0.5f); path.lineTo(x, y - long * 0.5f + kotlin.math.abs(step)) }
                path.lineTo(x, y)
                c.drawPath(path, line)
                val r = 5.5f * size * k
                head.shader = RadialGradient(x, y, r * 4, bright / 3 shl 24, 0, Shader.TileMode.CLAMP)
                c.drawCircle(x, y, r * 4, head)
                head.shader = null
                head.alpha = bright
                path.rewind()
                path.moveTo(x, y - r); path.lineTo(x + r, y); path.lineTo(x, y + r); path.lineTo(x - r, y); path.close()
                c.drawPath(path, head)
            }
        }
        return b
    }

    override fun draw(canvas: Canvas, seconds: Float, level: Float) {
        val now = facts.clock() / 60_000L
        if (now != minute) { minute = now; fall = RainFall.of(facts.sky()) }
        if (!last.isNaN() && seconds > last) fallen += (seconds - last) / 60f * fall.pace
        last = seconds

        // The floor: a low light, and the hexagons the drops land in.
        at.setScale(width * 0.7f, height * 0.38f)
        at.postTranslate(width * (0.6f + 0.2f * SaverScene.wave(seconds, 139f)), height.toFloat())
        floor.setLocalMatrix(at)
        glow.shader = floor
        glow.alpha = part(level * (0.19f + 0.08f * SaverScene.wave(seconds, 61f)))
        canvas.drawRect(0f, height * 0.6f, width.toFloat(), height.toFloat(), glow)
        for (i in 0 until if (Performance.light) fall.ripples / 2 else fall.ripples) ripple(canvas, i, seconds, level)

        for (s in sheets.take(fall.sheets)) {
            val down = (fallen * s.fall + s.light) % 1f * height
            paint.color = s.colour
            paint.alpha = part(s.light * level)
            dst.set(0f, down - height, width.toFloat(), down)
            canvas.drawBitmap(s.drops, null, dst, paint)
            dst.offset(0f, height.toFloat())
            canvas.drawBitmap(s.drops, null, dst, paint)
        }
    }

    /** One hexagon on the floor, growing and fading; each time round it is somewhere else. */
    private fun ripple(canvas: Canvas, i: Int, seconds: Float, level: Float) {
        val time = seconds * fall.pace.coerceAtLeast(0.7f) / (3.6f + i % 5 * 0.5f) + i * 0.37f
        val age = time % 1f
        val random = Random(i * 7919 + time.toInt() * 104_729)
        val x = random.nextFloat() * width
        val deep = random.nextFloat()
        // Further back is higher up, smaller and fainter.
        val y = height * (0.80f + 0.18f * deep)
        val half = width * (0.018f + 0.05f * deep) * (0.25f + 0.75f * age)
        paint.color = near
        paint.alpha = part(level * (0.35f + 0.5f * deep) * (1f - age) * (age * 8f).coerceAtMost(1f))
        for (share in floatArrayOf(1f, 0.58f)) {
            dst.set(x - half * share, y - half * share / 4f, x + half * share, y + half * share / 4f)
            canvas.drawBitmap(ring, null, dst, paint)
        }
    }

    private fun part(of: Float) = (255 * of).toInt().coerceIn(0, 255)

    private companion object {
        const val TRACKS = 72
        const val EMBER = 0xFFE0563A.toInt()
    }
}
