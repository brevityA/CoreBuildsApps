package tv.corebuilds.launcher

import android.annotation.SuppressLint
import android.os.Build
import android.content.Context
import android.graphics.Canvas
import android.util.Log
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout

/**
 * Home's first draw after Core starts, a part at a time.
 *
 * The GPU needs a small program for each kind of gradient, clip and shape, and builds it the first
 * time one is drawn. Home needs about 26 and first-run setup 20. Shown all at once, one or two
 * frames had to build them all while the main thread waited: on the emulator 3 seconds with
 * nothing else running, and past Android's 5 ("not responding") on a busy one. A TV does the same
 * work after an install or an update, until it has saved the built ones.
 *
 * So each part waits until the one before is on screen, and the main thread is free to answer the
 * remote in between. What is behind something that covers the whole screen isn't drawn at all: a
 * new install used to build 22 programs for a Home that setup covers.
 *
 * Once per process: when all of Home has been drawn, this steps aside for good. It only decides
 * what is drawn. Focus, layout, visibility and each view's own alpha are left alone, so a part
 * still to come can already hold focus.
 */
internal class FirstDraw(private val scene: () -> Scene) {
    /** Views that come in together. [key] names them, so a view rebuilt meanwhile stays in. */
    class Part(val key: String, val views: List<View>)

    /** What is on screen: [parts] come in one by one, [behind] is not drawn. [home] ends it once they are all in. */
    class Scene(val parts: List<Part>, val behind: List<View> = emptyList(), val home: Boolean = false)

    private val shown = HashSet<String>()

    /** Views not drawn yet. */
    var held: Set<View> = emptySet()
        private set
    var finished = done
        private set

    /** Works out what the next frame draws; the first part of a scene is always in. True when more is to come. */
    fun update(): Boolean {
        if (finished) return false
        val s = scene()
        if (s.parts.none { it.key in shown }) s.parts.firstOrNull()?.let { shown += it.key }
        val waiting = s.parts.filter { it.key !in shown }
        held = (waiting.flatMap { it.views } + s.behind).toSet()
        if (s.home && waiting.isEmpty()) { finished = true; done = true }
        return waiting.isNotEmpty()
    }

    /** The frame before is on screen: the next part comes in. */
    fun advance() {
        if (finished) return
        scene().parts.firstOrNull { it.key !in shown }?.let { shown += it.key; Log.i("CoreStart", "part ${it.key}") }
    }

    companion object {
        /** All of Home has been drawn once in this process: its programs are built. */
        @Volatile var done = false
    }
}

/** The view everything on Home sits in. It draws Home's parts as [firstDraw] lets them in. */
internal class HomeRoot(context: Context) : FrameLayout(context) {
    var firstDraw: FirstDraw? = null
    /** Something that hides all of Home (the screensaver): only it is drawn. */
    var cover: View? = null
        set(value) { field = value; invalidate() }
    private var held: Set<View> = emptySet()
    private var waiting = false

    /** Before each frame until the first draw is over: what this one leaves out. */
    private val before = ViewTreeObserver.OnPreDrawListener { prepare(); true }

    private val next = Runnable { onScreen() }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (firstDraw != null) viewTreeObserver.addOnPreDrawListener(before)
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    private fun prepare() {
        val first = firstDraw ?: return
        // Drawn without the GPU: there is nothing to build, so nothing to spread out.
        if (!isHardwareAccelerated) { stop(); return }
        val more = first.update()
        hold(first.held)
        if (first.finished) { stop(); return }
        if (more && !waiting) {
            waiting = true
            if (Build.VERSION.SDK_INT >= 29) viewTreeObserver.registerFrameCommitCallback(next)
            // Android 9 does not say when a frame is on screen: the frame after this one is close enough.
            else postOnAnimation(next)
            // Android may drop a frame and never say so.
            postDelayed(next, LATEST_MS)
        }
    }

    private fun onScreen() {
        if (!waiting) return
        waiting = false
        removeCallbacks(next)
        firstDraw?.advance()
        prepareSoon()
    }

    /** What covers Home changed, or a part may come in: draw again. */
    fun prepareSoon() { if (firstDraw != null) invalidate() }

    /** Views directly in here are left out in [drawChild]; those further in are made see-through, which nothing else on Home uses. */
    private fun hold(now: Set<View>) {
        if (now == held) return
        val was = held
        held = now
        (was - now).forEach { if (it.parent !== this) it.seeThrough(false) }
        (now - was).forEach { if (it.parent !== this) it.seeThrough(true) }
        invalidate()
    }

    /**
     * transitionAlpha is public from Android 10. Android 9 has the same method, hidden but callable
     * (androidx.transition relies on it too). A TV without it draws that part a little earlier.
     */
    @SuppressLint("NewApi")
    private fun View.seeThrough(on: Boolean) = try {
        transitionAlpha = if (on) 0f else 1f
    } catch (_: NoSuchMethodError) {
    }

    private fun stop() {
        firstDraw = null
        waiting = false
        removeCallbacks(next)
        viewTreeObserver.removeOnPreDrawListener(before)
        hold(emptySet())
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean =
        // Only on screen: a copy of Home drawn into a bitmap has every part.
        if (canvas.isHardwareAccelerated && (child in held || cover != null && child !== cover)) false else super.drawChild(canvas, child, drawingTime)

    private companion object {
        /** Longest wait for Android to say a frame is on screen. */
        const val LATEST_MS = 3_000L
    }
}
