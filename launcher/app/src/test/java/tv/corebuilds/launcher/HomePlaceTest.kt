package tv.corebuilds.launcher

import android.content.Context
import android.content.Intent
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

/** Android closes Core for memory, or makes it again for a new text size: the focus comes back where it was. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
class HomePlaceTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before fun tv() = HomeHarness.prepareTv()

    private fun key(a: LauncherActivity, v: View?): String? = (v as? HomeStage.Keyed)?.key ?: (v as? FocusCard)?.let { a.cardKey(it) }

    /** Focuses the third app, has Core made again with [then] before its apps load, and gives (the first place, what was focused, what is now). */
    private fun again(layout: HomeLayout, then: (LauncherActivity) -> Unit = {}): Triple<String?, String?, String?> {
        LauncherPreferences.saveSettings(context, LauncherPreferences.readSettings(context).copy(homeLayout = layout, weather = false))
        var first: String? = null; var was: String? = null; var now: String? = null
        ActivityScenario.launch(LauncherActivity::class.java).use { s ->
            s.onActivity { a ->
                HomeHarness.waitForApps(a, expectCards = layout == HomeLayout.ROWS)
                HomeHarness.settle()
                first = key(a, a.window.currentFocus)
                val views = a.homeStage?.let { st -> HomeHarness.descendants(st).filter { it.isShown && (it is SourceTile || it is HexCell && it.source != null) }.toList() }
                    ?: a.navRows.first { r -> r.cards.count { it is AppCard } > 2 }.cards
                views[2].requestFocus()
                was = key(a, a.window.currentFocus)
                a.recreate()
            }
            s.onActivity { a ->
                then(a)
                HomeHarness.waitForApps(a, expectCards = layout == HomeLayout.ROWS)
                HomeHarness.settle()
                now = key(a, a.window.currentFocus)
            }
        }
        assertNotEquals("the test moved the focus", first, was)
        return Triple(first, was, now)
    }

    private val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)

    @Test fun rowsComeBackToTheCard() = again(HomeLayout.ROWS).let { (_, was, now) -> assertEquals(was, now) }
    @Test fun controlRoomComesBackToTheApp() = again(HomeLayout.CONTROL_ROOM).let { (_, was, now) -> assertEquals(was, now) }
    @Test fun nowLineComesBackToTheApp() = again(HomeLayout.NOW_LINE).let { (_, was, now) -> assertEquals(was, now) }
    @Test fun hiveComesBackToTheCell() = again(HomeLayout.HIVE).let { (_, was, now) -> assertEquals(was, now) }

    /** As with Core still running: Home goes to the first card in Rows, and leaves Control Room on its app. */
    @Test fun theHomeButtonGoesWhereItAlwaysDoes() {
        again(HomeLayout.ROWS) { it.onNewIntent(home) }.let { (first, _, now) -> assertEquals(first, now) }
        again(HomeLayout.CONTROL_ROOM) { it.onNewIntent(home) }.let { (_, was, now) -> assertEquals(was, now) }
    }

    /** The focus was on a show, which comes in after the apps; [press] is a button pressed while it is awaited. */
    private fun show(press: Boolean): Boolean {
        val pkg = HomeHarness.ALL_APPS.first().pkg
        val soon = System.currentTimeMillis() + 60 * 60_000L
        val shows = listOf(AppChannel(1, pkg, "Live", (1L..2L).map { WatchItem(it, "Show $it", null, null, null, 0, 0, pkg, "test://$it", null, live = false, startMs = soon + it * 60_000L) }))
        LauncherPreferences.saveSettings(context, LauncherPreferences.readSettings(context).copy(homeLayout = HomeLayout.CONTROL_ROOM, weather = false))
        fun card(a: LauncherActivity) = HomeHarness.descendants(a.homeStage!!).filterIsInstance<ProgramCard>().firstOrNull { it.program.title == "Show 2" }
        var back = false
        ActivityScenario.launch(LauncherActivity::class.java).use { s ->
            s.onActivity { a ->
                HomeHarness.waitForApps(a, expectCards = false)
                a.showChannels(shows)
                HomeHarness.settle()
                card(a)!!.requestFocus()
                a.recreate()
            }
            s.onActivity { a ->
                HomeHarness.waitForApps(a, expectCards = false)
                assertNull("not there yet", card(a))
                if (press) HomeHarness.press(a, KeyEvent.KEYCODE_VOLUME_UP)
                a.showChannels(shows)
                HomeHarness.settle()
                back = card(a)!!.isFocused
            }
        }
        return back
    }

    @Test fun aShowThatArrivesLateGetsTheFocusBack() = assertTrue(show(press = false))
    @Test fun aPressMeanwhileEndsTheWait() = assertFalse(show(press = true))
}
