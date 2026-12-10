package tv.corebuilds.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A look file comes from anyone. Whatever its types and values, applying it must leave
 * settings Home can still read: a crash on read would stop Home on every start.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LookShareHostileTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE)

    private val keys = listOf(
        "theme", "accent", "backdrop", "backdrop_dim", "wall_blur",
        "card_size", "card_opacity", "icon_plate", "show_names", "all_apps_grid",
        "row_spacing", "rows_place", "rows_align", "rows_top_v2", "side_margin",
        "scroll_mode", "rows_above", "edge_fade", "fade_bottom",
        "show_headline", "clock_style",
        "watch_info", "font_headline", "font_body", "text_scale", "accent_color",
        "surface_tone", "text_tone", "high_contrast", "add_card", "colour_theme",
        "accent_gradient", "bold_focus", "motion_level", "motion_feel",
        "row_style_FAVOURITES", "row_style_CHANNELS",
    )

    private val hostile: List<Pair<String, Any>> = listOf(
        "b" to true, "i" to Int.MAX_VALUE, "i" to Int.MIN_VALUE, "i" to -1,
        "l" to Long.MAX_VALUE, "f" to 1e30, "f" to -1e30,
        "s" to "NOT_A_VALUE", "s" to "", "s" to "x".repeat(200_000), "s" to "1;2;3;;;",
    )

    private fun look(type: String, value: Any): String {
        val settings = JSONObject()
        for (k in keys) settings.put(k, JSONObject().put("t", type).put("v", value))
        return JSONObject().put("app", "core-launcher").put("kind", "look").put("v", 1).put("name", "x").put("settings", settings).toString()
    }

    @Test
    fun homeStillReadsItsSettingsAfterAnyLook() {
        val failures = mutableListOf<String>()
        for ((type, value) in hostile) {
            prefs.edit().clear().commit()
            LookShare.apply(context, look(type, value))
            try {
                LauncherPreferences.readSettings(context)
            } catch (e: Exception) {
                failures += "$type=${value.toString().take(20)}: ${e.javaClass.simpleName} ${e.message?.take(80)}"
            }
        }
        if (failures.isNotEmpty()) throw AssertionError("Home could not read settings after a hostile look:\n" + failures.joinToString("\n"))
    }

    @Test
    fun aBadBackupIsRefusedAndTheOldSettingsStay() {
        prefs.edit().clear().putString("theme", "GLASS").commit()
        val bad = JSONObject().put("app", "core-launcher").put(LauncherPreferences.FILE, JSONObject()
            .put("theme", JSONObject().put("t", "s").put("v", "QUIET"))
            .put("motion_feel", JSONObject().put("t", "b").put("v", true)))
        org.junit.Assert.assertFalse(LauncherBackup.restore(context, bad.toString()))
        org.junit.Assert.assertEquals("GLASS", prefs.getString("theme", null))
        LauncherPreferences.readSettings(context)
    }

    @Test
    fun aGoodBackupStillRestores() {
        prefs.edit().clear().putString("theme", "GLASS").commit()
        val good = JSONObject().put("app", "core-launcher").put(LauncherPreferences.FILE, JSONObject()
            .put("theme", JSONObject().put("t", "s").put("v", "QUIET")))
        org.junit.Assert.assertTrue(LauncherBackup.restore(context, good.toString()))
        org.junit.Assert.assertEquals("QUIET", prefs.getString("theme", null))
    }
}
