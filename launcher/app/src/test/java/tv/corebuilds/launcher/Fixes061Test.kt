package tv.corebuilds.launcher

import android.view.View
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

/** 0.6.1: widget lines that fit a real 1080p projector, and the glance line stepping aside for widgets. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Fixes061Test {
    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Before
    fun tv() = HomeHarness.prepareTv()

    @Test
    fun theClocksWeatherLineKeepsTheHighAndLowShort() {
        val sky = Weather(27.0, 2)
        val name = sky.label(context)
        val withOutlook = Widgets.clock(context, sky, WeatherStore.Outlook(33.0, 24.0, emptyList()), TempUnit.CELSIUS)
        val line = withOutlook.lines[1]
        assertTrue(line, line.contains("33") && line.contains("24"))
        assertFalse("the sky's name gives way to the high and low: $line", line.contains(name))
        val noOutlook = Widgets.clock(context, sky, null, TempUnit.CELSIUS)
        assertTrue("with no high and low the sky keeps its name", noOutlook.lines[1].contains(name))
    }

    @Test
    fun thisTvPutsTheClockAndTheNetworkOnTheirOwnLines() {
        val stats = Widgets.stats(context, DeviceStats.Snapshot(1300, 1800, 1530, null, 1, 0))
        assertEquals(2, stats.lines.size)
        assertTrue(stats.lines[0], stats.lines[0].startsWith("CPU"))
        assertTrue(stats.lines[1], stats.lines[1].startsWith("↓"))
    }

    @Test
    fun theGlanceLineStepsAsideForWidgets() {
        LauncherPreferences.saveSettings(context, LauncherPreferences.readSettings(context)
            .copy(glance = true, showWidgets = true, widgets = listOf(WidgetKind.CLOCK, WidgetKind.STATS)))
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                val glance = activity.window.decorView.findViewWithTag<View>(LauncherActivity.GLANCE_TAG)
                assertEquals(View.GONE, glance.visibility)
            }
        }
    }

    @Test
    fun buttonHintsOffLeavesWhatTheCardIs() {
        assertTrue("a shared look carries it", LookShare.isLookKey("show_hints"))
        for (on in listOf(true, false)) {
            LauncherPreferences.saveSettings(context, LauncherPreferences.readSettings(context).copy(showHints = on))
            ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    HomeHarness.waitForApps(activity)
                    val hint = activity.getString(R.string.info_hint)
                    val texts = HomeHarness.descendants(activity.window.decorView).filterIsInstance<android.widget.TextView>().map { it.text.toString() }
                    assertEquals("hints $on: $texts", on, texts.any { it.contains(hint) })
                }
            }
        }
    }

    @Test
    fun customiseShrinksHomeIntoALivePreviewAndBack() {
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                val root = activity.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as android.view.ViewGroup
                val layers = (0 until root.childCount).map(root::getChildAt).filter { it !is SidePanel }
                activity.onNewIntent(android.content.Intent().putExtra(LauncherActivity.EXTRA_OPEN_CUSTOMISE, true))
                org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
                assertTrue("every layer of Home scales down together", layers.all { it.scaleX < 0.7f && it.scaleX == layers[0].scaleX })
                activity.handleBack()
                org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
                assertTrue("closing Customise brings Home back full size", layers.all { it.scaleX == 1f })
            }
        }
        LauncherPreferences.saveSettings(context, LauncherPreferences.readSettings(context).copy(livePreview = false))
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                activity.onNewIntent(android.content.Intent().putExtra(LauncherActivity.EXTRA_OPEN_CUSTOMISE, true))
                org.robolectric.shadows.ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS)
                val root = activity.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as android.view.ViewGroup
                assertTrue("off: the menu lies over a full-size Home", (0 until root.childCount).map(root::getChildAt).all { it.scaleX >= 1f })
            }
        }
    }

    @Test
    fun appSwitcherReadsRecentsAndNeverStopsWhatTheTvNeeds() {
        val dump = """
          * Recent #0: Task{34ae4bd #554 type=standard A=10129:app.wuplay.androidtv}
          * Recent #1: Task{6931347 #544 type=home A=10124:tv.corebuilds.launcher.prototype.beta}
          * Recent #2: Task{730e473 #553 type=standard A=1000:com.example.newpicture}
          * Recent #3: Task{5b62547 #552 type=standard A=10069:com.google.android.apps.tv.launcherx:-1833695265}
          * Recent #4: Task{87fb35 #533 type=standard A=10159:io.gh.reisxd.tizentube.cobalt}
          * Recent #5: Task{87fb36 #534 type=standard A=10159:io.gh.reisxd.tizentube.cobalt}
          * Recent #6: Task{ab60444 #522 type=undefined A=10123:tv.corebuilds.launcher.prototype.xgimi}
        """.trimIndent()
        val open = AppSwitcher.parseRecents(dump)
        assertEquals("user apps, newest first, once each, no Home or system tasks",
            listOf("app.wuplay.androidtv", "com.google.android.apps.tv.launcherx", "io.gh.reisxd.tizentube.cobalt"), open)
        val withProcesses = dump + "\n__core_processes__\nNAME\napp.wuplay.androidtv\ncom.google.android.apps.tv.launcherx:search\n"
        assertEquals("a stopped app's task stays in recents but is no longer open",
            listOf("app.wuplay.androidtv", "com.google.android.apps.tv.launcherx"), AppSwitcher.parseRecents(withProcesses))
        val keep = setOf("com.google.android.apps.tv.launcherx")
        assertEquals(listOf("app.wuplay.androidtv", "io.gh.reisxd.tizentube.cobalt"), AppSwitcher.stoppable(open + "tv.corebuilds.launcher.prototype.beta.keys", keep))
        val cmd = AppSwitcher.stopAllCommand(listOf("app.wuplay.androidtv"))
        assertEquals("pm trim-caches 999G ; am force-stop app.wuplay.androidtv ; am kill-all", cmd)
        assertTrue("voice search and Core EQ are always kept", AppSwitcher.keep(context).containsAll(setOf("com.google.android.katniss", "tv.corebuilds.eq", context.packageName)))
    }

    @Test
    fun resetThisPagePutsBackOnlyItsOwnGroup() {
        val tuned = HomeSettings(theme = LauncherTheme.MINIMAL, dim = Dim.STRONG, showClock = false, weatherLocation = "Leeds")
        assertTrue(SettingsGroup.LOOK.changed(tuned))
        assertTrue(SettingsGroup.BACKGROUND.changed(tuned))
        assertTrue(SettingsGroup.TOP_BAR.changed(tuned))
        assertFalse(SettingsGroup.LAYOUT.changed(tuned))
        val look = SettingsGroup.LOOK.reset(tuned)
        assertEquals(LauncherTheme.CORE, look.theme)
        assertEquals("Look reset leaves Background alone", Dim.STRONG, look.dim)
        val top = SettingsGroup.TOP_BAR.reset(tuned)
        assertTrue(top.showClock)
        assertEquals("the weather place is kept", "Leeds", top.weatherLocation)
        SettingsGroup.entries.forEach { assertFalse("$it is unchanged on defaults", it.changed(HomeSettings())) }
    }

    @Test
    fun memoryWidgetStopsBackgroundAppsWithoutTrimmingCaches() {
        assertEquals("am force-stop app.wuplay.androidtv ; am force-stop com.tizentube ; am kill-all",
            AppSwitcher.memoryCommand(listOf("app.wuplay.androidtv", "com.tizentube")))
        assertEquals("nothing open still sweeps cached processes", "am kill-all", AppSwitcher.memoryCommand(emptyList()))
        assertFalse(AppSwitcher.memoryCommand(listOf("x")).contains("trim-caches"))
    }
}
