package tv.corebuilds.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IdleTicksTest {
    @Test
    fun aClockFaceWithSecondsKeepsTheTickUntilNobodyIsThere() {
        assertEquals(1000L, IdleTicks.next(listOf(WidgetKind.CLOCK), 90_000L, 0L, seconds = true))
        assertEquals(IdleTicks.SLOW_TICK_MS, IdleTicks.next(listOf(WidgetKind.CLOCK), 90_000L, IdleTicks.SLOW_AFTER_MS, seconds = true))
        assertEquals(30_050L, IdleTicks.next(listOf(WidgetKind.CLOCK), 90_000L))
    }

    @Test fun statsOnScreenTicksEverySecond() {
        assertEquals(1000L, IdleTicks.next(listOf(WidgetKind.CLOCK, WidgetKind.STATS), 1_234L))
    }

    @Test fun aSecondsWidgetSlowsWhenNoOneHasPressedAKeyForThreeMinutes() {
        val stats = listOf(WidgetKind.STATS)
        assertEquals(1000L, IdleTicks.next(stats, 1_234L, idleMs = IdleTicks.SLOW_AFTER_MS - 1))
        assertEquals(IdleTicks.SLOW_TICK_MS, IdleTicks.next(stats, 1_234L, idleMs = IdleTicks.SLOW_AFTER_MS))
        // Without one, the minute tick is the same whether or not anyone is there.
        assertEquals(60_050L, IdleTicks.next(emptyList(), 10 * 60_000L, idleMs = 60 * 60_000L))
    }

    @Test fun otherwiseWaitsForTheNextMinute() {
        val now = 10 * 60_000L + 59_000L
        assertEquals(1_050L, IdleTicks.next(listOf(WidgetKind.CLOCK, WidgetKind.UP_NEXT, WidgetKind.NOW_PLAYING), now))
        assertEquals(60_050L, IdleTicks.next(emptyList(), 10 * 60_000L))
    }

    @Test fun driftGoesOutAndBackSlowAtTheEnds() {
        assertEquals(0f, IdleTicks.driftEase(0f), 1e-4f)
        assertEquals(1f, IdleTicks.driftEase(1f), 1e-4f)
        assertEquals(0f, IdleTicks.driftEase(1.9999f), 1e-3f)
        assertEquals(0.5f, IdleTicks.driftEase(0.5f), 1e-4f)
        assertTrue(IdleTicks.driftEase(0.05f) < 0.05f)
    }

    @Test fun driftStepsAreUnderAPixelAndAPauseNeverJumps() {
        val step = IdleTicks.driftPhase(0f, IdleTicks.DRIFT_FRAME_MS)
        // The fastest point: 6% zoom of a 1080-pixel-high picture. One step is a fraction of a pixel.
        val px = (IdleTicks.driftEase(0.5f + step) - IdleTicks.driftEase(0.5f)) * 0.06f * 1080f
        assertTrue("step $px px", px < 0.25f)
        assertEquals(IdleTicks.driftPhase(0.3f, 4 * IdleTicks.DRIFT_FRAME_MS), IdleTicks.driftPhase(0.3f, 3_600_000L), 1e-6f)
        assertTrue(IdleTicks.driftPhase(1.999f, 400L) < 0.01f)
    }
}
