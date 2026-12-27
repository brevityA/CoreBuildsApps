package tv.corebuilds.eq.apply

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import tv.corebuilds.eq.export.ProfileStore

/**
 * Brings correction back after a reboot or an app update, if it was on.
 *
 * Session broadcasts are not received here: [EqService] registers for those
 * itself, because implicit broadcasts no longer reach manifest receivers.
 * Android 15 forbids starting a media-playback service from BOOT_COMPLETED, so
 * [EqService] falls back to the special-use type there. If a start is still refused, the refusal is recorded for Home, and [RestartReminder]
 * says that opening Core EQ turns correction back on.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val store = ProfileStore(context)
        if (!store.correctionEnabled) return
        val refused = EqService.enable(context)
        if (refused != null) {
            Log.w("CoreEqBoot", refused)
            RestartReminder.show(context)
            store.setStatus("Correction did not restart after the TV started ($refused). It resumes as soon as you open Core EQ.", isError = true)
        }
    }
}
