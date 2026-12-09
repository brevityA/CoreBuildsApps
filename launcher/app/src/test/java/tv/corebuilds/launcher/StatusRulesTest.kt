package tv.corebuilds.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which status icon the top bar draws. */
class StatusRulesTest {
    @Test
    fun androidsFiveLevelsBecomeThreeBars() {
        assertEquals(1, StatusRules.bars(0, 4))
        assertEquals(1, StatusRules.bars(1, 4))
        assertEquals(2, StatusRules.bars(2, 4))
        assertEquals(3, StatusRules.bars(3, 4))
        assertEquals(3, StatusRules.bars(4, 4))
        // No scale reported: full bars rather than a false alarm.
        assertEquals(3, StatusRules.bars(0, 0))
    }

    @Test
    fun eachStateHasItsIcon() {
        assertEquals(R.drawable.status_wifi_1, StatusRules.networkIcon(NetState.WIFI, 1))
        assertEquals(R.drawable.status_wifi_3, StatusRules.networkIcon(NetState.WIFI, 3))
        assertEquals(R.drawable.status_ethernet, StatusRules.networkIcon(NetState.ETHERNET, 3))
        assertEquals(R.drawable.status_offline, StatusRules.networkIcon(NetState.OFFLINE, 3))
        assertNull(StatusRules.networkIcon(NetState.OTHER, 3))
    }
}
