package tv.corebuilds.launcher

import android.app.Application
import android.view.KeyEvent
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 0.13.0, from a tester's request: Control Room, Now Line and Hive go on to the rows below them
 * (Down off the bottom of the layout), and Control Room's sources are banner tiles.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RowsBelowTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun tv() = HomeHarness.prepareTv()

    private fun set(layout: HomeLayout, rowsBelow: Boolean = true) =
        LauncherPreferences.saveSettings(app, LauncherPreferences.readSettings(app).copy(homeLayout = layout, rowsBelow = rowsBelow))

    private fun stageOf(activity: LauncherActivity) =
        HomeHarness.descendants(activity.window.decorView).filterIsInstance<HomeStage>().single()

    private fun inStage(stage: HomeStage, v: View?) = generateSequence(v) { it.parent as? View }.any { it === stage }

    /** Down until focus leaves the layout, at most [max] presses. */
    private fun downOut(activity: LauncherActivity, stage: HomeStage, max: Int = 6) {
        repeat(max) {
            if (!inStage(stage, HomeHarness.focused(activity))) return
            HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
        }
    }

    private fun launch(layout: HomeLayout, rowsBelow: Boolean = true, body: (LauncherActivity, HomeStage) -> Unit) {
        set(layout, rowsBelow)
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity, expectCards = false)
                HomeHarness.settle()
                val stage = stageOf(activity)
                assertTrue("focus starts on the layout", inStage(stage, HomeHarness.focused(activity)))
                body(activity, stage)
            }
        }
    }

    @Test
    fun rowsBelowIsOffUntilChosenAndKept() {
        assertFalse(HomeSettings().rowsBelow)
        LauncherPreferences.saveSettings(app, LauncherPreferences.readSettings(app).copy(rowsBelow = true))
        assertTrue(LauncherPreferences.readSettings(app).rowsBelow)
    }

    /** Down in a layout dropped out into the rows of the Rows layout. */
    @Test
    fun everyLayoutStopsAtItsBottomByDefault() {
        for (layout in HomeLayout.entries - HomeLayout.ROWS) launch(layout, HomeSettings().rowsBelow) { activity, stage ->
            repeat(8) {
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
                assertTrue("$layout: Down stays on the layout", inStage(stage, HomeHarness.focused(activity)))
            }
            HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_RIGHT)
            assertTrue("$layout: the remote still moves", inStage(stage, HomeHarness.focused(activity)))
            assertEquals("$layout", View.VISIBLE, stage.visibility)
            assertEquals("$layout: the rows stay away", View.GONE, activity.shelves.visibility)
        }
    }

    @Test
    fun controlRoomGoesDownToTheRowsAndBack() = launch(HomeLayout.CONTROL_ROOM) { activity, stage ->
        val tile = HomeHarness.focused(activity)
        HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
        val card = HomeHarness.focused(activity)
        assertTrue("Down off the bus lands on a row card, not ${HomeHarness.name(card)}", card is FocusCard && !inStage(stage, card))
        assertEquals("the layout is out of the way", View.INVISIBLE, stage.visibility)
        HomeHarness.render(activity, "rows-below-control-room")
        // The info area shows the focused card, as on Rows, and is on the screen.
        val info = HomeHarness.descendants(activity.window.decorView).filterIsInstance<android.widget.TextView>()
            .filter { it.isShown && it.text.isNotBlank() && it !is FocusCard && generateSequence(it as View) { v -> v.parent as? View }.none { v -> v is FocusCard || v === stage } }
            .filter { t -> generateSequence(t as View) { it.parent as? View }.all { it.translationY == 0f } }
        assertTrue("the info area names the focused app", info.any { it.text.contains((card as AppCard).app.label, ignoreCase = true) })
        // Favourites and inputs are the layout's own sources: no rows of them below it.
        assertTrue(HomeHarness.appCards(activity, RowKind.FAVOURITES).isEmpty())
        HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_UP)
        assertSame("Up off the first row returns to the tile it left", tile, HomeHarness.focused(activity))
        assertEquals(View.VISIBLE, stage.visibility)
        assertEquals(0f, stage.translationY)
    }

    /**
     * A tester's report: a row moved down the screen went back to its old place as soon as it was
     * reached, as Home scrolled its space away. With enough space each Down shows one row, at the bottom.
     */
    @Test
    fun rowsMovedDownStayDownOneAtATime() {
        val mine = listOf("One" to "org.example.atlas", "Two" to "org.example.beacon", "Three" to "org.example.cinder").map { (name, pkg) ->
            MyRows.create(app, name)!!.also { MyRows.save(app, it.copy(apps = listOf(pkg))) }.kind
        }
        fun tops(gap: Int): List<Int> {
            LauncherPreferences.saveSettings(app, LauncherPreferences.readSettings(app).copy(showAllApps = false, showRecents = false,
                showChannels = false, showContinue = false, showWidgets = false, rowOrder = mine, rowGaps = mine.associateWith { gap }))
            val seen = ArrayList<Int>()
            launch(HomeLayout.CONTROL_ROOM) { activity, stage ->
                downOut(activity, stage)
                mine.forEachIndexed { i, kind ->
                    if (i > 0) HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
                    HomeHarness.settle()
                    val card = HomeHarness.focused(activity)!!
                    assertSame("Down goes to row $i", HomeHarness.appCards(activity, kind).first(), card)
                    val window = IntArray(2).also { activity.shelves.getLocationInWindow(it) }[1].let { it until it + activity.shelves.height }
                    fun top(v: View) = IntArray(2).also { v.getLocationInWindow(it) }[1]
                    seen += top(card)
                    if (gap > 0) {
                        assertTrue("row $i is whole on the screen", top(card) >= window.first && top(card) + card.height <= window.last + 1)
                        for (other in mine - kind) HomeHarness.appCards(activity, other).first().let {
                            assertTrue("only row $i shows, not $other", top(it) + it.height <= window.first || top(it) > window.last)
                        }
                    }
                }
            }
            return seen
        }
        val usual = tops(0)
        val moved = tops(320)
        assertTrue("lower than usual: $moved, not $usual", moved.zip(usual).all { (m, u) -> m > u + 40 })
        assertEquals("every row in the same place: $moved", 1, moved.distinct().size)
    }

    @Test
    fun downLandsOnTheCardUnderTheTile() = launch(HomeLayout.CONTROL_ROOM) { activity, stage ->
        HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_RIGHT)
        HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_RIGHT)
        val tile = HomeHarness.focused(activity)!!
        val tileX = IntArray(2).also { tile.getLocationInWindow(it) }[0] + tile.width / 2
        HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
        val card = HomeHarness.focused(activity)!!
        val row = HomeHarness.cards(activity).filter { it.parent === card.parent }
        fun cx(v: View) = IntArray(2).also { v.getLocationInWindow(it) }[0] + v.width / 2
        assertTrue("the rows have their places", row.map { cx(it) }.distinct().size == row.size)
        assertSame("Down from the third tile lands on the card under it", row.minByOrNull { kotlin.math.abs(cx(it) - tileX) }, card)
        assertFalse(card === row.first())
    }

    @Test
    fun backFromTheRowsReturnsToTheLayout() = launch(HomeLayout.CONTROL_ROOM) { activity, stage ->
        HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_RIGHT)
        HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
        HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
        assertFalse(inStage(stage, HomeHarness.focused(activity)))
        HomeHarness.press(activity, KeyEvent.KEYCODE_BACK)
        assertSame("Back goes to the layout's first source", stage.entry(), HomeHarness.focused(activity))
    }

    /** Focus moving as Customise closed cut the headline's growth short, and it stayed preview-small. */
    @Test
    fun theHeadlineIsFullSizeWhenFocusMovesAsCustomiseCloses() = launch(HomeLayout.CONTROL_ROOM) { activity, stage ->
        downOut(activity, stage)
        HomeHarness.settle()
        activity.infoBox.scaleX = 0.55f
        activity.infoBox.scaleY = 0.55f
        HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_RIGHT)
        HomeHarness.settle()
        assertEquals(1f, activity.infoBox.scaleX, 0.001f)
        assertEquals(1f, activity.infoBox.scaleY, 0.001f)
    }

    /** A channel row's cards change while it is in use (a programme moves on): focus had fallen to the top bar. */
    @Test
    fun focusStaysOnItsCardWhenTheRowsBelowAreRebuilt() = launch(HomeLayout.CONTROL_ROOM) { activity, stage ->
        fun row(progress: Long) = listOf(AppChannel(-7L, "com.example.tv", "News", (1L..3L).map {
            WatchItem(it, "Show $it", null, null, "Channel $it", progress, 100_000, "com.example.tv", null, null)
        }))
        activity.showChannels(row(10_000))
        HomeHarness.settle()
        downOut(activity, stage)
        val second = HomeHarness.cards(activity).filterIsInstance<WatchCard>().first { it.item.id == 2L }
        second.requestFocus()
        HomeHarness.settle()
        activity.showChannels(row(20_000))
        HomeHarness.settle()
        val now = HomeHarness.focused(activity)
        assertTrue("focus is on ${HomeHarness.name(now)}", now is WatchCard && now !== second && now.item.id == 2L)
    }

    private fun tiles(stage: HomeStage) = HomeHarness.descendants(stage).filterIsInstance<SourceTile>().toList()

    private fun resize(activity: LauncherActivity, change: (HomeSettings) -> HomeSettings) {
        val before = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SourceTile>().first()
        activity.updateSettings(change = change)
        // The apps are read again off the main thread; the layout is rebuilt when they are back.
        val until = System.currentTimeMillis() + 10_000
        while (before.isAttachedToWindow && System.currentTimeMillis() < until) { HomeHarness.settle(); Thread.sleep(20) }
        // A scan already running when the size changed lands first, and the one with the new size after it.
        HomeHarness.waitForApps(activity, expectCards = false)
        HomeHarness.settle()
        assertFalse("the layout was rebuilt", before.isAttachedToWindow)
    }

    /** A tester's report: Card size changed nothing in Control Room. */
    @Test
    fun cardSizeResizesControlRoomsTilesAndTheRowsBelow() = launch(HomeLayout.CONTROL_ROOM) { activity, stage ->
        fun rowCard() = HomeHarness.descendants(activity.shelves).filterIsInstance<AppCard>().first().layoutParams.width
        val standard = tiles(stage).first().width
        val standardRow = rowCard()
        val focused = (HomeHarness.focused(activity) as SourceTile).source.key
        for ((size, scale) in listOf(CardSize.LARGE to 1.3f, CardSize.COMPACT to 0.8f, CardSize.STANDARD to 1f)) {
            resize(activity) { it.copy(cardSize = size) }
            for (t in tiles(stage)) {
                assertEquals("$size", standard * scale, t.width.toFloat(), 2f)
                assertTrue("$size: the bottom of the tile is on screen", IntArray(2).also { t.getLocationInWindow(it) }[1] + t.height <= stage.height)
            }
            assertEquals("focus stays on its tile", focused, (HomeHarness.focused(activity) as? SourceTile)?.source?.key)
            HomeHarness.render(activity, "control-room-${size.name.lowercase()}")
            if (size == CardSize.LARGE) assertTrue("the rows below too", rowCard() > standardRow)
            if (size == CardSize.COMPACT) assertTrue("the rows below too", rowCard() < standardRow)
        }
    }

    @Test
    fun theFavouritesRowsOwnSizeWinsInControlRoom() = launch(HomeLayout.CONTROL_ROOM) { activity, stage ->
        val standard = tiles(stage).first().width
        resize(activity) { it.copy(cardSize = CardSize.COMPACT, style = it.style.withRow(RowKind.FAVOURITES, it.style.row(RowKind.FAVOURITES).copy(size = RowSize.LARGE))) }
        assertEquals(standard * 1.3f, tiles(stage).first().width.toFloat(), 2f)
    }

    @Test
    fun cardSizeResizesNowLinesTiles() = launch(HomeLayout.NOW_LINE) { activity, stage ->
        val (w, h) = tiles(stage).first().let { it.width to it.height }
        resize(activity) { it.copy(cardSize = CardSize.LARGE) }
        assertEquals(w * 1.3f, tiles(stage).first().width.toFloat(), 2f)
        assertEquals(h * 1.3f, tiles(stage).first().height.toFloat(), 2f)
        HomeHarness.render(activity, "now-line-large")
        resize(activity) { it.copy(cardSize = CardSize.COMPACT) }
        assertEquals(w * 0.8f, tiles(stage).first().width.toFloat(), 2f)
        assertEquals("names stay readable", h, tiles(stage).first().height)
    }

    /** Back from a row further down left the logo, clock and buttons hidden: the rows were still scrolled underneath. */
    @Test
    fun theTopBarIsBackAfterBackFromAScrolledRow() = launch(HomeLayout.CONTROL_ROOM) { activity, stage ->
        downOut(activity, stage)
        activity.shelves.scrollTo(0, 400)
        activity.updateChrome()
        HomeHarness.settle()
        assertEquals("hidden while the rows are scrolled", 0f, activity.topBar.alpha, 0.01f)
        HomeHarness.press(activity, KeyEvent.KEYCODE_BACK)
        HomeHarness.settle()
        assertTrue(inStage(stage, HomeHarness.focused(activity)))
        assertEquals(1f, activity.topBar.alpha, 0.01f)
    }

    @Test
    fun withRowsBelowOffDownStaysOnTheLayout() = launch(HomeLayout.CONTROL_ROOM, rowsBelow = false) { activity, stage ->
        val tile = HomeHarness.focused(activity)
        HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
        assertSame(tile, HomeHarness.focused(activity))
        assertEquals(View.VISIBLE, stage.visibility)
    }

    @Test
    fun nowLineGoesDownToTheRows() = launch(HomeLayout.NOW_LINE) { activity, stage ->
        downOut(activity, stage)
        assertTrue(HomeHarness.focused(activity) is FocusCard && !inStage(stage, HomeHarness.focused(activity)))
        HomeHarness.render(activity, "rows-below-now-line")
    }

    @Test
    fun hiveGoesDownToTheRows() = launch(HomeLayout.HIVE) { activity, stage ->
        downOut(activity, stage)
        assertTrue(HomeHarness.focused(activity) is FocusCard && !inStage(stage, HomeHarness.focused(activity)))
    }

    @Test
    fun rowsLayoutKeepsItsFavourites() {
        set(HomeLayout.ROWS)
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                assertTrue(HomeHarness.appCards(activity, RowKind.FAVOURITES).isNotEmpty())
            }
        }
    }

    @Test
    fun controlRoomSourcesAreBannerTiles() = launch(HomeLayout.CONTROL_ROOM) { activity, stage ->
        val tiles = HomeHarness.descendants(stage).filterIsInstance<SourceTile>().toList()
        assertTrue(tiles.isNotEmpty())
        val d = activity.resources.displayMetrics.density
        for (t in tiles) {
            assertEquals(BannerBus.height(t.width, (BannerBus.FRAME_DP * d).toInt(), (BannerBus.LABEL_DP * d).toInt()).toFloat(), t.height.toFloat(), 2f)
            assertTrue("${t.width} px within the banner bounds", t.width >= (BannerBus.MIN_DP * d).toInt() - 1 && t.width <= (BannerBus.MAX_DP * d).toInt() + 1)
        }
        HomeHarness.render(activity, "control-room-banners")
    }

    @Test
    fun bannerTilesAre16by9OverTheirName() {
        // 160 dp at xhdpi (2x): 320 px wide, a 6 px frame, a 52 px name strip.
        assertEquals((320 - 12) * 9 / 16 + 6 + 52, BannerBus.height(320, 6, 52))
        // Few sources take the widest tile; many the narrowest, then the bus scrolls.
        assertEquals(320, TileFit.width(3, 1800, 20, 240, 320))
        assertEquals(240, TileFit.width(20, 1800, 20, 240, 320))
    }

    /** Hive carries the favourites itself: going back to Rows has to bring their row back at once, not at the next change. */
    @Test
    fun rowsBringFavouritesBackAfterALayout() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        LauncherPreferences.saveSettings(app, LauncherPreferences.readSettings(app).copy(homeLayout = HomeLayout.HIVE, showFavourites = true))
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                HomeHarness.settle()
                for (to in listOf(HomeLayout.ROWS, HomeLayout.HIVE, HomeLayout.ROWS)) {
                    activity.updateSettings { it.copy(homeLayout = to) }
                    HomeHarness.waitForApps(activity)
                    HomeHarness.settle()
                    assertEquals("favourites row on $to", to == HomeLayout.ROWS, activity.navRows.any { it.kind == RowKind.FAVOURITES })
                }
            }
        }
    }
}
