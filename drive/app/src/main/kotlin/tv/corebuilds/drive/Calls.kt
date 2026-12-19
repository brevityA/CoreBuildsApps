package tv.corebuilds.drive

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class CallPhase { RINGING, ACTIVE }

/**
 * A call as the phone app's own call notification shows it (phone calls, and app calls such as
 * WhatsApp that use Android's call style). Core Drive needs no phone permission for this: it
 * presses the notification's own Answer, Decline and Hang up buttons.
 */
data class CallInfo(
    val key: String,
    val packageName: String,
    val caller: String,
    val phase: CallPhase,
    /** When the call started, for the timer, or 0. */
    val since: Long,
    val answer: PendingIntent?,
    val decline: PendingIntent?,
    val hangUp: PendingIntent?,
    val open: PendingIntent?,
)

object CallRules {
    // Notification.CallStyle types (API 31).
    const val TYPE_INCOMING = 1
    const val TYPE_ONGOING = 2
    const val TYPE_SCREENING = 3

    /** Ringing or in a call, from the call style type; null when it is not a call notification. */
    fun phase(category: String?, callType: Int, ongoingFlag: Boolean, hasAnswer: Boolean): CallPhase? {
        if (category != Notification.CATEGORY_CALL && callType == 0) return null
        return when (callType) {
            TYPE_INCOMING, TYPE_SCREENING -> CallPhase.RINGING
            TYPE_ONGOING -> CallPhase.ACTIVE
            else -> if (hasAnswer) CallPhase.RINGING else if (ongoingFlag) CallPhase.ACTIVE else null
        }
    }

    /** "m:ss" or "h:mm:ss" for the call timer. */
    fun duration(ms: Long): String {
        val t = (ms / 1000).coerceAtLeast(0)
        val h = t / 3600; val m = (t % 3600) / 60; val s = t % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
}

/** The call in progress, if any. Main thread only. */
object CallHub {
    private val _call = MutableStateFlow<CallInfo?>(null)
    val call: StateFlow<CallInfo?> = _call

    fun posted(sbn: StatusBarNotification): CallInfo? {
        val n = sbn.notification
        val ex = n.extras
        val answer = ex.getParcelable(Notification.EXTRA_ANSWER_INTENT, PendingIntent::class.java)
        val phase = CallRules.phase(n.category, ex.getInt(Notification.EXTRA_CALL_TYPE, 0), sbn.isOngoing, answer != null) ?: return null
        val caller = ex.getParcelable(Notification.EXTRA_CALL_PERSON, Person::class.java)?.name?.toString()
            ?: ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: ""
        val info = CallInfo(
            key = sbn.key,
            packageName = sbn.packageName,
            caller = caller,
            phase = phase,
            since = if (phase == CallPhase.ACTIVE && n.`when` > 0) n.`when` else 0L,
            answer = answer,
            decline = ex.getParcelable(Notification.EXTRA_DECLINE_INTENT, PendingIntent::class.java),
            hangUp = ex.getParcelable(Notification.EXTRA_HANG_UP_INTENT, PendingIntent::class.java),
            open = n.contentIntent,
        )
        _call.value = info
        return info
    }

    fun removed(key: String) {
        if (_call.value?.key == key) _call.value = null
    }

    fun answer(context: Context) = _call.value?.let { Intents.send(context, it.answer) } ?: false
    fun decline(context: Context) = _call.value?.let { Intents.send(context, it.decline ?: it.hangUp) } ?: false
    fun hangUp(context: Context) = _call.value?.let { Intents.send(context, it.hangUp ?: it.decline) } ?: false
    fun open(context: Context) = _call.value?.let { Intents.send(context, it.open) } ?: false
}
