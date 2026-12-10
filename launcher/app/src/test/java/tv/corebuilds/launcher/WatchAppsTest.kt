package tv.corebuilds.launcher

import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Apps hidden from Continue watching: kept across restarts, and their shows left out of the row. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
class WatchAppsTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun tv() = HomeHarness.prepareTv()

    private fun show(id: Long, pkg: String) =
        WatchItem(id, "Show $id", "1", "1", null, 60_000L, 600_000L, pkg, null, null)

    @Test
    fun hiddenAppsAreKept() {
        LauncherPreferences.saveSettings(context, HomeSettings().copy(hiddenWatchApps = setOf("org.example.beacon")))
        assertEquals(setOf("org.example.beacon"), LauncherPreferences.readSettings(context).hiddenWatchApps)
    }

    @Test
    fun aHiddenAppsShowsStayOutOfTheRow() {
        LauncherPreferences.saveSettings(context, HomeSettings().copy(weather = false, hiddenWatchApps = setOf("org.example.beacon")))
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                activity.showWatching(listOf(show(1, "org.example.atlas"), show(2, "org.example.beacon"), show(3, "org.example.atlas")))
                HomeHarness.settle()
                assertEquals(listOf(1L, 3L), activity.watchingShown.map { it.id })
            }
        }
    }

    @Test
    fun withNothingHiddenEveryShowStays() {
        LauncherPreferences.saveSettings(context, HomeSettings().copy(weather = false))
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                activity.showWatching(listOf(show(1, "org.example.atlas"), show(2, "org.example.beacon")))
                HomeHarness.settle()
                assertEquals(listOf(1L, 2L), activity.watchingShown.map { it.id })
            }
        }
    }

    /** Watch Next can arrive before the saved settings: the hidden app is still left out. */
    @Test
    fun showsArrivingBeforeTheSettingsAreStillFiltered() {
        LauncherPreferences.saveSettings(context, HomeSettings().copy(weather = false))
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                activity.showWatching(listOf(show(1, "org.example.atlas"), show(2, "org.example.beacon")))
                HomeHarness.settle()
                assertEquals(2, activity.watchingShown.size)
                LauncherPreferences.saveSettings(context, HomeSettings().copy(weather = false, hiddenWatchApps = setOf("org.example.atlas")))
                activity.recreate()
            }
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                activity.showWatching(listOf(show(1, "org.example.atlas"), show(2, "org.example.beacon")))
                HomeHarness.settle()
                assertEquals(listOf(2L), activity.watchingShown.map { it.id })
            }
        }
    }
}
