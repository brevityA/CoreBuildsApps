package tv.corebuilds.launcher

import android.app.Application
import android.content.Context
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.corebuilds.launcher.HomeHarness.focused
import tv.corebuilds.launcher.HomeHarness.press

/**
 * Edit what you are looking at: Menu on anything opens its own settings, holding Menu (or
 * holding OK on the gear) opens This screen, and This screen leads back to what you were on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenPageTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun tv() = HomeHarness.prepareTv()

    private fun home(block: (LauncherActivity) -> Unit) {
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity {
                HomeHarness.waitForApps(it)
                block(it)
            }
        }
    }

    private fun panel(activity: LauncherActivity) =
        HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()

    // Section headings are drawn in capitals: compared without case.
    private fun texts(view: View) = HomeHarness.descendants(view).filterIsInstance<TextView>().map { it.text.toString().lowercase() }.toList()

    private fun button(activity: LauncherActivity, description: Int): View =
        HomeHarness.descendants(activity.window.decorView).first { it.contentDescription == context.getString(description) }

    private fun row(panel: SidePanel, title: String): View =
        HomeHarness.descendants(panel).first { it.isFocusable && it.contentDescription?.toString().orEmpty().startsWith(title) }

    private fun holdMenu(activity: LauncherActivity) {
        val t = android.os.SystemClock.uptimeMillis()
        activity.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MENU, 0))
        activity.dispatchKeyEvent(KeyEvent(t, t + 500, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MENU, 1))
        activity.dispatchKeyEvent(KeyEvent(t, t + 550, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MENU, 2))
        activity.dispatchKeyEvent(KeyEvent(t, t + 600, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MENU, 0))
        HomeHarness.settle()
    }

    @Test
    fun menuOnAnAppOpensThatAppsPage() = home { activity ->
        val card = focused(activity) as AppCard
        press(activity, KeyEvent.KEYCODE_MENU)
        val panel = panel(activity)
        assertTrue(panel.isOpen)
        assertEquals(PanelForm.MENU, panel.form)
        assertTrue(context.getString(R.string.app_more_title).lowercase() in texts(panel))
        assertEquals(card.app.label, panel.topTitle())
    }

    @Test
    fun holdingMenuOpensThisScreenWithTheCardFirst() = home { activity ->
        val card = focused(activity) as AppCard
        holdMenu(activity)
        val panel = panel(activity)
        assertEquals(context.getString(R.string.screen_title), panel.topTitle())
        val seen = texts(panel)
        for (expected in listOf(R.string.screen_section_focus, R.string.group_top, R.string.group_layout, R.string.group_background,
                                R.string.group_look, R.string.screen_everything)) {
            assertTrue("This screen lacks ${context.getString(expected)}", context.getString(expected).lowercase() in seen)
        }
        assertTrue("This screen should name ${card.app.label}", card.app.label.lowercase() in seen)
        // Letting go of Menu did not also open the app's page over it.
        assertEquals(context.getString(R.string.screen_title), panel.topTitle())
        // Its first row is the card: OK opens that app's page.
        row(panel, card.app.label).performClick()
        HomeHarness.settle()
        assertEquals(card.app.label, panel.topTitle())
    }

    @Test
    fun menuOnSearchOpensTheTopBar() = home { activity ->
        button(activity, R.string.search_description).requestFocus()
        HomeHarness.settle()
        press(activity, KeyEvent.KEYCODE_MENU)
        val panel = panel(activity)
        assertEquals(context.getString(R.string.group_top), panel.topTitle())
        // Back goes to the rest of Customise, not out of it.
        panel.back()
        HomeHarness.settle()
        assertEquals(context.getString(R.string.customise_title), panel.topTitle())
    }

    @Test
    fun holdOkOnTheGearOpensThisScreenWithTheCardYouLeft() = home { activity ->
        val card = focused(activity) as AppCard
        val gear = button(activity, R.string.customise_description)
        gear.requestFocus()
        HomeHarness.settle()
        gear.performLongClick()
        HomeHarness.settle()
        val panel = panel(activity)
        assertEquals(context.getString(R.string.screen_title), panel.topTitle())
        assertTrue(card.app.label.lowercase() in texts(panel))
    }

    @Test
    fun everythingElseIsTheWholeOfCustomise() = home { activity ->
        holdMenu(activity)
        val panel = panel(activity)
        row(panel, context.getString(R.string.screen_everything)).performClick()
        HomeHarness.settle()
        assertEquals(context.getString(R.string.customise_title), panel.topTitle())
        panel.back()
        HomeHarness.settle()
        assertEquals(context.getString(R.string.screen_title), panel.topTitle())
    }

    @Test
    fun onSomethingWithNoSettingsThisScreenDoesNotNameAnotherCard() = home { activity ->
        val card = focused(activity) as AppCard
        button(activity, R.string.search_description).requestFocus()
        HomeHarness.settle()
        holdMenu(activity)
        val panel = panel(activity)
        assertEquals(context.getString(R.string.screen_title), panel.topTitle())
        val seen = texts(panel)
        assertTrue(context.getString(R.string.screen_section_focus).lowercase() !in seen)
        assertTrue(card.app.label.lowercase() !in seen)
    }
}
