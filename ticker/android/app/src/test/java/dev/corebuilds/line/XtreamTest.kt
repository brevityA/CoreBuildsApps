package dev.corebuilds.line

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.nio.file.Files

class XtreamTest {
    @Test
    fun readsTheLoginOutOfAGetPhpLink() {
        val l = Xtream.detect("http://tv.example:8080/get.php?username=bob&password=s3cret&type=m3u_plus&output=ts")!!
        assertEquals("http://tv.example:8080/", l.base)
        assertEquals("bob", l.user)
        assertEquals("s3cret", l.pass)
        assertEquals("ts", l.ext)
        assertEquals("http://tv.example:8080/player_api.php?username=bob&password=s3cret&action=get_live_streams", l.streamsUrl())
        assertEquals("http://tv.example:8080/player_api.php?username=bob&password=s3cret&action=get_live_categories", l.categoriesUrl())
        assertEquals("http://tv.example:8080/xmltv.php?username=bob&password=s3cret", l.guideUrl())
        assertEquals("http://tv.example:8080/live/bob/s3cret/42.ts", l.streamUrl("42"))
    }

    @Test
    fun keepsAPathPrefixHlsOutputAndEncodedCharacters() {
        val l = Xtream.detect("https://h.example/iptv/GET.PHP?type=m3u_plus&password=p%40ss%2Fw&username=a+b&output=hls")!!
        assertEquals("https://h.example/iptv/", l.base)
        assertEquals("m3u8", l.ext)
        // The API call keeps the query exactly as typed; the stream path is re-encoded per segment.
        assertEquals("https://h.example/iptv/player_api.php?username=a+b&password=p%40ss%2Fw&action=get_live_streams", l.streamsUrl())
        assertEquals("https://h.example/iptv/live/a%20b/p%40ss%2Fw/7.m3u8", l.streamUrl("7"))
    }

    @Test
    fun anythingElseIsNotALogin() {
        assertNull(Xtream.detect("http://h.example/playlist.m3u"))
        assertNull(Xtream.detect("http://h.example/get.php?username=bob"))
        assertNull(Xtream.detect("http://h.example/get.php?username=&password=x"))
        assertNull(Xtream.detect("http://h.example/notget.php?username=a&password=b"))
        assertNull(Xtream.detect("ftp://h.example/get.php?username=a&password=b"))
        assertNull(Xtream.detect("http://h.example/get.php?username=%zz&password=b"))
    }

    @Test
    fun readsLiveStreamsAndSkipsEverythingElse() {
        val json = """
            [
              {"num":1,"name":"ESPN  HD","stream_type":"live","stream_id":101,"stream_icon":"http://x/i.png",
               "epg_channel_id":"espn.us","category_id":"5","category_ids":[5,6],"tv_archive":0,"direct_source":""},
              {"num":2,"name":"Radio","stream_type":"radio_streams","stream_id":102,"category_id":"5"},
              {"num":3,"name":"Bad id","stream_type":"live","stream_id":"../x","category_id":"5"},
              {"num":4,"name":"Fox \"Sports\" é","stream_type":"live","stream_id":"103","epg_channel_id":null,
               "category_id":6,"extra":{"nested":[1,{"a":"]"}]}},
              7,
              {"num":5,"name":"TSN","stream_id":104,"category_id":"6"}
            ]
        """.trimIndent()
        val got = Xtream.readStreams(StringReader(json), max = 10)
        assertEquals(listOf("101", "103", "104"), got.map { it.id })
        assertEquals("ESPN  HD", got[0].name)
        assertEquals("espn.us", got[0].epgId)
        assertEquals("Fox \"Sports\" é", got[1].name)
        assertEquals("", got[1].epgId)
        assertEquals("6", got[1].categoryId)
        assertEquals(2, Xtream.readStreams(StringReader(json), max = 2).size)
    }

    @Test
    fun aRefusedLoginIsAnObjectAndReadsAsNothing() {
        assertTrue(Xtream.readStreams(StringReader("""{"user_info":{"auth":0}}"""), 10).isEmpty())
        assertTrue(Xtream.readCategories(StringReader("""{"user_info":{"auth":0}}""")).isEmpty())
        assertTrue(Xtream.readStreams(StringReader("[]"), 10).isEmpty())
    }

