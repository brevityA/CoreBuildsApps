package tv.corebuilds.eq.measure

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.audiofx.DynamicsProcessing
import android.os.Handler
import android.os.Looper
import android.util.Log
import tv.corebuilds.eq.apply.BandMapping
import tv.corebuilds.eq.apply.DynamicsProcessingEngine
import tv.corebuilds.eq.dsp.DspConstants
import tv.corebuilds.eq.export.Profile
import kotlin.concurrent.thread

/**
 * Loops [ListenSample] through a correction that has not been saved, on a
 * session of its own. The "without" side is the same level-matched bypass
 * Home's comparison uses, so the louder side does not win. Main thread only;
 * the caller suspends the correction service while this plays.
 */
class ListenPreview(private val context: Context) {

    private var effect: DynamicsProcessing? = null
    private var track: AudioTrack? = null
    private var focus: AudioFocusRequest? = null
    private var profile: Profile? = null
    /** Bumped by every start and stop, so a loop rendered for an earlier press never plays. */
    private var generation = 0
    private val main = Handler(Looper.getMainLooper())

    val active: Boolean get() = profile != null

    /** Throws when the TV refuses the correction; [onEnded] reports anything that ends it later. */
    fun start(profile: Profile, onEnded: (String?) -> Unit) {
        stop()
        val audio = context.getSystemService(AudioManager::class.java)
        this.profile = profile
        val mine = ++generation
        fun end(reason: String?) {
            if (mine != generation) return
            stop()
            onEnded(reason)
        }
        try {
            val session = audio.generateAudioSessionId()
            check(session > 0) { "Android gave no audio session" }
            // The effect goes on before the track exists, so Android does not make it a fast track.
            effect = DynamicsProcessingEngine.create(session, profile).effect
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(ATTRIBUTES)
                .setOnAudioFocusChangeListener({ change -> if (change < 0) end(null) }, main)
                .build()
            check(audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { "another app is using the sound" }
            focus = request
            thread(name = "CoreEqListen") {
                val pcm = runCatching { ListenSample.render() }
                main.post {
                    if (mine != generation) return@post
                    try {
                        play(pcm.getOrThrow(), session)
                    } catch (e: Exception) {
                        Log.w(TAG, "Preview could not play", e)
                        end(e.message ?: e.javaClass.simpleName)
                    }
                }
            }
        } catch (e: Exception) {
            stop()
            throw e
        }
    }

    private fun play(pcm: ShortArray, session: Int) {
        val made = AudioTrack.Builder()
            .setAudioAttributes(ATTRIBUTES)
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(DspConstants.FS).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            )
            .setBufferSizeInBytes(pcm.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setSessionId(session)
            .build()
        track = made
        val written = made.write(pcm, 0, pcm.size)
        check(written == pcm.size) { "AudioTrack.write returned $written" }
        check(made.setLoopPoints(0, pcm.size, -1) == AudioTrack.SUCCESS) { "the TV would not loop the sample" }
        made.play()
    }

    /** Switch sides without a gap. Throws when the TV refuses, and the old side keeps playing. */
    fun hear(corrected: Boolean) {
        val held = effect ?: return
        val current = profile ?: return
        DynamicsProcessingEngine.configure(
            held, current, side = if (corrected) BandMapping.AbSide.CORRECTION else BandMapping.AbSide.BYPASS
        )
    }

    fun stop() {
        generation++
        profile = null
        track?.let { old ->
            runCatching { old.stop() }
            runCatching { old.release() }
        }
        track = null
        effect?.let { old ->
            runCatching { old.enabled = false }
            runCatching { old.release() }
        }
        effect = null
        focus?.let { context.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
        focus = null
    }

    private companion object {
        const val TAG = "CoreEqListen"
        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
    }
}
