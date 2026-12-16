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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test fun anAdaptiveIconKeepsItsLogoLayerAndBackgroundColour() {
        val icon = AdaptiveIconDrawable(ColorDrawable(0xFF1E88E5.toInt()), logo())
        val art = CardArtFactory.create(spec, null, { null }, { icon })
        assertNotNull(art.icon)
        val glyph = assertNotNullAnd(art.glyph)
        assertEquals(0xFF1E88E5.toInt(), art.plate)
        // The logo layer is drawn without its background: the corners stay clear.
        assertEquals(0, Color.alpha(glyph.getPixel(1, 1)))
        assertEquals(255, Color.alpha(glyph.getPixel(glyph.width / 2, glyph.height / 2)))
    }

    @Test fun aPlainIconHasNoLogoLayer() {
        val plain = BitmapDrawable(context.resources, Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888))
        val art = CardArtFactory.create(spec, null, { null }, { plain })
        assertNull(art.glyph)
        assertNull(art.plate)
    }

    private fun assertNotNullAnd(b: Bitmap?): Bitmap { assertNotNull(b); return b!! }
}
