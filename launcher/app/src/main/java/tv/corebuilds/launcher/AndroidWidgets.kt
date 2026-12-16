package tv.corebuilds.launcher

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout

/**
 * Other apps' Android widgets on Home, on a layer of their own over the background: each in a
 * corner (or the centre) at one of three sizes. They are for glancing: the remote never lands
 * on them. Adding one asks Android's own "Allow Core to create widgets?" the first time.
 */
internal object AndroidWidgets {
    private const val PREFS = "android_widgets"
    private const val KEY = "placed"
    const val HOST_ID = 0xC0DE

    enum class Place { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT, CENTRE }
    enum class Size { SMALL, MEDIUM, LARGE }

    data class Placed(val id: Int, val place: Place, val size: Size)

    fun host(context: Context) = AppWidgetHost(context.applicationContext, HOST_ID)

    fun providers(context: Context): List<AppWidgetProviderInfo> = try {
        AppWidgetManager.getInstance(context).installedProviders
            .filter { it.provider.packageName != context.packageName }
            .sortedBy { it.loadLabel(context.packageManager).lowercase() }
    } catch (_: RuntimeException) { emptyList() }

    fun info(context: Context, id: Int): AppWidgetProviderInfo? = try {
        AppWidgetManager.getInstance(context).getAppWidgetInfo(id)
    } catch (_: RuntimeException) { null }

    fun placed(context: Context): List<Placed> = parse(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty())

    fun save(context: Context, list: List<Placed>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, stored(list)).apply()
    }

    /** "12:TOP_LEFT:SMALL,13:CENTRE:LARGE"; unknown or broken parts dropped. */
    internal fun parse(s: String): List<Placed> = s.split(',').mapNotNull { part ->
        val f = part.split(':')
        if (f.size != 3) return@mapNotNull null
        val id = f[0].toIntOrNull() ?: return@mapNotNull null
        val place = Place.entries.firstOrNull { it.name == f[1] } ?: return@mapNotNull null
        val size = Size.entries.firstOrNull { it.name == f[2] } ?: return@mapNotNull null
        Placed(id, place, size)
    }.distinctBy { it.id }

    internal fun stored(list: List<Placed>) = list.joinToString(",") { "${it.id}:${it.place.name}:${it.size.name}" }

    /** The widget's width as a share of the screen's. */
    internal fun widthShare(size: Size) = when (size) { Size.SMALL -> 0.22f; Size.MEDIUM -> 0.32f; Size.LARGE -> 0.46f }

    fun gravity(place: Place) = when (place) {
        Place.TOP_LEFT -> Gravity.TOP or Gravity.START
        Place.TOP_RIGHT -> Gravity.TOP or Gravity.END
        Place.BOTTOM_LEFT -> Gravity.BOTTOM or Gravity.START
        Place.BOTTOM_RIGHT -> Gravity.BOTTOM or Gravity.END
        Place.CENTRE -> Gravity.CENTER
    }
}

/** The layer the Android widgets sit on: rebuilt whenever the list or a placement changes. */
internal class AndroidWidgetLayer(context: Context, private val host: AppWidgetHost) : FrameLayout(context) {
    init {
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        isFocusable = false
        clipChildren = false
    }

    fun show(list: List<AndroidWidgets.Placed>, screenWidth: Int) {
        removeAllViews()
        val margin = context.dp(48)
        for (p in list) {
            val info = AndroidWidgets.info(context, p.id) ?: continue
            val view = try { host.createView(context.applicationContext, p.id, info) } catch (_: RuntimeException) { continue }
            val w = (screenWidth * AndroidWidgets.widthShare(p.size)).toInt()
            val ratio = if (info.minWidth > 0 && info.minHeight > 0) info.minHeight.toFloat() / info.minWidth else 0.5f
            val h = (w * ratio.coerceIn(0.25f, 1.2f)).toInt()
            addView(view, LayoutParams(w, h, AndroidWidgets.gravity(p.place)).apply {
                setMargins(margin, context.dp(110), margin, context.dp(60))
            })
        }
        visibility = if (childCount == 0) GONE else VISIBLE
    }
}
