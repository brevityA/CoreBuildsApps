package tv.corebuilds.drive

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A message from a messaging app's notification. [reply] is null when the app offers no reply. */
data class IncomingMessage(
    val key: String,
    val packageName: String,
    /** Who wrote it. */
    val sender: String,
    /** The chat: the sender for one-to-one, the group's name for a group. */
    val conversation: String,
    val text: String,
    val group: Boolean,
    val at: Long,
    val reply: Notification.Action? = null,
    /** Already answered this drive (by the driver or auto-reply). */
    val answered: Boolean = false,
) {
    val canReply get() = reply != null
    /** One person or group in one app, for "once per drive". */
    val thread get() = "$packageName|$conversation"
}

/** What a notification's last message looks like, before Android objects are involved. */
data class MessageFields(
    val category: String?,
    val ongoing: Boolean,
    val groupSummary: Boolean,
    val hasReply: Boolean,
    val title: String?,
    val text: String?,
    /** MessagingStyle: the last message's sender, or null when the phone's owner wrote it. */
    val styleSender: String?,
    val styleText: String?,
    val styleHasMessages: Boolean,
    val conversationTitle: String?,
    val group: Boolean,
)

object MessageRules {
    const val MAX_TEXT = 400

    /** A message from someone else, worth showing, or null. */
    fun read(f: MessageFields): Triple<String, String, String>? {
        if (f.ongoing || f.groupSummary) return null
        if (f.category != Notification.CATEGORY_MESSAGE && !f.styleHasMessages && !f.hasReply) return null
        val sender: String
        val text: String
        if (f.styleHasMessages) {
            // The last message is the driver's own (a reply just sent): nothing new to read.
            sender = f.styleSender?.takeIf { it.isNotBlank() } ?: return null
            text = f.styleText.orEmpty()
        } else {
            sender = f.title.orEmpty()
            text = f.text.orEmpty()
        }
        if (sender.isBlank() || text.isBlank()) return null
        val conversation = f.conversationTitle?.takeIf { it.isNotBlank() } ?: sender
        return Triple(sender.trim(), conversation.trim(), text.trim().take(MAX_TEXT))
    }

    /** Auto-reply: on, during a drive, one-to-one, the app allows replies, not muted, once per person. */
    fun shouldAutoReply(s: DriveSettings, m: IncomingMessage, driving: Boolean, replied: Set<String>): Boolean =
        s.autoReply && driving && !m.group && m.canReply && m.packageName !in s.autoReplyMuted && m.thread !in replied

    /** The same message posted again (apps re-post to update the badge or time). */
    fun signature(m: IncomingMessage) = "${m.thread}|${m.text}"
}

/** Sends another app's PendingIntent, letting it open its screen when Core Drive is in front. */
object Intents {
    fun send(context: Context, pi: PendingIntent?, fillIn: Intent? = null): Boolean {
        pi ?: return false
        return try {
            // Android 14+ asks the sender to opt in before another app's action may open a screen.
            val options = if (android.os.Build.VERSION.SDK_INT >= 34) ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle() else null
            pi.send(context, 0, fillIn, null, null, null, options)
            true
        } catch (e: PendingIntent.CanceledException) {
            Log.w("CoreDrive", "the app withdrew that action", e)
            false
        }
    }
}

/** New messages during a drive: shown on Home, read aloud, answered. Main thread only. */
object MessageHub {
    private const val TAG = "CoreDriveMessages"
    private const val KEEP = 20
    private val _messages = MutableStateFlow<List<IncomingMessage>>(emptyList())
    /** Newest first. */
    val messages: StateFlow<List<IncomingMessage>> = _messages
    private val seen = LinkedHashSet<String>()

    fun parse(sbn: StatusBarNotification, self: String): IncomingMessage? {
        if (sbn.packageName == self) return null
        val n = sbn.notification
        val ex = n.extras
        val reply = n.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }
        val style = ex.getParcelableArray(Notification.EXTRA_MESSAGES, android.os.Parcelable::class.java)
        val last = style?.lastOrNull() as? Bundle
        val styleSender = last?.let { b ->
            b.getCharSequence("sender")?.toString()
                ?: b.getParcelable("sender_person", Person::class.java)?.name?.toString()
        }
        val fields = MessageFields(
            category = n.category,
            ongoing = sbn.isOngoing,
            groupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            hasReply = reply != null,
            title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString(),
            styleSender = styleSender,
            styleText = last?.getCharSequence("text")?.toString(),
            styleHasMessages = last != null,
            conversationTitle = ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString(),
            group = ex.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION),
        )
        val (sender, conversation, text) = MessageRules.read(fields) ?: return null
        return IncomingMessage(sbn.key, sbn.packageName, sender, conversation, text, fields.group, sbn.postTime, reply)
    }

    /** A notification arrived. Returns the message when it is new. */
    fun posted(context: Context, sbn: StatusBarNotification): IncomingMessage? {
        val m = parse(sbn, context.packageName) ?: return null
        val sig = MessageRules.signature(m)
        if (!seen.add(sig)) return null
        while (seen.size > 100) seen.remove(seen.first())
        if (!DriveSession.isActive(context)) return null
        _messages.value = (listOf(m) + _messages.value.filter { it.key != m.key }).take(KEEP)
        DrivePrefs.noteMessagingApp(context, m.packageName)
        Log.i(TAG, "message from ${m.packageName}")
        return m
    }

    fun removed(key: String) {
        _messages.value = _messages.value.filter { it.key != key }
    }

    fun dismiss(m: IncomingMessage) = removed(m.key)

    fun markAnswered(m: IncomingMessage) {
        _messages.value = _messages.value.map { if (it.key == m.key) it.copy(answered = true) else it }
    }

    fun clear() { _messages.value = emptyList() }

    /** Answer through the app's own Reply action. */
    fun reply(context: Context, m: IncomingMessage, text: String): Boolean {
        val action = m.reply ?: return false
        val inputs = action.remoteInputs ?: return false
        val results = Bundle().apply { inputs.forEach { putCharSequence(it.resultKey, text) } }
        val fill = Intent()
        RemoteInput.addResultsToIntent(inputs, fill, results)
        val ok = Intents.send(context, action.actionIntent, fill)
        if (ok) Log.i(TAG, "replied in ${m.packageName}")
        return ok
    }
}
