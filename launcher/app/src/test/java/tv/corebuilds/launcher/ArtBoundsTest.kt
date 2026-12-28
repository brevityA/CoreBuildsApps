package tv.corebuilds.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtBoundsTest {
    private fun picture(w: Int, h: Int, solid: (Int, Int) -> Boolean) =
        IntArray(w * h) { i -> if (solid(i % w, i / w)) 0xFFFFFFFF.toInt() else 0x00000000 }

    @Test fun aLogoInWideMarginsIsCutToTheLogo() {
        // An 80 × 40 banner with the logo at x 30..49, y 15..24.
        val box = ArtBounds.trimmed(picture(80, 40) { x, y -> x in 30..49 && y in 15..24 }, 80, 40)!!
        assertEquals(listOf(29, 14, 51, 26), box.toList())
    }

    @Test fun faintPixelsDoNotCount() {
        val px = picture(40, 40) { x, y -> x in 10..19 && y in 10..19 }
        px[0] = 0x10FFFFFF // a faint speck in the corner
        val box = ArtBounds.trimmed(px, 40, 40)!!
        assertEquals(9, box[0])
    }

    @Test fun aBannerWithItsOwnGroundIsFilledAndALogoIsNot() {
        // Android TV's Live TV banner: an opaque blue card. Inking it on a focused tile drew a black block.
        assertTrue(ArtBounds.filled(picture(80, 40) { _, _ -> true }, 80, 0, 0, 80, 40))
        // An opaque card with rounded corners, inside clear margins: filled within its trimmed box.
        val card = picture(80, 40) { x, y -> x in 10..69 && y in 5..34 && !((x == 10 || x == 69) && (y == 5 || y == 34)) }
        val box = ArtBounds.trimmed(card, 80, 40)!!
        assertTrue(ArtBounds.filled(card, 80, box[0], box[1], box[2], box[3]))
        // A ring logo on a clear ground: most of its box is clear, so it may still be inked.
        val ring = picture(40, 40) { x, y -> val d = (x - 20) * (x - 20) + (y - 20) * (y - 20); d in 144..324 }
        val ringBox = ArtBounds.trimmed(ring, 40, 40)!!
        assertFalse(ArtBounds.filled(ring, 40, ringBox[0], ringBox[1], ringBox[2], ringBox[3]))
    }

    @Test fun aFullPictureOrAnEmptyOneIsLeftAlone() {
        assertNull(ArtBounds.trimmed(picture(20, 20) { _, _ -> true }, 20, 20))
        assertNull(ArtBounds.trimmed(picture(20, 20) { _, _ -> false }, 20, 20))
    }
}

class AdaptiveSizingTest {
    @Test fun fewTilesGrowAndManyShrinkWithinLimits() {
        assertEquals(128, TileFit.width(3, 1800, 16, 100, 128))
        assertEquals(170, TileFit.width(10, 1844, 16, 100, 300))
        assertEquals(100, TileFit.width(30, 1844, 16, 100, 300))
        assertEquals(300, TileFit.width(0, 1844, 16, 100, 300))
    }

    @Test fun aSquareIconIsDrawnSmallerThanItsBoxAndAWideLogoKeepsTheSameArea() {
        // In a 120 × 80 box, a 100 × 100 icon and a 300 × 100 wordmark cover the same area.
        val square = ArtBounds.balancedScale(100, 100, 120f, 80f)
        val wide = ArtBounds.balancedScale(300, 100, 120f, 80f)
        assertEquals(100 * 100 * square * square, 300 * 100 * wide * wide, 0.5f)
        assertEquals(0.45f * 120 * 80, 100 * 100 * square * square, 0.5f)
    }

    @Test fun theMainColourIgnoresClearPixels() {
        val px = IntArray(100) { if (it < 50) 0xFF0000FF.toInt() else 0x00FFFFFF }
        assertEquals(0xFF0000FF.toInt(), ArtBounds.mainColor(px))
        assertNull(ArtBounds.mainColor(IntArray(10)))
    }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35])
class BrandTintTest {
    @Test fun aDarkWallpaperColourIsLiftedToReadOnTheDimmedBackground() {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(BrandTint.readable(0xFF20103A.toInt()), hsv)
        assertTrue(hsv[2] >= 0.89f)
        assertTrue(hsv[1] in 0.34f..0.86f)
    }

