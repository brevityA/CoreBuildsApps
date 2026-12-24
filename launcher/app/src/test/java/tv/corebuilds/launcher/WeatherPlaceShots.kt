package tv.corebuilds.launcher

import android.content.Context
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The weather on the left, centre and right of the top bar, in a chosen unit. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WeatherPlaceShots {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun tv() {
        HomeHarness.prepareTv()
        // 21.4 °C, partly cloudy, fetched just now.
        context.getSharedPreferences("weather", Context.MODE_PRIVATE).edit()
            .putFloat("tc", 21.4f).putInt("c", 2).putLong("at", System.currentTimeMillis()).commit()
    }

    private fun weather(activity: LauncherActivity) = HomeHarness.descendants(activity.window.decorView)
        .filterIsInstance<TextView>().single { it.contentDescription?.contains("degrees") == true }

    @Test
    fun places() {
        for ((place, unit, expected) in listOf(
            Triple(WeatherPlace.LEFT, TempUnit.CELSIUS, "21°C"),
            Triple(WeatherPlace.CENTRE, TempUnit.FAHRENHEIT, "71°F"),
            Triple(WeatherPlace.RIGHT, TempUnit.CELSIUS, "21°C"),
        )) {
            LauncherPreferences.saveSettings(context, HomeSettings().copy(weather = true, weatherPlace = place, tempUnit = unit))
            ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    HomeHarness.waitForApps(activity)
                    HomeHarness.settle()
                    val w = weather(activity)
                    assert(w.text.endsWith(expected)) { "${w.text} should end with $expected" }
                    val screenW = activity.window.decorView.width
                    val loc = IntArray(2).also { w.getLocationOnScreen(it) }
                    val centre = loc[0] + w.width / 2
                    val third = when {
                        centre < screenW / 3 -> WeatherPlace.LEFT
                        centre > screenW * 2 / 3 -> WeatherPlace.RIGHT
                        else -> WeatherPlace.CENTRE
                    }
                    assertEquals(place, third)
                    assertTrue("the weather is on screen", w.isShown)
                    if (place != WeatherPlace.CENTRE) {
                        val date = HomeHarness.descendants(activity.window.decorView).filterIsInstance<CoreClock>().last { it.isShown }
                        assertEquals("${date.text} is cut short", 0, date.layout.getEllipsisCount(0))
                    }
                    HomeHarness.render(activity, "wx-${place.name.lowercase()}")
                }
            }
        }
    }
}
