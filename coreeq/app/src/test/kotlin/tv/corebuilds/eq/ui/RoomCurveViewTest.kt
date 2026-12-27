package tv.corebuilds.eq.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Home's curve is smooth, but it may not draw a peak or dip that was not measured. */
class RoomCurveViewTest {

    @Test fun `the line stays between neighbouring points`() {
        val x = floatArrayOf(0f, 10f, 20f, 35f, 40f, 60f, 70f)
        val y = floatArrayOf(0f, 1f, 30f, 31f, -20f, -20f, 5f)
        val slope = RoomCurveView.monotoneSlopes(x, y)
        for (i in 1 until x.size) {
            val third = (x[i] - x[i - 1]) / 3f
            val c1 = y[i - 1] + slope[i - 1] * third
            val c2 = y[i] - slope[i] * third
            for (step in 0..50) {
                val t = step / 50f
                val u = 1 - t
                val value = u * u * u * y[i - 1] + 3 * u * u * t * c1 + 3 * u * t * t * c2 + t * t * t * y[i]
                assertTrue("segment $i at $t: $value", value in minOf(y[i - 1], y[i]) - 0.01f..maxOf(y[i - 1], y[i]) + 0.01f)
            }
        }
    }

    @Test fun `a room that hits its target is drawn as the straight line`() {
        val target = doubleArrayOf(6.0, 0.0, -3.0)
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 0.0), RoomCurveView.against(target, target.copyOf()), 0.0)
        assertArrayEquals(doubleArrayOf(2.0, 0.0, 1.0), RoomCurveView.against(doubleArrayOf(8.0, 0.0, -2.0), target), 0.0)
        assertArrayEquals(doubleArrayOf(8.0, 0.0, -2.0), RoomCurveView.against(doubleArrayOf(8.0, 0.0, -2.0), null), 0.0)
    }

    @Test fun `peaks and dips are flat, one point alone has no slope`() {
        assertEquals(0f, RoomCurveView.monotoneSlopes(floatArrayOf(0f, 1f, 2f), floatArrayOf(0f, 5f, 0f))[1], 0f)
        assertEquals(0f, RoomCurveView.monotoneSlopes(floatArrayOf(3f), floatArrayOf(4f))[0], 0f)
    }
}
