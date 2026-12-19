package tv.corebuilds.drive

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import java.util.Locale

/** What a spoken command asks for. */
sealed interface Command {
    data object NavigateHome : Command
    data object NavigateWork : Command
    data class NavigateTo(val place: String) : Command
    /** Nearby search in the maps app: "find a petrol station". */
    data class Find(val what: String) : Command
    data object Play : Command
    data object Pause : Command
    data object Next : Command
    data object Previous : Command
    data class Call(val who: String) : Command
    data object ReadMessages : Command
    data object Reply : Command
    data class Open(val app: String) : Command
    data class Unknown(val heard: String) : Command
}

/** English commands, matched loosely: recognisers add and drop small words. */
object VoiceCommands {
    private val navigate = Regex("^(?:navigate|directions|drive|take me|get me|go|head)(?: me)?(?: to| home| work)?\\b\\s*(.*)$")
    private val find = Regex("^(?:find|search for|look for|where is|where's)(?: the| a| an)?(?: nearest| closest)?\\s+(.+)$")
    private val call = Regex("^(?:call|ring|phone|dial)\\s+(.+)$")
    private val open = Regex("^(?:open|launch|start)\\s+(.+)$")

    private fun clean(s: String) = s.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}' ]"), " ").replace(Regex("\\s+"), " ").trim()
        .removePrefix("please ").removeSuffix(" please").trim()

    fun parse(heard: String): Command {
        val t = clean(heard)
        if (t.isEmpty()) return Command.Unknown(heard)
        when (t) {
            "play", "resume", "play music", "resume music", "continue" -> return Command.Play
            "pause", "stop", "stop music", "pause music", "be quiet", "quiet" -> return Command.Pause
            "next", "skip", "next song", "next track", "skip song", "skip this", "skip track" -> return Command.Next
            "previous", "back", "previous song", "previous track", "go back", "last song" -> return Command.Previous
            "home", "go home", "take me home", "navigate home", "drive home", "directions home", "head home" -> return Command.NavigateHome
            "work", "go to work", "take me to work", "navigate to work", "drive to work", "directions to work", "head to work" -> return Command.NavigateWork
            "reply", "answer", "reply to that", "reply to it", "respond" -> return Command.Reply
        }
        if (t.startsWith("read")) return Command.ReadMessages
        if (t.startsWith("reply to") || t.startsWith("text back")) return Command.Reply
        call.find(t)?.let { return Command.Call(it.groupValues[1].removePrefix("to ").trim()) }
        find.find(t)?.let { return Command.Find(it.groupValues[1]) }
        navigate.find(t)?.let { m ->
            val place = m.groupValues[1].removePrefix("to ").trim()
            return when {
                t.endsWith(" home") && place.isEmpty() || place == "home" -> Command.NavigateHome
                t.endsWith(" work") && place.isEmpty() || place == "work" -> Command.NavigateWork
                place.isNotEmpty() -> Command.NavigateTo(place)
                else -> Command.Unknown(heard)
            }
        }
        open.find(t)?.let { return Command.Open(it.groupValues[1]) }
        return Command.Unknown(heard)
    }

    /** The best of [names] for what was heard: exact, then starts with, then contains, then word overlap. */
    fun bestMatch(names: List<String>, heard: String): Int {
        val h = clean(heard)
        if (h.isEmpty()) return -1
        val c = names.map { clean(it) }
        c.indexOfFirst { it == h }.takeIf { it >= 0 }?.let { return it }
        c.indexOfFirst { it.startsWith(h) || h.startsWith(it) && it.isNotEmpty() }.takeIf { it >= 0 }?.let { return it }
        c.indexOfFirst { it.contains(h) }.takeIf { it >= 0 }?.let { return it }
        val words = h.split(' ').toSet()
        val scored = c.mapIndexed { i, n -> i to n.split(' ').count { it.length > 1 && it in words } }.filter { it.second > 0 }
        return scored.maxByOrNull { it.second }?.first ?: -1
    }
}

/**
 * One listen with Android's speech recogniser: on the phone where it can (Android 13+ ships an
 * on-device recogniser on most phones), else the phone's default recognition service. The
 * music pauses while it listens. Main thread only.
 */
class VoiceInput(private val context: Context) {
    interface Listener {
        fun onPartial(text: String)
        fun onResult(text: String)
        /** [noSpeech]: nothing was said. [noLanguage]: the speech pack for the phone's language is missing. */
        fun onError(noSpeech: Boolean, noLanguage: Boolean = false)
    }

    private var recognizer: SpeechRecognizer? = null
    private val audio = context.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .build()

    fun available() = SpeechRecognizer.isOnDeviceRecognitionAvailable(context) || SpeechRecognizer.isRecognitionAvailable(context)

    fun listen(listener: Listener) = listen(listener, SpeechRecognizer.isOnDeviceRecognitionAvailable(context))

    private fun listen(listener: Listener, onDevice: Boolean) {
        cancel()
        val r = try {
            if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)
        } catch (e: RuntimeException) {
            Log.w(TAG, "no recogniser", e); listener.onError(false); return
        }
        recognizer = r
        audio.requestAudioFocus(focus)
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partialResults: Bundle?) {
                first(partialResults)?.let { listener.onPartial(it) }
            }
            override fun onResults(results: Bundle?) {
                done()
                val text = first(results)
                if (text.isNullOrBlank()) listener.onError(true) else listener.onResult(text)
            }
            override fun onError(error: Int) {
                Log.i(TAG, "recogniser error $error (on device: $onDevice)")
                if (onDevice && error in RETRY_OFF_DEVICE && SpeechRecognizer.isRecognitionAvailable(context)) {
                    // The offline language pack is missing: listen with the phone's regular recogniser.
                    // Downloading the pack is offered in Settings, never mid-drive.
                    done()
                    listen(listener, onDevice = false)
                    return
                }
                done()
                listener.onError(
                    noSpeech = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                    noLanguage = error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE || error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                )
            }
        })
        r.startListening(intent(preferOffline = onDevice))
    }

    private fun intent(preferOffline: Boolean = true) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())

    /** Whether offline recognition is ready for the phone's language: true, false, or null when unknown. */
    fun checkOffline(result: (Boolean?) -> Unit) {
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) { result(false); return }
        val r = try { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) } catch (_: RuntimeException) { result(null); return }
        val lang = Locale.getDefault().toLanguageTag()
        r.checkRecognitionSupport(intent(), context.mainExecutor, object : android.speech.RecognitionSupportCallback {
            override fun onSupportResult(support: android.speech.RecognitionSupport) {
                val ready = support.installedOnDeviceLanguages.any { it.equals(lang, true) || it.substringBefore('-').equals(lang.substringBefore('-'), true) }
                r.destroy(); result(ready)
            }
            override fun onError(error: Int) { r.destroy(); result(null) }
        })
    }

    /** Android's own download prompt for the offline speech pack. The driver decides. */
    fun downloadOffline() {
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return
        val r = try { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) } catch (_: RuntimeException) { return }
        try { r.triggerModelDownload(intent()) } catch (e: RuntimeException) { Log.w(TAG, "no offline download", e) }
        r.destroy()
    }

    private fun first(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    private fun done() {
        audio.abandonAudioFocusRequest(focus)
        recognizer?.destroy()
        recognizer = null
    }

    fun cancel() {
        recognizer?.let { it.cancel(); done() }
    }

    private companion object {
        const val TAG = "CoreDriveVoice"
        /** On-device failures that the regular recogniser may not have. */
        val RETRY_OFF_DEVICE = setOf(
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT,
        )
    }
}
