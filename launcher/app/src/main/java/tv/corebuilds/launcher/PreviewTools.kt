package tv.corebuilds.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/**
 * The settings each Customise page owns, so the first page can mark the pages set away from
 * Core's defaults and each page can put only its own settings back. Favourites, app order,
 * widgets and the weather location are the user's own content, never reset from here.
 */
internal enum class SettingsGroup {
    LOOK, BACKGROUND, LAYOUT, TOP_BAR;

    fun reset(s: HomeSettings): HomeSettings {
        val d = HomeSettings()
        return when (this) {
            LOOK -> s.copy(theme = d.theme, accent = d.accent, style = d.style, cardSize = d.cardSize, showNames = d.showNames,
                cardOpacity = d.cardOpacity, iconPlate = d.iconPlate, bootIntro = d.bootIntro, hubLook = d.hubLook)
            BACKGROUND -> s.copy(artwork = d.artwork, backdrop = d.backdrop, dim = d.dim, wallBlur = d.wallBlur, slideshow = d.slideshow)
            LAYOUT -> s.copy(rowsTop = d.rowsTop, sideMargin = d.sideMargin, showHeadline = d.showHeadline, showHints = d.showHints,
                livePreview = d.livePreview, rowSpacing = d.rowSpacing, rowsPlace = d.rowsPlace, rowsAlign = d.rowsAlign,
                scrollMode = d.scrollMode, rowsAbove = d.rowsAbove, edgeFade = d.edgeFade, fadeBottom = d.fadeBottom,
                allAppsGrid = d.allAppsGrid, gridPanel = d.gridPanel, rowGaps = d.rowGaps)
            TOP_BAR -> s.copy(showClock = d.showClock, showSearch = d.showSearch, glance = d.glance, clockStyle = d.clockStyle,
                weatherPlace = d.weatherPlace, tempUnit = d.tempUnit, weather = d.weather, nowPlaying = d.nowPlaying,
                statusNetwork = d.statusNetwork, statusBluetooth = d.statusBluetooth, topBarPlace = d.topBarPlace)
        }
    }

    fun changed(s: HomeSettings) = reset(s) != s
}

/** What part of the live preview a Customise page is about. */
internal enum class Spot { TOP_BAR, BACKGROUND, ROWS, WIDGETS }

/**
 * Over the live preview: everything but [hole] dims, and [hole] gets an accent outline, so a page
 * about the top bar shows you the top bar. A null hole dims nothing.
 */
internal class PreviewSpot(context: Context) : View(context) {
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x8C05080B.toInt() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = context.dp(2).toFloat() }
    private val path = Path()
    private val radius = context.dp(8).toFloat()
    private val shown = RectF()
    /** The preview's own rectangle and the part to light, both in this view's coordinates. */
    var frame: RectF? = null
    var hole: RectF? = null
        set(value) { field = value; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val f = frame ?: return
        // A layer that runs to the screen's edge (the rows) is outlined only where it shows.
        val h = shown.apply { set(hole ?: return); if (!intersect(f.left + ring.strokeWidth, f.top + ring.strokeWidth, f.right - ring.strokeWidth, f.bottom - ring.strokeWidth)) return }
        path.reset()
        path.fillType = Path.FillType.EVEN_ODD
        path.addRect(f, Path.Direction.CW)
        path.addRoundRect(h, radius, radius, Path.Direction.CW)
        canvas.drawPath(path, shade)
        ring.color = Accent.primary
        canvas.drawRoundRect(h, radius, radius, ring)
    }
}
