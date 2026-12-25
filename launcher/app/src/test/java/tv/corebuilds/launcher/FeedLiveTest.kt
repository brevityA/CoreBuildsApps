package tv.corebuilds.launcher

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Stadium Sync's channels, guide and Continue watching, as its 3.127 handoff describes them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
class FeedLiveTest {
    class Feed : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? {
            val min = 60_000L
            return when (uri.lastPathSegment) {
                "channels" -> when (mode) {
                    Mode.OLD -> null
                    Mode.BLOCKED -> MatrixCursor(arrayOf("_id"))
                    Mode.OPEN -> MatrixCursor(arrayOf("_id", "name", "logo_uri", "group_title", "is_favorite")).apply {
                        addRow(arrayOf(base + 3, "Zed News", "https://img.example/z.png", "News", 1))
                        addRow(arrayOf(base + 1, "Alpha News", null, "News", 0))
                        addRow(arrayOf(base + 2, "Arena", "https://img.example/a.png", "Sports", 0))
                        addRow(arrayOf(base + 4, "Loose", null, null, 0))
                        addRow(arrayOf(base + 5, null, null, "Sports", 0))
                        repeat(extra) { addRow(arrayOf(base + 100 + it, "Extra $it", null, "Extra", 0)) }
                    }
                }
                "programs" -> MatrixCursor(arrayOf("_id", "channel_id", "title", "start_time", "end_time", "poster_uri")).apply {
                    val ids = a!!.single().split(',').map { it.toLong() }
                    asked += ids.size
                    if (base + 3 in ids) {
                        addRow(arrayOf(1, base + 3, "Earlier", NOW - 90 * min, NOW - 30 * min, null))
                        addRow(arrayOf(2, base + 3, "The Report", NOW - 30 * min, NOW + 30 * min, "https://img.example/report.jpg"))
                        addRow(arrayOf(3, base + 3, "Later", NOW + 30 * min, NOW + 90 * min, null))
                    }
                }
                "continue" -> MatrixCursor(arrayOf("title", "subtitle", "poster_uri", "backdrop_uri", "progress", "updated_at", "intent_uri")).apply {
                    addRow(arrayOf("Harbour", "S2 E5 \u00B7 Tide", "https://img.example/p.jpg", "https://img.example/b.jpg", 40, NOW - 1000, own("com.sportio.tv")))
                    addRow(arrayOf("Next One", null, "https://img.example/n.jpg", null, 0, NOW, own("com.sportio.tv")))
                    addRow(arrayOf("Elsewhere", null, null, null, 10, NOW, own("com.other.app")))
                }
                else -> null
            }
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    enum class Mode { OLD, BLOCKED, OPEN }

    companion object {
        const val AUTH = "com.sportio.tv.corefeed"
        val NOW = System.currentTimeMillis()
        var mode = Mode.OPEN
        var base = 0L
        var extra = 0
        val asked = ArrayList<Int>()
        fun own(pkg: String) = Intent().setClassName(pkg, "$pkg.Main").putExtra("title", 7).toUri(Intent.URI_INTENT_SCHEME)
    }

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val source = AppFeeds.Source("com.sportio.tv", AUTH)
    private val news = FeedLive.groupKey("News")

    @Before
    fun register() {
        mode = Mode.OPEN; base = 0L; extra = 0; asked.clear()
        val info = ProviderInfo().apply {
            authority = AUTH; packageName = "com.sportio.tv"; name = Feed::class.java.name; exported = true
            applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = "com.sportio.tv" }
        }
        Robolectric.buildContentProvider(Feed::class.java).create(info)
        shadowOf(context.packageManager).addResolveInfoForIntent(Intent(AppFeeds.ACTION), ResolveInfo().apply { providerInfo = info })
    }

    private fun rows() = FeedLive.homeRows(context, listOf(source), NOW)
    private fun show(key: String) = FeedFilters.setLiveRow(context, AUTH, key, true)

    @Test
    fun nothingShowsUntilARowIsPicked() {
        assertTrue(rows().isEmpty())
        assertTrue(asked.isEmpty())
        show(news)
        assertEquals(listOf("News"), rows().map { it.name })
    }

    @Test
    fun aCardShowsWhatIsOnAndOpensItsChannel() {
        show(news)
        val (zed, alpha) = rows().single().items
        assertEquals("The Report", zed.title)
        assertEquals("Zed News", zed.episodeTitle)
        assertEquals(0.5f, zed.progress, 0.001f)
        assertEquals("https://img.example/z.png", zed.art)
        assertTrue(zed.logo)
        val open = zed.intent()!!
        assertEquals("sportio://channels?id=3", open.dataString)
        assertEquals("com.sportio.tv", open.`package`)
        // No guide and no logo: the channel's name, no bar.
        assertEquals("Alpha News", alpha.title)
        assertNull(alpha.art)
        assertEquals(0f, alpha.progress)
    }

