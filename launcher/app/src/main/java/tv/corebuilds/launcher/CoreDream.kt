package tv.corebuilds.launcher

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.service.dreams.DreamService
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * Choosing Core's screensaver. Google TV leaves the screensaver list out of its settings, so with
 * the adb grant Core writes the choice itself, and remembers what was there to put it back.
 */
internal object DreamChoice {
    private const val KEY = "screensaver_components"
    private const val ENABLED = "screensaver_enabled"
    private const val PREFS = "core_dream"
    private const val PREVIOUS = "previous"
    /** Whether the screensaver was switched on before Core's: 1, 0, or absent when the TV never set it. */
    private const val PREVIOUS_ENABLED = "previous_enabled"

    fun component(context: Context) = android.content.ComponentName(context, CoreDream::class.java).flattenToString()

    fun isCore(context: Context): Boolean = try {
        android.provider.Settings.Secure.getString(context.contentResolver, KEY).orEmpty().split(',').firstOrNull() == component(context)
    } catch (_: Exception) { false }

    /**
     * On: Core's screensaver, after keeping the one that was chosen and whether the screensaver
     * was on. Off: both put back as they were. When Core kept nothing (Core's screensaver was
     * picked in the TV's own settings), Off takes Core out of the list and leaves the rest, so
     * Android falls back to the TV's default screensaver rather than to a blank choice.
     * False without the grant.
     */
    fun set(context: Context, on: Boolean): Boolean {
        if (!Bridge.canWriteSecure(context)) return false
        val resolver = context.contentResolver
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val mine = component(context)
        return try {
            val current = android.provider.Settings.Secure.getString(resolver, KEY)
            if (on) {
                // The latest choice that is not Core's is the one Off puts back.
                if (current.orEmpty() != mine) {
                    val enabled = try { android.provider.Settings.Secure.getInt(resolver, ENABLED) } catch (_: android.provider.Settings.SettingNotFoundException) { null }
                    val edit = prefs.edit().putString(PREVIOUS, current.orEmpty())
                    if (enabled != null) edit.putInt(PREVIOUS_ENABLED, enabled) else edit.remove(PREVIOUS_ENABLED)
                    edit.apply()
                }
                android.provider.Settings.Secure.putString(resolver, KEY, mine)
                android.provider.Settings.Secure.putInt(resolver, ENABLED, 1)
            } else {
                if (prefs.contains(PREVIOUS)) {
                    android.provider.Settings.Secure.putString(resolver, KEY, prefs.getString(PREVIOUS, "").orEmpty().ifEmpty { null })
                    if (prefs.contains(PREVIOUS_ENABLED)) android.provider.Settings.Secure.putInt(resolver, ENABLED, prefs.getInt(PREVIOUS_ENABLED, 1))
                } else {
                    val others = current.orEmpty().split(',').filter { it.isNotBlank() && it != mine }
                    android.provider.Settings.Secure.putString(resolver, KEY, others.joinToString(",").ifEmpty { null })
                }
                prefs.edit().remove(PREVIOUS).remove(PREVIOUS_ENABLED).apply()
            }
            true
        } catch (_: SecurityException) { false }
    }
}

/**
 * Core's screensaver: Home's own background (the Core Motion scene, or the wallpaper drifting
 * slowly, or Core's glow) with the time and date. Chosen in the TV's Screensaver settings.
 */
class CoreDream : DreamService() {
    private val ui = Handler(Looper.getMainLooper())
    private var motion: MotionView? = null
    private lateinit var time: android.widget.TextView
    private lateinit var date: android.widget.TextView
    private val tick = object : Runnable {
        override fun run() {
            val now = java.util.Date()
            time.text = android.text.format.DateFormat.getTimeFormat(this@CoreDream).format(now)
            date.text = android.text.format.DateFormat.format("EEEE d MMMM", now)
            ui.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        val root = FrameLayout(this).apply { setBackgroundColor(CardArtFactory.VOID) }
        val settings = LauncherPreferences.readSettings(this)
        val motionPath = if (settings.backdrop == Backdrop.MOTION && !Performance.light) CoreMotion.path(this) else null
        if (motionPath != null) {
            motion = MotionView(this).also { root.addView(it, FrameLayout.LayoutParams(-1, -1)); it.play(motionPath) }
        } else {
            val picture = if (settings.backdrop == Backdrop.WALLPAPER) WallpaperStore.load(this) else null
            if (picture != null) {
                val image = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageBitmap(picture) }
                root.addView(image, FrameLayout.LayoutParams(-1, -1))
                // A slow drift so no part of the screen holds one picture for hours.
                image.animate().scaleX(1.12f).scaleY(1.12f).translationX(dp(30).toFloat()).setDuration(120_000L).start()
            } else {
                root.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF0B1A24.toInt(), CardArtFactory.VOID, 0xFF1A0F24.toInt()))
            }
        }
        // A soft shade under the clock, wherever the picture is bright.
        root.addView(android.view.View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0x99000000.toInt(), 0x00000000))
        }, FrameLayout.LayoutParams(-1, dp(260), Gravity.BOTTOM))
        val clock = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        time = text("", 72f, 0xFFFFFFFF.toInt(), 300)
        date = text("", 20f, 0xCCFFFFFF.toInt(), 400)
        clock.addView(time); clock.addView(date)
        root.addView(clock, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(dp(64), 0, 0, dp(56)) })
        root.addView(CoreMark(this), FrameLayout.LayoutParams(dp(44), dp(44), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(64), dp(64)) })
        setContentView(root)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        tick.run()
    }

    override fun onDreamingStopped() {
        ui.removeCallbacks(tick)
        motion?.suspend()
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        ui.removeCallbacks(tick)
        motion?.suspend()
        motion = null
        super.onDetachedFromWindow()
    }
}
