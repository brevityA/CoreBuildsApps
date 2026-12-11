package tv.corebuilds.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Debug builds only: drives Wireless debugging pairing from adb, for checking the protocol on
 * a real TV without the menus. Only the shell can send it (DUMP).
 *
 *   am broadcast -a tv.corebuilds.launcher.PAIR_PROBE -p <pkg> --ei port <pairing port> --es code <6 digits>
 *   am broadcast -a tv.corebuilds.launcher.PAIR_PROBE -p <pkg> --es cmd "id"
 *
 * Results go to logcat under CoreAdb.
 */
class PairProbe : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val port = intent.getIntExtra("port", 0)
        val code = intent.getStringExtra("code")
        val cmd = intent.getStringExtra("cmd") ?: "id"
        val done = goAsync()
        Thread({
            try {
                if (code != null && port > 0) {
                    var r: AdbPairing.Result = AdbPairing.Result.Failed("no host")
                    for (host in AdbWireless.hostsFor(AdbWireless.ownAddresses().toList())) {
                        r = AdbPairing.pair(app, host, port, code)
                        Log.i(TAG, "probe pair $host:$port -> $r")
                        if (!(r is AdbPairing.Result.Failed && r.why == "pairing port closed")) break
                    }
                    if (r == AdbPairing.Result.Paired) AdbWireless.setPaired(app, true)
                }
                Log.i(TAG, "probe connect service: ${AdbWireless.find(app, AdbWireless.CONNECT, 5000)}")
                Log.i(TAG, "probe shell '$cmd' -> ${SelfAdb.shell(app, cmd)}")
            } catch (e: Exception) {
                Log.w(TAG, "probe failed", e)
            } finally {
                done.finish()
            }
        }, "core-pair-probe").start()
    }

    private companion object { const val TAG = "CoreAdb" }
}
