package tv.corebuilds.launcher

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.util.Xml
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.StringReader

/** The saved layout and the icon-pack contract, without a screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ModelTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = context.getSharedPreferences("launcher_private_preferences", Context.MODE_PRIVATE)

    @Test
    fun firstRunSeedsTheInstalledCoreBuildsApps() {
        val state = LauncherPreferences.snapshot(context, listOf("org.example.a", "tv.corebuilds.eq", "tv.corebuilds.iconpack"))
        assertEquals(listOf("tv.corebuilds.iconpack", "tv.corebuilds.eq"), state.favourites)
    }

    @Test
    fun theGooglePlayIconPackIsCoreBuildsBannersToo() {
        // An owner's Google TV (Android 11) had only the Play build, tv.corebuilds.iconpack.play,
        // and its glyphs companion: 0.2 seeded no icon pack and showed app art by default.
        val installed = listOf("tv.corebuilds.iconpack.play", "tv.corebuilds.iconpack.glyphs", "tv.corebuilds.eq")
        assertEquals(listOf("tv.corebuilds.iconpack.play", "tv.corebuilds.eq"), LauncherPreferences.snapshot(context, installed).favourites)
        val packs = listOf(
            IconPackInfo("org.example.pack", "A pack"),
            IconPackInfo("tv.corebuilds.iconpack.glyphs", "Core Builds Glyphs"),
            IconPackInfo("tv.corebuilds.iconpack.play", "Core Builds Icon Pack"),
        )
        assertEquals("tv.corebuilds.iconpack.play", IconPacks.resolve(ArtworkChoice.Automatic, packs)?.packageName)
        // With both builds installed, the sideload one is the default, and a TV gets one seeded card.
        val both = packs + IconPackInfo("tv.corebuilds.iconpack", "Core Builds Icon Pack")
        assertEquals("tv.corebuilds.iconpack", IconPacks.resolve(ArtworkChoice.Automatic, both)?.packageName)
        LauncherPreferences.reset(context)
        assertEquals(listOf("tv.corebuilds.iconpack"),
            LauncherPreferences.snapshot(context, listOf("tv.corebuilds.iconpack.play", "tv.corebuilds.iconpack")).favourites)
    }

    @Test
    fun anIconsOnlyLookDrawsCoreBuildsGlyphsInsteadOfBanners() {
        val banners = IconPackInfo("tv.corebuilds.iconpack", "Core Builds Icon Pack")
        val glyphs = IconPackInfo("tv.corebuilds.iconpack.glyphs", "Core Builds Glyphs")
        val other = IconPackInfo("com.example.pack", "Another pack")
        // Line can't show banners: the glyphs companion stands in for the banner pack.
        assertEquals(glyphs, IconPacks.forLook(banners, listOf(banners, glyphs), iconsOnly = true))
        // Every other look keeps the banners, and without the companion Line keeps them (apps show their own icons).
        assertEquals(banners, IconPacks.forLook(banners, listOf(banners, glyphs), iconsOnly = false))
        assertEquals(banners, IconPacks.forLook(banners, listOf(banners), iconsOnly = true))
        // Another pack, or app artwork, is never swapped.
        assertEquals(other, IconPacks.forLook(other, listOf(banners, glyphs, other), iconsOnly = true))
        assertEquals(null, IconPacks.forLook(null, listOf(banners, glyphs), iconsOnly = true))
    }

    @Test
    fun a01FavouriteSetMigratesInTheOrder01ShowedItAndKeepsUninstalledOnes() {
        prefs.edit().putStringSet("pinned_packages", setOf("z.app", "b.app", "gone.app")).commit()
        val installed = listOf("b.app", "m.app", "z.app") // A-Z by label
        assertEquals(listOf("b.app", "z.app"), LauncherPreferences.snapshot(context, installed).favourites)
        assertFalse(prefs.contains("pinned_packages"))
        // The uninstalled favourite is remembered and comes back when reinstalled.
        assertEquals(listOf("b.app", "z.app", "gone.app"), LauncherPreferences.snapshot(context, installed + "gone.app").favourites)
    }

    @Test
    fun reorderingKeepsAnUninstalledFavouritesSlot() {
        val installed = listOf("a", "b", "c")
        LauncherPreferences.setFavourite(context, "a", true, installed)
        LauncherPreferences.setFavourite(context, "gone", true, installed + "gone")
        LauncherPreferences.setFavourite(context, "b", true, installed)
        LauncherPreferences.setFavourite(context, "c", true, installed)
        LauncherPreferences.reorderFavourites(context, listOf("c", "a", "b"), installed)
        assertEquals(listOf("c", "a", "b"), LauncherPreferences.snapshot(context, installed).favourites)
        assertEquals(listOf("c", "gone", "a", "b"), LauncherPreferences.snapshot(context, installed + "gone").favourites)
    }

    @Test
    fun recentsAreFiveLaunchableAppsNewestFirstWithoutFavouritesOrHiddenApps() {
        val installed = (1..8).map { "app$it" }
        installed.forEach { LauncherPreferences.recordLaunch(context, it) }
        LauncherPreferences.setFavourite(context, "app8", true, installed)
        LauncherPreferences.setHidden(context, "app7", true)
        assertEquals(listOf("app6", "app5", "app4"), LauncherPreferences.snapshot(context, installed).recents)
        LauncherPreferences.recordLaunch(context, "app5")
        assertEquals(listOf("app5", "app6", "app4"), LauncherPreferences.snapshot(context, installed).recents)
    }

    @Test
    fun theSwitchersHistoryKeepsFavouritesAndHiddenAppsTheRecentRowLeavesOut() {
        // A fresh install: the first apps opened are the ones just made favourites.
        val installed = listOf("fav1", "fav2", "other")
        installed.forEach { LauncherPreferences.setFavourite(context, it, it.startsWith("fav"), installed) }
        LauncherPreferences.recordLaunch(context, "fav1")
        LauncherPreferences.recordLaunch(context, "fav2")
        assertEquals(emptyList<String>(), LauncherPreferences.snapshot(context, installed).recents)
        assertEquals(listOf("fav2", "fav1"), LauncherPreferences.launchHistory(context))
        LauncherPreferences.setHidden(context, "other", true)
        LauncherPreferences.recordLaunch(context, "other")
        assertEquals(listOf("other", "fav2", "fav1"), LauncherPreferences.launchHistory(context))
    }

    @Test
    fun settingsRoundTripAndResetGoesBackToFirstRun() {
        val changed = HomeSettings(ArtworkChoice.IconPack("pack.x"), Backdrop.VOID, Dim.STRONG, CardSize.COMPACT, showRecents = false, showClock = false)
        LauncherPreferences.saveSettings(context, changed)
        assertEquals(changed, LauncherPreferences.readSettings(context))
        LauncherPreferences.reset(context)
        assertEquals(HomeSettings(), LauncherPreferences.readSettings(context))
    }

    @Test
    fun appfilterMapsComponentsAndFallsBackByPackage() {
        val xml = """
            <resources>
              <iconback img1="back"/>
              <item component="ComponentInfo{org.example.atlas/.TvMain}" drawable="atlas_banner"/>
              <item component="ComponentInfo{org.example.atlas/org.example.atlas.Main}" drawable="atlas_phone"/>
              <item component="ComponentInfo{org.example.beacon/org.example.beacon.Main}" drawable="beacon_banner"/>
              <item component=":LAUNCHER_ACTION_APP_DRAWER" drawable="drawer"/>
              <item component="ComponentInfo{broken}" drawable="nothing"/>
            </resources>
        """.trimIndent()
        val parser = Xml.newPullParser().apply { setInput(StringReader(xml)) }
        val (byComponent, byPackage) = IconPacks.parse(parser)
        assertEquals("atlas_banner", byComponent["org.example.atlas/org.example.atlas.TvMain"])
        assertEquals(3, byComponent.size)
        assertEquals("beacon_banner", byPackage["org.example.beacon"])
        val loaded = mutableListOf<String>()
        val pack = IconPack("pack", byComponent, byPackage) { name -> loaded += name; ColorDrawable(Color.RED) }
        assertNotNull(pack.drawableFor("org.example.atlas", "org.example.atlas.TvMain"))
        // A TV entry the pack does not list falls back to the package's first mapping.
        assertNotNull(pack.drawableFor("org.example.beacon", "org.example.beacon.TvMain"))
        assertNull(pack.drawableFor("org.example.unknown", "org.example.unknown.Main"))
        assertEquals(listOf("atlas_banner", "beacon_banner"), loaded)
    }

    @Test
    fun customArtRoundTripsAndAnIconBrowserResultIsUnderstood() {
        assertEquals(CustomArt.PackResource("tv.corebuilds.iconpack", "atlas_banner"), CustomArt.parse("res|tv.corebuilds.iconpack|atlas_banner"))
        assertEquals(CustomArt.Image("a.png"), CustomArt.parse(CustomArt.Image("a.png").stored()))
        assertNull(CustomArt.parse("file|../escape.png"))
        assertNull(CustomArt.parse("nonsense"))

        assertNull(LauncherPreferences.setCustomArt(context, "org.example.atlas", CustomArt.PackResource("p", "x")))
        assertEquals(CustomArt.PackResource("p", "x"), LauncherPreferences.setCustomArt(context, "org.example.atlas", CustomArt.Image("a.png")))
        assertEquals(mapOf("org.example.atlas" to CustomArt.Image("a.png")), LauncherPreferences.snapshot(context, listOf("org.example.atlas")).customArt)

        // The Core Builds pack answers ACTION_PICK_ICON with a resource reference...
        val reference = android.content.Intent().putExtra(
            android.content.Intent.EXTRA_SHORTCUT_ICON_RESOURCE,
            android.content.Intent.ShortcutIconResource().apply {
                packageName = "tv.corebuilds.iconpack"
                resourceName = "tv.corebuilds.iconpack:drawable/atlas_banner"
            },
        )
        assertEquals(CustomArt.PackResource("tv.corebuilds.iconpack", "atlas_banner"),
            CustomArtStore.fromPickResult(context, reference, "org.example.atlas"))
        // ...and a pack that only sends a bitmap gets it saved here.
        val bitmapOnly = android.content.Intent().putExtra("icon", Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888))
        val saved = CustomArtStore.fromPickResult(context, bitmapOnly, "org.example.atlas") as CustomArt.Image
        assertNotNull(CustomArtStore.load(context, saved))
        CustomArtStore.discard(context, saved)
        assertNull(CustomArtStore.load(context, saved))
        assertNull(CustomArtStore.fromPickResult(context, android.content.Intent(), "org.example.atlas"))
    }

    @Test
    fun appfilterListsEveryDrawableAPackMapsToAnApp() {
        val xml = """
            <resources>
              <item component="ComponentInfo{org.example.atlas/.TvMain}" drawable="atlas_banner"/>
              <item component="ComponentInfo{org.example.atlas/.Main}" drawable="atlas_glyph"/>
              <item component="ComponentInfo{org.example.atlas/.Other}" drawable="atlas_banner"/>
            </resources>
        """.trimIndent()
        val filter = IconPacks.parse(Xml.newPullParser().apply { setInput(StringReader(xml)) })
        assertEquals(listOf("atlas_banner", "atlas_glyph"), filter.allByPackage["org.example.atlas"])
    }

    @Test
    fun wideArtFillsTheCardAndSquareArtSitsOnATintedPlate() {
        val spec = ArtSpec(320, 180, 76, "test")
        val wide = BitmapDrawable(context.resources, Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) })
        val square = BitmapDrawable(context.resources, Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) })
        val fromPackBanner = CardArtFactory.create(spec, wide, { null }, { square })
        assertNotNull(fromPackBanner.banner)
        assertEquals(320, fromPackBanner.banner!!.width)
        assertNotNull(fromPackBanner.backdrop)
        assertEquals(ArtSource.PACK, fromPackBanner.source)
        val fromPackGlyph = CardArtFactory.create(spec, square, { wide }, { square })
        assertNull(fromPackGlyph.banner)
        assertEquals(76, fromPackGlyph.icon!!.width)
        assertEquals(Color.GREEN, fromPackGlyph.tint)
        val ownBanner = CardArtFactory.create(spec, null, { wide }, { square })
        assertEquals(ArtSource.APP, ownBanner.source)
        assertNotNull(ownBanner.banner)
    }
}
