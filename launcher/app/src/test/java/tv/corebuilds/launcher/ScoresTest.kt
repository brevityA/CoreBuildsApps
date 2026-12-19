package tv.corebuilds.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

/** Scores: ESPN's scoreboard read into games, the widget's order, and a game's channel in Live TV. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScoresTest {
    private val board = """{
      "leagues": [{"id": "41", "name": "NCAA Men's Basketball", "logos": [{"href": "x"}]}],
      "season": {"type": 2},
      "events": [
        {"id": "401", "date": "2026-12-15T00:00Z", "name": "Duke Blue Devils at North Carolina Tar Heels", "shortName": "DUKE @ UNC",
         "competitions": [{"id": "401", "venue": {"fullName": "Dean Smith Center"},
           "competitors": [
             {"homeAway": "home", "winner": false, "score": "68", "team": {"abbreviation": "UNC", "displayName": "North Carolina Tar Heels", "logo": "y"}, "records": [{"summary": "8-2"}]},
             {"homeAway": "away", "winner": false, "score": "71", "team": {"abbreviation": "DUKE", "displayName": "Duke Blue Devils"}}
           ],
           "broadcasts": [{"market": "national", "names": ["ESPN2", "ESPN+"]}],
           "geoBroadcasts": [{"type": {"shortName": "TV"}, "media": {"shortName": "ESPN2"}}]}],
         "status": {"clock": 252, "displayClock": "4:12", "period": 2, "type": {"id": "2", "state": "in", "completed": false, "detail": "4:12 - 2nd Half", "shortDetail": "4:12 - 2nd"}}},
        {"id": "402", "date": "2026-12-15T02:30:00Z", "name": "Kansas at Kentucky", "shortName": "KU @ UK",
         "competitions": [{"competitors": [
             {"homeAway": "away", "score": "0", "team": {"abbreviation": "KU", "displayName": "Kansas Jayhawks"}},
             {"homeAway": "home", "score": "0", "team": {"abbreviation": "UK", "displayName": "Kentucky Wildcats"}}
           ], "broadcasts": []}],
         "status": {"type": {"state": "pre", "detail": "Mon, December 14th at 9:30 PM EST", "shortDetail": "12/14 - 9:30 PM EST"}}},
        {"id": "403", "date": "2026-12-14T19:00Z", "name": "Gonzaga at Baylor", "shortName": "GONZ @ BAY",
         "competitions": [{"competitors": [
             {"homeAway": "away", "winner": true, "score": "80", "team": {"abbreviation": "GONZ", "displayName": "Gonzaga Bulldogs"}},
             {"homeAway": "home", "winner": false, "score": "74", "team": {"abbreviation": "BAY", "displayName": "Baylor Bears"}}
           ], "status": {"type": {"state": "post", "shortDetail": "Final"}}}]},
        {"id": "404", "date": "2026-12-20T01:00Z", "shortName": "TBA @ TBA", "competitions": [{"competitors": [
             {"homeAway": "away", "team": {"abbreviation": "TBA", "displayName": "TBA"}},
             {"homeAway": "home", "team": {"abbreviation": "TBD", "displayName": "TBD"}}]}],
         "status": {"type": {"state": "pre"}}},
        {"name": "no id, dropped"}
      ]
    }"""

    private fun games() = Scores.parse(ByteArrayInputStream(board.toByteArray()), "NCAAB")

    @Test
    fun aScoreCardOpensStadiumSyncFirstThenCoreLine() {
        val stadium = "com.sportio.tv"
        val line = "dev.corebuilds.line"
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals(Scores.Opener.STADIUM, Scores.opener(context))
        assertEquals(stadium, Scores.openerPackage(Scores.Opener.STADIUM, setOf(stadium, line)))
        assertEquals(line, Scores.openerPackage(Scores.Opener.STADIUM, setOf(line)))
        assertEquals(line, Scores.openerPackage(Scores.Opener.LINE, setOf(stadium, line)))
        assertEquals(stadium, Scores.openerPackage(Scores.Opener.LINE, setOf(stadium)))
        assertNull(Scores.openerPackage(Scores.Opener.STADIUM, setOf("com.example")))
        Scores.setOpener(context, Scores.Opener.LINE)
        assertEquals(Scores.Opener.LINE, Scores.opener(context))
    }

    @Test
    fun espnScoreboardBecomesGames() {
        val g = games()
        // A slot with no teams yet (404) is dropped.
        assertEquals(listOf("NCAAB/401", "NCAAB/402", "NCAAB/403"), g.map { it.id })
        val live = g[0]
        assertEquals(Scores.State.LIVE, live.state)
        assertEquals("DUKE 71 – 68 UNC", live.line())
        assertEquals("4:12 - 2nd", live.detail)
        assertEquals(listOf("ESPN2", "ESPN+"), live.networks)
        assertEquals(Scores.time("2026-12-15T00:00:00Z"), live.startMs)
        // Before it starts, a 0–0 is not a score.
        assertEquals(Scores.State.UPCOMING, g[1].state)
        assertEquals("KU at UK", g[1].line())
        // The status inside the competition counts when the event has none.
        assertEquals(Scores.State.FINAL, g[2].state)
        assertEquals("GONZ 80 – 74 BAY", g[2].line())
        assertTrue(g[2].away!!.winner)
    }

    @Test
    fun espnTimesReadWithAndWithoutSeconds() {
        assertEquals(1797292800000L, Scores.time("2026-12-15T00:00Z"))
        assertEquals(1797292800000L, Scores.time("2026-12-15T00:00:00Z"))
        assertEquals(0L, Scores.time("soon"))
        assertEquals(0L, Scores.time(""))
    }

    @Test
    fun liveFirstThenSoonestThenLatestResult() {
        val order = Scores.ordered(games().reversed())
        assertEquals(listOf("NCAAB/401", "NCAAB/402", "NCAAB/403"), order.map { it.id })
    }

    @Test
    fun theWidgetStepsThroughGamesInProgressOnly() {
        val g = games()
        assertEquals(listOf("NCAAB/401"), Scores.widgetGames(g).map { it.id })
        assertEquals(listOf("NCAAB/402"), Scores.widgetGames(g.filter { it.state != Scores.State.LIVE }).map { it.id })
        assertEquals(listOf("NCAAB/403"), Scores.widgetGames(g.filter { it.state == Scores.State.FINAL }).map { it.id })
        assertEquals(0, Scores.widgetIndex(3, 0))
        assertEquals(1, Scores.widgetIndex(3, Scores.WIDGET_STEP_MS))
        assertEquals(0, Scores.widgetIndex(3, 3 * Scores.WIDGET_STEP_MS))
        assertEquals(0, Scores.widgetIndex(0, 99))
    }

    @Test
    fun aLeagueIsReadOftenOnlyWhileItHasAGameOn() {
        val g = games()
        val now = Scores.time("2026-12-15T00:30Z")
        assertEquals(60_000L, Scores.interval(g, now))
        val later = g.filter { it.state != Scores.State.LIVE }
        assertEquals(5 * 60_000L, Scores.interval(later, Scores.time("2026-12-15T02:00Z")))
        assertEquals(30 * 60_000L, Scores.interval(later, Scores.time("2026-12-14T20:00Z")))
        assertEquals(30 * 60_000L, Scores.interval(emptyList(), now))
    }

    @Test
    fun aGameFindsItsChannelInTheProvidersList() {
        assertEquals("ESPN2", Scores.channelKey("USA | ESPN 2 FHD"))
        assertEquals("ESPN2", Scores.channelKey("ESPN2 HD (East)"))
        assertEquals("ESPN", Scores.channelKey("US: ESPN"))
        fun ch(id: String, name: String) = LiveTv.Channel(id, 0, name, "1", "", "", "http://h/$id.ts")
        val list = listOf(ch("1", "US: ESPN HD"), ch("2", "USA | ESPN 2 FHD"), ch("3", "ESPN+ 01"))
        val live = games()[0]
        // ESPN2 is the game's first network: never plain ESPN, which only shares a prefix.
        assertEquals("2", Scores.liveChannel(live, list)?.id)
        assertNull(Scores.liveChannel(games()[1], list))
        assertNull(Scores.liveChannel(live, list.filter { it.id == "1" }))
    }

    @Test
    fun anUnreadableBoardIsAnError() {
        val bad = runCatching { Scores.parse(ByteArrayInputStream("<html>".toByteArray()), "NBA") }
        assertTrue(bad.isFailure)
        assertTrue(Scores.parse(ByteArrayInputStream("""{"events": []}""".toByteArray()), "NBA").isEmpty())
    }

    @Test
    fun onlyADayEitherSideIsShown() {
        val g = games()
        val now = Scores.time("2026-12-15T00:30Z")
        // Live, the 02:30 tip-off and the result from the day before all count.
        assertEquals(listOf("NCAAB/401", "NCAAB/402", "NCAAB/403"), Scores.current(g, now).map { it.id })
        // Two days on: the live game stays (ESPN still says live), the rest are out of the window.
        val later = now + 2 * Scores.WINDOW_MS
        assertEquals(listOf("NCAAB/401"), Scores.current(g, later).map { it.id })
        // Weeks before: an upcoming game (a bowl on Jan 3) is not shown yet.
        assertTrue(Scores.current(g, now - 3 * Scores.WINDOW_MS).none { it.id == "NCAAB/402" })
    }
}
