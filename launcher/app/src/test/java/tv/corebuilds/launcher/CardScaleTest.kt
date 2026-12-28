package tv.corebuilds.launcher

import android.app.Application
import android.view.KeyEvent
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A card size of your own: sized live on Home with Up and Down, kept by OK, dropped by Back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardScaleTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun tv() = HomeHarness.prepareTv()

    private fun launch(layout: HomeLayout, rowsBelow: Boolean = true, body: (LauncherActivity) -> Unit) {
        LauncherPreferences.saveSettings(app, LauncherPreferences.readSettings(app).copy(homeLayout = layout, rowsBelow = rowsBelow))
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity, expectCards = layout == HomeLayout.ROWS)
                HomeHarness.settle()
                body(activity)
            }
        }
    }

    private fun press(activity: LauncherActivity, key: Int, times: Int = 1) = repeat(times) { HomeHarness.press(activity, key); HomeHarness.settle() }

    private fun width(activity: LauncherActivity, kind: RowKind) = HomeHarness.appCards(activity, kind).first().layoutParams.width

    private fun tiles(activity: LauncherActivity) =
        HomeHarness.descendants(activity.window.decorView).filterIsInstance<SourceTile>().filter { it.isAttachedToWindow }.toList()

    private fun saved() = LauncherPreferences.readSettings(app)

    @Test
    fun upGrowsTheCardsLiveAndOkKeepsIt() = launch(HomeLayout.ROWS) { activity ->
        val before = width(activity, RowKind.ALL_APPS)
        activity.startCardSizing(null)
        press(activity, KeyEvent.KEYCODE_DPAD_UP, 4)
        assertEquals("live", before * 1.2f, width(activity, RowKind.ALL_APPS).toFloat(), 3f)
        assertEquals("not saved until OK", 0, saved().cardScale)
        assertTrue("focus stays on a card", HomeHarness.focused(activity) is FocusCard)
        press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
        HomeHarness.waitForApps(activity)
        assertEquals(120, saved().cardScale)
        assertEquals(before * 1.2f, width(activity, RowKind.ALL_APPS).toFloat(), 3f)
        HomeHarness.render(activity, "card-size-120")
    }

    @Test
    fun backPutsTheOldSizeBack() = launch(HomeLayout.ROWS) { activity ->
        val before = width(activity, RowKind.ALL_APPS)
        activity.startCardSizing(null)
        press(activity, KeyEvent.KEYCODE_DPAD_DOWN, 3)
        assertTrue(width(activity, RowKind.ALL_APPS) < before)
        press(activity, KeyEvent.KEYCODE_BACK)
        assertEquals(before, width(activity, RowKind.ALL_APPS))
        assertEquals(0, saved().cardScale)
        assertEquals(null, activity.previewBase)
    }

    @Test
    fun okWithoutAChangeKeepsThePreset() = launch(HomeLayout.ROWS) { activity ->
        activity.startCardSizing(null)
        press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(0, saved().cardScale)
        assertEquals(CardSize.STANDARD, saved().cardSize)
    }

    @Test
    fun aRowsOwnSizeLeavesTheOthersAlone() = launch(HomeLayout.ROWS) { activity ->
        val fav = width(activity, RowKind.FAVOURITES)
        val all = width(activity, RowKind.ALL_APPS)
        activity.startCardSizing(RowKind.FAVOURITES)
        press(activity, KeyEvent.KEYCODE_DPAD_UP, 6)
        assertEquals(fav * 1.3f, width(activity, RowKind.FAVOURITES).toFloat(), 3f)
        assertEquals(all, width(activity, RowKind.ALL_APPS))
        press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(130, saved().style.row(RowKind.FAVOURITES).scale)
        assertEquals(0, saved().cardScale)
    }

    @Test
    fun theGridNeverRunsPastTheScreen() = launch(HomeLayout.ROWS) { activity ->
        for (scale in CardScale.MIN..CardScale.MAX step CardScale.STEP) {
            activity.show(saved().copy(cardScale = scale))
            HomeHarness.settle()
            val edge = activity.resources.displayMetrics.widthPixels
            for (c in HomeHarness.appCards(activity, RowKind.ALL_APPS)) {
                val x = IntArray(2).also { c.getLocationInWindow(it) }[0]
                assertTrue("$scale%: a card ends at ${x + c.layoutParams.width}", x + c.layoutParams.width <= edge)
            }
        }
    }

    @Test
    fun controlRoomsTilesFollowAndStayOnScreen() = launch(HomeLayout.CONTROL_ROOM) { activity ->
        val before = tiles(activity).first().width
        activity.startCardSizing(null)
        for ((key, scale, shot) in listOf(Triple(KeyEvent.KEYCODE_DPAD_UP, CardScale.MAX, "max"), Triple(KeyEvent.KEYCODE_DPAD_DOWN, CardScale.MIN, "min"))) {
            press(activity, key, 25)
            val t = tiles(activity).first()
            assertEquals(before * scale / 100f, t.width.toFloat(), 3f)
            assertTrue("bottom of the tile on screen", IntArray(2).also { t.getLocationInWindow(it) }[1] + t.height <= activity.resources.displayMetrics.heightPixels)
            val hint = HomeHarness.descendants(activity.window.decorView).filterIsInstance<android.widget.TextView>().first { it.isShown && it.text.contains("$scale%") }
            assertTrue("the hint is clear of the tiles", IntArray(2).also { hint.getLocationInWindow(it) }[1] + hint.height <= IntArray(2).also { t.getLocationInWindow(it) }[1])
            HomeHarness.render(activity, "card-size-control-room-$shot")
        }
        press(activity, KeyEvent.KEYCODE_BACK)
        assertEquals(before, tiles(activity).first().width)
    }

    @Test
    fun nowLinesDockFollowsAndStaysOnScreen() = launch(HomeLayout.NOW_LINE) { activity ->
        val before = tiles(activity).first().width
        activity.startCardSizing(null)
        for ((key, scale, shot) in listOf(Triple(KeyEvent.KEYCODE_DPAD_UP, CardScale.MAX, "max"), Triple(KeyEvent.KEYCODE_DPAD_DOWN, CardScale.MIN, "min"))) {
            press(activity, key, 25)
            val t = tiles(activity).first()
            HomeHarness.render(activity, "card-size-now-line-$shot")
            assertEquals(before * scale / 100f, t.width.toFloat(), 3f)
            assertTrue("bottom of the tile on screen", IntArray(2).also { t.getLocationInWindow(it) }[1] + t.height <= activity.resources.displayMetrics.heightPixels)
            val hint = HomeHarness.descendants(activity.window.decorView).filterIsInstance<android.widget.TextView>().first { it.isShown && it.text.contains("$scale%") }
            assertTrue("the hint is clear of the tiles", IntArray(2).also { hint.getLocationInWindow(it) }[1] + hint.height <= IntArray(2).also { t.getLocationInWindow(it) }[1])
        }
        press(activity, KeyEvent.KEYCODE_BACK)
        assertEquals(before, tiles(activity).first().width)
        assertEquals(0, saved().cardScale)
    }

    @Test
    fun aRowBelowNowLineIsSizedInView() = launch(HomeLayout.NOW_LINE) { activity ->
        val kind = activity.navRows.first { it.kind != RowKind.FAVOURITES && it.kind != RowKind.INPUTS }.kind
        activity.startCardSizing(kind)
        HomeHarness.settle()
        assertTrue(activity.rowsPage)
        press(activity, KeyEvent.KEYCODE_DPAD_UP, 4)
        HomeHarness.render(activity, "card-size-now-line-row")
        press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(120, saved().style.row(kind).scale)
    }

    /** Hive's cells hold the favourites and fill the screen: a size for that row would change nothing there. */
    @Test
    fun hivesFavouritesHaveNothingToSize() = launch(HomeLayout.HIVE) { activity ->
        activity.startCardSizing(RowKind.FAVOURITES)
        HomeHarness.settle()
        press(activity, KeyEvent.KEYCODE_DPAD_UP, 2)
        press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(0, saved().style.row(RowKind.FAVOURITES).scale)
    }

    @Test
    fun aRowThatIsNotOnHomeIsNotSized() {
        LauncherPreferences.saveSettings(app, LauncherPreferences.readSettings(app).copy(showInputs = false))
        launch(HomeLayout.ROWS) { activity ->
            activity.startCardSizing(RowKind.INPUTS)
            press(activity, KeyEvent.KEYCODE_DPAD_UP, 2)
            press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
            assertEquals(0, saved().style.row(RowKind.INPUTS).scale)
        }
    }

    @Test
    fun theRowBeingSizedHasFocusNotTheFirstOne() = launch(HomeLayout.HIVE) { activity ->
        val rows = activity.navRows.filter { it.anchor !== activity.widgetLayer && it.cards.isNotEmpty() }
        assertTrue("needs two rows", rows.size > 1)
        val kind = rows.last().kind
        activity.startCardSizing(kind)
        HomeHarness.settle()
        press(activity, KeyEvent.KEYCODE_DPAD_UP, 2)
        val focused = HomeHarness.focused(activity)
        assertTrue("on ${HomeHarness.name(focused)}", activity.navRows.first { it.kind == kind }.cards.any { it === focused })
    }

    @Test
    fun theCardHeldKeepsTheHighlight() = launch(HomeLayout.ROWS) { activity ->
        val held = activity.navRows.first { it.kind == RowKind.ALL_APPS }.cards.last() as AppCard
        held.requestFocus()
        activity.openPanel { activity.rowStylePage(RowKind.ALL_APPS) }
        HomeHarness.settle()
        activity.startCardSizing(RowKind.ALL_APPS)
        press(activity, KeyEvent.KEYCODE_DPAD_UP, 2)
        val now = HomeHarness.focused(activity) as AppCard
        assertEquals(held.app.packageName, now.app.packageName)
        HomeHarness.render(activity, "card-size-held")
        val top = IntArray(2).also { now.getLocationInWindow(it) }[1]
        assertTrue("on screen, at $top", top >= 0 && top + now.height <= activity.resources.displayMetrics.heightPixels)
    }

    /** A refresh puts rows back as they were built; Home stopped scrolling to them, and focus went off the screen. */
    @Test
    fun homeScrollsToRowsReusedByARefresh() = launch(HomeLayout.ROWS) { activity ->
        val before = activity.navRows.last().cards.last()
        activity.renderShelves()
        HomeHarness.settle()
        val card = activity.navRows.last().cards.last()
        assertTrue("the row was reused, not rebuilt", before === card)
        val screen = activity.resources.displayMetrics.heightPixels
        for (c in listOf(card, activity.navRows.first { it.anchor !== activity.widgetLayer }.cards.first(), card)) {
            c.requestFocus()
            HomeHarness.settle()
            val top = IntArray(2).also { c.getLocationInWindow(it) }[1]
            assertTrue("on screen, at $top", top >= 0 && top + c.height <= screen)
        }
        assertTrue("Home scrolled", activity.shelves.scrollY > 0)
    }

    /** With the rows below switched off nothing sized would show: Core says so instead. */
    @Test
    fun withoutRowsBelowThereIsNothingToSize() {
        LauncherPreferences.saveSettings(app, LauncherPreferences.readSettings(app).copy(rowsBelow = false))
        launch(HomeLayout.HIVE, rowsBelow = false) { activity ->
            activity.startCardSizing(null)
            HomeHarness.settle()
            press(activity, KeyEvent.KEYCODE_DPAD_UP, 2)
            press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
            assertEquals(0, saved().cardScale)
            assertFalse(activity.rowsPage)
        }
    }

    /** Hive sizes its cells itself, so sizing the rows there has to bring the rows up. */
    @Test
    fun inHiveTheRowsComeUpToBeSized() = launch(HomeLayout.HIVE) { activity ->
        activity.startCardSizing(null)
        HomeHarness.settle()
        assertTrue(activity.rowsPage)
        assertEquals(View.VISIBLE, activity.shelves.visibility)
    }

    @Test
    fun theSizeIsStoredSharedAndKeptInRange() {
        val style = StyleSettings().withRow(RowKind.FAVOURITES, RowStyle(scale = 145))
        LauncherPreferences.saveSettings(app, HomeSettings(cardScale = 115, style = style))
        assertEquals(115, saved().cardScale)
        assertEquals(145, saved().style.row(RowKind.FAVOURITES).scale)
        assertTrue(LookShare.isLookKey("card_scale"))
        assertEquals("a row stored before sizes of your own", 0, RowStyle.parse("LARGE,true,AUTO,false").scale)
        assertEquals(CardScale.MAX, RowStyle.parse("AUTO,true,AUTO,false,900").scale)
        assertEquals(0, CardScale.valid(-5))
        assertEquals(CardScale.MIN, CardScale.step(CardScale.MIN, -1))
        assertFalse(SettingsGroup.LOOK.changed(SettingsGroup.LOOK.reset(saved())))
        assertEquals(0, SettingsGroup.LOOK.reset(saved()).cardScale)
    }
}
