package tv.corebuilds.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class PerformanceSlowFrameTest {
    @Test fun sixtyHertzIsTheOld33Ms() = assertEquals(33_333_333L, Performance.slowFrameNs(60f))

    @Test fun fiftyHertzPanelGets40Ms() = assertEquals(40_000_000L, Performance.slowFrameNs(50f))

    @Test fun oneTwentyHertzGets16Ms() = assertEquals(16_666_666L, Performance.slowFrameNs(120f))

    @Test fun missingOrNonsenseRateReadsAsSixty() {
        assertEquals(33_333_333L, Performance.slowFrameNs(null))
        assertEquals(33_333_333L, Performance.slowFrameNs(0f))
        assertEquals(33_333_333L, Performance.slowFrameNs(1000f))
    }
}
