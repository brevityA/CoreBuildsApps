package tv.corebuilds.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Motion feel: the look's own timing by default, one shared feel when chosen, and kept across a restart. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MotionFeelTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun theLooksOwnFeelChangesNothing() {
        LauncherTheme.entries.forEach { theme ->
            val look = Look.of(theme)
            assertSame(look, look.withFeel(MotionFeel.LOOK))
        }
    }

    @Test
    fun aChosenFeelIsTheSameOnEveryLook() {
        LauncherTheme.entries.forEach { theme ->
            val felt = Look.of(theme).withFeel(MotionFeel.SNAPPY)
            assertEquals(120L, felt.focusMs)
            assertSame(MotionFeel.SNAPPY.curve, felt.curve)
            // Only timing moves: the focus style and scale stay the look's.
            assertEquals(Look.of(theme).focus, felt.focus)
        }
        assertTrue(MotionFeel.CALM.riseMs > MotionFeel.LOOK.riseMs)
        assertTrue(MotionFeel.SNAPPY.riseMs < MotionFeel.LOOK.riseMs)
    }

    @Test
    fun theFeelIsSavedAndReadBack() {
        val p = context.getSharedPreferences("motion_feel_test", Context.MODE_PRIVATE)
        val e = p.edit()
        StyleSettings(feel = MotionFeel.CALM).write(e)
        e.commit()
        assertEquals(MotionFeel.CALM, StyleSettings.read(p).feel)
        p.edit().putString("motion_feel", "NOT_A_FEEL").commit()
        assertEquals(MotionFeel.LOOK, StyleSettings.read(p).feel)
    }
}
