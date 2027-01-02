package tv.corebuilds.launcher

import android.content.Context
import android.service.dreams.DreamService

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
 * Core's screensaver as the TV's own: the same one Core shows over an idle Home ([SaverView]),
 * over any app, when the TV starts it. Chosen in the TV's Screensaver settings or by [DreamChoice].
 */
class CoreDream : DreamService() {
    private var view: SaverView? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        view = SaverView(this).also { setContentView(it) }
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        // Often Home's own screensaver was up already: carry on from it rather than light the screen again.
        val since = SaverSpell.ongoing()
        SaverSpell.over()
        val settings = LauncherPreferences.readSettings(this)
        view?.start(settings.saver, saverSource(settings) {
            WatchNext.load(applicationContext).filter { it.packageName !in settings.hiddenWatchApps }
        }, since = since)
    }

    override fun onDreamingStopped() {
        view?.stop()
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        view?.stop()
        view = null
        super.onDetachedFromWindow()
    }
}

/** What the screensaver draws from, by Home's settings; [shows] is asked for off the main thread. */
internal fun Context.saverSource(s: HomeSettings, shows: () -> List<WatchItem>): SaverSource {
    val app = applicationContext
    return SaverSource(
        shows = { s.style.watch.keep(shows(), System.currentTimeMillis()) },
        wallpaper = { WallpaperStore.load(app) },
        motion = if (s.backdrop == Backdrop.MOTION && !Performance.light) CoreMotion.path(app) else null,
        live = s.live.takeIf { s.backdrop == Backdrop.LIVE },
        unit = s.tempUnit,
        weather = s.weather,
        place = { if (s.weather) WeatherStore.spot(app) else null },
        sky = { if (s.weather) WeatherStore.recent(app)?.code else null },
    )
}
