package tv.corebuilds.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The moving background: it plays only while it can be seen, and never costs Home its words. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveBackgroundTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @After fun tidy() { Motion.level = MotionLevel.FULL }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** On a screen of its own, made at once. */
    private fun live(): LiveView {
        val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        return LiveView(activity, SaverFacts()).also {
            it.work = Runnable::run
            activity.setContentView(it)
            pass(50)
        }
    }

    private fun LiveView.over(ms: Long): Int { val before = frames; pass(ms); return frames - before }

    @Test fun itPlaysOnlyWhileItCanBeSeen() {
        val v = live()
        assertEquals("nothing chosen", View.GONE, v.visibility)
        v.play(SaverShow.RAIN, Color.CYAN)
        pass(50)
        assertEquals("Home is not in front", 0, v.over(1000))
        v.resume()
        assertTrue(v.over(1000) in 12..25)
        var under = true
        v.covered = { under }
        pass(100)
        assertEquals("under a menu", 0, v.over(3000))
        under = false
        assertTrue("and on again", v.over(1500) > 8)
        v.suspend()
        assertEquals("an app is open", 0, v.over(3000))
        v.resume()
        v.play(null, Color.CYAN)
        assertEquals("switched off", 0, v.over(2000))
        assertEquals(View.GONE, v.visibility)
    }

    @Test fun withAnimationsOffItIsAPicture() {
        Motion.level = MotionLevel.OFF
        val v = live()
        v.play(SaverShow.DAY, Color.CYAN)
        v.resume()
        pass(100)
        assertTrue("once a minute", v.over(180_000) in 2..4)
    }

    /** White words on top must stay easy to read, wherever the light is. */
    @Test fun everyChoiceStaysDark() {
        val b = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
        for (show in LiveView.CHOICES) {
            assertTrue(show.name, show in SaverScene.DRAWN)
            val scene = SaverScene.of(show, 480, 270, 0xFF22D3EE.toInt(), SaverFacts(sky = { 65 }))
            b.eraseColor(CardArtFactory.VOID)
            scene.draw(Canvas(b), 40f, LiveView.LEVEL)
            var sum = 0L
            for (y in 0 until 270 step 3) for (x in 0 until 480 step 3) sum += Color.luminance(b.getPixel(x, y)).times(1000).toLong()
            assertTrue("$show: $sum", sum / (90 * 160) < 60)
        }
    }

    @Test fun theChoiceIsKeptAndTravelsWithALook() {
        val s = HomeSettings(backdrop = Backdrop.LIVE, live = SaverShow.RAIN)
        LauncherPreferences.saveSettings(context, s)
        assertEquals(s.backdrop to s.live, LauncherPreferences.readSettings(context).let { it.backdrop to it.live })
        assertTrue(LookShare.isLookKey("backdrop_live"))
        // Something that is not an animation, from a file of anyone's, is the first choice.
        LauncherPreferences.saveSettings(context, s.copy(live = SaverShow.BLACK))
        assertEquals(SaverShow.DAY, LauncherPreferences.readSettings(context).live)
    }

    @Test fun yourBackgroundAsTheScreensaverIsTheSameAnimation() {
        val source = (context as android.app.Application).saverSource(HomeSettings(backdrop = Backdrop.LIVE, live = SaverShow.RAIN)) { emptyList() }
        assertEquals(SaverShow.RAIN, source.live)
        val v = SaverView(Robolectric.buildActivity(android.app.Activity::class.java).setup().get())
        v.start(SaverLook(show = SaverShow.BACKGROUND), source)
        assertTrue(v.flowing)
        v.stop()
        assertEquals(null, context.saverSource(HomeSettings()) { emptyList() }.live)
    }

    private fun home(settings: HomeSettings, body: (LauncherActivity) -> Unit) {
        HomeHarness.prepareTv()
        LauncherPreferences.saveSettings(context, settings)
        ActivityScenario.launch(LauncherActivity::class.java).use { s ->
            s.onActivity { a -> HomeHarness.waitForApps(a, expectCards = false); HomeHarness.settle(); body(a) }
        }
    }

    @Test fun homePlaysItAndRestsItUnderAMenu() = home(HomeSettings(backdrop = Backdrop.LIVE, live = SaverShow.DAY)) { a ->
        val v = a.live
        assertEquals(View.VISIBLE, v.visibility)
        assertEquals(Backdrop.LIVE, a.backdrop.mode)
        // It is made off the main thread: wait for it, as Home does not.
        for (i in 0..100) { if (v.frames > 0) break; Thread.sleep(50); pass(50) }
        assertTrue("plays", v.over(1000) > 8)
        a.openPanel { a.backgroundGroupPage() }
        HomeHarness.settle(); pass(500)
        assertEquals("under a menu", 0, v.over(2000))
        a.panel.push { a.movingPage() }
        pass(500)
        assertTrue("seen while it is chosen", v.over(1000) > 8)
        a.updateSettings { it.copy(backdrop = Backdrop.VOID) }
        HomeHarness.settle()
        assertEquals(View.GONE, v.visibility)
    }

    /** An app opens out of its cell in Hive, as it does out of a card; a widget's cell has nothing to open. */
    @Test fun hiveCellsAreOpenedFrom() = home(HomeSettings(homeLayout = HomeLayout.HIVE)) { a ->
        val cells = HomeHarness.descendants(a.homeStage!!).filterIsInstance<HexCell>().toList()
        val app = cells.first { it.source?.app != null }
        app.requestFocus()
        assertEquals(app, a.launchFrom())
        // Its logo goes along, and not the name, glow or cell round it.
        val at = app.artWindow()
        assertTrue("$at", at.left >= 0f && at.right <= app.width && at.top >= 0f && at.bottom < app.height * 0.6f)
        val p = LaunchMotion.picture(app)!!
        assertEquals(at.width().toInt() to at.height().toInt(), p.width to p.height)
        assertEquals(false, app.bare)
        cells.firstOrNull { it.widget != null }?.let { it.requestFocus(); assertEquals(null, a.launchFrom()) }
    }
}
