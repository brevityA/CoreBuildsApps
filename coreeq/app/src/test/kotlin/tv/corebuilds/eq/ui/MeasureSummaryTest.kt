package tv.corebuilds.eq.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import tv.corebuilds.eq.dsp.SweepResult

class MeasureSummaryTest {

    private val hz = doubleArrayOf(40.0, 63.0, 100.0, 160.0, 500.0, 1000.0, 2000.0, 5000.0, 6300.0)

    private fun result(
        measured: (Double) -> Double, correction: (Double) -> Double = { -measured(it) / 2 }, snr: Double = 45.0,
        nulls: Set<Double> = emptySet(), floor: Double = 40.0
    ) = SweepResult(
        centresHz = hz, measuredDb = DoubleArray(hz.size) { measured(hz[it]) }, targetDb = DoubleArray(hz.size),
        correctionDb = DoubleArray(hz.size) { correction(hz[it]) }, nullMask = BooleanArray(hz.size) { hz[it] in nulls },
        minPhaseOk = BooleanArray(hz.size) { true }, rt60Seconds = 0.4, schroederHz = null, transitionHz = 300.0,
        rolloffHz = floor, floorHz = floor, snrDb = snr, latencyMs = 0.0, filters = emptyList(), preampDb = 0.0, fMaxHz = 6300.0
    )

    @Test fun `it names what stands out and what the correction does about it`() {
        val text = MeasureSummary.of(result({ if (it < 250) 5.0 else if (it > 4000) -2.4 else 0.0 }))
        assertEquals("Bass is boomy here", text.title)
        assertEquals("Core EQ can lower the bass and lift the treble a little. Clear recording.", text.detail)
    }

    @Test fun `one booming band is enough to say boomy`() {
        assertEquals("Bass is boomy here", MeasureSummary.of(result({ if (it == 63.0) 8.0 else 0.0 })).title)
    }

    @Test fun `treble and voices are named when they are the furthest off`() {
        assertEquals("Treble is dull here", MeasureSummary.of(result({ if (it > 4000) -5.0 else 1.0 })).title)
        assertEquals("Voices sit back here", MeasureSummary.of(result({ if (it in 250.0..4000.0) -4.0 else 0.0 })).title)
    }

    @Test fun `an even response is called even, not given a problem`() {
        val text = MeasureSummary.of(result({ 0.5 }))
        assertEquals("It already sounds even here", text.title)
        assertEquals("Core EQ would change very little. Clear recording.", text.detail)
    }

    @Test fun `bands the correction leaves alone do not make the headline`() {
        assertEquals("It already sounds even here", MeasureSummary.of(result({ if (it <= 63) -20.0 else 0.0 }, floor = 100.0)).title)
    }

    @Test fun `a dip EQ cannot fill is said, not hidden under an even headline`() {
        val text = MeasureSummary.of(result({ if (it == 100.0) -14.0 else 0.0 }, { 0.0 }, nulls = setOf(100.0)))
        assertEquals("Mostly even here", text.title)
        assertEquals("Core EQ would change very little. EQ can't fill a dip in the bass, but moving the seat may help. Clear recording.", text.detail)
    }

    @Test fun `ups and downs that cancel out are not called even`() {
        val text = MeasureSummary.of(result({ when (it) { 63.0 -> -5.5; 160.0 -> 5.5; else -> 0.0 } }))
        assertEquals("Mostly even here", text.title)
        assertEquals("Core EQ can even out some of it. Clear recording.", text.detail)
    }

    @Test fun `a noisy recording says to measure again`() {
        assertEquals(
            "Core EQ would change very little. The recording was noisy, so measure again in a quieter room.",
            MeasureSummary.of(result({ 0.0 }, snr = 24.0)).detail
        )
    }
}
