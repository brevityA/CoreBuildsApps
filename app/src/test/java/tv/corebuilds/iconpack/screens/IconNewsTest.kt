package tv.corebuilds.iconpack.screens

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.corebuilds.iconpack.AppAudit
import tv.corebuilds.iconpack.BuildConfig
import tv.corebuilds.iconpack.IconNews
import tv.corebuilds.iconpack.Prefs
import tv.corebuilds.iconpack.R
import tv.corebuilds.iconpack.SettingsActivity
import tv.corebuilds.iconpack.WhatsNewActivity

/** What's new says which of this TV's apps an update brought an icon for. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = ScreenHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IconNewsTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val art by lazy {
        AppAudit.parseArt(app.assets.open("appfilter.xml").bufferedReader().use { it.readText() })
    }

    @Before
    fun tv() = ScreenHarness.prepareTv()

    private fun install(drawable: String): String {
        val key = art.entries.first { it.value == drawable }.key
        val component = ComponentName(key.substringBefore('/'), key.substringAfter('/'))
        shadowOf(app.packageManager).apply {
            addActivityIfNotPresent(component)
            addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
            })
        }
        return component.packageName
    }

    private fun updated() = Prefs.setWhatsNewSeen(app, BuildConfig.VERSION_CODE - 1)

    private fun whatsNew(block: (WhatsNewActivity) -> Unit) {
        ActivityScenario.launch(WhatsNewActivity::class.java).use { s ->
            repeat(40) { Thread.sleep(50); s.onActivity { ScreenHarness.idle() } }
            s.onActivity(block)
        }
    }

    private fun WhatsNewActivity.section() = findViewById<View>(R.id.whats_new_icons).visibility
    private fun WhatsNewActivity.tiles(): List<String> {
        val row = findViewById<ViewGroup>(R.id.whats_new_icons_row)
        return (0 until row.childCount).mapNotNull { row.getChildAt(it).contentDescription?.toString() }
    }

    @Test
    fun `an app that had no icon counts, one installed since does not`() {
        val result = AppAudit.Result(emptyList(), 3, mapOf("a" to "art_a", "b" to "art_b", "c" to "art_c"))
        val before = IconNews.Note(uncovered = setOf("a", "gone"), fresh = setOf("art_c"))
        assertEquals(setOf("art_a"), IconNews.find(result, setOf("art_c"), before))
        assertEquals("redrawn since the note", setOf("art_a", "art_b"),
            IconNews.find(result, setOf("art_b", "art_c"), before))
        assertEquals("no note: the new list alone", setOf("art_c"), IconNews.find(result, setOf("art_c"), null))
    }

    @Test
    fun `after an update the apps that gained an icon are on top, and stay there`() {
        val had = install("netflix")
        val gained = install("kodi")
        val fresh = IconNews.fresh(app)
        Prefs.setIconNote(app, IconNews.Note(setOf(gained), fresh))
        updated()
        whatsNew { a ->
            assertEquals(View.VISIBLE, a.section())
            assertEquals(listOf("Kodi"), a.tiles())
            assertEquals("1 new or redrawn icon for your apps",
                a.findViewById<TextView>(R.id.whats_new_icons_title).text.toString())
            assertEquals("the news does not take the cursor", R.id.whats_new_done, a.window.currentFocus?.id)
            a.finish()
        }
        assertTrue(had.isNotEmpty())
        // Opened again from Settings, after it was seen.
        whatsNew { a -> assertEquals(listOf("Kodi"), a.tiles()) }
    }

    @Test
    fun `more than five name the rest and offer the launcher`() {
        val fresh = IconNews.fresh(app).filter { it in art.values }.sorted().take(8)
        fresh.forEach(::install)
        shadowOf(app.packageManager).installPackage(android.content.pm.PackageInfo().apply {
            packageName = "com.spocky.projengmenu"
            applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = "com.spocky.projengmenu" }
        })
        updated()
        whatsNew { a ->
            assertEquals(5, a.tiles().size)
            assertTrue(a.findViewById<TextView>(R.id.whats_new_icons_more).text.startsWith("Also: "))
            val button = a.findViewById<TextView>(R.id.whats_new_refresh)
            assertEquals(View.VISIBLE, button.visibility)
            assertTrue(button.text.toString(), button.text.contains("Projectivy"))
            ScreenHarness.render(a, "whats-new-icons")
            button.performClick()
            val next = shadowOf(a).nextStartedActivity
            assertEquals(SettingsActivity::class.java.name, next.component?.className)
            assertTrue(next.getBooleanExtra(SettingsActivity.EXTRA_REFRESH, false))
            assertTrue(a.isFinishing)
        }
    }

    @Test
    fun `nothing new says nothing`() {
        install("netflix")
        Prefs.setIconNote(app, IconNews.Note(emptySet(), IconNews.fresh(app)))
        updated()
        whatsNew { a ->
            assertEquals(View.GONE, a.section())
            assertEquals(View.GONE, a.findViewById<View>(R.id.whats_new_refresh).visibility)
        }
    }

    @Test
    fun `the note waits until the update has been read`() {
        val result = AppAudit.Result(emptyList(), 1, mapOf("a" to "art_a"))
        updated()
        IconNews.remember(app, result)
        assertNull(Prefs.iconNote(app))
        Prefs.setWhatsNewSeen(app, BuildConfig.VERSION_CODE)
        IconNews.remember(app, result)
        assertEquals(IconNews.fresh(app), Prefs.iconNote(app)?.fresh)
    }

    @Test
    fun `settings opened to refresh puts the cursor on that row`() {
        val intent = Intent(app, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_REFRESH, true)
        ActivityScenario.launch<SettingsActivity>(intent).use { s ->
            s.onActivity { a ->
                ScreenHarness.idle()
                assertEquals(R.id.set_refresh_row, a.window.currentFocus?.id)
            }
        }
    }
}
