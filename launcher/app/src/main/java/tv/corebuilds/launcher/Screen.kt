package tv.corebuilds.launcher

import android.content.Context
import android.content.res.Configuration
import android.graphics.Point
import android.os.Build
import android.view.WindowManager
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Makes the launcher lay out the same on any output. Its whole design is
 * drawn for a 960 x 540dp canvas (a 1080p TV at xhdpi). Here the density is
 * worked out from the screen's real pixels, so the canvas fills a 720p,
 * 1080p or 4K screen whatever density the TV maker chose: the same layout,
 * drawn sharp at native resolution. A screen of another shape keeps the
 * whole canvas on it and gains room on the long side.
 */
internal object Screen {
    const val DESIGN_W = 960f
    const val DESIGN_H = 540f

    /** The screen's real size in pixels, landscape. */
    private fun pixels(context: Context): Pair<Int, Int> {
        val windows = context.getSystemService(WindowManager::class.java)
        val size = if (Build.VERSION.SDK_INT >= 30) windows?.maximumWindowMetrics?.bounds?.let { Point(it.width(), it.height()) }
        else @Suppress("DEPRECATION") windows?.defaultDisplay?.let { d -> Point().also(d::getRealSize) }
        val w = size?.x?.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels
        val h = size?.y?.takeIf { it > 0 } ?: context.resources.displayMetrics.heightPixels
        return maxOf(w, h) to min(w, h)
    }

    /** Pixels per dp so the design canvas just fits this screen. */
    fun density(context: Context): Float {
        val (w, h) = pixels(context)
        return min(w / DESIGN_W, h / DESIGN_H).coerceAtLeast(0.5f)
    }

    /** Only the size fields: everything else follows the system. */
    fun override(context: Context): Configuration {
        val d = density(context)
        val (w, h) = pixels(context)
        // Customise → Text → Text size, on top of the system's own font size.
        val scale = context.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE)
            .getInt(StyleSettings.KEY_TEXT_SCALE, 100).coerceIn(StyleSettings.TEXT_MIN, StyleSettings.TEXT_MAX) / 100f
        return Configuration().apply {
            fontScale = context.resources.configuration.fontScale * scale
            densityDpi = (d * 160).roundToInt()
            screenWidthDp = (w / d).toInt()
            screenHeightDp = (h / d).toInt()
            smallestScreenWidthDp = min(screenWidthDp, screenHeightDp)
        }
    }

    /** A context for views drawn outside the launcher's activity (the Quick settings overlay). */
    fun fit(context: Context): Context {
        val config = Configuration(context.resources.configuration).apply { updateFrom(override(context)) }
        return context.createConfigurationContext(config)
    }

    /** True when [context]'s density no longer matches the screen (the output changed). */
    fun stale(context: Context): Boolean =
        context.resources.configuration.densityDpi != (density(context) * 160).roundToInt()

    /** The text scale the activity was built with, to tell when Text size changed. */
    fun fontScale(context: Context): Float = context.resources.configuration.fontScale
}
