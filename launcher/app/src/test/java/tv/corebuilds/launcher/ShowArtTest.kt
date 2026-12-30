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

    /** The widgets the hero stands over stuck out past its edges. They go while it is up, and all come back. */
    @Test
    fun nothingShowsPastTheHerosEdges() {
        showArt(false)
        LauncherPreferences.saveSettings(context, LauncherPreferences.readSettings(context).copy(showWidgets = true, widgets = WidgetKind.DEFAULTS, widgetPlace = WidgetPlace.HUB))
        home { a ->
            fun layer() = (0 until a.widgetLayer.childCount).map(a.widgetLayer::getChildAt)
            assertTrue("widgets are there", layer().filterIsInstance<WidgetCard>().isNotEmpty())
            focusShow(a, "Northern Lines")
            HomeHarness.render(a, "sa-5-widgets")
            val h = hero(a)
            assertEquals(View.VISIBLE, h.visibility)
            val covered = layer().filterIsInstance<WidgetCard>().filter { it.bottom > h.top && it.top < h.bottom && it.right > h.left && it.left < h.right }
            assertTrue("the hero stands over some", covered.isNotEmpty())
            for (v in covered + a.hubBackdrop) assertEquals(0f, v.alpha, 0f)
            HomeHarness.press(a, KeyEvent.KEYCODE_DPAD_DOWN)
            HomeHarness.settle()
            assertFalse(a.window.currentFocus is WatchCard)
            for (v in layer()) assertEquals(1f, v.alpha, 0f)
        }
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

    private val app = "com.example.tv"
    private fun title(id: Long, name: String, art: String, wide: String? = null, tall: String? = null, cover: Boolean = false) =
        WatchItem(id, name, null, null, "2026", 0, 0, app, art, null, cover = cover, scene = true, wide = wide, tall = tall,
            facts = ShowFacts.ofList("2026", listOf("Drama", "Heist"), "7.9", "1h 58min", "Two sisters follow a dry river into the canyon their father mapped, one night ahead of the people who want the map back."))
    private val posters = listOf(title(1, "Dry Canyon", "test://a1", tall = "test://t1"), title(2, "Far Signal", "test://a2", tall = "test://t2"), title(3, "Pinelight", "test://a3", tall = "test://t1"))
    private val covers = listOf(title(11, "Covered", "test://a2", cover = true), title(12, "Covered Too", "test://a2", wide = "test://a1", cover = true))
    private val game = WatchItem(21, "Reds v Blues", null, null, null, 0, 0, app, "test://a2", null)

    private fun rowArt(on: Boolean) {
        showArt(false)
        LauncherPreferences.saveSettings(context, LauncherPreferences.readSettings(context).let { it.copy(showChannels = true, style = it.style.withRow(RowKind.CHANNELS, RowStyle(showArt = on))) })
        WatchNext.artCache.put("test://t1", scene(117, 0xFFC2410C.toInt(), 320, 480))
        WatchNext.artCache.put("test://t2", scene(120, 0xFF7C3AED.toInt(), 320, 480))
    }

    private fun rows(check: (LauncherActivity) -> Unit) = ActivityScenario.launch(LauncherActivity::class.java).use { s ->
        s.onActivity { a ->
            HomeHarness.waitForApps(a)
            a.showChannels(listOf(AppChannel(-7L, app, "Popular films", posters), AppChannel(-8L, app, "Top 25", covers), AppChannel(-9L, app, "Games", listOf(game))))
            HomeHarness.settle()
            check(a)
        }
    }

    private fun card(a: LauncherActivity, name: String): WatchCard {
        val c = HomeHarness.cards(a).filterIsInstance<WatchCard>().first { it.item.title == name }
        c.requestFocus()
        HomeHarness.settle()
        return c
    }

    @Test
    fun appRowsFillTheScreenAndStandPostersTall() {
        rowArt(true)
        rows { a ->
            WatchNext.bigCache.put("test://a2", scene(120, 0xFF7C3AED.toInt(), 1280, 720))
            val c = card(a, "Far Signal")
            HomeHarness.render(a, "sa-5-posters")
            assertSame("the wide picture fills the screen, not the poster", WatchNext.bigCache.get("test://a2"), art(a).showing)
            WatchNext.bigCache.evictAll()
            assertTrue("tall: ${c.width}x${c.height}", c.height > c.width)
            assertEquals("the poster is on the card", "test://t2", c.item.art)
            assertEquals("the wide picture is for the screen", listOf("test://a2", "test://t2"), c.item.screenArt)
            assertEquals(View.VISIBLE, hero(a).visibility)
            assertTrue(words(a).toString(), words(a).any { it.contains("POPULAR FILMS") && it.contains("2 of 3".uppercase()) })
            assertTrue(words(a).toString(), words(a).any { it.startsWith("2026 \u00B7 Drama, Heist") && it.endsWith("\u2605 7.9") })
            assertEquals("the year is said once", 1, words(a).count { "2026" in it })
            val wide = card(a, "Covered")
            assertTrue("covers stay wide", wide.width > wide.height)
            HomeHarness.render(a, "sa-6-cover")
            assertEquals("a cover's own title never stands beside the same title", View.GONE, art(a).visibility)
            assertTrue("nothing to fetch", wide.item.screenArt.isEmpty())
            assertEquals(View.VISIBLE, hero(a).visibility)
            card(a, "Reds v Blues")
            assertEquals("a game keeps the headline", View.GONE, hero(a).visibility)
            assertEquals(View.GONE, art(a).visibility)
            assertEquals(1f, a.widgetLayer.alpha)
        }
    }

    @Test
    fun appRowsStayAsTheyWereWhenOffOrOnLight() {
        rowArt(false)
        rows { a -> val c = card(a, "Far Signal"); assertTrue(c.width > c.height); assertEquals("test://a2", c.item.art); assertEquals(View.GONE, hero(a).visibility); assertNull(c.ringTone) }
        rowArt(true)
        Performance.setMode(context, PerfMode.LIGHT)
        rows { a -> val c = card(a, "Far Signal"); assertTrue(c.width > c.height); assertEquals(View.GONE, hero(a).visibility); assertEquals(View.GONE, art(a).visibility) }
    }

    @Test
    fun rowSettingIsKeptAndOffForAnUpdate() {
        assertFalse(RowStyle.parse("AUTO,true,AUTO,false,0").showArt)
        assertTrue(RowStyle.parse(RowStyle(showArt = true).stored()).showArt)
        val f = ShowFacts.ofList(null, listOf("drama", " "), "11", "118 min", null)!!
        assertEquals(118, f.minutes)
        assertEquals(listOf(TvContract.Programs.Genres.DRAMA), f.genres)
        assertNull("out of ten", f.rating)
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
