package tv.corebuilds.launcher

import android.view.KeyEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders of the regrouped Customise menu and the Remote buttons pages; checks a learned button is saved. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MenuShots {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before
    fun tv() = HomeHarness.prepareTv()

    private fun open(activity: LauncherActivity) {
        val button = HomeHarness.descendants(activity.window.decorView)
            .first { it.contentDescription == context.getString(R.string.customise_description) }
        button.requestFocus()
        button.performClick()
        HomeHarness.settle()
    }

    private fun click(activity: LauncherActivity, title: Int) {
        val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
        val label = context.getString(title)
        val row = HomeHarness.descendants(panel).first { it.isFocusable && it.contentDescription?.startsWith(label) == true }
        row.requestFocus()
        row.performClick()
        HomeHarness.settle()
    }

    @Test
    fun menus() {
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                open(activity)
                HomeHarness.render(activity, "mn-1-customise")
                click(activity, R.string.group_look)
                HomeHarness.render(activity, "mn-2-look")
                click(activity, R.string.group_colours)
                HomeHarness.render(activity, "mn-2b-colours")
                activity.handleBack()
                activity.handleBack()
                click(activity, R.string.group_top)
                HomeHarness.render(activity, "mn-2c-topbar")
                activity.handleBack()
                click(activity, R.string.group_layout)
                HomeHarness.render(activity, "mn-3-layout")
                activity.handleBack()
                click(activity, R.string.group_remote)
                HomeHarness.render(activity, "mn-4-remote")
                click(activity, R.string.remote_add)
                HomeHarness.render(activity, "mn-5-learn")
                // The red button, pressed on the remote while learning.
                HomeHarness.press(activity, KeyEvent.KEYCODE_PROG_RED)
                HomeHarness.render(activity, "mn-6-button")
                click(activity, R.string.remote_hold)
                HomeHarness.render(activity, "mn-7-actions")
                click(activity, R.string.remote_action_home)
                assertEquals(KeyAction.CoreHome, KeyRemap.find(activity, KeyEvent.KEYCODE_PROG_RED, Press.LONG))
                HomeHarness.render(activity, "mn-8-mapped")
            }
        }
    }
}
