package tv.corebuilds.eq.dsp

import org.junit.Assert.assertEquals
import org.junit.Test

/** The short way round for clean lists must give what the full tidy gives. */
class ManualEqSanitizeTest {

    private val a = PeakingFilter(100.0, 1.0, 3.0)
    private val b = PeakingFilter(1_000.0, 1.0, -2.0)

    @Test
    fun `clean lists pass through and everything else is tidied`() {
        assertEquals(listOf(a, b), ManualEq.sanitize(listOf(a, b)))
        assertEquals(emptyList<PeakingFilter>(), ManualEq.sanitize(emptyList()))
        assertEquals("sorted", listOf(a, b), ManualEq.sanitize(listOf(b, a)))
        assertEquals("the last of two at one centre wins", listOf(a.copy(gain = 1.0)), ManualEq.sanitize(listOf(a, a.copy(gain = 1.0))))
        assertEquals("a silent band goes", listOf(b), ManualEq.sanitize(listOf(a.copy(gain = 0.01), b)))
        assertEquals("limited", ManualEq.MAX_GAIN_DB, ManualEq.sanitize(listOf(a.copy(gain = 40.0))).single().gain, 0.0)
        val nan = Double.NaN
        for (bad in listOf(a.copy(fc = nan), a.copy(q = nan), a.copy(gain = nan), a.copy(fc = 20.0), a.copy(fc = 9_000.0), a.copy(q = 9.0))) {
            assertEquals("$bad", listOf(b), ManualEq.sanitize(listOf(bad, b)))
        }
    }
}
