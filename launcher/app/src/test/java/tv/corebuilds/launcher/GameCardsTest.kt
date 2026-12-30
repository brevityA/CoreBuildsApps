package tv.corebuilds.launcher

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A home feed's games: their teams, the one line on their cards, and each game once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
class GameCardsTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val now = 1_800_000_000_000L
    private val min = 60_000L

    private fun game(home: String, away: String, start: Long = now + 45 * min, kind: AppFeeds.Kind = AppFeeds.Kind.UPCOMING, id: Long = 1, art: String? = null, league: String = "EPL", score: String? = null, fav: Boolean = false, line: String? = null) =
        WatchItem(id, "$home vs $away", null, null, line, 0, 0, "p", art, "x://$id", live = kind == AppFeeds.Kind.LIVE, startMs = start, endMs = start + 180 * min,
            game = GameInfo(home, away, league, kind, score, fav))

    @Test
    fun teamsComeFromTheColumnsOrTheTitle() {
        assertEquals("A" to "B", GameCards.teams("A", "B", "Cup final"))
        // The order of the title, and so of its score, not of who is at home.
        assertEquals("Celtics" to "Heat", GameCards.teams("Heat", "Celtics", "Celtics at Heat"))
        // Also when the title shortens the names, unless both teams answer to the short one.
        assertEquals("Phoenix Suns" to "Golden State Warriors", GameCards.teams("Golden State Warriors", "Phoenix Suns", "Suns at Warriors"))
        assertEquals("Auburn Tigers" to "Louisville Cardinals", GameCards.teams("Louisville Cardinals", "Auburn Tigers", "Auburn vs Louisville"))
        assertEquals("LSU Tigers" to "Auburn Tigers", GameCards.teams("LSU Tigers", "Auburn Tigers", "Tigers vs Tigers"))
        assertEquals("Hawks" to "Pistons", GameCards.teams(null, null, "Hawks vs Pistons"))
        assertEquals("Celtics" to "Heat", GameCards.teams("Celtics", null, "Celtics @ Heat"))
        assertNull(GameCards.teams(null, null, "UFC 300"))
        assertNull(GameCards.teams(null, null, "One vs Two vs Three"))
        assertEquals("112–104", GameCards.score("112 – 104"))
        assertEquals("3–17", GameCards.score("NCAAF · MINN 3 – 17 UCF · 2:50 - 4TH · ABC"))
        assertNull(GameCards.score("NBA · 2:50 - 4TH"))
        assertNull(GameCards.score("NBA"))
        assertNull(GameCards.score("Week 3-4 preview"))
    }

    @Test
    fun theChipCountsDownThenGoesLiveThenEnds() {
        val g = game("Coventry", "Chelsea")
        assertEquals("In 45 min", GameCards.status(context, g, now))
        assertEquals("In 1 min", GameCards.status(context, g, now + 44 * min + 30_000))
        assertEquals("LIVE", GameCards.status(context, g, now + 45 * min))
        assertEquals("Ended", GameCards.status(context, g, now + 300 * min))
        assertTrue(GameCards.status(context, game("A", "B", now + 90 * min), now).contains(":"))
        assertEquals("Final 2 - 1", GameCards.status(context, game("A", "B", now - 300 * min, AppFeeds.Kind.RESULT, score = "2 - 1", line = "Final · 2 - 1"), now))
        assertEquals("★ LIVE", GameCards.status(context, game("A", "B", now - min, AppFeeds.Kind.LIVE, fav = true), now))
    }

    @Test
    fun hiddenScoresLeaveNoNumberAnywhere() {
        val g = game("Celtics", "Heat", now - min, AppFeeds.Kind.LIVE, score = "112\u2013104", line = "NBA \u00B7 BOS 112 \u2013 104 MIA \u00B7 2:50 - 4TH")
        val plain = GameCards.withoutScore(g)
        assertEquals("LIVE", GameCards.status(context, plain, now))
        assertEquals("NBA \u00B7 2:50 - 4TH", plain.episodeTitle)
        assertEquals("Final", GameCards.withoutScore(g.copy(live = false, episodeTitle = "Final \u00B7 88 - 79 (OT)")).episodeTitle)
        assertEquals("BOS vs MIA", GameCards.withoutScore(g.copy(title = "BOS 112 - 104 MIA")).title)
        // Times and league names are not scores.
        assertEquals("7:00-9:00 \u00B7 Serie A", GameCards.withoutScore(g.copy(episodeTitle = "7:00-9:00 \u00B7 Serie A")).episodeTitle)
    }

    @Test
    fun anOldCopyOfALiveGameKeepsOnlyItsLeague() {
        val g = game("Celtics", "Heat", now - min, AppFeeds.Kind.LIVE, league = "NBA", score = "3\u20137", line = "NBA \u00B7 3 \u2013 7 \u00B7 1ST")
        val old = GameCards.outdated(g)
        assertEquals("LIVE", GameCards.status(context, old, now))
        assertEquals("NBA", old.episodeTitle)
        val result = game("A", "B", now - 300 * min, AppFeeds.Kind.RESULT, score = "2\u20131", line = "Final \u00B7 2 \u2013 1")
        assertEquals(result, GameCards.outdated(result))
    }

    @Test
    fun aGameSentTwiceShowsOnceWithThePicture() {
        val short = game("Ipswich", "Brentford", id = 1)
        val full = game("Ipswich Town", "Brentford", id = 2, art = "https://img.example/p.jpg")
        assertEquals(listOf(2L), GameCards.once(listOf(short, full)) { it }.map { it.id })
        // A favourite keeps its mark, whichever copy the picture came with.
        assertEquals(listOf(3L), GameCards.once(listOf(full, game("Ipswich", "Brentford", id = 3, fav = true))) { it }.map { it.id })
        // Another start, league or opponent is another game.
        assertFalse(GameCards.same(short, full.copy(startMs = now)))
        assertFalse(GameCards.same(short, game("Ipswich", "Brentford", league = "Women")))
        assertTrue(GameCards.twins(short, game("Brentford", "Ipswich Town", now + 50 * min, id = 3)))
        assertFalse(GameCards.twins(short, game("Brentford", "Ipswich Town", now + 500 * min, id = 3)))
        assertFalse(GameCards.same(game("Manchester United", "Leeds"), game("Manchester City", "Leeds")))
    }

    @Test
    fun aCardTurnsLiveWithoutARebuild() {
        val card = WatchCard(context, game("Coventry", "Chelsea", System.currentTimeMillis() + 30 * min), WatchInfo(layout = WatchLayout.CARD), kind = RowKind.CHANNELS)
        assertTrue(card.contentDescription.startsWith("In 30 min"))
        card.refreshGame(System.currentTimeMillis() + 31 * min)
        assertTrue(card.contentDescription.startsWith("LIVE"))
    }

    @Test
    fun aTeamWithNoBadgeGetsItsInitials() {
        assertEquals("IND", Matchup.initials("India"))
        assertEquals("GSW", Matchup.initials("Golden State Warriors"))
        assertEquals("", Matchup.initials("?"))
    }
}
