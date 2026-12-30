package tv.corebuilds.launcher

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import kotlin.math.abs
import kotlin.math.exp

/**
 * One axis of one scrolling view, moved by a spring that never overshoots. A new target keeps the
 * speed the view already has, so a held D-pad is one steady glide that slows when the key is let go.
 * (An eased animation restarted on every press surged once per card.)
 */
internal class ScrollSpring(private val view: View, private val vertical: Boolean, private val done: () -> Unit) : Choreographer.FrameCallback {
    var target = 0
        private set
    private var pos = 0f
    private var speed = 0f
    private var stiffness = REST
    private var last = 0L
    /** Android's animator speed (Tune this box sets it too): 2 is half as fast. */
    private var pace = 1f
    var running = false
        private set

    /** Heads for [to]. [step] is one press's worth of scrolling: further behind than that, it pulls harder. */
    fun go(to: Int, step: Int) {
        if (running && to == target) return
        target = to
        if (!running) { pos = (if (vertical) view.scrollY else view.scrollX).toFloat(); speed = 0f; last = 0L; pace = animatorScale() }
        stiffness = stiffnessFor(to - pos, step)
        if (!running) { running = true; Choreographer.getInstance().postFrameCallback(this) }
    }

    fun stop() {
        if (!running) return
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
        done()
    }

    override fun doFrame(now: Long) {
        if (!running) return
        if (!view.isAttachedToWindow) { stop(); return }
        // A stalled frame moves on by a little, not by the whole stall: no leap.
        val dt = (if (last == 0L) 1f / 60 else (now - last) / 1e9f).coerceIn(0f, 0.05f) / pace
        last = now
        val before = pos - target
        val (off, v) = advance(before, speed, stiffness, dt)
        // Landed, or about to run past it with speed left over from a longer way.
        if (abs(off) < 0.5f && abs(v) < 30f / pace || before != 0f && off * before < 0f) { put(target); stop(); return }
        pos = target + off
        speed = v
        put(Math.round(pos))
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun animatorScale(): Float = try {
        android.provider.Settings.Global.getFloat(view.context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f).coerceIn(0.1f, 10f)
    } catch (_: SecurityException) { 1f }

    private fun put(at: Int) { if (vertical) view.scrollY = at else view.scrollX = at }

    companion object {
        /** One card: nine tenths there in about 0.2 s. */
        const val REST = 18f
        const val MOST = 40f

        fun stiffnessFor(distance: Float, step: Int) = (REST * abs(distance) / step.coerceAtLeast(1)).coerceIn(REST, MOST)

        /** A critically damped spring after [dt] seconds, from [off] away at [speed]: the new distance and speed. */
        fun advance(off: Float, speed: Float, stiffness: Float, dt: Float): Pair<Float, Float> {
            val c = speed + stiffness * off
            val fade = exp(-stiffness * dt)
            return (off + c * dt) * fade to (speed - stiffness * c * dt) * fade
        }
    }
}

/** A card, tile or cell whose focus mark [FocusGlide] can carry here from the last one. */
internal interface GlideMark {
    /** It has a mark that can travel. */
    val marks: Boolean
    /** The mark is still on its way: everything else about the focus shows already. */
    var markAway: Boolean
    /** The mark at [w] by [h]: its own size, or a size on the way to it. */
    fun drawMark(canvas: Canvas, w: Float, h: Float)
}

/**
 * The focus mark on its way from one card to the next, over Home's rows or a layout. The new card has focus
 * from the key press on; only its mark is drawn here until it arrives, then the card draws it again.
 */
internal class FocusGlide(private val host: ViewGroup) : Drawable() {
    private var card: View? = null
    private var mark: GlideMark? = null
    private var anim: ValueAnimator? = null
    private var along = 0f
    private var clipTo: View? = null
    private val from = RectF()
    private val now = RectF()
    private val to = RectF()
    private val box = Rect()

