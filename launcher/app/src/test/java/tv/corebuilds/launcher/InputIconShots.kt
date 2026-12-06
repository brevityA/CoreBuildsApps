package tv.corebuilds.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.widget.LinearLayout
import androidx.test.core.app.ActivityScenario
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Input cards with the default icon, a Core glyph, a square logo and a wide banner. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InputIconShots {
    @Before
    fun tv() = HomeHarness.prepareTv()

    private fun picture(w: Int, h: Int, a: Int, b: Int): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
        val c = Canvas(it)
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), a, b, Shader.TileMode.CLAMP) })
        c.drawCircle(w * 0.7f, h * 0.45f, h * 0.3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55FFFFFF })
    }

    @Test
    fun inputCards() {
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val xbox = HdmiInput("hdmi2", "HDMI 2", "Xbox")
                val strip = LinearLayout(activity).apply { setBackgroundColor(0xFF06090C.toInt()); setPadding(40, 40, 40, 40) }
                val cards = listOf(
                    InputCard(activity, xbox),
                    InputCard(activity, HdmiInput("hdmi1", "HDMI 1", null), activity.getDrawable(R.drawable.qs_volume)?.mutate(), glyph = true),
                    InputCard(activity, xbox, BitmapDrawable(activity.resources, picture(256, 256, 0xFF107C10.toInt(), 0xFF0B3D0B.toInt()))),
                    InputCard(activity, HdmiInput("hdmi3", "Apple TV", null), BitmapDrawable(activity.resources, picture(640, 360, 0xFF334155.toInt(), 0xFF0F172A.toInt()))),
                )
                cards.forEach { strip.addView(it, LinearLayout.LayoutParams(360, 160).apply { marginEnd = 30 }) }
                cards[2].requestFocus()
                val w = 4 * 390 + 50; val h = 240
                strip.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                strip.layout(0, 0, w, h)
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                strip.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                strip.layout(0, 0, w, h)
                val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                out.eraseColor(Color.BLACK)
                strip.draw(Canvas(out))
                val dir = File(System.getProperty("launcher.screens.dir") ?: "build/screens").apply { mkdirs() }
                File(dir, "input-icons.png").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }
}
