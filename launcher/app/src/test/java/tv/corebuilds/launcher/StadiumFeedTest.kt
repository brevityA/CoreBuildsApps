package tv.corebuilds.launcher

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Color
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
import org.robolectric.annotation.GraphicsMode

/** Stadium Sync 3.121's home feed as read on the emulator (2026-12-23): badges, no poster, `league`, progress on every card. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StadiumFeedTest {
    class Feed : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? {
            val hour = 3_600_000L
            val cols = arrayOf("_id", "row", "title", "subtitle", "state", "start_time", "end_time", "poster_uri", "intent_uri", "progress",
                "home_badge", "away_badge", "home_name", "away_name", "home_color", "away_color", "league")
            return when (uri.lastPathSegment) {
                "info" -> MatrixCursor(arrayOf("_id", "title", "guide_title", "guide_uri", "schema_version")).apply { addRow(arrayOf(0, "Games", "TV Guide", "sportio://guide", 3)) }
                "items" -> MatrixCursor(cols).apply {
                    // 3.132 gives games that have not started a score of nought each.
                    addRow(arrayOf(1, "NBA — Live & upcoming", "Hawks vs Pistons", "NBA · 0 - 0", "upcoming", NOW + 5 * hour, NOW + 8 * hour, null, "sportio://events?id=1", 0,
                        "https://img.example/nba/23.png", "https://img.example/nba/25.png", "Atlanta Hawks", "Detroit Pistons", null, "c8102e", "NBA"))
                    // The feed had not been refreshed: still "upcoming" an hour after it ended, at 99.
                    addRow(arrayOf(2, "NBA — Live & upcoming", "Wizards vs Raptors", "NBA", "upcoming", NOW - 4 * hour, NOW - hour, null, "sportio://events?id=2", 99,
                        "https://img.example/nba/50.png", "https://img.example/nba/34.png", "Washington Wizards", "Toronto Raptors", null, null, "NBA"))
                    // And five hours after (23 of 86 on the emulator): long over.
                    addRow(arrayOf(5, "NBA — Live & upcoming", "Magic vs Hornets", "NBA", "upcoming", NOW - 8 * hour, NOW - 5 * hour, null, "sportio://events?id=5", 99,
                        null, null, null, null, null, null, "NBA"))
                    // No state at all, past its end time.
                    addRow(arrayOf(6, "Other", "Stateless game", "NHL", null, NOW - 4 * hour, NOW - hour, null, "sportio://events?id=6", 0,
                        null, null, null, null, null, null, null))
                    addRow(arrayOf(3, "NBA — Results", "Thunder vs Pistons", "NBA", "final", NOW - 20 * hour, NOW - 17 * hour, null, "sportio://events?id=3", 100,
                        null, null, null, null, null, null, "NBA"))
                    // 3.136 leaves "live" on games over for hours, in its results row (at 100) and out of it (at 99).
                    addRow(arrayOf(7, "NBA — Results", "Celtics vs Cavaliers", "NBA · 88 - 79 · 4TH", "live", NOW - 4 * hour, NOW - hour, null, "sportio://events?id=7", 100,
                        null, null, "Boston Celtics", "Cleveland Cavaliers", null, null, "NBA"))
                    addRow(arrayOf(8, "NBA — Live & upcoming", "Suns vs Warriors", "NBA · 101 - 99", "live", NOW - 4 * hour, NOW - hour, null, "sportio://events?id=8", 99,
                        null, null, "Phoenix Suns", "Golden State Warriors", null, null, "NBA"))
                    addRow(arrayOf(9, "NBA — Live & upcoming", "Kings vs Jazz", "NBA", "live", NOW - 6 * hour, NOW - 3 * hour, null, "sportio://events?id=9", 99,
                        null, null, "Sacramento Kings", "Utah Jazz", null, null, "NBA"))
                    addRow(arrayOf(10, "NBA — Live & upcoming", "Bulls vs Nets", "NBA", "live", NOW - 8 * hour, NOW - 5 * hour, null, "sportio://events?id=10", 99,
                        null, null, "Chicago Bulls", "Brooklyn Nets", null, null, "NBA"))
                    // Named away side first, as American feeds do.
                    addRow(arrayOf(11, "NBA — Live & upcoming", "Heat at Knicks", "NBA", "upcoming", NOW + 5 * hour, NOW + 8 * hour, null, "sportio://events?id=11", 0,
                        "https://img.example/nba/home.png", "https://img.example/nba/away.png", "New York Knicks", "Miami Heat", "111111", "222222", "NBA"))
                    addRow(arrayOf(4, "Replays", "Cup final replay", "Football", "vod", 0, 0, "https://img.example/poster.jpg", "sportio://events?id=4", 40,
                        "https://img.example/a.png", "https://img.example/b.png", null, null, null, null, "UCL"))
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
        const val PKG = "com.sportio.tv"
        const val AUTH = "com.sportio.tv.corefeed"
        val NOW = System.currentTimeMillis()
    }

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before
    fun register() {
        HomeHarness.prepareTv()
        val info = ProviderInfo().apply {
            authority = AUTH
            packageName = PKG
            name = Feed::class.java.name
            exported = true
            applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = PKG }
        }
        Robolectric.buildContentProvider(Feed::class.java).create(info)
        shadowOf(context.packageManager).addResolveInfoForIntent(Intent(AppFeeds.ACTION), ResolveInfo().apply { providerInfo = info })
    }

    private fun cards() = AppFeeds.cards(context, PKG, NOW).associateBy { it.item.title }

    @Test
    fun aGameWithBadgesAndNoPosterGetsMatchupArt() {
        val c = cards()
        val art = c.getValue("Hawks vs Pistons").item.art!!
        assertTrue(Matchup.isMatchup(art))
        val u = Uri.parse(art)
        assertEquals("https://img.example/nba/23.png", u.getQueryParameter("h"))
        assertEquals("https://img.example/nba/25.png", u.getQueryParameter("a"))
        assertEquals("#C8102E", u.getQueryParameter("ac"))
        assertNull(u.getQueryParameter("hc"))
        // The badges, colours and names are in the order the title has the teams.
        val away = c.getValue("Heat at Knicks").item
        assertEquals("Miami Heat" to "New York Knicks", away.game!!.home to away.game!!.away)
        val v = Uri.parse(away.art!!)
        assertEquals(listOf("https://img.example/nba/away.png", "https://img.example/nba/home.png", "#222222", "#111111", "Miami Heat", "New York Knicks"),
            listOf("h", "a", "hc", "ac", "hn", "an").map(v::getQueryParameter))
        // A poster the app sends still wins, and a game with no badges is drawn from its teams' names.
        assertEquals("https://img.example/poster.jpg", c.getValue("Cup final replay").item.art)
        val named = c.getValue("Thunder vs Pistons").item.art!!
        assertFalse(Matchup.hasBadge(named))
        assertNotNull(Matchup.draw(named, 320) { _, _ -> null })
        // Initials stay out of the backdrop, which is the two colours alone.
        assertNotNull(Matchup.draw(named, 320) { _, _ -> null }!!.field)
    }

    @Test
    fun aGameLeftLiveAfterItEndedSaysEnded() {
        val c = cards()
        // In the app's results: over, and the score it had while on is not passed off as the final one.
        val done = c.getValue("Celtics vs Cavaliers")
        assertFalse(done.item.live)
        assertEquals(AppFeeds.Kind.RESULT, done.kind)
        assertEquals("Ended · NBA", done.item.episodeTitle)
        assertNull(done.item.badge)
        assertEquals("Ended", GameCards.status(context, done.item, NOW))
        // An hour over and not in the results may be extra time: still live, with its score.
        val late = c.getValue("Suns vs Warriors")
        assertTrue(late.item.live)
        assertEquals("101–99", late.item.game!!.score)
        // Three hours over is not; five hours over it leaves Home.
        assertEquals("Ended", GameCards.status(context, c.getValue("Kings vs Jazz").item, NOW))
        assertFalse(c.containsKey("Bulls vs Nets"))
        // Live before what has ended, on the row itself.
        val row = AppFeeds.load(context, NOW).first { it.name == "NBA — Live & upcoming" }.items.map { it.title }
        assertEquals("Suns vs Warriors", row.first())
        assertTrue(row.indexOf("Kings vs Jazz") > row.indexOf("Hawks vs Pistons"))
    }

    @Test
    fun onlyAnEndTimeLongPastOverrulesLive() {
        val hour = 3_600_000L
        assertFalse(AppFeeds.over("Results", 0, NOW))
        assertFalse(AppFeeds.over("Results", NOW + hour, NOW))
        assertTrue(AppFeeds.over("NHL — Results", NOW - 1, NOW))
        assertFalse(AppFeeds.over("Live & upcoming", NOW - 2 * hour, NOW))
        assertTrue(AppFeeds.over("Live & upcoming", NOW - 2 * hour - 1, NOW))
    }

    @Test
    fun progressIsForReplaysOnly() {
        val c = cards()
        assertEquals(0f, c.getValue("Hawks vs Pistons").item.progress)
        assertEquals(0f, c.getValue("Wizards vs Raptors").item.progress)
        assertEquals(0f, c.getValue("Thunder vs Pistons").item.progress)
        assertEquals(0.4f, c.getValue("Cup final replay").item.progress, 0.001f)
    }

    @Test
    fun aStaleUpcomingGameSaysItEndedThenGoes() {
        val c = cards()
        val stale = c.getValue("Wizards vs Raptors")
        assertEquals(AppFeeds.Kind.RESULT, stale.kind)
        assertTrue(stale.item.episodeTitle!!.startsWith(context.getString(R.string.feed_ended)))
        assertTrue(c.getValue("Thunder vs Pistons").item.episodeTitle!!.startsWith(context.getString(R.string.feed_final)))
        assertTrue(c.getValue("Stateless game").item.episodeTitle!!.startsWith(context.getString(R.string.feed_ended)))
        // Five hours past its end and still "upcoming": not on Home at all.
        assertTrue("Magic vs Hornets" !in c)
    }

    @Test
    fun aGameThatHasNotStartedHasNoScore() {
        val item = cards().getValue("Hawks vs Pistons").item
        assertNull(item.game!!.score)
        assertTrue(item.episodeTitle!!, item.episodeTitle!!.endsWith(" · NBA"))
        assertEquals("NBA", GameCards.unplayed("NBA · 0 - 0"))
        assertNull(GameCards.unplayed("0 – 0"))
        assertEquals("NFL · Week 3-4 preview · 7:00-9:00", GameCards.unplayed("NFL · Week 3-4 preview · 7:00-9:00"))
    }

    @Test
    fun leagueStandsInForCategory() {
        assertEquals("UCL", cards().getValue("Cup final replay").category)
    }

    @Test
    fun matchupColoursAreCheckedAndTheArtIsDrawn() {
        assertEquals("#1D428A", Matchup.colour("1d428a"))
        assertEquals("#FFFFFF", Matchup.colour("#fff"))
        assertNull(Matchup.colour("red"))
        assertNull(Matchup.colour("#12345"))
        // An http badge is tried over https, as posters are; anything else is no badge.
        assertEquals("https://plain.example/a.png", Uri.parse(Matchup.uri("http://plain.example/a.png", null, null, null)).getQueryParameter("h"))
        assertNull(Matchup.uri("ftp://plain.example/a.png", "content://x/y", null, null))
        val badge = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(200, 16, 46)) }
        val uri = Matchup.uri("https://img.example/h.png", "https://img.example/a.png", null, null)!!
        val asked = mutableListOf<String>()
        val drawn = Matchup.draw(uri, 320) { url, _ -> asked += url; if (url.endsWith("h.png")) badge.copy(Bitmap.Config.ARGB_8888, false) else null }
        assertNotNull(drawn)
        assertEquals(320, drawn!!.bitmap.width)
        assertEquals(180, drawn.bitmap.height)
        assertEquals(listOf("https://img.example/h.png", "https://img.example/a.png"), asked)
        // The away badge was not had: drawn, but worth trying again.
        assertFalse(drawn.complete)
        assertTrue(Matchup.draw(uri, 320) { _, _ -> badge.copy(Bitmap.Config.ARGB_8888, false) }!!.let { it.complete && it.field == null })
        // Neither badge to be had: no art, so the card falls back to the app's.
        assertNull(Matchup.draw(uri, 320) { _, _ -> null })
    }

    @Test
    fun aStationNamedTwiceIsShownOnce() {
        assertNull(NowPlayingReader.subtitle("Anon.FM", "Anon.FM"))
        assertNull(NowPlayingReader.subtitle("Anon.FM", " anon.fm "))
        assertNull(NowPlayingReader.subtitle("Anon.FM", "  "))
        assertEquals("Anon.FM", NowPlayingReader.subtitle("Song title", "Anon.FM"))
    }
}
