package tv.corebuilds.eq.apply

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutputMixRetryTest {
    @Test fun `each refusal waits longer, then only a reset asks again`() {
        val retry = OutputMixRetry(longArrayOf(10, 60))
        assertTrue(retry.mayTry(0))
        assertEquals(10L, retry.refused(100))
        assertFalse(retry.mayTry(109))
        assertTrue(retry.mayTry(110))
        assertEquals(60L, retry.refused(110))
        assertFalse(retry.mayTry(169))
        assertTrue(retry.mayTry(170))
        assertNull(retry.refused(170))
        assertFalse(retry.mayTry(Long.MAX_VALUE - 1))
        retry.reset()
        assertTrue(retry.mayTry(171))
        assertEquals("the waits start over", 10L, retry.refused(200))
    }
}