    @Test
    fun eachRowHasItsOwnCardLook() {
        show(news)
        val id = FeedLive.rowId(AUTH, news)
        FeedFilters.setLiveStyle(context, id, FeedLive.Style.ART)
        rows().single().items.first().let { assertEquals("https://img.example/report.jpg", it.art); assertFalse(it.logo) }
        asked.clear()
        FeedFilters.setLiveStyle(context, id, FeedLive.Style.LOGO)
        rows().single().items.first().let { assertEquals("Zed News", it.title); assertTrue(it.logo) }
        assertTrue("logos alone need no guide", asked.isEmpty())
    }

    @Test
    fun favouritesOrderCountAndName() {
        extra = 40
        listOf(FeedLive.ALL, FeedLive.FAVOURITES, news).forEach(::show)
        assertEquals(listOf("favourites", "all", "g:News"), rows().map { it.liveKey })
        assertEquals(listOf("Zed News"), rows()[0].items.map { it.episodeTitle })
        assertEquals(20, rows()[1].items.size)
        val id = FeedLive.rowId(AUTH, news)
        FeedFilters.setLeagueOrder(context, id, FeedFilters.LeagueOrder.NAME)
        FeedFilters.setName(context, id, "Headlines")
        rows()[2].let { assertEquals("Alpha News", it.items.first().title); assertEquals("Headlines", it.label) }
        FeedFilters.setFavouritesOnly(context, id, true)
        assertEquals(1, rows()[2].items.size)
    }

    @Test
    fun theGuideIsReadInPagesOfNoMoreThan120() {
        FeedLive.onNow(context, AUTH, (1L..250L).toList(), NOW)
        assertEquals(listOf(120, 120, 10), asked)
    }

    @Test
    fun aReloadedPlaylistKeepsTheRowAndItsCards() {
        show(news)
        val before = rows().single()
        base = 5000
        val after = rows().single()
        assertEquals(before.id, after.id)
        assertEquals(before.items.map { it.id }, after.items.map { it.id })
        assertEquals("sportio://channels?id=5003", after.items.first().intent()!!.dataString)
    }

    @Test
    fun anOldOrBlockedAppGivesNoRowAndNoError() {
        show(news)
        mode = Mode.BLOCKED
        assertTrue(rows().isEmpty())
        assertEquals(emptyList<FeedLive.Channel>(), FeedLive.channels(context, AUTH))
        mode = Mode.OLD
        assertTrue(rows().isEmpty())
        assertNull(FeedLive.channels(context, AUTH))
    }

    @Test
    fun cardsAreReadAgainWhenAProgrammeEnds() {
        show(news)
        val r = rows()
        assertFalse(FeedLive.due(r, NOW, NOW + 30_000))
        assertFalse(FeedLive.due(r, NOW, NOW + 2 * 60_000))
        assertTrue(FeedLive.due(r, NOW + 29 * 60_000, NOW + 30 * 60_000 + 1000))
        assertTrue(FeedLive.due(r, NOW, NOW + 5 * 60_000))
        assertFalse(FeedLive.due(emptyList(), 0, NOW))
    }

    @Test
    fun showsPartWayThroughJoinContinueWatching() {
        val list = FeedLive.continuing(context, listOf(source))
        assertEquals("another app's screen is never opened for a feed", listOf("Harbour", "Next One"), list.map { it.item.title })
        val harbour = list.first().item
        assertEquals("S2 E5 \u00B7 Tide", harbour.shortLine())
        assertEquals("https://img.example/b.jpg", harbour.art)
        assertEquals(0.4f, harbour.progress, 0.001f)
        assertEquals("a percentage is not minutes left", 0L, harbour.remainingMs)
        assertFalse(list[1].started)
        // The TV's own list has the same show, watched longer ago: once in the row, the newer one.
        val tv = WatchNext.Entry(NOW - 9000, WatchItem(1, "harbour ", null, null, null, 1, 100_000, "com.other", null, null), true)
        assertEquals(listOf("Harbour", "Next One"), WatchNext.pick(listOf(tv) + list).map { it.title })
        // Without the TV listings permission, the app's own shows are still there.
        assertFalse(WatchNext.granted(context))
        assertEquals(2, WatchNext.load(context, list).size)
    }

    @Test
    fun onlyTheAppsOwnScreenIsKept() {
        assertNotNull(FeedLive.ownIntent(own("com.sportio.tv"), "com.sportio.tv"))
        assertNull(FeedLive.ownIntent(own("com.other.app"), "com.sportio.tv"))
        assertNull(FeedLive.ownIntent("intent:#Intent;action=android.intent.action.VIEW;end", "com.sportio.tv"))
        assertNull(FeedLive.ownIntent(null, "com.sportio.tv"))
        val risky = Intent().setClassName("com.sportio.tv", "com.sportio.tv.Main").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, WatchItem(1, "t", null, null, null, 0, 0, null, null,
            FeedLive.ownIntent(risky.toUri(Intent.URI_INTENT_SCHEME), "com.sportio.tv")).intent()!!.flags)
    }
}
