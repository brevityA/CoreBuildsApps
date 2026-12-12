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

    @Test
    fun wifiThatReachesNoInternetSaysSoAndDisconnectingIsOffline() {
        // internet, validated, wifi, ethernet
        assertEquals(NetState.WIFI, StatusRules.state(true, true, true, false))
        assertEquals(NetState.WIFI_NO_INTERNET, StatusRules.state(true, false, true, false))
        assertEquals(NetState.ETHERNET, StatusRules.state(true, false, false, true))
        assertEquals(NetState.OFFLINE, StatusRules.state(false, false, false, false))
        assertEquals(NetState.OFFLINE, StatusRules.state(null))
        assertEquals(R.drawable.status_wifi_alert, StatusRules.networkIcon(NetState.WIFI_NO_INTERNET, 3))
        assertEquals(true, StatusRules.warn(NetState.WIFI_NO_INTERNET))
        assertEquals(true, StatusRules.warn(NetState.OFFLINE))
        assertEquals(false, StatusRules.warn(NetState.WIFI))
    }
}
