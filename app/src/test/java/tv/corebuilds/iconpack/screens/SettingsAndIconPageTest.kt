package tv.corebuilds.iconpack.screens

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.corebuilds.iconpack.AppAudit
import tv.corebuilds.iconpack.AuditorActivity
import tv.corebuilds.iconpack.FeedbackActivity
import tv.corebuilds.iconpack.InspectorActivity
import tv.corebuilds.iconpack.R
import tv.corebuilds.iconpack.SettingsActivity
import tv.corebuilds.iconpack.WallpaperCatalog

/** Settings in groups and the icon's own page (2.8.0), walked with a remote. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = ScreenHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsAndIconPageTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun tv() = ScreenHarness.prepareTv()

    private fun install(pkg: String, activity: String) {
        val component = ComponentName(pkg, activity)
        val pm = shadowOf(app.packageManager)
        pm.addActivityIfNotPresent(component)
        pm.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        })
    }

    private fun componentOf(drawable: String): Pair<String, String> {
        val xml = app.assets.open("appfilter.xml").bufferedReader().use { it.readText() }
        val key = AppAudit.parseArt(xml).entries.last { it.value == drawable }.key
        return key.substringBefore('/') to key.substringAfter('/')
    }

    private fun settings(block: (SettingsActivity) -> Unit) {
        ActivityScenario.launch(SettingsActivity::class.java).use { s ->
            s.onActivity { ScreenHarness.idle(); block(it) }
        }
    }

    private fun icon(name: String, drawable: String, until: (InspectorActivity) -> Boolean = { true },
                     block: (InspectorActivity) -> Unit) {
        val intent = Intent(app, InspectorActivity::class.java)
            .putExtra(InspectorActivity.EXTRA_DRAWABLE, "${drawable}_banner")
            .putExtra(InspectorActivity.EXTRA_NAME, name)
            .putExtra(InspectorActivity.EXTRA_CATEGORY, "Streaming")
        ActivityScenario.launch<InspectorActivity>(intent).use { s ->
            var done = false
            var waited = 0
            while (!done && waited < 10_000) {
                s.onActivity { ScreenHarness.idle(); done = until(it) }
                if (!done) { Thread.sleep(50); waited += 50 }
            }
            s.onActivity { ScreenHarness.idle(); block(it) }
        }
    }

    private fun shown(a: android.app.Activity, id: Int) = a.findViewById<View>(id).visibility == View.VISIBLE
    private fun focus(a: android.app.Activity) = ScreenHarness.focused(a)?.id
    private fun status(a: InspectorActivity) = a.findViewById<TextView>(R.id.inspector_status).text.toString()

    @Test
    fun `moving down the groups shows each one, and right goes in`() = settings { a ->
        assertEquals(R.id.set_menu_icons, focus(a))
        assertTrue(shown(a, R.id.set_group_icons))
        ScreenHarness.press(a, KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(R.id.set_menu_look, focus(a))
        assertTrue(shown(a, R.id.set_group_look))
        assertFalse(shown(a, R.id.set_group_icons))
        ScreenHarness.press(a, KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(R.id.set_motion_row, focus(a))
    }

    @Test
    fun `left from the last row comes back to its own group`() = settings { a ->
        ScreenHarness.press(a, KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(R.id.set_banner_row, focus(a))
        repeat(4) { ScreenHarness.press(a, KeyEvent.KEYCODE_DPAD_DOWN) }
        assertEquals(R.id.set_audit_row, focus(a))
        ScreenHarness.press(a, KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals(R.id.set_menu_icons, focus(a))
        assertTrue(shown(a, R.id.set_group_icons))
    }

    @Test
    fun `every group opens onto something and is left the same way`() = settings { a ->
        val menu = a.findViewById<LinearLayout>(R.id.set_menu)
        for (i in 0 until menu.childCount) {
            val entry = menu.getChildAt(i)
            if (entry.visibility != View.VISIBLE) continue
            assertTrue(entry.requestFocus())
            ScreenHarness.press(a, KeyEvent.KEYCODE_DPAD_RIGHT)
            assertFalse("${(entry as TextView).text} goes nowhere", focus(a) == entry.id)
            ScreenHarness.press(a, KeyEvent.KEYCODE_DPAD_LEFT)
            assertEquals("${entry.text}", entry.id, focus(a))
            ScreenHarness.render(a, "settings-group-$i")
        }
    }

    @Test
    fun `the open group survives the background switch rebuilding the screen`() {
        ActivityScenario.launch(SettingsActivity::class.java).use { s ->
            s.onActivity {
                ScreenHarness.idle()
                ScreenHarness.press(it, KeyEvent.KEYCODE_DPAD_DOWN)
            }
            s.recreate()
            s.onActivity {
                ScreenHarness.idle()
                assertTrue(shown(it, R.id.set_group_look))
                assertFalse(shown(it, R.id.set_group_icons))
            }
        }
    }

    @Test
    fun `an app that is here can be opened and reads as matched`() {
        val (pkg, activity) = componentOf("netflix")
        install(pkg, activity)
        icon("Netflix", "netflix", { status(it).isNotEmpty() }) { a ->
            assertEquals(app.getString(R.string.inspector_matched), status(a))
            assertEquals("Open Netflix", a.findViewById<TextView>(R.id.inspector_launch).text.toString())
            assertEquals(R.id.inspector_launch, focus(a))
            a.findViewById<View>(R.id.inspector_launch).performClick()
            assertEquals(pkg, shadowOf(a).nextStartedActivity.let { it.component?.packageName ?: it.`package` })
            a.findViewById<View>(R.id.inspector_report).performClick()
            val report = shadowOf(a).nextStartedActivity
            assertEquals(FeedbackActivity::class.java.name, report.component?.className)
            assertEquals("Netflix", report.getStringExtra(FeedbackActivity.EXTRA_ICON))
            ScreenHarness.render(a, "icon-on-tv")
        }
    }

    @Test
    fun `an app whose entry changed is reported from Missing icons`() {
        val (pkg, _) = componentOf("netflix")
        install(pkg, "$pkg.RenamedByAnUpdate")
        icon("Netflix", "netflix", { status(it).isNotEmpty() }) { a ->
            assertEquals(app.getString(R.string.inspector_unmatched), status(a))
            a.findViewById<View>(R.id.inspector_report).performClick()
            assertEquals(AuditorActivity::class.java.name, shadowOf(a).nextStartedActivity.component?.className)
        }
    }

    @Test
    fun `an app that is not here offers no Open`() = icon("Netflix", "netflix") { a ->
        assertFalse(shown(a, R.id.inspector_launch))
        assertEquals(app.getString(R.string.inspector_absent), status(a))
        assertEquals(R.id.inspector_export, focus(a))
        val more = a.findViewById<LinearLayout>(R.id.inspector_more)
        assertEquals(5, more.childCount)
        assertFalse((0 until 5).any { more.getChildAt(it).contentDescription == "Netflix" })
        assertFalse(shown(a, R.id.inspector_components))
        a.findViewById<View>(R.id.inspector_details).performClick()
        assertTrue(shown(a, R.id.inspector_components))
    }

    @Test
    fun `new wallpapers are only called new when they are not most of them`() {
        val walls = WallpaperCatalog.load(app).map { it.copy(since = "1.0") }
        assertEquals(0, WallpaperCatalog.newWalls(walls).size)
        assertEquals(3, WallpaperCatalog.newWalls(walls.mapIndexed { i, w ->
            if (i < 3) w.copy(since = "2.0") else w }).size)
        assertTrue(walls.none { it.title.first().isDigit() && it.title.contains(Regex("^\\d+\\s")) })
    }
}
