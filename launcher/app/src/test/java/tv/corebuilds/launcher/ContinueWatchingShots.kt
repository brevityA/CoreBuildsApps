package tv.corebuilds.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.KeyEvent
import androidx.test.core.app.ActivityScenario
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders of the Continue watching pills with invented shows (no real artwork). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ContinueWatchingShots {
    @Before
    fun tv() = HomeHarness.prepareTv()

    private fun poster(top: Int, bottom: Int): Bitmap {
        val b = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 960f, 540f, top, bottom, Shader.TileMode.CLAMP) })
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF }
        c.drawCircle(700f, 180f, 160f, p)
        c.drawCircle(250f, 420f, 90f, p)
        return b
    }

    private val shows = listOf(
        WatchItem(1, "The Long Tide", "1", "6", "The Eye", 23 * 60_000L, 57 * 60_000L, null, "test://1", null),
        WatchItem(2, "Northern Lines", "2", "3", "Signal", 41 * 60_000L, 48 * 60_000L, null, "test://2", null),
        WatchItem(3, "Glass Harbour", null, null, null, 70 * 60_000L, 118 * 60_000L, null, "test://3", null),
        WatchItem(4, "Copper Valley", "3", "1", "Return", 5 * 60_000L, 44 * 60_000L, null, "test://4", null),
    )

    @Test
    fun pills() {
        WatchNext.artCache.put("test://1", poster(0xFF0E7490.toInt(), 0xFF0A0D10.toInt()))
        WatchNext.artCache.put("test://2", poster(0xFF7C3AED.toInt(), 0xFF111827.toInt()))
        WatchNext.artCache.put("test://3", poster(0xFFC2410C.toInt(), 0xFF1C1917.toInt()))
        WatchNext.artCache.put("test://4", poster(0xFF15803D.toInt(), 0xFF0A0D10.toInt()))
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                activity.showWatching(shows)
                HomeHarness.settle()
                HomeHarness.render(activity, "cw-1-home")
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
                HomeHarness.render(activity, "cw-2-focused")
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_RIGHT)
                HomeHarness.render(activity, "cw-3-second")
                // The hero stands over the rows above the focused show.
                val hero = HomeHarness.descendants(activity.window.decorView).filterIsInstance<WatchHero>().single()
                org.junit.Assert.assertEquals(android.view.View.VISIBLE, hero.visibility)
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
                HomeHarness.settle()
                org.junit.Assert.assertNotEquals("the hero goes when the row loses focus", android.view.View.VISIBLE, hero.visibility)
            }
        }
    }

    private fun settings(change: (HomeSettings) -> HomeSettings) {
        val c = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        LauncherPreferences.saveSettings(c, change(LauncherPreferences.readSettings(c)))
    }

    @Test
    fun styleAndQuickSettings() {
        val c = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        settings { it.copy(cardOpacity = 60, iconPlate = IconPlate.GLASS, rowsTop = 46, backdrop = Backdrop.CORE_BUILDS) }
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
                HomeHarness.render(activity, "st-1-glass")
                for ((size, name) in listOf(QsSize.SMALL to "st-2-qs-small", QsSize.MEDIUM to "st-3-qs-medium")) {
                    QsConfig.write(c, QsConfig.read(c).copy(size = size))
                    HomeHarness.press(activity, KeyEvent.KEYCODE_SETTINGS)
                    HomeHarness.render(activity, name)
                    HomeHarness.press(activity, KeyEvent.KEYCODE_BACK)
                }
            }
        }
    }

    @Test
    fun transparentIconsAndRowsPage() {
        settings { it.copy(cardOpacity = 100, iconPlate = IconPlate.NONE, rowsTop = 60, sideMargin = 8) }
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                repeat(2) { HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN) }
                HomeHarness.render(activity, "st-4-transparent")
                activity.onNewIntent(android.content.Intent().putExtra(LauncherActivity.EXTRA_OPEN_CUSTOMISE, true))
                HomeHarness.settle()
                HomeHarness.render(activity, "st-5-customise")
            }
        }
    }

    @Test
    fun themes() {
        WatchNext.artCache.put("test://1", poster(0xFF0E7490.toInt(), 0xFF0A0D10.toInt()))
        WatchNext.artCache.put("test://2", poster(0xFF7C3AED.toInt(), 0xFF111827.toInt()))
        for (theme in LauncherTheme.entries) {
            settings { it.copy(theme = theme, cardOpacity = 100, iconPlate = IconPlate.SOLID, rowsTop = 54, sideMargin = 5) }
            ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    HomeHarness.waitForApps(activity)
                    activity.showWatching(shows.take(2))
                    HomeHarness.settle()
                    HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_RIGHT)
                    HomeHarness.render(activity, "th-${theme.ordinal}-${theme.name.lowercase()}")
                }
            }
        }
    }
}
