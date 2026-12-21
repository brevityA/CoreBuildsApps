package dev.corebuilds.line

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class HomeFeedConfigTest {
    private val names = JSONObject(File("../../tests/fixtures/channel-names.json").readText())
    private val config = HomeFeedConfig.parse(JSONObject().put("v", 1)
        .put("aliases", names.getJSONArray("pairs")).put("tiers", names.getJSONArray("tiers"))
        .put("channels", JSONObject().put("TSN4", "CA| TSN 4 FHD")).toString())!!

    /** tests/fixtures/channel-names.json is the page's normalizeChannel; this copy must answer the same. */
    @Test
    fun namesBroadcastersLikeThePage() {
        val cases = names.getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONArray(i)
            assertEquals("normalize(\"${c.getString(0)}\")", c.getString(1), config.normalize(c.getString(0)))
        }
    }

    @Test
    fun showsTheViewersChannelWhenThePlaylistHasOne() {
        assertEquals("CA| TSN 4 FHD", config.channelFor(listOf("SN", "TSN 4")))
        assertEquals("Sportsnet", config.channelFor(listOf("Sportsnet", "RDS")))
        assertNull(config.channelFor(emptyList()))
    }

    @Test
    fun readsLeaguesAndFavouritesAndDropsWhatItCannotTrust() {
        val c = HomeFeedConfig.parse("""{"v":1,"leagues":[
            {"id":"nhl","label":"NHL","espn":"hockey/nhl","groups":[]},
            {"id":"ncaaf","label":"NCAAF","espn":"football/college-football","groups":["80","81","x"]},
            {"id":"evil","label":"X","espn":"https://evil.example/x"},
            {"id":"nhl","label":"dupe","espn":"hockey/nhl"},
            {"espn":"hockey/nhl"}],
            "favorites":["tor"," mtl ",""],
            "channels":{"ESPN":"http://prov/user/pass/1","TSN4":"TSN 4"},
            "future":"ignored"}""")!!
        assertEquals(listOf("nhl", "ncaaf"), c.leagues.map { it.id })
        assertEquals(listOf("80", "81"), c.leagues[1].groups)
        assertEquals(listOf("TOR", "MTL"), c.favorites)
        assertEquals(mapOf("TSN4" to "TSN 4"), c.channels)
    }

    @Test
    fun refusesWhatIsNotAConfig() {
        assertNull(HomeFeedConfig.parse(null))
        assertNull(HomeFeedConfig.parse(""))
        assertNull(HomeFeedConfig.parse("not json"))
        assertNull(HomeFeedConfig.parse("""{"leagues":[]}"""))
        assertNull(HomeFeedConfig.parse("{\"v\":1,\"x\":\"" + "a".repeat(HomeFeedConfig.MAX_JSON) + "\"}"))
    }

    /** tests/fixtures/home-feed-defaults.json is the page's out-of-the-box leagues; this copy must match it. */
    @Test
    fun theDefaultsAreThePagesOutOfTheBoxLeagues() {
        val want = JSONObject(File("../../tests/fixtures/home-feed-defaults.json").readText())
        val parsed = HomeFeedConfig.parse(JSONObject().put("v", 1).put("leagues", want.getJSONArray("leagues")).toString())!!
        assertEquals(parsed.leagues, HomeFeedConfig.DEFAULT_LEAGUES)
        assertEquals("ESPN 2", HomeFeedConfig.DEFAULT.normalize("espn  2"))
    }
}
