package tv.corebuilds.iconpack.screens

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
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
import tv.corebuilds.iconpack.IconAdapter
import tv.corebuilds.iconpack.IconSearch
import tv.corebuilds.iconpack.LetterStrip
import tv.corebuilds.iconpack.MainActivity
import tv.corebuilds.iconpack.R

/** Home's filters (2.8.0): On this TV first, a search over everything, and the A to Z strip. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = ScreenHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeFilterTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun tv() = ScreenHarness.prepareTv()

    /** Installs an app by one of the components the bundled appfilter maps, or any other. */
    private fun install(pkg: String, activity: String) {
        val component = ComponentName(pkg, activity)
        val pm = shadowOf(app.packageManager)
        pm.addActivityIfNotPresent(component)
        pm.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        })
    }

    /** One real mapped component for each of these icons. */
    private fun installMapped(vararg drawables: String) {
        val xml = app.assets.open("appfilter.xml").bufferedReader().use { it.readText() }
        val art = AppAudit.parseArt(xml)
        for (d in drawables) {
            val key = art.entries.first { it.value == d }.key
            install(key.substringBefore('/'), key.substringAfter('/'))
        }
    }

    private fun home(block: (MainActivity) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // The scan runs on its own thread and posts its answer back.
            var waited = 0
            var done = false
            while (!done && waited < 10_000) {
                Thread.sleep(50); waited += 50
                scenario.onActivity { a ->
                    ScreenHarness.idle()
                    done = a.title() != a.getString(R.string.heading_on_tv_checking)
                }
            }
            scenario.onActivity { a -> ScreenHarness.idle(); block(a) }
        }
    }

    private fun MainActivity.title() = findViewById<TextView>(R.id.grid_title).text.toString()
    private fun MainActivity.shown() =
        (findViewById<RecyclerView>(R.id.grid).adapter as IconAdapter).current()
    private fun MainActivity.chip(label: String): View {
        val row = findViewById<RecyclerView>(R.id.chip_row)
        return (0 until row.childCount).map { row.getChildAt(it) }
            .first { (it as TextView).text.toString() == label }
    }
    private fun MainActivity.search(text: String) {
        findViewById<EditText>(R.id.search).setText(text)
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400))
        ScreenHarness.idle()
    }

    @Test
    fun `home opens on this TV's apps and counts what has an icon`() {
        installMapped("netflix", "kodi", "spotify")
        install("com.example.garden", "com.example.garden.Main")
        home { a ->
            assertEquals(setOf("netflix", "kodi", "spotify"), a.shown().map { it.app }.toSet())
            assertEquals("3 of your 4 apps have an icon", a.title())
            assertEquals("1 missing", a.findViewById<TextView>(R.id.grid_note).text.toString())
            assertEquals("the scan does not take the cursor, got ${ScreenHarness.focused(a)}", R.id.apply_button,
                ScreenHarness.focused(a)?.id)
            ScreenHarness.render(a, "home-on-this-tv")
        }
    }

    @Test
    fun `with nothing matched home shows the whole pack instead of an empty screen`() = home { a ->
        assertEquals(a.getString(R.string.heading_all), a.title())
        assertEquals(View.VISIBLE, a.findViewById<View>(R.id.grid).visibility)
        assertTrue(a.shown().size > 1000)
    }

    @Test
    fun `all eight filters fit the stage without scrolling`() = home { a ->
        val row = a.findViewById<RecyclerView>(R.id.chip_row)
        assertEquals(8, row.adapter!!.itemCount)
        assertEquals("every chip is laid out", 8, row.childCount)
        assertTrue("the last chip ends inside the row", row.getChildAt(7).right <= row.width)
    }

    @Test
    fun `search answers to old names, accents and symbols`() = home { a ->
        fun found(text: String): List<String> { a.search(text); return a.shown().map { it.drawable } }
        // The Google Play build leaves some icons out (tools/play_excluded.json).
        val pack = found("").toSet()
        assertTrue(pack.size > 1000)
        mapOf(
            "vudu" to "fandango_at_home", "all 4" to "ondemand", "CBS All Access" to "ott",
            "epix" to "epix", "hbo" to "max", "disney plus" to "disneyplus", "Disney+" to "disneyplus",
            "tele quebec" to "tele_quebec", "inat box" to "box", "you tube" to "youtube",
            "a and e" to "androidtv_3", "at&t tv" to "att", "stadium sync" to "sync_sports"
        ).filterValues { it in pack }.also { assertTrue(it.size >= 12) }.forEach { (typed, icon) ->
            assertTrue("$typed finds $icon, got ${found(typed).take(5)}", icon in found(typed))
        }
        // Narrow enough to be an answer, not a list.
        for (typed in listOf("vudu", "epix", "disney plus", "all 4")) {
            assertTrue("$typed gives ${found(typed)}", found(typed).size <= 4)
        }
        // The middle of a name nobody can see is not a match.
        assertFalse("fandango_at_home" in found("udu"))
        assertTrue(found("zzqx").isEmpty())
    }

    @Test
    fun `every icon is still found by its own name`() {
        val names = app.resources.getStringArray(R.array.icon_names)
        val drawables = app.resources.getStringArray(R.array.icon_pack)
        val aliases = app.resources.getStringArray(R.array.icon_aliases)
        assertEquals(drawables.size, aliases.size)
        drawables.indices.forEach { i ->
            val item = IconAdapter.IconItem(drawables[i], names[i], "APP", aliases = aliases[i])
            (listOf(names[i]) + aliases[i].split('|').filter { it.isNotEmpty() }).forEach {
                assertTrue("${drawables[i]} by $it", IconSearch.Query(it).matches(item))
            }
        }
    }

    @Test
    fun `every icon is under exactly one group`() = home { a ->
        a.chip("All").performClick(); ScreenHarness.idle()
        val total = a.shown().size
        val sum = listOf("Streaming", "Live TV and sport", "Music", "Games", "Tools").sumOf {
            a.chip(it).performClick(); ScreenHarness.idle()
            assertTrue("$it holds icons", a.shown().isNotEmpty())
            a.shown().size
        }
        assertEquals(total, sum)
    }

    @Test
    fun `a search covers the whole pack, and a chip pressed after it narrows it`() {
        installMapped("netflix")
        home { a ->
            assertEquals(1, a.shown().map { it.app }.toSet().size)
            a.search("plex")
            assertTrue("Plex is found though it is not on this TV", a.shown().any { it.app == "plex" })
            assertEquals("2 icons for “plex”", a.title())
            ScreenHarness.render(a, "home-search")
            a.chip("Music").performClick(); ScreenHarness.idle()
            assertEquals(listOf("plexamp"), a.shown().map { it.app })
        }
    }

    @Test
    fun `the letters are reached from the grid, move it, and hand the cursor back`() = home { a ->
        a.findViewById<View>(R.id.search).requestFocus()
        a.press(KeyEvent.KEYCODE_DPAD_DOWN)
        a.press(KeyEvent.KEYCODE_DPAD_DOWN)
        val grid = a.findViewById<RecyclerView>(R.id.grid)
        assertTrue("in the grid", grid.hasFocus())
        repeat(4) { a.press(KeyEvent.KEYCODE_DPAD_RIGHT) }
        val strip = a.findViewById<LetterStrip>(R.id.letters)
        assertTrue("RIGHT from the last column reaches the letters", strip.hasFocus())
        while (strip.current != 'P') a.press(KeyEvent.KEYCODE_DPAD_DOWN)
        ScreenHarness.render(a, "home-letters")
        a.press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue("LEFT goes back to the grid", grid.hasFocus())
        val at = grid.getChildAdapterPosition(grid.focusedChild)
        assertTrue("on the first P, got ${a.shown()[at].name}", a.shown()[at].name.startsWith("P"))
        assertFalse("nothing before it is a P", a.shown()[at - 1].name.startsWith("P"))
    }

    @Test
    fun `a short list shows no letters and they cannot hold the cursor`() {
        installMapped("netflix", "kodi")
        home { a ->
            val strip = a.findViewById<LetterStrip>(R.id.letters)
            assertEquals(View.INVISIBLE, strip.visibility)
            assertFalse(strip.isFocusable)
        }
    }

    private fun MainActivity.press(key: Int) = ScreenHarness.press(this, key)
}
