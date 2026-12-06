package tv.corebuilds.launcher

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The TV's own tools are hidden; preinstalled streaming apps and anything you installed are not. */
class SystemAppsTest {
    private val sys = ApplicationInfo.FLAG_SYSTEM

    @Test
    fun theTvsToolsAreUtilities() {
        assertTrue(SystemApps.isUtility("com.mediatek.tv.systemupdater", "System Update", sys))
        assertTrue(SystemApps.isUtility("com.mediatek.trapezoidapp", "Keystone", sys))
        assertTrue(SystemApps.isUtility("com.mediatek.wwtv.mediaplayer", "Media Player", sys))
        assertTrue(SystemApps.isUtility("com.example.ota", "OTA", ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))
    }

    @Test
    fun streamingAppsAndSettingsStay() {
        listOf(
            "com.netflix.ninja" to "Netflix",
            "com.amazon.amazonvideo.livingroom" to "Prime Video",
            "com.google.android.youtube.tvmusic" to "YouTube Music",
            "com.android.vending" to "Google Play Store",
            "com.google.android.play.games" to "Play Games",
            "com.android.tv.settings" to "Settings",
        ).forEach { (pkg, label) -> assertFalse(pkg, SystemApps.isUtility(pkg, label, sys)) }
        // "Rotten Tomatoes" is not "ota"; "Latest" is not "test".
        assertFalse(SystemApps.isUtility("com.flixster.rotten", "Rotten Tomatoes", sys))
        assertFalse(SystemApps.isUtility("com.news.latest", "Latest", sys))
    }

    @Test
    fun appsYouInstalledAreNeverHidden() {
        assertFalse(SystemApps.isUtility("com.mediatek.updater", "Updater", 0))
    }
}
