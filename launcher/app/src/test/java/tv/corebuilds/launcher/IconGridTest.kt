package tv.corebuilds.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Every kind of app art on every place Home draws it. The pictures (icon-grid-*.png) are for
 * looking at; the checks catch art that is lost, tiny or cut where it was fine before.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IconGridTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val spec = ArtSpec(CARD_W, CARD_H, 128, "", 4f)

    @Before fun tv() = HomeHarness.prepareTv()
    @After fun back() { HomeStage.plate = IconPlate.SOLID }

    private fun bitmap(w: Int, h: Int, draw: (Canvas, Paint) -> Unit) =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { draw(Canvas(it), Paint(Paint.ANTI_ALIAS_FLAG)) }

    private fun picture(w: Int, h: Int, draw: (Canvas, Paint) -> Unit): Drawable = BitmapDrawable(app.resources, bitmap(w, h, draw))

    private fun star(c: Canvas, p: Paint, cx: Float, cy: Float, r: Float) {
        val path = Path()
        for (i in 0 until 10) {
            val a = Math.toRadians(-90.0 + 36 * i)
            val k = if (i % 2 == 0) r else r * 0.45f
            val x = cx + (k * Math.cos(a)).toFloat()
            val y = cy + (k * Math.sin(a)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        c.drawPath(path, p)
    }

    private fun kinds(): Map<String, CardArt> {
        fun icon(d: Drawable) = CardArtFactory.create(spec, null, { null }, { d })
        fun banner(d: Drawable) = CardArtFactory.create(spec, null, { d }, { d })
        fun pack(d: Drawable) = CardArtFactory.create(spec, d, { null }, { d })
        val logo = picture(216, 216) { c, p -> p.color = Color.WHITE; star(c, p, 108f, 108f, 44f) }
        val sunset = picture(216, 216) { c, p ->
            p.shader = LinearGradient(0f, 0f, 216f, 216f, ORANGE, VIOLET, Shader.TileMode.CLAMP); c.drawPaint(p)
        }
        return linkedMapOf(
            BANNER to banner(picture(320, 180) { c, p -> c.drawColor(0xFFB91C1C.toInt()); p.color = -1; p.textSize = 50f; c.drawText("CINDER", 60f, 108f, p) }),
            "banner, clear" to banner(picture(320, 180) { c, p -> p.color = 0xFFDC2626.toInt(); p.textSize = 60f; p.isFakeBoldText = true; c.drawText("CINDER", 36f, 110f, p) }),
            "banner, clear, near black" to banner(picture(320, 180) { c, p -> p.color = NEAR_BLACK; p.textSize = 60f; p.isFakeBoldText = true; c.drawText("CINDER", 36f, 110f, p) }),
            TALL_BANNER to banner(picture(300, 200) { c, p -> c.drawColor(0xFF15803D.toInt()); p.color = -1; c.drawRect(100f, 4f, 200f, 12f, p); c.drawRect(100f, 188f, 200f, 196f, p) }),
            "adaptive, colour" to icon(AdaptiveIconDrawable(ColorDrawable(0xFF1E88E5.toInt()), logo)),
            ADAPTIVE_PICTURE to icon(AdaptiveIconDrawable(sunset, logo)),
            "full square icon" to icon(picture(96, 96) { c, p -> c.drawColor(VIOLET); p.color = -1; star(c, p, 48f, 48f, 36f) }),
            "round icon" to icon(picture(96, 96) { c, p -> p.color = 0xFFEA580C.toInt(); c.drawCircle(48f, 48f, 46f, p); p.color = -1; star(c, p, 48f, 48f, 28f) }),
            "small in its margins" to icon(picture(96, 96) { c, p -> p.color = 0xFF22C55E.toInt(); star(c, p, 48f, 48f, 20f) }),
            "near-black icon" to icon(picture(96, 96) { c, p -> p.color = NEAR_BLACK; star(c, p, 48f, 48f, 46f) }),
            "pack banner, clear" to pack(picture(320, 180) { c, p -> p.color = 0xFF22D3EE.toInt(); star(c, p, 160f, 72f, 34f); p.textSize = 22f; c.drawText("CINDER", 118f, 140f, p) }),
            "pack glyph, clear" to pack(picture(192, 192) { c, p -> p.color = 0xFF22D3EE.toInt(); star(c, p, 96f, 96f, 70f) }),
        )
    }

    /** The places Home draws app art, at their real sizes on a 1080p TV. */
    private fun surfaces(art: CardArt, plate: IconPlate): Map<String, Bitmap> {
        val la = LaunchableApp("com.example.cinder", "com.example.cinder.Main", "Cinder", true, 1L, art)
        val source = StageSource("k", "Cinder", art, la)
        return linkedMapOf(
            "Rows" to shot(AppCard(app, la, RowKind.FAVOURITES, chosenPlate = plate), CARD_W, CARD_H),
            "Control Room" to shot(SourceTile(app, source, 1, banner = true), 320, 231),
            "Now Line" to shot(SourceTile(app, source, 1), 300, 112),
            "Hive" to shot(HexCell(app, source, null), 333, 384),
            "Folder" to shot(FolderCard.mosaic(app, listOf(art, art, art, art)), CARD_W, CARD_H),
        )
    }

    private fun shot(v: View, w: Int, h: Int): Bitmap {
        val host = FrameLayout(app)
        host.addView(v, FrameLayout.LayoutParams(w, h))
        repeat(2) {
            host.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            host.layout(0, 0, w, h)
            HomeHarness.idle()
            v.forceLayout()
        }
        return bitmap(w, h) { c, _ -> c.drawColor(GROUND); host.draw(c) }
    }

    /** The share of the shorter side the art covers: every pixel that stands out from the same tile without art. */
    private fun visible(with: Bitmap, without: Bitmap): Float {
        var l = with.width; var t = with.height; var r = 0; var b = 0
        for (y in 0 until with.height step 2) for (x in 0 until with.width step 2) {
            val p = with.getPixel(x, y)
            if (p == without.getPixel(x, y) || Palette.contrast(p, without.getPixel(x, y)) < 1.5) continue
            l = minOf(l, x); t = minOf(t, y); r = maxOf(r, x); b = maxOf(b, y)
        }
        return maxOf(r - l, b - t, 0).toFloat() / minOf(with.width, with.height)
    }

    @Test
    fun everyKindOfArtShowsOnEverySurface() {
        val blank = bitmap(4, 4) { _, _ -> }
        val lost = ArrayList<String>()
        for (plate in listOf(IconPlate.SOLID, IconPlate.NONE)) {
            HomeStage.plate = plate
            val rows = kinds().mapValues { surfaces(it.value, plate) }
            save(rows, "icon-grid-$plate")
            for ((kind, art) in kinds()) {
                val empty = surfaces(CardArt(null, blank, art.tint, null, art.source), plate)
                for ((where, shown) in rows.getValue(kind)) {
                    val share = visible(shown, empty.getValue(where))
                    if (share < 0.25f) lost += "$plate $where: $kind covers ${(share * 100).toInt()}%"
                }
            }
        }
        assertEquals("art too small or too faint to see", emptyList<String>(), lost)
    }

    @Test
    fun anAdaptiveIconsPictureIsKeptEverywhere() {
        for ((where, shown) in surfaces(kinds().getValue(ADAPTIVE_PICTURE), IconPlate.SOLID)) {
            var orange = 0; var violet = 0
            for (y in 0 until shown.height step 2) for (x in 0 until shown.width step 2) {
                val p = shown.getPixel(x, y)
                if (Color.red(p) > 200 && Color.green(p) in 60..130 && Color.blue(p) < 90) orange++
                if (Color.blue(p) > 170 && Color.red(p) in 110..190 && Color.green(p) < 90) violet++
            }
            assertTrue("$where: orange $orange, violet $violet", orange > 5 && violet > 5)
        }
    }

    @Test
    fun aBannerOfAnotherShapeIsShownWhole() {
        val banner = kinds().getValue(TALL_BANNER).banner!!
        fun white(y: Int) = Color.green(banner.getPixel(banner.width / 2, y)) > 220 && Color.red(banner.getPixel(banner.width / 2, y)) > 220
        assertTrue("the line at its top is gone", (0 until banner.height / 8).any(::white))
        assertTrue("the line at its bottom is gone", (banner.height * 7 / 8 until banner.height).any(::white))
        // Its own green carries on to the card's sides.
        assertEquals(0xFF15803D.toInt(), banner.getPixel(3, banner.height / 2))
    }

    @Test
    fun theTopBarKeepsTheTimeWhereTheLayoutHasNoClock() {
        for (layout in HomeLayout.entries) {
            LauncherPreferences.saveSettings(app, HomeSettings(homeLayout = layout))
            ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
                scenario.onActivity { a ->
                    HomeHarness.waitForApps(a)
                    val field = LauncherActivity::class.java.getDeclaredField("clockColumn").apply { isAccessible = true }
                    val expected = layout != HomeLayout.ROWS && layout != HomeLayout.HIVE
                    assertEquals("$layout", expected, (field.get(a) as View).isShown)
                }
            }
        }
    }

    /** Found by the grid: an icon drawn at its bitmap's size pushed the name off the card. */
    @Test
    fun aCardsNameIsWholeUnderItsIcon() {
        for ((kind, art) in kinds().filter { it.value.banner == null }) {
            val card = AppCard(app, LaunchableApp("com.example.cinder", "com.example.cinder.Main", "Cinder", true, 1L, art), RowKind.FAVOURITES, showName = true)
            shot(card, CARD_W, CARD_H)
            val name = HomeHarness.descendants(card).filterIsInstance<android.widget.TextView>().single { it.text == "Cinder" }
            assertTrue("$kind: the name has ${name.height} of ${name.layout.height} px", name.height >= name.layout.height)
        }
    }

    @Test
    fun aProgrammeCardNeverCutsALineInHalf() {
        val p = StageProgram("Last opened", "Core Line", "Today 5:00 AM", live = false, packageName = "x")
        for (h in 40..140 step 4) {
            val card = ProgramCard(app, p, null)
            shot(card, 420, h)
            for (v in HomeHarness.descendants(card).filter { it !== card && it.visibility == View.VISIBLE }) {
                assertTrue("$h px high: ${(v as android.widget.TextView).text} sits at ${v.top}..${v.bottom}", v.top >= 0 && v.bottom <= h)
            }
        }
    }

    private fun save(rows: Map<String, Map<String, Bitmap>>, name: String) {
        val left = 300; val w = 340; val h = 210
        val sheet = bitmap(left + w * 5, 50 + h * rows.size) { c, p ->
            c.drawColor(GROUND)
            p.color = -1; p.textSize = 24f
            rows.values.first().keys.forEachIndexed { i, n -> c.drawText(n, left + i * w + 10f, 34f, p) }
            rows.entries.forEachIndexed { r, (kind, cells) ->
                c.drawText(kind, 10f, 150f + r * h, p)
                cells.values.forEachIndexed { i, b ->
                    val k = minOf(1f, 320f / b.width, 195f / b.height)
                    val x = left + i * w + 5f; val y = 55f + r * h
                    c.drawBitmap(b, null, RectF(x, y, x + b.width * k, y + b.height * k), Paint(Paint.FILTER_BITMAP_FLAG))
                }
            }
        }
        val dir = File(System.getProperty("launcher.screens.dir") ?: "build/screens").apply { mkdirs() }
        FileOutputStream(File(dir, "$name.png")).use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        const val CARD_W = 314
        const val CARD_H = 176
        const val GROUND = 0xFF1C2733.toInt()
        const val NEAR_BLACK = 0xFF14181D.toInt()
        const val ORANGE = 0xFFFF6A00.toInt()
        const val VIOLET = 0xFF7C3AED.toInt()
        const val BANNER = "banner"
        const val TALL_BANNER = "banner, 3:2"
        const val ADAPTIVE_PICTURE = "adaptive, picture"
    }
}
