package tv.corebuilds.iconpack

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.core.content.ContextCompat

/**
 * The launcher-facing "pick one icon" contract.
 *
 * When a launcher lets a user override a single app's icon, it does not read
 * our appfilter — it starts this app with a pick action and waits for an
 * activity result. Projectivy's per-app "choose icon" browser is exactly this
 * path, so without it the pack can only be applied wholesale.
 *
 * The contract is the ADW icon-pack one that every launcher still implements
 * (see docs/PICKER.md). The EXTRA_SHORTCUT_* constants are deprecated as of
 * API 26 but remain what launchers actually send and expect back, so they are
 * used deliberately here.
 */
object IconPicker {

    private val PICK_ACTIONS = setOf(
        "org.adw.launcher.icons.ACTION_PICK_ICON",
        "com.spocky.projengmenu.icons.ACTION_PICK_ICON",
        "ch.deletescape.lawnchair.PICK_ICON",
        "net.oneplus.launcher.icons.ACTION_PICK_ICON",
        "com.phonemetra.turbo.launcher.icons.ACTION_PICK_ICON",
    )

    private const val EXTRA_RESOURCE_MODE =
        "org.adw.launcher.icons.ACTION_PICK_ICON_RESOURCE"

    fun isPickRequest(intent: Intent?): Boolean =
        intent?.action != null && intent.action in PICK_ACTIONS

    fun deliver(activity: Activity, drawableName: String): Boolean {
        val resId = activity.resources.getIdentifier(
            drawableName, "drawable", activity.packageName)
        if (resId == 0) return false

        val result = Intent()
        // Projectivy and ADW both accept EXTRA_SHORTCUT_ICON_RESOURCE.
        // Some older pickers only read the bitmap extra. Send both so a
        // launcher that ignores one still gets a usable icon.
        result.putExtra(
            Intent.EXTRA_SHORTCUT_ICON_RESOURCE,
            Intent.ShortcutIconResource.fromContext(activity, resId))
        val bitmap = rasterise(activity, resId)
        if (bitmap != null) {
            result.putExtra(Intent.EXTRA_SHORTCUT_ICON, bitmap)
            result.putExtra("icon", bitmap)
        }

        activity.setResult(Activity.RESULT_OK, result)
        activity.finish()
        return true
    }

    fun cancel(activity: Activity) =
        activity.setResult(Activity.RESULT_CANCELED)

    /**
     * The bitmap extra, scaled to fit [RESULT_BITMAP_PIXELS]. The result goes
     * back to the launcher inline in one binder transaction with the bitmap in
     * it twice, so full-size art cannot travel: a 512px glyph made a
     * 2,098,048-byte result, Android threw TransactionTooLargeException from
     * finish() and the pack crashed on every glyph pick.
     */
    private fun rasterise(activity: Activity, resId: Int): Bitmap? {
        val d: Drawable = ContextCompat.getDrawable(activity, resId)
            ?: return null
        var w = d.intrinsicWidth.takeIf { it > 0 } ?: FALLBACK_PX
        var h = d.intrinsicHeight.takeIf { it > 0 } ?: FALLBACK_PX
        val pixels = w.toLong() * h
        if (pixels > RESULT_BITMAP_PIXELS) {
            val scale = Math.sqrt(RESULT_BITMAP_PIXELS.toDouble() / pixels)
            w = maxOf(1, (w * scale).toInt())
            h = maxOf(1, (h * scale).toInt())
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        d.setBounds(0, 0, canvas.width, canvas.height)
        d.draw(canvas)
        return bmp
    }

    private const val FALLBACK_PX = 192

    /**
     * A 256x144 banner or a 192x192 glyph: 147 KB a copy, about 295 KB for
     * both. Kept equal to GlyphsPickerActivity.RESULT_BITMAP_PIXELS by tests.
     */
    const val RESULT_BITMAP_PIXELS = 256 * 144
}
