package dev.corebuilds.shift

import android.animation.ValueAnimator
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import androidx.core.view.ViewCompat

/**
 * Focus motion for a loop's row.
 *
 * The focused button carries the cyan ring, as in the other Core Builds apps.
 * The row around it lifts a little, its edge lights up, and its picture goes
 * from muted to full colour with a slow drift, so it reads as the live one.
 *
 * Every animator is owned and cancelled (see [release]). A running
 * ValueAnimator holds a hard reference to its target, and RecyclerView will
 * recycle these rows out from under us.
 */
class RowMotion(
    private val card: View,
    private val thumb: ImageView,
) {

    private val density = card.resources.displayMetrics.density
    private val cornerRadius = 14f * density
    private val strokeWidth = density.toInt().coerceAtLeast(1)
    private val liftZ = 10f * density

    private val surface = card.context.getColor(R.color.cb_card)
    private val surfaceFocused = card.context.getColor(R.color.cb_panel)
    private val edge = card.context.getColor(R.color.cb_hairline)
    private val edgeFocused = card.context.getColor(R.color.cb_ghost_edge)

    /** In code, because focus sits on a button inside and a selector never sees it. */
    private val background = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = this@RowMotion.cornerRadius
        setColor(surface)
        setStroke(strokeWidth, edge)
    }

    private var kenBurns: ValueAnimator? = null
    private var lift: ValueAnimator? = null

    private var focused = false
    private var currentSaturation = RESTING_SATURATION

    init {
        card.background = background
        card.clipToOutline = false
        applyThumbSaturation(RESTING_SATURATION)
    }

    /**
     * @param animate false on (re)bind, so a recycled row snaps to the right
     *        state instead of playing a phantom focus animation.
     */
    fun setFocused(value: Boolean, animate: Boolean = true) {
        if (focused == value && animate) return
        focused = value
        if (value) enter(animate) else exit(animate)
    }

    private fun enter(animate: Boolean) {
        card.pivotX = card.width / 2f
        card.pivotY = card.height / 2f

        background.setColor(surfaceFocused)
        background.setStroke(strokeWidth, edgeFocused)

        animateLift(
            toScale = FOCUSED_SCALE,
            toZ = liftZ,
            toSaturation = 1f,
            duration = if (animate) ENTER_MS else 0L,
        )

        // Slow continuous drift on the poster. Long period + small amplitude:
        // it should be felt, not watched.
        kenBurns?.cancel()
        kenBurns = ValueAnimator.ofFloat(1f, THUMB_DRIFT_SCALE).apply {
            duration = KEN_BURNS_MS
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener {
                val s = it.animatedValue as Float
                thumb.scaleX = s
                thumb.scaleY = s
            }
            start()
        }
    }

    private fun exit(animate: Boolean) {
        kenBurns?.cancel()
        kenBurns = null

        background.setColor(surface)
        background.setStroke(strokeWidth, edge)

        animateLift(
            toScale = 1f,
            toZ = 0f,
            toSaturation = RESTING_SATURATION,
            duration = if (animate) EXIT_MS else 0L,
        )

        thumb.animate()
            .scaleX(1f).scaleY(1f)
            .setDuration(if (animate) EXIT_MS else 0L)
            .start()
    }

    /** Scale, elevation and thumb saturation share one animator — three
     *  separate ones drift apart on a slow TV SoC and the card looks rubbery. */
    private fun animateLift(
        toScale: Float,
        toZ: Float,
        toSaturation: Float,
        duration: Long,
    ) {
        lift?.cancel()

        val fromScale = card.scaleX
        val fromZ = ViewCompat.getTranslationZ(card)
        val fromSaturation = currentSaturation

        if (duration == 0L) {
            applyLift(toScale, toZ, toSaturation)
            return
        }

        lift = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            interpolator = DECELERATE
            addUpdateListener {
                val f = it.animatedFraction
                applyLift(
                    fromScale + (toScale - fromScale) * f,
                    fromZ + (toZ - fromZ) * f,
                    fromSaturation + (toSaturation - fromSaturation) * f,
                )
            }
            start()
        }
    }

    private fun applyLift(scale: Float, z: Float, saturation: Float) {
        card.scaleX = scale
        card.scaleY = scale
        ViewCompat.setTranslationZ(card, z)
        applyThumbSaturation(saturation)
    }

    private fun applyThumbSaturation(value: Float) {
        currentSaturation = value
        thumb.colorFilter = if (value >= 0.999f) {
            null
        } else {
            ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(value) })
        }
        // A touch of dimming on resting rows, so focus also reads as brightness.
        thumb.alpha = 0.80f + 0.20f * value
    }

    /** Must be called from onViewRecycled / onViewDetachedFromWindow. */
    fun release() {
        kenBurns?.cancel(); kenBurns = null
        lift?.cancel(); lift = null
        card.animate().cancel()
        thumb.animate().cancel()
        focused = false
        applyLift(1f, 0f, RESTING_SATURATION)
        thumb.scaleX = 1f
        thumb.scaleY = 1f
        background.setColor(surface)
        background.setStroke(strokeWidth, edge)
    }

    private companion object {
        const val FOCUSED_SCALE = 1.015f
        const val THUMB_DRIFT_SCALE = 1.07f
        const val RESTING_SATURATION = 0.45f
        const val ENTER_MS = 220L
        const val EXIT_MS = 180L
        const val KEN_BURNS_MS = 6_000L
        val DECELERATE = DecelerateInterpolator(1.6f)
    }
}