    @Test fun theGradientStepsStayOpaqueAndOrdered() {
        val c = 0xFF3080C0.toInt()
        assertEquals(255, android.graphics.Color.alpha(BrandTint.light(c)))
        assertTrue(android.graphics.Color.red(BrandTint.light(c)) > android.graphics.Color.red(c))
        assertTrue(android.graphics.Color.blue(BrandTint.deep(c)) < android.graphics.Color.blue(c))
    }
}

class TvGuideTest {
    @Test fun channelsSortByEachPartOfTheirNumber() {
        fun ch(n: String?) = TvGuide.Channel(0, null, n, null)
        val sorted = TvGuide.sortByNumber(listOf(ch("10"), ch(null), ch("2-1"), ch("2"), ch("100"), ch("9")))
        assertEquals(listOf("2", "2-1", "9", "10", "100", null), sorted.map { it.number })
    }
}

class AndroidWidgetsTest {
    @Test fun placementsSurviveARoundTripAndBrokenPartsAreDropped() {
        val list = listOf(AndroidWidgets.Placed(12, AndroidWidgets.Place.TOP_LEFT, AndroidWidgets.Size.SMALL),
            AndroidWidgets.Placed(40, AndroidWidgets.Place.CENTRE, AndroidWidgets.Size.LARGE))
        assertEquals(list, AndroidWidgets.parse(AndroidWidgets.stored(list)))
        assertEquals(list.take(1), AndroidWidgets.parse("12:TOP_LEFT:SMALL,x:CENTRE:LARGE,7:SIDEWAYS:SMALL,12:CENTRE:LARGE"))
        assertEquals(emptyList<AndroidWidgets.Placed>(), AndroidWidgets.parse(""))
    }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35])
class MediaRowsTest {
    @Test fun aCardLinkKeepsTheServiceAndTheItem() {
        val service = android.content.ComponentName("com.example.music", "com.example.music.Browse")
        val link = MediaRows.link(service, "album/42|x", playable = true)
        assertTrue(MediaRows.isCardLink(link))
        assertEquals(MediaRows.Link(service, true, "album/42|x"), MediaRows.parse(link))
    }
}

/** A focused tile draws its app's mark on the accent: a banner keeps its colours, only a logo on a clear ground is inked. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35])
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class FocusedMarkTest {
    private val accent = 0xFF4FACFE.toInt() // the focus fill seen on the Android TV emulator
    private val blue = 0xFF2893D3.toInt()   // Live TV's banner, close to that fill

    private fun drawFocused(picture: android.graphics.Bitmap): android.graphics.Bitmap {
        val out = android.graphics.Bitmap.createBitmap(200, 120, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(Accent.primary)
        val art = CardArt(picture, null, blue, null, ArtSource.APP)
        canvas.drawMark(art, android.graphics.RectF(20f, 15f, 180f, 105f), android.graphics.Paint(), onAccent = true, balance = false)
        return out
    }

    @Test fun anOpaqueBannerKeepsItsColoursAndALogoOnAClearGroundIsInked() {
        Accent.useTheme(accent, Accent.CORE_SECONDARY)
        Accent.reset()
        try {
            val banner = android.graphics.Bitmap.createBitmap(160, 90, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(blue) }
            android.graphics.Canvas(banner).drawRect(60f, 30f, 100f, 60f, android.graphics.Paint().apply { color = android.graphics.Color.WHITE })
            val drawn = drawFocused(banner)
            assertEquals(blue, drawn.getPixel(30, 25))                         // the banner's own blue, not a black block
            assertEquals(android.graphics.Color.WHITE, drawn.getPixel(100, 60)) // and its white mark

            val logo = android.graphics.Bitmap.createBitmap(160, 90, android.graphics.Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(logo).drawCircle(80f, 45f, 30f, android.graphics.Paint().apply { color = blue })
            assertEquals(inkOnAccent(), drawFocused(logo).getPixel(100, 60))

            // A white mark on a disc of its own: as it is, not a black disc with the mark gone.
            val badge = logo.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
            android.graphics.Canvas(badge).drawRect(70f, 35f, 90f, 55f, android.graphics.Paint().apply { color = android.graphics.Color.WHITE })
            assertEquals(android.graphics.Color.WHITE, drawFocused(badge).getPixel(100, 60))
        } finally {
            Accent.useTheme(Accent.CORE_PRIMARY, Accent.CORE_SECONDARY)
            Accent.reset()
        }
    }
}
