package tv.corebuilds.launcher

import android.app.Application
import android.content.Context
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.corebuilds.launcher.MakeItYours.Behind
import tv.corebuilds.launcher.MakeItYours.Busy
import tv.corebuilds.launcher.MakeItYours.Moves
import tv.corebuilds.launcher.MakeItYours.Use

/** The four questions' answers: what each sets, and that they never step on each other. */
class MakeItYoursAnswersTest {
    private val base = HomeSettings()

    private fun all(s: HomeSettings): List<HomeSettings> =
        Use.entries.map { MakeItYours.apply(s, it) } + Busy.entries.map { MakeItYours.apply(s, it) } +
            Moves.entries.map { MakeItYours.apply(s, it) } + Behind.entries.map { MakeItYours.apply(s, it) }

    @Test
    fun answeringTwiceChangesNothingMore() {
        for (u in Use.entries) MakeItYours.apply(base, u).let { assertEquals(it, MakeItYours.apply(it, u)) }
        for (b in Busy.entries) MakeItYours.apply(base, b).let { assertEquals(it, MakeItYours.apply(it, b)) }
        for (m in Moves.entries) MakeItYours.apply(base, m).let { assertEquals(it, MakeItYours.apply(it, m)) }
        for (b in Behind.entries) MakeItYours.apply(base, b).let { assertEquals(it, MakeItYours.apply(it, b)) }
    }

    @Test
    fun theQuestionsNeverStepOnEachOther() {
        // Any answer to one question, then any to another, lands the same as the other way round.
        for (u in Use.entries) for (b in Busy.entries) for (m in Moves.entries) for (w in Behind.entries) {
            val one = MakeItYours.apply(MakeItYours.apply(MakeItYours.apply(MakeItYours.apply(base, u), b), m), w)
            val two = MakeItYours.apply(MakeItYours.apply(MakeItYours.apply(MakeItYours.apply(base, w), m), b), u)
            assertEquals("$u $b $m $w", one, two)
        }
    }

    @Test
    fun noAnswerRebuildsHome() {
        // Type, text size and colours rebuild every view; the theme belongs to first-run setup.
        for (s in all(base)) {
            assertEquals(base.theme, s.theme)
            assertEquals(base.style.headlineFont, s.style.headlineFont)
            assertEquals(base.style.bodyFont, s.style.bodyFont)
            assertEquals(base.style.textScale, s.style.textScale)
            assertEquals(base.style.textTone, s.style.textTone)
            assertEquals(base.style.surface, s.style.surface)
            assertEquals(base.style.colourTheme, s.style.colourTheme)
            assertEquals(base.style.highContrast, s.style.highContrast)
        }
    }

    @Test
    fun rowOrderKeepsEveryRowAndTheWidgetsPlace() {
        val mine = base.copy(rowOrder = listOf(RowKind.RECENT, RowKind.WIDGETS) + base.rowOrder.filter { it != RowKind.RECENT && it != RowKind.WIDGETS })
        for (u in Use.entries) {
            val order = MakeItYours.apply(mine, u).rowOrder
            assertEquals(mine.rowOrder.toSet(), order.toSet())
            assertEquals(mine.rowOrder.size, order.size)
            assertEquals(1, order.indexOf(RowKind.WIDGETS))
        }
        assertEquals(listOf(RowKind.INPUTS, RowKind.WIDGETS, RowKind.FAVOURITES), MakeItYours.apply(mine, Use.LIVE).rowOrder.take(3))
        assertFalse(MakeItYours.apply(mine, Use.APPS).showInputs)
        assertFalse(MakeItYours.apply(mine, Use.GAMES).showContinue)
    }

    @Test
    fun theAnswerHomeAlreadyMatchesIsMarked() {
        val calm = MakeItYours.apply(base, Busy.CALM)
        assertEquals(Busy.CALM, MakeItYours.current(calm, Busy.entries, MakeItYours::apply))
        assertEquals(Moves.SMOOTH, MakeItYours.current(base, Moves.entries, MakeItYours::apply))
        assertEquals(Behind.ARTWORK, MakeItYours.current(base, Behind.entries, MakeItYours::apply))
    }
}

/** Make it yours on Home: from Customise, four answers, one Undo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MakeItYoursHomeTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun tv() = HomeHarness.prepareTv()

    private fun home(block: (LauncherActivity) -> Unit) {
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity {
                HomeHarness.waitForApps(it)
                block(it)
            }
        }
    }

    private fun press(root: View, title: Int) {
        val label = context.getString(title)
        val view = HomeHarness.descendants(root).firstOrNull { it.isFocusable && it.contentDescription?.toString().orEmpty().startsWith(label) }
        assertNotNull("no button $label", view)
        view!!.performClick()
        HomeHarness.settle()
    }

    @Test
    fun fourAnswersFromCustomiseAreOneUndo() = home { activity ->
        val before = LauncherPreferences.readSettings(activity)
        val root = activity.window.decorView
        HomeHarness.descendants(root).first { it.contentDescription == context.getString(R.string.customise_description) }.performClick()
        HomeHarness.settle()
        press(root, R.string.yours_title)
        val setup = HomeHarness.descendants(root).filterIsInstance<SetupScreen>().single()
        assertTrue(setup.isOpen)
        press(setup, R.string.yours_use_games)
        press(setup, R.string.yours_busy_calm)
        press(setup, R.string.yours_moves_still)
        press(setup, R.string.yours_behind_plain)
        assertFalse("the last answer ends it", setup.isOpen)
        val after = LauncherPreferences.readSettings(activity)
        assertFalse(after.showContinue)
        assertFalse(after.showWidgets)
        assertEquals(MotionLevel.REDUCED, after.style.motion)
        assertEquals(Backdrop.VOID, after.backdrop)
        // First-run setup's own end did not run: it would mark setup done and offer favourites.
        assertEquals(before.theme, after.theme)
        // One Undo row puts all four back.
        HomeHarness.descendants(root).first { it.contentDescription == context.getString(R.string.customise_description) }.performClick()
        HomeHarness.settle()
        val undo = context.getString(R.string.undo_title, context.getString(R.string.yours_title))
        HomeHarness.descendants(root).first { it.isFocusable && it.contentDescription?.toString().orEmpty().startsWith(undo) }.performClick()
        HomeHarness.settle()
        assertEquals(before, LauncherPreferences.readSettings(activity))
    }

    @Test
    fun keepAsItIsChangesNothing() = home { activity ->
        val before = LauncherPreferences.readSettings(activity)
        val root = activity.window.decorView
        HomeHarness.descendants(root).first { it.contentDescription == context.getString(R.string.customise_description) }.performClick()
        HomeHarness.settle()
        press(root, R.string.yours_title)
        val setup = HomeHarness.descendants(root).filterIsInstance<SetupScreen>().single()
        repeat(4) { press(setup, R.string.yours_keep) }
        assertFalse(setup.isOpen)
        assertEquals(before, LauncherPreferences.readSettings(activity))
    }
}
