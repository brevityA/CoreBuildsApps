package tv.corebuilds.launcher

import android.app.Application
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A look and contents for each widget: kept apart from what older versions saved, readable, and put back with one press. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetLooksTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun tv() = HomeHarness.prepareTv()

    @After
    fun dark() = Palette.use(SurfaceTone.DARK, TextTone.BRIGHT, highContrast = false)

    private fun saved() = LauncherPreferences.readSettings(app)

    private fun home(settings: HomeSettings, body: (LauncherActivity) -> Unit) {
        LauncherPreferences.saveSettings(app, settings)
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                HomeHarness.settle()
                body(activity)
            }
        }
    }

    /** A setting changed as Customise does it, once Home has drawn it. */
    private fun change(activity: LauncherActivity, to: (HomeSettings) -> HomeSettings) { activity.updateSettings { to(it) }; HomeHarness.waitForApps(activity); HomeHarness.settle() }

    private fun hub() = saved().copy(homeLayout = HomeLayout.ROWS, showWidgets = true, widgets = WidgetKind.DEFAULTS, widgetPlace = WidgetPlace.HUB)

    private fun card(activity: LauncherActivity, kind: WidgetKind) =
        activity.navRows.flatMap { it.cards }.filterIsInstance<WidgetCard>().first { it.widget == kind }

    private fun texts(v: View) = HomeHarness.descendants(v).filterIsInstance<TextView>().filter { it.visibility == View.VISIBLE }.map { it.text.toString() }.filter { it.isNotBlank() }.toList()

    @Test
    fun looksRoundTripAndBadPartsFallBack() {
        val looks = mapOf(WidgetKind.CLOCK to WidgetLook(WidgetStyle.GLASS, WidgetTint.PINK, 0, 115), WidgetKind.STATS to WidgetLook(through = 20))
        assertEquals(looks, WidgetLook.parse(WidgetLook.stored(looks)))
        assertEquals(mapOf(WidgetKind.CLOCK to WidgetLook(tint = WidgetTint.RED)), WidgetLook.parse("GONE:CARD/RED/0/100,CLOCK:HEX/RED/95/900"))
        assertEquals(emptyMap<WidgetKind, WidgetLook>(), WidgetLook.parse(null))
        assertEquals("nothing changed, nothing stored", "", WidgetLook.stored(mapOf(WidgetKind.CLOCK to WidgetLook())))
    }

    @Test
    fun showsRoundTripAndBadPartsFallBack() {
        val shows = WidgetShows(setOf(WidgetPart.CPU, WidgetPart.PICTURE), 1, setOf("nfl", "nba"))
        assertEquals(shows, WidgetShows.parse(shows.stored()))
        assertEquals(WidgetShows(), WidgetShows.parse("GONE;9;cricketx"))
        assertEquals(WidgetShows(), WidgetShows.parse(null))
        assertEquals(WidgetShows(), WidgetShows.parse(""))
        assertEquals(setOf(WidgetPart.PICTURE), shows.without(WidgetKind.STATS).off)
    }

    /** An update must not redraw anyone's Home: a box saved for a free widget is not used above the rows. */
    @Test
    fun boxesSavedForFreeWidgetsStayOutOfTheHub() = home(hub().copy(widgetStyles = mapOf(WidgetKind.STATS to WidgetStyle.BARE))) { activity ->
        assertTrue(card(activity, WidgetKind.STATS).showsEdge)
        assertEquals(emptyMap<WidgetKind, WidgetLook>(), saved().widgetLooks)
    }

    @Test
    fun oneWidgetChangesAndTheOthersDoNot() = home(hub()) { activity ->
        assertTrue(card(activity, WidgetKind.STATS).showsEdge)
        change(activity) { it.copy(widgetLooks = mapOf(WidgetKind.STATS to WidgetLook(box = WidgetStyle.BARE, tint = WidgetTint.PINK))) }
        assertFalse(card(activity, WidgetKind.STATS).showsEdge)
        assertEquals(WidgetTint.PINK.argb, card(activity, WidgetKind.STATS).edgeAccent)
        assertTrue(card(activity, WidgetKind.NOW_PLAYING).showsEdge)
        HomeHarness.render(activity, "widget-look-one")
        change(activity) { it.copy(widgetLooks = emptyMap()) }
        assertTrue("put back", card(activity, WidgetKind.STATS).showsEdge)
    }

    @Test
    fun aPickedBoxIsDrawnInEveryHubLook() {
        for (look in HubLook.entries) home(hub().copy(hubLook = look, widgetLooks = mapOf(WidgetKind.CLOCK to WidgetLook(box = WidgetStyle.CARD)))) { activity ->
            assertTrue("$look", card(activity, WidgetKind.CLOCK).showsEdge)
        }
    }

    @Test
    fun theClockLeavesOutItsDate() = home(hub()) { activity ->
        val before = texts(card(activity, WidgetKind.CLOCK))
        change(activity) { it.copy(widgetShows = WidgetShows(off = setOf(WidgetPart.DATE, WidgetPart.WEATHER))) }
        val after = texts(card(activity, WidgetKind.CLOCK))
        assertTrue("$before to $after", after.size < before.size)
        assertTrue("the time stays", texts(card(activity, WidgetKind.CLOCK)).any { ':' in it || '.' in it })
    }

    @Test
    fun upNextListsAsManyAsAsked() {
        val items = (1L..3L).map { WatchItem(it, "Game $it", null, null, null, 0, 0, "pkg", null, null, startMs = 1_000 * it) }
        val all = listOf(AppChannel(1, "pkg", "Feed", items))
        assertEquals(1, Widgets.upcoming(all, 0, WidgetShows(next = 1).next).size)
        assertEquals(3, Widgets.upcoming(all, 0, WidgetShows().next).size)
    }

    @Test
    fun scoresKeepToTheirLeaguesAndNeverEmptyThemselves() {
        fun game(id: String, league: String) = Scores.Game(id, league, Scores.State.UPCOMING, 1, "", null, null, id, emptyList())
        val all = listOf(game("a", "NFL"), game("b", "NBA"))
        assertEquals(all, WidgetShows().games(all, listOf("nfl", "nba")))
        assertEquals(listOf("b"), WidgetShows(leagues = setOf("nba")).games(all, listOf("nfl", "nba")).map { it.id })
        assertEquals("a league no longer followed", all, WidgetShows(leagues = setOf("mlb")).games(all, listOf("nfl", "nba")))
    }

    /** Every see-through step, card surface and own colour, over the worst wallpaper there is. */
    @Test
    fun everyChoiceStaysReadable() {
        for (surface in SurfaceTone.entries) for (text in TextTone.entries) {
            Palette.use(surface, text, highContrast = false)
            for (accent in WidgetTint.entries.drop(1)) for (through in WidgetLook.THROUGH.drop(1)) {
                val ground = WidgetCard.worstGround(accent.argb, through)
                val main = Palette.contrast(Palette.onSurface(app), ground)
                assertTrue("$surface $text $accent $through: text $main", main >= 4.5)
                for (tint in WidgetTint.entries.drop(1)) {
                    val c = Palette.contrast(legibleOn(tint.argb, ground), ground)
                    assertTrue("$surface $accent $through $tint: label $c", c >= 4.5)
                }
            }
        }
    }

    @Test
    fun everyWidgetHasAPageAndResetPutsItBack() = home(hub().copy(widgets = WidgetKind.entries.toList())) { activity ->
        for (kind in WidgetKind.entries) {
            val plain = activity.widgetPage(kind)
            assertTrue("$kind", plain.items.size in 3..14)
            assertFalse("nothing to put back", plain.items.any { it.title == activity.getString(R.string.widget_reset) })
        }
        change(activity) { it.copy(widgetLooks = mapOf(WidgetKind.CLOCK to WidgetLook(text = 115), WidgetKind.STATS to WidgetLook(text = 85)), widgetShows = WidgetShows(off = setOf(WidgetPart.DATE, WidgetPart.CPU))) }
        activity.widgetPage(WidgetKind.CLOCK).items.first { it.title == activity.getString(R.string.widget_reset) }.onSelect()
        assertEquals(setOf(WidgetKind.STATS), saved().widgetLooks.keys)
        assertEquals(setOf(WidgetPart.CPU), saved().widgetShows.off)
    }

    /** Styling widgets one after another: each menu closes back onto its own widget, not the first one. */
    @Test
    fun closingAWidgetsMenuReturnsToThatWidget() = home(hub()) { activity ->
        for ((round, kind) in listOf(WidgetKind.STATS, WidgetKind.CLOCK, WidgetKind.STATS).withIndex()) {
            card(activity, kind).requestFocus()
            card(activity, kind).performLongClick()
            HomeHarness.settle()
            assertTrue("$kind menu", activity.panel.isOpen)
            activity.panel.close()
            HomeHarness.settle()
            val on = HomeHarness.focused(activity)
            assertEquals("round $round: on ${HomeHarness.name(on)}", kind, (on as? WidgetCard)?.widget)
        }
    }

    @Test
    fun aSharedLookCarriesTheWidgetLooksButNotWhatTheyShow() {
        assertTrue(LookShare.isLookKey("widget_looks"))
        assertFalse(LookShare.isLookKey("widget_shows"))
    }
}
