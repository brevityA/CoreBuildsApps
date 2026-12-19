package dev.corebuilds.drive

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
 * Must exist and be allowed in Notification access for Android to list media sessions to
 * Core Drive. It reads no notifications; it only wakes [MediaHub] when Android binds it.
 */
class DriveMediaListener : NotificationListenerService() {
    override fun onListenerConnected() {
        MediaHub.start(applicationContext)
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

    fun next() { current?.transportControls?.skipToNext() }
    fun previous() { current?.transportControls?.skipToPrevious() }
}
