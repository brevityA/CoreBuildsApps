package tv.corebuilds.launcher

import android.content.Context
import android.graphics.drawable.AnimatedVectorDrawable
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * Core's start-up: the mark builds itself once when the launcher starts (the
 * hexagon draws on, the gem lands, one ring goes out, the wordmark rises),
 * then it fades and Home's rows rise under it. About 1.4 s; any key skips it.
 * It plays once per process, never on a return to Home, and not at all with
 * animations off.
 *
 * Everything that moves runs on the render thread (an AnimatedVectorDrawable,
 * and ViewPropertyAnimator alpha/translation), because the main thread is
 * busiest exactly now, building Home: a main-thread clock froze part-way on
 * the emulator. If the main thread is late for the fade, the intro simply
 * holds its finished frame a little longer.
 *
 * Cheap on purpose: while it plays the launcher hides Home, so a box that
 * repaints the full frame for any change paints one dark screen and a mark.
 */
internal class BootIntro(context: Context) : FrameLayout(context) {
    /** Called once as the fade starts: show Home and let its rows rise. */
    var onReveal: () -> Unit = {}
    /** Called once when the intro has gone. */
    var onDone: () -> Unit = {}

    private val mark = ImageView(context)
    private val word = LinearLayout(context)
    private var started = false
    private var revealed = false
    private var finished = false
    private val fade = Runnable { reveal(); animate().alpha(0f).setDuration(FADE_MS).withEndAction { finish() }.start() }

    /** True until the fade starts: from then on keys belong to Home. */
    val isPlaying get() = !revealed && !finished

    init {
        setBackgroundColor(CardArtFactory.VOID)
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        mark.setImageDrawable(context.getDrawable(R.drawable.boot_mark_anim))
        column.addView(mark, LinearLayout.LayoutParams(context.dp(132), context.dp(132)))
        word.gravity = Gravity.CENTER
        word.addView(context.text(android.text.SpannableString(context.getString(R.string.brand_name)).apply {
            val split = indexOf(' ').takeIf { it > 0 } ?: length
            setSpan(GradientSpan(context.getColor(R.color.cb_cyan), 0xFF4FACFE.toInt()), split, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }, 34f, context.getColor(R.color.cb_text)).apply { typeface = Voice.display })
        word.alpha = 0f
        word.translationY = context.dp(14).toFloat()
        column.addView(word, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(18) })
        addView(column, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    /** Starts on the intro's own first frame, not behind the main thread's queue. */
    fun playOnFirstFrame() {
        viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                viewTreeObserver.removeOnPreDrawListener(this)
                play()
                return true
            }
        })
    }

    fun play() {
        if (started) return
        started = true
        (mark.drawable as? AnimatedVectorDrawable)?.start()
        word.animate().alpha(1f).translationY(0f).setStartDelay(WORD_AT).setDuration(WORD_MS).setInterpolator(Motion.EASE).start()
        postDelayed(fade, FADE_AT)
    }

    /** Any key: straight to Home. */
    fun skip() {
        if (finished) return
        removeCallbacks(fade)
        animate().cancel()
        finish()
    }

    private fun reveal() {
        if (revealed) return
        revealed = true
        onReveal()
    }

    private fun finish() {
        if (finished) return
        finished = true
        reveal()
        (mark.drawable as? AnimatedVectorDrawable)?.stop()
        visibility = GONE
        (parent as? android.view.ViewGroup)?.removeView(this)
        onDone()
    }

    companion object {
        const val WORD_AT = 560L
        const val WORD_MS = 380L
        const val FADE_AT = 1100L
        const val FADE_MS = 300L

        /** Once per process: a return to Home or a recreate does not replay it. */
        @Volatile var played = false
    }
}
