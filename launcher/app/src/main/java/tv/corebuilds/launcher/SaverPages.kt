package tv.corebuilds.launcher

import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout

/** Customise › Background › Screensaver. */
internal fun LauncherActivity.saverPage(): PanelPage {
    val look = state.settings.saver
    val d = SaverLook()
    fun set(change: (SaverLook) -> SaverLook) {
        updateSettings { it.copy(saver = change(it.saver)) }
        saver.arm()
        saverPreview?.start(state.settings.saver, saverSource(), still = true)
    }
    val never = { m: Int -> if (m == 0) getString(R.string.saver_never) else saverMinutes(m) }
    val items = buildList {
        add(cycle(getString(R.string.saver_show), SaverShow.entries, look.show, ::saverShowLabel, default = d.show) { v -> set { it.copy(show = v) } })
        if (look.show == SaverShow.SHOWS) add(cycle(getString(R.string.saver_change), SaverLook.CHANGE, look.change, ::saverMinutes, default = d.change) { v -> set { it.copy(change = v) } })
        add(cycle(getString(R.string.saver_clock), SaverClock.entries, look.clock, { getString(when (it) {
            SaverClock.LARGE -> R.string.saver_clock_large
            SaverClock.SMALL -> R.string.saver_clock_small
            SaverClock.OFF -> R.string.value_off
        }) }, default = d.clock) { v -> set { it.copy(clock = v) } })
        if (look.clock != SaverClock.OFF && state.settings.weather)
            add(toggle(getString(R.string.saver_weather), look.weather, default = d.weather) { v -> set { it.copy(weather = v) } })
        add(cycle(getString(R.string.saver_start), SaverLook.START, look.start, ::saverStartLabel, getString(R.string.saver_start_meta), default = d.start) { v -> set { it.copy(start = v) } })
        add(PanelItem(getString(R.string.saver_preview), meta = getString(R.string.saver_preview_meta)) { saver.start(preview = true) })
        add(toggle(getString(R.string.saver_protect), look.protect, getString(R.string.saver_protect_meta), default = d.protect) { v -> set { it.copy(protect = v) } }
            .copy(section = getString(R.string.saver_section_oled)))
        if (look.protect) {
            add(cycle(getString(R.string.saver_dim), SaverLook.DIM, look.dim, never, default = d.dim) { v -> set { it.copy(dim = v) } })
            add(cycle(getString(R.string.saver_black), SaverLook.BLACK, look.black, never, getString(R.string.saver_black_meta), default = d.black) { v -> set { it.copy(black = v) } })
            add(cycle(getString(R.string.saver_off), SaverLook.OFF, look.off, never, getString(R.string.saver_off_meta), default = d.off) { v -> set { it.copy(off = v) } })
        }
        add(screensaverItem().copy(section = getString(R.string.saver_section_apps)))
    }
    return page(getString(R.string.dream_setting), items, body = getString(R.string.saver_body))
}

internal fun LauncherActivity.saverMinutes(m: Int): String = resources.getQuantityString(R.plurals.minutes, m, m)
internal fun LauncherActivity.saverStartLabel(m: Int): String = if (m == 0) getString(R.string.value_off) else saverMinutes(m)

/** Home's own shows, as Continue watching has them now. */
internal fun LauncherActivity.saverSource(): SaverSource {
    val shows = watchingShown
    return saverSource(state.settings) { shows }
}

/** The small screen in Customise shows the screensaver itself while its page is open. */
internal fun LauncherActivity.saverPreview(on: Boolean) {
    val screen = previewScreen
    val frame = previewFrame
    if (!on || screen == null || frame == null || !staged) {
        saverPreview?.let { v -> v.stop(); (v.parent as? ViewGroup)?.removeView(v) }
        saverPreview = null
        return
    }
    if (saverPreview != null) return
    val root = frame.parent as? ViewGroup ?: return
    saverPreview = SaverView(this).also { v ->
        v.tag = LauncherActivity.PREVIEW_TAG
        v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        root.addView(v, root.indexOfChild(frame), FrameLayout.LayoutParams(screen.width().toInt(), screen.height().toInt()).apply {
            leftMargin = screen.left.toInt(); topMargin = screen.top.toInt()
        })
        v.start(state.settings.saver, saverSource(), still = true)
    }
}

internal fun LauncherActivity.saverShowLabel(show: SaverShow) = getString(when (show) {
    SaverShow.SHOWS -> R.string.saver_show_shows
    SaverShow.BACKGROUND -> R.string.saver_show_background
    SaverShow.DAY -> R.string.saver_show_day
    SaverShow.RAIN -> R.string.saver_show_rain
    SaverShow.FLOW -> R.string.saver_show_flow
    SaverShow.HONEYCOMB -> R.string.setting_honeycomb
    SaverShow.DOTS -> R.string.saver_show_dots
    SaverShow.GLOW -> R.string.saver_show_glow
    SaverShow.BLACK -> R.string.saver_show_black
})

/** Customise › Background › Moving background: which animation plays behind Home. */
internal fun LauncherActivity.movingPage(): PanelPage {
    live.showOff()
    return choicePage(
    getString(R.string.moving_choose),
    LiveView.CHOICES.map { show ->
        PanelItem(saverShowLabel(show), meta = when {
            show == SaverShow.DAY -> getString(R.string.moving_day_meta)
            show == SaverShow.RAIN -> getString(R.string.moving_rain_meta)
            else -> null
        }, selected = state.settings.backdrop == Backdrop.LIVE && state.settings.live == show) {
            updateSettings { it.copy(backdrop = Backdrop.LIVE, live = show) }
            live.showOff()
            if (Performance.light) toast(getString(R.string.moving_light))
        }
    },
    )
}
