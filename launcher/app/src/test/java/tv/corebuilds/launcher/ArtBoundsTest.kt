package tv.corebuilds.launcher

import org.junit.Assert.assertEquals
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
