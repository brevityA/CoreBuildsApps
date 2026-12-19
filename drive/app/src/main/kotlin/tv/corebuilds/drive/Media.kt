package tv.corebuilds.drive

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class NowPlaying(
    val packageName: String,
    val title: String,
    val artist: String,
    val art: Bitmap?,
    val playing: Boolean,
)

/** A media session as far as choosing one goes: Android lists them most recent first. */
data class SessionInfo(val packageName: String, val playing: Boolean)

object MediaChoice {
    /** The session to show: the first one playing, else the most recent; never Core Drive itself. */
    fun choose(sessions: List<SessionInfo>, self: String): Int {
        val candidates = sessions.withIndex().filter { it.value.packageName != self }
        return (candidates.firstOrNull { it.value.playing } ?: candidates.firstOrNull())?.index ?: -1
    }
}

/**
 * Notification access: Android lists media sessions only to an app with it, and it is how Core
 * Drive sees messages and calls. Messages are acted on only during a drive ([DriveSession]);
 * nothing is stored beyond the last few on Home, and nothing leaves the phone.
 */
class DriveMediaListener : NotificationListenerService() {
    override fun onListenerConnected() {
        MediaHub.start(applicationContext)
        DriveSession.changed(applicationContext)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.packageName == packageName) return
        if (CallHub.posted(sbn) != null) {
            // The phone is ringing or in a call: stop talking over it.
            Speaker.stop()
            return
        }
        MessageHub.posted(this, sbn)?.let { Assistant.onMessage(this, it) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        CallHub.removed(sbn.key)
        MessageHub.removed(sbn.key)
    }
}

/** What Core Drive does with a new message during a drive. */
object Assistant {
    fun appLabel(context: Context, packageName: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
        packageName
    }

    /** "Sam on WhatsApp: running late" / "Sam in Family, on WhatsApp: …". */
    fun announce(context: Context, m: IncomingMessage): String {
        val app = appLabel(context, m.packageName)
        return if (m.group && m.conversation != m.sender) context.getString(R.string.say_message_group, m.sender, m.conversation, app, m.text)
        else context.getString(R.string.say_message, m.sender, app, m.text)
    }

    fun autoReplyText(context: Context, s: DriveSettings) = s.autoReplyText.ifBlank { context.getString(R.string.auto_reply_default) }

    fun onMessage(context: Context, m: IncomingMessage) {
        val s = DrivePrefs.read(context)
        if (s.readAloud && CallHub.call.value == null) Speaker.say(context, announce(context, m))
        if (MessageRules.shouldAutoReply(s, m, DriveSession.isActive(context), DriveSession.repliedThisDrive) &&
            MessageHub.reply(context, m, autoReplyText(context, s))
        ) {
            DriveSession.repliedThisDrive += m.thread
            MessageHub.markAnswered(m)
        }
    }
}

/** What's playing on the phone, and its controls. Main thread only. */
object MediaHub {
    private const val TAG = "CoreDriveMedia"
    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow<NowPlaying?>(null)
    val state: StateFlow<NowPlaying?> = _state

    private var manager: MediaSessionManager? = null
    private var appContext: Context? = null
    private var controllers: List<MediaController> = emptyList()
    private var current: MediaController? = null

    fun component(context: Context) = ComponentName(context, DriveMediaListener::class.java)

    fun accessGranted(context: Context): Boolean = try {
        context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component(context))
    } catch (_: RuntimeException) {
        false
    }

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { list -> track(list.orEmpty()) }

    private val changed = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = refresh()
        override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()
        override fun onSessionDestroyed() = refresh()
    }

    /** Idempotent; does nothing until notification access is allowed. */
    fun start(context: Context) {
        val app = context.applicationContext
        if (manager != null || !accessGranted(app)) return
        try {
            val m = app.getSystemService(MediaSessionManager::class.java)
            m.addOnActiveSessionsChangedListener(sessionsChanged, component(app), main)
            manager = m
            appContext = app
            track(m.getActiveSessions(component(app)))
        } catch (e: SecurityException) {
            Log.w(TAG, "media sessions refused", e)
        }
    }

    private fun track(list: List<MediaController>) {
        controllers.forEach { it.unregisterCallback(changed) }
        controllers = list
        list.forEach { it.registerCallback(changed, main) }
        refresh()
    }

    private fun refresh() {
        val self = appContext?.packageName.orEmpty()
        val infos = controllers.map { SessionInfo(it.packageName, it.playbackState?.state == PlaybackState.STATE_PLAYING) }
        val c = controllers.getOrNull(MediaChoice.choose(infos, self))
        current = c
        _state.value = c?.let { controller ->
            val md = controller.metadata
            NowPlaying(
                packageName = controller.packageName,
                title = md?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
                artist = (md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)).orEmpty(),
                art = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART),
                playing = controller.playbackState?.state == PlaybackState.STATE_PLAYING,
            )
        }
    }

    fun playPause() {
        val c = current ?: return
        if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play()
    }

    fun play() { current?.transportControls?.play() }
    fun pause() { current?.transportControls?.pause() }
    fun next() { current?.transportControls?.skipToNext() }
    fun previous() { current?.transportControls?.skipToPrevious() }
}
