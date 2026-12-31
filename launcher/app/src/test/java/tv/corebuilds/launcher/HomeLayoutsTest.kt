package tv.corebuilds.launcher

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.KeyEvent
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The 0.8.0 Home layouts: who gets which, how the arrows move, and renders of each with invented shows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeLayoutsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun tv() = HomeHarness.prepareTv()

    private fun clearPrefs() = app.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE).edit().clear().commit()

    @Test
    fun aNewInstallStartsOnControlRoom() {
        clearPrefs()
        assertEquals(HomeLayout.CONTROL_ROOM, LauncherPreferences.readSettings(app).homeLayout)
    }

    @Test
    fun anInstallFromBefore080KeepsRows() {
        clearPrefs()
        // What 0.7.0 saved: every setting but the layout.
        app.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE).edit().putString("dim", Dim.MEDIUM.name).putBoolean("show_widgets", true).commit()
        assertEquals(HomeLayout.ROWS, LauncherPreferences.readSettings(app).homeLayout)
    }

    @Test
    fun theChosenLayoutIsKept() {
        for (l in HomeLayout.entries) {
            LauncherPreferences.saveSettings(app, LauncherPreferences.readSettings(app).copy(homeLayout = l))
            assertEquals(l, LauncherPreferences.readSettings(app).homeLayout)
        }
    }

    @Test
    fun hiveRowsInterlockAndStayEven() {
        assertEquals(listOf(4, 5, 4), HiveGeometry.rows(13))
        // 14 was 4, 5, 4 and one cell hanging underneath.
        assertEquals(listOf(5, 4, 5), HiveGeometry.rows(14))
        assertEquals(listOf(4, 3, 4), HiveGeometry.rows(11))
        assertEquals(listOf(5), HiveGeometry.rows(5))
        assertEquals(emptyList<Int>(), HiveGeometry.rows(0))
        for (n in 6..24) {
            val rows = HiveGeometry.rows(n)
            assertEquals("all $n cells placed", n, rows.sum())
            assertTrue("$n: neighbouring rows interlock: $rows", rows.zipWithNext().all { (a, b) -> kotlin.math.abs(a - b) == 1 } || rows.size == 1)
            assertTrue("$n: at most five rows: $rows", rows.size <= 5)
        }
    }

    @Test
    fun hiveArrowsZigZagBetweenRows() {
        val rows = listOf(4, 5, 4) // cells 0-3, 4-8, 9-12
        assertNull("left edge", HiveGeometry.step(rows, 0, View.FOCUS_LEFT))
        assertEquals(1, HiveGeometry.step(rows, 0, View.FOCUS_RIGHT))
        assertNull("right edge", HiveGeometry.step(rows, 3, View.FOCUS_RIGHT))
        assertNull("top row: Up leaves the hive", HiveGeometry.step(rows, 2, View.FOCUS_UP))
        // Cell 0 sits half a cell in from the long row's first: Down goes to 4 (nearest, first of two).
        assertEquals(4, HiveGeometry.step(rows, 0, View.FOCUS_DOWN))
        // The long row's centre cell (6) lies between cells 1 and 2 above and 10 and 11 below.
        assertEquals(1, HiveGeometry.step(rows, 6, View.FOCUS_UP))
        assertEquals(10, HiveGeometry.step(rows, 6, View.FOCUS_DOWN))
        assertNull("last row: Down stays", HiveGeometry.step(rows, 12, View.FOCUS_DOWN))
    }

    @Test
    fun hiveWidgetsTakeFirstMiddleAndLastCells() {
        assertEquals(listOf(0, 6, 12), HiveGeometry.widgetSlots(13, 3))
        // Scores, the fourth, at the end of the first row's worth.
        assertEquals(listOf(0, 7, 14, 3), HiveGeometry.widgetSlots(15, 4))
        // Six cells: the middle and the last stay apart, nothing is dropped.
        assertEquals(listOf(0, 3, 5), HiveGeometry.widgetSlots(6, 3))
        assertEquals(listOf(0, 1), HiveGeometry.widgetSlots(2, 3).take(2))
    }

    @Test
    fun nowLineCardsNeverOverlapOrLeaveTheScreen() {
        val now = 1_000_000_000L
        val hour = 3_600_000L
        // Two watched an hour apart, one on now, two coming up ten minutes apart: crowded both sides.
        val times = listOf(now - 2 * hour, now - hour, now, now + 10 * 60_000L, now + 20 * 60_000L)
        val w = 960f; val side = 48f; val cardW = 150f; val nowW = 180f; val gap = 12f
        val xs = NowLineGeometry.xs(times, 2, now, w, side, cardW, nowW, gap)
        assertEquals(w / 2, xs[2], 0.01f)
        val widths = listOf(cardW, cardW, nowW, cardW, cardW)
        for (i in 1 until xs.size) {
            val apart = xs[i] - xs[i - 1]
            assertTrue("cards ${i - 1} and $i overlap: $xs", apart >= (widths[i] + widths[i - 1]) / 2 + gap - 0.5f)
        }
        assertTrue("on screen: $xs", xs.first() - cardW / 2 >= side - 0.5f && xs.last() + cardW / 2 <= w - side + 0.5f)
    }

    @Test
    fun withNothingOnNowTheTwoSidesStillKeepApart() {
        val now = 1_000_000_000L
        val minute = 60_000L
        val w = 960f; val side = 48f; val gap = 12f
        // Opened just now to 5 hours ago, starting in a moment to 5 hours: every mix, one and two a side.
        val away = listOf(1L, 6L, 20L, 60L, 150L, 300L)
        for ((sides, cardW) in listOf(1 to 200f, 2 to 152f)) {
            val lefts = if (sides == 1) away.map { listOf(-it) } else away.flatMap { a -> away.filter { it >= a }.map { listOf(-it, -a) } }
            for (l in lefts + listOf(emptyList())) for (r in lefts.map { x -> x.map { -it }.reversed() } + listOf(emptyList())) {
                val times = (l + r).map { now + it * minute }
                val xs = NowLineGeometry.xs(times, -1, now, w, side, cardW, 184f, gap)
                val what = "$l $r: $xs"
                for (i in 1 until xs.size) assertTrue("overlap $what", xs[i] - xs[i - 1] >= cardW + gap - 0.5f)
                for ((i, x) in xs.withIndex()) {
                    assertTrue("over the now line $what", if (i < l.size) x + cardW / 2 < w / 2 else x - cardW / 2 > w / 2)
                    assertTrue("off the screen $what", x - cardW / 2 >= side - 0.5f && x + cardW / 2 <= w - side + 0.5f)
                }
            }
        }
    }

    @Test
    fun theHiveClockMovesOnWithoutARebuild() {
        LauncherPreferences.saveSettings(app, LauncherPreferences.readSettings(app).copy(homeLayout = HomeLayout.HIVE))
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity, expectCards = false)
                HomeHarness.settle()
                val stage = HomeHarness.descendants(activity.window.decorView).filterIsInstance<HomeStage>().single()
                val clockCell = HomeHarness.descendants(stage).filterIsInstance<HexCell>().single { it.widget?.kind == WidgetKind.CLOCK }
                val focused = activity.window.currentFocus
                stage.tick(StageModel(emptyList(), null, emptyList(), emptyList(), WidgetContent("Clock", "9:41 PM"), null, null))
                assertEquals("9:41 PM", clockCell.widget?.big)
                assertTrue("the cell was kept, not rebuilt", clockCell.parent === stage)
                assertTrue("focus stayed put", activity.window.currentFocus === focused)
            }
        }
    }

    @Test
    fun aNewInstallStartsOnTheCoreBuildsTheme() {
        clearPrefs()
        assertEquals(ColourTheme.BRAND, LauncherPreferences.readSettings(app).style.colourTheme)
    }

    @Test
    fun anInstallFromBefore080KeepsTheCoreTheme() {
        clearPrefs()
        // 0.7 stored the theme only once changed; it did store the widget switch on first run.
        app.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE).edit().putBoolean("show_widgets", false).commit()
        assertEquals(ColourTheme.CORE, LauncherPreferences.readSettings(app).style.colourTheme)
    }

    @Test
    fun setupOffersTheHomeLayout() {
        Setup.markDone(app, false)
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.settle()
                val setup = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SetupScreen>().single()
                // Welcome, Simple or full, Make it yours' four questions, the look, then the layout.
                repeat(7) { setup.next() }
                HomeHarness.settle()
                val shown = HomeHarness.descendants(setup).filterIsInstance<android.widget.TextView>().map { it.text.toString() }
                assertTrue("the layout step: $shown", shown.contains(activity.getString(R.string.setup_layout_title)))
                assertTrue("with Control Room: $shown", shown.any { it == activity.getString(R.string.layout_control_room) })
            }
        }
    }

    /** Apps opened from Home fill Now Line's left and the Preview column when no app shares anything. */
    @Test
    fun openedAppsFillTheEmptySides() {
        val pkgs = HomeHarness.ALL_APPS.take(3).map { it.pkg }
        pkgs.forEach { LauncherPreferences.recordLaunch(app, it) }
        for (layout in listOf(HomeLayout.NOW_LINE, HomeLayout.CONTROL_ROOM)) {
            LauncherPreferences.saveSettings(app, LauncherPreferences.readSettings(app).copy(homeLayout = layout))
            ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    HomeHarness.waitForApps(activity, expectCards = false)
                    HomeHarness.settle()
                    val cards = HomeHarness.descendants(activity.window.decorView).filterIsInstance<ProgramCard>().toList()
                    assertTrue("$layout shows what was opened: ${cards.map { it.program.title }}",
                        cards.isNotEmpty() && cards.all { it.program.eyebrow == activity.getString(R.string.stage_opened) })
                    // Newest first: the last app opened leads.
                    assertEquals(pkgs.last(), cards.first { it.program.packageName != null }.let { c ->
                        if (layout == HomeLayout.NOW_LINE) cards.maxBy { it.left }.program.packageName else c.program.packageName })
                    HomeHarness.render(activity, "layout-opened-" + layout.name.lowercase())
                }
            }
        }
    }

    @Test
    fun diamondsCanBeTurnedOff() {
        LauncherPreferences.saveSettings(app, LauncherPreferences.readSettings(app).let { it.copy(homeLayout = HomeLayout.HIVE, style = it.style.copy(diamonds = DiamondStyle.OFF)) })
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity, expectCards = false)
                HomeHarness.settle()
                assertEquals(0, Diamonds.color)
                val texts = HomeHarness.descendants(activity.window.decorView).filterIsInstance<android.widget.TextView>().map { it.text.toString() }
                assertTrue("no diamond in the captions: $texts", texts.none { it.startsWith("\u25c6") })
            }
        }
    }

    @Test
    fun brandTheme() {
        LauncherPreferences.saveSettings(app, LauncherPreferences.readSettings(app).let { it.copy(style = it.style.copy(colourTheme = ColourTheme.BRAND)) })
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                HomeHarness.settle()
                assertTrue("the mark's gradient is on", BrandFocus.on)
                assertEquals(0xFF4FACFE.toInt(), Accent.primary)
                HomeHarness.render(activity, "brand-rows")
            }
        }
    }

    // ---------------------------------------------------------------- renders

    private fun poster(top: Int, bottom: Int): Bitmap {
        val b = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 960f, 540f, top, bottom, Shader.TileMode.CLAMP) })
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF }
        c.drawCircle(700f, 180f, 160f, p)
        c.drawCircle(250f, 420f, 90f, p)
        return b
    }

    private fun show(layout: HomeLayout, name: String, keys: List<Pair<Int, String>>) {
        LauncherPreferences.saveSettings(app, LauncherPreferences.readSettings(app).copy(homeLayout = layout))
        WatchNext.artCache.put("test://1", poster(0xFF0E7490.toInt(), 0xFF0A0D10.toInt()))
        WatchNext.artCache.put("test://2", poster(0xFF7C3AED.toInt(), 0xFF111827.toInt()))
        WatchNext.artCache.put("test://g1", poster(0xFFC2410C.toInt(), 0xFF1C1917.toInt()))
        val now = System.currentTimeMillis()
        val pkg = HomeHarness.ALL_APPS.first().pkg
        val watched = listOf(
            WatchItem(1, "The Long Tide", "1", "6", "The Eye", 23 * 60_000L, 57 * 60_000L, pkg, "test://1", null, engagedMs = now - 50 * 60_000L),
            WatchItem(2, "Northern Lines", "2", "3", "Signal", 41 * 60_000L, 48 * 60_000L, pkg, "test://2", null, engagedMs = now - 140 * 60_000L),
        )
        val games = listOf(
            WatchItem(10, "Harbour City v Northgate", null, null, null, 0, 0, pkg, "test://g1", null, live = true, startMs = now - 30 * 60_000L),
            WatchItem(11, "Copper Valley v Rivermouth", null, null, null, 0, 0, pkg, null, null, startMs = now + 75 * 60_000L),
            WatchItem(12, "Late Show: The Signal", null, null, null, 0, 0, pkg, null, null, startMs = now + 150 * 60_000L),
        )
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity, expectCards = false)
                activity.showWatching(watched)
                activity.showChannels(listOf(AppChannel(1, pkg, "Live", games)))
                HomeHarness.settle()
                val stage = HomeHarness.descendants(activity.window.decorView).filterIsInstance<HomeStage>().single()
                assertEquals(layout, stage.layout)
                assertTrue("focus starts on the layout", generateSequence(activity.window.currentFocus) { it.parent as? View }.any { it === stage })
                HomeHarness.render(activity, "$name-1")
                for ((key, shot) in keys) {
                    HomeHarness.press(activity, key)
                    HomeHarness.settle()
                    if (shot.isNotEmpty()) HomeHarness.render(activity, "$name-$shot")
                }
            }
        }
    }

    @Test
    fun controlRoom() = show(HomeLayout.CONTROL_ROOM, "layout-control-room", listOf(
        KeyEvent.KEYCODE_DPAD_RIGHT to "2-cut", KeyEvent.KEYCODE_DPAD_UP to "3-preview"))

    @Test
    fun nowLine() = show(HomeLayout.NOW_LINE, "layout-now-line", listOf(
        KeyEvent.KEYCODE_DPAD_RIGHT to "2-next", KeyEvent.KEYCODE_DPAD_DOWN to "3-dock"))

    @Test
    fun hive() = show(HomeLayout.HIVE, "layout-hive", listOf(
        KeyEvent.KEYCODE_DPAD_RIGHT to "", KeyEvent.KEYCODE_DPAD_DOWN to "2-down"))
}
