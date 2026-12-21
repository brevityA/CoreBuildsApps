package dev.corebuilds.line

import dev.corebuilds.line.EspnFeed.Game
import dev.corebuilds.line.EspnFeed.State
import dev.corebuilds.line.EspnFeed.Team
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class HomeFeedTest {
    private val now = 1797724800000L
    private val hour = 3_600_000L
    private val config = HomeFeedConfig.parse("""{"v":1,"favorites":["NYR"],"aliases":[["tsn 4","TSN4"]],"tiers":[],"channels":{"TSN4":"CA| TSN 4 FHD"}}""")!!

    private fun game(id: String, state: State, start: Long, away: String = "MTL", home: String = "TOR", nets: List<String> = emptyList()) =
        Game(id, "nhl", "NHL", state, start, if (state == State.UPCOMING) "12/19 - 7:00 PM EST" else "2nd", Team(away, "$away Town", "1"), Team(home, "$home City", "2"), "", nets)

    @Test
    fun liveThenUpcomingThenResultsWithFavouritesFirst() {
        val cards = HomeFeed.cards(listOf(
            game("final-old", State.FINAL, now - 20 * hour),
            game("final", State.FINAL, now - 4 * hour),
            game("later", State.UPCOMING, now + 5 * hour),
            game("fav-later", State.UPCOMING, now + 9 * hour, home = "NYR"),
            game("soon", State.UPCOMING, now + hour),
            game("live", State.LIVE, now - hour),
            game("tomorrow+", State.UPCOMING, now + 30 * hour),
            game("stale", State.UPCOMING, now - 7 * hour),
        ), config, now)
        assertEquals(listOf("live", "fav-later", "soon", "later", "final"), cards.map { linkId(it.link) })
    }

    @Test
    fun aCardNamesBothTeamsInFullAndTheViewersChannel() {
        val c = HomeFeed.cards(listOf(game("1", State.LIVE, now, nets = listOf("SN", "TSN 4"))), config, now).single()
        assertEquals("MTL Town at TOR City", c.title)
        assertEquals("NHL · MTL 1 – 2 TOR · 2nd · CA| TSN 4 FHD", c.subtitle)
        assertEquals("live", c.state)
        assertEquals("NHL", c.category)
    }

    @Test
    fun upcomingCardsCarryNoEasternTimeDetailOrScore() {
        val c = HomeFeed.cards(listOf(game("1", State.UPCOMING, now + hour, nets = listOf("ESPN"))), config, now).single()
        assertEquals("NHL · ESPN", c.subtitle)
        // A network the playlist does not carry keeps ESPN's own spelling, not the matcher's capitals.
        val other = HomeFeed.cards(listOf(game("2", State.UPCOMING, now + hour, nets = listOf("Peacock", "USA Net"))), config, now).single()
        assertEquals("NHL · Peacock", other.subtitle)
    }

    @Test
    fun theLinkReadsBackAsThePageExpects() {
        val c = HomeFeed.cards(listOf(game("401802001", State.LIVE, now)), config, now).single()
        assertTrue(c.link.startsWith("coreline://game?"))
        val q = c.link.substringAfter('?').split('&').associate { p -> p.substringBefore('=') to URLDecoder.decode(p.substringAfter('='), "UTF-8") }
        assertEquals(mapOf("id" to "401802001", "league" to "NHL", "away" to "MTL Town", "home" to "TOR City", "start" to now.toString()), q)
    }

    @Test
    fun noCardCarriesAUrlOtherThanItsOwnLink() {
        val cards = HomeFeed.cards(listOf(game("1", State.LIVE, now, nets = listOf("TSN 4"))), config, now)
        for (c in cards) for (v in listOf(c.title, c.subtitle, c.category)) assertFalse(v, "://" in v)
    }

    @Test
    fun atMostTwentyCardsAndEachGameOnce() {
        val many = (1..30).map { game("g$it", State.UPCOMING, now + it * 60_000L) } + game("g1", State.UPCOMING, now + 60_000L)
        val cards = HomeFeed.cards(many, config, now)
        assertEquals(HomeFeed.MAX_CARDS, cards.size)
        assertEquals(cards.size, cards.map { it.id }.toSet().size)
    }

    @Test
    fun favouritesMatchAnAbbreviationOrAWholeWordOnly() {
        val g = game("1", State.LIVE, now, away = "CHI", home = "NYY")
        assertTrue(HomeFeed.favourite(g, listOf("CHI")))
        assertTrue(HomeFeed.favourite(g, listOf("TOWN")))
        assertFalse(HomeFeed.favourite(g, listOf("CHIEFS")))
        assertFalse(HomeFeed.favourite(g, listOf("NY")))
    }

    @Test
    fun readsAgainOnTheLaunchersScoresSchedule() {
        assertEquals(HomeFeedCache.LIVE_MS, HomeFeedCache.interval(listOf(game("1", State.LIVE, now)), now))
        assertEquals(HomeFeedCache.SOON_MS, HomeFeedCache.interval(listOf(game("1", State.UPCOMING, now + 30 * 60_000L)), now))
        assertEquals(HomeFeedCache.IDLE_MS, HomeFeedCache.interval(listOf(game("1", State.UPCOMING, now + 5 * hour)), now))
        assertEquals(HomeFeedCache.IDLE_MS, HomeFeedCache.interval(emptyList(), now))
    }

    @Test
    fun refreshesItselfOnlyWhileAGameIsLiveOrSoonAndSomeoneIsLooking() {
        val live = listOf(game("1", State.LIVE, now))
        val soon = listOf(game("2", State.UPCOMING, now + 30 * 60_000L))
        val later = listOf(game("3", State.UPCOMING, now + 5 * hour))
        // Live: every 2 minutes, not every minute (each change rebuilds the launcher's rows).
        assertEquals(HomeFeedCache.REFRESH_MIN_MS, HomeFeedCache.refreshDelay(listOf(later, live), now, now))
        assertEquals(HomeFeedCache.SOON_MS, HomeFeedCache.refreshDelay(listOf(later, soon), now, now))
        // Nothing live or soon: wait for the launcher to ask.
        assertEquals(null, HomeFeedCache.refreshDelay(listOf(later), now, now))
        assertEquals(null, HomeFeedCache.refreshDelay(emptyList(), now, now))
        // The launcher has not read the feed for 10 minutes: nobody is looking, so stop.
        assertEquals(null, HomeFeedCache.refreshDelay(listOf(live), now, now - HomeFeedCache.WATCHED_MS))
    }

    private fun linkId(link: String) = URLDecoder.decode(link.substringAfter("id=").substringBefore('&'), "UTF-8")
}
