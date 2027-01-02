package tv.corebuilds.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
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
import java.io.File

/** A gallery look goes on whole or not at all, and the user's own Home is never lost to one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LookGalleryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val home = context.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE)

    private fun s(v: Any) = JSONObject().put("t", when (v) { is Boolean -> "b"; is Int -> "i"; else -> "s" }).put("v", v)
    private fun settings(vararg p: Pair<String, Any>) = JSONObject().apply { p.forEach { put(it.first, s(it.second)) } }
    private fun look(id: String, vararg p: Pair<String, Any>, wall: String? = null, motion: String? = null) =
        GalleryLook(id, id.uppercase(), "Core Builds", 1, wall, motion, settings(*p))

    private fun wear(look: GalleryLook): String {
        val ready = LookGallery.Ready(look, false, null, null)
        val kept = LookGallery.place(context, ready)
        assertNotNull(kept)
        LookGallery.put(context, ready)
        return kept!!
    }

    private fun wall(text: String) { File(context.filesDir, "wallpaper.jpg").writeText(text); File(context.filesDir, "wallpaper.key").writeText("k") }

    @Before
    fun clean() {
        home.edit().clear().commit()
        context.getSharedPreferences("look_gallery", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, "kept_looks").deleteRecursively()
        listOf("wallpaper.jpg", "wallpaper.key", "motion.mp4", "motion.key").forEach { File(context.filesDir, it).delete() }
    }

    private fun feed(vararg looks: JSONObject) = JSONObject().put("gallery", "core-launcher").put("v", 1).put("looks", JSONArray(looks.toList())).toString()
    private fun entry(id: String) = JSONObject().put("id", id).put("name", "Night\n drive").put("by", "Core Builds").put("settings", settings("theme" to "MINIMAL"))

    @Test
    fun aListKeepsOnlyWholeLooksThisVersionCanWear() {
        val got = LookGallery.parse(feed(entry("good"), entry("../up"), entry("Good"), entry("later").put("needs", 99), entry("empty").put("settings", JSONObject()),
            entry("noname").put("name", " "), entry("good"), entry("wall").put("wallpaper", "https://example.org/x.png")), version = 40)!!
        assertEquals(listOf("good", "wall"), got.map { it.id })
        assertEquals("Night drive", got[0].name)
        // A wallpaper is a name in Core Builds' list, never an address.
        assertNull(got[1].wallpaper)
        listOf(null, "", "no", "[]", "{}", feed(entry("a")).replace("core-launcher", "other")).forEach { assertNull(it, LookGallery.parse(it, 40)) }
    }

    @Test
    fun aLookStartsFromCoresDefaultsAndLeavesWhatIsTheUsers() {
        home.edit().putString("theme", "GOOGLE_TV").putInt("card_opacity", 50).putInt("text_scale", 120).putInt("side_margin", 8).putBoolean("high_contrast", true)
            .putString("favourite_order", "mine").putString("motion_level", "OFF").putInt("wall_slideshow", 15)
            .putString("watch_info", WatchInfo(age = WatchAge.WEEK, startedOnly = true).stored()).commit()
        wear(look("a", "theme" to "MINIMAL", "text_scale" to 90, "side_margin" to 0, "favourite_order" to "theirs", "motion_level" to "FULL",
            "watch_info" to WatchInfo(layout = WatchLayout.CARD).stored(), "home_layout" to "HIVE"))
        val now = LauncherPreferences.readSettings(context)
        assertEquals(LauncherTheme.MINIMAL, now.theme)
        assertEquals(HomeLayout.HIVE, now.homeLayout)
        assertEquals(100, now.cardOpacity)
        assertEquals(120, now.style.textScale)
        assertEquals(8, now.sideMargin)
        assertTrue(now.style.highContrast)
        assertEquals(MotionLevel.OFF, now.style.motion)
        assertEquals(0, now.slideshow)
        assertEquals(WatchInfo(layout = WatchLayout.CARD, age = WatchAge.WEEK, startedOnly = true), now.style.watch)
        assertEquals("mine", home.getString("favourite_order", null))
        // Nothing of the look before stays on under the next.
        wear(look("b", "card_opacity" to 70))
        assertEquals(HomeSettings().theme, LauncherPreferences.readSettings(context).theme)
    }

    @Test
    fun aWidgetWithTheUsersPictureKeepsItsLook() {
        val own = WidgetLook(tint = WidgetTint.PINK)
        val name = (0..99).map { "p$it" }.firstOrNull(WidgetPictures::named) ?: return
        home.edit().putString("widget_looks", WidgetLook.stored(mapOf(WidgetKind.CLOCK to own.copy(picture = name)))).commit()
        wear(look("a", "widget_looks" to WidgetLook.stored(mapOf(WidgetKind.CLOCK to WidgetLook(tint = WidgetTint.RED), WidgetKind.STATS to WidgetLook(tint = WidgetTint.RED)))))
        val looks = LauncherPreferences.readSettings(context).widgetLooks
        assertEquals(name, looks[WidgetKind.CLOCK]?.picture)
        assertEquals(WidgetTint.RED, looks[WidgetKind.STATS]?.tint)
    }

    @Test
    fun theUsersOwnLookComesBackExactlyHoweverManyAreTried() {
        home.edit().putString("theme", "GOOGLE_TV").putInt("text_scale", 110).putString("backdrop", "WALLPAPER").putInt("wall_slideshow", 30).commit()
        wall("mine")
        val before = home.all.toMap()
        repeat(8) { i ->
            wear(look("l$i", "theme" to "MINIMAL", "card_opacity" to 50 + i * 5))
            assertEquals("l$i", LookGallery.worn(context))
            wall("gallery $i")
            context.getSharedPreferences("look_gallery", Context.MODE_PRIVATE).edit().putString("worn_picture", "${WallpaperStore.stamp(context)} null").commit()
        }
        val mine = LookGallery.kept(context).single()
        assertEquals("L0", mine.before)
        assertTrue(LookGallery.pictures(context, mine.id))
        assertTrue(LookGallery.restore(context, mine.id))
        assertEquals(before, home.all.toMap())
        assertEquals("mine", File(context.filesDir, "wallpaper.jpg").readText())
        assertNull(LookGallery.worn(context))
        assertTrue(File(context.filesDir, "kept_looks").listFiles()!!.size <= LookGallery.OWN_MAX + LookGallery.TRIED_MAX)
    }

    @Test
    fun aLookTheUserChangedIsTheirsAndIsKeptToo() {
        home.edit().putString("theme", "GOOGLE_TV").commit()
        wear(look("a", "theme" to "MINIMAL"))
        LauncherPreferences.saveSettings(context, LauncherPreferences.readSettings(context).copy(showRecents = false))
        assertEquals("a setting that is no part of a look leaves it on", "a", LookGallery.worn(context))
        LauncherPreferences.saveSettings(context, LauncherPreferences.readSettings(context).copy(cardOpacity = 60))
        assertNull(LookGallery.worn(context))
        wear(look("b", "theme" to "CLASSIC"))
        assertEquals(listOf("B", "A"), LookGallery.kept(context).map { it.before })
        // Kept once, however often it is put back and left again.
        val first = LookGallery.kept(context).last()
        repeat(3) { LookGallery.pictures(context, first.id); LookGallery.restore(context, first.id); wear(look("b", "theme" to "CLASSIC")) }
        assertEquals(2, LookGallery.kept(context).size)
    }

    @Test
    fun textSizeIsNeverALooksNorUndoneByGoingBack() {
        home.edit().putString("theme", "GOOGLE_TV").putInt("text_scale", 100).commit()
        wear(look("a", "theme" to "MINIMAL"))
        home.edit().putInt("text_scale", 120).commit()
        assertEquals("a", LookGallery.worn(context))
        LookGallery.restore(context, LookGallery.kept(context).single().id)
        assertEquals(120, home.getInt("text_scale", 0))
        assertEquals("GOOGLE_TV", home.getString("theme", null))
    }

    @Test
    fun aPictureThatCannotBePutBackLeavesTheOthersAlone() {
        wall("mine")
        File(context.filesDir, "motion.mp4").writeText("loop")
        val kept = LookGallery.keep(context, "x")!!
        wall("new")
        File(context.filesDir, "motion.mp4").writeText("new loop")
        // Nowhere to write the loop's copy: the wallpaper must not have gone back alone.
        File(context.filesDir, "motion.mp4.kept/in the way").mkdirs()
        assertFalse(LookGallery.pictures(context, kept))
        assertEquals("new", File(context.filesDir, "wallpaper.jpg").readText())
        assertEquals("new loop", File(context.filesDir, "motion.mp4").readText())
    }

    @Test
    fun aPictureThatCannotBeSavedChangesNothing() {
        home.edit().putString("theme", "GOOGLE_TV").commit()
        wall("mine")
        val before = home.all.toMap()
        // Nowhere to write the loop, as on a full TV.
        File(context.filesDir, "motion.tmp").mkdirs()
        assertNull(LookGallery.place(context, LookGallery.Ready(look("a", "theme" to "MINIMAL", motion = "x"), false, null, ByteArray(9))))
        assertEquals(before, home.all.toMap())
        assertEquals("mine", File(context.filesDir, "wallpaper.jpg").readText())
    }

    @Test
    fun aLoopIsAStillWallpaperOnALightTv() {
        val both = look("a", "theme" to "MINIMAL", wall = "w", motion = "m")
        assertEquals("MOTION", LookGallery.dressed(context, both, light = false)["backdrop"])
        assertEquals("WALLPAPER", LookGallery.dressed(context, both, light = true)["backdrop"])
        assertEquals("CORE_BUILDS", LookGallery.dressed(context, look("b", "backdrop" to "WALLPAPER"), light = false)["backdrop"])
        assertFalse(home.contains("backdrop"))
    }
}
