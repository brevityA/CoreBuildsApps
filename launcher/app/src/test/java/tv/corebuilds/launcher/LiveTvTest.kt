package tv.corebuilds.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

/** Live TV's engine: Xtream answers, M3U and XMLTV parsing, and the login a pasted link carries. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LiveTvTest {
    private fun bytes(s: String) = ByteArrayInputStream(s.toByteArray())

    @Test
    fun anXtreamM3uLinkBecomesAnXtreamLogin() {
        val l = LiveTv.xtreamFromLink("http://line.example.com:8080/get.php?username=u%40x&password=p%2B1&type=m3u_plus&output=ts")
        assertEquals(LiveTv.XtreamLogin("http://line.example.com:8080", "u@x", "p+1"), l)
        // A provider behind a path keeps it.
        assertEquals("https://example.com/panel", LiveTv.xtreamFromLink("https://example.com/panel/get.php?username=a&password=b")?.server)
        // Any other playlist is not a login.
        assertNull(LiveTv.xtreamFromLink("http://example.com/list.m3u"))
        assertNull(LiveTv.xtreamFromLink("http://example.com/get.php?username=a"))
    }

    @Test
    fun theServerIsMadeIntoABaseLink() {
        assertEquals("http://line.example.com:8080", LiveTv.serverBase(" line.example.com:8080/ "))
        assertEquals("https://x.example", LiveTv.serverBase("https://x.example/player_api.php?username=a"))
        assertEquals("http://x.example", LiveTv.serverBase("http://x.example/get.php"))
    }

    @Test
    fun xtreamStreamsBecomeChannelsWithLinksAndNumbers() {
        val json = """[
          {"num":1,"name":"Sports One","stream_type":"live","stream_id":101,"stream_icon":"http://logo/1.png","epg_channel_id":"sports1.us","category_id":"7"},
          {"num":"2","name":" News ","stream_type":"live","stream_id":"102","stream_icon":"","epg_channel_id":null,"category_id":7},
          {"num":3,"name":"A movie","stream_type":"movie","stream_id":103,"category_id":"9"},
          {"name":"No number","stream_id":104,"category_id":"8","extra":{"x":[1,2]}}
        ]"""
        val out = ArrayList<LiveTv.Channel>()
        LiveTv.Xtream.readStreams(bytes(json), "http://h:80", "u ser", "p&ss", "ts", out)
        assertEquals(listOf("101", "102", "104"), out.map { it.id })
        assertEquals("http://h:80/live/u+ser/p%26ss/101.ts", out[0].url)
        assertEquals("News", out[1].name)
        assertEquals("7", out[1].categoryId)
        assertEquals("", out[1].epgId)
        assertEquals("sports1.us", out[0].epgId)
        assertEquals(4, out[2].number)
    }

    @Test
    fun xtreamCategoriesAndShortGuidesRead() {
        val cats = ArrayList<LiveTv.Category>()
        LiveTv.Xtream.readCategories(bytes("""[{"category_id":"7","category_name":"USA | Sports","parent_id":0},{"category_id":"","category_name":"x"}]"""), cats)
        assertEquals(listOf(LiveTv.Category("7", "USA | Sports")), cats)

        val title = android.util.Base64.encodeToString("NCAA Basketball: Duke at UNC".toByteArray(), android.util.Base64.NO_WRAP)
        val desc = android.util.Base64.encodeToString("Live from Chapel Hill.".toByteArray(), android.util.Base64.NO_WRAP)
        val epg = """{"epg_listings":[
          {"id":"1","title":"$title","description":"$desc","start":"2026-12-15 19:00:00","end":"2026-12-15 21:00:00","start_timestamp":"1765825200","stop_timestamp":"1765832400"},
          {"id":"2","title":"","start_timestamp":"1765832400","stop_timestamp":"1765836000"}
        ]}"""
        val list = ArrayList<LiveTv.Programme>()
        LiveTv.Xtream.readShortEpg(bytes(epg), list)
        assertEquals(1, list.size)
        assertEquals("NCAA Basketball: Duke at UNC", list[0].title)
        assertEquals("Live from Chapel Hill.", list[0].desc)
        assertEquals(1765825200_000L, list[0].start)
    }

    @Test
    fun m3uKeepsLogosGroupsAndSkipsMovies() {
        val m3u = """#EXTM3U url-tvg="http://guide.example/epg.xml.gz"
#EXTINF:-1 tvg-id="espn.us" tvg-logo="http://logo/espn.png" group-title="Sports",ESPN
http://h/live/u/p/1.ts
#EXTINF:-1 group-title="Movies",Some Film
http://h/movie/u/p/9.mkv
#EXTINF:-1 tvg-id="cnn.us" group-title="News",CNN
http://h/live/u/p/2.ts
"""
        val r = LivePlaylist.parse(m3u.reader().buffered())
        assertEquals(listOf("ESPN", "CNN"), r.channels.map { it.name })
        assertEquals("http://logo/espn.png", r.channels[0].logo)
        assertEquals("", r.channels[1].logo)
        assertEquals("Sports", r.channels[0].group)
        assertEquals(listOf("http://guide.example/epg.xml.gz"), r.guideUrls)
        assertEquals(1, r.vodSkipped)
    }

    @Test
    fun xmltvKeepsOnlyLineupChannelsInTheWindowMatchedByIdOrName() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
<tv>
  <channel id="espn.us"><display-name>ESPN</display-name></channel>
  <channel id="x123"><display-name>CNN</display-name></channel>
  <channel id="other"><display-name>Other</display-name></channel>
  <programme start="20261215190000 +0000" stop="20261215210000 +0000" channel="espn.us"><title lang="en">College Basketball</title><desc>Duke at UNC</desc><category>Sports</category></programme>
  <programme start="20261215210000 +0000" stop="20261215220000 +0000" channel="x123"><title>Evening News</title></programme>
  <programme start="20261215190000 +0000" stop="20261215200000 +0000" channel="other"><title>Not ours</title></programme>
  <programme start="20261201190000 +0000" stop="20261201200000 +0000" channel="espn.us"><title>Too old</title></programme>
</tv>"""
        val wanted = mapOf("espn.us" to listOf("a"), "cnn" to listOf("b"))
        val start = Xmltv.time("20261215000000 +0000")!!
        val out = Xmltv.parse(bytes(xml), wanted, start, start + 24 * 3600_000L)
        assertEquals(setOf("a", "b"), out.keys)
        assertEquals("College Basketball", out["a"]!!.single().title)
        assertEquals("Duke at UNC", out["a"]!!.single().desc)
        assertEquals("Evening News", out["b"]!!.single().title)
    }

    @Test
    fun xmltvTimesHonourTheirOffset() {
        assertEquals(Xmltv.time("20261215190000 +0000")!! - 3600_000L, Xmltv.time("20261215190000 +0100"))
        assertNull(Xmltv.time("2026021"))
    }

    @Test
    fun theCachedLineupReadsBack() {
        val json = """{"at":5,"cats":[["7","Sports"]],"chs":[["101",1,"ESPN","7","","espn.us","http://h/live/u/p/101.ts"]]}"""
        val lu = LiveTv.readLineup(bytes(json))
        assertEquals(5L, lu.fetchedAt)
        assertEquals("ESPN", lu.channel("101")?.name)
        assertEquals(1, lu.count("7"))
        assertEquals(1, lu.count(LiveTv.ALL))
        assertTrue(lu.inCategory("nope").isEmpty())
    }

    @Test
    fun homeCardProgressMovesInTenthsSoHomeIsNotRebuiltEveryReload() {
        val hour = 3600_000L
        assertEquals(0L, LiveTv.progressTenths(5 * 60_000L, hour))
        assertEquals(LiveTv.progressTenths(7 * 60_000L, hour), LiveTv.progressTenths(11 * 60_000L, hour))
        assertEquals(hour / 2, LiveTv.progressTenths(31 * 60_000L, hour))
        assertEquals(hour, LiveTv.progressTenths(2 * hour, hour))
        assertEquals(0L, LiveTv.progressTenths(-5, hour))
        assertEquals(0L, LiveTv.progressTenths(10, 0))
    }

    @Test
    fun aGuideAboutToRunOutIsReadAgain() {
        val now = 1_000_000_000L
        assertTrue(LiveTv.guideRunsOut(now - 1, now))
        assertTrue(LiveTv.guideRunsOut(now + 30 * 60_000L, now))
        assertFalse(LiveTv.guideRunsOut(now + 3 * 60 * 60_000L, now))
        assertFalse(LiveTv.guideRunsOut(null, now))
    }

    @Test
    fun hlsGoesAsTheTypePlayersDeclare() {
        assertEquals("application/vnd.apple.mpegurl", LiveTv.streamType("http://p.example/live/u/p/7.m3u8"))
        assertEquals("application/vnd.apple.mpegurl", LiveTv.streamType("http://p.example/hls/7.M3U8?token=x"))
        assertEquals("video/*", LiveTv.streamType("http://p.example/live/u/p/7.ts"))
        assertEquals("video/*", LiveTv.streamType("http://p.example/play/7"))
    }
}
