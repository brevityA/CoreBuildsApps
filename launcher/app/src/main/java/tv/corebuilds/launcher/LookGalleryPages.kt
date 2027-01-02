package tv.corebuilds.launcher

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import java.text.DateFormat

// Customise › Look › Look gallery.
// Part of [LauncherActivity], which holds the state these pages show and change.

private const val GALLERY_RETRY_MS = 5_000L
private const val GALLERY_FRESH_MS = 6 * 60 * 60_000L

/** The user's own looks first, then the gallery; focus starts on the gallery. */
internal fun LauncherActivity.galleryPage(): PanelPage {
    if (!panel.crawling) loadGallery()
    val looks = LookGallery.looks
    val kept = if (panel.crawling) emptyList() else LookGallery.kept(this)
    val worn = if (panel.crawling) null else LookGallery.worn(this)
    val items = buildList {
        kept.forEachIndexed { i, k ->
            add(PanelItem(if (k.before.isEmpty()) getString(R.string.gallery_yours) else getString(R.string.gallery_yours_before, k.before),
                meta = getString(R.string.gallery_yours_meta), value = keptAt(k.at),
                icon = R.drawable.set_undo, onFocus = { hideLookPicture() },
                section = if (i == 0) getString(R.string.gallery_section_yours) else null) { wearKept(k) })
        }
        looks?.forEachIndexed { i, look ->
            add(PanelItem(look.name, meta = if (look.by.isEmpty()) null else getString(R.string.gallery_by, look.by), selected = look.id == worn,
                // What is on Home already shows there, live.
                onFocus = { if (look.id == worn) hideLookPicture() else previewLook(look) },
                section = if (i == 0) getString(R.string.gallery_section_looks) else null) { wearLook(look) })
        }
        add(PanelItem(getString(R.string.gallery_share), meta = getString(R.string.gallery_share_meta), kind = ItemKind.NAV, icon = R.drawable.phone_link,
            onFocus = { hideLookPicture() }, section = getString(R.string.gallery_section_share)) { panel.push { shareLookPage() } })
    }
    val start = looks?.indexOfFirst { it.id == worn }?.coerceAtLeast(0) ?: 0
    return page(getString(R.string.gallery_title), items, body = getString(when {
        looks != null -> R.string.gallery_body
        galleryLoading -> R.string.gallery_loading
        else -> R.string.gallery_offline
    })).copy(start = if (looks.isNullOrEmpty()) 0 else kept.size + start)
}

/** The time today, the date before that. */
private fun keptAt(at: Long): String = android.text.format.DateUtils.formatSameDayTime(at, System.currentTimeMillis(), DateFormat.MEDIUM, DateFormat.SHORT).toString()

/** How to send one in. The form is on GitHub, which a TV has no way to fill in: the phone does it. */
internal fun LauncherActivity.shareLookPage(): PanelPage = page(getString(R.string.gallery_share), listOf(
    PanelItem(getString(R.string.gallery_share_save), meta = getString(R.string.gallery_share_save_meta), kind = ItemKind.NAV, icon = R.drawable.phone_link) { panel.push { phonePage() } },
    PanelItem(getString(R.string.gallery_share_form), meta = getString(R.string.gallery_share_form_meta), icon = R.drawable.set_info) {
        showCode(getString(R.string.gallery_share), LookGallery.FORM, getString(R.string.gallery_share_scan))
    },
), body = getString(R.string.gallery_share_body))

private fun LauncherActivity.loadGallery() {
    val now = SystemClock.elapsedRealtime()
    val wait = if (LookGallery.looks == null) GALLERY_RETRY_MS else GALLERY_FRESH_MS
    if (galleryLoading || (galleryAskedAt != 0L && now - galleryAskedAt < wait)) return
    galleryAskedAt = now
    galleryLoading = true
    runNet {
        val loaded = LookGallery.load(applicationContext)
        runOnUiThread {
            galleryLoading = false
            val first = LookGallery.looks == null
            if (loaded != null) LookGallery.looks = loaded
            if (isDestroyed || !panel.isOpen || panel.topTitle() != getString(R.string.gallery_title)) return@runOnUiThread
            // The list coming in moves focus to it; a newer copy of it leaves focus where it is.
            if (first && loaded != null) panel.refresh(galleryPage().start) else panel.refresh()
        }
    }
}

/** Shows [look]'s picture where Home is, shortly after focus settles on it. */
private fun LauncherActivity.previewLook(look: GalleryLook) {
    previewKey = look.id
    panel.postDelayed({
        if (previewKey != look.id || !onGallery()) return@postDelayed
        runNet {
            val picture = LookGallery.preview(applicationContext, look)
            runOnUiThread { if (previewKey == look.id && !isDestroyed && onGallery()) showLookPicture(picture, look.name) }
        }
    }, 220)
}

private fun LauncherActivity.onGallery() = panel.isOpen && panel.topTitle() == getString(R.string.gallery_title)

