package tv.corebuilds.eq.measure

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.corebuilds.eq.dsp.Fft
import kotlin.math.abs
import kotlin.math.log10

class ListenSampleTest {

    private val fs = 48_000
    private val pcm = ListenSample.render(fs)

    @Test fun `it is one loop, loud enough and never clipping`() {
        assertEquals((ListenSample.SECONDS * fs).toInt(), pcm.size)
        val peak = pcm.maxOf { abs(it.toInt()) } / 32768.0
        assertEquals(0.4, peak, 0.01)
        assertArrayEquals("the same sample every time, so two listens compare", pcm, ListenSample.render(fs))
    }

    @Test fun `the end runs into the start without a click`() {
        val largestStep = pcm.toList().zipWithNext { a, b -> abs(a - b) }.max()
        assertTrue(abs(pcm.first() - pcm.last()) <= largestStep)
    }

    @Test fun `bass, voices and treble are all there to be heard`() {
        val n = 1 shl 18
        val re = DoubleArray(n) { pcm[it] / 32768.0 }
        val im = DoubleArray(n)
        Fft.transform(re, im)
        fun share(from: Double, to: Double): Double {
            fun energy(a: Double, b: Double) =
                ((a * n / fs).toInt()..(b * n / fs).toInt()).sumOf { re[it] * re[it] + im[it] * im[it] }
            return 10 * log10(energy(from, to) / energy(20.0, 20_000.0))
        }
        val shares = listOf(share(20.0, 250.0), share(250.0, 4000.0), share(4000.0, 12_000.0))
        for (db in shares) assertTrue("bass, voices, treble: $shares dB of the whole", db > -25)
    }
}
