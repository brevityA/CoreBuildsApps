package tv.corebuilds.launcher

import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Rows under the headline, filling the screen, locked to the bottom, and centred or right-aligned. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LayoutShots {
    @Before
    fun tv() = HomeHarness.prepareTv()

    private fun shot(name: String, settings: HomeSettings, check: (LauncherActivity) -> Unit = {}) {
        // These shots are of the rows: run them on Rows (new installs start on Control Room).
        LauncherPreferences.saveSettings(ApplicationProvider.getApplicationContext(), settings.copy(homeLayout = HomeLayout.ROWS))
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                HomeHarness.settle()
                HomeHarness.render(activity, name)
                check(activity)
            }
        }
    }

    @Test
    fun layouts() {
        // Fewer rows, so Bottom and the alignments have room to show.
        val few = HomeSettings(showAllApps = false, showRecents = false)
        shot("layout-1-fill", few.copy(rowsPlace = RowsPlace.FILL))
        shot("layout-2-bottom", few.copy(rowsPlace = RowsPlace.BOTTOM)) { activity ->
            val shelves = HomeHarness.descendants(activity.window.decorView).filterIsInstance<android.widget.ScrollView>().first()
            val content = shelves.getChildAt(0)
            // The stack ends at the screen's bottom, not halfway up it.
            assertTrue("rows end near the bottom", shelves.top + content.height >= activity.window.decorView.height - 4)
        }
        shot("layout-3-centre", few.copy(rowsAlign = RowsAlign.CENTRE))
        shot("layout-4-right-bottom", few.copy(rowsAlign = RowsAlign.RIGHT, rowsPlace = RowsPlace.BOTTOM))
    }

    @Test
    fun scrolling() {
        fun shelves(activity: LauncherActivity) = HomeHarness.descendants(activity.window.decorView).filterIsInstance<android.widget.ScrollView>().first()
        fun blocks(activity: LauncherActivity) = shelves(activity).getChildAt(0).let { it as android.view.ViewGroup }.let { g -> (0 until g.childCount).map { g.getChildAt(it) } }
        // Snap: two rows down, the page has scrolled so the focused row sits on the line.
        shot("scroll-1-snap", HomeSettings()) { activity ->
            repeat(2) { HomeHarness.press(activity, android.view.KeyEvent.KEYCODE_DPAD_DOWN) }
            HomeHarness.settle()
            HomeHarness.render(activity, "scroll-1-snap")
            assertTrue("snap scrolls", shelves(activity).scrollY > 0)
        }
        // Glide with Dim: one row down, the page moves only as far as the card needs to show whole, and the row above is dimmed, not gone.
        shot("scroll-2-glide-dim", HomeSettings(scrollMode = ScrollMode.GLIDE, rowsAbove = RowsAbove.DIM)) { activity ->
            HomeHarness.press(activity, android.view.KeyEvent.KEYCODE_DPAD_DOWN)
            HomeHarness.settle()
            HomeHarness.render(activity, "scroll-2-glide-dim")
            val card = HomeHarness.focused(activity)!!
            val at = android.graphics.Rect().also { card.getDrawingRect(it); (shelves(activity).getChildAt(0) as android.view.ViewGroup).offsetDescendantRectToMyCoords(card, it) }
            val moved = shelves(activity).scrollY
            val need = (at.bottom - shelves(activity).height).coerceAtLeast(0)
            assertTrue("the card shows whole", moved >= need && at.top >= moved)
            assertTrue("glide moves no further than it must ($moved for $need)", moved <= need + activity.dp(LauncherActivity.CARD_PAD_DP))
            val first = blocks(activity).first { it.height > 0 }
            assertTrue("row above dimmed (${first.alpha})", first.alpha in 0.3f..0.4f)
        }
        // Glide with Hide: the row above is gone.
        shot("scroll-3-glide-hide", HomeSettings(scrollMode = ScrollMode.GLIDE, rowsAbove = RowsAbove.HIDE, edgeFade = EdgeFade.LONG)) { activity ->
            HomeHarness.press(activity, android.view.KeyEvent.KEYCODE_DPAD_DOWN)
            HomeHarness.settle()
            HomeHarness.render(activity, "scroll-3-glide-hide")
            assertTrue("row above hidden", blocks(activity).first { it.height > 0 }.alpha == 0f)
        }
    }

    @Test
    fun addAppsPicker() {
        shot("picker-0-home", HomeSettings()) { activity ->
            HomeHarness.descendants(activity.window.decorView).filterIsInstance<AddCard>().first().performClick()
            HomeHarness.settle()
            HomeHarness.render(activity, "picker-1-open")
            val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
            repeat(3) { panel.move(android.view.View.FOCUS_RIGHT); HomeHarness.settle() }
            HomeHarness.render(activity, "picker-2-jumped")
            // OK on a row in the A–Z list adds it, and focus stays on that app.
            val before = activity.window.currentFocus?.contentDescription?.toString().orEmpty()
            activity.window.currentFocus?.performClick()
            HomeHarness.waitForApps(activity)
            val after = activity.window.currentFocus?.contentDescription?.toString().orEmpty()
            assertTrue("focus stayed on ${before.substringBefore('.')}, now $after", after.startsWith(before.substringBefore('.')))
            HomeHarness.render(activity, "picker-3-added")
        }
    }
}
