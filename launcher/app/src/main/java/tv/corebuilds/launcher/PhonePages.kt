package tv.corebuilds.launcher

import android.graphics.Bitmap
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import io.nayuki.qrcodegen.QrCode
import org.json.JSONArray
import org.json.JSONObject

// Part of [LauncherActivity], which holds the state these pages show and change.

/** Customise › Phone, and Quick settings › Phone. Behind the PIN when Customise is. */
internal fun LauncherActivity.phonePage(): PanelPage {
    val items = if (!PhoneLink.on) listOf(
        PanelItem(getString(R.string.phone_connect), meta = getString(R.string.phone_connect_meta), icon = R.drawable.phone_link) { connectPhone() },
    ) else listOf(
        PanelItem(getString(R.string.phone_show_code), meta = getString(R.string.phone_show_code_meta), icon = R.drawable.phone_link,
            value = if (PhoneLink.joined) getString(R.string.phone_joined) else null) { if (PhoneLink.moved()) connectPhone() else showPhoneCode() },
        PanelItem(getString(R.string.phone_turn_off), meta = getString(R.string.phone_turn_off_meta)) { PhoneLink.stop() },
    )
    return page(getString(R.string.phone_title), items, body = getString(R.string.phone_body) + "\n" + getString(when {
        android.os.Build.VERSION.SDK_INT >= 33 -> if (Bridge.keysOn(this)) R.string.phone_apps_keys else R.string.phone_apps_keys_off
        SelfAdb.trusted(this) -> R.string.phone_apps_adb
        else -> R.string.phone_apps_none
    }))
}

private fun LauncherActivity.connectPhone() {
    runNet {
        val ok = PhoneLink.start(applicationContext)
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            if (panel.isOpen) panel.refresh()
            if (ok) showPhoneCode() else toast(getString(R.string.phone_no_network))
        }
    }
}

/** The code to scan. It goes by itself once a phone has joined. */
internal fun LauncherActivity.showPhoneCode() {
    val dialog = showCode(getString(R.string.phone_title), PhoneLink.link ?: return, getString(R.string.phone_scan))
    dialog.setOnDismissListener { if (phoneCode === dialog) phoneCode = null }
    phoneCode = dialog
}

/** A code for a phone's camera with [about] under it. */
internal fun LauncherActivity.showCode(title: String, link: String, about: String): android.app.Dialog {
    phoneCode?.dismiss()
    val view = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(24), dp(8), dp(24), dp(4))
        addView(ImageView(context).apply {
            setImageBitmap(qrBitmap(link, dp(230)))
            // Pixel for pixel: stretched, some modules come out wider than others.
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = about
        }, LinearLayout.LayoutParams(dp(230), dp(230)))
        addView(text(about, 15f, getColor(R.color.cb_text2), maxLines = 4).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(dp(360), LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
    }
    val dialog = android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(title).setView(view)
        .setPositiveButton(getString(R.string.phone_done), null).create()
    showCut(dialog)
    return dialog
}

/** Black on white with the four-module margin the standard asks for, whole pixels to a module. */
internal fun qrBitmap(text: String, target: Int): Bitmap {
    val qr = QrCode.encodeText(text, QrCode.Ecc.MEDIUM)
    val total = qr.size + 8
    val scale = maxOf(1, target / total)
    val side = total * scale
    val pixels = IntArray(side * side) { i ->
        val x = i % side / scale - 4
        val y = i / side / scale - 4
        if (x in 0 until qr.size && y in 0 until qr.size && qr.getModule(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }
    return Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888).apply { density = Bitmap.DENSITY_NONE }
}

/** The link started, stopped, or a phone joined. */
internal fun LauncherActivity.phoneChanged() {
    if (isDestroyed) return
    if (PhoneLink.joined) phoneCode?.takeIf { it.isShowing }?.let { it.dismiss(); toast(getString(R.string.phone_joined)) }
    if (!PhoneLink.on) phoneCode?.dismiss()
    showPhoneSign()
    if (panel.isOpen) panel.refresh()
}

/** A small phone in the corner of Home for as long as the link is on; Core Keys shows it over other apps. */
private fun LauncherActivity.showPhoneSign() {
    val on = PhoneLink.on
    val now = phoneSign
    if (on == (now != null)) return
    if (now != null) { (now.parent as? android.view.ViewGroup)?.removeView(now); phoneSign = null; return }
    val m = dp(PHONE_SIGN_MARGIN)
    phoneSign = phoneSignView(this).also {
        addContentView(it, FrameLayout.LayoutParams(dp(PHONE_SIGN), dp(PHONE_SIGN), Gravity.BOTTOM or Gravity.RIGHT).apply { setMargins(m, m, m, m) })
    }
}

internal fun phoneSignView(context: android.content.Context): View = ImageView(context).apply {
    setImageResource(R.drawable.phone_link)
    imageTintList = android.content.res.ColorStateList.valueOf(0xFFFFFFFF.toInt())
    background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0x99000000.toInt()) }
    val p = context.dp(6)
    setPadding(p, p, p, p)
    alpha = 0.8f
    contentDescription = context.getString(R.string.phone_joined_sign)
}

