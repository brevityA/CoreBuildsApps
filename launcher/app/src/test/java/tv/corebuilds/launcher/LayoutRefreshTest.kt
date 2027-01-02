package tv.corebuilds.launcher

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Control Room, Now Line and Hive as redrawn for 0.15.0. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LayoutRefreshTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val pkg = HomeHarness.ALL_APPS.first().pkg

    @Before fun tv() = HomeHarness.prepareTv()
    @After fun clear() = WatchNext.artCache.evictAll()

    private fun picture(w: Int = 640, h: Int = 360, colour: Int = Color.rgb(200, 30, 90)) =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }

    private fun game(id: Long, title: String, inMin: Int, art: String? = null) = System.currentTimeMillis().let { now ->
        WatchItem(id, title, null, null, null, 0, 0, pkg, art, null, live = inMin <= 0, startMs = now + inMin * 60_000L)
    }

    private fun show(id: Long, title: String, art: String?) = WatchItem(id, title, "1", "6", "The Eye", 23 * 60_000L, 57 * 60_000L, pkg, art, null,
        engagedMs = System.currentTimeMillis() - 50 * 60_000L)

    private fun launch(layout: HomeLayout, games: List<WatchItem>, watched: List<WatchItem> = emptyList(), body: (LauncherActivity, HomeStage) -> Unit) {
        LauncherPreferences.saveSettings(app, LauncherPreferences.readSettings(app).copy(homeLayout = layout))
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity, expectCards = false)
                if (watched.isNotEmpty()) activity.showWatching(watched)
                if (games.isNotEmpty()) activity.showChannels(listOf(AppChannel(1, pkg, "Live", games)))
                HomeHarness.settle()
                body(activity, HomeHarness.descendants(activity.window.decorView).filterIsInstance<HomeStage>().single())
            }
        }
    }

    private fun cards(stage: HomeStage) = HomeHarness.descendants(stage).filterIsInstance<ProgramCard>().filter { it.isShown }.toList()

    /** Pictures fetched after Home was drawn never reached a layout: it was only rebuilt when its shows changed. */
    @Test
    fun aPictureThatArrivesLateIsPutInWithoutARebuild() {
        for (layout in listOf(HomeLayout.CONTROL_ROOM, HomeLayout.NOW_LINE)) launch(layout, listOf(game(1, "Copper Valley v Rivermouth", 60, "test://late"))) { _, stage ->
            val card = cards(stage).single { it.program.title.startsWith("Copper") }
            assertNull(card.program.art)
            val art = picture()
            stage.artArrived("test://other", picture())
            assertNull("$layout: another show's picture is not this one's", card.program.art)
            stage.artArrived("test://late", art)
            assertSame("$layout", art, card.program.art)
            assertTrue("the card was kept", card.isAttachedToWindow)
        }
    }

    /** A request dropped while it waited is made again, and one already in memory goes straight in. */
    @Test
    fun aPictureInMemoryIsPutInAtTheNextTick() = launch(HomeLayout.CONTROL_ROOM, listOf(game(1, "Copper Valley v Rivermouth", 60, "test://dropped"))) { _, stage ->
        val card = cards(stage).single { it.program.title.startsWith("Copper") }
        assertNull(card.program.art)
        val art = picture()
        WatchNext.artCache.put("test://dropped", art)
        stage.askForArt()
        assertSame(art, card.program.art)
    }

    @Test
    fun theWordsArePlain() {
        val now = java.util.Calendar.getInstance().apply { set(2026, 11, 29, 12, 0, 0) }.timeInMillis
        fun p(live: Boolean = false, at: Long = now - 60_000L, progress: Float = -1f, playing: Boolean? = null, item: WatchItem? = show(1, "T", null)) =
            StageProgram("Plex", "T", "S1 E6", live, progress, at, "x", item, playing = playing)
        assertEquals("Live", StageWords.cue(app, p(live = true), now))
        assertTrue(StageWords.cue(app, p(at = now + 3_600_000L), now)!!.startsWith("Starts 1:00"))
        assertEquals("tomorrow keeps its day", "S1 E6", StageWords.cue(app, p(at = now + 86_400_000L), now))
        assertEquals("34 min left", StageWords.cue(app, p(progress = 0.4f), now))
        assertEquals("Plex · S1 E6", StageWords.detail(p(progress = 0.4f), now))
        // Music that is playing is not "live".
        assertEquals("Playing now", StageWords.cue(app, p(playing = true, item = null), now))
        assertEquals("Paused", StageWords.cue(app, p(playing = false, item = null), now))
        assertEquals("Good afternoon", StageWords.greeting(app, now))
        assertEquals("Good evening", StageWords.greeting(app, now + 8 * 3_600_000L))
        assertEquals("Good morning", StageWords.greeting(app, now - 5 * 3_600_000L))
    }

    @Test
    fun aPosterOrATinyPictureIsNotStretchedOverTheMonitor() {
        assertTrue(ProgramMonitor.fills(960, 540, 1090f))
        assertTrue(ProgramMonitor.fills(420, 236, 1090f))
        assertFalse("a tall poster", ProgramMonitor.fills(600, 900, 1090f))
        assertFalse("a thumbnail", ProgramMonitor.fills(160, 90, 1090f))
    }

    @Test
    fun withNothingToWatchThePictureIsWideAndGreets() = launch(HomeLayout.CONTROL_ROOM, emptyList()) { activity, stage ->
        HomeHarness.render(activity, "refresh-empty")
        val monitor = HomeHarness.descendants(stage).filterIsInstance<ProgramMonitor>().single()
        assertTrue(cards(stage).isEmpty())
        assertTrue("${monitor.title}", monitor.title.startsWith("Good "))
        val tiles = HomeHarness.descendants(stage).filterIsInstance<SourceTile>().toList()
        val last = tiles.last()
        val x = IntArray(2).also { last.getLocationInWindow(it) }[0]
        assertTrue("the picture runs the width: ${monitor.width}", monitor.width > stage.width * 0.85f)
        if (tiles.size == 4) assertEquals("four tiles end where the picture does", (monitor.right).toFloat(), (x + last.width).toFloat(), 6f)
    }

    /** Every arrow from every place: focus always stays on something in the layout, or leaves by its top. */
    @Test
    fun noArrowLosesFocus() {
        val games = listOf(game(1, "Harbour City v Northgate", -30), game(2, "Copper Valley v Rivermouth", 75), game(3, "Late Show: The Signal", 150))
        for (layout in listOf(HomeLayout.CONTROL_ROOM, HomeLayout.NOW_LINE, HomeLayout.HIVE)) launch(layout, games, listOf(show(9, "The Long Tide", null))) { _, stage ->
            val places = HomeHarness.descendants(stage).filter { it.isFocusable && it.isShown && it is HomeStage.Keyed }.toList()
            assertTrue("$layout has places to be", places.size >= 5)
            val reached = HashSet<View>()
            for (from in places) for (way in listOf(View.FOCUS_LEFT, View.FOCUS_RIGHT, View.FOCUS_UP, View.FOCUS_DOWN)) {
                assertTrue(from.requestFocus())
                stage.move(from, way)
                val to = stage.findFocus()
                assertTrue("$layout: $way from ${from.contentDescription}", to in places)
                if (to !== from) reached += to!!
            }
            assertEquals("$layout: everything can be reached", places.toSet(), reached)
        }
    }

    /** Longest words and titles, largest tiles: nothing off the screen or over something else. */
    @Test
    fun everyLanguageFits() {
        val long = listOf(game(1, "Internationale Freundschaftsspiele der Damen: Copper Valley gegen Rivermouth", -30, "test://a"),
            game(2, "Copper Valley v Rivermouth Wanderers Under Twenty-Threes", 75), game(3, "Late Show: The Signal", 150))
        WatchNext.artCache.put("test://a", picture())
        for (lang in CoreLanguage.TAGS.map { if (it == "en") "en-rUS" else it }) for (layout in listOf(HomeLayout.CONTROL_ROOM, HomeLayout.NOW_LINE, HomeLayout.HIVE)) {
            RuntimeEnvironment.setQualifiers(HomeHarness.TV.replace("en-rUS", lang))
            LauncherPreferences.saveSettings(app, LauncherPreferences.readSettings(app).copy(cardSize = if (lang == "de") CardSize.LARGE else CardSize.STANDARD))
            launch(layout, long, listOf(show(9, "The Long Tide", null))) { activity, stage ->
                HomeHarness.render(activity, "refresh-$lang-${layout.name.lowercase()}")
                val shown = cards(stage)
                for (c in shown) {
                    val x = IntArray(2).also { c.getLocationInWindow(it) }
                    assertTrue("$lang $layout: ${c.program.title} on screen", x[0] >= 0 && x[0] + c.width <= stage.width && c.height > 0)
                    for (t in HomeHarness.descendants(c).filterIsInstance<TextView>().filter { it.isShown })
                        assertTrue("$lang $layout: \"${t.text}\" at ${t.top}..${t.bottom} of ${c.height}", t.top >= 0 && t.bottom <= c.height)
                }
            }
        }
    }
}
