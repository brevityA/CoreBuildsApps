package tv.corebuilds.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.KeyEvent
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 0.6.0's fine-tuning and Core's own look: saved looks, Split rows, Full art, frosted grid, Logo + glow. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Features060Test {
    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Before
    fun tv() = HomeHarness.prepareTv()

    private fun settings(change: (HomeSettings) -> HomeSettings) =
        LauncherPreferences.saveSettings(context, change(LauncherPreferences.readSettings(context)))

    @Test
    fun savedLooksKeepTheWholeSetUpPerSlot() {
        val look = HomeSettings().copy(
            theme = LauncherTheme.APPLE_TV, rowsPlace = RowsPlace.SPLIT, gridPanel = GridPanel.GLASS, iconPlate = IconPlate.LOGO,
            showWidgets = true, hubLook = HubLook.MASTHEAD,
            style = StyleSettings().copy(watch = WatchInfo(layout = WatchLayout.FULL)),
        )
        assertNull(LauncherPreferences.look(context, 2))
        LauncherPreferences.saveLook(context, 2, look)
        assertEquals(look, LauncherPreferences.look(context, 2))
        assertTrue(LauncherPreferences.lookSavedAt(context, 2) > 0)
        // Slots are separate, and the look never touches Home's own settings.
        assertNull(LauncherPreferences.look(context, 1))
        assertEquals(HomeSettings().rowsPlace, LauncherPreferences.readSettings(context).rowsPlace)
        // A shared look carries the newer look settings too.
        listOf("grid_panel", "hub_look", "widget_styles", "top_bar_place").forEach { k -> assertTrue(k, LookShare.isLookKey(k)) }
        LauncherPreferences.clearLook(context, 2)
        assertNull(LauncherPreferences.look(context, 2))
        assertEquals(0L, LauncherPreferences.lookSavedAt(context, 2))
    }

    @Test
    fun theClockWidgetTakesTheTimeOffTheTopBar() {
        settings { it.copy(showWidgets = true, widgets = listOf(WidgetKind.CLOCK, WidgetKind.STATS)) }
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                val clock = activity.window.decorView.findViewWithTag<View>(LauncherActivity.CLOCK_TAG)
                assertEquals("the Clock widget already shows the time", View.GONE, clock.visibility)
            }
        }
    }

    private fun poster(top: Int, bottom: Int): Bitmap {
        val b = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888)
        Canvas(b).drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 960f, 540f, top, bottom, Shader.TileMode.CLAMP) })
        return b
    }

    @Test
    fun splitRowsFullArtFrostedGridAndLogoGlow() {
        WatchNext.artCache.put("test://1", poster(0xFF0E7490.toInt(), 0xFF0A0D10.toInt()))
        WatchNext.artCache.put("test://2", poster(0xFF7C3AED.toInt(), 0xFF111827.toInt()))
        WatchNext.artCache.put("test://3", poster(0xFFC2410C.toInt(), 0xFF1C1917.toInt()))
        settings {
            it.copy(rowsPlace = RowsPlace.SPLIT, gridPanel = GridPanel.GLASS, iconPlate = IconPlate.LOGO, showWidgets = false,
                rowOrder = listOf(RowKind.FAVOURITES, RowKind.CONTINUE, RowKind.ALL_APPS),
                style = it.style.copy(watch = WatchInfo(layout = WatchLayout.FULL)))
        }
        val shows = listOf(
            WatchItem(1, "The Long Tide", "1", "6", "The Eye", 23 * 60_000L, 57 * 60_000L, null, "test://1", null),
            WatchItem(2, "Northern Lines", "2", "3", "Signal", 41 * 60_000L, 48 * 60_000L, null, "test://2", null),
            WatchItem(3, "Glass Harbour", null, null, null, 70 * 60_000L, 118 * 60_000L, null, "test://3", null),
        )
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                activity.showWatching(shows)
                HomeHarness.settle()
                val decor = activity.window.decorView
                // Full art: big 16:9 cards.
                val card = HomeHarness.descendants(decor).filterIsInstance<WatchCard>().first()
                assertEquals(16f / 9f, card.width.toFloat() / card.height, 0.03f)
                // Split: Continue watching leads, and the space after it is open.
                val firstRowCard = HomeHarness.descendants(decor).filterIsInstance<FocusCard>().minBy { c -> IntArray(2).also { c.getLocationInWindow(it) }[1] }
                assertTrue("Continue watching sits up top", firstRowCard is WatchCard)
                HomeHarness.render(activity, "f060-1-split")
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
                HomeHarness.render(activity, "f060-2-glow")
            }
        }
    }
}
