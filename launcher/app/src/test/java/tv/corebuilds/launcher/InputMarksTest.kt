package tv.corebuilds.launcher

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.widget.LinearLayout
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** HDMI inputs on Control Room, Now Line and Hive: a plain square until 0.15.0. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InputMarksTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val port = HdmiInput("h1", "HDMI 1", null)
    private val xbox = HdmiInput("h2", "HDMI 2", "Xbox")
    private val named = HdmiInput("h3", "Netflix", "HDMI 3 · Fire TV", named = true)

    private fun picture(w: Int, h: Int, colour: Int) = BitmapDrawable(app.resources,
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) })

    @Test
    fun anInputIsNamedByTheUserThenTheDeviceThenThePort() {
        assertEquals("HDMI 1", InputMarks.label(port))
        assertEquals("Xbox", InputMarks.label(xbox))
        assertEquals("Netflix", InputMarks.label(named))
    }

    @Test
    fun anInputHasAGlyphUntilAPictureIsChosen() {
        val plug = InputMarks.source(app, port, null, null, false)
        val console = InputMarks.source(app, xbox, null, null, false)
        assertNotNull(plug.glyph)
        assertNotSame("a device that names itself has the console's", plug.glyph, console.glyph)
        val square = InputMarks.source(app, port, picture(200, 200, Color.RED), "file|a", false)
        assertNull(square.glyph)
        assertNotNull(square.art!!.icon)
        val wide = InputMarks.source(app, port, picture(320, 180, Color.RED), "file|b", false)
        assertNotNull(wide.art!!.banner)
        assertNotNull(InputMarks.source(app, port, app.getDrawable(R.drawable.qs_volume), "res|x|y", true).glyph)
    }

    /** Every tile and cell draws the mark, not a filled block: the box it sits in is mostly ground. */
    @Test
    fun theTilesDrawIt() {
        val strip = LinearLayout(app).apply { setBackgroundColor(0xFF06090C.toInt()); setPadding(20, 20, 20, 20) }
        for (s in listOf(InputMarks.source(app, port, null, null, false), InputMarks.source(app, xbox, null, null, false),
            InputMarks.source(app, named, picture(320, 180, 0xFFB00020.toInt()), "file|c", false))) {
            strip.addView(SourceTile(app, s, 1, banner = true), LinearLayout.LayoutParams(300, 210).apply { marginEnd = 20 })
            strip.addView(SourceTile(app, s, null), LinearLayout.LayoutParams(300, 112).apply { marginEnd = 20 })
            strip.addView(HexCell(app, s, null), LinearLayout.LayoutParams(260, 300).apply { marginEnd = 20 })
        }
        strip.measure(View.MeasureSpec.makeMeasureSpec(2780, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(340, View.MeasureSpec.EXACTLY))
        strip.layout(0, 0, 2780, 340)
        val out = Bitmap.createBitmap(2780, 340, Bitmap.Config.ARGB_8888).also { strip.draw(Canvas(it)) }
        val dir = File(System.getProperty("launcher.screens.dir") ?: "build/screens").apply { mkdirs() }
        File(dir, "input-marks.png").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        for (i in 0 until 6) {
            val v = strip.getChildAt(i)
            var ink = 0
            for (x in v.left until v.right) for (y in v.top until v.top + v.height * 3 / 5) {
                val c = out.getPixel(x, y)
                if (Color.blue(c) > 150 && Color.red(c) < 120) ink++
            }
            assertTrue("tile $i has a mark ($ink)", ink > 150)
            assertTrue("tile $i is not a block ($ink)", ink < v.width * v.height / 4)
        }
    }
}
