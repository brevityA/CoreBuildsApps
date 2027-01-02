package tv.corebuilds.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.os.SystemClock
import android.view.View

/**
 * One of Core's own animations behind Home, the same ones as in the screensaver: quieter, slower,
 * and only while it can be seen. It is made off the main thread and fades in, so Home is never
 * later for it, and it stands still under a menu, a show's picture, the screensaver or an app.
 */
@SuppressLint("ViewConstructor")
internal class LiveView(context: Context, private val facts: SaverFacts) : View(context) {
    /** Something on Home is in front of it. Asked between frames, so nothing has to remember to say so. */
    var covered: () -> Boolean = { false }
    /** Runs work off the main thread; a test runs it at once. */
    internal var work: (Runnable) -> Unit = { Thread(it, "core-live").start() }

    /** While it is being chosen it plays beside the menu too. */
    val shownOff: Boolean get() = SystemClock.uptimeMillis() < shownUntil
    private var shownUntil = 0L

    private var show: SaverShow? = null
    private var colour = 0
    private var scene: SaverScene? = null
    /** What [scene] was made for: a picture that comes late for another choice, size or colour is dropped. */
    private var made: List<Any?> = emptyList()
    private var asked: List<Any?> = emptyList()
    /** On screen: between Home's resume and pause. */
    private var awake = false
    private var played = 0f
    private var at = 0L

    /** Frames asked for so far, for the tests. */
    internal var frames = 0
        private set

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }

    /** The animation to play in [colour], or null for none. */
    fun play(show: SaverShow?, colour: Int) {
        this.show = show?.takeIf { it in SaverScene.DRAWN }
        this.colour = colour
        visibility = if (this.show == null) GONE else VISIBLE
        if (this.show == null) { scene = null; made = emptyList(); asked = emptyList() } else make()
        run()
    }

    fun showOff() { shownUntil = SystemClock.uptimeMillis() + SHOW_OFF_MS }

    fun resume() { awake = true; run() }

    fun suspend() { awake = false; removeCallbacks(step) }

    private fun make() {
        val show = show ?: return
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val want = listOf(show, w, h, colour)
        if (want == asked) return
        asked = want
        work {
            val ready = try { SaverScene.of(show, w, h, colour, facts) } catch (_: OutOfMemoryError) { null }
            post {
                if (asked == want && ready != null) {
                    // The first one comes up out of the dark; a new colour just takes over.
                    val first = made.firstOrNull() != show
                    scene = ready
                    made = want
                    if (first) {
                        animate().cancel()
                        if (Motion.off) alpha = 1f else { alpha = 0f; animate().alpha(1f).setDuration(900).start() }
                    }
                    invalidate()
                    run()
                }
            }
        }
    }

    private fun run() {
        removeCallbacks(step)
        if (!awake || scene == null || !isAttachedToWindow) return
        at = SystemClock.uptimeMillis()
        post(step)
    }

    private val step = object : Runnable {
        override fun run() {
            if (!awake || scene == null) return
            val now = SystemClock.uptimeMillis()
            val out = covered()
            if (!out) {
                // A wait under a menu is not time played: it goes on from where it stood.
                if (!Motion.off) played += (now - at).coerceIn(0L, 200L) / 1000f * PACE
                frames++
                invalidate()
            }
            at = now
            postDelayed(this, if (Motion.off) STILL_MS else if (out) COVERED_MS else frameMs(show))
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = make()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        run()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(step)
        super.onDetachedFromWindow()
    }

    override fun hasOverlappingRendering() = false

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(CardArtFactory.VOID)
        scene?.draw(canvas, played, LEVEL)
    }

    companion object {
        /** Beside the screensaver's own: this much as bright, and this much as fast. */
        const val LEVEL = 0.6f
        const val PACE = 0.6f
        /** How soon it looks again while something covers it. */
        private const val COVERED_MS = 400L
        private const val SHOW_OFF_MS = 20_000L
        /** With animations off it is a picture that is a minute behind at most. */
        private const val STILL_MS = 60_000L

        /** Home draws its cards over each frame, so a slower one than the screensaver's. */
        fun frameMs(show: SaverShow?): Long = if (show == SaverShow.RAIN) 50L else 66L

        /** In the order they are offered. */
        val CHOICES = listOf(SaverShow.DAY, SaverShow.RAIN, SaverShow.HONEYCOMB, SaverShow.FLOW, SaverShow.DOTS, SaverShow.GLOW)
    }
}
