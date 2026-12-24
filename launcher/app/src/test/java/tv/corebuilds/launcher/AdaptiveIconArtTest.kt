package tv.corebuilds.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AdaptiveIconArtTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val spec = ArtSpec(320, 180, 96, source = "app")

    /** A 108-unit foreground with a white square in its middle, as an app's logo layer. */
    private fun logo(): BitmapDrawable {
        val b = Bitmap.createBitmap(108, 108, Bitmap.Config.ARGB_8888)
        Canvas(b).drawRect(40f, 40f, 68f, 68f, Paint().apply { color = Color.WHITE })
        return BitmapDrawable(context.resources, b)
    }

    private fun art(icon: android.graphics.drawable.Drawable, cut: Boolean = true) =
        CardArtFactory.create(spec.copy(cutIcons = cut), null, { null }, { icon }).icon!!

    @Test fun anAdaptiveIconIsBothItsLayersInCoresShape() {
        val icon = art(AdaptiveIconDrawable(ColorDrawable(0xFF1E88E5.toInt()), logo()))
        assertEquals(96, icon.width)
        assertEquals("the hex cut takes the corner off", 0, Color.alpha(icon.getPixel(1, 1)))
        assertEquals(0xFF1E88E5.toInt(), icon.getPixel(48, 4))
        assertEquals(Color.WHITE, icon.getPixel(48, 48))
        assertEquals("rounded where the look's cards are", 0, Color.alpha(art(AdaptiveIconDrawable(ColorDrawable(Color.RED), logo()), cut = false).getPixel(1, 1)))
    }

    @Test fun aSmallLogoIsBroughtUpOnItsPlate() {
        // 28 of the 72 units shown: 37 px of 96 as Android would draw it.
        val icon = art(AdaptiveIconDrawable(ColorDrawable(0xFF1E88E5.toInt()), logo()))
        val white = (0 until 96).count { Color.red(icon.getPixel(it, 48)) > 138 }
        assertTrue("the logo is $white px wide", white in 54..68)
    }

    @Test fun anIconWhoseLogoLayerIsEmptyFallsBackToTheWholeIcon() {
        val empty = BitmapDrawable(context.resources, Bitmap.createBitmap(108, 108, Bitmap.Config.ARGB_8888))
        assertEquals(96, art(AdaptiveIconDrawable(ColorDrawable(Color.RED), empty)).width)
    }
}
