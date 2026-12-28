package tv.corebuilds.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Customise › Look › Behind icons and Card opacity, on Rows' cards and on the layouts' tiles. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BehindIconsTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Before
    fun tv() = HomeHarness.prepareTv(HomeHarness.CORE_APPS)

    @After
    fun defaults() {
        HomeStage.plate = IconPlate.SOLID
        FocusCard.restOpacity = 1f
    }

    /** A Core Builds pack banner: a logo on a clear 320 × 180 ground (the real ones are 7% opaque). */
    private fun packBanner() = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888).apply {
        Canvas(this).drawRect(120f, 60f, 200f, 120f, Paint().apply { color = 0xFF2893D3.toInt() })
    }

    /** An app's own TV banner, edge to edge. */
    private fun appBanner() = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF2893D3.toInt()) }

    private fun card(banner: Bitmap, plate: IconPlate): AppCard {
        val art = CardArt(banner, null, 0xFF2893D3.toInt(), null, ArtSource.PACK)
        return AppCard(context, LaunchableApp("com.example.tv", "com.example.tv.Main", "Example", true, 7L, art), RowKind.FAVOURITES, chosenPlate = plate)
    }

    private fun colour(d: Drawable?) = (d as GradientDrawable).color?.defaultColor

    @Test
    fun aClearPackBannerHasNoPlateWhateverBehindIconsSaysAndAnAppsOwnBannerKeepsItsPlate() {
        val night = context.getColor(R.color.cb_night)
        // Transparent pack art shows as it is, on every plate: no plate, edge, shadow or ring; focus glows.
        for (plate in IconPlate.entries) {
            val card = card(packBanner(), plate)
            assertNull(plate.name, card.background)
            assertTrue(plate.name, !card.showsEdge && !card.castsShadow && !card.showsRing)
        }
        // An app's own banner covers its card, so the night plate behind it stays.
        assertEquals(night, colour(card(appBanner(), IconPlate.NONE).background))
        // A pack's banner with its own ground is not clear: it keeps the night plate on Solid.
        assertEquals(night, colour(card(appBanner(), IconPlate.SOLID).background))
    }

    @Test
    fun onlyPackOrOwnArtOnAClearGroundIsClear() {
        assertTrue(CardArt(packBanner(), null, 0, null, ArtSource.PACK).clear)
        assertTrue(CardArt(packBanner(), null, 0, null, ArtSource.CUSTOM).clear)
        // An app's own art keeps its plate: its clear corners are the icon mask.
        assertTrue(!CardArt(packBanner(), null, 0, null, ArtSource.APP).clear)
        assertTrue(!CardArt(appBanner(), null, 0, null, ArtSource.PACK).clear)
    }

    @Test
    fun theLayoutsDrawNoTileBehindClearArt() {
        val art = CardArt(packBanner(), null, 0xFF2893D3.toInt(), null, ArtSource.PACK)
        val source = StageSource("app:example", "Example", art)
        for (plate in IconPlate.entries) {
            HomeStage.plate = plate
            // Control Room's banner bus: nothing behind the art, in the frame or the art's window corner.
            val bus = drawn(SourceTile(context, source, 1, banner = true), 192, 135)
            assertEquals(plate.name, 0, bus.getPixel(1, 1))
            assertEquals(plate.name, 0, bus.getPixel(12, 20))
            // Now Line's tile and Hive's cell: no fill where a tile would be.
            assertEquals(plate.name, 0, drawn(SourceTile(context, source, 1), 200, 100).getPixel(190, 50))
            assertEquals(plate.name, 0, drawn(HexCell(context, source, null), 200, 200).getPixel(45, 100))
        }
    }

    /** Control Room once drew a green line under the app after the one in focus, which read as the highlight. */
    @Test
    fun theLineIsUnderTheAppInFocusAndNoOther() {
        val art = CardArt(packBanner(), null, 0xFF2893D3.toInt(), null, ArtSource.PACK)
        val row = android.widget.LinearLayout(context)
        val tiles = (1..3).map { SourceTile(context, StageSource("app:$it", "App $it", art), it, banner = true) }
        tiles.forEach { row.addView(it, android.widget.LinearLayout.LayoutParams(192, 135)) }
        org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get().setContentView(row)
        assertTrue(tiles[1].requestFocus())
        val lines = tiles.map { drawn(it, 192, 135).getPixel(96, 134) }
        assertEquals(listOf(0, Accent.primary, 0), lines)
    }

    private fun drawn(view: View, w: Int, h: Int): Bitmap {
        view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, w, h)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
    }

    /** Equal but for rounding: a see-through fill is stored premultiplied. */
    private fun assertClose(what: String, want: Int, got: Int) {
        val ok = (0..24 step 8).all { sh -> kotlin.math.abs(((want ushr sh) and 0xFF) - ((got ushr sh) and 0xFF)) <= 2 }
        assertTrue("$what: want ${Integer.toHexString(want)}, got ${Integer.toHexString(got)}", ok)
    }

    @Test
    fun theLayoutsTilesFollowBehindIconsAndCardOpacity() {
        FocusCard.restOpacity = 0.6f
        val source = StageSource("app:example", "Example", null)
        val fills = mapOf(IconPlate.SOLID to HomeStage.SLATE, IconPlate.GLASS to Palette.glass(0x8C), IconPlate.NONE to 0, IconPlate.LOGO to 0)
        for ((plate, fill) in fills) {
            HomeStage.plate = plate
            // Control Room and Now Line: a resting source tile, sampled clear of its mark, number and name.
            val tile = SourceTile(context, source, 1)
            assertClose(plate.name, fill, drawn(tile, 200, 100).getPixel(120, 60))
            assertEquals(0.6f, tile.alpha, 0.001f)
            // Hive: an app's cell, sampled inside the hexagon, left of its mark.
            val cell = HexCell(context, source, null)
            assertClose(plate.name, fill, drawn(cell, 200, 200).getPixel(45, 100))
            assertEquals(0.6f, cell.alpha, 0.001f)
        }
        // A widget cell is not an app: it stays whole and keeps its own fill.
        assertEquals(1f, HexCell(context, null, HexCell.Widget("21°", "Weather", HomeStage.SLATE, WidgetKind.CLOCK)).alpha, 0.001f)
    }
}

/** Artwork › Copy art from a pack: only the apps the pack covers change. */
class PackCopyTest {
    @Test
    fun onlyAppsThePackCanDrawGetItsArt() {
        val names = mapOf("a.tv" to listOf("a_banner"), "b.tv" to listOf("b_missing", "b_icon"), "c.tv" to listOf("c_missing"))
        val picks = CustomArtStore.packPicks("pack.x", listOf("a.tv", "b.tv", "c.tv", "d.tv"), { names[it].orEmpty() }) { !it.endsWith("_missing") }
        assertEquals(mapOf("a.tv" to CustomArt.PackResource("pack.x", "a_banner"), "b.tv" to CustomArt.PackResource("pack.x", "b_icon")), picks)
    }
}
