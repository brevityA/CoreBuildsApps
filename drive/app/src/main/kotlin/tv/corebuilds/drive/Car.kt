package tv.corebuilds.drive

import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

object CarRules {
    private fun same(a: String?, b: String?) = a != null && b != null && a.equals(b, ignoreCase = true)

    /** The device Android reported is the chosen car. */
    fun isOurCar(s: DriveSettings, address: String?) = same(s.carAddress, address)

    /** Open Core Drive: the chosen car connected and the driver wants it opened. */
    fun openOnAppeared(s: DriveSettings, address: String?) = s.openWithCar && same(s.carAddress, address)

    /** Close Core Drive: the chosen car went away and the driver wants it closed. */
    fun closeOnGone(s: DriveSettings, address: String?) = s.closeWithCar && same(s.carAddress, address)
}

/** In-process signal from [CarPresenceService] to an open Core Drive. */
object CarEvents {
    private val _close = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val close: SharedFlow<Unit> = _close
    fun closeNow() { _close.tryEmit(Unit) }
}

/**
 * Android binds this while the car chosen in Settings is connected over Bluetooth (companion
 * device presence). A companion app may open its screen from here: the one case Android
 * still lets an app start an activity from the background for a device the user picked.
 */
class CarPresenceService : CompanionDeviceService() {
    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        val address = associationInfo.deviceMacAddress?.toString()
        val s = DrivePrefs.read(this)
        Log.i(TAG, "car appeared")
        if (CarRules.isOurCar(s, address)) DriveSession.car(this, true)
        if (!CarRules.openOnAppeared(s, address)) return
        try {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(MainActivity.EXTRA_FROM_CAR, true))
        } catch (e: RuntimeException) {
            Log.w(TAG, "could not open Core Drive", e)
        }
    }

    override fun onDeviceDisappeared(associationInfo: AssociationInfo) {
        Log.i(TAG, "car gone")
        val s = DrivePrefs.read(this)
        val address = associationInfo.deviceMacAddress?.toString()
        if (CarRules.isOurCar(s, address)) DriveSession.car(this, false)
        if (CarRules.closeOnGone(s, address)) CarEvents.closeNow()
    }

    private companion object {
        const val TAG = "CoreDriveCar"
    }
}
