package tv.corebuilds.drive

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Speaks through the phone's text-to-speech, ducking the music while it talks.
 * Text waiting for the engine to start is kept and spoken once it is ready.
 */
object Speaker {
    private const val TAG = "CoreDriveSpeaker"
    private var tts: TextToSpeech? = null
    private var ready = false
    private val waiting = ArrayList<Pair<String, (() -> Unit)?>>()
    private val ids = AtomicInteger()
    private val done = HashMap<String, () -> Unit>()
    private var audio: AudioManager? = null
    private var focus: AudioFocusRequest? = null
    private var talking = 0

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private fun engine(context: Context): TextToSpeech? {
        tts?.let { return it }
        val app = context.applicationContext
        audio = app.getSystemService(AudioManager::class.java)
        val t = TextToSpeech(app) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (!ready) { Log.w(TAG, "no text-to-speech engine"); waiting.clear(); return@TextToSpeech }
            tts?.language = Locale.getDefault()
            tts?.setAudioAttributes(attributes)
            val queued = waiting.toList(); waiting.clear()
            queued.forEach { (text, then) -> say(app, text, then) }
        }
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = finished(utteranceId)
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finished(utteranceId)
        })
        tts = t
        return t
    }

    private fun finished(id: String?) {
        val then = synchronized(done) { id?.let { done.remove(it) } }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            talking = (talking - 1).coerceAtLeast(0)
            if (talking == 0) focus?.let { audio?.abandonAudioFocusRequest(it) }
            then?.invoke()
        }
    }

    /** Speak after anything already queued; [then] runs on the main thread when it is said. */
    fun say(context: Context, text: String, then: (() -> Unit)? = null) {
        val t = engine(context) ?: return
        if (!ready) { waiting += text to then; return }
        val id = "u${ids.incrementAndGet()}"
        then?.let { synchronized(done) { done[id] = it } }
        if (talking++ == 0) {
            val f = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attributes).build()
            focus = f
            audio?.requestAudioFocus(f)
        }
        t.speak(text, TextToSpeech.QUEUE_ADD, null, id)
    }

    fun stop() {
        waiting.clear()
        synchronized(done) { done.clear() }
        tts?.stop()
        talking = 0
        focus?.let { audio?.abandonAudioFocusRequest(it) }
    }
}
