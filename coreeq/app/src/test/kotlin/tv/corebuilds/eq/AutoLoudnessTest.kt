package tv.corebuilds.eq

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.corebuilds.eq.apply.BandMapping
import tv.corebuilds.eq.apply.DpBandLayout
import tv.corebuilds.eq.apply.ToneLayers
import tv.corebuilds.eq.dsp.LoudnessCompensation
import tv.corebuilds.eq.dsp.ManualEq
import kotlin.math.abs

/**
 * Auto loudness (roadmap AL). From 1.10.2 to 1.14.0 a band index was compared
 * with a frequency, so every frequency got the last band's gain and the
 * headroom shift removed it. The corrected lookup is the default; the old
 * one is kept, bit for bit, for a stored "on" from those builds.
 */
class AutoLoudnessTest {

    private val dp = DpBandLayout.specs().map { it.centerHz }
    private val gains = LoudnessCompensation.bandGains(20.0, 1.0)
    private val room = LegacyGoldenFixtures.roomWithManual.copy(manualFilters = emptyList())
    private fun fullRange() = room.copy(rolloffHz = 0.0)

    @Test fun `each manual band gets its own gain, and nothing jumps between them`() {
        val layers = ToneLayers(loudnessBandGains = gains)
        assertTrue("the bass lift is real: ${gains[0]}", gains[0] > 5.0)
        ManualEq.BAND_CENTRES_HZ.forEachIndexed { i, hz -> assertEquals("$hz Hz", gains[i], layers.responseDb(fullRange(), hz), 1e-9) }
        assertEquals("flat below the first band", gains.first(), layers.responseDb(fullRange(), 10.0), 1e-9)
        assertEquals("flat above the last band", gains.last(), layers.responseDb(fullRange(), 20_000.0), 1e-9)
        var previous = layers.responseDb(fullRange(), 20.0)
        var hz = 20.0
        while (hz < 20_000.0) {
            hz *= 1.01
            val now = layers.responseDb(fullRange(), hz)
            assertTrue("a ${abs(now - previous)} dB jump at $hz Hz", abs(now - previous) < 0.25)
            previous = now
        }
    }

    @Test fun `it changes the applied shape in favour of the bass and never boosts a band`() {
        val off = BandMapping.gainsDb(fullRange(), dp, ToneLayers())
        val on = BandMapping.gainsDb(fullRange(), dp, ToneLayers(loudnessBandGains = gains))
        fun bassOverMid(g: DoubleArray): Double {
            val bass = dp.indices.minByOrNull { abs(dp[it] - 63.0) }!!
            val mid = dp.indices.minByOrNull { abs(dp[it] - 1_000.0) }!!
            return g[bass] - g[mid]
        }
        assertTrue("bass rose ${bassOverMid(on) - bassOverMid(off)} dB against 1 kHz", bassOverMid(on) - bassOverMid(off) > 3.0)
        assertTrue(on.all { it.isFinite() && it <= 1e-9 })
    }

    @Test fun `it does not lift what the speaker cannot play`() {
        val small = room.copy(rolloffHz = 120.0)
        val layers = ToneLayers(loudnessBandGains = gains)
        for (hz in listOf(31.0, 63.0, 80.0)) assertEquals("$hz Hz", 0.0, layers.responseDb(small, hz), 1e-9)
        assertEquals(layers.responseDb(fullRange(), 125.0), layers.responseDb(small, 125.0), 1e-9)
    }

    @Test fun `nothing is added at the reference volume`() {
        val layers = ToneLayers(loudnessBandGains = LoudnessCompensation.bandGains(0.0, 1.0))
        for (hz in dp) assertEquals(0.0, layers.responseDb(room, hz), 0.0)
    }

    @Test fun `the old version is kept exactly for a stored on`() {
        val old = ToneLayers(loudnessBandGains = gains, loudnessLegacy = true)
        for (hz in dp) assertEquals(gains.last(), old.responseDb(room, hz), 0.0)
        for (side in BandMapping.AbSide.entries) {
            val off = BandMapping.gainsDb(room, dp, ToneLayers(), side)
            val on = BandMapping.gainsDb(room, dp, old, side)
            assertTrue("$side", dp.indices.all { abs(on[it] - off[it]) <= 1e-9 })
        }
        assertEquals("the status line must not claim it", "", old.label(room))
    }

    @Test fun `choosing the corrected version reads as a change`() {
        val old = ToneLayers(loudnessBandGains = gains, loudnessLegacy = true)
        assertFalse(old == old.copy(loudnessLegacy = false))
    }
}
