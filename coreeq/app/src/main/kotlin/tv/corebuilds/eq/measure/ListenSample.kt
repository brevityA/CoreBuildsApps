package tv.corebuilds.eq.measure

import tv.corebuilds.eq.dsp.DspConstants
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The short loop "Listen first" plays: bass, chords, a tune in the voice range
 * and soft hats, so a change in any part of the curve can be heard. Generated
 * here rather than shipped as a recording. Every note wraps past the end, so
 * the loop has no seam.
 */
object ListenSample {

    const val SECONDS = 8.0
    private const val PEAK = 0.4
    private const val BEAT = 0.5

    fun render(fs: Int = DspConstants.FS): ShortArray {
        val mix = DoubleArray((SECONDS * fs).roundToInt())
        // Four two-second bars: A minor, F, C, G. Semitones from A4 (440 Hz).
        val roots = intArrayOf(-36, -40, -45, -38)
        val chords = arrayOf(intArrayOf(-12, -9, -5), intArrayOf(-16, -12, -9), intArrayOf(-9, -5, -2), intArrayOf(-14, -10, -7))
        val tune = intArrayOf(0, 3, 7, 3, 8, 7, 3, 0, 3, 7, 10, 7, 5, 2, -2, 2)
        for (bar in 0 until 4) {
            val start = bar * 2.0
            for (hit in doubleArrayOf(0.0, 0.75, 1.0)) note(mix, fs, start + hit, hz(roots[bar]), 0.7, 0.55, 5)
            for (n in chords[bar]) note(mix, fs, start, hz(n), 1.8, 0.16, 6)
            for (beat in 0 until 4) {
                note(mix, fs, start + beat * BEAT, hz(tune[bar * 4 + beat]), 0.45, 0.30, 8)
            }
        }
        val random = Random(7)
        for (eighth in 0 until 32) hat(mix, fs, eighth * BEAT / 2, if (eighth % 2 == 0) 0.22 else 0.38, random)
        val scale = PEAK / mix.maxOf { abs(it) }
        return ShortArray(mix.size) { (mix[it] * scale * Short.MAX_VALUE).roundToInt().toShort() }
    }

    private fun hz(semitones: Int) = 440.0 * 2.0.pow(semitones / 12.0)

    /** A plucked note: harmonics falling as 1/n, a 5 ms attack, and a decay that ends at zero. */
    private fun note(mix: DoubleArray, fs: Int, at: Double, hz: Double, seconds: Double, level: Double, harmonics: Int) {
        val from = (at * fs).roundToInt()
        val length = (seconds * fs).roundToInt()
        for (i in 0 until length) {
            val t = i.toDouble() / fs
            var v = 0.0
            for (h in 1..harmonics) v += sin(2 * PI * hz * h * t) / h
            mix[(from + i) % mix.size] += v * level * envelope(i, length, fs, 3.0)
        }
    }

    private fun hat(mix: DoubleArray, fs: Int, at: Double, level: Double, random: Random) {
        val from = (at * fs).roundToInt()
        val length = (0.06 * fs).roundToInt()
        var last = 0.0
        for (i in 0 until length) {
            val white = random.nextGaussian()
            mix[(from + i) % mix.size] += (white - last) * level * envelope(i, length, fs, 6.0)
            last = white
        }
    }

    private fun envelope(i: Int, length: Int, fs: Int, decay: Double): Double {
        val attack = minOf(1.0, i / (0.005 * fs))
        val left = (length - i).toDouble() / length
        return attack * exp(-decay * (1 - left)) * minOf(1.0, left * 20)
    }
}
