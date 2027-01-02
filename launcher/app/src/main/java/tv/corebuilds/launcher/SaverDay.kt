package tv.corebuilds.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** When the sun is up, in hours of the TV's own day. */
internal data class SunTimes(val rise: Float, val set: Float) {
    /** Hours of daylight left or gone by at [hour], whichever is less; below zero at night, by how far off the sun is. */
    fun daylight(hour: Float): Float {
        if (hour in rise..set) return min(hour - rise, set - hour)
        return -min((rise - hour).mod(24f), (hour - set).mod(24f))
    }

    companion object {
        /** For a TV that knows no place. */
        val USUAL = SunTimes(6.5f, 18.5f)

        /**
         * Worked out from the place, with no network: within a few minutes, which is all a sky needs.
         * [USUAL] where the sun does not rise or set that day, or when the place is not in the TV's
         * time zone, so its day would not fit the TV's clock.
         */
        fun at(lat: Float, lon: Float, day: Int, offsetHours: Float): SunTimes {
            val b = 2 * PI * (day - 81) / 364
            val late = 9.87 * sin(2 * b) - 7.53 * cos(b) - 1.5 * sin(b)
            val noon = 12 + offsetHours - lon / 15 - late / 60
            val tilt = Math.toRadians(23.44) * sin(2 * PI * (284 + day) / 365)
            val north = Math.toRadians(lat.toDouble())
            val cosHalf = (sin(Math.toRadians(-0.833)) - sin(north) * sin(tilt)) / (cos(north) * cos(tilt))
            if (cosHalf.isNaN() || abs(cosHalf) >= 1) return USUAL
            val half = Math.toDegrees(acos(cosHalf)) / 15
            if (noon - half < 0 || noon + half > 24) return USUAL
            return SunTimes((noon - half).toFloat(), (noon + half).toFloat())
        }
    }
}

/**
 * Core day: the day on Core's own mark. The hexagon is a dial of 24 hours, midnight at the bottom
 * point and noon at the top, and Core's diamond is on its edge where the day is now. The hours gone
 * by are lit in the colours their sky had. Lines run out from the corners, as in Signal rain, and
 * rings leave the hexagon the way an app opens through one.
 *
 * The mark wanders by more than its own glow, so no place stays lit. The edge, the honeycomb in it
 * and the stars are drawn once, as how much and not which colour; a frame moves them.
 */