    val running get() = card != null

    /** [within]: the row both cards are in, which the mark stays inside. */
    fun <T> go(old: View, new: T, within: View?) where T : View, T : GlideMark {
        // Pressed again on the way: on from where the mark is, and quicker, so it keeps up with a held key.
        val midway = running
        if (midway) from.set(now) else if (!place(old, from)) return
        end()
        if (!place(new, to)) return
        now.set(from)
        card = new
        mark = new
        clipTo = within
        along = 0f
        new.markAway = true
        setBounds(0, 0, host.width, host.height)
        host.overlay.add(this)
        val look = Look.current
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (midway) CATCH_UP_MS else (look.focusMs * 2 / 3).coerceIn(90, 220)
            interpolator = if (midway) Motion.EASE else look.curve
            addUpdateListener {
                along = it.animatedValue as Float
                // Named in full: a plain end() here is the animator's own.
                if (card?.isFocused == true) invalidateSelf() else this@FocusGlide.end()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { if (anim === animation) this@FocusGlide.end() }
            })
            start()
        }
    }

    fun end() {
        val a = anim
        anim = null
        a?.cancel()
        mark?.markAway = false
        mark = null
        card = null
        clipTo = null
        host.overlay.remove(this)
    }

    /** Where [c] shows in the host, its focus lift included; false when it is not in there. */
    private fun place(c: View, out: RectF): Boolean {
        if (c.width == 0 || !inside(c)) return false
        box.set(0, 0, c.width, c.height)
        host.offsetDescendantRectToMyCoords(c, box)
        out.set(box)
        out.inset(-c.width * (c.scaleX - 1f) / 2f, -c.height * (c.scaleY - 1f) / 2f)
        return true
    }

    private fun inside(v: View): Boolean {
        var p = v.parent
        while (p != null && p !== host) p = p.parent
        return p != null
    }

    override fun draw(canvas: Canvas) {
        val c = card ?: return
        // Read as it is drawn: the card is still scrolling and growing.
        if (!place(c, to)) return
        fun mix(a: Float, b: Float) = a + (b - a) * along
        now.set(mix(from.left, to.left), mix(from.top, to.top), mix(from.right, to.right), mix(from.bottom, to.bottom))
        val saved = canvas.save()
        clipTo?.takeIf(::inside)?.let {
            box.set(0, 0, it.width, it.height)
            // Its own scroll moves its children, not its edges.
            host.offsetDescendantRectToMyCoords(it, box)
            canvas.clipRect(box.left.toFloat(), 0f, box.right.toFloat(), host.height.toFloat())
        }
        canvas.translate(now.left, now.top)
        mark?.drawMark(canvas, now.width(), now.height())
        canvas.restoreToCount(saved)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object { const val CATCH_UP_MS = 70L }
}

/** The end of a row: the card leans the way you pressed and comes back. A held key leans it once. */
internal class EndNudge {
    private var anim: ObjectAnimator? = null
    private var pressedAt = LONG_AGO
    val leaning get() = anim != null

    fun press(card: View, right: Boolean) {
        val now = android.os.SystemClock.uptimeMillis()
        val held = now - pressedAt < HELD_MS
        pressedAt = now
        if (held || Motion.off || anim?.isRunning == true) return
        val lean = card.context.dp(if (right) 9 else -9).toFloat()
        anim = ObjectAnimator.ofFloat(card, View.TRANSLATION_X, 0f, lean, 0f).apply {
            duration = 260
            interpolator = Motion.EASE
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { card.translationX = 0f; anim = null }
            })
            start()
        }
    }

    /** The key moved the focus: a press at the end soon after is a held key arriving there, and still leans. */
    fun moved() { pressedAt = LONG_AGO }

    private companion object {
        /** Longer than Android waits before a held key starts to repeat. */
        const val HELD_MS = 450L
        const val LONG_AGO = -HELD_MS
    }
}