    @Test(expected = IOException::class)
    fun aCutOffAnswerIsAnError() {
        Xtream.readStreams(StringReader("""[{"name":"A","stream_id":1},{"name":"B"""), 10)
    }

    @Test
    fun aLongStringIsCut() {
        val long = "x".repeat(10_000)
        val got = Xtream.readStreams(StringReader("""[{"name":"$long","stream_id":1}]"""), 10)
        assertEquals(512, got[0].name.length)
    }

    /* ---- Through the importer -------------------------------------------- */

    private val login = "http://tv.example/get.php?username=bob&password=pw&type=m3u_plus&output=ts"
    private val categories = """[{"category_id":"9","category_name":"News"},{"category_id":"5","category_name":"  Sports "}]"""
    private val streams = """[
        {"name":"ESPN","stream_type":"live","stream_id":1,"category_id":"5","epg_channel_id":"espn.us"},
        {"name":"CNN","stream_type":"live","stream_id":2,"category_id":"9","epg_channel_id":"cnn.us"},
        {"name":"  ","stream_type":"live","stream_id":3,"category_id":"0"}
    ]"""

    private fun body(s: String): InputStream = ByteArrayInputStream(s.toByteArray())

    @Test
    fun aLoginImportsLiveChannelsWithoutTheFullPlaylist() {
        val dir = Files.createTempDirectory("xt").toFile()
        val asked = mutableListOf<String>()
        val importer = Importer(dir, { url, _, _ ->
            asked += url
            when {
                "get_live_categories" in url -> body(categories)
                "get_live_streams" in url -> body(streams)
                else -> error("the full M3U was downloaded")
            }
        })
        assertEquals(3, importer.importPlaylist(login))
        assertTrue(asked.none { "get.php" in it })
        val json = JSONObject(importer.playlistFile.readText())
        val ch = json.getJSONArray("channels")
        // Provider category order: News before Sports, unknown last.
        assertEquals("CNN", ch.getJSONObject(0).getString("name"))
        assertEquals("News", ch.getJSONObject(0).getString("group"))
        assertEquals("Sports", ch.getJSONObject(1).getString("group"))
        assertEquals("http://tv.example/live/bob/pw/1.ts", ch.getJSONObject(1).getString("url"))
        assertEquals("espn.us", ch.getJSONObject(1).getString("tvgId"))
        assertEquals("Channel 3", ch.getJSONObject(2).getString("name"))
        assertEquals("http://tv.example/xmltv.php?username=bob&password=pw", json.getJSONArray("guideUrls").getString(0))
        assertEquals(0, json.getInt("vodSkipped"))
    }

    @Test
    fun noApiFallsBackToTheM3u() {
        val dir = Files.createTempDirectory("xt").toFile()
        val importer = Importer(dir, { url, _, _ ->
            when {
                "player_api" in url -> throw Importer.ImportError("Nothing at that link (HTTP 404).")
                else -> body("#EXTM3U\n#EXTINF:-1 group-title=\"Sports\",ESPN\nhttp://tv.example/live/bob/pw/1.ts\n")
            }
        })
        assertEquals(1, importer.importPlaylist(login))
    }

    @Test
    fun aRefusedLoginAndAnEmptyLiveListFallBackToo() {
        for (answer in listOf("""{"user_info":{"auth":0}}""", "[]")) {
            val dir = Files.createTempDirectory("xt").toFile()
            var m3u = false
            val importer = Importer(dir, { url, _, _ ->
                when {
                    "get_live_categories" in url -> body(categories)
                    "get_live_streams" in url -> body(answer)
                    else -> { m3u = true; body("#EXTM3U\nhttp://tv.example/live/bob/pw/1.ts\n") }
                }
            })
            assertEquals(1, importer.importPlaylist(login))
            assertTrue(answer, m3u)
        }
    }

    @Test
    fun theStatusCountsBytes() {
        val dir = Files.createTempDirectory("xt").toFile()
        val importer = Importer(dir, { url, _, _ ->
            if ("get_live_categories" in url) body(categories) else body(streams)
        })
        importer.importPlaylist(login)
        val bytes = JSONObject(importer.status()).getLong("bytes")
        assertEquals((categories.length + streams.length).toLong(), bytes)
    }
}
