package tv.corebuilds.launcher

import android.view.View

// Customise › Profiles.
// Part of [LauncherActivity], which holds the state these pages show and change.

/** The top bar's profile button: shown while there are two or more profiles, in the worn one's colour. */
internal fun LauncherActivity.updateProfileButton() {
    if (!profileButtonReady) return
    val p = Profiles.active(this)
    val shown = p != null && Profiles.shown(this)
    profileButton.visibility = if (shown) View.VISIBLE else View.GONE
    if (shown && p != null) profileButton.show(p.initial, p.colour, getString(R.string.profile_button_description, p.name))
}

internal fun LauncherActivity.profilesValue(): String {
    val all = Profiles.list(this)
    return if (all.size < 2) getString(R.string.value_off) else Profiles.active(this)?.name.orEmpty()
}

/** The profile button: who is watching. */
internal fun LauncherActivity.openProfiles() {
    if (quick.isOpen) quick.close()
    openPanel { profileSwitchPage() }
}

internal fun LauncherActivity.profileSwitchPage(): PanelPage {
    val active = Profiles.active(this)
    val items = Profiles.list(this).map { p ->
        PanelItem(p.name, selected = p.id == active?.id,
            meta = when { p.id == active?.id -> getString(R.string.profile_in_use); p.hasPin -> getString(R.string.profile_meta_pin); else -> null }) {
            if (p.id == active?.id) panel.close() else switchProfile(p)
        }
    } + PanelItem(getString(R.string.profiles_manage), kind = ItemKind.NAV, icon = R.drawable.set_profiles) { withPin { panel.push { profilesPage() } } }
    return page(getString(R.string.profiles_switch_title), items)
}

/** Customise › Profiles. */
internal fun LauncherActivity.profilesPage(): PanelPage {
    val all = Profiles.list(this)
    val active = Profiles.active(this)
    val items = buildList {
        all.forEach { p ->
            add(PanelItem(p.name, value = if (p.id == active?.id) getString(R.string.profile_in_use) else null,
                // Someone else's profile with a PIN opens only with it: its PIN cannot be taken off from outside.
                meta = if (p.hasPin) getString(R.string.profile_meta_pin) else null, kind = ItemKind.NAV) {
                withProfilePin(p, skip = p.id == active?.id) { panel.push { profilePage(p.id) } }
            })
        }
        if (all.size < Profiles.MAX) {
            add(PanelItem(getString(R.string.profiles_add), meta = getString(R.string.profiles_add_meta, Profiles.MAX), icon = R.drawable.set_profiles) {
                askRowName(null, R.string.profile_name_new, R.string.profile_name_rename, R.string.profile_name_hint, R.string.profile_name_default) { name ->
                    panel.push { profileStartPage(name) }
                }
            })
        } else add(PanelItem(getString(R.string.profiles_add), meta = getString(R.string.profiles_full, Profiles.MAX)) { toast(getString(R.string.profiles_full, Profiles.MAX)) })
        undoItem()?.let(::add)
    }
    return page(getString(R.string.profiles_title), items, body = getString(R.string.profiles_body))
}

/** A new profile's first set-up: a copy of the one in use, or Core's defaults. */
internal fun LauncherActivity.profileStartPage(name: String): PanelPage {
    val current = Profiles.active(this)?.name ?: getString(R.string.profile_first_name)
    fun make(copy: Boolean) {
        relabel = getString(R.string.profiles_add)
        val p = Profiles.add(applicationContext, name, copy, getString(R.string.profile_first_name))
        panel.back()
        if (p == null) toast(getString(R.string.profiles_full, Profiles.MAX)) else toast(getString(R.string.profile_added, p.name))
        updateProfileButton()
        panel.refresh()
    }
    return page(getString(R.string.profile_start_title), listOf(
        PanelItem(getString(R.string.profile_start_copy, current), meta = getString(R.string.profile_start_copy_meta)) { make(true) },
        PanelItem(getString(R.string.profile_start_fresh), meta = getString(R.string.profile_start_fresh_meta)) { make(false) },
    ))
}

