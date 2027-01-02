package tv.corebuilds.eq.apply

import tv.corebuilds.eq.dsp.EqualLoudness
import tv.corebuilds.eq.dsp.ManualEq
import tv.corebuilds.eq.dsp.Targets
import tv.corebuilds.eq.export.Profile
import tv.corebuilds.eq.mode.ContentType
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * The runtime tone layers on top of room correction (1.3.0): Dialogue boost
 * and Low-volume bass, both off until switched on in Extra effects.
 *
 * They are summed into the requested response before [BandMapping] takes its
 * headroom, so a layer's boost lowers everything else rather than clipping,
 * on DynamicsProcessing and on the platform Equalizer alike. They are never
 * saved into a profile, a backup or an export: those carry the measured room
 * and the user's own tone bands only.
 *
 * Kept free of Android types so the curves are unit-tested (`ToneLayersTest`).
 */
data class ToneLayers(
    /** The Dialogue boost switch of 1.13.2 and earlier; on means [clarityDb] = [DIALOGUE_DB]. */
    val dialogue: Boolean = false,
    /**
     * Clarity: the speech-band lift in dB, in the same 2.2–4.5 kHz box
     * Dialogue boost used, 0 to 3 dB. Defaults from [dialogue], so a caller that
     * only knows the old switch gets exactly the old +2 dB.
     */
    val clarityDb: Double = if (dialogue) DIALOGUE_DB else 0.0,
    /** Low-volume bass shelf height in dB, 0..[MAX_LOW_VOLUME_BASS_DB]. */
    val lowVolumeBassDb: Double = 0.0,
    /**
     * Stereo speakers (1.10.0): 5.1 folded to two channels. Lifts speech by
     * [STEREO_PRESENCE_DB] and cuts what the speaker cannot play by
     * [BASS_GUARD_DB]. See [presenceGainDb] and [bassGuardDb].
     */
    val stereoDownmix: Boolean = false,
    /**
     * Full ISO 226 loudness compensation gains at the ten manual EQ band
     * centres (1.11.0), applied at low volume. All zeros when off.
     * Aligned with [ManualEq.BAND_CENTRES_HZ].
     */
    val loudnessBandGains: DoubleArray = DoubleArray(10) { 0.0 },
    /**
     * True for a viewer who had Auto loudness on before it was corrected and has
     * not chosen the corrected version. 1.10.2 to 1.14.0 compared a band's
     * index with a frequency, so every frequency got the last band's gain; that
     * computation is kept for them, so an update never changes their sound.
     */
    val loudnessLegacy: Boolean = false,
    /**
     * What is playing *now* (1.11.0), from Content type's auto-detect or manual
     * pick — the same resolution ExtraPlan gets. Only the stereo speech lift
     * listens to it ([presenceScale]): on Music there is no speech-in-the-fold
     * to recover, so the lift is the documented cost with nothing to show, and
     * the content type says so instead of the room having to argue. Everything
     * else — including [ContentType.GENERAL], the default when nothing is
     * recognised, and the user's explicit Dialogue boost — keeps the full lift.
     */
    val contentType: ContentType = ContentType.GENERAL
) {
    val isEmpty: Boolean get() =
        clarityDb <= 0.0 && lowVolumeBassDb <= 0.0 && !stereoDownmix && loudnessBandGains.all { it <= 0.0 }

    /**
     * Content equality (1.13.2). A data class compares a [DoubleArray] by
     * reference, so two identical layer sets were never equal, not even
     * `ToneLayers() == ToneLayers()`. EqService's "reprogram only when the lift
     * moves a step" check was therefore always true: with Low-volume bass or
     * Auto loudness on, every volume key re-wrote every band of the effect.
     */
    override fun equals(other: Any?): Boolean =
        other is ToneLayers &&
            dialogue == other.dialogue &&
            clarityDb.compareTo(other.clarityDb) == 0 &&
            lowVolumeBassDb.compareTo(other.lowVolumeBassDb) == 0 &&
            stereoDownmix == other.stereoDownmix &&
            loudnessBandGains.contentEquals(other.loudnessBandGains) &&
            loudnessLegacy == other.loudnessLegacy &&
            contentType == other.contentType

    override fun hashCode(): Int {
        var result = dialogue.hashCode()
        result = 31 * result + clarityDb.hashCode()
        result = 31 * result + lowVolumeBassDb.hashCode()
        result = 31 * result + stereoDownmix.hashCode()
        result = 31 * result + loudnessBandGains.contentHashCode()
        result = 31 * result + loudnessLegacy.hashCode()
        result = 31 * result + contentType.hashCode()
        return result
    }

    /**
     * Dialogue and House targets already carry the same +2 dB presence box
     * ([Targets.presenceDb]); the boost would double it, so it stands aside on
     * a measured profile with either target.
     */
    fun dialogueApplies(profile: Profile): Boolean =
        clarityDb > 0.0 && (profile.manualOnly || profile.target !in PRESENCE_TARGETS)

    /**
     * The speech-band lift this profile gets, in dB: the larger of Clarity's lift (Dialogue
     * boost's +2 through 1.13.2) and Stereo speakers' [STEREO_PRESENCE_DB] × [presenceScale] for
     * the content type, less the presence a Dialogue or House target already
     * carries. The two never stack: both answer the same complaint, quiet speech.
     * Only the stereo term is content-aware — Dialogue boost is the user asking
     * for speech by name, and a content-type guess never overrules that.
     */
    fun presenceGainDb(profile: Profile): Double {
        val wanted = max(
            clarityDb.coerceAtLeast(0.0),
            if (stereoDownmix) STEREO_PRESENCE_DB * presenceScale(contentType) else 0.0
        )
        val carried = if (!profile.manualOnly && profile.target in PRESENCE_TARGETS) DIALOGUE_DB else 0.0
        return max(0.0, wanted - carried)
    }

    /** The layers' combined response at [hz], in dB, for [profile]. */
    fun responseDb(profile: Profile, hz: Double): Double {
        var db = 0.0
        val presence = presenceGainDb(profile)
        if (presence > 0.0) db += Targets.presenceDb(doubleArrayOf(hz), presence)[0]
        if (lowVolumeBassDb > 0.0) db += lowVolumeBassDb * lowShelf(hz) * rolloffFade(hz, profile.rolloffHz)
        // A manual profile measured nothing: its rolloffHz is Profile's 40 Hz default, not a speaker's.
        if (stereoDownmix) db += bassGuardDb(hz, if (profile.manualOnly) 0.0 else profile.rolloffHz)
        db += loudnessDb(hz, profile.rolloffHz)
        return db
    }

    /**
     * Auto loudness at [hz]: the band gains interpolated in log frequency and
     * held flat past the first and last band. A lift fades out below the
     * speaker's roll-off like Low-volume bass does, because up to 6 dB more of
     * what a small speaker cannot play only costs headroom and excursion.
     */
    private fun loudnessDb(hz: Double, rolloffHz: Double): Double {
        val gains = loudnessBandGains
        val centres = ManualEq.BAND_CENTRES_HZ
        if (gains.size != centres.size) return 0.0
        if (loudnessLegacy) return gains.last()
        val hi = centres.indices.firstOrNull { centres[it] >= hz } ?: return gains.last()
        val gain = if (hi == 0) gains[0] else {
            val t = log2(hz / centres[hi - 1]) / log2(centres[hi] / centres[hi - 1])
            gains[hi - 1] + t * (gains[hi] - gains[hi - 1])
        }
        return if (gain > 0.0) gain * rolloffFade(hz, rolloffHz) else gain
    }

    /** Status words for the service line, e.g. "dialogue +2 dB + low-volume bass +1.5 dB". */
    fun label(profile: Profile): String {
        val presence = presenceGainDb(profile)
        val speech = when {
            presence <= 0.0 -> null
            stereoDownmix -> "stereo: speech +%.0f dB, bass guard".format(java.util.Locale.US, presence)
            else -> "clarity +%.0f dB".format(java.util.Locale.US, presence)
        } ?: "stereo: bass guard".takeIf { stereoDownmix }
        return listOfNotNull(
            speech,
            "low-volume bass +%.1f dB".format(java.util.Locale.US, lowVolumeBassDb).takeIf { lowVolumeBassDb > 0.0 },
            "loudness compensation".takeIf { !loudnessLegacy && loudnessBandGains.any { it > 0.0 } }
        ).joinToString(" + ")
    }

    companion object {
        val NONE = ToneLayers()

        /**
         * Research pass 6 (ANSI S3.5 SII): +2 dB across 2.2–4.5 kHz, back to
         * neutral by 6.5 kHz so sibilance is never lifted. The same raised-cosine
         * box the Dialogue target uses.
         */
        const val DIALOGUE_DB = 2.0

        /**
         * Stereo speakers' speech-band lift, and the numbers it rests on.
         *
         * Android folds 5.1 to two channels with audio_utils' `ChannelMix`
         * (`platform/system/media`): each front at 1.0, the centre at 0.707 into
         * both sides, each surround at 0.707 into its own side, and the LFE at 0.5
         * into both, because AOSP's own comment says 0.5 rather than the
         * power-preserving 0.707 for the LFE is deliberate, to keep overload down.
         *
         * The centre is therefore mixed into each channel 3.01 dB below a front, and
         * that is where the useful arithmetic stops. A centred voice arrives in
         * *both* channels, so what reaches the listener is not that 3 dB deficit: on
         * axis the two copies sum coherently to +3.01 dB against the same signal from
         * one speaker, and in a diffuse field to 0.00 dB. The fold is level-neutral;
         * it does not bury dialogue 3 dB under the effects. Level is not what is
         * wrong with it.
         *
         * What is wrong is the image and the drivers. Two spaced sources form a
         * phantom centre: comb-filtered, narrow, collapsing the moment the listener
         * leaves the axis. And the small drivers of a 2.0 bar or a bookshelf pair are
         * weakest exactly where intelligibility lives, 1 to 4 kHz. This is a presence
         * lift for that phantom centre, not the restoration of a measured deficit,
         * which is why it is a fixed 3 dB rather than something derived from the room:
         * a little more than [DIALOGUE_DB], because the fold costs image as well as
         * the drivers' headroom. It sits in the same box and never stacks with
         * [DIALOGUE_DB], and Android gives apps no mid/side stage, so music in that
         * band rises with the speech.
         */
        const val STEREO_PRESENCE_DB = 3.0

        /**
         * Stereo speakers' cut below what the speaker can play. The folded LFE
         * arrives at −6 dB in both channels, and on small stereo speakers it is
         * mostly energy they cannot reproduce: it spends headroom, and Core EQ's
         * protection limiter answers each explosion by pulling the dialogue down
         * with it. Halving it (−6 dB) below half an octave under the roll-off
         * stops that, and leaves everything the speaker does play alone.
         */
        const val BASS_GUARD_DB = -6.0

        /**
         * The roll-off assumed where none was measured (manual profiles): about
         * where compact 2.0 soundbars and bookshelf pairs stop.
         */
        const val DEFAULT_SMALL_SPEAKER_ROLLOFF_HZ = 80.0

        /**
         * The remote-hardware research pass (§2.2): a +2 to +3 dB smooth rise
         * below about 100 Hz, layered on the corrected room. The full ISO 226
         * difference would be +15 dB at 100 Hz and re-excite the modes the
         * correction removed.
         */
        const val MAX_LOW_VOLUME_BASS_DB = 3.0
        const val LOW_SHELF_CORNER_HZ = 100.0

        /** Share of the ISO 226 difference the shelf follows below the reference volume. */
        const val ISO_SHARE = 0.5

        /** The reference listening level the ISO 226 difference is taken from. */
        const val REFERENCE_PHON = 80.0

        /** Lift steps, so holding the volume key reprograms the effect a handful of times, not dozens. */
        const val STEP_DB = 0.5

        val PRESENCE_TARGETS = setOf("dialogue", "house")

        /**
         * The stereo speech lift, scaled by what is playing (1.11.0).
         *
         * The +3 dB lift exists for speech inside a folded 5.1 mix on small
         * stereo drivers ([STEREO_PRESENCE_DB]'s note). On Music that speech is
         * not there to recover: the lift raises the programme as well, and the
     * cost has no compensation — so it goes to zero and the service line
     * says "bass guard" instead. Everything else keeps the lift whole,
     * including [ContentType.GENERAL] — what is playing is not recognised —
     * which is the old behaviour, and the one a detection miss must fall back to.
         */
        fun presenceScale(contentType: ContentType): Double = when (contentType) {
            ContentType.MUSIC -> 0.0
            else -> 1.0
        }

        private val ISO_63_HZ = EqualLoudness.FREQUENCIES_HZ.indexOfFirst { it == 63.0 }

        fun dialogueDb(hz: Double): Double = Targets.presenceDb(doubleArrayOf(hz), DIALOGUE_DB)[0]

        /**
         * [BASS_GUARD_DB] below half an octave under the roll-off ([rolloffFade]'s
         * shape, mirrored), nothing from the roll-off up. A profile with no
         * measured roll-off uses [DEFAULT_SMALL_SPEAKER_ROLLOFF_HZ].
         */
        fun bassGuardDb(hz: Double, rolloffHz: Double): Double {
            val corner = if (rolloffHz > 0.0) rolloffHz else DEFAULT_SMALL_SPEAKER_ROLLOFF_HZ
            return BASS_GUARD_DB * (1.0 - rolloffFade(hz, corner))
        }

        /** 1 well below the corner, 0.5 at it, 0 an octave above: the shape of [Targets.shelfDb], mirrored. */
        fun lowShelf(hz: Double): Double =
            0.5 * (1.0 - tanh(log2(max(hz, 1e-9) / LOW_SHELF_CORNER_HZ) / 0.35))

        /**
         * 0 below half an octave under the speaker's measured roll-off, 1 from
         * the roll-off up, raised-cosine between: boosting what the speaker
         * cannot play only spends headroom.
         */
        fun rolloffFade(hz: Double, rolloffHz: Double): Double {
            if (rolloffHz <= 0.0) return 1.0
            val low = rolloffHz / sqrt(2.0)
            return when {
                hz >= rolloffHz -> 1.0
                hz <= low -> 0.0
                else -> 0.5 * (1.0 - cos(PI * log2(hz / low) / log2(rolloffHz / low)))
            }
        }

        /**
         * Shelf height for a volume [belowReferenceDb] under the reference: half
         * the ISO 226:2003 difference at 63 Hz between [REFERENCE_PHON] and the
         * quieter level, capped at [MAX_LOW_VOLUME_BASS_DB] and floored to
         * [STEP_DB]. At or above the reference it is 0.
         */
        fun lowVolumeBassDb(belowReferenceDb: Double): Double {
            if (!belowReferenceDb.isFinite() || belowReferenceDb <= 0.0) return 0.0
            val playback = max(20.0, REFERENCE_PHON - belowReferenceDb)
            val iso = EqualLoudness.compensationDb(REFERENCE_PHON, playback)[ISO_63_HZ]
            val lift = min(MAX_LOW_VOLUME_BASS_DB, max(0.0, ISO_SHARE * iso))
            return floor(lift / STEP_DB + 1e-9) * STEP_DB
        }
    }
}
