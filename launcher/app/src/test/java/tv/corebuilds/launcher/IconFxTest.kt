package tv.corebuilds.launcher

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

/** Customise › Look › Transparent icons: the eight effects, on cards and on the layouts' tiles. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IconFxTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val drawnEffects = IconEffect.entries - IconEffect.SOFT

    @Before
    fun tv() = HomeHarness.prepareTv(HomeHarness.CORE_APPS)

    @After
    fun defaults() {
        IconFx.effect = IconEffect.SOFT
        IconFx.colour = EffectColour.AUTO
        IconFx.strength = EffectStrength.STANDARD
        HomeStage.plate = IconPlate.SOLID
        Palette.use(SurfaceTone.DARK, TextTone.BRIGHT, false, false)
    }

    /** A wide logo that touches all four sides of its picture: the worst case for a glow. */
    private fun edgeToEdge() = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888).apply {
        val c = Canvas(this)
        c.drawOval(0f, 0f, 100f, 180f, Paint().apply { color = 0xFFE50914.toInt() })
        c.drawOval(220f, 0f, 320f, 180f, Paint().apply { color = 0xFF7A0008.toInt() })
    }

    private fun app(art: CardArt, pkg: String = "com.example.tv") = LaunchableApp(pkg, "$pkg.Main", "Example", true, 7L, art)

    private fun art(b: Bitmap, icon: Boolean = false, source: ArtSource = ArtSource.PACK, tint: Int = 0xFFE50914.toInt()) =
        CardArt(if (icon) null else b, if (icon) b else null, tint, null, source)

    private fun lay(v: View, w: Int, h: Int) {
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
    }

    /** [v] as it looks at rest or, with [focused], once focus has settled. */
    private fun drawn(v: View, w: Int, h: Int, focused: Boolean): Bitmap {
        val root = FrameLayout(context).apply { addView(v, w, h) }
        lay(root, w, h)
        // Icons take their size from the card's in a posted pass.
        HomeHarness.idle(); lay(root, w, h)
        fun fx(x: View): IconFxView? = x as? IconFxView ?: (x as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { fx(g.getChildAt(it)) } }
        if (focused) { if (v is AppCard) fx(v)!!.focus = 1f else { v.isFocusableInTouchMode = true; v.requestFocus() } }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
    }

    private fun pixels(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }

    @Test
    fun noEffectIsCutOffAtTheCardsEdge() {
        // Projectivy's glow ended in a straight line where the row or card stopped.
        for (strength in EffectStrength.entries) for (e in drawnEffects) for (icon in listOf(false, true)) {
            IconFx.effect = e; IconFx.strength = strength
            val b = drawn(AppCard(context, app(art(edgeToEdge(), icon)), RowKind.FAVOURITES), 320, 180, focused = true)
            var worst = 0
            for (x in 0 until 320) worst = maxOf(worst, b.getPixel(x, 0) ushr 24, b.getPixel(x, 179) ushr 24)
            for (y in 0 until 180) worst = maxOf(worst, b.getPixel(0, y) ushr 24, b.getPixel(319, y) ushr 24)
            assertTrue("$e $strength icon=$icon reaches the edge at alpha $worst", worst <= 20)
            assertTrue("$e draws", pixels(b).any { (it ushr 24) > 100 })
        }
    }

    @Test
    fun focusShowsInEveryEffectOnEverySurface() {
        for (e in drawnEffects) {
            IconFx.effect = e
            val a = art(edgeToEdge())
            val source = StageSource("app:example", "Example", a)
            val surfaces = listOf<Pair<String, () -> View>>(
                "card" to { AppCard(context, app(a), RowKind.FAVOURITES) },
                "bus" to { SourceTile(context, source, 1, banner = true) },
                "tile" to { SourceTile(context, source, 1) },
                "cell" to { HexCell(context, source, null) },
            )
            for ((name, make) in surfaces) {
                val rest = pixels(drawn(make(), 240, 160, false))
                val focus = pixels(drawn(make(), 240, 160, true))
                assertTrue("$e on $name", rest.indices.count { i -> (0..24 step 8).any { s -> abs(((rest[i] ushr s) and 0xFF) - ((focus[i] ushr s) and 0xFF)) > 24 } } > 300)
            }
        }
    }

    @Test
    fun everyCopyOfAnAppIsDrawnTheSameAndEachAppKeepsItsOwnColour() {
        IconFx.effect = IconEffect.NEON
        val red = art(edgeToEdge())
        val one = drawn(AppCard(context, app(red), RowKind.FAVOURITES), 320, 180, false)
        // The same shape in green, drawn between the two copies: nothing of it may stick to the red one.
        val other = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888).apply { Canvas(this).drawOval(0f, 0f, 100f, 180f, Paint().apply { color = 0xFF1ED760.toInt() }) }
        val green = drawn(AppCard(context, app(art(other), "com.other"), RowKind.FAVOURITES), 320, 180, false)
        val two = drawn(AppCard(context, app(red), RowKind.ALL_APPS), 320, 180, false)
        assertTrue(one.sameAs(two))
        assertFalse(one.sameAs(green))
    }

    @Test
    fun effectsReachEveryAppOnlyWhereNoPlateIsDrawn() {
        val own = art(edgeToEdge(), icon = true, source = ArtSource.APP)
        val picture = art(Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF2893D3.toInt()) }, source = ArtSource.APP)
        for (e in IconEffect.entries) for (plate in IconPlate.entries) {
            IconFx.effect = e
            val bare = plate == IconPlate.NONE || plate == IconPlate.LOGO
            assertEquals("$e $plate", bare && e != IconEffect.SOFT, IconFx.floats(own, plate))
            assertFalse("a picture is never treated as a logo", IconFx.floats(picture, plate))
            assertTrue(IconFx.floats(art(edgeToEdge()), plate))
        }
    }

    @Test
    fun boldFocusKeepsItsOutlineOnTransparentIcons() {
        for (e in IconEffect.entries) {
            IconFx.effect = e
            assertFalse(AppCard(context, app(art(edgeToEdge())), RowKind.FAVOURITES).showsRing)
        }
        Palette.use(SurfaceTone.DARK, TextTone.BRIGHT, false, true)
        for (e in IconEffect.entries) {
            IconFx.effect = e
            assertTrue(e.name, AppCard(context, app(art(edgeToEdge())), RowKind.FAVOURITES).showsRing)
        }
    }

    @Test
    fun oneColourKeepsALogosOwnLightAndDark() {
        // YouTube's shape: a white triangle in a red badge. One flat colour would lose the triangle.
        IconFx.effect = IconEffect.ONE_COLOUR
        val badge = Bitmap.createBitmap(200, 140, Bitmap.Config.ARGB_8888).apply {
            val c = Canvas(this)
            c.drawOval(0f, 0f, 200f, 140f, Paint().apply { color = 0xFFFF0000.toInt() })
            c.drawRect(80f, 50f, 120f, 90f, Paint().apply { color = -1 })
        }
        val b = drawn(AppCard(context, app(art(badge)), RowKind.FAVOURITES), 320, 180, false)
        assertTrue(Palette.contrast(b.getPixel(160, 90), b.getPixel(110, 90)) > 1.5)
    }

    @Test
    fun anAppsColourIsItsMarksNotItsLetterings() {
        val b = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888).apply {
            val c = Canvas(this)
            c.drawRect(20f, 60f, 80f, 120f, Paint().apply { color = 0xFFE50914.toInt() })
            c.drawRect(100f, 60f, 300f, 120f, Paint().apply { color = 0xFFF0F0F0.toInt() })
        }
        assertEquals(0xFFE50914.toInt(), ArtBounds.of(b).vivid)
        assertEquals(null, ArtBounds.of(Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }).vivid)
    }

    @Test
    fun aLogoMovesOnlyAsFarAsItsEffectNeeds() {
        IconFx.effect = IconEffect.NEON
        val out = RectF()
        IconFx.fit(RectF(100f, 60f, 200f, 100f), RectF(0f, 0f, 320f, 180f), out)
        assertEquals(RectF(100f, 60f, 200f, 100f), out)
        IconFx.fit(RectF(0f, 0f, 320f, 180f), RectF(0f, 0f, 320f, 180f), out)
        assertTrue("$out", out.left > 5 && out.top > 5 && out.right < 315 && out.bottom < 175)
        assertEquals("keeps its shape", 320f / 180f, out.width() / out.height(), 0.01f)
    }

    @Test
    fun distanceIsExact() {
        val w = 23; val h = 17
        val set = BooleanArray(w * h).also { it[3 * w + 4] = true; it[12 * w + 20] = true; it[16 * w] = true }
        val d = IconFx.distance(set, w, h)
        for (y in 0 until h) for (x in 0 until w) {
            val want = set.indices.filter { set[it] }.minOf { hypot((it % w - x).toFloat(), (it / w - y).toFloat()) }
            assertEquals("$x,$y", want, d[y * w + x], 0.01f)
        }
    }

    @Test
    fun theChoiceIsStoredAndSharedWithALook() {
        val style = StyleSettings(iconEffect = IconEffect.GLASS, effectColour = EffectColour.APP, effectStrength = EffectStrength.STRONG)
        LauncherPreferences.saveSettings(context, HomeSettings(style = style))
        val back = LauncherPreferences.readSettings(context).style
        assertEquals(style.copy(rows = back.rows), back)
        for (k in listOf("icon_effect", "icon_effect_colour", "icon_effect_strength")) {
            assertTrue(k, context.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE).contains(k) && LookShare.isLookKey(k))
        }
    }

    /** build/fx-sheet.png: the eight effects as Core draws them, from the icon pack's own art; the middle one of each three is focused. */
    @Test
    fun sheet() {
        val res = File("../../app/src/main/res/drawable-nodpi")
        val names = listOf("spotify_banner", "netflix_banner", "youtube_banner", "plex", "disneyplus_banner", "kodi")
        val spec = ArtSpec(320, 180, 104, "")
        val arts = names.map { n ->
            val d = BitmapDrawable(context.resources, BitmapFactory.decodeFile(File(res, "$n.webp").path))
            CardArtFactory.create(spec, d, { null }, { error("none") })
        }
        val sheet = Bitmap.createBitmap(1980, 8 * 200 + 20, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet)
        c.drawRect(0f, 0f, 1980f, 1620f, Paint().apply { shader = LinearGradient(0f, 0f, 1980f, 1620f, intArrayOf(0xFF20406E.toInt(), 0xFF101820.toInt(), 0xFF6A3050.toInt()), null, Shader.TileMode.CLAMP) })
        IconEffect.entries.forEachIndexed { row, e ->
            IconFx.effect = e
            arts.forEachIndexed { i, a ->
                val focused = i % 3 == 1 && e != IconEffect.SOFT
                c.drawBitmap(drawn(AppCard(context, app(a, "app.$i"), RowKind.FAVOURITES), 320, 180, focused), 10f + i * 328, 10f + row * 200, null)
            }
        }
        File("build/fx-sheet.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
