package tv.corebuilds.launcher

import android.app.Activity
import android.app.Application
import android.content.Context
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The settings pages: everyday settings first, the strip of key hints whole in every language, and the colour that follows the app in focus. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PanelPolishTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun tv() = HomeHarness.prepareTv()

    private fun home(block: (LauncherActivity) -> Unit) {
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity {
                HomeHarness.waitForApps(it)
                block(it)
            }
        }
    }

    private fun panel(activity: LauncherActivity) =
        HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()

    @Test
    fun backIsNeverCutOffTheHints() {
        for (language in listOf("en", "de", "es", "fr", "pt")) for (beside in listOf(false, true)) {
            RuntimeEnvironment.setQualifiers("+$language")
            val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
            val panel = SidePanel(activity)
            panel.beside = beside
            activity.setContentView(FrameLayout(activity).apply { addView(panel) })
            val rows = listOf(
                PanelItem("Nav", kind = ItemKind.NAV) {}, PanelItem("Toggle", kind = ItemKind.TOGGLE) {},
                PanelItem("Changed toggle", kind = ItemKind.TOGGLE, reset = {}) {}, PanelItem("Plain") {},
                PanelItem("Value", kind = ItemKind.CYCLE, reset = {}) {}, PanelItem("Slider", kind = ItemKind.SLIDER, reset = {}) {},
            )
            for (i in rows.indices) for (deep in listOf(false, true)) {
                panel.open { PanelPage("E", "One", items = rows) }
                if (deep) panel.push { PanelPage("E", "Two", items = rows) }
                panel.refresh(i)
                HomeHarness.settle()
                val word = activity.getString(if (deep) R.string.hint_back else R.string.hint_close)
                val hint = HomeHarness.descendants(panel).filterIsInstance<TextView>().last { it.text.toString() == word }
                val strip = hint.parent as ViewGroup
                val where = "$language beside=$beside ${rows[i].title}: $word"
                assertTrue("$where runs past the sheet: ${hint.right} of ${strip.width}", hint.right <= strip.width)
                assertTrue("$where is squeezed", hint.width >= hint.paint.measureText(word).toInt())
            }
        }
    }

    @Test
    fun homeLayoutStartsOnTheLayoutInUse() = home { activity ->
        val panel = panel(activity)
        for (layout in HomeLayout.entries) {
            activity.updateSettings { it.copy(homeLayout = layout) }
            activity.openPanel { activity.homeLayoutPage() }
            HomeHarness.settle()
            assertEquals(activity.homeLayoutLabel(layout), panel.focusedTitle())
        }
    }

    /** Nothing was lost to More: search still finds every setting, and the pages are short enough to take in. */
    @Test
    fun everydaySettingsFirstAndTheRestUnderMore() = home { activity ->
        val found = panel(activity).crawl({ activity.customisePage() })
        fun rows(vararg trail: Int) = found.filter { it.trail == trail.map(context::getString) }.map { it.title }
        val more = R.string.more_title
        for ((page, kept, moved) in listOf(
            Triple(R.string.group_look, listOf(R.string.setting_theme, R.string.group_colours, R.string.card_shape, R.string.setting_launch),
                listOf(R.string.looks_title, R.string.icon_fx_title, R.string.cards_plate, R.string.cards_opacity, R.string.diamonds, R.string.setting_motion_feel, R.string.setting_boot_intro)),
            Triple(R.string.group_layout, listOf(R.string.home_layout, R.string.rows_shown, R.string.row_settings, R.string.rows_headline),
                listOf(R.string.rows_align, R.string.scroll_mode, R.string.rows_above, R.string.edge_fade, R.string.fade_bottom, R.string.rows_position, R.string.rows_side, R.string.live_preview, R.string.rows_hints, R.string.rows_reset_layout)),
            Triple(R.string.group_top, listOf(R.string.setting_search, R.string.setting_clock, R.string.setting_weather, R.string.setting_now_playing),
                listOf(R.string.setting_brand, R.string.setting_glance, R.string.setting_status_network, R.string.setting_status_bluetooth)),
            Triple(R.string.group_system, listOf(R.string.status_title, R.string.restart_core, R.string.setup_again, R.string.setting_backup, R.string.setting_restore),
                listOf(R.string.tidy_title, R.string.setup_tour_open, R.string.setting_set_home, R.string.setting_share_look, R.string.setting_use_look, R.string.setting_reset)),
        )) {
            val name = context.getString(page)
            val front = rows(R.string.customise_title, page)
            assertTrue("$name lacks ${kept.map(context::getString) - front.toSet()}", front.containsAll(kept.map(context::getString)))
            assertTrue("$name has ${front.size} rows", front.size <= 11)
            // Only Reset this page, when something on it is changed, comes after it.
            assertEquals("More is $name's last row", context.getString(more), front.last { it != context.getString(R.string.page_reset) })
            assertTrue("$name's More lacks something", rows(R.string.customise_title, page, more).containsAll(moved.map(context::getString)))
        }
        assertTrue(rows(R.string.customise_title, more).containsAll(listOf(R.string.scores_title, R.string.group_startup, R.string.qs_setting,
            R.string.group_advanced, R.string.simple_title).map(context::getString)))
        // Pages under More are read as deep as they were before it.
        assertTrue(found.any { it.trail == listOf(R.string.customise_title, more, R.string.group_advanced, R.string.tune_title).map(context::getString) })
    }

    @Test
    fun moreShowsTheDotForWhatIsChangedInIt() = home { activity ->
        fun dot() = activity.lookPage().items.first { it.more }.changed
        activity.updateSettings { it.copy(bootIntro = HomeSettings().bootIntro, iconPlate = HomeSettings().iconPlate) }
        assertEquals(false, dot())
        activity.updateSettings { it.copy(bootIntro = !HomeSettings().bootIntro) }
        assertEquals(true, dot())
    }

    /** Continue watching › Honeycomb: off, the hero and Show art are the picture without a line on it. */
    @Test
    fun theHoneycombOverAShowCanBeSwitchedOff() = home { activity ->
        val picture = android.graphics.Bitmap.createBitmap(320, 180, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF335577.toInt()) }
        fun drawn(view: View, honeycomb: Boolean): android.graphics.Bitmap {
            activity.updateSettings { it.copy(style = it.style.copy(watch = it.style.watch.copy(honeycomb = honeycomb))) }
            view.measure(View.MeasureSpec.makeMeasureSpec(960, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, 960, 400)
            return android.graphics.Bitmap.createBitmap(960, 400, android.graphics.Bitmap.Config.ARGB_8888).also { view.draw(android.graphics.Canvas(it)) }
        }
        val views = HomeHarness.descendants(activity.window.decorView)
        val hero = views.filterIsInstance<WatchHero>().single()
        hero.show(WatchItem(1, "Show", null, null, null, 0, 0, "p", null, null), picture, "", 0xFF44AAFF.toInt(), "Continue watching")
        val art = views.filterIsInstance<ShowArtView>().single()
        art.show(picture, 0xFF44AAFF.toInt())
        for (view in listOf<View>(hero, art)) {
            val on = drawn(view, true); val off = drawn(view, false)
            assertTrue("${view.javaClass.simpleName}: nothing changed", !on.sameAs(off))
            // Along the open side of a plain picture, only the lines can make two neighbours differ much.
            fun jumps(b: android.graphics.Bitmap) = (620 until 900).count { x -> Math.abs(android.graphics.Color.green(b.getPixel(x, 120)) - android.graphics.Color.green(b.getPixel(x + 1, 120))) > 2 }
            assertTrue("${view.javaClass.simpleName}: no lines when on", jumps(on) > 0)
            assertEquals("${view.javaClass.simpleName}: lines when off", 0, jumps(off))
        }
    }

    @Test
    fun theFocusedAppsColourLeavesWithIt() = home { activity ->
        val plain = Accent.primary
        activity.updateSettings { it.copy(accent = AccentMode.APP) }
        val cards = HomeHarness.descendants(activity.window.decorView).filterIsInstance<FocusCard>().toList()
        // One whose colour is strong enough to use at all.
        val app = cards.filterIsInstance<AppCard>().first { Accent.from(it.app.art.tint); (Accent.primary != plain).also { Accent.reset() } }
        activity.updateInfo(app)
        assertNotEquals(plain, Accent.primary)
        activity.updateInfo(cards.first { it is AddCard })
        assertEquals("the last app's colour stayed", plain, Accent.primary)
    }
}
