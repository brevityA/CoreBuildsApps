package tv.corebuilds.launcher

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 0.7.0: five looks with their own cards, a card shape any look can wear, and the dashboard for new installs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Looks070Test {
    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Before
    fun tv() = HomeHarness.prepareTv()

    @Test
    fun everyLookHasItsOwnCardsAndFocus() {
        val looks = LauncherTheme.entries.map { Look.of(it) }
        assertEquals("each look marks focus its own way", looks.size, looks.map { it.focus }.toSet().size)
        assertEquals(CardShape.HEX_CUT, Look.of(LauncherTheme.CORE).shape)
        assertEquals(CardShape.ROUNDED, Look.of(LauncherTheme.CLASSIC).shape)
        assertEquals(CardShape.SHARP, Look.of(LauncherTheme.GOOGLE_TV).shape)
        assertEquals(CardShape.GLASS, Look.of(LauncherTheme.APPLE_TV).shape)
        assertEquals(CardShape.NONE, Look.of(LauncherTheme.MINIMAL).shape)
        // Only Core Signal swaps the headline for the rail and draws the diamonds; only Line drops banners.
        assertEquals(listOf(LauncherTheme.CORE), LauncherTheme.entries.filter { Look.of(it).rail })
        assertEquals(listOf(LauncherTheme.CORE), LauncherTheme.entries.filter { Look.of(it).diamonds })
        assertEquals(listOf(LauncherTheme.MINIMAL), LauncherTheme.entries.filter { Look.of(it).icons })
        // Core Signal is still the default, and stored names did not move: an old "CORE" is the new default.
        assertEquals(LauncherTheme.CORE, HomeSettings().theme)
        assertEquals(listOf("CORE", "GOOGLE_TV", "APPLE_TV", "MINIMAL", "CLASSIC"), LauncherTheme.entries.map { it.name })
    }

    @Test
    fun cardShapeOverridesTheLookAndIsKept() {
        val signal = Look.of(LauncherTheme.CORE)
        assertEquals(signal, signal.withShape(CardShape.LOOK))
        val rounded = signal.withShape(CardShape.ROUNDED)
        assertEquals(CardShape.ROUNDED, rounded.shape)
        assertEquals(CardShape.ROUNDED.radiusDp, rounded.radiusDp)
        assertFalse(rounded.cut)
        // The rest of the look stays: Signal's rail and focus survive a different card shape.
        assertTrue(rounded.rail)
        assertEquals(signal.focus, rounded.focus)

        val styled = HomeSettings(style = StyleSettings(cardShape = CardShape.GLASS))
        LauncherPreferences.saveSettings(context, styled)
        assertEquals(CardShape.GLASS, LauncherPreferences.readSettings(context).style.cardShape)
        // Reset this page (Look) puts the shape back to the look's own.
        assertEquals(CardShape.LOOK, SettingsGroup.LOOK.reset(LauncherPreferences.readSettings(context)).style.cardShape)
    }

    @Test
    fun theDashboardIsOnForNewInstallsOnly() {
        assertTrue(HomeSettings().showWidgets)
        // An install that stored it off (every install before 0.7.0 wrote the whole set) keeps it off.
        LauncherPreferences.saveSettings(context, HomeSettings(showWidgets = false))
        assertFalse(LauncherPreferences.readSettings(context).showWidgets)
    }

    /** Found on the emulator: Core Classic kept Line's icons, because new art never redrew the cards. */
    @Test
    fun newArtFromALookChangeRedrawsTheCard() {
        val art = CardArt(null, null, android.graphics.Color.DKGRAY, null, ArtSource.APP)
        fun app(spec: ArtSpec) = LaunchableApp("com.example.tv", "com.example.tv.Main", "Example", true, 7L, art,
            artCacheKey = "com.example.tv/Main:7:true:$spec:null:null")
        val banners = app(ArtSpec(320, 180, 72, "app", 16f))
        val icons = app(ArtSpec(320, 180, 72, "app", 16f, iconsOnly = true))
        assertFalse(banners.renderKey == icons.renderKey)
        assertEquals(banners.renderKey, app(ArtSpec(320, 180, 72, "app", 16f)).renderKey)
    }

    @Test
    fun lineDrawsIconsWhereOtherLooksDrawBanners() {
        val banner = BitmapDrawable(context.resources, Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888))
        val icon = BitmapDrawable(context.resources, Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888))
        val spec = ArtSpec(320, 180, 76, source = "app")
        val usual = CardArtFactory.create(spec, null, { banner }, { icon })
        assertNotNull(usual.banner)
        val line = CardArtFactory.create(spec.copy(iconsOnly = true), null, { banner }, { icon })
        assertNull(line.banner)
        assertNotNull(line.icon)
        // A pack's banner steps aside too, but art the user picked for the app stays what they chose.
        assertNull(CardArtFactory.create(spec.copy(iconsOnly = true), banner, { null }, { icon }, ArtSource.PACK).banner)
        assertNotNull(CardArtFactory.create(spec.copy(iconsOnly = true), banner, { null }, { icon }, ArtSource.CUSTOM).banner)
    }

    @Test
    fun coreSignalShowsTheRailWhereTheHeadlineWas() {
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                // The apps load on their own thread: until they are in, focus waits on a top bar button.
                HomeHarness.waitForApps(activity)
                val root = activity.window.decorView
                val texts = HomeHarness.descendants(root).filterIsInstance<TextView>().filter { it.isShown }.toList()
                val big = activity.resources.displayMetrics.scaledDensity * 28
                // No large name over the rows: the rail carries the focused app's name instead.
                assertTrue("large headline shown: ${texts.filter { it.textSize >= big }.map { it.text }}", texts.none { it.textSize >= big && it.text.any { c -> c.isLetter() } })
                val focused = root.findFocus()
                assertTrue("a card has focus, not $focused", focused is AppCard)
                val label = (focused as AppCard).app.label
                assertTrue("the rail names $label", texts.any { it.isAllCaps && it.text.toString() == label })
            }
        }
    }
}
