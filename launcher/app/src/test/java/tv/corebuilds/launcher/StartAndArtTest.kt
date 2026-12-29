package tv.corebuilds.launcher

import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StartAndArtTest {
    @Test
    fun continueWatchingAsksImageHostsForTheirLargerCopy() {
        assertEquals("https://image.tmdb.org/t/p/w1280/abc.jpg", WatchNext.sharper("https://image.tmdb.org/t/p/w300/abc.jpg"))
        assertNull(WatchNext.sharper("https://image.tmdb.org/t/p/w1280/abc.jpg"))
        assertNull(WatchNext.sharper("https://image.tmdb.org/t/p/original/abc.jpg"))
        assertEquals("https://images.metahub.space/background/big/tt0111161/img",
            WatchNext.sharper("https://images.metahub.space/background/medium/tt0111161/img"))
        assertEquals("https://i.ytimg.com/vi/xyz/maxresdefault.jpg", WatchNext.sharper("https://i.ytimg.com/vi/xyz/hqdefault.jpg"))
        assertNull(WatchNext.sharper("https://cdn.example.com/poster/w300/abc.jpg"))
    }

    private fun entry(title: String, app: String, at: Long, started: Boolean) =
        WatchNext.Entry(at, WatchItem(at, title, null, null, null, if (started) 1000 else 0, 0, app, null, null), started)

    @Test
    fun oneAppsWatchlistCannotFillContinueWatching() {
        val strmr = (1..12).map { entry("Strmr $it", "com.strmr.ps", 1000L + it, started = false) }
        val others = listOf(entry("Focker In-Law", "app.wuplay.androidtv", 500, true), entry("Wife Swap UK", "com.tubitv", 400, true))
        val shown = WatchNext.pick(strmr + others, limit = 6, perApp = 4)
        // Started shows first, then at most four from one app.
        assertEquals(listOf("Focker In-Law", "Wife Swap UK", "Strmr 12", "Strmr 11", "Strmr 10", "Strmr 9"), shown.map { it.title })
        // With nothing else to show, one app may fill the row.
        assertEquals(6, WatchNext.pick(strmr, limit = 6, perApp = 4).size)
    }

    @Test
    fun theHomeCacheKeepsEachCardsArtKeySoAColdStartReusesTheArt() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val art = CardArt(null, null, Color.DKGRAY, null, ArtSource.APP)
        val cached = LaunchableApp("com.example.tv", "com.example.tv.Main", "Example", true, 7L, art, artCacheKey = "com.example.tv/Main:7")
        HomeCache.save(app, listOf(cached))
        val read = HomeCache.load(app)
        assertEquals("com.example.tv/Main:7", read.single().artCacheKey)
        LauncherAppCatalog.seed(listOf(cached))
        assertSame(art, LauncherAppCatalog.seeded("com.example.tv/Main:7"))
    }

    @Test
    fun picturesFromTheHomeCacheAreOrdinaryOnesUntilTheyAreMoved() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        fun picture(c: Int) = android.graphics.Bitmap.createBitmap(32, 18, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(c) }
        val saved = (1..5).map { LaunchableApp("com.example.a$it", "Main", "App $it", true, 1L,
            CardArt(picture(Color.RED), null, Color.RED, picture(Color.BLUE), ArtSource.APP), artCacheKey = "a$it:1") }
        HomeCache.save(app, saved)
        val read = HomeCache.load(app)
        assertEquals(saved.map { it.renderKey }, read.map { it.renderKey })
        for (a in read) {
            assertEquals(android.graphics.Bitmap.Config.ARGB_8888, a.art.banner!!.config)
            assertEquals(false, a.art.settled)
            a.art.toGpu()
            assertEquals(true, a.art.settled)
            assertEquals(Color.RED, GpuBitmaps.readable(a.art.banner!!).getPixel(4, 4))
        }
    }

    @Test
    fun whatIsKnownOfAPictureGoesWithIt() {
        val from = android.graphics.Bitmap.createBitmap(20, 20, android.graphics.Bitmap.Config.ARGB_8888).apply { setPixel(5, 5, Color.WHITE) }
        val to = from.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        val known = ArtBounds.of(from)
        ArtBounds.carry(from, to)
        assertSame(known, ArtBounds.of(to))
    }

    @Test
    fun artWithNoPictureHasNothingToMove() = assertEquals(true, CardArt(null, null, Color.DKGRAY, null, ArtSource.APP).settled)
}
