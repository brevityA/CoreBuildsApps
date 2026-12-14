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
                    addRow(arrayOf(5, "Results", "Old game", "31 – 24", "final", now - 20 * hour, now - 18 * hour, "sports://events?id=5"))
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
        assertTrue(rows[1].items[0].episodeTitle!!.startsWith("Final"))
        // Ids stay put between reads, so the hide switches hold.
        assertEquals(rows.map { it.id }, AppFeeds.load(context, NOW).map { it.id })
        assertTrue(rows.all { it.id < 0 })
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
