package tv.corebuilds.eq.ui.screens

import android.view.FocusFinder
import android.view.View
import android.view.ViewGroup
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings
import tv.corebuilds.eq.R
import tv.corebuilds.eq.SetupActivity

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = ScreenHarness.TV)
class SetupScreenTest {

    @Before
    fun tv() {
        ScreenHarness.prepareTv()
        ScreenSeed.measuredRoom()
        // Nothing left to turn on: the first rows then have no buttons.
        ShadowSettings.setCanDrawOverlays(true)
    }

    @Test
    fun `the remote reaches the rows when none of the first ones has a button`() {
        val controller = Robolectric.buildActivity(SetupActivity::class.java).setup()
        try {
            val activity = controller.get()
            val rows = activity.findViewById<ViewGroup>(R.id.setup_rows)
            val root = activity.window.decorView as ViewGroup
            val up = FocusFinder.getInstance().findNextFocus(root, activity.findViewById(R.id.btn_setup_check), View.FOCUS_UP)
            assertNotNull("Up from Check again goes nowhere", up)
            assertTrue(generateSequence(up) { it.parent as? View }.any { it === rows })
            assertTrue("the first row can hold focus", rows.getChildAt(0).hasFocusable())
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
