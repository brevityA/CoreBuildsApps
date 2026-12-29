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
        Bridge.updating(context, false)
        CoreRefresh.schedule(context)
        CoreRefresh.scheduleHold(context)
        // Updated: compiled for this TV within minutes, when Core may run adb on itself.
        if (Optimise.due(context)) CoreRefresh.scheduleCompile(context)
        val keys = Bridge.keys(context)
        val restored = Bridge.restoreKeys(context)
        // Off and staying off: say so, so the TV owner is not left on the stock Home wondering why.
        val told = keys == Bridge.Keys.STOPPED && !restored && RepairNotice.post(context)
        // Paired with this TV: put back the one-time commands a restart or update undid, never one
        // the user undid (AdbCommands.toRepair).
        // The adb repair can wait on the network, mDNS and adbd for over a minute: far past what
        // a broadcast receiver may hold. It runs as a job; this receiver only asks for it.
        val repair = AdbWireless.paired(context) && AdbCommands.toRepair(context).isNotEmpty()
        if (repair) CoreRefresh.scheduleRepair(context) else AdbCommands.note(context)
        Log.i("CoreBoot", "after ${if (intent.action == Intent.ACTION_BOOT_COMPLETED) "restart" else "update"}: Core Keys $keys, switched back on: $restored, notice: $told, adb repair: $repair")
    }
}
