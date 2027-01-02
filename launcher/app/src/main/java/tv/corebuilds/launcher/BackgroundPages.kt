package tv.corebuilds.launcher

import java.util.concurrent.RejectedExecutionException

// Customise: wallpaper and Core Motion.
// Part of [LauncherActivity], which holds the state these pages show and change.

// ---------------------------------------------------------------- wallpaper

internal fun LauncherActivity.runNet(work: () -> Unit) {
    try { netLoader.execute { quietly(work) } } catch (_: RejectedExecutionException) { }
}

internal fun LauncherActivity.runLocal(work: () -> Unit) {
    try { localLoader.execute { quietly(work) } } catch (_: RejectedExecutionException) { }
}

/** A job behind Home's back that fails is written to the log: it is no reason to close Home. */
internal fun quietly(work: () -> Unit) {
    try { work() } catch (e: Exception) { android.util.Log.w("CoreHome", "a background job failed", e) }
}

// ---------------------------------------------------------------- core motion

internal fun LauncherActivity.motionPage(): PanelPage {
    if (!panel.crawling) backdrop.preview = null
    val list = motionCatalog
    if (list == null && !motionLoading && !panel.crawling) {
        motionLoading = true
        runNet {
            val loaded = CoreMotion.catalog(applicationContext)
            runOnUiThread {
                motionLoading = false
                motionCatalog = loaded
                if (!isDestroyed && panel.isOpen) panel.refresh(0)
            }
        }
    }
    val current = CoreMotion.currentKey(this)
    val items = buildList {
        if (CoreMotion.has(this@motionPage)) add(PanelItem(getString(R.string.motion_current), selected = state.settings.backdrop == Backdrop.MOTION) {
            updateSettings { it.copy(backdrop = Backdrop.MOTION) }
        })
        list.orEmpty().forEach { loop ->
            add(PanelItem(loop.title, meta = loop.group, selected = loop.key == current && state.settings.backdrop == Backdrop.MOTION,
                onFocus = { previewLoop(loop) }) {
                toast(getString(R.string.motion_downloading))
                runNet {
                    val ok = CoreMotion.download(applicationContext, loop)
                    runOnUiThread {
                        if (isDestroyed) return@runOnUiThread
                        if (!ok) { toast(getString(R.string.wallpaper_failed)); return@runOnUiThread }
                        backdrop.preview = null
                        motion.play(null)
                        accentSource = null
                        updateSettings { it.copy(backdrop = Backdrop.MOTION) }
                        motion.play(CoreMotion.path(this@motionPage))
                        toast(getString(R.string.motion_set))
                        if (panel.isOpen) panel.refresh()
                    }
                }
            })
        }
    }
    return PanelPage(
        eyebrow = getString(R.string.background_title).uppercase(java.util.Locale.getDefault()),
        title = getString(R.string.motion_title),
        body = getString(R.string.motion_body),
        items = items,
        empty = getString(if (list == null) R.string.wallpaper_loading else R.string.wallpaper_offline),
    )
}

internal fun LauncherActivity.previewLoop(loop: MotionLoop) {
    previewKey = loop.key
    backdrop.postDelayed({
        if (previewKey != loop.key || !panel.isOpen) return@postDelayed
        runNet {
            val bitmap = CoreMotion.thumb(applicationContext, loop)
            runOnUiThread { if (previewKey == loop.key && panel.isOpen) backdrop.preview = bitmap }
        }
    }, 220)
}

/** Shows [wall]'s thumbnail behind the panel shortly after focus settles on it. */
internal fun LauncherActivity.previewWall(wall: CoreWallpaper) {
    previewKey = wall.key
    backdrop.postDelayed({
        if (previewKey != wall.key || !panel.isOpen) return@postDelayed
        runNet {
            val bitmap = WallpaperStore.thumb(applicationContext, wall)
            runOnUiThread { if (previewKey == wall.key && panel.isOpen) backdrop.preview = bitmap }
        }
    }, 220)
}
