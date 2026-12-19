package tv.corebuilds.launcher

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/**
 * Live TV reminders: OK on a programme still to come in the guide. A minute before it starts,
 * Core says so: over Home with a Watch button, otherwise as a toast over whatever is playing
 * and, when notifications are allowed, a notification that opens the channel.
 *
 * Kept with the provider's settings ("live_tv"), so a new provider drops them. Timed by Core
 * while it runs (Home's process normally does), with an inexact alarm behind it in case
 * Android stopped Core: no exact-alarm permission is asked for.
 */
internal object LiveReminders {
    const val KEY = "reminders"
    private const val PREFS = "live_tv"
    private const val CHANNEL = "live_reminders"
    private const val NOTE_ID = 7400
    private const val REQUEST = 7401
    private const val MAX = 50
    /** Said this long before the programme starts. */
    const val LEAD_MS = 60_000L
    /** A reminder Core couldn't say by ten minutes after the start is dropped unsaid. */
    private const val STALE_MS = 10 * 60_000L
    const val EXTRA_PLAY = "tv.corebuilds.launcher.PLAY_LIVE"

    data class Reminder(val channelId: String, val channelName: String, val start: Long, val title: String)

    /** Set while Home is in front: shows the reminder there and returns true. */
    @Volatile var onDue: ((Reminder) -> Boolean)? = null

    private val main = Handler(Looper.getMainLooper())
    private var timer: Runnable? = null

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(context: Context): List<Reminder> = prefs(context).getString(KEY, "").orEmpty().split('\n').mapNotNull { line ->
        val p = line.split('\t')
        if (p.size < 4) null else p[1].toLongOrNull()?.let { Reminder(p[0], p[2], it, p[3]) }
    }

    fun has(context: Context, channelId: String, start: Long) = all(context).any { it.channelId == channelId && it.start == start }

    /** Sets or clears the reminder for [p] on [ch]; true when it is now set. */
    fun toggle(context: Context, ch: LiveTv.Channel, p: LiveTv.Programme): Boolean {
        val now = all(context)
        val set = now.none { it.channelId == ch.id && it.start == p.start }
        save(context, if (set) (now + Reminder(ch.id, ch.name, p.start, p.title)).sortedBy { it.start }.take(MAX) else now.filterNot { it.channelId == ch.id && it.start == p.start })
        arm(context)
        return set
    }

    private fun save(context: Context, list: List<Reminder>) {
        fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
        prefs(context).edit().putString(KEY, list.joinToString("\n") { listOf(clean(it.channelId), it.start.toString(), clean(it.channelName), clean(it.title)).joinToString("\t") }).apply()
    }

    /** Those to say at [now] (due, not stale) and those to keep for later. */
    internal fun split(list: List<Reminder>, now: Long): Pair<List<Reminder>, List<Reminder>> {
        val due = list.filter { it.start - LEAD_MS <= now }
        return due.filter { it.start > now - STALE_MS } to (list - due.toSet())
    }

    /** Says the reminders that are due and sets the next. */
    fun fire(context: Context, now: Long = System.currentTimeMillis()) {
        val app = context.applicationContext
        val list = all(app)
        val (say, keep) = split(list, now)
        if (keep.size != list.size) save(app, keep)
        say.forEach { tell(app, it) }
        arm(app, now)
    }

    /** Times the next reminder: a timer while Core runs, and an inexact alarm in case Android stopped Core. */
    fun arm(context: Context, now: Long = System.currentTimeMillis()) {
        val app = context.applicationContext
        timer?.let { main.removeCallbacks(it) }
        timer = null
        val alarms = app.getSystemService(AlarmManager::class.java)
        val pending = PendingIntent.getBroadcast(app, REQUEST, Intent(app, Receiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val next = all(app).minOfOrNull { it.start - LEAD_MS }
        if (next == null) {
            try { alarms?.cancel(pending) } catch (_: RuntimeException) { }
            return
        }
        val run = Runnable { fire(app) }
        timer = run
        main.postDelayed(run, (next - now).coerceAtLeast(0))
        try { alarms?.setWindow(AlarmManager.RTC, next, 10 * 60_000L, pending) } catch (_: RuntimeException) { }
    }

    private fun tell(context: Context, r: Reminder) {
        if (onDue?.invoke(r) == true) return
        Toast.makeText(context, context.getString(R.string.live_reminder_now, r.title, r.channelName), Toast.LENGTH_LONG).show()
        notify(context, r)
    }

    /** Only with notifications allowed; Core never asks for them for this. */
    private fun notify(context: Context, r: Reminder) {
        if (!RepairNotice.allowed(context)) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        try {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.live_reminder_channel), NotificationManager.IMPORTANCE_HIGH))
            val open = Intent(context, LauncherActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_PLAY, r.channelId)
            // Tagged per programme: two reminders in the same minute both stay in the shade.
            val tag = "${r.channelId}/${r.start}"
            val tap = PendingIntent.getActivity(context, tag.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.qs_input)
                .setContentTitle(r.title)
                .setContentText(context.getString(R.string.live_reminder_now, r.title, r.channelName))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .build()
            nm.notify(tag, NOTE_ID, n)
        } catch (_: RuntimeException) {
        }
    }

    /** The alarm behind the timer; only Core's own PendingIntent reaches it (not exported). */
    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = fire(context)
    }
}