internal class SaverDay(
    private val width: Int, private val height: Int, private val from: Int, private val to: Int,
    private val facts: SaverFacts,
) : SaverScene {
    /** Sizes are as on a screen 1920 wide. */
    private val u = width / 1920f
    private val scale = max(1f, u)
    private val radius = RADIUS * u
    private val edge: Bitmap
    private val comb: Bitmap
    private val stars: Bitmap

    private val soft = Paint(Paint.FILTER_BITMAP_FLAG)
    private val glow = Paint(Paint.DITHER_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val gem = Paint(Paint.ANTI_ALIAS_FLAG)
    private val at = Matrix()
    private val path = Path()
    private val traces = LINES.map { bends -> trace(bends) }

    private var minute = Long.MIN_VALUE
    private var offset = 0L
    private var daylight = 0f
    private var tone = 0
    private lateinit var sky: Shader
    private lateinit var hours: Shader
    private val inner = light(Palette.mix(from, to, 0.4f))

    init {
        val w = (width / scale).toInt().coerceAtLeast(1)
        val k = w / 1920f
        val side = ((RADIUS + ROOM) * 2 * k).toInt().coerceAtLeast(1)
        fun sheet() = Bitmap.createBitmap(side, side, Bitmap.Config.ALPHA_8)
        val c0 = (RADIUS + ROOM) * k
        val r = RADIUS * k

        edge = sheet()
        Canvas(edge).let { c ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
            // A soft light around the line, built from wide faint strokes.
            for ((wide, much) in listOf(60f to 7, 42f to 11, 26f to 18, 14f to 34)) { p.strokeWidth = wide * k; p.alpha = much; c.drawPath(hexagon(c0, c0, r), p) }
            p.strokeWidth = max(1f, 5f * k); p.alpha = 255
            c.drawPath(hexagon(c0, c0, r), p)
            // An hour a mark, inside the line, and a longer one at each corner.
            p.strokeWidth = max(1f, 2f * k); p.alpha = 150
            for (h in 0 until 24) {
                val (x, y) = spot(h.toFloat())
                val long = if (h % 4 == 0) 0.9f else 0.945f
                c.drawLine(c0 + x * r * 0.965f, c0 + y * r * 0.965f, c0 + x * r * long, c0 + y * r * long, p)
            }
        }

        comb = sheet()
        Canvas(comb).let { c ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = max(1f, 1.6f * k) }
            // Small hexagons that fill the large one evenly, each a little different.
            val cell = r / 9f
            val random = Random(5)
            for (row in -9..9) for (col in -9..9) {
                val x = cell * sqrt(3f) * (col + (row and 1) / 2f)
                val y = cell * 1.5f * row
                if (reach(x, y) < r * 0.86f) { p.alpha = 90 + random.nextInt(166); c.drawPath(hexagon(c0 + x, c0 + y, cell * 0.9f), p) }
            }
        }

        stars = Bitmap.createBitmap(w, (height / scale).toInt().coerceAtLeast(1), Bitmap.Config.ALPHA_8)
        Canvas(stars).let { c ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val random = Random(7)
            repeat(if (Performance.light) 70 else 130) {
                p.alpha = 40 + random.nextInt(150)
                c.drawPath(diamond(5f * k + random.nextFloat() * (w - 10f * k), random.nextFloat() * stars.height, max(0.8f, (1.2f + 1.6f * random.nextFloat()) * k)), p)
            }
        }
    }

    /** How large a hexagon round the middle would have to be to pass through here. */
    private fun reach(x: Float, y: Float): Float = max(abs(x) * 2f / sqrt(3f), abs(y) + abs(x) / sqrt(3f))

    private fun hexagon(x: Float, y: Float, r: Float): Path {
        path.rewind()
        for (i in 0 until 6) {
            val a = PI / 3 * i
            val px = x + (r * sin(a)).toFloat()
            val py = y - (r * cos(a)).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        return path
    }

    /** The points of a line that leaves a corner: along it, then bending by sixties as a circuit does. */
    private fun trace(bends: FloatArray): FloatArray {
        val corner = bends[0].toInt()
        var a = PI / 3 * corner
        var x = (sin(a) * radius * 1.035).toFloat()
        var y = (-cos(a) * radius * 1.035).toFloat()
        val out = arrayListOf(x, y)
        for (i in 1 until bends.size step 2) {
            a += PI / 3 * bends[i]
            x += (sin(a) * bends[i + 1] * u).toFloat()
            y -= (cos(a) * bends[i + 1] * u).toFloat()
            out += x; out += y
        }
        return out.toFloatArray()
    }

    /** A light one unit across, stretched to its size as it is drawn. */
    private fun light(colour: Int): Shader {
        fun a(share: Float) = (255 * share).toInt() shl 24 or (colour and 0xFFFFFF)
        return RadialGradient(0f, 0f, 1f, intArrayOf(a(1f), a(0.62f), a(0.25f), a(0.06f), a(0f)), floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f), Shader.TileMode.CLAMP)
    }

    /** The day and its colours, once a minute. */
    private fun look(now: Long) {
        if (now / 60_000L == minute) return
        minute = now / 60_000L
        offset = TimeZone.getDefault().getOffset(now).toLong()
        val day = (Math.floorMod(now + offset, YEAR_MS) / DAY_MS).toInt() + 1
        val sun = facts.place()?.let { SunTimes.at(it.lat, it.lon, day, offset / HOUR_MS) } ?: SunTimes.USUAL
        val hour = hour(now)
        daylight = sun.daylight(hour)
        tone = tone(daylight)
        sky = light(tone)
        // Round from midnight: each hour gone by in its own sky's colour, the rest of the day faint in Core's.
        val colours = ArrayList<Int>()
        val stops = ArrayList<Float>()
        fun stop(h: Float, colour: Int) { stops += turn(h); colours += colour }
        fun ahead(h: Float) = Palette.mix(from, to, h / 24f) and 0xFFFFFF or (AHEAD shl 24)
        for (i in 0..48) { val h = i / 2f; if (h < hour) stop(h, tone(sun.daylight(h))) }
        stop(hour, tone)
        stop(hour, ahead(hour))
        for (i in 0..48) { val h = i / 2f; if (h > hour) stop(h, ahead(h)) }
        if (stops.last() < 1f) stop(24f, ahead(24f))
        hours = SweepGradient(0f, 0f, colours.toIntArray(), stops.toFloatArray())
    }

    private fun hour(now: Long) = Math.floorMod(now + offset, DAY_MS) / HOUR_MS

    override fun draw(canvas: Canvas, seconds: Float, level: Float) {
        val now = facts.clock()
        look(now)
        // It wanders on two rounds that do not meet again for hours.
        val cx = width * (0.5f + 0.055f * SaverScene.wave(seconds, 210f))
        val cy = height * (0.5f + 0.05f * SaverScene.wave(seconds, 137f, 0.3f))
        val (sx, sy) = spot(hour(now))
        val x = cx + sx * radius
        val y = cy + sy * radius
        val night = (-daylight / 1.5f).coerceIn(0f, 1f)
        val breath = 0.5f + 0.5f * SaverScene.wave(seconds, 113f, 0.2f)

        if (night > 0f) {
            soft.shader = null
            soft.color = 0xFFD6E6FF.toInt()
            soft.alpha = part(level * night * (0.62f + 0.1f * SaverScene.wave(seconds, 23f)))
            // The sheet slides once across in forty minutes, and joins up with itself.
            val slide = seconds / 2400f % 1f * width
            place(canvas, stars, slide - width, 0f)
            place(canvas, stars, slide, 0f)
        }
        light(canvas, sky, x, y, 760f * u, 520f * u, level * (0.05f + 0.33f * breath))
        light(canvas, inner, cx, cy, 620f * u, 560f * u, level * (0.03f + 0.10f * breath))

        // Rings leave the mark one after another and thin out.
        for (i in 0 until RINGS) {
            val t = (seconds / RING_S + i / RINGS.toFloat()) % 1f
            line.strokeWidth = max(1f, 2f * u)
            line.color = tone
            line.alpha = part(level * 0.20f * (1f - t) * (1f - t) * min(1f, t * 8f))
            canvas.drawPath(hexagon(cx, cy, radius * (1.03f + 1.25f * t)), line)
        }

        traces.forEachIndexed { i, p ->
            path.rewind()
            path.moveTo(cx + p[0], cy + p[1])
            for (n in 2 until p.size step 2) path.lineTo(cx + p[n], cy + p[n + 1])
            line.strokeWidth = max(1f, 2f * u)
            line.color = Palette.mix(from, to, i / (traces.size - 1f))
            line.alpha = part(level * 0.20f)
            canvas.drawPath(path, line)
            // A light runs out along each, in turn.
            val t = (seconds / 11f + i * 0.37f) % 1f
            along(p, t) { px, py ->
                val fade = min(1f, min(t, 1f - t) * 7f)
                light(canvas, sky, cx + px, cy + py, 34f * u, 34f * u, level * 0.5f * fade)
                gem.color = Palette.mix(tone, 0xFFFFFFFF.toInt(), 0.35f)
                gem.alpha = part(level * 0.8f * fade)
                canvas.drawPath(diamond(cx + px, cy + py, 5f * u), gem)
            }
        }

        val corner = radius + ROOM * u
        // The honeycomb shows near the diamond, and a little of it everywhere.
        at.setScale(560f * u, 560f * u); at.postTranslate(x - cx + corner, y - cy + corner); at.postScale(1f / scale, 1f / scale)
        sky.setLocalMatrix(at)
        soft.color = 0xFF000000.toInt()
        soft.shader = sky
        soft.alpha = part(level * (0.34f + 0.10f * breath))
        place(canvas, comb, cx - corner, cy - corner)

        at.setRotate(90f); at.postTranslate(corner / scale, corner / scale)
        hours.setLocalMatrix(at)
        soft.shader = hours
        soft.alpha = part(level * 0.92f)
        place(canvas, edge, cx - corner, cy - corner)

        light(canvas, sky, x, y, 130f * u, 130f * u, level * (0.72f + 0.15f * breath))
        val size = 30f * u
        gem.color = tone
        gem.alpha = part(level)
        canvas.drawPath(diamond(x, y, size), gem)
        gem.color = if (night >= 1f) 0xFFDCE8FF.toInt() else 0xFFFFF1E4.toInt()
        gem.alpha = part(level * 0.95f)
        canvas.drawPath(diamond(x, y, size * 0.42f), gem)
    }

    /** Where [t] of the way along the points [p] is. */
    private inline fun along(p: FloatArray, t: Float, then: (Float, Float) -> Unit) {
        var whole = 0f
        for (n in 2 until p.size step 2) whole += hypot(p[n] - p[n - 2], p[n + 1] - p[n - 1])
        var left = whole * t
        for (n in 2 until p.size step 2) {
            val long = hypot(p[n] - p[n - 2], p[n + 1] - p[n - 1])
            if (left <= long || n == p.size - 2) {
                val part = (left / long).coerceIn(0f, 1f)
                then(p[n - 2] + (p[n] - p[n - 2]) * part, p[n - 1] + (p[n + 1] - p[n - 1]) * part)
                return
            }
            left -= long
        }
    }

    /**
     * A sheet in its place, with [soft]'s colours measured from the sheet's own corner and in its
     * own pixels. Stretched with a rectangle instead, a TV's graphics chip and Android's plain
     * drawing do not agree on where those colours start.
     */
    private fun place(canvas: Canvas, sheet: Bitmap, x: Float, y: Float) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(scale, scale)
        canvas.drawBitmap(sheet, 0f, 0f, soft)
        canvas.restore()
    }

    private fun diamond(x: Float, y: Float, r: Float): Path {
        path.rewind()
        path.moveTo(x, y - r); path.lineTo(x + r, y); path.lineTo(x, y + r); path.lineTo(x - r, y)
        path.close()
        return path
    }

    private fun light(canvas: Canvas, shader: Shader, x: Float, y: Float, wide: Float, high: Float, level: Float) {
        at.setScale(wide, high); at.postTranslate(x, y)
        shader.setLocalMatrix(at)
        glow.shader = shader
        glow.alpha = part(level)
        canvas.drawRect(max(0f, x - wide), max(0f, y - high), min(width.toFloat(), x + wide), min(height.toFloat(), y + high), glow)
    }

    private fun part(of: Float) = (255 * of).toInt().coerceIn(0, 255)

    companion object {
        /** From the middle of the hexagon to a corner, and the room kept round it for its glow. */
        private const val RADIUS = 400f
        private const val ROOM = 40f
        private const val RINGS = 3
        private const val RING_S = 27f
        /** How much of the line shows for the hours still to come. */
        private const val AHEAD = 0x38
        private const val HOUR_MS = 3_600_000f
        private const val DAY_MS = 86_400_000L
        private const val YEAR_MS = 31_556_952_000L

        /** The lines: the corner each leaves (0 at the top, clockwise), then a turn in sixths and how far, in turn. */
        private val LINES = listOf(
            floatArrayOf(1f, 0f, 70f, 1f, 210f, -1f, 130f, 1f, 420f),
            floatArrayOf(2f, 0f, 110f, -1f, 160f, 1f, 90f, -1f, 460f),
            floatArrayOf(4f, 0f, 90f, 1f, 240f, -1f, 80f, 1f, 420f),
            floatArrayOf(5f, 0f, 100f, -1f, 150f, 1f, 120f, -1f, 460f),
        )

        /** Where [hour] is on a hexagon one unit from middle to corner: midnight at the bottom, noon at the top, mornings on the left. */
        fun spot(hour: Float): Pair<Float, Float> {
            val h = hour.mod(24f) / 4f
            val side = h.toInt().coerceAtMost(5)
            val part = h - side
            val a = PI + PI / 3 * side
            val b = a + PI / 3
            return (sin(a) + (sin(b) - sin(a)) * part).toFloat() to (-cos(a) - (cos(b) - cos(a)) * part).toFloat()
        }

        /** How far round from the bottom [hour] is, 0 to 1: what a sweep of colours goes by. */
        fun turn(hour: Float): Float {
            if (hour <= 0f) return 0f
            if (hour >= 24f) return 1f
            val (x, y) = spot(hour)
            return (atan2(-x, y) / (2 * PI)).toFloat().mod(1f)
        }

        /** The sky by hours of daylight: indigo at night, violet, ember as the sun crosses, amber, then blue. */
        private val TONES = listOf(-2.5f to 0xFF3C59B8.toInt(), -1f to 0xFF8A4890.toInt(), 0f to 0xFFF0643C.toInt(), 1.1f to 0xFFFFAA5C.toInt(), 2.8f to 0xFF4FACFE.toInt())

        fun tone(daylight: Float): Int {
            if (daylight <= TONES.first().first) return TONES.first().second
            for ((low, high) in TONES.zipWithNext()) if (daylight <= high.first) return Palette.mix(low.second, high.second, (daylight - low.first) / (high.first - low.first))
            return TONES.last().second
        }
    }
}