/** Over Home and under the menu: in the small screen while there is one, else the whole screen. */
private fun LauncherActivity.showLookPicture(picture: android.graphics.Bitmap?, name: String) {
    if (picture == null) { hideLookPicture(); return }
    val root = panel.parent as? ViewGroup ?: return
    val view = lookPicture ?: ImageView(this).apply {
        // Left out of the small screen's scaling: it is placed where that is.
        tag = LauncherActivity.PREVIEW_TAG
        scaleType = ImageView.ScaleType.CENTER_CROP
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        alpha = 0f
        lookPicture = this
        root.addView(this, previewFrame?.let { root.indexOfChild(it) }?.takeIf { it >= 0 } ?: root.indexOfChild(panel))
    }
    val small = previewScreen.takeIf { staged }
    view.layoutParams = if (small == null) FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        else FrameLayout.LayoutParams(small.width().toInt(), small.height().toInt()).apply { leftMargin = small.left.toInt(); topMargin = small.top.toInt() }
    view.setImageBitmap(picture)
    view.animate().alpha(1f).setDuration(Motion.ms(200)).start()
    previewFrame?.picture(getString(R.string.gallery_preview), name)
}

internal fun LauncherActivity.hideLookPicture() {
    // One may still be on its way.
    previewKey = null
    if (lookPicture == null) return
    lookPicture?.let { view -> view.animate().cancel(); (view.parent as? ViewGroup)?.removeView(view); view.setImageDrawable(null) }
    lookPicture = null
    previewFrame?.picture(null, themeLabel(state.settings.theme))
}

/** One press: its wallpaper is fetched, Home as it is now is kept, and then the look goes on. */
private fun LauncherActivity.wearLook(look: GalleryLook) {
    if (wearing) return
    wearing = true
    toast(getString(R.string.gallery_wearing, look.name))
    val light = Performance.light
    runNet {
        val ready = LookGallery.fetch(applicationContext, look, light)
        val kept = ready?.let { LookGallery.place(applicationContext, it) }
        runOnUiThread {
            wearing = false
            if (ready == null || kept == null) {
                if (!isDestroyed) toast(getString(R.string.gallery_failed, look.name))
                return@runOnUiThread
            }
            if (isDestroyed) { lookAbandoned(kept); return@runOnUiThread }
            changeLook(look.name, kept) { LookGallery.put(applicationContext, ready) }
            toast(getString(R.string.gallery_worn, look.name))
        }
    }
}

/** One of the user's own looks back on, picture and all. */
private fun LauncherActivity.wearKept(look: KeptLook) {
    if (wearing) return
    wearing = true
    runNet {
        val kept = LookGallery.keep(applicationContext, "")
        val ok = kept != null && LookGallery.pictures(applicationContext, look.id)
        runOnUiThread {
            wearing = false
            if (!ok) {
                if (!isDestroyed) toast(getString(R.string.gallery_failed, getString(R.string.gallery_yours)))
                return@runOnUiThread
            }
            if (isDestroyed) { lookAbandoned(kept!!); return@runOnUiThread }
            changeLook(getString(R.string.gallery_yours), kept!!) { LookGallery.restore(applicationContext, look.id) }
            toast(getString(R.string.gallery_yours_on))
        }
    }
}

/** Home was closed meanwhile, and a new one may hold the settings as they were: its picture goes back to match them. */
private fun LauncherActivity.lookAbandoned(kept: String) {
    val context = applicationContext
    Thread { LookGallery.pictures(context, kept) }.start()
}

/** Runs [write], which changes Home's look settings on disk, as one step for Undo, and draws Home from them. */
private fun LauncherActivity.changeLook(name: String, kept: String, write: () -> Unit) {
    val before = SettingsSnapshot.take(applicationContext, LauncherActivity.UNDO_FILES)
    write()
    // The step knows which kept look holds its picture.
    undo.record(before + (LookGallery.UNDO_KEY to mapOf("kept" to kept)), SettingsSnapshot.take(applicationContext, LauncherActivity.UNDO_FILES), name)
    hideLookPicture()
    lookDrawn()
    // A row for the look kept may have come in above: focus goes with the look put on, before a rebuild of Home notes where it was.
    if (onGallery()) panel.refresh(if (LookGallery.worn(this) == null) 0 else galleryPage().start)
    settingsRewritten()
}

/** Undo's half of it: the picture that went with the settings it has just put back. */
internal fun LauncherActivity.lookPictureBack(id: String) = runLocal {
    if (LookGallery.pictures(applicationContext, id)) runOnUiThread { LookGallery.chooser(applicationContext, id); if (!isDestroyed) { lookDrawn(); applySettings(state.settings) } }
}

/** The wallpaper and loop files have changed: forget what is on screen and read them again. */
private fun LauncherActivity.lookDrawn() {
    backdrop.preview = null
    lastSlideAt = System.currentTimeMillis()
    accentSource = null
    motion.play(null)
    loadWallpaper()
}
