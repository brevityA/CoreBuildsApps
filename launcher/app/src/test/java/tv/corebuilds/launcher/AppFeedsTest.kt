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
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A home feed shaped like a sports app's, read the way Core finds a real one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppFeedsTest {
    class Feed : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? {
            val now = NOW
            val hour = 3_600_000L
            return when (uri.lastPathSegment) {
                "info" -> MatrixCursor(arrayOf("title", "guide_uri")).apply { addRow(arrayOf("Games", "sports://guide")) }
                "items" -> if (empty) MatrixCursor(arrayOf("_id", "title")) else MatrixCursor(arrayOf("_id", "row", "title", "subtitle", "state", "start_time", "end_time", "intent_uri")).apply {
                    addRow(arrayOf(1, "Live & upcoming", "Late game", "NBA", "upcoming", now + 5 * hour, now + 7 * hour, "sports://events?id=1"))
                    addRow(arrayOf(2, "Live & upcoming", "Early game", "NHL", "upcoming", now + 1 * hour, now + 3 * hour, "sports://events?id=2"))
                    addRow(arrayOf(3, "Live & upcoming", "Derby", "88 – 79", "live", now - hour, now + hour, "sports://events?id=3"))
                    // Marked upcoming, but its start has passed: it is on now.
                    addRow(arrayOf(4, "Live & upcoming", "Kick-off passed", null, "upcoming", now - 60_000, now + hour, "sports://events?id=4"))
                    addRow(arrayOf(5, "Results", "Old game", "31 – 24 · Final", "final", now - 20 * hour, now - 18 * hour, "sports://events?id=5"))
                    addRow(arrayOf(6, "Results", null, "no title: skipped", "final", 0, 0, null))
                }
                else -> null
            }
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    companion object {
        const val PKG = "com.example.sports"
        const val AUTH = "com.example.sports.corefeed"
        val NOW = System.currentTimeMillis()
        @Volatile var empty = false

        fun register() {
            val info = ProviderInfo().apply {
                authority = AUTH
                packageName = PKG
                name = Feed::class.java.name
                exported = true
                applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = PKG }
            }
            Robolectric.buildContentProvider(Feed::class.java).create(info)
            val pm = ApplicationProvider.getApplicationContext<android.content.Context>().packageManager
            shadowOf(pm).addResolveInfoForIntent(Intent(AppFeeds.ACTION), ResolveInfo().apply { providerInfo = info })
        }
    }

    @Before
    fun tv() {
        HomeHarness.prepareTv()
        empty = false
    }

    @Test
    fun anEmptyAnswerKeepsTheLastRows() {
        register()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        AppFeeds.forget()
        AppFeeds.load(context, NOW)
        empty = true
        // The app answers with no games: its rows stay, results included, guide card once.
        val rows = AppFeeds.load(context, NOW + 20 * 60_000L)
        assertEquals(listOf("Live & upcoming", "Results"), rows.map { it.name })
        assertEquals(listOf("Derby", "Kick-off passed", "Early game", "Late game", "TV Guide"), rows[0].items.map { it.title })
        assertEquals(listOf("Old game"), rows[1].items.map { it.title })
        // Past half an hour, only the guide is left.
        assertEquals(listOf("TV Guide"), AppFeeds.load(context, NOW + 31 * 60_000L).flatMap { ch -> ch.items.map { it.title } })
    }

    @Test
    fun aRestartShowsTheSavedRowsWhileTheAppAnswersEmpty() {
        register()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        AppFeeds.forget()
        AppFeeds.load(context, NOW)
        // Core (or the TV) restarts, and the app answers with nothing until it has run.
        AppFeeds.forget()
        empty = true
        val hour = 3_600_000L
        val rows = AppFeeds.load(context, NOW + 2 * hour)
        // Read again two hours on: the early game has started, so it is live; the derby and the game whose
        // kick-off had passed have ended since, so they are gone; the result that had already ended stays.
        assertEquals(listOf("Live & upcoming", "Results"), rows.map { it.name })
        assertEquals(listOf("Early game", "Late game", "TV Guide"), rows[0].items.map { it.title })
        assertTrue(rows[0].items[0].live)
        assertEquals(listOf("Old game"), rows[1].items.map { it.title })
        // A copy past twelve hours old is not shown: only the guide.
        AppFeeds.forget()
        assertEquals(listOf("TV Guide"), AppFeeds.load(context, NOW + 13 * hour).flatMap { ch -> ch.items.map { it.title } })
    }

    @Test
    fun aKeptCopySaysLiveNotItsOldScore() {
        register()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        fun line(at: Long, row: Int = 0, title: String = "Derby") = AppFeeds.load(context, at)[row].items.first { it.title == title }.also { if (row == 0) assertTrue(it.live) }.episodeTitle
        val min = 60_000L
        AppFeeds.forget()
        assertEquals("88 – 79", line(NOW))
        // Empty for a moment while its app refreshes: the score still stands. Ten minutes on it does not.
        empty = true
        assertEquals("88 – 79", line(NOW + 2 * min))
        assertEquals(null, line(NOW + 10 * min))
        // The same after a restart; a result's score does not age.
        AppFeeds.forget()
        assertEquals(null, line(NOW + 10 * min))
        assertTrue(line(NOW + 10 * min, 1, "Old game")!!.contains("31 – 24"))
        // Hide scores covers results too, from a kept copy or a fresh one.
        Scores.setHidden(context, true)
        assertEquals("Final", line(NOW + 10 * min, 1, "Old game"))
        empty = false
        assertEquals(null, line(NOW))
        assertEquals("Final", line(NOW, 1, "Old game"))
        Scores.setHidden(context, false)
        assertEquals("88 – 79", line(NOW))
    }

    @Test
    fun readsRowsInOrder() {
        register()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val rows = AppFeeds.load(context, NOW)
        assertEquals(listOf("Live & upcoming", "Results"), rows.map { it.name })
        val first = rows[0].items
        // Live first (app order kept), then soonest start, then the guide card.
        assertEquals(listOf("Derby", "Kick-off passed", "Early game", "Late game", "TV Guide"), first.map { it.title })
        assertTrue(first[0].live && first[1].live)
        assertEquals("LIVE", first[0].badge)
        assertFalse(first[2].live)
        assertTrue(first[2].episodeTitle!!.contains("NHL"))
        // A plain link opens in the feed's own app.
        val open = first[2].intent()!!
        assertEquals(PKG, open.`package`)
        assertEquals(Uri.parse("sports://events?id=2"), open.data)
        assertEquals(Uri.parse("sports://guide"), first.last().intent()!!.data)
        assertEquals(listOf("Old game"), rows[1].items.map { it.title })
        assertEquals("Final · 31 – 24", rows[1].items[0].episodeTitle)
        // Ids stay put between reads, so the hide switches hold.
        assertEquals(rows.map { it.id }, AppFeeds.load(context, NOW).map { it.id })
        assertTrue(rows.all { it.id < 0 })
    }

    /** At a cold start the rows are read before the saved settings are in [LauncherActivity.state]: a removed row came back. */
    @Test
    fun aRemovedRowStaysAwayWhenTheRowsAreReadBeforeTheSettings() {
        register()
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val results = AppFeeds.load(context, NOW).first { it.name == "Results" }.id
        LauncherPreferences.saveSettings(context, LauncherPreferences.readSettings(context).copy(hiddenChannels = setOf(results)))
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                activity.showChannels(emptyList())
                activity.state = activity.state.copy(settings = HomeSettings())
                activity.loadChannels()
                val until = System.currentTimeMillis() + 10_000
                while (activity.channels.isEmpty() && System.currentTimeMillis() < until) { HomeHarness.settle(); Thread.sleep(20) }
                assertEquals(listOf("Live & upcoming"), activity.channels.filter { it.packageName == PKG }.map { it.name })
            }
        }
    }

    @Test
    fun aLeagueIsAShortWordNotAScore() {
        assertEquals("NBA", AppFeeds.category(null, "NBA"))
        assertEquals("NCAAB", AppFeeds.category("NCAAB", "88 \u2013 79"))
        assertEquals(null, AppFeeds.category(null, "88 \u2013 79"))
        assertEquals(null, AppFeeds.category("", null))
    }

    @Test
    fun aRowKeepsOnlyTheChosenLeague() {
        register()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val base = AppFeeds.load(context, NOW)[0]
        assertEquals(listOf("NBA", "NHL"), base.categories)
        // The results row has only scores: nothing to choose.
        assertTrue(AppFeeds.load(context, NOW)[1].categories.isEmpty())
        FeedFilters.setOnly(context, base.id, setOf("NHL"))
        val rows = AppFeeds.load(context, NOW)
        assertEquals(listOf("Early game", "TV Guide"), rows[0].items.map { it.title })
        assertEquals(base.id, rows[0].id)
        assertEquals(listOf("NBA", "NHL"), rows[0].categories)
    }

    @Test
    fun aRowSplitsIntoOnePerLeague() {
        register()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val base = AppFeeds.load(context, NOW)[0]
        FeedFilters.setSplit(context, base.id, true)
        val rows = AppFeeds.load(context, NOW)
        assertEquals(listOf("Live & upcoming \u00B7 NBA", "Live & upcoming \u00B7 NHL", "Live & upcoming", "Results"), rows.map { it.name })
        assertEquals(listOf("Late game", "TV Guide"), rows[0].items.map { it.title })
        // Live games show a score, not a league: they keep the row's own name.
        assertEquals(listOf("Derby", "Kick-off passed"), rows[2].items.map { it.title })
        assertTrue(rows.take(3).all { it.feedBase == base.id })
        assertEquals(3, rows.take(3).map { it.id }.distinct().size)
        // Split and kept to one league: that league's row alone.
        FeedFilters.setOnly(context, base.id, setOf("NBA"))
        assertEquals(listOf("Live & upcoming \u00B7 NBA", "Results"), AppFeeds.load(context, NOW).map { it.name })
    }

    @Test
    fun aRowShowsOnlyTheKindsOfGameSwitchedOnAndNeverNone() {
        register()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val base = AppFeeds.load(context, NOW)[0].feedBase
        FeedFilters.setKind(context, base, AppFeeds.Kind.LIVE, false)
        assertEquals(listOf("Early game", "Late game", "TV Guide"), AppFeeds.load(context, NOW)[0].items.map { it.title })
        FeedFilters.setKind(context, base, AppFeeds.Kind.RESULT, false)
        FeedFilters.setKind(context, base, AppFeeds.Kind.REPLAY, false)
        // Upcoming is the last kind on: it stays.
        FeedFilters.setKind(context, base, AppFeeds.Kind.UPCOMING, false)
        assertEquals(setOf(AppFeeds.Kind.UPCOMING), FeedFilters.options(context, base).kinds)
        // Settings belong to their row: Results is untouched.
        assertEquals(listOf("Old game"), AppFeeds.load(context, NOW)[1].items.map { it.title })
    }

    @Test
    fun cardsAreSortedIntoKindsAndTheUpcomingWindow() {
        val hour = 3_600_000L
        assertEquals(AppFeeds.Kind.LIVE, AppFeeds.kindOf("upcoming", live = true, start = 0, end = 0, now = NOW))
        assertEquals(AppFeeds.Kind.RESULT, AppFeeds.kindOf("final", false, NOW - 3 * hour, NOW - hour, NOW))
        assertEquals(AppFeeds.Kind.REPLAY, AppFeeds.kindOf("vod", false, 0, 0, NOW))
        assertEquals(AppFeeds.Kind.UPCOMING, AppFeeds.kindOf(null, false, NOW + hour, 0, NOW))
        assertEquals(AppFeeds.Kind.RESULT, AppFeeds.kindOf(null, false, NOW - 3 * hour, NOW - hour, NOW))
        // Today ends at midnight; 3 days is three midnights on.
        val noon = java.util.Calendar.getInstance().apply { set(2026, 11, 19, 12, 0, 0); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis
        val midnight = java.util.Calendar.getInstance().apply { set(2026, 11, 20, 0, 0, 0); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis
        assertEquals(midnight, FeedFilters.windowEnd(noon, 1))
        assertEquals(midnight + 2 * 24 * hour, FeedFilters.windowEnd(noon, 3))
        fun card(start: Long) = AppFeeds.Card(1, WatchItem(1, "Game", null, null, null, 0, 0, PKG, null, null, startMs = start), "NBA", AppFeeds.Kind.UPCOMING)
        val today = FeedFilters.Options(windowDays = 1)
        assertTrue(AppFeeds.keep(card(noon + 6 * hour), today, noon))
        assertFalse(AppFeeds.keep(card(noon + 13 * hour), today, noon))
        assertTrue(AppFeeds.keep(card(noon + 13 * hour), FeedFilters.Options(), noon))
    }

    @Test
    fun favouriteTeamsGoFirstWithAStarAndCanBeTheOnlyOnes() {
        register()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        FeedFilters.setTeams(context, listOf("late", " "))
        val row = AppFeeds.load(context, NOW)[0]
        assertEquals("Late game", row.items[0].title)
        assertEquals("\u2605", row.items[0].badge)
        FeedFilters.setFavouritesOnly(context, row.feedBase, true)
        assertEquals(listOf("Late game", "TV Guide"), AppFeeds.load(context, NOW)[0].items.map { it.title })
        // Whole words only, accents and case ignored.
        assertTrue(FeedFilters.isFavourite("Celtics at Heat", listOf("heat")))
        assertFalse(FeedFilters.isFavourite("Heathrow Derby", listOf("Heat")))
        assertTrue(FeedFilters.isFavourite("Atlético Madrid v Sevilla", listOf("atletico madrid")))
    }

    @Test
    fun aRowCanBeRenamedCappedAndItsLeagueRowsOrdered() {
        register()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val base = AppFeeds.load(context, NOW)[0].feedBase
        FeedFilters.setName(context, base, "  Tonight  ")
        FeedFilters.setMaxCards(context, base, 10)
        assertEquals("Tonight", AppFeeds.load(context, NOW)[0].label)
        assertEquals(10, FeedFilters.options(context, base).maxCards)
        FeedFilters.setSplit(context, base, true)
        FeedFilters.setLeagueOrder(context, base, FeedFilters.LeagueOrder.NAME)
        val rows = AppFeeds.load(context, NOW)
        assertEquals(listOf("Tonight \u00B7 NBA", "Tonight \u00B7 NHL", "Tonight"), rows.take(3).map { it.label })
        FeedFilters.setName(context, base, "")
        assertEquals(null, AppFeeds.load(context, NOW)[0].label)
        val cards = listOf("NBA", "NHL", "NHL").mapIndexed { i, cat ->
            AppFeeds.Card(0, WatchItem(i.toLong(), "g", null, null, null, 0, 0, PKG, null, null), cat, if (cat == "NHL") AppFeeds.Kind.LIVE else AppFeeds.Kind.UPCOMING)
        }
        assertEquals(listOf("NHL", "NBA"), AppFeeds.leagueOrder(listOf("NBA", "NHL"), cards, FeedFilters.LeagueOrder.LIVE))
    }

    @Test
    fun aSportsAppsCardsAreReadBeforeAnyRowSetting() {
        register()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val base = AppFeeds.load(context, NOW)[1].feedBase
        FeedFilters.setKind(context, base, AppFeeds.Kind.RESULT, false)
        val cards = AppFeeds.cards(context, PKG, NOW)
        assertEquals(5, cards.size)
        assertEquals(AppFeeds.Kind.RESULT, cards.single { it.item.title == "Old game" }.kind)
        // Its own link, held to the app that sent it.
        assertEquals("intent://events?id=5#Intent;scheme=sports;package=$PKG;end", cards.single { it.item.title == "Old game" }.item.intentUri)
        assertTrue(AppFeeds.cards(context, "com.example.other", NOW).isEmpty())
    }

    @Test
    fun switchingLeaguesNeverLeavesNone() {
        val all = listOf("NBA", "NHL", "NCAAB")
        assertEquals(setOf("NHL", "NCAAB"), FeedFilters.toggled(emptySet(), all, "NBA"))
        assertEquals(setOf("NCAAB"), FeedFilters.toggled(setOf("NHL", "NCAAB"), all, "NHL"))
        // The last one stays on.
        assertEquals(setOf("NCAAB"), FeedFilters.toggled(setOf("NCAAB"), all, "NCAAB"))
        // All on again is all, so leagues added later show.
        assertEquals(emptySet<String>(), FeedFilters.toggled(setOf("NHL", "NCAAB"), all, "NBA"))
    }

    @Test
    fun aTvHasNoRecentsScreenOfItsOwn() {
        assertFalse(KeyRemap.systemRecents(ApplicationProvider.getApplicationContext()))
    }

    @Test
    fun gamesAreInAFeedRowsSettings() {
        register()
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                activity.showChannels(AppFeeds.load(activity, NOW))
                HomeHarness.settle()
                val card = HomeHarness.descendants(activity.window.decorView).filterIsInstance<WatchCard>().first { it.item.title == "Late game" }
                card.performLongClick()
                HomeHarness.settle()
                val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
                fun click(label: String) {
                    HomeHarness.descendants(panel).first { it.contentDescription?.toString().orEmpty().startsWith(label) }.performClick()
                    HomeHarness.settle()
                }
                click(activity.getString(R.string.feed_games))
                val shown = HomeHarness.descendants(panel).mapNotNull { it.contentDescription?.toString() }
                listOf(R.string.feed_show_live, R.string.feed_show_upcoming, R.string.feed_show_results, R.string.feed_show_replays,
                    R.string.feed_window, R.string.feed_teams, R.string.feed_favourites_only, R.string.feed_cards, R.string.feed_rename).forEach { id ->
                    assertTrue("${activity.getString(id)} in $shown", shown.any { it.startsWith(activity.getString(id)) })
                }
                click(activity.getString(R.string.feed_show_results))
                val base = AppFeeds.load(activity, NOW)[0].feedBase
                assertFalse(AppFeeds.Kind.RESULT in FeedFilters.options(activity, base).kinds)
                HomeHarness.render(activity, "feed-3-games")
            }
        }
    }

    @Test
    fun leaguesAreInTheRowsSettings() {
        register()
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                activity.showChannels(AppFeeds.load(activity, NOW))
                HomeHarness.settle()
                val card = HomeHarness.descendants(activity.window.decorView).filterIsInstance<WatchCard>().first { it.item.title == "Late game" }
                card.performLongClick()
                HomeHarness.settle()
                val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
                fun click(label: String) {
                    HomeHarness.descendants(panel).first { it.contentDescription?.toString().orEmpty().startsWith(label) }.performClick()
                    HomeHarness.settle()
                }
                click(activity.getString(R.string.feed_leagues))
                val shown = HomeHarness.descendants(panel).mapNotNull { it.contentDescription?.toString() }
                assertTrue("the leagues: $shown", shown.any { it.startsWith("NBA") } && shown.any { it.startsWith("NHL") })
                click("NBA")
                assertEquals(setOf("NHL"), FeedFilters.only(activity, card.let { AppFeeds.load(activity, NOW)[0].feedBase }))
                HomeHarness.render(activity, "feed-2-leagues")
            }
        }
    }

    @Test
    fun homeShowsTheFeed() {
        register()
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                activity.showChannels(AppFeeds.load(activity, NOW))
                HomeHarness.settle()
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
                HomeHarness.render(activity, "feed-1-live")
                val badges = HomeHarness.descendants(activity.window.decorView)
                    .filterIsInstance<android.widget.TextView>().count { it.text == "LIVE" }
                assertEquals(2, badges)
            }
        }
    }
}