internal fun LauncherActivity.profilePage(id: String): PanelPage {
    val p = Profiles.list(this).firstOrNull { it.id == id } ?: return page(getString(R.string.profiles_title), emptyList())
    val inUse = Profiles.active(this)?.id == id
    val colourAt = Profiles.COLOURS.indexOf(p.colour).coerceAtLeast(0)
    val items = buildList {
        if (!inUse) add(PanelItem(getString(R.string.profile_switch, p.name)) { switchProfile(p) })
        add(PanelItem(getString(R.string.profile_name), value = p.name) {
            askRowName(p.name, R.string.profile_name_new, R.string.profile_name_rename, R.string.profile_name_hint, R.string.profile_name_default) { name ->
                Profiles.rename(applicationContext, id, name); updateProfileButton(); panel.refresh()
            }
        })
        add(PanelItem(getString(R.string.profile_colour), value = "${colourAt + 1} / ${Profiles.COLOURS.size}", kind = ItemKind.CYCLE,
            level = colourAt.toFloat(), steps = Profiles.COLOURS.size,
            onDirection = { d ->
                if (d != View.FOCUS_LEFT && d != View.FOCUS_RIGHT) false else {
                    val n = Profiles.COLOURS.size
                    Profiles.setColour(applicationContext, id, Profiles.COLOURS[(colourAt + if (d == View.FOCUS_RIGHT) 1 else n - 1) % n])
                    updateProfileButton(); panel.refresh(); true
                }
            }) {
            Profiles.setColour(applicationContext, id, Profiles.COLOURS[(colourAt + 1) % Profiles.COLOURS.size]); updateProfileButton(); panel.refresh()
        })
        if (p.hasPin) {
            add(PanelItem(getString(R.string.profile_pin_change)) { askProfilePin(p) })
            add(PanelItem(getString(R.string.profile_pin_remove)) {
                Profiles.setPin(applicationContext, id, null); toast(getString(R.string.profile_pin_removed, p.name)); panel.refresh()
            })
        } else add(PanelItem(getString(R.string.profile_pin_set), meta = getString(R.string.profile_pin_set_meta)) { askProfilePin(p) })
        add(PanelItem(getString(R.string.profile_delete), meta = getString(if (inUse) R.string.profile_delete_in_use else R.string.profile_delete_meta)) {
            if (inUse) toast(getString(R.string.profile_delete_in_use))
            else confirmProfileDelete(p)
        })
        undoItem()?.let(::add)
    }
    return page(p.name, items)
}

internal fun LauncherActivity.askProfilePin(p: Profiles.Profile) {
    askNewPin(keep = { pin -> recorded(getString(R.string.profile_pin_set)) { Profiles.setPin(applicationContext, p.id, pin) } }) {
        toast(getString(R.string.profile_pin_set_done, p.name)); panel.refresh()
    }
}

internal fun LauncherActivity.confirmProfileDelete(p: Profiles.Profile) {
    val dialog = android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle(getString(R.string.profile_delete_confirm, p.name))
        .setMessage(R.string.profile_delete_meta)
        .setPositiveButton(R.string.profile_delete) { _, _ ->
            var gone = false
            recorded(getString(R.string.profile_delete)) { gone = Profiles.remove(applicationContext, p.id) }
            if (gone) { toast(getString(R.string.profile_deleted, p.name)); updateProfileButton(); panel.back() }
        }
        .setNegativeButton(android.R.string.cancel, null)
        .create()
    showCut(dialog)
}

/** [then], after [p]'s own PIN; five wrong in a row wait 30 seconds, as the PIN lock does. */
internal fun LauncherActivity.withProfilePin(p: Profiles.Profile, skip: Boolean = false, then: () -> Unit) {
    if (skip || !p.hasPin) { then(); return }
    // Settings search never asks for a PIN: it stops at a locked profile.
    if (panel.crawling) throw SidePanel.CrawlStop
    Profiles.waitMs(this, p.id).takeIf { it > 0 }?.let { toast(getString(R.string.lock_wait, ((it + 999) / 1000).toInt())); return }
    pinDialog(getString(R.string.lock_enter_title), getString(R.string.profile_pin_ask, p.name)) { pin, dialog, field ->
        when {
            Profiles.checkPin(applicationContext, p.id, pin) -> { dialog.dismiss(); then() }
            Profiles.waitMs(this, p.id) > 0 -> { dialog.dismiss(); toast(getString(R.string.lock_wait, 30)) }
            else -> { field.setText(""); toast(getString(R.string.lock_wrong)) }
        }
    }
}

/** Wears [p], after its PIN when it has one. Undo starts over: its steps were the other profile's. */
internal fun LauncherActivity.switchProfile(p: Profiles.Profile) {
    if (panel.crawling) throw SidePanel.CrawlStop
    fun go() {
        if (!Profiles.switchTo(applicationContext, p.id)) return
        undo.clear()
        panel.close()
        settingsRewritten()
        KidsLimits.start(applicationContext)
        toast(getString(R.string.profile_switched, p.name))
        // Home was rebuilt under the panel: focus goes back to the button that switched.
        ticker.post { if (profileButton.visibility == View.VISIBLE) profileButton.requestFocus() }
    }
    when {
        p.hasPin -> withProfilePin(p) { go() }
        // Out of a profile with kids' limits, into one that may have none.
        KidsLimits.on(this) && !AppLock.unlocked -> askPin(message = getString(R.string.kids_pin)) { go() }
        else -> go()
    }
}
