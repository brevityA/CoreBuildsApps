package tv.corebuilds.launcher

import android.app.Application
import android.content.Context
import android.view.KeyEvent
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The steps Undo keeps: one per change, a run of presses on one row as one, the oldest dropped. */
class UndoStepsTest {
    private var now = 0L
    private fun undo(max: Int = 3) = Undo<Int>(max = max, mergeMs = 1000, clock = { now })

    @Test
    fun nothingChangedIsNothingToUndo() {
        val u = undo()
        u.record(1, 1, "Shape")
        assertNull(u.peek())
    }

    @Test
    fun aRunOfPressesOnOneRowIsOneStep() {
        val u = undo()
        u.record(1, 2, "Shape"); now += 400
        u.record(2, 3, "Shape"); now += 400
        u.record(3, 4, "Shape")
        assertEquals(1, u.size)
        assertEquals(1, u.peek()!!.before)
    }

    @Test
    fun aRunThatEndsWhereItStartedLeavesNothing() {
        val u = undo()
        u.record(1, 2, "Clock"); now += 300
        u.record(2, 1, "Clock")
        assertEquals(0, u.size)
    }

    @Test
    fun anotherRowOrAPauseStartsANewStep() {
        val u = undo()
        u.record(1, 2, "Shape"); now += 300
        u.record(2, 3, "Dim"); now += 5000
        u.record(3, 4, "Dim")
        assertEquals(3, u.size)
        assertEquals(3, u.pop()!!.before)
        assertEquals(2, u.pop()!!.before)
        assertEquals("Shape", u.peek()!!.label)
    }

    @Test
    fun onlyTheLastFewAreKept() {
        val u = undo(max = 3)
        for (i in 0 until 5) { u.record(i, i + 1, "Row $i"); now += 5000 }
        assertEquals(3, u.size)
        assertEquals(listOf(4, 3, 2), generateSequence { u.pop()?.before }.toList())
    }
}

/** Undo on Home: a change made in Customise shows an Undo row that puts it back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UndoHomeTest {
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

    private fun row(panel: SidePanel, title: String): View? =
        HomeHarness.descendants(panel).firstOrNull { it.isFocusable && it.contentDescription?.toString().orEmpty().startsWith(title) }

    private fun holdMenu(activity: LauncherActivity) {
        val t = android.os.SystemClock.uptimeMillis()
        activity.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MENU, 0))
        activity.dispatchKeyEvent(KeyEvent(t, t + 500, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MENU, 1))
        activity.dispatchKeyEvent(KeyEvent(t, t + 600, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MENU, 0))
        HomeHarness.settle()
    }

    @Test
    fun aRunOfChangesOnOneRowIsUndoneInOne() = home { activity ->
        val before = LauncherPreferences.readSettings(activity).style.cardShape
        holdMenu(activity)
        val panel = panel(activity)
        row(panel, context.getString(R.string.group_look))!!.performClick()
        HomeHarness.settle()
        val shape = context.getString(R.string.card_shape)
        assertNull("nothing to undo yet", row(panel, context.getString(R.string.undo_title, shape)))
        row(panel, shape)!!.requestFocus()
        HomeHarness.settle()
        HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_RIGHT)
        HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_RIGHT)
        assertNotEquals(before, LauncherPreferences.readSettings(activity).style.cardShape)
        row(panel, context.getString(R.string.undo_title, shape))!!.performClick()
        HomeHarness.settle()
        assertEquals(before, LauncherPreferences.readSettings(activity).style.cardShape)
        // Both presses went back together, and nothing is left to undo.
        assertNull(row(panel, context.getString(R.string.undo_title, shape)))
        assertFalse(HomeHarness.descendants(panel).any { it.contentDescription?.toString().orEmpty().startsWith(context.getString(R.string.undo_title, "").trim().trimEnd(':')) })
    }

    @Test
    fun theUndoRowIsOnEveryCustomisePageAndThisScreen() = home { activity ->
        holdMenu(activity)
        val panel = panel(activity)
        row(panel, context.getString(R.string.group_look))!!.performClick()
        HomeHarness.settle()
        val shape = context.getString(R.string.card_shape)
        row(panel, shape)!!.requestFocus()
        HomeHarness.settle()
        HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_RIGHT)
        panel.back()
        HomeHarness.settle()
        assertEquals(context.getString(R.string.screen_title), panel.topTitle())
        assertTrue(row(panel, context.getString(R.string.undo_title, shape)) != null)
        row(panel, context.getString(R.string.screen_everything))!!.performClick()
        HomeHarness.settle()
        assertTrue(row(panel, context.getString(R.string.undo_title, shape)) != null)
    }
}
