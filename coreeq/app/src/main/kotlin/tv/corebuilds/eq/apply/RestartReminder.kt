package tv.corebuilds.eq.apply

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import tv.corebuilds.eq.MainActivity
import tv.corebuilds.eq.R

/**
 * Says that Android kept correction off, usually after the TV restarted:
 * Android 15 lets no media-playback service start then. Opening Core EQ
 * starts it again, and the reminder goes away. Shown only while notifications
 * are allowed; Home says the same thing either way.
 */
object RestartReminder {
    private const val CHANNEL_ID = "core_eq_reminders"
    const val ID = 1011

    fun show(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.reminder_channel), NotificationManager.IMPORTANCE_DEFAULT)
        )
        val open = PendingIntent.getActivity(
            context, ID, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        manager.notify(
            ID,
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(context.getString(R.string.reminder_title))
                .setContentText(context.getString(R.string.reminder_text))
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        )
    }

    fun clear(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(ID)
    }
}
