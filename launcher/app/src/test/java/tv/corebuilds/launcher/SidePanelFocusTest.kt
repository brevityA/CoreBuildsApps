package tv.corebuilds.launcher

import android.app.Activity
import android.widget.Button
import android.widget.FrameLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** An open panel holds focus even with no rows: otherwise OK presses the Home tile behind it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SidePanelFocusTest {
    @Test
    fun aPanelWithNoRowsKeepsFocusOffHome() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val home = Button(activity).apply { isFocusableInTouchMode = true }
        val panel = SidePanel(activity).apply { returnFocus = { home } }
        activity.setContentView(FrameLayout(activity).apply { addView(home); addView(panel) })
        home.requestFocus()

        var items = emptyList<PanelItem>()
        panel.open { PanelPage("E", "App switcher", items = items) }
        assertFalse("Home still has focus behind the panel", home.isFocused)
        assertTrue(panel.hasFocus())

        // The rows arrive: focus goes to the first, and the sheet is no longer a stop of its own.
        items = listOf(PanelItem("One") {}, PanelItem("Two") {})
        panel.refresh()
        assertEquals(0, panel.focusedIndex)

        panel.close()
        assertTrue(home.isFocused)
    }
}
