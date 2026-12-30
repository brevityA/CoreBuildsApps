package tv.corebuilds.launcher

import android.animation.ValueAnimator
import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Picture
import android.graphics.RectF
import android.os.Bundle
import android.view.View
import android.view.ViewGroup

/**
 * Customise › Look › App opening. Grow, Lift, Hexagon and Cover are drawn here, so they play
 * on any TV and hide a slow app's first seconds: Grow fills the screen with the card itself, Lift
 * carries it to the middle as its colour spreads, Hexagon does so inside the mark, Cover is colour alone. The others are Android's own window animations, which
 * only move the app's window, and that is black until the app draws.
 */
internal object LaunchMotion {
    /** Grow time for Cover, by Motion feel. */
    fun coverMs(feel: MotionFeel = Motion.feel) = when (feel) {
        MotionFeel.SNAPPY -> 200L
        MotionFeel.CALM -> 420L
        MotionFeel.SPRINGY -> 340L
        MotionFeel.LOOK -> 300L
    }

    /** The styles that take the card's own picture with them, over a dark shade of its colour. */
    fun carriesCard(style: LaunchStyle) = style == LaunchStyle.GROW || style == LaunchStyle.LIFT || style == LaunchStyle.HEXAGON

    /** Whether [style] needs Core to draw the opening before the app starts. */
    fun drawsCover(style: LaunchStyle = Motion.launch) = when (style) {
        LaunchStyle.COVER -> !Motion.off
        // Reduced animations keep Android's own scale-up; light TVs are held to Reduced.
        LaunchStyle.GROW, LaunchStyle.LIFT, LaunchStyle.HEXAGON -> Motion.full
        else -> false
    }

    /** How far into an opening that carries the card the app is started: its first window takes at least the rest of the way to come. */
    const val START_AT = 0.45f

    /**
     * The window animation for an app opening from [card] (the focused card,
     * or null from a menu or search). Null when animations are off. [covered]:
     * a [LaunchCover] is up, so the app fades in over it and Home stays put.
     */
    fun options(activity: Activity, card: View?, style: LaunchStyle = Motion.launch, covered: Boolean = false): Bundle? {
        if (Motion.off) return null
        if (covered) return ActivityOptions.makeCustomAnimation(activity, R.anim.launch_fade, R.anim.launch_hold).toBundle()
        val from = card?.takeIf { it.isAttachedToWindow && it.width > 0 && it.height > 0 }
        val o = when (style) {
            LaunchStyle.GROW, LaunchStyle.LIFT, LaunchStyle.HEXAGON -> from?.let { ActivityOptions.makeScaleUpAnimation(it, 0, 0, it.width, it.height) }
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

    /** The part of [v] that grows: a layout's tile leaves its name and frame behind. */
    fun window(v: View): RectF = (v as? SourceTile)?.artWindow() ?: RectF(0f, 0f, v.width.toFloat(), v.height.toFloat())

    /**
     * The card's [window] without its focus mark, as drawing steps rather than pixels: it stays sharp at any
     * size, and takes art held in graphics memory, which an ordinary bitmap's canvas refuses.
     */
    fun picture(v: View): Picture? {
        if (v.width <= 0 || v.height <= 0) return null
        val glide = v as? GlideMark
        val away = glide?.markAway
        return try {
            (v as? FocusCard)?.bare = true
            (v as? SourceTile)?.bare = true
            glide?.markAway = true
            val at = window(v)
            Picture().also { p ->
                val c = p.beginRecording(at.width().toInt().coerceAtLeast(1), at.height().toInt().coerceAtLeast(1))
                c.translate(-at.left, -at.top)
                v.draw(c)
                p.endRecording()
            }
        } catch (_: RuntimeException) {
            null
        } finally {
            (v as? FocusCard)?.bare = false
            (v as? SourceTile)?.bare = false
            if (away != null) glide.markAway = away
        }
    }

    /** The card as pixels, for Card zoom and the card's colour. */
    fun snapshot(v: View): Bitmap? = try {
        picture(v)?.let { p ->
            // Only art in graphics memory needs the GPU to draw it.
            if (p.requiresHardwareAcceleration()) GpuBitmaps.readable(Bitmap.createBitmap(p))
            else Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888).also { Canvas(it).drawPicture(p) }
        }
    } catch (_: RuntimeException) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    /** Cover's colour: the card's own, else the accent. */
    fun coverColour(card: View): Int {
        val c = snapshot(card)?.let { bm ->
            // On the night ground first: a faint glow or shadow must not count as solid colour.
            val seen = Bitmap.createBitmap(bm.width, bm.height, Bitmap.Config.ARGB_8888).apply { eraseColor(GROUND) }
            Canvas(seen).drawBitmap(bm, 0f, 0f, null)
            bm.recycle()
            Accent.dominant(seen).also { seen.recycle() }
        } ?: Accent.primary
        return Color.rgb(Color.red(c), Color.green(c), Color.blue(c))
    }

    /**
     * Grows a [LaunchCover] from [card] to the whole window and runs [then] once
     * (which starts the app): at the end for Cover, on the way for the others. Returns the cover, for the caller to take away
     * once Home is out of sight.
     */
    fun cover(activity: Activity, card: View, label: String, style: LaunchStyle = LaunchStyle.COVER, then: () -> Unit): View? {
        val root = activity.window.decorView as? ViewGroup ?: return null.also { then() }
        val at = IntArray(2)
        card.getLocationInWindow(at)
        // The focused card is drawn scaled up; grow from what is on screen.
        val carries = carriesCard(style)
        val grows = if (carries) window(card) else RectF(0f, 0f, card.width.toFloat(), card.height.toFloat())
        val from = RectF(at[0] + grows.left * card.scaleX, at[1] + grows.top * card.scaleY,
            at[0] + grows.right * card.scaleX, at[1] + grows.bottom * card.scaleY)
        val cover = LaunchCover(activity, from, radiusOf(card) * card.scaleX,
            // Cover is a shade of the card's colour, not the colour itself: a whole screen of it glares at night.
            coverColour(card).let { CardArtFactory.mix(GROUND, it, if (carries) 0.2f else 0.42f) }, label,
            if (carries) picture(card) else null, style, coverColour(card))
        // The card itself is on its way: left on Home as well, it shows double under the first moments.
        if (cover.carries) {
            val was = card.alpha
            card.alpha = 0f
            cover.whenGone = { card.alpha = was }
        }
        root.addView(cover, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val startAt = if (carries) START_AT else 1f
        var started = false
        val start = { if (!started) { started = true; then() } }
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = coverMs()
            interpolator = Motion.EASE
            addUpdateListener {
                cover.grow = it.animatedValue as Float
                if (startAt < 1f && currentPlayTime >= duration * startAt) start()
            }
            doOnEnd { start(); cover.showName() }
        }.start()
        return cover
    }

    /** The night ground a card's colour is mixed into behind its picture. */
    private const val GROUND = 0xFF0D1117.toInt()

    private inline fun ValueAnimator.doOnEnd(crossinline block: () -> Unit) =
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) = block()
        })
}

