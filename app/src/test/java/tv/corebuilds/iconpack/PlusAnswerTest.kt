package tv.corebuilds.iconpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What a Google Play answer means for the Premium page ([Plus.settled], [Plus.failed]). */
class PlusAnswerTest {

    private val unanswered = listOf(PlusState.Loading, PlusState.Away, PlusState.Unavailable(),
                                    PlusState.Unavailable(notSoldHere = true))

    @Test
    fun `an owner stays an owner while Google Play is away`() {
        for (answer in unanswered) assertEquals("$answer", PlusState.Owned, Plus.settled(answer, owned = true))
        assertEquals(PlusState.Owned, Plus.settled(null, owned = true))
    }

    @Test
    fun `without a purchase the answer shows as it is`() {
        for (answer in unanswered) assertEquals(answer, Plus.settled(answer, owned = false))
        assertNull(Plus.settled(null, owned = false))
    }

    @Test
    fun `what Google Play does say is never overruled`() {
        for (answer in listOf(PlusState.ForSale("$4.99"), PlusState.Pending, PlusState.Owned)) {
            assertEquals(answer, Plus.settled(answer, owned = true))
            assertEquals(answer, Plus.settled(answer, owned = false))
        }
    }

    @Test
    fun `a passing failure can be tried again and a lasting one cannot`() {
        // Timeout, disconnected, service unavailable, error, network error.
        for (code in listOf(-3, -1, 2, 6, 12)) assertEquals("$code", PlusState.Away, Plus.failed(code))
        // Feature not supported, billing unavailable, item unavailable, developer error.
        for (code in listOf(-2, 3, 4, 5)) assertEquals("$code", PlusState.Unavailable(), Plus.failed(code))
    }

    @Test
    fun `an extra is found by its key, and only priority needs the purchase itself`() {
        for (extra in Plus.Extra.values()) assertEquals(extra, Plus.Extra.byKey(extra.key))
        assertNull(Plus.Extra.byKey(null))
        assertNull(Plus.Extra.byKey("something else"))
        assertEquals(listOf(Plus.Extra.PRIORITY), Plus.Extra.values().filter { it.purchase })
    }
}
