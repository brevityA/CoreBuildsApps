package tv.corebuilds.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What turns a JSON file on the internet into "install this". */
class UpdateRulesTest {
    @Test
    fun onlyTheGithubBetaTakesUpdates() {
        assertTrue(UpdateRules.channelFor("tv.corebuilds.launcher.prototype.beta"))
        // Signed on the machine that built them: Android would refuse the update.
        assertFalse(UpdateRules.channelFor("tv.corebuilds.launcher.prototype.xgimi"))
        assertFalse(UpdateRules.channelFor("tv.corebuilds.launcher.prototype"))
    }

    @Test
    fun feedAndApkComeOnlyFromTheSuiteRepository() {
        assertTrue(UpdateRules.isApprovedManifestUrl(UpdateRules.FEED_URL))
        assertTrue(UpdateRules.isApprovedManifestUrl(UpdateRules.TEST_FEED_URL))
        // Only a test build leaves the feed everyone reads.
        assertEquals(UpdateRules.TEST_FEED_URL, UpdateRules.feedFor("0.14.1-test1-beta"))
        assertEquals(UpdateRules.FEED_URL, UpdateRules.feedFor("0.14.0-beta"))
        // A test goes only to someone on a test who asked for more; a full release goes to everyone.
        assertFalse(UpdateRules.mayOffer("0.16.0-test2", "0.16.0-test1-beta", wantsTests = false))
        assertTrue(UpdateRules.mayOffer("0.16.0-test2", "0.16.0-test1-beta", wantsTests = true))
        assertFalse(UpdateRules.mayOffer("0.16.0-test2", "0.15.1-beta", wantsTests = true))
        assertTrue(UpdateRules.mayOffer("0.16.0", "0.16.0-test1-beta", wantsTests = false))
        assertFalse(UpdateRules.isApprovedManifestUrl("https://raw.githubusercontent.com/someone/else/main/launcher-version.json"))
        assertFalse(UpdateRules.isApprovedManifestUrl("http://raw.githubusercontent.com/brevityA/CoreBuildsApps/main/x.json"))
        assertTrue(UpdateRules.isApprovedApkUrl("https://github.com/brevityA/CoreBuildsApps/releases/download/launcher/core-builds-launcher.apk"))
        assertFalse(UpdateRules.isApprovedApkUrl("https://example.com/core-builds-launcher.apk"))
        assertFalse(UpdateRules.isApprovedApkUrl("https://github.com/brevityA/CoreBuildsApps/raw/main/launcher.apk"))
    }

    @Test
    fun onlyAStrictlyNewerBuildIsOffered() {
        assertTrue(UpdateRules.isNewer(6, 5))
        assertFalse(UpdateRules.isNewer(5, 5))
        assertFalse(UpdateRules.isNewer(4, 5))
        assertTrue(UpdateRules.isSha256("a".repeat(64)))
        assertFalse(UpdateRules.isSha256("a".repeat(63)))
    }

    @Test
    fun aBuildThisAndroidCannotInstallIsHeldBack() {
        assertTrue(UpdateRules.runsHere(28, 28))
        assertFalse(UpdateRules.runsHere(30, 28))
        // Feeds from before the field are not held back.
        assertTrue(UpdateRules.runsHere(0, 28))
        assertEquals(listOf("7", "8", "9", "10", "11", "12", "12", "13", "14", "15", "16", "17"),
            listOf(24, 26, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37).map { UpdateRules.androidName(it) })
    }

    @Test
    fun quietChecksRunAtMostTwiceADay() {
        val now = 1_000_000_000_000L
        assertTrue(UpdateRules.quietCheckDue(0L, now))
        assertFalse(UpdateRules.quietCheckDue(now - 3_600_000L, now))
        assertTrue(UpdateRules.quietCheckDue(now - UpdateRules.QUIET_EVERY_MS, now))
        // A clock that went backwards does not silence checks for good.
        assertTrue(UpdateRules.quietCheckDue(now + 3_600_000L, now))
    }
}
