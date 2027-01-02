package tv.corebuilds.launcher

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.KeyEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit

/** Core's screensaver: its steps, when it starts, and that a button only wakes it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenSaverTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val main get() = shadowOf(Looper.getMainLooper())
    private val show = WatchItem(9, "The Long Tide", "1", "6", "The Eye", 0, 0, "pkg", "test://wide", null)

    @Before fun tv() = HomeHarness.prepareTv()
    @After fun clear() = WatchNext.bigCache.evictAll()

    private fun minutes(m: Long) = main.idleFor(m, TimeUnit.MINUTES)
    private fun save(change: (SaverLook) -> SaverLook) =
        LauncherPreferences.saveSettings(app, LauncherPreferences.readSettings(app).let { it.copy(saver = change(it.saver)) })

    // ------------------------------------------------------------ the steps

    @Test fun protectionIsOnByDefaultAndDarkensInSteps() {
        val d = SaverLook()
        assertTrue(d.protect)
        fun at(m: Double) = d.stage((m * 60_000).toLong())
        assertEquals(listOf(SaverStage.FULL, SaverStage.FULL, SaverStage.DIM, SaverStage.BLACK, SaverStage.OFF),
            listOf(at(0.0), at(4.9), at(5.0), at(10.0), at(30.0)))
        assertEquals(SaverStage.entries, d.stages())
    }

    @Test fun theDarkestStepReachedWinsAndNeverIsNever() {
        val swapped = SaverLook(dim = 10, black = 5, off = 0)
        assertEquals(SaverStage.BLACK, swapped.stage(12 * 60_000L))
        assertEquals(SaverStage.BLACK, swapped.stage(600 * 60_000L))
        assertEquals(listOf(SaverStage.FULL, SaverStage.BLACK), swapped.stages())
        assertEquals(SaverStage.FULL, SaverLook(protect = false).stage(600 * 60_000L))
    }

    @Test fun aLookIsKeptAndNonsenseIsTheDefault() {
        val look = SaverLook(SaverShow.BLACK, 5, SaverClock.SMALL, false, false, 2, 0, 60, 20)
        assertEquals(look, SaverLook.parse(look.stored()))
        assertEquals("", SaverLook().stored())
        assertEquals(SaverLook(), SaverLook.parse("dim=7,black=x,show=NOPE,start=-1,junk"))
        save { look }
        assertEquals(look, LauncherPreferences.readSettings(app).saver)
    }

    @Test fun onlyShowsWithAPictureOfTheirOwn() {
        val logo = show.copy(id = 1, title = "Radio", logo = true)
        val none = show.copy(id = 2, title = "No art", art = null)
        assertEquals(listOf("The Long Tide"), SaverView.pick(listOf(logo, none, show, show.copy(id = 3))).map { it.title })
    }

    // ------------------------------------------------------------ the picture

    private fun draw(v: SaverView): Bitmap {
        v.measure(android.view.View.MeasureSpec.makeMeasureSpec(960, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(540, android.view.View.MeasureSpec.EXACTLY))
        v.layout(0, 0, 960, 540)
        return Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
    }
    private fun lit(b: Bitmap): Int { var n = 0; for (y in 0 until b.height step 2) for (x in 0 until b.width step 2) if (b.getPixel(x, y) and 0xFFFFFF != 0) n++; return n }
    private fun brightest(b: Bitmap): Int { var m = 0; for (y in 0 until b.height) for (x in 0 until b.width) b.getPixel(x, y).let { m = maxOf(m, Color.red(it), Color.green(it), Color.blue(it)) }; return m }

    @Test fun eachStepLightsLessOfTheScreen() {
        WatchNext.bigCache.put("test://wide", Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF4488CC.toInt()) })
        val v = SaverView(app)
        val from = android.os.SystemClock.elapsedRealtime()
        v.clock = { 1_800_000_000_000L + android.os.SystemClock.elapsedRealtime() - from }
        v.start(SaverLook(), SaverSource({ listOf(show) }, { null }, null, TempUnit.AUTO, false))
        val until = System.currentTimeMillis() + 5_000
        while (v.item == null && System.currentTimeMillis() < until) { Thread.sleep(20); main.idle() }
        assertEquals("The Long Tide", v.item?.title)
        main.idleFor(3, TimeUnit.SECONDS)
        val full = draw(v)
        val places = HashSet<Int>().apply { add(v.spot) }
        for (i in 1..8) { minutes(1); places += v.spot }
        assertEquals("a place a minute", SaverView.SPOTS.size, places.size)
        assertEquals(SaverStage.DIM, v.stage)
        val dim = draw(v)
        minutes(3)
        assertEquals(SaverStage.BLACK, v.stage)
        val black = draw(v)
        minutes(21)
        assertEquals(SaverStage.OFF, v.stage)
        val off = draw(v)
        assertTrue("dim is under half: ${Color.blue(dim.getPixel(2, 2))} of ${Color.blue(full.getPixel(2, 2))}", Color.blue(dim.getPixel(2, 2)) * 2 < Color.blue(full.getPixel(2, 2)))
        assertTrue("a clock and nothing else: ${lit(black)}", lit(black) in 1 until 960 * 540 / 4 / 20)
        assertTrue("a soft one: ${brightest(black)}", brightest(black) < 0x90)
        assertEquals("every pixel off", 0, lit(off))
        v.stop()
    }

    @Test fun aRibbonJoinsUpWithItself() {
        for (kind in 0..2) for (i in 0..4) {
            val t = i / 4f
            assertEquals(SaverFlow.wave(kind, 0f, t), SaverFlow.wave(kind, 1f, t), 0.001f)
            for (x in 0..100) assertTrue(kotlin.math.abs(SaverFlow.wave(kind, x / 100f, t)) <= 1.05f)
        }
    }

    @Test fun eachAnimationMovesAndStopsOnBlack() {
        for (show in SaverScene.DRAWN) {
            val v = SaverView(app)
            v.start(SaverLook(show = show, clock = SaverClock.OFF), SaverSource({ emptyList() }, { null }, null, TempUnit.AUTO, false))
            main.idleFor(3, TimeUnit.SECONDS)
            assertTrue(v.flowing)
            val one = draw(v)
            assertTrue("$show shows something", brightest(one) > 40)
            assertTrue("$show is dark overall: ${average(one)}", average(one) < 40)
            main.idleFor(3, TimeUnit.SECONDS)
            assertFalse("$show moved", one.sameAs(draw(v)))
            minutes(13)
            assertEquals("$show stops on black", 0, lit(draw(v)))
            v.stop()
        }
    }

    /** No place on screen may stay lit: over ten minutes, every spot spends time near black. */
    @Test fun noAnimationKeepsOnePlaceLit() {
        val b = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        for (show in SaverScene.DRAWN) {
            val scene = SaverScene.of(show, 480, 270, 0xFF22D3EE.toInt())
            val least = IntArray(48 * 27) { 255 }
            for (s in 0 until 600 step 7) {
                b.eraseColor(Color.BLACK)
                scene.draw(c, s.toFloat(), 1f)
                for (y in 0 until 27) for (x in 0 until 48) b.getPixel(x * 10 + 5, y * 10 + 5).let { least[y * 48 + x] = minOf(least[y * 48 + x], maxOf(Color.red(it), Color.green(it), Color.blue(it))) }
            }
            assertTrue("$show rests everywhere: ${least.max()}", least.max() < 60)
        }
    }

    // ------------------------------------------------------------ Core day

    /** Sun times as almanacs give them, to within ten minutes. */
    @Test fun theSunKeepsToItsPlace() {
        fun near(rise: Double, set: Double, s: SunTimes) {
            assertEquals(rise, s.rise.toDouble(), 0.17)
            assertEquals(set, s.set.toDouble(), 0.17)
        }
        near(5.8, 20.15, SunTimes.at(-33.9f, 151.2f, 3, 11f)) // Sydney, 3 January
        near(4.72, 21.35, SunTimes.at(51.5f, -0.1f, 172, 1f)) // London, 21 June
        near(7.27, 16.52, SunTimes.at(40.7f, -74f, 355, -5f)) // New York, 21 December
        // No sunrise that day, or a place on the other side of the world from the TV's clock.
        assertEquals(SunTimes.USUAL, SunTimes.at(69.6f, 18.9f, 172, 2f))
        assertEquals(SunTimes.USUAL, SunTimes.at(-33.9f, 151.2f, 3, 0f))
    }

    @Test fun nightIsBelowZeroOnBothSidesOfMidnight() {
        val s = SunTimes(6f, 18f)
        assertEquals(6f, s.daylight(12f), 0.01f)
        assertEquals(0f, s.daylight(18f), 0.01f)
        assertEquals(-2f, s.daylight(20f), 0.01f)
        assertEquals(s.daylight(23.99f), s.daylight(0.01f), 0.05f)
        // A late sunset is still near just after midnight.
        assertEquals(-1f, SunTimes(5f, 23.5f).daylight(0.5f), 0.01f)
    }

    @Test fun theDayGoesRoundTheHexagon() {
        for ((hour, x, y) in listOf(Triple(0f, 0f, 1f), Triple(4f, -0.866f, 0.5f), Triple(6f, -0.866f, 0f), Triple(8f, -0.866f, -0.5f),
            Triple(12f, 0f, -1f), Triple(18f, 0.866f, 0f), Triple(24f, 0f, 1f))) SaverDay.spot(hour).let { assertEquals("$hour", x, it.first, 0.01f); assertEquals("$hour", y, it.second, 0.01f) }
        val round = (0..96).map { SaverDay.turn(it / 4f) }
        assertEquals("always onward", round.sorted().distinct(), round)
        assertEquals(0f, round.first(), 0.001f); assertEquals(1f, round.last(), 0.001f); assertEquals(0.5f, SaverDay.turn(12f), 0.001f)
    }

    /** The diamond is where the hour is, and no hour keeps a place lit. */
    @Test fun theCoreDayFollowsTheClock() {
        val b = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val zone = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
            val midnight = 1_799_971_200_000L
            var hour = 0f
            val scene = SaverScene.of(SaverShow.DAY, 480, 270, 0xFF22D3EE.toInt(), SaverFacts({ midnight + (hour * 3_600_000f).toLong() }))
            fun gem(h: Float): Pair<Int, Int> {
                hour = h
                b.eraseColor(Color.BLACK)
                scene.draw(c, 0f, 1f)
                val on = ArrayList<Pair<Int, Int>>()
                for (y in 0 until 270) for (x in 0 until 480) b.getPixel(x, y).let { if (Color.red(it) > 200 && Color.green(it) > 200 && Color.blue(it) > 190) on += x to y }
                assertTrue("no diamond at $h", on.isNotEmpty())
                return on.sumOf { it.first } / on.size to on.sumOf { it.second } / on.size
            }
            val (night, morning, noon, evening) = listOf(0f, 6f, 12f, 18f).map { gem(it) }
            assertTrue("noon over midnight: $noon $night", noon.second < night.second - 150 && kotlin.math.abs(noon.first - night.first) < 6)
            assertTrue("morning left of evening: $morning $evening", morning.first < evening.first - 130 && kotlin.math.abs(morning.second - evening.second) < 6)
            for (h in listOf(0f, 2f, 4f, 6.5f, 8f, 10f, 12f, 14f, 16f, 18.5f, 20f, 22f)) {
                val least = IntArray(48 * 27) { 255 }
                for (s in 0 until 600 step 9) {
                    hour = h + s / 3600f
                    b.eraseColor(Color.BLACK)
                    scene.draw(c, s.toFloat(), 1f)
                    for (y in 0 until 27) for (x in 0 until 48) b.getPixel(x * 10 + 5, y * 10 + 5).let { least[y * 48 + x] = minOf(least[y * 48 + x], maxOf(Color.red(it), Color.green(it), Color.blue(it))) }
                }
                assertTrue("at $h every place rests: ${least.max()}", least.max() < 60)
            }
        } finally { java.util.TimeZone.setDefault(zone) }
    }

    // ------------------------------------------------------------ Signal rain

    @Test fun theRainIsTheWeathers() {
        assertEquals(RainFall.DRY, RainFall.of(null))
        for ((code, fall) in mapOf(0 to RainFall.DRY, 3 to RainFall.DRY, 45 to RainFall.DRY, 53 to RainFall.LIGHT, 61 to RainFall.LIGHT, 65 to RainFall.RAIN,
            73 to RainFall.SNOW, 86 to RainFall.SNOW, 81 to RainFall.RAIN, 82 to RainFall.STORM, 95 to RainFall.STORM)) assertEquals("code $code", fall, RainFall.of(code))
        // More of the screen in a storm than on a dry day, and still no place that stays lit.
        fun run(code: Int): Pair<Int, Int> {
            val b = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            val scene = SaverScene.of(SaverShow.RAIN, 480, 270, 0xFF22D3EE.toInt(), SaverFacts(sky = { code }))
            val least = IntArray(48 * 27) { 255 }
            var light = 0
            for (s in 0 until 300 step 5) {
                b.eraseColor(Color.BLACK)
                scene.draw(c, s * 1.3f, 1f)
                light += average(b)
                for (y in 0 until 27) for (x in 0 until 48) b.getPixel(x * 10 + 5, y * 10 + 5).let { least[y * 48 + x] = minOf(least[y * 48 + x], maxOf(Color.red(it), Color.green(it), Color.blue(it))) }
            }
            return light to least.max()
        }
        val (dry, _) = run(0)
        val (storm, rest) = run(95)
        assertTrue("a storm is more than a dry day: $storm, $dry", storm > dry * 1.5)
        assertTrue("every place rests in a storm: $rest", rest < 60)
    }

    private fun average(b: Bitmap): Int { var s = 0L; var n = 0; for (y in 0 until b.height step 3) for (x in 0 until b.width step 3) { b.getPixel(x, y).let { s += maxOf(Color.red(it), Color.green(it), Color.blue(it)) }; n++ }; return (s / n).toInt() }

    @Test fun withNothingToShowTheLinesDo() {
        val v = SaverView(app)
        v.start(SaverLook(), SaverSource({ emptyList() }, { null }, null, TempUnit.AUTO, false))
        val until = System.currentTimeMillis() + 5_000
        while (!v.flowing && System.currentTimeMillis() < until) { Thread.sleep(20); main.idle() }
        assertTrue(v.flowing)
        v.stop()
    }

    @Test fun withProtectionOffTheClockStaysPut() {
        val v = SaverView(app)
        v.start(SaverLook(show = SaverShow.BLACK, protect = false), SaverSource({ emptyList() }, { null }, null, TempUnit.AUTO, false))
        minutes(40)
        assertEquals(0, v.spot)
        assertEquals(SaverStage.FULL, v.stage)
        v.stop()
    }

    // ------------------------------------------------------------ over Home

    private fun home(body: (LauncherActivity) -> Unit): Unit = ActivityScenario.launch(LauncherActivity::class.java).use { s ->
        s.onActivity { a -> HomeHarness.waitForApps(a, expectCards = false); HomeHarness.settle(); a.onWindowFocusChanged(true); body(a) }
    }
    private fun LauncherActivity.press(code: Int, action: Int, repeat: Int = 0) = dispatchKeyEvent(KeyEvent(0, 0, action, code, repeat))

    @Test fun aButtonBringsHomeBackAndDoesNothingElse(): Unit = home { a ->
        a.homeRoot!!.let { r -> HomeHarness.descendants(r).first { it.isFocusable && it.isShown }.requestFocus() }
        val held = a.homeRoot!!.findFocus()
        assertNotNull(held)
        a.saver.start()
        main.idleFor(3, TimeUnit.SECONDS)
        assertTrue(a.saver.showing)
        assertEquals("only the screensaver is drawn", a.saver.view, a.homeRoot!!.cover)
        assertTrue(a.press(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_DOWN))
        assertFalse(a.saver.showing)
        assertNull(a.homeRoot!!.cover)
        a.press(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_DOWN, 1)
        a.press(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_UP)
        HomeHarness.settle()
        assertEquals("the highlight has not moved", held, a.homeRoot!!.findFocus())
        assertFalse("the next press is Home's", a.saver.key(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, 0)))
    }

    @Test fun volumeWakesItAndStillWorks(): Unit = home { a ->
        a.saver.start()
        assertFalse(a.saver.key(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP)))
        assertFalse(a.saver.showing)
    }

    @Test fun leavingHomeEndsIt() {
        ActivityScenario.launch(LauncherActivity::class.java).use { s ->
            s.onActivity { a -> HomeHarness.waitForApps(a, expectCards = false); a.saver.start(); assertTrue(a.saver.showing) }
            s.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
            s.onActivity { a -> assertFalse(a.saver.showing); minutes(30); assertFalse("not behind another app", a.saver.showing) }
        }
    }

    @Test fun itsPageShowsItInTheSmallScreen(): Unit = home { a ->
        a.openPanel { a.saverPage() }
        HomeHarness.settle()
        main.idleFor(2, TimeUnit.SECONDS)
        if (a.staged) assertNotNull(a.saverPreview)
        a.panel.close()
        HomeHarness.settle()
        main.idleFor(2, TimeUnit.SECONDS)
        assertNull(a.saverPreview)
    }

    @Test fun previewGoesThroughEveryStepAndEnds(): Unit = home { a ->
        a.saver.start(preview = true)
        val seen = LinkedHashSet<SaverStage>()
        for (i in 0 until 30) { a.saver.view?.let { seen += it.stage }; main.idleFor(1, TimeUnit.SECONDS) }
        assertEquals(SaverStage.entries, seen.toList())
        assertFalse(a.saver.showing)
    }

    @Test fun offMeansOff() {
        save { it.copy(start = 0) }
        home { a -> a.saver.arm(); minutes(30); assertFalse(a.saver.showing) }
    }

    @Test fun homeLeftAloneStartsIt(): Unit = home { a ->
        a.saver.arm()
        if (!a.saverMayStart()) return@home
        minutes(4)
        assertFalse(a.saver.showing)
        minutes(2)
        assertTrue(a.saver.showing)
        assertNotEquals(0, a.saver.view!!.width)
    }

    // ------------------------------------------------------------ handed to the TV's own

    @Test fun theTvsScreensaverCarriesOnFromHomes(): Unit = home { a ->
        a.saver.start()
        val began = android.os.SystemClock.elapsedRealtime()
        minutes(7)
        assertEquals(SaverStage.DIM, a.saver.view!!.stage)
        a.saver.end(now = true)
        main.idleFor(2, TimeUnit.SECONDS)
        assertEquals(began, SaverSpell.ongoing())
        val v = SaverView(app)
        v.start(SaverLook(), SaverSource({ emptyList() }, { null }, null, TempUnit.AUTO, false), since = SaverSpell.ongoing())
        assertEquals("no brighter than Home's was", SaverStage.DIM, v.stage)
        minutes(4)
        assertEquals("ten minutes from the first of the two", SaverStage.BLACK, v.stage)
        v.stop()
    }

    @Test fun takingOverInTheDarkStaysDark() {
        val v = SaverView(app)
        v.start(SaverLook(), SaverSource({ emptyList() }, { null }, null, TempUnit.AUTO, false), since = android.os.SystemClock.elapsedRealtime() - 31 * 60_000L)
        assertEquals(SaverStage.OFF, v.stage)
        assertEquals(0, lit(draw(v)))
        v.stop()
    }

    @Test fun aButtonOrALongGapIsANewSpell(): Unit = home { a ->
        a.saver.start()
        a.saver.end()
        assertNull("someone was there", SaverSpell.ongoing())
        a.saver.start()
        a.saver.end(now = true)
        main.idleFor(16, TimeUnit.SECONDS)
        assertNull("too long after", SaverSpell.ongoing())
        a.saver.start(preview = true)
        a.saver.end(now = true)
        assertNull("a preview is not one", SaverSpell.ongoing())
    }
}
