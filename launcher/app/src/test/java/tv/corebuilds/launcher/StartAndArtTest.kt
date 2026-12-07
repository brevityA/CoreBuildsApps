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
}
