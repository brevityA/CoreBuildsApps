package tv.corebuilds.launcher

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What turns another project's GitHub release into "update this app". */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppUpdateRulesTest {
    private val smartTube = AppUpdateRules.sourceFor("org.smarttube.stable")!!
    private val jellyfin = AppUpdateRules.sourceFor("org.jellyfin.androidtv")!!

    @Test
    fun versionsCompareByTheirNumbers() {
        assertTrue(AppUpdateRules.isNewer("32.80s", "32.70s"))
        assertTrue(AppUpdateRules.isNewer("v0.20.2", "0.20.1"))
        assertTrue(AppUpdateRules.isNewer("v12.2", "12.1.3"))
        assertFalse(AppUpdateRules.isNewer("v0.20.2", "0.20.2"))
        assertFalse(AppUpdateRules.isNewer("32.80s", "32.80"))
        // Older, or nothing readable: never offered.
        assertFalse(AppUpdateRules.isNewer("v0.19.9", "0.20.0"))
        assertFalse(AppUpdateRules.isNewer("nightly", "1.0"))
        assertFalse(AppUpdateRules.isNewer("2.0", "?"))
    }

    @Test
    fun theTvsCpuBuildIsPicked() {
        val names = listOf(
            "SmartTube_stable_32.80_arm64-v8a.apk", "SmartTube_stable_32.80_armeabi-v7a.apk",
            "SmartTube_stable_32.80_universal.apk", "SmartTube_stable_32.80_x86.apk",
        )
        assertEquals("SmartTube_stable_32.80_armeabi-v7a.apk", AppUpdateRules.pickAsset(names, smartTube, listOf("armeabi-v7a", "armeabi")))
        assertEquals("SmartTube_stable_32.80_arm64-v8a.apk", AppUpdateRules.pickAsset(names, smartTube, listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals("SmartTube_stable_32.80_universal.apk", AppUpdateRules.pickAsset(names, smartTube, listOf("riscv64")))
        // Jellyfin ships a debug build beside the release: only the release matches.
        assertEquals("jellyfin-androidtv-v0.20.2-release.apk",
            AppUpdateRules.pickAsset(listOf("jellyfin-androidtv-v0.20.2-debug.apk", "jellyfin-androidtv-v0.20.2-release.apk"), jellyfin, listOf("arm64-v8a")))
    }

    @Test
    fun onlyTheSourcesOwnReleaseAssetsDownload() {
        assertTrue(AppUpdateRules.isAssetOf("yuliskov/SmartTube", "https://github.com/yuliskov/SmartTube/releases/download/32.80s/SmartTube_stable_32.80_universal.apk"))
        assertFalse(AppUpdateRules.isAssetOf("yuliskov/SmartTube", "https://github.com/someone/SmartTube/releases/download/32.80s/SmartTube_stable_32.80_universal.apk"))
        assertFalse(AppUpdateRules.isAssetOf("yuliskov/SmartTube", "http://github.com/yuliskov/SmartTube/releases/download/32.80s/x.apk"))
        assertFalse(AppUpdateRules.isAssetOf("yuliskov/SmartTube", "https://example.com/yuliskov/SmartTube/releases/download/x.apk"))
    }

    private fun release(tag: String, url: String, prerelease: Boolean = false) = JSONObject()
        .put("tag_name", tag).put("prerelease", prerelease)
        .put("assets", JSONArray().put(JSONObject().put("name", url.substringAfterLast('/')).put("browser_download_url", url).put("size", 1000)))

    @Test
    fun aReleaseNamesItsTagAndAsset() {
        val url = "https://github.com/jellyfin/jellyfin-androidtv/releases/download/v0.20.2/jellyfin-androidtv-v0.20.2-release.apk"
        val r = AppUpdateRules.parseRelease(release("v0.20.2", url), jellyfin, listOf("arm64-v8a"))!!
        assertEquals("v0.20.2", r.tag)
        assertEquals(url, r.apkUrl)
        // A pre-release, or an asset that points at another repository, is not an update.
        assertNull(AppUpdateRules.parseRelease(release("v0.21.0-rc1", url, prerelease = true), jellyfin, listOf("arm64-v8a")))
        assertNull(AppUpdateRules.parseRelease(
            release("v0.20.2", "https://github.com/evil/jellyfin-androidtv/releases/download/v0.20.2/jellyfin-androidtv-v0.20.2-release.apk"), jellyfin, listOf("arm64-v8a")))
    }

    @Test
    fun catalogRepositoriesAreDistinctAndOnGithub() {
        assertEquals(AppUpdateRules.CATALOG.size, AppUpdateRules.CATALOG.map { it.packageName }.toSet().size)
        AppUpdateRules.CATALOG.forEach { assertTrue(it.repo.matches(Regex("""^[\w.-]+/[\w.-]+$"""))) }
    }
}
