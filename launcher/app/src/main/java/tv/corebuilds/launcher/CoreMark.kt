package tv.corebuilds.launcher

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View

/**
 * The Core mark, still, drawn natively so it is sharp at any size. Same
 * geometry (a 512 box) and colours as the configurator's SVG, held at the
 * bright point of its old breath: outline at .87, gem at 1.05 with its glow.
 *
 * It used to pulse forever. On boxes that repaint the whole frame for any
 * change that cost Home 60 redraws a second at idle (XGIMI MT5896: 606
 * frames in 10 idle seconds) and scrolling paid for it. The mark's motion
 * is now [BootIntro], once, when Core starts.
 */
internal class CoreMark(context: Context) : View(context) {
    private val hex = Path()
    private val gem = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val gemPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private var unit = 1f

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val size = minOf(w, h).toFloat()
        unit = size / 512f
        val ox = (w - size) / 2f
        val oy = (h - size) / 2f
        fun p(x: Float, y: Float) = floatArrayOf(ox + x * unit, oy + y * unit)
        hex.reset()
        listOf(256f to 41f, 442f to 149f, 442f to 363f, 256f to 471f, 70f to 363f, 70f to 149f).forEachIndexed { i, (x, y) ->
            val (px, py) = p(x, y)
            if (i == 0) hex.moveTo(px, py) else hex.lineTo(px, py)
        }
        hex.close()
        gem.reset()
        listOf(256f to 166f, 346f to 256f, 256f to 346f, 166f to 256f).forEachIndexed { i, (x, y) ->
            val (px, py) = p(x, y)
            if (i == 0) gem.moveTo(px, py) else gem.lineTo(px, py)
        }
        gem.close()
        // #hsg1: top to bottom, cyan to link blue.
        stroke.shader = LinearGradient(0f, oy + 41 * unit, 0f, oy + 471 * unit, 0xFF00E5FF.toInt(), 0xFF4FACFE.toInt(), Shader.TileMode.CLAMP)
        stroke.strokeWidth = 14 * unit
        // #hsg2: corner to corner, blue through plum to ember.
        val gemShader = LinearGradient(ox + 166 * unit, oy + 166 * unit, ox + 346 * unit, oy + 346 * unit,
            intArrayOf(0xFF4FACFE.toInt(), 0xFF8A4890.toInt(), 0xFFC03A20.toInt()), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        gemPaint.shader = gemShader
        glowPaint.shader = gemShader
        glowPaint.maskFilter = BlurMaskFilter((12 * unit * 2).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
        fill.color = 0x0D00E5FF // opacity .05
        // The page's drop-shadow(0 0 24px cyan/.5) round the whole mark.
        halo.color = 0x8000D4FF.toInt()
        halo.style = Paint.Style.STROKE
        halo.strokeWidth = 14 * unit
        halo.maskFilter = BlurMaskFilter((size * 0.08f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0) return
        val cx = width / 2f
        val cy = height / 2f

        halo.alpha = (90 + 60 * BREATH).toInt()
        canvas.drawPath(hex, halo)
        canvas.drawPath(hex, fill)

        stroke.alpha = ((0.55f + 0.40f * BREATH) * 255).toInt()
        canvas.drawPath(hex, stroke)

        canvas.save()
        val glowScale = 1f + 0.24f * BREATH
        canvas.scale(glowScale, glowScale, cx, cy)
        glowPaint.alpha = ((0.38f + 0.46f * BREATH) * 0.34f * 255 * 2).toInt().coerceAtMost(255)
        canvas.drawPath(gem, glowPaint)
        canvas.restore()

        canvas.save()
        val gemScale = 1f + 0.07f * BREATH
        canvas.scale(gemScale, gemScale, cx, cy)
        gemPaint.alpha = ((0.95f + 0.05f * BREATH) * 0.9f * 255).toInt()
        canvas.drawPath(gem, gemPaint)
        canvas.restore()
    }

    private companion object {
        /** Where on the old 0..1 breath the still mark sits. */
        const val BREATH = 0.8f
    }
}
