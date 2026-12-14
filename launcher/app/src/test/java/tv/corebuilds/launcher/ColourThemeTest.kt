package tv.corebuilds.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ColourThemeTest {
    @Test
    fun themeGradientAndBoldFocusAreKept() {
        val p = ApplicationProvider.getApplicationContext<android.app.Application>().getSharedPreferences("t", Context.MODE_PRIVATE)
        val s = StyleSettings(colourTheme = ColourTheme.CLEAR_RED_GREEN, gradient = GradientStop.COMPLEMENT, boldFocus = true)
        p.edit().also { s.write(it) }.commit()
        val back = StyleSettings.read(p)
        assertEquals(ColourTheme.CLEAR_RED_GREEN, back.colourTheme)
        assertEquals(GradientStop.COMPLEMENT, back.gradient)
        assertTrue(back.boldFocus)
        // Nothing saved yet is a new install: the Core Builds theme (0.8.0).
        assertEquals(ColourTheme.BRAND, StyleSettings.read(p.also { it.edit().clear().commit() }).colourTheme)
        // An install from before 0.8.0 stored the widget switch but not an unchanged theme: it keeps Core.
        assertEquals(ColourTheme.CORE, StyleSettings.read(p.also { it.edit().clear().putBoolean("show_widgets", true).commit() }).colourTheme)
    }

    @Test
    fun everyThemesFocusColourReadsOnTheDarkHome() {
        val night = 0xFF0A0D10.toInt()
        for (t in ColourTheme.entries) {
            assertTrue(t.name, Palette.contrast(Palette.focus(t.primary), night) >= 3.0)
            assertTrue(t.name, Palette.contrast(Palette.focus(t.secondary), night) >= 3.0)
        }
        assertEquals(3, ColourTheme.entries.count { it.clearSight })
    }

    @Test
    fun theCoreThemeIsTheColoursCoreAlwaysHad() {
        assertEquals(Accent.CORE_PRIMARY, ColourTheme.CORE.primary)
        assertEquals(Accent.CORE_SECONDARY, ColourTheme.CORE.secondary)
    }
}
