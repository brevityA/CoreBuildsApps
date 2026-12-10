package tv.corebuilds.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Features041Test {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val apps = listOf(
        SmartSearch.AppEntry("com.netflix", "Netflix"),
        SmartSearch.AppEntry("com.yt", "YouTube"),
        SmartSearch.AppEntry("com.ytm", "YouTube Music"),
        SmartSearch.AppEntry("com.kayo", "Kayo Sports"),
    )
    private val inputs = listOf(SmartSearch.InputEntry("hdmi2", "HDMI 2", "PlayStation 5"))

    @Test
    fun searchScoresExactThenPrefixThenWordThenInitials() {
        assertEquals(90, SmartSearch.score("netflix", "netflix"))
        assertEquals(80, SmartSearch.score("net", "netflix"))
        assertEquals(70, SmartSearch.score("music", "youtube music"))
        assertEquals(60, SmartSearch.score("ks", "kayo sports"))
        assertEquals(50, SmartSearch.score("lix", "netflix"))
        assertEquals(0, SmartSearch.score("zz", "netflix"))
    }

    @Test
    fun searchFindsAppsInputsSettingsAndCorePagesAndAlwaysEndsWithGoogleTv() {
        val yt = SmartSearch.search(context, "you", apps, inputs)
        assertEquals("YouTube", yt.first().title)
        assertEquals(SmartSearch.Kind.WEB, yt.last().kind)

        val ps = SmartSearch.search(context, "playstation", apps, inputs)
        assertEquals(SmartSearch.Target.Input("hdmi2"), ps.first().target)

        val bt = SmartSearch.search(context, "blu", apps, inputs)
        assertTrue(bt.any { it.kind == SmartSearch.Kind.SETTING && it.title == "Bluetooth" })

        val tune = SmartSearch.search(context, "tune", apps, inputs)
        assertEquals(SmartSearch.Target.CorePage(SmartSearch.CorePageId.TUNE), tune.first().target)

        assertTrue(SmartSearch.search(context, "", apps, inputs).isEmpty())
        assertTrue(SmartSearch.search(context, "e", apps, inputs).size <= 12)
    }

    @Test
    fun searchWorksOutSumsAndReadsDownloaderCodes() {
        assertEquals(51.0, SmartSearch.calculate("12*4+3")!!, 0.0)
        assertEquals(20.0, SmartSearch.calculate("(2+3) x 4")!!, 0.0)
        assertEquals(1024.0, SmartSearch.calculate("2^10")!!, 0.0)
        assertNull(SmartSearch.calculate("8497529"))
        assertNull(SmartSearch.calculate("netflix"))
        assertNull(SmartSearch.calculate("2+"))
        assertNull(SmartSearch.calculate("1/0"))

        assertEquals("8497529", SmartSearch.downloaderCode("8497529"))
        assertEquals("8497529", SmartSearch.downloaderCode("dl 8497529"))
        assertNull(SmartSearch.downloaderCode("123"))
        val r = SmartSearch.search(context, "8497529", apps, inputs)
        assertEquals(SmartSearch.Target.Downloader("8497529"), r.first().target)
        assertEquals(SmartSearch.Kind.SUM, SmartSearch.search(context, "6*7", apps, inputs).first().kind)
    }

    @Test
    fun recentSearchesRoundTripStayFiveLongAndDropAppsThatHaveGone() {
        val yt = SmartSearch.search(context, "you", apps, inputs).first()
        val web = SmartSearch.search(context, "storm v broncos", apps, inputs).last()
        val sum = SmartSearch.search(context, "6*7", apps, inputs).first()
        assertEquals(yt.copy(score = 0), SmartSearch.decode(SmartSearch.encode(yt)!!))
        assertEquals(web.copy(score = 0), SmartSearch.decode(SmartSearch.encode(web)!!))
        assertNull(SmartSearch.encode(sum))
        assertNull(SmartSearch.decode("APP\u001FYouTube\u001F\u001Fnope:x"))

        var recent = SmartSearch.remember(emptyList(), yt)
        recent = SmartSearch.remember(recent, web)
        recent = SmartSearch.remember(recent, yt)
        assertEquals(listOf(yt.target, web.target), recent.map { it.target })
        assertEquals(recent, SmartSearch.remember(recent, sum))
        (1..8).forEach { recent = SmartSearch.remember(recent, SmartSearch.Result(SmartSearch.Kind.WEB, "q$it", null, SmartSearch.Target.Web("q$it"), 0)) }
        assertEquals(SmartSearch.RECENT_MAX, recent.size)

        val kept = SmartSearch.stillThere(listOf(yt, web), apps.filter { it.packageName != "com.yt" }, inputs)
        assertEquals(listOf(web), kept)
    }

    @Test
    fun glancePutsLiveFirstAndHoldsItTwiceAsOften() {
        val lines = Glance.lines(Glance.Inputs(live = listOf("Storm v Broncos"), resume = "Family Guy", update = "Core 0.4.2 is ready", weather = "21°C  Clear", nowPlaying = "Song"))
        assertEquals(listOf("LIVE  ·  Storm v Broncos", "Core 0.4.2 is ready", "Continue  ·  Family Guy", "21°C  Clear"), lines)
        val picks = (0 until 5).map { Glance.pick(lines, it) }
        assertEquals(2, picks.count { it!!.startsWith("LIVE") })
        assertEquals(listOf("Song"), Glance.lines(Glance.Inputs(nowPlaying = "Song")))
        assertNull(Glance.pick(emptyList(), 3))
    }

    @Test
    fun aSceneIsSetWhileItsAppIsInFrontAndTheTvPutBackAfter() {
        val tv = mutableMapOf(Scenes.Player.Setting.VOLUME to 40, Scenes.Player.Setting.SLEEP to 240, Scenes.Player.Setting.FRAME_RATE to 1)
        val player = Scenes.Player({ tv[it] }, { s, v -> tv[s] = v })

        player.onFront("com.kayo", Scene(volume = 70, frameRate = 2))
        assertEquals(70, tv[Scenes.Player.Setting.VOLUME])
        assertEquals(2, tv[Scenes.Player.Setting.FRAME_RATE])
        assertEquals(240, tv[Scenes.Player.Setting.SLEEP])

        // Straight to another app with a scene: frame rate goes back, volume changes again.
        player.onFront("com.yt", Scene(volume = 20))
        assertEquals(20, tv[Scenes.Player.Setting.VOLUME])
        assertEquals(1, tv[Scenes.Player.Setting.FRAME_RATE])

        player.onFront("tv.corebuilds.launcher", null)
        assertEquals(40, tv[Scenes.Player.Setting.VOLUME])
        assertEquals(1, tv[Scenes.Player.Setting.FRAME_RATE])
        assertNull(player.playing)
    }

    @Test
    fun stacksShortcutsAndScenesAreKeptPerApp() {
        AppStacks.set(context, "com.kayo", listOf("com.yt", "com.kayo", "com.yt", "com.ytm"))
        assertEquals(listOf("com.yt", "com.ytm"), AppStacks.of(context, "com.kayo"))
        assertEquals(listOf("com.ytm"), AppStacks.toggle(context, "com.kayo", "com.yt"))
        AppStacks.toggle(context, "com.kayo", "com.ytm")
        assertTrue(AppStacks.all(context).isEmpty())

        CardShortcuts.set(context, "com.yt", KeyAction.OpenApp("com.ytm"))
        assertEquals(KeyAction.OpenApp("com.ytm"), CardShortcuts.find(context, "com.yt"))
        CardShortcuts.set(context, "com.yt", null)
        assertNull(CardShortcuts.find(context, "com.yt"))

        Scenes.set(context, "com.kayo", Scene(volume = 150, sleepMinutes = 0))
        assertEquals(Scene(volume = 100, sleepMinutes = 0), Scenes.of(context, "com.kayo"))
        Scenes.set(context, "com.kayo", Scene())
        assertTrue(Scenes.all(context).isEmpty())
    }
}