internal const val PHONE_SIGN = 28
internal const val PHONE_SIGN_MARGIN = 14

/** Home as the phone may change it. Every change is one Customise could make, and can be undone there. */
internal class PhoneHomeOf(private val a: LauncherActivity) : PhoneHome {
    override fun ready() = LauncherActivity.inFront && a.kidsLock?.isShowing != true && !a.isMoving && !a.isFinishing

    private fun label(key: String) = if (Folders.isFolderKey(key)) Folders.get(a, Folders.idOf(key))?.name else a.apps.firstOrNull { it.packageName == key }?.label

    override fun describe() = JSONObject().apply {
        put("ok", true)
        put("favourites", JSONArray(a.state.favourites.map { JSONObject().put("id", it).put("name", label(it) ?: it) }))
        put("rows", JSONArray(rows().map { k ->
            JSONObject().put("id", k.name).put("name", a.rowName(k)).put("on", a.rowShown(k)).put("fixed", MyRows.isMine(k))
        }))
        put("apps", JSONArray(a.apps.filterNot { Folders.isFolderKey(it.packageName) }.sortedBy { it.label.lowercase() }.map {
            JSONObject().put("id", it.packageName).put("name", it.label).put("favourite", it.packageName in a.state.favourites).put("hidden", it.packageName in a.state.hidden)
        }))
    }

    /** Widgets sit above all the rows and have no place in this order; an empty row of the user's own is not shown. */
    private fun rows() = a.state.settings.rowOrder.filter { it != RowKind.WIDGETS && (!MyRows.isMine(it) || MyRows.get(a, it) != null) }

    override fun order(favourites: List<String>): Boolean {
        val now = a.state.favourites
        // An app that came or went since the phone asked keeps its place at the end, or is left out.
        val next = inOrder(now, favourites)
        if (next != now) a.orderFavourites(next)
        return true
    }

    override fun rows(order: List<String>): Boolean {
        val all = a.state.settings.rowOrder.filter { it != RowKind.WIDGETS }
        val next = inOrder(all.map { it.name }, order).map { n -> all.first { it.name == n } }
        if (next != all) update { it.copy(rowOrder = listOf(RowKind.WIDGETS) + next) }
        return true
    }

    override fun row(id: String, on: Boolean): Boolean {
        when (RowKind.entries.firstOrNull { it.name == id }) {
            RowKind.FAVOURITES -> update { it.copy(showFavourites = on) }
            RowKind.CONTINUE -> update { it.copy(showContinue = on) }
            RowKind.INPUTS -> update { it.copy(showInputs = on) }
            RowKind.RECENT -> update { it.copy(showRecents = on) }
            RowKind.CHANNELS -> update { it.copy(showChannels = on) }
            RowKind.ALL_APPS -> update { it.copy(showAllApps = on) }
            else -> return false
        }
        return true
    }

    override fun favourite(id: String, on: Boolean): Boolean {
        val app = a.apps.firstOrNull { it.packageName == id } ?: return false
        if (on != id in a.state.favourites) a.setFavourite(app, on, announce = false)
        return true
    }

    override fun hide(id: String, hidden: Boolean): Boolean {
        val app = a.apps.firstOrNull { it.packageName == id } ?: return false
        if (hidden != id in a.state.hidden) a.setHidden(app, hidden, announce = false)
        return true
    }

    override fun wallpaper(bitmap: Bitmap): Boolean { a.applyWallpaper(bitmap); return true }

    override fun look(json: String): Boolean = a.applyLook(json)

    private fun update(change: (HomeSettings) -> HomeSettings) = a.updateSettings(undoLabel = a.getString(R.string.phone_title), change = change)

    companion object {
        /** [now] in the order [asked]; what the asker did not know of stays, at the end. */
        fun inOrder(now: List<String>, asked: List<String>): List<String> = asked.distinct().filter { it in now }.let { it + (now - it.toSet()) }
    }
}
