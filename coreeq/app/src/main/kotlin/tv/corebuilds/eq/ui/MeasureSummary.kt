package tv.corebuilds.eq.ui

import tv.corebuilds.eq.dsp.ImportResult
import tv.corebuilds.eq.dsp.MeasurementQuality
import tv.corebuilds.eq.dsp.SweepAnalysis
import tv.corebuilds.eq.dsp.SweepResult
import kotlin.math.abs

/**
 * A finished measurement in plain words: what stands out against the chosen
 * target, what the correction would do about it, and how clear the recording
 * was. The exact figures stay under More choices.
 *
 * It says "here", not "your room": one microphone at one seat cannot tell the
 * room from the speakers.
 */
object MeasureSummary {

    data class Text(val title: String, val detail: String)

    /** How far a region must sit from the target, on average, before the title names it. */
    private const val NOTABLE_DB = 2.5
    /** A single bass band this far over the target is heard as boom, whatever the average says. */
    private const val BOOM_DB = 6.0
    /** One band this far off is plain to see on the curve, even when its region averages out. */
    private const val UNEVEN_DB = 5.0
    private const val MOVES_DB = 0.75
    /** The largest single-band change still called "very little". */
    private const val SMALL_CHANGE_DB = 1.5
    private const val LITTLE_DB = 2.0

    private enum class Region(val fromHz: Double, val toHz: Double, val label: String, val high: String, val low: String) {
        BASS(0.0, 250.0, "the bass", "Bass is boomy here", "Bass is thin here"),
        VOICES(250.0, 4000.0, "voices", "Voices stand out here", "Voices sit back here"),
        TREBLE(4000.0, Double.MAX_VALUE, "the treble", "Treble is sharp here", "Treble is dull here")
    }

    fun of(r: SweepResult): Text {
        val usable = r.centresHz.indices.filter {
            r.centresHz[it] in r.floorHz..r.fMaxHz && !r.nullMask[it] &&
                r.bandSnrDb.getOrElse(it) { Double.MAX_VALUE } >= SweepAnalysis.BAND_MIN_SNR_DB
        }
        val recording = when (MeasurementQuality.tier(MeasurementQuality.score(r))) {
            MeasurementQuality.Tier.GREEN -> "Clear recording."
            MeasurementQuality.Tier.AMBER -> "The recording was a little noisy."
            MeasurementQuality.Tier.RED -> "The recording was noisy, so measure again in a quieter room."
        }
        return of(r.centresHz, r.measuredDb, r.targetDb, r.correctionDb, usable, dips(r.centresHz, r.nullMask, r.floorHz, r.fMaxHz), recording)
    }

    fun of(imp: ImportResult): Text {
        val usable = imp.centresHz.indices.filter { imp.centresHz[it] in imp.floorHz..imp.fMaxHz && !imp.nullMask[it] }
        return of(imp.centresHz, imp.measuredDb, imp.targetDb, imp.correctionDb, usable, dips(imp.centresHz, imp.nullMask, imp.floorHz, imp.fMaxHz), "From your REW file.")
    }

    /** Bands left alone because the sound cancels out there: more EQ cannot bring it back. */
    private fun dips(hz: DoubleArray, nulls: BooleanArray, floorHz: Double, topHz: Double) =
        hz.indices.filter { hz[it] in floorHz..topHz && nulls[it] }

    private fun of(
        hz: DoubleArray, measured: DoubleArray, target: DoubleArray, correction: DoubleArray, usable: List<Int>,
        nulls: List<Int>, ending: String
    ): Text {
        fun bands(region: Region) = usable.filter { hz[it] >= region.fromHz && hz[it] < region.toHz }

        val off = Region.entries.mapNotNull { region ->
            val gaps = bands(region).map { measured[it] - target[it] }.filter { it.isFinite() }
            if (gaps.isEmpty()) return@mapNotNull null
            val peak = gaps.max()
            val mean = gaps.average()
            region to if (region == Region.BASS && peak >= BOOM_DB && peak > abs(mean)) peak else mean
        }.maxByOrNull { abs(it.second) }?.takeIf { abs(it.second) >= NOTABLE_DB }
        val dip = nulls.filter { measured[it] - target[it] <= -UNEVEN_DB }.minByOrNull { measured[it] - target[it] }
        val uneven = dip != null || usable.any { abs(measured[it] - target[it]) >= UNEVEN_DB }
        val title = when {
            off == null && uneven -> "Mostly even here"
            off == null -> "It already sounds even here"
            off.second > 0 -> off.first.high
            else -> off.first.low
        }

        val moves = Region.entries.mapNotNull { region ->
            val mean = bands(region).map { correction[it] }.filter { it.isFinite() }.ifEmpty { return@mapNotNull null }.average()
            if (abs(mean) < MOVES_DB) return@mapNotNull null
            (if (mean < 0) "lower " else "lift ") + region.label + if (abs(mean) < LITTLE_DB) " a little" else ""
        }
        val largest = usable.maxOfOrNull { abs(correction[it]) } ?: 0.0
        val plan = when (moves.size) {
            0 -> if (uneven && largest >= SMALL_CHANGE_DB) "Core EQ can even out some of it." else "Core EQ would change very little."
            1 -> "Core EQ can ${moves[0]}."
            else -> "Core EQ can ${moves.dropLast(1).joinToString(", ")} and ${moves.last()}."
        }
        val cannot = dip?.let { i ->
            val region = Region.entries.first { hz[i] >= it.fromHz && hz[i] < it.toHz }
            " EQ can't fill a dip in ${region.label}, but moving the seat may help."
        }.orEmpty()
        return Text(title, "$plan$cannot $ending")
    }
}
