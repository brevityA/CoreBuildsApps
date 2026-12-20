package tv.corebuilds.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The launcher keeps its own copies of Core Line's readers (the repo keeps one Gradle root
 * per app): LivePlaylist from PlaylistParser, Xmltv.time from XmltvTime, Scores.parse from
 * the page's ESPN reader. These read the fixtures Core Line's tests read, so a change to
 * either copy that the other lacks fails here or there instead of drifting quietly.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SharedFixturesTest {
    private fun fixture(name: String) = File("../../ticker/tests/fixtures/$name")

    @Test
    fun readsThePlaylistParityFixtureLikeCoreLine() {
        // Read the way Live TV reads a download, so line splitting is under test too.
        val got = LivePlaylist.reader(fixture("playlist-parity.m3u").inputStream()).use { LivePlaylist.parse(it) }
        val want = JSONObject(fixture("playlist-parity.expected.json").readText())
        val chans = want.getJSONArray("channels")
        assertEquals(chans.length(), got.channels.size)
        for (i in 0 until chans.length()) {
            val w = chans.getJSONObject(i)
            val g = got.channels[i]
            assertEquals("name[$i]", w.getString("name"), g.name)
            assertEquals("url[$i]", w.getString("url"), g.url)
            assertEquals("group[$i]", w.getString("group"), g.group)
            assertEquals("tvgId[$i]", w.getString("tvgId"), g.tvgId)
            assertEquals("tvgName[$i]", w.getString("tvgName"), g.tvgName)
        }
        val urls = want.getJSONArray("guideUrls")
        assertEquals((0 until urls.length()).map { urls.getString(it) }, got.guideUrls)
    }

    @Test
    fun readsTheSharedXmltvTimesLikeCoreLine() {
        val cases = JSONObject(fixture("xmltv-times.json").readText()).getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONArray(i)
            val want = if (c.isNull(1)) null else c.getLong(1)
            assertEquals("\"${c.getString(0)}\"", want, Xmltv.time(c.getString(0)))
        }
    }

    @Test
    fun readsTheSharedScoreboardLikeCoreLine() {
        val got = fixture("espn-scoreboard.json").inputStream().use { Scores.parse(it, "NHL") }
        val want = JSONObject(fixture("espn-scoreboard.expected.json").readText()).getJSONArray("games")
        assertEquals(want.length(), got.size)
        for (i in 0 until want.length()) {
            val w = want.getJSONObject(i)
            val g = got[i]
            assertEquals("id[$i]", "NHL/" + w.getString("id"), g.id)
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
        }
    }
}
