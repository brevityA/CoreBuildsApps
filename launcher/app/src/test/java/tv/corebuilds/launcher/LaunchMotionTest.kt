package tv.corebuilds.launcher

import android.app.Activity
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** App opening: Lift by default, kept across a restart, shared in a look, and nothing at all with animations off. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class LaunchMotionTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun reset() {
        Motion.level = MotionLevel.FULL
        Motion.launch = LaunchStyle.LIFT
    }

    @Test
    fun liftIsTheDefaultAndASavedGrowIsKept() {
        assertEquals(LaunchStyle.LIFT, StyleSettings().launch)
        val p = context.getSharedPreferences("launch_style_kept", Context.MODE_PRIVATE)
        p.edit().putString(StyleSettings.KEY_LAUNCH, "GROW").commit()
        assertEquals(LaunchStyle.GROW, StyleSettings.read(p).launch)
    }

    @Test
    fun theStyleIsSavedAndReadBack() {
        val p = context.getSharedPreferences("launch_style_test", Context.MODE_PRIVATE)
        val e = p.edit()
        StyleSettings(launch = LaunchStyle.COVER).write(e)
        e.commit()
        assertEquals(LaunchStyle.COVER, StyleSettings.read(p).launch)
        p.edit().putString(StyleSettings.KEY_LAUNCH, "NOT_A_STYLE").commit()
        assertEquals(LaunchStyle.LIFT, StyleSettings.read(p).launch)
    }

    @Test
    fun theStyleTravelsWithASharedLook() {
        assertTrue(LookShare.isLookKey(StyleSettings.KEY_LAUNCH))
    }

    @Test
    fun everyStyleOpensWithoutACard() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        LaunchStyle.entries.forEach { assertNotNull(it.name, LaunchMotion.options(activity, null, it)) }
    }

    @Test
    fun animationsOffMeansACutAndNoCover() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        Motion.level = MotionLevel.OFF
        LaunchStyle.entries.forEach { assertNull(it.name, LaunchMotion.options(activity, null, it)) }
        assertFalse(LaunchMotion.drawsCover(LaunchStyle.COVER))
        Motion.level = MotionLevel.FULL
        assertTrue(LaunchMotion.drawsCover(LaunchStyle.COVER))
        assertFalse(LaunchMotion.drawsCover(LaunchStyle.ZOOM))
    }

    @Test
    fun growIsDrawnByCoreExceptOnReducedAnimationsAndLightTvs() {
        assertTrue(LaunchMotion.drawsCover(LaunchStyle.GROW))
        Motion.level = MotionLevel.REDUCED
        assertFalse(LaunchMotion.drawsCover(LaunchStyle.GROW))
        try {
            Performance.setMode(context, PerfMode.LIGHT)
            Motion.level = Performance.motion(MotionLevel.FULL)
            assertFalse(LaunchMotion.drawsCover(LaunchStyle.GROW))
        } finally {
            Performance.setMode(context, PerfMode.AUTO)
        }
    }

    /** Card art sits in graphics memory, which a plain bitmap canvas refuses: the picture must still have it. */
    @Test
    fun theCardsPictureHasItsArtAndLeavesTheCardAsItWas() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val red = android.graphics.Bitmap.createBitmap(40, 20, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFD01020.toInt()) }
        val card = FocusCard(activity, RowKind.FAVOURITES).apply {
            addView(android.widget.ImageView(activity).apply { setImageBitmap(red); scaleType = android.widget.ImageView.ScaleType.FIT_XY }, 200, 100)
            measure(android.view.View.MeasureSpec.makeMeasureSpec(200, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(100, android.view.View.MeasureSpec.EXACTLY))
            layout(0, 0, 200, 100)
        }
        val p = LaunchMotion.picture(card)!!
        assertEquals(200 to 100, p.width to p.height)
        assertFalse(card.bare)
        assertFalse(card.markAway)
        val c = LaunchMotion.coverColour(card)
        assertTrue("the art's red, not the accent: ${Integer.toHexString(c)}", android.graphics.Color.red(c) > 150 && android.graphics.Color.blue(c) < 90)
    }

    /** At the end every opening hides Home completely: no corner of it may show round the hexagon. */
    @Test
    fun everyOpeningEndsUpCoveringTheWholeScreen() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val art = android.graphics.Picture().apply { beginRecording(400, 225).drawColor(android.graphics.Color.RED); endRecording() }
        for (style in listOf(LaunchStyle.GROW, LaunchStyle.LIFT, LaunchStyle.HEXAGON, LaunchStyle.COVER)) {
            val cover = LaunchCover(activity, android.graphics.RectF(1500f, 800f, 1900f, 1025f), 12f, 0xFF123456.toInt(), "Films",
                art.takeIf { LaunchMotion.carriesCard(style) }, style)
            cover.layout(0, 0, 1920, 1080)
            cover.grow = 1f
            val seen = android.graphics.Bitmap.createBitmap(1920, 1080, android.graphics.Bitmap.Config.ARGB_8888)
            cover.draw(android.graphics.Canvas(seen))
            for ((x, y) in listOf(0 to 0, 1919 to 0, 0 to 1079, 1919 to 1079, 960 to 0, 0 to 540))
                assertEquals("$style at $x,$y", 255, android.graphics.Color.alpha(seen.getPixel(x, y)))
            // Lift and Hexagon keep the card in the middle, at its own shape.
            if (style == LaunchStyle.LIFT || style == LaunchStyle.HEXAGON) {
                assertEquals(android.graphics.Color.RED, seen.getPixel(960, 540))
                // On its ground, lit by its own colour close by and not at the edge.
                assertEquals(0xFF123456.toInt(), seen.getPixel(0, 540))
                assertTrue(android.graphics.Color.luminance(seen.getPixel(500, 540)) > android.graphics.Color.luminance(0xFF123456.toInt()))
            }
        }
    }

    /** The card is hidden while its copy travels, and is back as soon as the cover goes. */
    @Test
    fun theCardOnHomeComesBackWhenTheCoverGoes() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().visible().get()
        val card = FocusCard(activity, RowKind.FAVOURITES).apply { layout(0, 0, 200, 100); alpha = 0.8f }
        for (style in listOf(LaunchStyle.GROW, LaunchStyle.LIFT, LaunchStyle.HEXAGON)) {
            val cover = LaunchMotion.cover(activity, card, "Films", style) {}!!
            assertEquals(style.name, 0f, card.alpha)
            (cover.parent as android.view.ViewGroup).removeView(cover)
            assertEquals(style.name, 0.8f, card.alpha)
        }
    }

    /** Home is drawn a little larger during an opening and is exactly itself after it, or after the way back. */
    @Test
    fun homeIsItsOwnSizeAfterAnOpeningAndAfterTheWayBack() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().visible().get()
        val home = activity.findViewById<android.view.View>(android.R.id.content)
        val card = FocusCard(activity, RowKind.FAVOURITES).apply { layout(0, 0, 200, 100) }
        val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        val cover = LaunchMotion.cover(activity, card, "Films", LaunchStyle.LIFT) {}!!
        // Long enough for the waiting line, which runs until the app comes.
        looper.idleFor(java.time.Duration.ofMillis(4000))
        assertTrue(home.scaleX > 1.01f)
        (cover.parent as android.view.ViewGroup).removeView(cover)
        assertEquals(1f, home.scaleX)
        val back = LaunchMotion.settle(activity, card, LaunchStyle.LIFT)!!
        assertEquals(0f, card.alpha)
        looper.idleFor(java.time.Duration.ofMillis(1500))
        assertEquals("it takes itself away", null, back.parent)
        assertEquals(1f, home.scaleX)
        assertEquals(1f, card.alpha)
        // Openings that do not carry the card have nothing to bring back.
        assertEquals(null, LaunchMotion.settle(activity, card, LaunchStyle.COVER))
    }

    @Test
    fun theAppIsStartedOnce() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val card = FocusCard(activity, RowKind.FAVOURITES).apply { layout(0, 0, 200, 100) }
        for (style in listOf(LaunchStyle.GROW, LaunchStyle.LIFT, LaunchStyle.HEXAGON, LaunchStyle.COVER)) {
            var starts = 0
            assertNotNull(LaunchMotion.cover(activity, card, "Films", style) { starts++ })
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1500))
            assertEquals(style.name, 1, starts)
        }
    }

    @Test
    fun coverFollowsTheMotionFeel() {
        assertTrue(LaunchMotion.coverMs(MotionFeel.SNAPPY) < LaunchMotion.coverMs(MotionFeel.LOOK))
        assertTrue(LaunchMotion.coverMs(MotionFeel.CALM) > LaunchMotion.coverMs(MotionFeel.LOOK))
    }
}
