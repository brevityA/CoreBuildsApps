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
                "topx" -> if (mode == Mode.OLD) null else MatrixCursor(arrayOf("manifest_url", "shape", "show_year", "logo_color")).apply {
                    if (mode == Mode.OPEN) addRow(arrayOf(manifest, "landscape", 0, 0))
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
        const val LISTS = "https://lists.example/c/secret/manifest.json"
        var manifest: String? = null
        fun own(pkg: String) = Intent().setClassName(pkg, "$pkg.Main").putExtra("title", 7).toUri(Intent.URI_INTENT_SCHEME)
    }

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val source = AppFeeds.Source("com.sportio.tv", AUTH)
    private val news = FeedLive.groupKey("News")

    @Before
    fun register() {
        mode = Mode.OPEN; base = 0L; extra = 0; asked.clear(); manifest = null
        TopLists.forget(context, AUTH)
        got.clear(); down = false
        TopLists.fetch = { url -> got += url; if (down) throw java.io.IOException("down"); web.getValue(url) }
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

    // ------------------------------------------------------------ top lists

    private val got = ArrayList<String>()
    private var down = false
    private val films = "t:movie/today m"
    private val web = hashMapOf(
        LISTS to """{"catalogs":[{"id":"today m","type":"movie","name":"Top 25 Movies","extra":[{"name":"skip","isRequired":false}]},
            {"id":"find","type":"movie","name":"Search","extra":[{"name":"search","isRequired":true}]},
            {"id":"today-s","type":"series","name":"Top 25 Series"}]}""",
        "https://lists.example/c/secret/catalog/movie/today%20m.json" to """{"metas":[
            {"id":"tmdb:1","type":"movie","name":"First: \"One\" & Co","poster":"https://img.example/1.jpg","posterShape":"landscape","releaseInfo":"2026"},
            {"id":"tt2","type":"movie","name":"Second","poster":"https://img.example/2.jpg","background":"https://img.example/2b.jpg","genres":["Drama"],"imdbRating":"7.1","runtime":"95 min","description":"A story."},
            {"id":"tt2","type":"movie","name":"Second again"},{"name":"No id"},
            {"id":"tt3","type":"movie","name":"Third","poster":"javascript:alert(1)"}]}""",
    )
    private fun refresh(at: Long = NOW, force: Boolean = false) = TopLists.refresh(context, AUTH, FeedFilters.liveRows(context, AUTH), force, at)

    @Test
    fun aTopListIsARowOnlyWhenPickedAndHomeNeverWaitsForIt() {
        manifest = LISTS
        assertFalse("nothing is asked until a list is on Home", refresh())
        show(films)
        assertTrue("Home draws what is saved, and does not fetch", rows().isEmpty())
        assertTrue(got.isEmpty())
        assertTrue(refresh())
        val row = rows().single()
        assertEquals("Top 25 Movies", row.name)
        assertEquals(listOf("First: \"One\" & Co", "Second", "Third"), row.items.map { it.title })
        assertEquals("only the list on Home is fetched", 2, got.size)
        // A wide cover fills the card; a tall poster gives way to the backdrop, with the title over it.
        assertEquals(listOf(true, false, false), row.items.map { it.cover })
        assertEquals(listOf("https://img.example/1.jpg", "https://img.example/2b.jpg", null), row.items.map { it.art })
        // For Show art, kept with the list: the tall poster where the list has one, and what it says of the title.
        assertEquals(listOf(null, "https://img.example/2.jpg", null), row.items.map { it.tall })
        assertEquals(ShowFacts(null, listOf("DRAMA"), "\u2605 7.1", "A story.", 95), row.items[1].facts)
        assertTrue(row.items.all { it.scene })
    }

    @Test
    fun aTitleOpensItsOwnPageInTheApp() {
        manifest = LISTS
        show(films); refresh()
        val open = rows().single().items.first().intent()!!
        assertEquals("com.sportio.tv/com.sportio.tv.MainActivity", open.component!!.flattenToString())
        val t = org.json.JSONObject(open.getStringExtra("deeplink_title")!!)
        assertEquals(listOf("movie", "tmdb:1", "First: \"One\" & Co"), listOf(t.getString("type"), t.getString("id"), t.getString("name")))
    }

    @Test
    fun listsAreAskedForOnceAnHourAndSurviveAServerThatIsDown() {
        manifest = LISTS
        show(films); refresh(); got.clear()
        assertFalse(refresh(NOW + 30 * 60_000L))
        assertTrue(got.isEmpty())
        down = true
        assertFalse(refresh(NOW + 61 * 60_000L))
        assertEquals("the last copy still shows", 3, rows().single().items.size)
        got.clear()
        assertFalse(refresh(NOW + 63 * 60_000L))
        assertTrue("not asked again for five minutes", got.isEmpty())
        down = false
        refresh(NOW + 67 * 60_000L)
        assertEquals(1, got.size)
    }

    @Test
    fun noListsPickedOrNotAllowedMeansNoRow() {
        manifest = LISTS
        show(films); refresh()
        assertEquals(1, rows().size)
        mode = Mode.BLOCKED
        assertTrue(rows().isEmpty())
        mode = Mode.OPEN; manifest = null
        assertTrue(rows().isEmpty())
        manifest = "http://lists.example/manifest.json"
        assertTrue("https only", rows().isEmpty())
        mode = Mode.OLD
        assertTrue(rows().isEmpty())
    }

    @Test
    fun theListsAddressIsNeverSaved() {
        manifest = LISTS
        show(films); refresh()
        val kept = context.cacheDir.listFiles()!!.filter { it.name.startsWith("toplists") }
        assertEquals(1, kept.size)
        assertFalse("secret" in kept.single().readText())
    }

    // ------------------------------------------------------------ radio

    private fun playsRadio() = shadowOf(context.packageManager).run {
        val main = android.content.ComponentName("com.sportio.tv", "com.sportio.tv.MainActivity")
        addActivityIfNotPresent(main)
        addIntentFilterForActivity(main, android.content.IntentFilter(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT); addDataScheme("sportio"); addDataAuthority("radio", null)
        })
    }

    @Test
    fun aStationPlaysInTheAppByItsOwnSteadyNumber() {
        show(RadioStations.KEY)
        assertTrue("an app that plays no radio has no row", rows().isEmpty())
        playsRadio()
        assertEquals(listOf("sportio://radio"), rows().single().items.map { it.intent()!!.dataString })
        assertTrue(RadioStations.add(context, "Jazz & Blues", "http://a.example/live?x=1&y=2", "https://a.example/l.png"))
        assertTrue(RadioStations.add(context, "Rock", "https://b.example/rock", null))
        assertTrue("the same station twice is one", RadioStations.add(context, "Again", "https://b.example/rock", null))
        val first = rows().single().items.first().intent()!!
        assertEquals("com.sportio.tv", first.`package`)
        val link = first.data!!
        assertEquals("http://a.example/live?x=1&y=2", link.getQueryParameter("url"))
        assertEquals("Jazz & Blues", link.getQueryParameter("name"))
        val number = link.getQueryParameter("channel")!!.toLong()
        assertTrue(number < 0)
        // Removed and another added: its number is not handed on, and it has the same one if it comes back.
        val rock = RadioStations.all(context)[1].number
        RadioStations.remove(context, rock)
        RadioStations.add(context, "News", "https://c.example/news", null)
        assertFalse(RadioStations.all(context).any { it.number == rock })
        assertEquals(number, RadioStations.all(context)[0].number)
        RadioStations.add(context, "Rock", "https://b.example/rock", null)
        assertEquals(rock, RadioStations.all(context)[2].number)
        RadioStations.remove(context, rock)
        RadioStations.first(context, RadioStations.all(context)[1].number)
        assertEquals(listOf("News", "Jazz & Blues"), RadioStations.all(context).map { it.name })
    }

    @Test
    fun onlyAWebStreamIsAStation() {
        listOf("", "file:///etc/hosts", "javascript:x", "intent:#Intent;end", "not a link", "ftp://a.example/x", "a.example/x", "https://nohost").forEach {
            assertFalse(it, RadioStations.add(context, "x", it, null))
        }
        val found = RadioStations.parse("""[{"name":" Jazz ","url":"http://a.example/x.m3u","url_resolved":"http://a.example/x","favicon":"http://a.example/i.ico","countrycode":"US","codec":"MP3","bitrate":128},
            {"name":"Jazz copy","url_resolved":"http://a.example/x"},{"name":"","url":"http://b.example"},{"name":"Bad","url":"mms://c.example"}]""")
        assertEquals(listOf(RadioStations.Found("Jazz", "http://a.example/x", null, "US \u00B7 MP3 \u00B7 128 kbps")), found)
    }

    /** The stations are in the viewer's own order, not the app's: the row's setting says so. */
    @Test
    fun theRadioRowsOrderIsTheViewersOwn() {
        // Closed when done: a Home left open keeps its cards in CardLayers for every later test.
        val home = Robolectric.buildActivity(LauncherActivity::class.java).setup()
        val activity = home.get()
        fun order(key: String) = activity.feedLiveRowPage(source, key).items.first { it.title == activity.getString(R.string.feed_live_order) }.value
        assertEquals(activity.getString(R.string.radio_order_yours), order(RadioStations.KEY))
        assertEquals(activity.getString(R.string.feed_order_app), order(FeedLive.ALL))
        FeedFilters.setLeagueOrder(context, FeedLive.rowId(AUTH, RadioStations.KEY), FeedFilters.LeagueOrder.NAME)
        assertEquals(activity.getString(R.string.feed_order_name), order(RadioStations.KEY))
        home.close()
    }

    @Test
    fun sixRowsAtMostOfEveryKindTogether() {
        extra = 1; manifest = LISTS; playsRadio()
        listOf(FeedLive.ALL, FeedLive.FAVOURITES, news, FeedLive.groupKey("Sports"), FeedLive.groupKey("Extra"), films, RadioStations.KEY).forEach(::show)
        refresh()
        assertEquals(FeedLive.MAX_ROWS, rows().size)
    }

    @Test
    fun theInfoLineNamesTheAppOnce() {
        assertEquals("Today 5:00 AM \u00B7 NFL \u00B7 OK to play",
            FeedLive.infoLine("Today 5:00 AM \u00B7 NFL", "Stadium Sync", "Stadium Sync \u00B7 NFL", "OK to play"))
        // A row renamed by the user no longer says whose it is, so the line does.
        assertEquals("NFL \u00B7 Stadium Sync", FeedLive.infoLine("NFL", "Stadium Sync", "Sunday games", null))
    }
}
