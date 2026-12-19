package tv.corebuilds.launcher

import android.app.Activity
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** App opening: Grow by default, kept across a restart, shared in a look, and nothing at all with animations off. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LaunchMotionTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun reset() {
        Motion.level = MotionLevel.FULL
        Motion.launch = LaunchStyle.GROW
    }

    @Test
    fun growIsTheDefaultSoUpdatesOpenAppsAsBefore() {
        assertEquals(LaunchStyle.GROW, StyleSettings().launch)
    }

    @Test
    fun theStyleIsSavedAndReadBack() {
        val p = context.getSharedPreferences("launch_style_test", Context.MODE_PRIVATE)
        val e = p.edit()
        StyleSettings(launch = LaunchStyle.COVER).write(e)
        e.commit()
        assertEquals(LaunchStyle.COVER, StyleSettings.read(p).launch)
        p.edit().putString(StyleSettings.KEY_LAUNCH, "NOT_A_STYLE").commit()
        assertEquals(LaunchStyle.GROW, StyleSettings.read(p).launch)
    }

    @Test
    fun theStyleTravelsWithASharedLook() {
        assertTrue(LookShare.isLookKey(StyleSettings.KEY_LAUNCH))
    }

    @Test
    fun everyStyleOpensWithoutACard() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        LaunchStyle.entries.forEach { assertNotNull(it.name, LaunchMotion.options(activity, null, it)) }
    }

    @Test
    fun animationsOffMeansACutAndNoCover() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        Motion.level = MotionLevel.OFF
        LaunchStyle.entries.forEach { assertNull(it.name, LaunchMotion.options(activity, null, it)) }
        assertFalse(LaunchMotion.drawsCover(LaunchStyle.COVER))
        Motion.level = MotionLevel.FULL
        assertTrue(LaunchMotion.drawsCover(LaunchStyle.COVER))
        assertFalse(LaunchMotion.drawsCover(LaunchStyle.ZOOM))
    }

    @Test
    fun coverFollowsTheMotionFeel() {
        assertTrue(LaunchMotion.coverMs(MotionFeel.SNAPPY) < LaunchMotion.coverMs(MotionFeel.LOOK))
        assertTrue(LaunchMotion.coverMs(MotionFeel.CALM) > LaunchMotion.coverMs(MotionFeel.LOOK))
    }
}
