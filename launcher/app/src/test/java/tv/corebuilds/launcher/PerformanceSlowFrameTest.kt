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

    @Test fun autoStepsDownAtTheSecondSlowWindowRunning() {
        val run = Performance.SlowRun()
        assertEquals("one is forgiven", false, run.add(slow = true, moves = 9))
        assertEquals(true, run.add(slow = true, moves = 9))
        assertEquals("and it starts over", false, run.add(slow = true, moves = 9))
    }

    @Test fun onlyAGoodWindowWithScrollingClearsTheFirst() {
        val run = Performance.SlowRun()
        run.add(slow = true, moves = 9)
        assertEquals(false, run.add(slow = false, moves = 0))
        assertEquals("sitting still cleared nothing", true, run.add(slow = true, moves = 9))
        run.add(slow = true, moves = 9)
        run.add(slow = false, moves = 5)
        assertEquals(false, run.add(slow = true, moves = 9))
    }
}