/**
 * A rounded rectangle that grows from the card to the whole screen, then shows the app's name if the
 * app is slow to come. Cover is the card's colour alone; the other styles carry the card's own [picture].
 */
internal class LaunchCover(
    context: Context,
    private val from: RectF,
    private val radius: Float,
    colour: Int,
    private val label: String,
    private val picture: Picture? = null,
    private val style: LaunchStyle = LaunchStyle.COVER,
    edgeColour: Int = colour,
) : View(context) {
    /** Lift and Hexagon stop the card in the middle, sharp, instead of filling the screen with it. */
    private val stops = picture != null && (style == LaunchStyle.LIFT || style == LaunchStyle.HEXAGON)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.STROKE; color = edgeColour; strokeWidth = context.dp(2).toFloat() }
    private val card = RectF()
    val carries get() = picture != null
    /** Run once when the cover is taken away: puts the card on Home back. */
    var whenGone: (() -> Unit)? = null
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour }
    private val name = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (luminance(colour) > 0.55f) Color.BLACK else Color.WHITE
        textSize = context.dp(30).toFloat()
        textAlign = Paint.Align.CENTER
        typeface = Type.outfit(context, 600)
        alpha = 0
    }
    private val r = RectF()
    private val clip = Path()
    /** 0 to 1 as the picture gives way to its ground and the name. */
    private var settled = 0f

    var grow = 0f
        set(v) { field = v; invalidate() }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** Fades the app's name in, for an app that takes a moment to appear. */
    fun showName() {
        if (label.isBlank()) return
        ValueAnimator.ofFloat(0f, 1f).apply {
            // The picture stays a moment longer: most apps are up before the name is needed.
            startDelay = if (picture != null) 420 else 120
            duration = 220
            addUpdateListener { settled = it.animatedValue as Float; name.alpha = (settled * 255).toInt(); invalidate() }
        }.start()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        whenGone?.invoke()
        whenGone = null
    }

    override fun onDraw(canvas: Canvas) {
        val f = grow
        r.set(from.left * (1 - f), from.top * (1 - f), from.right + (width - from.right) * f, from.bottom + (height - from.bottom) * f)
        val rad = radius * (1 - f)
        if (picture == null) canvas.drawRoundRect(r, rad, rad, fill)
        else if (stops) drawStopped(canvas, picture, rad, f)
        else drawPicture(canvas, picture, rad, f)
        // Under the card where it stopped; otherwise in the middle, which the picture has left by then.
        val y = if (stops) card.bottom + name.textSize * 1.3f else height / 2f
        if (name.alpha > 0) canvas.drawText(label, width / 2f, y - (name.descent() + name.ascent()) / 2f, name)
    }

    /** The card, growing evenly to fill [r] (what does not fit is cut), over its ground, with Home dimming behind. */
    private fun drawPicture(canvas: Canvas, picture: Picture, rad: Float, f: Float) {
        canvas.drawColor(Color.argb((150 * f).toInt(), 0, 0, 0))
        val saved = canvas.save()
        if (rad > 0.5f) { clip.rewind(); clip.addRoundRect(r, rad, rad, Path.Direction.CW); canvas.clipPath(clip) } else canvas.clipRect(r)
        // The ground comes in with the growth, so a card with no plate does not flash one.
        fill.alpha = (255 * minOf(1f, f * 2.5f)).toInt()
        canvas.drawRect(r, fill)
        if (settled < 1f) {
            val s = maxOf(r.width() / picture.width, r.height() / picture.height)
            canvas.translate(r.centerX() - picture.width * s / 2f, r.centerY() - picture.height * s / 2f)
            canvas.scale(s, s)
            canvas.drawPicture(picture)
        }
        canvas.restoreToCount(saved)
        if (settled > 0f) { fill.alpha = (255 * settled).toInt(); canvas.drawRect(r, fill) }
    }

    /** The colour spreading out behind the card (as a rounded rectangle, or the mark's hexagon), the card on its way to the middle. */
    private fun drawStopped(canvas: Canvas, picture: Picture, rad: Float, f: Float) {
        canvas.drawColor(Color.argb((150 * f).toInt(), 0, 0, 0))
        fill.alpha = (255 * minOf(1f, f * 2.5f)).toInt()
        // Where the card is now. It ends as large as fits 40% of the width and height.
        val end = minOf(width * STOP / picture.width, height * STOP / picture.height)
        val start = from.width() / picture.width
        // It lifts towards you a little on the way, and settles back.
        val s = (start + (end - start) * f) * (1f + LIFT_BY * 4f * f * (1f - f))
        val cx = from.centerX() + (width / 2f - from.centerX()) * f
        val cy = from.centerY() + (height / 2f - from.centerY()) * f
        card.set(cx - picture.width * s / 2f, cy - picture.height * s / 2f, cx + picture.width * s / 2f, cy + picture.height * s / 2f)
        if (style == LaunchStyle.HEXAGON) {
            // Large enough at the end that its slopes clear the corners of the screen.
            val full = maxOf(height / 2f + width / (2f * ROOT3), width / ROOT3) * 1.04f
            val size = from.height() / 2f + (full - from.height() / 2f) * f
            hexagon(cx, cy, size)
            canvas.drawPath(clip, fill)
            edge.alpha = (255 * minOf(1f, f * 4f) * (1f - f)).toInt()
            canvas.drawPath(clip, edge)
            // One fainter line runs ahead of it.
            hexagon(cx, cy, size * 1.18f)
            edge.alpha = edge.alpha / 3
            canvas.drawPath(clip, edge)
        } else canvas.drawRoundRect(r, rad, rad, fill)
        val saved = canvas.save()
        val corner = radius * s / start
        clip.rewind(); clip.addRoundRect(card, corner, corner, Path.Direction.CW); canvas.clipPath(clip)
        canvas.translate(card.left, card.top)
        canvas.scale(s, s)
        canvas.drawPicture(picture)
        canvas.restoreToCount(saved)
    }

    /** The mark's hexagon, point up, [size] from its middle to a point. */
    private fun hexagon(cx: Float, cy: Float, size: Float) {
        val x = size * ROOT3 / 2f
        clip.rewind()
        clip.moveTo(cx, cy - size); clip.lineTo(cx + x, cy - size / 2f); clip.lineTo(cx + x, cy + size / 2f)
        clip.lineTo(cx, cy + size); clip.lineTo(cx - x, cy + size / 2f); clip.lineTo(cx - x, cy - size / 2f)
        clip.close()
    }

    private companion object {
        const val STOP = 0.4f
        const val LIFT_BY = 0.06f
        const val ROOT3 = 1.7320508f
        fun luminance(c: Int) = (0.2126f * Color.red(c) + 0.7152f * Color.green(c) + 0.0722f * Color.blue(c)) / 255f
    }
}
