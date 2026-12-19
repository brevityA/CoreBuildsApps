package tv.corebuilds.drive

import android.app.NotificationManager
import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Pure rules for when a drive is on. */
object DriveRules {
    /** A car link older than this is stale: the disconnect was missed (phone off, app updated). */
    const val CAR_STALE_MS = 12L * 60 * 60 * 1000

    /** Driving: Core Drive is open, or the chosen car is connected (and not stale). */
    fun active(screenOpen: Boolean, carPresentSince: Long?, now: Long): Boolean =
        screenOpen || (carPresentSince != null && now - carPresentSince in 0 until CAR_STALE_MS)

    /** Put Do Not Disturb back only if it is still the setting Core Drive chose. */
    fun restoreQuiet(current: Int, setByDrive: Int, previous: Int): Int? =
        if (current == setByDrive && previous != setByDrive) previous else null
}

/**
 * The drive: starts when Core Drive opens or the car connects, ends when both are gone.
 * Messages are read aloud and auto-replied only during a drive, and Do Not Disturb follows it.
 * State that must outlive the process (the car link, what Do Not Disturb was) is kept in prefs.
 */
object DriveSession {
    private const val TAG = "CoreDriveSession"
    private const val FILE = "drive_session"
    private const val QUIET = NotificationManager.INTERRUPTION_FILTER_PRIORITY

    private var screenOpen = false
    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active

    /** People already auto-replied to this drive (package + conversation). */
    val repliedThisDrive = HashSet<String>()

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun screen(context: Context, open: Boolean) {
        screenOpen = open
        changed(context)
    }

    fun car(context: Context, present: Boolean) {
        prefs(context).edit().apply { if (present) putLong("car_since", System.currentTimeMillis()) else remove("car_since") }.apply()
        changed(context)
    }

    fun isActive(context: Context): Boolean {
        val since = prefs(context).getLong("car_since", -1L).takeIf { it > 0 }
        return DriveRules.active(screenOpen, since, System.currentTimeMillis())
    }

    /** Recompute; on a change start or end the drive. Safe to call any time. */
    fun changed(context: Context) {
        val now = isActive(context)
        val p = prefs(context)
        val was = p.getBoolean("on", false)
        _active.value = now
        if (now == was) return
        p.edit().putBoolean("on", now).apply()
        if (now) begin(context) else end(context)
    }

    private fun begin(context: Context) {
        Log.i(TAG, "drive started")
        repliedThisDrive.clear()
        if (DrivePrefs.read(context).quietWhileDriving) quiet(context, true)
    }

    private fun end(context: Context) {
        Log.i(TAG, "drive ended")
        repliedThisDrive.clear()
        quiet(context, false)
        Speaker.stop()
        FloatingBar.hide()
    }

    fun quietAllowed(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted

    /** Do Not Disturb on (remembering what it was) or back to what it was. */
    fun quiet(context: Context, on: Boolean) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) return
        val p = prefs(context)
        try {
            if (on) {
                val current = nm.currentInterruptionFilter
                if (current == QUIET) return
                p.edit().putInt("quiet_previous", current).putBoolean("quiet_set", true).apply()
                nm.setInterruptionFilter(QUIET)
            } else if (p.getBoolean("quiet_set", false)) {
                val previous = p.getInt("quiet_previous", NotificationManager.INTERRUPTION_FILTER_ALL)
                DriveRules.restoreQuiet(nm.currentInterruptionFilter, QUIET, previous)?.let { nm.setInterruptionFilter(it) }
                p.edit().remove("quiet_set").remove("quiet_previous").apply()
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Do Not Disturb refused", e)
        }
    }
}
