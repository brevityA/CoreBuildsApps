package tv.corebuilds.launcher

import android.animation.ValueAnimator
import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.View
import android.view.ViewGroup

/**
 * Customise › Look › App opening. Five styles are Android's own window
 * animations; Cover is drawn here, so it plays on any TV and hides a slow
 * app's first seconds behind its own colour and name.
 */
internal object LaunchMotion {
    /** Grow time for Cover, by Motion feel. */
    fun coverMs(feel: MotionFeel = Motion.feel) = when (feel) {
        MotionFeel.SNAPPY -> 200L
        MotionFeel.CALM -> 420L
        MotionFeel.SPRINGY -> 340L
        MotionFeel.LOOK -> 300L
    }

    /** Whether [style] needs Core to draw the opening before the app starts. */
    fun drawsCover(style: LaunchStyle = Motion.launch) = !Motion.off && style == LaunchStyle.COVER

    /**
     * The window animation for an app opening from [card] (the focused card,
     * or null from a menu or search). Null when animations are off.
     */
    fun options(activity: Activity, card: View?, style: LaunchStyle = Motion.launch): Bundle? {
        if (Motion.off) return null
        val from = card?.takeIf { it.isAttachedToWindow && it.width > 0 && it.height > 0 }
        val o = when (style) {
            LaunchStyle.GROW -> from?.let { ActivityOptions.makeScaleUpAnimation(it, 0, 0, it.width, it.height) }
            LaunchStyle.CARD -> from?.let { v -> snapshot(v)?.let { ActivityOptions.makeThumbnailScaleUpAnimation(v, it, 0, 0) } }
            LaunchStyle.REVEAL -> from?.let { ActivityOptions.makeClipRevealAnimation(it, 0, 0, it.width, it.height) }
            LaunchStyle.ZOOM -> ActivityOptions.makeCustomAnimation(activity, R.anim.launch_zoom, R.anim.launch_home_out)
            LaunchStyle.SLIDE -> ActivityOptions.makeCustomAnimation(activity, R.anim.launch_slide, R.anim.launch_home_out)
            LaunchStyle.COVER, LaunchStyle.FADE -> null
        }
        // No card to grow from, Cover's arrival and Fade: a plain cross-fade.
        return (o ?: ActivityOptions.makeCustomAnimation(activity, R.anim.launch_fade, R.anim.launch_home_out)).toBundle()
    }

    /** A Home card's corner, or the Look's for a tile in Control Room, Now Line or Hive. */
    private fun radiusOf(v: View): Float = (v as? FocusCard)?.radius ?: (Look.current.radiusDp * v.resources.displayMetrics.density)

    /** The card as drawn now, for Card zoom and Cover's colour. */
    fun snapshot(v: View): Bitmap? = try {
        Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
    } catch (_: RuntimeException) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    /** Cover's colour: the card's own, else the accent. */
    fun coverColour(card: View): Int {
        val c = snapshot(card)?.let { bm -> Accent.dominant(bm).also { bm.recycle() } } ?: Accent.primary
        return Color.rgb(Color.red(c), Color.green(c), Color.blue(c))
    }

    /**
     * Grows a [LaunchCover] from [card] to the whole window, then runs [then]
     * (which starts the app). Returns the cover, for the caller to take away
     * once Home is out of sight.
     */
    fun cover(activity: Activity, card: View, label: String, then: () -> Unit): View? {
        val root = activity.window.decorView as? ViewGroup ?: return null.also { then() }
        val at = IntArray(2)
        card.getLocationInWindow(at)
        // The focused card is drawn scaled up; grow from what is on screen.
        val w = card.width * card.scaleX
        val h = card.height * card.scaleY
        val left = at[0].toFloat()
        val top = at[1].toFloat()
        val cover = LaunchCover(activity, RectF(left, top, left + w, top + h), radiusOf(card) * card.scaleX, coverColour(card), label)
        root.addView(cover, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = coverMs()
            interpolator = Motion.EASE
            addUpdateListener { cover.grow = it.animatedValue as Float }
            doOnEnd { then(); cover.showName() }
        }.start()
        return cover
    }

    private inline fun ValueAnimator.doOnEnd(crossinline block: () -> Unit) =
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) = block()
        })
}

/** Cover: a rounded rectangle in the card's colour that grows to the whole screen, then shows the app's name. */
internal class LaunchCover(
    context: Context,
    private val from: RectF,
    private val radius: Float,
    colour: Int,
    private val label: String,
) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour }
    private val name = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (luminance(colour) > 0.55f) Color.BLACK else Color.WHITE
        textSize = context.dp(30).toFloat()
        textAlign = Paint.Align.CENTER
        typeface = Type.outfit(context, 600)
        alpha = 0
    }
    private val r = RectF()

    var grow = 0f
        set(v) { field = v; invalidate() }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** Fades the app's name in, for an app that takes a moment to appear. */
    fun showName() {
        if (label.isBlank()) return
        ValueAnimator.ofInt(0, 255).apply {
            startDelay = 120
            duration = 220
            addUpdateListener { name.alpha = it.animatedValue as Int; invalidate() }
        }.start()
    }

    override fun onDraw(canvas: Canvas) {
        val f = grow
        r.set(from.left * (1 - f), from.top * (1 - f), from.right + (width - from.right) * f, from.bottom + (height - from.bottom) * f)
        val rad = radius * (1 - f)
        canvas.drawRoundRect(r, rad, rad, fill)
        if (name.alpha > 0) canvas.drawText(label, width / 2f, height / 2f - (name.descent() + name.ascent()) / 2f, name)
    }

    private companion object {
        fun luminance(c: Int) = (0.2126f * Color.red(c) + 0.7152f * Color.green(c) + 0.0722f * Color.blue(c)) / 255f
    }
}
