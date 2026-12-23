package tv.corebuilds.launcher

import android.content.Context
import android.graphics.Bitmap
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

    /** A colour to draw the mark in (taken from the wallpaper), or null for Core's cyan and ember. */
    var tint: Int? = null
        set(value) {
            if (field == value) return
            field = value
            if (width > 0) onSizeChanged(width, height, width, height)
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        picture = null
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
        val t = tint
        val top = t?.let { BrandTint.light(it) } ?: 0xFF00E5FF.toInt()
        val bottom = t ?: 0xFF4FACFE.toInt()
        stroke.shader = LinearGradient(0f, oy + 41 * unit, 0f, oy + 471 * unit, top, bottom, Shader.TileMode.CLAMP)
        stroke.strokeWidth = 14 * unit
        // #hsg2: corner to corner, blue through plum to ember.
        val gemShader = LinearGradient(ox + 166 * unit, oy + 166 * unit, ox + 346 * unit, oy + 346 * unit,
            if (t == null) intArrayOf(0xFF4FACFE.toInt(), 0xFF8A4890.toInt(), 0xFFC03A20.toInt())
            else intArrayOf(BrandTint.light(t), t, BrandTint.deep(t)),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        gemPaint.shader = gemShader
        glowPaint.shader = gemShader
        glowPaint.maskFilter = BlurMaskFilter((12 * unit * 2).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
        fill.color = (t ?: 0xFF00E5FF.toInt()) and 0x00FFFFFF or 0x0D000000 // opacity .05
        // The page's drop-shadow(0 0 24px cyan/.5) round the whole mark.
        halo.color = (t ?: 0xFF00D4FF.toInt()) and 0x00FFFFFF or 0x80000000.toInt()
        halo.style = Paint.Style.STROKE
        halo.strokeWidth = 14 * unit
        halo.maskFilter = BlurMaskFilter((size * 0.08f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
    }

    /**
     * The mark as a picture, made once per size and colour. Drawn live, its blurs and gradients took
     * 12 of the GPU programs Home has to build when Core starts, for something that never moves: on
     * the emulator half of the longest frame.
     */
    private var picture: Bitmap? = null
    /** Room round the mark for its glow, which reaches past the view where the parent lets it. */
    private var room = 0

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        val made = picture ?: run {
            room = (minOf(width, height) * 0.3f).toInt()
            Bitmap.createBitmap(width + room * 2, height + room * 2, Bitmap.Config.ARGB_8888).also {
                val c = Canvas(it)
                c.translate(room.toFloat(), room.toFloat())
                drawMark(c)
                picture = it
            }
        }
        canvas.drawBitmap(made, -room.toFloat(), -room.toFloat(), null)
    }

    private fun drawMark(canvas: Canvas) {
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

/** Brand colours made from a wallpaper's main colour, kept bright enough to read over the dimmed background. */
internal object BrandTint {
    /** [colour] lifted to a readable brightness, its saturation kept in a calm range. */
    fun readable(colour: Int): Int {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(colour, hsv)
        hsv[1] = hsv[1].coerceIn(0.35f, 0.85f)
        hsv[2] = hsv[2].coerceAtLeast(0.9f)
        return android.graphics.Color.HSVToColor(hsv)
    }

    /** A lighter step of [colour], for the top of a gradient. */
    fun light(colour: Int): Int = mix(colour, 0xFFFFFFFF.toInt(), 0.35f)

    /** A deeper step of [colour], for the gem's far corner. */
    fun deep(colour: Int): Int = mix(colour, 0xFF000000.toInt(), 0.35f)

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int) = (((a shr shift) and 0xFF) * (1 - t) + ((b shr shift) and 0xFF) * t).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
