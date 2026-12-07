package tv.corebuilds.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos

/**
 * The configurator's animated Core mark, drawn natively so it is sharp at any
 * size. Same geometry (a 512 box), colours and timing as the page's SVG:
 * - the hexagon's gradient outline breathes (hexBreath, opacity .55 to .95, 2.6s);
 * - the diamond gem pulses to 1.07 (corePulse, 2.6s);
 * - a blurred copy of the gem swells to 1.24 and brightens (coreGlowPulse, 2.6s);
 * - a violet ring ripples out from the centre (supportRingPulse, 2s).
 * It stops animating when hidden or when the system turns animations off.
 *
 * [loops] caps how many 5.2 s loops it plays in its life; 0 loops forever.
 * Home plays one and then holds the resting frame: an endless loop made the
 * whole screen redraw 60 times a second on boxes without partial redraw
 * (XGIMI MT5896: 606 frames in 10 idle seconds), and scrolling paid for it.
 */
internal class CoreMark(context: Context, private val loops: Int = 0) : View(context) {
    private val hex = Path()
    private val gem = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val gemPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFFA78BFA.toInt() }
    private var unit = 1f

    /** Milliseconds into the loop; drives every layer. */
    private var t = 0L
    private val clock = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 5200 // two 2.6s pulses; the 2s ring runs off the same clock
        repeatCount = if (loops > 0) loops - 1 else ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { t = it.currentPlayTime % 5200; invalidate() }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationStart(animation: android.animation.Animator) { cancelled = false }
            override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
            override fun onAnimationEnd(animation: android.animation.Animator) {
                // Played out (not hidden mid-loop): rest on the loop's first frame for good.
                if (!cancelled && loops > 0) { done = true; t = 0; invalidate() }
            }
        })
    }

    /** True once a capped mark has played all its loops. */
    private var done = false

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

    /** CSS ease-in-out between keyframes at 0 / 50% / 100%: 0 at the ends, 1 in the middle. */
    private fun pulse(periodMs: Long): Float {
        val phase = (t % periodMs).toFloat() / periodMs
        return ((1 - cos(phase * 2 * PI)) / 2).toFloat()
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0) return
        val cx = width / 2f
        val cy = height / 2f
        val breath = pulse(2600)

        // Halo and faint fill.
        halo.alpha = (90 + 60 * breath).toInt()
        canvas.drawPath(hex, halo)
        canvas.drawPath(hex, fill)

        // hexBreath: outline opacity .55 to .95.
        stroke.alpha = ((0.55f + 0.40f * breath) * 255).toInt()
        canvas.drawPath(hex, stroke)

        // coreGlowPulse: the blurred gem, scale 1 to 1.24, opacity .38 to .84 (times the layer's .34).
        canvas.save()
        val glowScale = 1f + 0.24f * breath
        canvas.scale(glowScale, glowScale, cx, cy)
        glowPaint.alpha = ((0.38f + 0.46f * breath) * 0.34f * 255 * 2).toInt().coerceAtMost(255)
        canvas.drawPath(gem, glowPaint)
        canvas.restore()

        // corePulse: the gem, scale 1 to 1.07, opacity .95 to 1 (times .9).
        canvas.save()
        val gemScale = 1f + 0.07f * breath
        canvas.scale(gemScale, gemScale, cx, cy)
        gemPaint.alpha = ((0.95f + 0.05f * breath) * 0.9f * 255).toInt()
        canvas.drawPath(gem, gemPaint)
        canvas.restore()

        // supportRingPulse: r=86, scale .72 to 1.3 and fading out by 75% of a 2s loop, stroke 7 to 2.
        val ringPhase = (t % 2000).toFloat() / 2000f
        val k = (ringPhase / 0.75f).coerceAtMost(1f)
        val eased = 1 - (1 - k) * (1 - k) // ease-out
        val r = 86 * unit * (0.72f + (1.3f - 0.72f) * eased)
        ring.strokeWidth = (7 - 5 * eased) * unit
        ring.alpha = ((0.7f * (1 - eased)) * 255).toInt()
        if (ring.alpha > 0) canvas.drawCircle(cx, cy, r, ring)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        sync()
    }

    override fun onDetachedFromWindow() {
        clock.cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        sync(isVisible)
    }

    private fun sync(visible: Boolean = isShown) {
        // Respect "remove animations": draw the resting frame and stop.
        val enabled = ValueAnimator.areAnimatorsEnabled()
        when {
            visible && enabled && !done && !clock.isStarted -> clock.start()
            (!visible || !enabled) && clock.isStarted -> clock.cancel()
        }
    }
}
