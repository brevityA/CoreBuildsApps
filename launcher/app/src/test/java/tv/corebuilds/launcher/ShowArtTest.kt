package tv.corebuilds.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.tv.TvContract
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Show art: the focused show's picture over the whole screen, with invented shows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShowArtTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Before
    fun tv() = HomeHarness.prepareTv()

    @After
    fun auto() = Performance.startOver(context)

    /** A scene: the picture named by SHOW_ART_DIR when there is one (to look at the render), else a drawn one. */
    private fun scene(n: Int, top: Int, w: Int = 960, h: Int = 540): Bitmap {
        System.getenv("SHOW_ART_DIR")?.let { d -> BitmapFactory.decodeFile("$d/$n.jpg")?.let { return Bitmap.createScaledBitmap(it, w, h, true) } }
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), top, 0xFFFFFFFF.toInt(), Shader.TileMode.CLAMP) })
        return b
    }

    private val full = WatchItem(1, "Northern Lines", "2", "3", "Signal", 41 * 60_000L, 48 * 60_000L, null, "test://a1", null,
        facts = ShowFacts("2025", listOf(TvContract.Programs.Genres.DRAMA), "\u2605 4.2", "A radio operator on a frozen fjord picks up a distress call sent forty years ago, and the voice on it knows her name."))
    private val bare = WatchItem(2, "Glass Harbour", "1", "6", "The Eye", 14 * 60_000L, 45 * 60_000L, null, "test://a2", null)
    private val tall = WatchItem(3, "Ember Coast", null, null, null, 60 * 60_000L, 112 * 60_000L, null, "test://a3", null)
    private val blank = WatchItem(4, "Hollow Sea", null, null, null, 0, 0, null, null, null)

    private fun showArt(on: Boolean) {
        LauncherPreferences.saveSettings(context, LauncherPreferences.readSettings(context).let { it.copy(style = it.style.copy(watch = it.style.watch.copy(showArt = on))) })
        WatchNext.artCache.put("test://a1", scene(117, 0xFF15803D.toInt()))
        WatchNext.artCache.put("test://a2", scene(120, 0xFF7C3AED.toInt()))
        WatchNext.artCache.put("test://a3", scene(121, 0xFFC2410C.toInt(), 360, 540))
    }

    private fun home(check: (LauncherActivity) -> Unit) = ActivityScenario.launch(LauncherActivity::class.java).use { s ->
        s.onActivity { a ->
            HomeHarness.waitForApps(a)
            a.showWatching(listOf(full, bare, tall, blank))
            HomeHarness.settle()
            check(a)
        }
    }

    private fun art(a: LauncherActivity) = HomeHarness.descendants(a.window.decorView).filterIsInstance<ShowArtView>().single()
    private fun hero(a: LauncherActivity) = HomeHarness.descendants(a.window.decorView).filterIsInstance<WatchHero>().single()
    private fun backdrop(a: LauncherActivity) = HomeHarness.descendants(a.window.decorView).filterIsInstance<BackdropView>().single()
    private fun words(a: LauncherActivity) = HomeHarness.descendants(hero(a)).filterIsInstance<TextView>().filter { it.visibility == View.VISIBLE }.map { it.text.toString() }.toList()

    private fun focusShow(a: LauncherActivity, title: String) {
        for (i in 0..8) {
            val on = a.window.currentFocus as? WatchCard
            if (on?.item?.title == title) return
            HomeHarness.press(a, if (on == null) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_RIGHT)
            HomeHarness.settle()
        }
        throw AssertionError("$title never had focus: ${a.window.currentFocus}")
    }

    @Test
    fun fillsTheScreenThenHandsItBack() {
        showArt(true)
        home { a ->
            focusShow(a, "Northern Lines")
            HomeHarness.render(a, "sa-1-full")
            assertEquals(View.VISIBLE, art(a).visibility)
            assertSame(WatchNext.artCache.get("test://a1"), art(a).showing)
            assertEquals("nothing is drawn under a picture that covers it", View.INVISIBLE, backdrop(a).visibility)
            assertTrue(words(a).toString(), words(a).any { it.startsWith("2025 \u00B7 Drama \u00B7 48 min") } && words(a).any { it.startsWith("A radio operator") })
            focusShow(a, "Glass Harbour")
            HomeHarness.render(a, "sa-2-few")
            assertSame(WatchNext.artCache.get("test://a2"), art(a).showing)
            assertEquals("no story, no gap: ${words(a)}", 3, words(a).size)
            focusShow(a, "Ember Coast")
            HomeHarness.render(a, "sa-3-tall")
            focusShow(a, "Hollow Sea")
            HomeHarness.render(a, "sa-4-none")
            assertEquals("the last show's picture never stands under this one's name", View.GONE, art(a).visibility)
            assertEquals(View.VISIBLE, backdrop(a).visibility)
            focusShow(a, "Hollow Sea")
            HomeHarness.press(a, KeyEvent.KEYCODE_DPAD_LEFT)
            HomeHarness.settle()
            assertEquals(View.VISIBLE, art(a).visibility)
            HomeHarness.press(a, KeyEvent.KEYCODE_DPAD_DOWN)
            HomeHarness.settle()
            assertFalse(a.window.currentFocus is WatchCard)
            assertEquals(View.GONE, art(a).visibility)
            assertEquals(View.VISIBLE, backdrop(a).visibility)
            assertEquals(1f, a.widgetLayer.alpha)
            assertNull("nothing held once it is gone", art(a).showing)
        }
    }

    @Test
    fun offAndOnLightTheHeroStays() {
        showArt(false)
        home { a -> focusShow(a, "Northern Lines"); assertEquals(View.GONE, art(a).visibility); assertEquals(View.VISIBLE, hero(a).visibility); assertEquals(3, words(a).size) }
        showArt(true)
        Performance.setMode(context, PerfMode.LIGHT)
        home { a -> focusShow(a, "Northern Lines"); assertEquals(View.GONE, art(a).visibility); assertEquals(View.VISIBLE, hero(a).visibility) }
    }

    /** The live preview shrinks Home; the hero coming back as it closed stopped it growing again. */
    @Test
    fun fullSizeAfterCustomiseCloses() {
        for (on in listOf(false, true)) {
            showArt(on)
            home { a ->
                focusShow(a, "Northern Lines")
                a.openPanel { a.rowStylePage(RowKind.CONTINUE) }
                HomeHarness.settle()
                assertTrue("the live preview is on", hero(a).scaleX < 1f)
                assertEquals(View.GONE, art(a).visibility)
                HomeHarness.press(a, KeyEvent.KEYCODE_BACK)
                HomeHarness.settle()
                assertEquals(View.VISIBLE, hero(a).visibility)
                assertEquals("hero, show art $on", 1f, hero(a).scaleX)
                assertEquals("art, show art $on", 1f, art(a).scaleX)
                assertEquals(1f, hero(a).alpha)
            }
        }
    }

    @Test
    fun factsKeepOnlyWhatReadsRight() {
        val stars = TvContract.WatchNextPrograms.REVIEW_RATING_STYLE_STARS
        val percent = TvContract.WatchNextPrograms.REVIEW_RATING_STYLE_PERCENTAGE
        assertEquals("2025", ShowFacts.of("2025-03-01", null, null, null, null)?.year)
        assertNull(ShowFacts.of("soon", "", "0", stars, "  "))
        assertEquals("84%", ShowFacts.of(null, null, "84", percent, null)?.rating)
        assertEquals("\u2605 4.2", ShowFacts.of(null, null, "4.2", stars, null)?.rating)
        assertNull("stars run to five", ShowFacts.of(null, null, "84", stars, null))
        assertNull(ShowFacts.of(null, null, "12,3", TvContract.WatchNextPrograms.REVIEW_RATING_STYLE_THUMBS_UP_DOWN, null))
        assertEquals("One two", ShowFacts.of(null, null, null, null, " One\n two ")?.story)
        val g = TvContract.Programs.Genres.encode(TvContract.Programs.Genres.DRAMA, TvContract.Programs.Genres.COMEDY, TvContract.Programs.Genres.NEWS)
        assertEquals(2, ShowFacts.of(null, g, null, null, null)?.genres?.size)
        assertEquals("", context.factsLine(blank))
        assertEquals("a length alone is left out", "", context.factsLine(tall))
    }

    @Test
    fun colourIsThePicturesOwnHoweverDark() {
        val night = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888)
        Canvas(night).apply { drawColor(0xFF0B0E14.toInt()); drawRect(600f, 100f, 760f, 300f, Paint().apply { color = 0xFFE8641E.toInt() }) }
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(ShowTone.strongest(night)!!, hsv)
        assertTrue("orange, not the night around it: ${hsv[0]}", hsv[0] in 10f..35f)
        assertNull(ShowTone.strongest(Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF808080.toInt()) }))
    }

    @Test
    fun offForAnUpdateAndKeptOnceChosen() {
        assertFalse(WatchInfo.parse("PILL,true,true,true,true,false,SHOW,true,ANY,false").showArt)
        assertTrue(WatchInfo.parse(WatchInfo(showArt = true).stored()).showArt)
    }
}
