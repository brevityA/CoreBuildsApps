package tv.corebuilds.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.sin

/**
 * Flowing lines: ribbons of fine lines that drift across black.
 *
 * Each ribbon is drawn once, as a strip that joins up with itself end to end, and after that only
 * slides, sways and swells: two pictures a ribbon each frame, and no line is worked out again. The
 * colour stays where it is on screen while the lines pass through it.
 */
internal class SaverFlow(private val width: Int, private val height: Int, from: Int, to: Int) : SaverScene {
    /** One ribbon: [speed] is screens a minute, to the left when negative; [at] is how far down it runs. */
    private class Ribbon(val strip: Bitmap, val speed: Float, val at: Float, val sway: Float, val every: Float, val light: Float)

    private val ribbons: List<Ribbon>
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), intArrayOf(from, to, from), null, Shader.TileMode.CLAMP)
    }
    private val src = Rect()
    private val dst = RectF()

    init {
        // Big enough for 1080p; a 4K screen stretches it, which lines this soft do not show.
        val w = width.coerceAtMost(STRIP_W)
        val all = listOf(
            Ribbon(strip(w, 0, 16), 0.5f, 0.36f, 0.05f, 47f, 0.5f),
            Ribbon(strip(w, 1, 12), -0.35f, 0.62f, 0.06f, 61f, 0.75f),
            Ribbon(strip(w, 2, 9), 0.75f, 0.52f, 0.04f, 38f, 1f),
        )
        ribbons = if (Performance.light) all.drop(1) else all
    }

    private fun strip(w: Int, kind: Int, lines: Int): Bitmap {
        val h = w * 9 / 32
        // Only how much, not which colour: a quarter of the memory of a full picture.
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = w / 1100f }
        val path = Path()
        for (i in 0 until lines) {
            val t = i / (lines - 1f)
            path.rewind()
            var x = 0
            while (x <= w) {
                val y = h * (0.5f + 0.42f * wave(kind, x.toFloat() / w, t))
                if (x == 0) path.moveTo(0f, y) else path.lineTo(x.toFloat(), y)
                x += 4
            }
            // Brightest in the middle of the ribbon, fading to its edges.
            p.alpha = (40 + 190 * sin(PI * t)).toInt()
            c.drawPath(path, p)
        }
        return b
    }

    override fun draw(canvas: Canvas, seconds: Float, level: Float) {
        for (r in ribbons) {
            val turn = sin(2 * PI * seconds / r.every).toFloat()
            // Swells a little as it sways, so the lines gather and open out.
            val high = width * 9f / 32f * (1f + 0.22f * turn)
            val top = height * (r.at + r.sway * sin(2 * PI * seconds / (r.every * 1.7f)).toFloat()) - high / 2f
            val along = ((seconds * r.speed / 60f) % 1f + 1f) % 1f * width
            src.set(0, 0, r.strip.width, r.strip.height)
            paint.alpha = (255 * r.light * level).toInt().coerceIn(0, 255)
            dst.set(along - width, top, along, top + high)
            canvas.drawBitmap(r.strip, src, dst, paint)
            dst.offset(width.toFloat(), 0f)
            canvas.drawBitmap(r.strip, src, dst, paint)
        }
    }

    companion object {
        private const val STRIP_W = 1920

        /** Line [t] (0..1) of a ribbon at [x] (0..1), about -1..1. Whole waves only, so x = 1 meets x = 0. */
        fun wave(kind: Int, x: Float, t: Float): Float {
            val a = 2 * PI * x
            val k = kind + 1
            val one = 0.55 * sin(a + k) + 0.30 * sin(2 * a + 2.1 * k)
            val two = 0.45 * sin(a + k + 1.3) - 0.38 * sin(2 * a + 0.7 * k) + 0.12 * sin(3 * a + k)
            return (one * (1 - t) + two * t).toFloat()
        }
    }
}
