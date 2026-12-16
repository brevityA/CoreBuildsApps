package tv.corebuilds.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * After a restart: if Android switched Core Keys off, switch it back on now, not only
 * when Core is next opened. On Google TV, Core Keys is what makes Home open Core, so
 * without this a TV that lost it would sit on its own Home until Core was opened by hand.
 * Same rules as on resume ([Bridge.restoreKeys]): only with the permission granted,
 * "Keep Core Keys on" left on, and a service that was on before.
 */
class BootRepair : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        CoreRefresh.schedule(context)
        val keys = Bridge.keys(context)
        val restored = Bridge.restoreKeys(context)
        // Off and staying off: say so, so the TV owner is not left on the stock Home wondering why.
        val told = keys == Bridge.Keys.STOPPED && !restored && RepairNotice.post(context)
        // Paired with this TV: put back any one-time command a restart or update undid.
        if (AdbWireless.paired(context) && AdbCommands.list(context).any { !it.done }) {
            val pending = goAsync()
            Thread {
                try {
                    val (done, of) = AdbCommands.runMissing(context)
                    Log.i("CoreBoot", "adb commands in effect: $done of $of")
                } catch (e: RuntimeException) {
                    Log.w("CoreBoot", "adb repair failed", e)
                } finally { pending.finish() }
            }.start()
        }
        Log.i("CoreBoot", "after ${if (intent.action == Intent.ACTION_BOOT_COMPLETED) "restart" else "update"}: Core Keys $keys, switched back on: $restored, notice: $told")
    }
}
