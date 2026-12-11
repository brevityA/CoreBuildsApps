package tv.corebuilds.launcher

import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The code box Core Keys draws over the TV's pairing screen: keys, states, and how it looks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PairCodeBoxTest {
    @Before
    fun tv() = HomeHarness.prepareTv()

    private fun key(box: PairCodeBox, code: Int) {
        box.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        box.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    @Test
    fun theRemoteTypesACodeAndOkSendsIt() {
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                val sent = ArrayList<String>()
                var cancelled = false
                val box = PairCodeBox(activity, { sent += it }) { cancelled = true }
                (activity.window.decorView as ViewGroup).addView(box, FrameLayout.LayoutParams(-1, -1))
                HomeHarness.settle()
                HomeHarness.render(activity, "pair-code-empty")
                // Number keys type and move on; Up and Down step a digit; Left goes back.
                listOf(KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_2).forEach { key(box, it) }
                repeat(9) { key(box, KeyEvent.KEYCODE_DPAD_UP) }
                key(box, KeyEvent.KEYCODE_DPAD_DOWN)
                key(box, KeyEvent.KEYCODE_DPAD_RIGHT)
                key(box, KeyEvent.KEYCODE_1)
                key(box, KeyEvent.KEYCODE_3)
                assertEquals("482813", box.code)
                assertEquals(listOf("482813"), sent)
                // While pairing, the remote does nothing.
                box.show(AdbSetup.PAIRING, "")
                key(box, KeyEvent.KEYCODE_BACK)
                assertTrue(!cancelled)
                box.show(AdbSetup.WRONG, "")
                HomeHarness.settle()
                HomeHarness.render(activity, "pair-code-wrong")
                assertEquals("000000", box.code)
                box.show(AdbSetup.DONE, "4/4")
                HomeHarness.settle()
                HomeHarness.render(activity, "pair-code-done")
                assertEquals(emptyList<String>(), HomeHarness.textProblems(activity).filter { "code" in it.lowercase() || "pair" in it.lowercase() })
                key(box, KeyEvent.KEYCODE_BACK)
            }
        }
    }
}
