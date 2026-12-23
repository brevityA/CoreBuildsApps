package tv.corebuilds.launcher

import android.view.KeyEvent
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** First-run setup: it opens on a fresh install, walks with the remote, and stays done. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SetupShots {
    @Before
    fun tv() {
        HomeHarness.prepareTv()
        Setup.markDone(ApplicationProvider.getApplicationContext(), false)
    }

    private fun texts(activity: LauncherActivity) =
        HomeHarness.descendants(activity.window.decorView).filterIsInstance<TextView>().filter { it.isShown }
            // No-break spaces only steer line breaks (the welcome headline keeps "Core Builds way" together).
            .map { it.text.toString().replace('\u00A0', ' ') }

    @Test
    fun setupWalksFromWelcomeToTheTour() {
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                HomeHarness.settle()
                assertTrue("setup opens on a fresh install: ${texts(activity).take(40)}", texts(activity).contains("Your TV, the Core Builds way"))
                HomeHarness.render(activity, "setup-1-welcome")

                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
                // Simple or full: Full, the first answer, asks everything.
                assertTrue(texts(activity).contains(activity.getString(R.string.simple_setup_title)))
                HomeHarness.render(activity, "setup-1a-how-much")
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
                // Make it yours' four questions come next; each can be kept as it is.
                assertTrue(texts(activity).contains(activity.getString(R.string.yours_use_title)))
                HomeHarness.render(activity, "setup-1b-yours")
                val setup = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SetupScreen>().single()
                repeat(4) { setup.next() }
                HomeHarness.settle()
                assertTrue(texts(activity).contains("Pick a look"))
                // Down to Depth (was Apple TV style) and OK: Home behind takes the look at once.
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
                assertEquals(LauncherTheme.APPLE_TV, LauncherPreferences.readSettings(activity).theme)
                HomeHarness.render(activity, "setup-2-look")
                // Back to Core for the remaining shots, then Next (the last button).
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_UP)
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_UP)
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
                repeat(6) { HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN) }
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_CENTER)

                // 0.8.0: the Home layout, then Next (the last button).
                assertTrue(texts(activity).contains("Pick a Home layout"))
                HomeHarness.render(activity, "setup-2b-layout")
                repeat(6) { HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN) }
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_CENTER)

                // Who watches: Just me (the first button) carries on with one Home.
                assertTrue(texts(activity).contains(activity.getString(R.string.setup_who_title)))
                HomeHarness.render(activity, "setup-2c-who")
                setup.next()
                HomeHarness.settle()

                assertTrue(texts(activity).contains("Connect the extras"))
                HomeHarness.render(activity, "setup-3-connect")
                repeat(8) { HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN) }
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_CENTER)

                assertTrue(texts(activity).contains(activity.getString(R.string.tidy_title)))
                HomeHarness.render(activity, "setup-3b-tidy")
                setup.next()
                HomeHarness.settle()

                assertTrue(texts(activity).contains("What Core can do"))
                HomeHarness.render(activity, "setup-4-tour")
                // Back steps back a page; OK on Start using Core finishes.
                HomeHarness.press(activity, KeyEvent.KEYCODE_BACK)
                assertTrue(texts(activity).contains(activity.getString(R.string.tidy_title)))
                setup.next()
                HomeHarness.settle()
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
                assertFalse(texts(activity).contains("What Core can do"))
                assertTrue(Setup.done(activity))
            }
        }
        // Done means done: the next start goes straight to Home.
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                HomeHarness.settle()
                assertFalse(texts(activity).contains("Your TV, the Core Builds way"))
            }
        }
    }

    @Test
    fun skipLeavesSetupAtOnce() {
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                HomeHarness.settle()
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
                assertTrue(Setup.done(activity))
                assertFalse(texts(activity).contains("Your TV, the Core Builds way"))
            }
        }
    }

    @Test
    fun simpleSetupSkipsTheFineTuning() {
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                HomeHarness.settle()
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
                assertTrue(texts(activity).contains(activity.getString(R.string.simple_setup_title)))
                // Down to Simple, then OK: straight on to Connect, counted as step 3 of 5.
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
                assertTrue(texts(activity).contains("Connect the extras"))
                assertTrue(texts(activity).contains(activity.getString(R.string.setup_step, 3, 5).uppercase()))
                val s = LauncherPreferences.readSettings(activity)
                assertTrue(s.simple)
                assertEquals(HomeLayout.ROWS, s.homeLayout)
                // Back comes to the question, not to the skipped steps.
                HomeHarness.press(activity, KeyEvent.KEYCODE_BACK)
                assertTrue(texts(activity).contains(activity.getString(R.string.simple_setup_title)))
                // Full from here asks the four questions again.
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_UP)
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
                assertFalse(LauncherPreferences.readSettings(activity).simple)
                assertTrue(texts(activity).contains(activity.getString(R.string.yours_use_title)))
            }
        }
    }
}
