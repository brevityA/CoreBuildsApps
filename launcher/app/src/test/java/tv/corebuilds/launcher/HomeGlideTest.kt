package tv.corebuilds.launcher

import android.app.Application
import android.view.KeyEvent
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/** How focus travels over Home's rows: the scroll, the mark and the lean at a row's end. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeGlideTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun tv() = HomeHarness.prepareTv()

    private fun home(change: (HomeSettings) -> HomeSettings = { it }, body: (LauncherActivity) -> Unit) {
        LauncherPreferences.saveSettings(app, change(LauncherPreferences.readSettings(app)))
        ActivityScenario.launch(LauncherActivity::class.java).use { s ->
            s.onActivity { HomeHarness.waitForApps(it); HomeHarness.settle(); body(it) }
        }
    }

    /** Without the half second HomeHarness.press gives everything to finish. */
    private fun press(a: LauncherActivity, key: Int) {
        a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
    }
    private fun pass(ms: Long) = shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun card(a: LauncherActivity) = HomeHarness.focused(a) as FocusCard

    /** A 300 px card every [every] frames: the slowest frame's move over the fastest's, and how far behind the row gets. */
    private fun held(every: Int): Pair<Float, Float> {
        var pos = 0f; var speed = 0f; var target = 0; var pull = 0f
        val moves = ArrayList<Float>(); var behind = 0f
        for (frame in 0 until 150) {
            if (frame % every == 0) { target += 300; pull = ScrollSpring.stiffnessFor(target - pos, 300) }
            val (off, v) = ScrollSpring.advance(pos - target, speed, pull, 1f / 60)
            if (frame > 30) { moves += target + off - pos; behind = maxOf(behind, -off) }
            pos = target + off; speed = v
        }
        return moves.min() / moves.max() to behind
    }

    /** Top bar › Fade when not in use: gone 5 s after focus leaves it, back at once when focus does. */
    @Test
    fun theTopBarFadesWhenNobodyIsOnIt() = home({ it.copy(topBarFade = true) }) { a ->
        val card = a.window.currentFocus!!
        val button = HomeHarness.descendants(a.topBar).first { it.isFocusable && it.isShown }
        button.requestFocus(); pass(20_000)
        assertEquals("on it, it stays", 1f, a.topBar.alpha, 0f)
        card.requestFocus(); pass(3_000)
        assertEquals("just left", 1f, a.topBar.alpha, 0f)
        pass(4_000)
        assertEquals("left alone", 0f, a.topBar.alpha, 0f)
        press(a, KeyEvent.KEYCODE_DPAD_RIGHT); pass(1_000)
        assertEquals("moving elsewhere leaves it be", 0f, a.topBar.alpha, 0f)
        button.requestFocus(); pass(1_000)
        assertEquals("back with focus", 1f, a.topBar.alpha, 0f)
        card.requestFocus(); pass(7_000)
        a.updateSettings { it.copy(topBarFade = false) }; a.barSeen(); pass(20_000)
        assertEquals("switched off, it stays", 1f, a.topBar.alpha, 0f)
    }

    /** The eased scroll it replaces, started again on every press: 0.79 at 50 ms, 0.28 at 100 ms. */
    @Test
    fun aHeldKeyIsOneSteadyGlide() {
        val (fast, behind) = held(3)
        assertTrue("every 50 ms: $fast", fast > 0.82f)
        assertTrue("keeps up: $behind px behind", behind < 300 * 1.6f)
        val (slow, _) = held(6)
        assertTrue("every 100 ms: $slow", slow > 0.5f)
    }

    @Test
    fun oneStepLandsSoonAndNeverPastTheCard() {
        var off = -300f; var speed = 0f; var frames = 0
        while (off < -30f) {
            ScrollSpring.advance(off, speed, ScrollSpring.REST, 1f / 60).let { off = it.first; speed = it.second }
            assertTrue(off <= 0f); frames++
        }
        assertTrue("$frames frames to nine tenths", frames <= 14)
    }

    @Test
    fun theMarkGlidesToTheNextCardWhichHasFocusAtOnce() = home { a ->
        val first = card(a)
        press(a, KeyEvent.KEYCODE_DPAD_RIGHT)
        val next = card(a)
        assertTrue("focus moved with the press", next !== first)
        assertTrue("its mark is on the way", next.markAway)
        HomeHarness.render(a, "glide-midway")
        press(a, KeyEvent.KEYCODE_DPAD_RIGHT)
        assertFalse("only the last card waits for it", next.markAway)
        assertTrue(card(a).markAway)
        HomeHarness.settle(); pass(400)
        assertFalse("it has arrived", card(a).markAway)
    }

    @Test
    fun theMarkComesBackWhenFocusLeavesTheRowsOnTheWay() = home { a ->
        press(a, KeyEvent.KEYCODE_DPAD_RIGHT)
        val c = card(a)
        a.customiseButton.requestFocus()
        pass(400)
        assertFalse(c.markAway)
    }

    @Test
    fun reducedAnimationsJumpAsBefore() = home({ it.copy(style = it.style.copy(motion = MotionLevel.REDUCED)) }) { a ->
        press(a, KeyEvent.KEYCODE_DPAD_RIGHT)
        assertFalse(card(a).markAway)
    }

    private fun layout(l: HomeLayout, motion: MotionLevel? = null, body: (LauncherActivity, HomeStage) -> Unit) =
        home({ s -> s.copy(homeLayout = l, style = motion?.let { s.style.copy(motion = it) } ?: s.style) }) { a ->
            val st = a.homeStage!!
            st.entry()!!.requestFocus(); HomeHarness.settle(); pass(500)
            body(a, st)
        }

    private val layouts = HomeLayout.entries - HomeLayout.ROWS

    @Test
    fun theMarkGlidesInEveryLayoutAndArrives() = layouts.forEach { l -> layout(l) { a, st ->
        // Along a row and then up or down, whichever way there is somewhere to go.
        for (key in listOf(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) {
            val before = st.findFocus()
            press(a, key)
            val now = st.findFocus()
            if (now === before) continue
            assertEquals("$l: only on a mark that can travel", (before as GlideMark).marks && (now as GlideMark).marks, (now as GlideMark).markAway)
            assertFalse("$l: the last one has given it up", (before as GlideMark).markAway)
            HomeHarness.render(a, "glide-$l")
            HomeHarness.settle(); pass(400)
            assertFalse("$l: it has arrived", (now as GlideMark).markAway)
        }
        assertTrue("$l has more than one place to go", st.move(st.findFocus(), android.view.View.FOCUS_LEFT))
    } }

    @Test
    fun layoutsJumpOnReducedAnimations() = layouts.forEach { l -> layout(l, MotionLevel.REDUCED) { a, st ->
        press(a, KeyEvent.KEYCODE_DPAD_RIGHT)
        assertFalse("$l", (st.findFocus() as GlideMark).markAway)
    } }

    @Test
    fun leavingALayoutOnTheWayGivesTheMarkBack() = layout(HomeLayout.HIVE) { a, st ->
        press(a, KeyEvent.KEYCODE_DPAD_RIGHT)
        val cell = st.findFocus() as GlideMark
        a.customiseButton.requestFocus()
        pass(400)
        assertFalse(cell.markAway)
    }

    @Test
    fun theEndOfALayoutsRowLeansOnceAndKeepsFocus() = layouts.forEach { l -> layout(l) { a, st ->
        // As far left as it goes, then let go for a moment.
        repeat(20) { press(a, KeyEvent.KEYCODE_DPAD_LEFT); pass(40) }
        pass(600)
        val end = st.findFocus()!!
        press(a, KeyEvent.KEYCODE_DPAD_LEFT)
        assertSame("$l", end, st.findFocus())
        assertTrue("$l leans", st.endNudge.leaning)
        pass(50)
        press(a, KeyEvent.KEYCODE_DPAD_LEFT)
        assertFalse("$l: a held key leans it once", st.endNudge.leaning)
        assertEquals(0f, end.translationX, 0f)
    } }

    /** More apps than fit: the bar glides, so it starts where it was and ends with the app in focus whole on screen. */
    @Test
    fun aLongBarOfAppsGlidesToTheOneInFocus() {
        LauncherPreferences.saveSettings(app, LauncherPreferences.readSettings(app).copy(cardSize = CardSize.LARGE))
        // Now Line has the same bar, but the apps here all fit on it.
        for (l in listOf(HomeLayout.CONTROL_ROOM)) layout(l) { a, st ->
            fun tile() = st.findFocus() as SourceTile
            HomeHarness.descendants(st).filterIsInstance<SourceTile>().first().requestFocus(); HomeHarness.settle(); pass(500)
            val bar = generateSequence(tile().parent) { it.parent }.filterIsInstance<android.widget.HorizontalScrollView>().first()
            assertTrue("$l: more than fits", bar.getChildAt(0).width > bar.width)
            fun whole() = tile().left >= bar.scrollX && tile().right <= bar.scrollX + bar.width
            var glided = 0
            for (key in listOf(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT)) {
                repeat(30) {
                    val was = bar.scrollX
                    press(a, key)
                    if (!whole()) { assertEquals("$l: no jump on the press", was, bar.scrollX); glided++ }
                    pass(700)
                    assertTrue("$l: ${tile().source.label} is whole", whole())
                }
            }
            assertTrue("$l: it had to scroll", glided > 0)
            assertEquals("$l: back at the very start", 0, bar.scrollX)
            // A held key turned round on the way still ends on the app in focus.
            repeat(12) { press(a, KeyEvent.KEYCODE_DPAD_RIGHT); pass(50) }
            repeat(5) { press(a, KeyEvent.KEYCODE_DPAD_LEFT); pass(50) }
            pass(900)
            assertTrue("$l: turned round", whole())
        }
    }

    /** Animations finish on their first frame here, so this is that the lean starts, not how it looks. */
    @Test
    fun theEndOfARowLeansOnceAndKeepsFocus() = home { a ->
        val c = card(a)
        press(a, KeyEvent.KEYCODE_DPAD_LEFT)
        assertSame(c, card(a))
        assertTrue(a.endNudge.leaning)
        repeat(20) {
            pass(50)
            press(a, KeyEvent.KEYCODE_DPAD_LEFT)
            assertFalse("a held key leans it once", a.endNudge.leaning)
        }
        assertEquals(0f, c.translationX, 0f)
        pass(500)
        press(a, KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue("a new press leans it again", a.endNudge.leaning)
    }
}
