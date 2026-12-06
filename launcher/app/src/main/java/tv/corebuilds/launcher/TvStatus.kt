package tv.corebuilds.launcher

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.view.accessibility.AccessibilityManager

/**
 * What else on this TV handles the remote. A survey of the XGIMI (Android 14)
 * found Button Mapper and tvQuickActions Pro filtering keys beside Core Keys;
 * two services that both act on Home or the gear fight, and the loser looks
 * like a Core bug. Core names them so the user can choose.
 */
internal object TvStatus {
    data class Listener(val packageName: String, val label: String)

    /** Running accessibility services, other than Core Keys, that receive the remote's keys. */
    fun otherKeyListeners(context: Context): List<Listener> = try {
        val am = context.getSystemService(AccessibilityManager::class.java)
        val own = Bridge.addonPackage(context)
        am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .filter { it.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_REQUEST_FILTER_KEY_EVENTS != 0 }
            .mapNotNull { info ->
                val service = info.resolveInfo?.serviceInfo ?: return@mapNotNull null
                if (service.packageName == own || service.packageName == Bridge.launcherPackage(context)) return@mapNotNull null
                val label = try {
                    service.applicationInfo.loadLabel(context.packageManager).toString()
                } catch (_: RuntimeException) {
                    service.packageName
                }
                Listener(service.packageName, label)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    } catch (_: RuntimeException) {
        emptyList()
    }
}
