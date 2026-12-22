package tv.corebuilds.launcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/**
 * After a restart, when Android switched Core Keys off and Core could not switch it back
 * on by itself (no permission, or "Keep Core Keys on" is off), the TV would sit on its own
 * Home with nothing to say why. This posts one notification that opens Core's Status page.
 * Only with notifications allowed, which Core asks for from that page, never on its own.
 */
internal object RepairNotice {
    private const val CHANNEL = "home_repair"
    private const val ID = 7301
    const val EXTRA_OPEN_STATUS = "tv.corebuilds.launcher.OPEN_STATUS"
    const val PERMISSION = "android.permission.POST_NOTIFICATIONS"

    fun allowed(context: Context) = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** True when the notice was posted. */
    fun post(context: Context, text: Int = R.string.repair_text): Boolean {
        if (!allowed(context)) return false
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        return try {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.repair_channel), NotificationManager.IMPORTANCE_DEFAULT))
            val open = Intent(context, LauncherActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_OPEN_STATUS, true)
            val tap = PendingIntent.getActivity(context, ID, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.qs_input)
                .setContentTitle(context.getString(R.string.repair_title))
                .setContentText(context.getString(text))
                .setStyle(Notification.BigTextStyle().bigText(context.getString(text)))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .build()
            nm.notify(ID, n)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    fun clear(context: Context) {
        try { context.getSystemService(NotificationManager::class.java)?.cancel(ID) } catch (_: RuntimeException) { }
    }
}
