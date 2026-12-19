package tv.corebuilds.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** An app's own page: its name and opening, kept per app and carried by a backup. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppPageTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun clean() {
        context.getSharedPreferences("card_extras", Context.MODE_PRIVATE).edit().clear().commit()
        AppTweaks.reset()
    }

    @Test fun aNameIsKeptTidiedAndClearedByBlankOrTheAppsOwn() {
        AppTweaks.setName(context, "com.netflix", "  Films \n  night ", "Netflix")
        assertEquals("Films night", AppTweaks.names(context)["com.netflix"])
        AppTweaks.setName(context, "com.netflix", "   ", "Netflix")
        assertNull(AppTweaks.names(context)["com.netflix"])
        AppTweaks.setName(context, "com.netflix", "Netflix", "Netflix")
        assertNull("typing the app's own name is no rename", AppTweaks.names(context)["com.netflix"])
        assertEquals(AppTweaks.NAME_MAX, AppTweaks.cleanName("x".repeat(90)).length)
    }

    @Test fun eachAppKeepsItsOwnOpeningAndNullFollowsLook() {
        AppTweaks.setLaunch(context, "a.one", LaunchStyle.COVER)
        AppTweaks.setLaunch(context, "a.two", LaunchStyle.SLIDE)
        assertEquals(LaunchStyle.COVER, AppTweaks.launch(context, "a.one"))
        assertEquals(LaunchStyle.SLIDE, AppTweaks.launch(context, "a.two"))
        assertNull(AppTweaks.launch(context, "a.three"))
        AppTweaks.setLaunch(context, "a.one", null)
        assertNull("the kept copy is read again after a change", AppTweaks.launch(context, "a.one"))
        assertEquals(LaunchStyle.SLIDE, AppTweaks.launch(context, "a.two"))
    }

    @Test fun anOpeningFromANewerCoreIsIgnored() {
        context.getSharedPreferences("card_extras", Context.MODE_PRIVATE).edit()
            .putString("launch", """{"a.one":"WARP","a.two":"FADE"}""").commit()
        AppTweaks.reset()
        assertNull(AppTweaks.launch(context, "a.one"))
        assertEquals(LaunchStyle.FADE, AppTweaks.launch(context, "a.two"))
    }

    @Test fun aBackupCarriesEachAppsPage() {
        AppTweaks.setName(context, "com.netflix", "Films", "Netflix")
        AppTweaks.setLaunch(context, "com.netflix", LaunchStyle.COVER)
        val saved = LauncherBackup.toJson(context)
        assertTrue(JSONObject(saved).has("card_extras"))
        AppTweaks.setName(context, "com.netflix", "", "Netflix")
        AppTweaks.setLaunch(context, "com.netflix", LaunchStyle.FADE)
        assertTrue(LauncherBackup.restore(context, saved))
        assertEquals("Films", AppTweaks.names(context)["com.netflix"])
        assertEquals(LaunchStyle.COVER, AppTweaks.launch(context, "com.netflix"))
    }

    @Test fun anOldBackupLeavesEachAppsPageAlone() {
        AppTweaks.setLaunch(context, "com.netflix", LaunchStyle.COVER)
        val old = JSONObject(LauncherBackup.toJson(context)).apply { remove("card_extras") }
        assertTrue(LauncherBackup.restore(context, old.toString()))
        assertEquals(LaunchStyle.COVER, AppTweaks.launch(context, "com.netflix"))
    }

    @Test fun homeUsesTheNameAndTheOpening() {
        val src = File("src/main/java/tv/corebuilds/launcher/LauncherActivity.kt").readText()
        assertTrue("the scan passes the names", src.contains("pack, customArt, names)"))
        assertTrue("a rename rescans", src.contains("names.hashCode()"))
        assertTrue("the app's own opening wins over Look's", src.contains("AppTweaks.launch(this, app.packageName) ?: Motion.launch"))
        val catalog = File("src/main/java/tv/corebuilds/launcher/LauncherApps.kt").readText()
        assertTrue(catalog.contains("names[packageName] ?: label"))
    }
}
