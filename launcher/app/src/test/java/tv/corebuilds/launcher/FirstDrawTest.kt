package tv.corebuilds.launcher

import android.content.Context
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Home comes in a part per frame when Core starts, and never behind something that covers it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FirstDrawTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val background = View(context)
    private val bar = View(context)
    private val rows = View(context)
    private var before = false

    private fun part(key: String, vararg views: View) = FirstDraw.Part(key, views.toList())
    private val home get() = listOf(part("background", background), part("bar", bar), part("rows", rows))

    @Before fun remember() { before = FirstDraw.done; FirstDraw.done = false }
    @After fun restore() { FirstDraw.done = before }

    @Test
    fun homeComesInAPartAtATimeAndThenItIsOver() {
        val first = FirstDraw { FirstDraw.Scene(home, home = true) }
        assertTrue(first.update())
        assertEquals(setOf(bar, rows), first.held)
        // Drawn again before the frame is on screen: nothing more comes in.
        assertTrue(first.update())
        assertEquals(setOf(bar, rows), first.held)
        first.advance()
        assertTrue(first.update())
        assertEquals(setOf(rows), first.held)
        first.advance()
        assertFalse(first.update())
        assertEquals(emptySet<View>(), first.held)
        assertTrue(first.finished)
        // The next Home this process builds draws at once.
        assertTrue(FirstDraw { FirstDraw.Scene(home, home = true) }.finished)
    }

    @Test
    fun nothingBehindACoverIsDrawnAndItNeverCountsAsDone() {
        val setup = View(context)
        var covered = true
        val first = FirstDraw {
            if (covered) FirstDraw.Scene(listOf(part("setup", setup)), behind = home.flatMap { it.views })
            else FirstDraw.Scene(home, home = true)
        }
        assertFalse(first.update())
        first.advance()
        assertFalse(first.update())
        assertEquals(setOf(background, bar, rows), first.held)
        assertFalse(first.finished)
        // The cover goes: Home starts with its first part, not all of it.
        covered = false
        assertTrue(first.update())
        assertEquals(setOf(bar, rows), first.held)
    }

    @Test
    fun itWaitsForTheAppsAndTheirLayoutStillComesInByParts() {
        val layout = View(context)
        var loaded = false
        val first = FirstDraw {
            FirstDraw.Scene(if (loaded) home + part("layout", layout) else home.take(2), home = loaded)
        }
        first.update(); first.advance()
        assertFalse(first.update())
        assertFalse("the apps are not in yet", first.finished)
        loaded = true
        assertTrue(first.update())
        assertEquals(setOf(rows, layout), first.held)
        first.advance(); first.update()
        assertEquals(setOf(layout), first.held)
        first.advance()
        assertFalse(first.update())
        assertTrue(first.finished)
    }

    @Test
    fun aViewBuiltAgainUnderTheSameNameStaysIn() {
        var bus = View(context)
        val first = FirstDraw { FirstDraw.Scene(listOf(part("background", background), part("bus", bus), part("rows", rows)), home = true) }
        first.update(); first.advance(); first.update()
        assertFalse(bus in first.held)
        bus = View(context)
        first.update()
        assertFalse("rebuilt, not hidden again", bus in first.held)
    }
}
