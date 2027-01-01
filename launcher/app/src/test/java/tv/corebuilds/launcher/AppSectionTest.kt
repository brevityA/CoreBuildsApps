package tv.corebuilds.launcher

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** An app's rows as one section: every league in one games row, a tab each for channels and radio, and focus that stays put. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppSectionTest {
    /** Ten leagues of three games: the first games start half an hour apart, except the tenth league's, which is live. All within a day: past that a desktop JVM cannot format the weekday. */
    class Feed : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = when (uri.lastPathSegment) {
            "info" -> MatrixCursor(arrayOf("title", "guide_title", "guide_uri")).apply { addRow(arrayOf("Games", "TV Guide", "sportio://guide")) }
            "items" -> MatrixCursor(arrayOf("_id", "row", "title", "subtitle", "state", "start_time", "end_time", "intent_uri", "league")).apply {
                for (l in 1..10) for (g in 1..3) {
                    val id = l * 10 + g
                    if (id in gone) continue
                    val live = id == 101 || id in started
                    val start = if (live) NOW - 60_000 else NOW + l * HOUR / 2 + g * 60_000 + 5 * HOUR * (g - 1)
                    addRow(arrayOf(id, "League $l", "Home$id vs Away$id", "League $l", if (live) "live" else "upcoming", start, start + 3 * HOUR, "sportio://events?id=$id", "League $l"))
                }
            }
            "channels" -> MatrixCursor(arrayOf("_id", "name", "logo_uri", "group_title", "is_favorite")).apply {
                addRow(arrayOf(1, "Alpha News", null, "News", 0)); addRow(arrayOf(2, "Arena", null, "Sports", 0)); addRow(arrayOf(3, "Zed News", null, "News", 0))
            }
            else -> null
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    companion object {
        const val PKG = "com.sportio.tv"
        const val AUTH = "com.sportio.tv.corefeed"
        const val HOUR = 3_600_000L
        val NOW = System.currentTimeMillis()
        val gone = HashSet<Int>()
        val started = HashSet<Int>()
    }

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private var home: ActivityController<LauncherActivity>? = null

    @Before
    fun register() {
        gone.clear(); started.clear()
        AppFeeds.forget()
        HomeHarness.prepareTv(HomeHarness.ALL_APPS + HomeHarness.FakeApp(PKG, "Stadium", tv = true, banner = true, color = 0xFF0E7FB8.toInt()))
        val info = ProviderInfo().apply {
            authority = AUTH; packageName = PKG; name = Feed::class.java.name; exported = true
            applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = PKG }
        }
        Robolectric.buildContentProvider(Feed::class.java).create(info)
        shadowOf(context.packageManager).addResolveInfoForIntent(Intent(AppFeeds.ACTION), ResolveInfo().apply { providerInfo = info })
        sections(true)
    }

    // An open Home keeps its cards in the process-wide layer budget: always closed.
    @After
    fun close() { home?.close(); home = null }

    private fun sections(on: Boolean) = LauncherPreferences.saveSettings(context, LauncherPreferences.readSettings(context).copy(appSections = on))
    private fun load(hidden: Set<Long> = emptySet()) = AppChannels.load(context, hidden)
    private fun titles(tab: SectionTab) = tab.cards.map { it.title }

    private fun open(): LauncherActivity {
        val c = Robolectric.buildActivity(LauncherActivity::class.java).setup()
        home = c
        val a = c.get()
        HomeHarness.waitForApps(a)
        until { a.channels.isNotEmpty() }
        return a
    }

    private fun until(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 8_000
        while (!done() && System.currentTimeMillis() < end) { HomeHarness.idle(); Thread.sleep(10) }
        HomeHarness.settle()
        assertTrue(done())
    }

    private fun section(a: LauncherActivity) = a.navRows.single { it.section != null }
    private fun title(a: LauncherActivity) = (HomeHarness.focused(a) as? WatchCard)?.item?.title
    private fun reload(a: LauncherActivity) { val old = a.channels; a.loadChannels(); until { a.channels !== old } }

    @Test
    fun tenLeaguesMakeOneRowLiveFirstThenSoonest() {
        val s = load().single()
        assertEquals(PKG, s.packageName)
        val games = s.tabs.single()
        assertEquals(SectionTabKind.GAMES, games.kind)
        // Twenty games and the guide. The plain rows stop at six leagues and would have missed the live one.
        assertEquals(21, games.cards.size)
        assertEquals(listOf("Home101 vs Away101") + (1..9).map { "Home${it}1 vs Away${it}1" }, titles(games).take(10))
        assertEquals("TV Guide", games.cards.last().title)
        assertEquals("League 10", games.rowOf(0).name)
    }

    @Test
    fun favouritesLeadAndAHiddenLeagueStaysHidden() {
        FeedFilters.setTeams(context, listOf("Home73"))
        val seven = load().single().tabs.single()
        // Behind the game that is on now, ahead of every other to come.
        assertEquals(listOf("Home101 vs Away101", "Home73 vs Away73", "Home11 vs Away11"), titles(seven).take(3))
        val hidden = load(setOf(AppFeeds.rowId(AUTH, "League 7"))).single().tabs.single()
        assertFalse(titles(hidden).any { it.startsWith("Home7") })
        FeedFilters.setTeams(context, emptyList())
        // The whole section can be taken off too, and is in the list that brings it back.
        assertTrue(load(setOf(AppSections.id(PKG))).isEmpty())
        assertTrue(AppChannels.all(context).any { it.first == AppSections.id(PKG) })
    }

    @Test
    fun withSectionsOffTheRowsAreAsBefore() {
        sections(false)
        val rows = load()
        assertEquals((1..6).map { "League $it" }, rows.map { it.name })
        assertTrue(rows.all { it.tabs.isEmpty() })
        assertFalse("an update must not change an existing Home", HomeSettings().appSections)
    }

    @Test
    fun channelRowsShareATabAndAreShownOnce() {
        FeedFilters.setLiveRow(context, AUTH, FeedLive.ALL, true)
        FeedFilters.setLiveRow(context, AUTH, FeedLive.groupKey("News"), true)
        val live = load().single().tabs.single { it.kind == SectionTabKind.LIVE }
        assertEquals(listOf("Alpha News", "Arena", "Zed News"), titles(live).sorted())
        assertEquals(2, live.rows.size)
    }

    @Test
    fun theRemoteGoesAlongTheCardsUpToTheTabsAndDownOutInOnePress() {
        FeedFilters.setLiveRow(context, AUTH, FeedLive.ALL, true)
        val a = open()
        val nav = section(a)
        val at = a.navRows.indexOf(nav)
        assertEquals(listOf(SectionTabKind.GAMES, SectionTabKind.LIVE), nav.section!!.tabs.map { it.tab })
        // Down from the row above lands on a card, past the tabs.
        a.navRows[at - 1].cards.first().requestFocus()
        HomeHarness.press(a, KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue(nav.cards.any { it === HomeHarness.focused(a) })
        // One more Down leaves the section.
        HomeHarness.press(a, KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue(a.navRows[at + 1].cards.any { it === HomeHarness.focused(a) })
        HomeHarness.press(a, KeyEvent.KEYCODE_DPAD_UP)
        HomeHarness.press(a, KeyEvent.KEYCODE_DPAD_UP)
        assertSame(nav.section!!.tabs[0], HomeHarness.focused(a))
        // Along the tabs: the cards change once focus rests, and Down goes to them.
        HomeHarness.press(a, KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(SectionTabKind.LIVE, nav.section!!.open)
        assertEquals(3, nav.cards.size)
        HomeHarness.press(a, KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue(title(a) in setOf("Alpha News", "Arena", "Zed News"))
        HomeHarness.press(a, KeyEvent.KEYCODE_DPAD_UP)
        assertSame(nav.section!!.tabs[1], HomeHarness.focused(a))
        HomeHarness.press(a, KeyEvent.KEYCODE_DPAD_UP)
        assertTrue(a.navRows[at - 1].cards.any { it === HomeHarness.focused(a) })
    }

    @Test
    fun aRefreshKeepsTheTabAndTheCard() {
        FeedFilters.setLiveRow(context, AUTH, FeedLive.ALL, true)
        val a = open()
        // On a game: it is still the one in focus when another goes live and moves ahead of it.
        section(a).cards[4].requestFocus()
        val game = title(a)
        assertNotNull(game)
        started += 53
        reload(a)
        assertEquals(game, title(a))
        assertEquals(5, section(a).cards.indexOfFirst { it.isFocused })
        // The game in focus ends and goes: the next one in the same place, not the top of Home.
        gone += game!!.substringAfter("Home").substringBefore(" ").toInt()
        reload(a)
        assertEquals(5, section(a).cards.indexOfFirst { it.isFocused })
        // On a tab: the same tab, still open.
        section(a).section!!.tabs[1].requestFocus(); HomeHarness.settle()
        gone += 11
        reload(a)
        assertEquals(SectionTabKind.LIVE, (HomeHarness.focused(a) as SectionTabView).tab)
        assertEquals(SectionTabKind.LIVE, section(a).section!!.open)
        assertEquals(3, section(a).cards.size)
        // On a channel.
        HomeHarness.press(a, KeyEvent.KEYCODE_DPAD_DOWN)
        val channel = title(a)
        gone += 21
        reload(a)
        assertEquals(channel, title(a))
    }

    @Test
    fun aHeldCardOpensItsLeaguesSettingsAndAHeldTabTheSections() {
        FeedFilters.setLiveRow(context, AUTH, FeedLive.ALL, true)
        val a = open()
        val card = section(a).cards.first() as WatchCard
        assertEquals("League 10", (card.tag as AppChannel).name)
        assertEquals("Stadium \u00B7 League 10", a.channelName(card))
        section(a).section!!.tabs[0].performLongClick(); HomeHarness.settle()
        assertTrue(a.panel.isOpen)
        a.setAppSections(false)
        until { a.channels.size > 1 }
        assertTrue(a.navRows.none { it.section != null })
    }

    @Test
    fun anUpdatedHomeIsAskedOnceAndSayingNoChangesNothing() {
        sections(false)
        Setup.markSectionsOffered(context, false)
        val a = open()
        assertTrue(a.setup.isOpen)
        assertTrue(Setup.sectionsOffered(context))
        HomeHarness.press(a, KeyEvent.KEYCODE_DPAD_DOWN)
        HomeHarness.press(a, KeyEvent.KEYCODE_DPAD_CENTER)
        assertFalse(a.setup.isOpen)
        assertFalse(a.state.settings.appSections)
        reload2(a)
        assertFalse(a.setup.isOpen)
    }

    /** The rows can arrive before the app list: the list then asks, not only the next read of the rows. */
    @Test
    fun theAppListAsksWhenTheRowsCameFirst() {
        sections(false)
        val a = open()
        assertFalse(a.setup.isOpen)
        Setup.markSectionsOffered(context, false)
        a.refreshApps()
        until { a.setup.isOpen }
        assertTrue(Setup.sectionsOffered(context))
    }

    private fun reload2(a: LauncherActivity) { a.loadChannels(); HomeHarness.waitForApps(a) }

    /** Six widgets leave less room than a row of large cards needs: the card shows whole, and so do the tabs once focus is on them. */
    @Test
    fun underATallHubTheFocusedCardAndTheTabsShowWhole() {
        FeedFilters.setLiveRow(context, AUTH, FeedLive.ALL, true)
        LauncherPreferences.saveSettings(context, LauncherPreferences.readSettings(context).copy(
            showWidgets = true, widgets = WidgetKind.entries.take(WidgetKind.MAX), widgetPlace = WidgetPlace.HUB, cardSize = CardSize.LARGE))
        val a = open()
        fun shown(v: android.view.View): Boolean {
            val y = IntArray(2).also { v.getLocationInWindow(it) }[1]
            val top = IntArray(2).also { a.shelves.getLocationInWindow(it) }[1]
            return y >= top && y + v.height <= top + a.shelves.height
        }
        for (row in a.navRows.filter { it.anchor !== a.widgetLayer }) {
            row.cards.first().requestFocus(); HomeHarness.settle()
            assertTrue("a card of ${row.kind} is cut off", shown(row.cards.first()))
        }
        section(a).cards.first().requestFocus(); HomeHarness.settle()
        HomeHarness.press(a, KeyEvent.KEYCODE_DPAD_UP); HomeHarness.settle()
        assertTrue(HomeHarness.focused(a) is SectionTabView)
        assertTrue("the tabs are cut off", shown(HomeHarness.focused(a)!!))
    }

    @Test
    fun aHeldGameFollowsItsTeamsAndHidesItsLeague() {
        val a = open()
        fun row(title: String) = a.gamePage((section(a).cards.first { (it as WatchCard).item.id == 31L } as WatchCard).item, a.channels.single()).items.first { it.title == title }
        section(a).cards[3].requestFocus(); HomeHarness.settle()
        val held = (section(a).cards[3] as WatchCard).item
        assertEquals("Home31", held.game!!.home)
        section(a).cards[3].performLongClick(); HomeHarness.settle()
        val before = a.channels
        row(context.getString(R.string.game_follow, "Home31")).onSelect()
        until { a.channels !== before }
        assertEquals(listOf("Home31"), FeedFilters.teams(context))
        assertEquals("Home31 vs Away31", (section(a).cards[1] as WatchCard).item.title)
        assertTrue(row(context.getString(R.string.game_follow, "Home31")).on)
        row(context.getString(R.string.game_follow, "Home31")).onSelect()
        assertTrue(FeedFilters.teams(context).isEmpty())
        row(context.getString(R.string.scores_hide)).onSelect()
        assertTrue(Scores.hidden(context) && row(context.getString(R.string.scores_hide)).on)
        row(context.getString(R.string.scores_hide)).onSelect()
        assertFalse(Scores.hidden(context))
        row(context.getString(R.string.game_hide_league, "League 3")).onSelect()
        assertFalse(a.panel.isOpen)
        until { section(a).cards.none { (it as WatchCard).item.title.startsWith("Home3") } }
        assertNotNull(a.hiddenLeaguesItem(PKG))
        FeedFilters.setHiddenLeague(context, PKG, "League 3", false)
        assertNull(a.hiddenLeaguesItem(PKG))
    }

    @Test
    fun upNextLeavesOutTheGameTheSectionLeadsWith() {
        val a = open()
        val lead = section(a).section!!.channel.tabs.first().cards.first()
        val next = a.nextUp(System.currentTimeMillis())
        assertEquals(3, next.size)
        assertFalse(next.any { it.id == lead.id })
        // With nothing else to show it is still there, rather than an empty widget.
        gone += (1..10).flatMap { l -> (1..3).map { l * 10 + it } }.filter { it != 101 }
        reload(a)
        assertEquals(lead.id, a.nextUp(System.currentTimeMillis()).single().id)
    }

    @Test
    fun oneTabShowsNoTabsAndPicturesTheSection() {
        val a = open()
        assertTrue(section(a).section!!.tabs.isEmpty())
        assertNull(section(a).section!!.openTab)
        section(a).cards.first().requestFocus(); HomeHarness.settle()
        HomeHarness.press(a, KeyEvent.KEYCODE_DPAD_UP)
        assertFalse(section(a).cards.any { it.isFocused })
    }
}
