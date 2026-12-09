package tv.corebuilds.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A shared look carries the look and nothing about the TV it came from. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LookShareTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE)

    @Test
    fun exportsTheLookOnly() {
        prefs.edit().clear()
            .putString("theme", "GLASS").putInt("accent_color", 0xFF00E5FF.toInt()).putString("row_style_FAVOURITES", "x")
            .putString("favourite_order", "com.netflix.ninja").putString("hidden_packages", "a").putString("weather_location", "Leeds")
            .putString("font_headline", "CUSTOM").putString("font_body", "MONO")
            .commit()
        val settings = JSONObject(LookShare.toJson(context, "Mine")).getJSONObject("settings")
        assertTrue(settings.has("theme"))
        assertTrue(settings.has("accent_color"))
        assertTrue(settings.has("row_style_FAVOURITES"))
        assertTrue(settings.has("font_body"))
        // This TV's apps, place and imported font file stay here.
        assertFalse(settings.has("favourite_order"))
        assertFalse(settings.has("hidden_packages"))
        assertFalse(settings.has("weather_location"))
        assertFalse(settings.has("font_headline"))
    }

    @Test
    fun importChangesOnlyLookKeys() {
        prefs.edit().clear().putString("theme", "CORE").putString("favourite_order", "mine").commit()
        val look = JSONObject().put("app", "core-launcher").put("kind", "look").put("v", 1).put("settings", JSONObject()
            .put("theme", JSONObject().put("t", "s").put("v", "GLASS"))
            .put("favourite_order", JSONObject().put("t", "s").put("v", "theirs"))
            .put("backdrop", JSONObject().put("t", "s").put("v", "WALLPAPER")))
        assertEquals(1, LookShare.apply(context, look.toString()))
        assertEquals("GLASS", prefs.getString("theme", null))
        assertEquals("mine", prefs.getString("favourite_order", null))
        // No wallpaper on this TV: its background is left as it was.
        assertFalse(prefs.contains("backdrop"))
    }

    @Test
    fun aBackupIsNotALook() {
        assertEquals(-1, LookShare.apply(context, JSONObject().put("app", "core-launcher").put("v", 1).toString()))
        assertEquals(-1, LookShare.apply(context, "not json"))
    }
}
