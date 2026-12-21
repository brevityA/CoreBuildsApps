package dev.corebuilds.line

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EspnFeedTest {
    private fun fixture(name: String) = File("../../tests/fixtures/$name")

    /** The same reply and the same answer as home-feed.test.mjs and the launcher's SharedFixturesTest. */
    @Test
    fun readsTheSharedScoreboardFixtureLikeThePage() {
        val got = EspnFeed.parse(fixture("espn-scoreboard.json").readText(), "nhl", "NHL")
        val want = JSONObject(fixture("espn-scoreboard.expected.json").readText()).getJSONArray("games")
        val names = JSONObject(fixture("channel-names.json").readText())
        val config = HomeFeedConfig.parse(JSONObject().put("v", 1).put("aliases", names.getJSONArray("pairs")).put("tiers", names.getJSONArray("tiers")).toString())!!
        assertEquals(want.length(), got.size)
        for (i in 0 until want.length()) {
            val w = want.getJSONObject(i)
            val g = got[i]
            assertEquals("id[$i]", w.getString("id"), g.id)
            assertEquals("state[$i]", w.getString("state"), g.state.name.lowercase())
            assertEquals("start[$i]", w.getLong("start"), g.startMs)
            assertEquals("detail[$i]", w.getString("detail"), g.detail)
            for ((side, team) in listOf("away" to g.away!!, "home" to g.home!!)) {
                val t = w.getJSONObject(side)
                assertEquals("$side abbr[$i]", t.getString("abbr"), team.abbr)
                assertEquals("$side name[$i]", t.getString("name"), team.name)
                assertEquals("$side score[$i]", t.getString("score"), team.score)
            }
            val nets = w.getJSONArray("networks")
            assertEquals("networks[$i]", (0 until nets.length()).map { nets.getString(it) }, g.networks)
            val chans = w.getJSONArray("channels")
            assertEquals("channels[$i]", (0 until chans.length()).map { chans.getString(it) }, g.networks.map(config::normalize).distinct())
        }
    }

    @Test
    fun skipsTbaSlotsAndBrokenEvents() {
        val text = """{"events":[
            {"id":"1","date":"2026-12-20T00:00Z","competitions":[{"competitors":[
              {"homeAway":"home","team":{"abbreviation":"TBA","displayName":"TBA"}},
              {"homeAway":"away","team":{"abbreviation":"TBD","displayName":"TBD"}}]}]},
            {"date":"2026-12-20T00:00Z"},
            "not an object",
            {"id":"2","date":"bad","status":{"type":{"state":"post"}},"competitions":[{"competitors":[
              {"team":{"abbreviation":"AAA","displayName":"Away Town"},"score":3},
              {"team":{"abbreviation":"HHH","displayName":"Home City"},"score":"1"}]}]}
        ]}"""
        val got = EspnFeed.parse(text, "nhl", "NHL")
        assertEquals(listOf("2"), got.map { it.id })
        // No homeAway: away is listed first. A number score reads as text. A bad date is 0.
        assertEquals("AAA", got[0].away!!.abbr)
        assertEquals("3", got[0].away!!.score)
        assertEquals(0L, got[0].startMs)
        assertEquals(EspnFeed.State.FINAL, got[0].state)
    }

    @Test
    fun readsEspnTimesWithSecondsFractionsAndOffsets() {
        assertEquals(1797724800000L, EspnFeed.time("2026-12-20T00:00Z"))
        assertEquals(1797724800000L, EspnFeed.time("2026-12-20T00:00:00Z"))
        assertEquals(1797724800000L, EspnFeed.time("2026-12-20T00:00:00.000Z"))
        assertEquals(1797724800000L, EspnFeed.time("2026-12-19T19:00-05:00"))
        assertEquals(1797724800000L, EspnFeed.time("2026-12-20T11:00+1100"))
        assertEquals(1797724800000L, EspnFeed.time("2026-12-20T00:00"))
        assertEquals(0L, EspnFeed.time(""))
        assertTrue(EspnFeed.time("20 December") == 0L)
    }

    @Test
    fun `asks for today and the next Eastern day, per group`() {
        // 2026-12-21 20:00 UTC: 24 h ahead is 2026-12-22 in New York.
        val now = 1_797_883_200_000L
        val base = "https://site.api.espn.com/apis/site/v2/sports/"
        val plain = EspnFeed.urls(HomeFeedConfig.League("nhl", "NHL", "hockey/nhl"), now)
        assertEquals(listOf("${base}hockey/nhl/scoreboard", "${base}hockey/nhl/scoreboard?dates=20261222"), plain)
        val grouped = EspnFeed.urls(HomeFeedConfig.League("ncaam", "NCAAM", "basketball/mens-college-basketball", listOf("50")), now)
        assertEquals(2, grouped.size)
        assertTrue(grouped[1].endsWith("scoreboard?groups=50&dates=20261222"))
    }
}
