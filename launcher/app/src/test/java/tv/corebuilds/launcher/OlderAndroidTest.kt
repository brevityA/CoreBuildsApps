package tv.corebuilds.launcher

import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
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

/** One download for every TV: Core offers only what a TV's own Android can install, and says what the rest needs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = HomeHarness.TV)
class OlderAndroidTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val eq = CoreApps.APPS.first { it.key == "eq" }
    private val sha = "a".repeat(64)

    @Before fun tv() = HomeHarness.prepareTv()
    @After fun clear() { CoreApps.remote = emptyMap(); Updates.parseFeed(context, feed(1, 28), 1) }

    private fun feed(code: Long, minSdk: Int?) = JSONObject().put("versionCode", code).put("versionName", "0.20.0")
        .put("apkUrl", UpdateRules.APK_PREFIX + "launcher/core-builds-launcher.apk").put("apkSha256", sha)
        .put("addon", JSONObject().put("versionCode", code).put("apkUrl", UpdateRules.APK_PREFIX + "launcher/core-keys.apk").put("apkSha256", sha))
        .apply { minSdk?.let { put("minSdk", it) } }

    @Test
    fun anUpdateForANewerAndroidIsNotOffered() {
        assertNotNull(Updates.parseFeed(context, feed(99, 28), 32))
        assertNotNull("a feed from before the field", Updates.parseFeed(context, feed(99, null), 32))
        assertNotNull(Updates.addon)
        assertNull(Updates.outOfReach)
        assertNull(Updates.parseFeed(context, feed(99, 33), 32))
        assertEquals("0.20.0" to 33, Updates.outOfReach)
        assertNull("nor the Core Keys that goes with it", Updates.addon)
        // The newest one already on the TV is simply up to date.
        assertNull(Updates.parseFeed(context, feed(32, 33), 32))
        assertNull(Updates.outOfReach)
    }

    @Test
    fun appUpdatesWithNoneOfItsAppsHereIsDrawnOnceAndRests() {
        ActivityScenario.launch(LauncherActivity::class.java).use { s ->
            s.onActivity { a ->
                a.openCustomise()
                a.openAppUpdates()
                var asked = 0
                val real = AppUpdates.listener
                AppUpdates.listener = { asked++ }
                // Drawing the page must not ask for updates: the answer draws it again.
                repeat(3) { a.appUpdatesPage() }
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                AppUpdates.listener = real
                assertTrue("drawn again $asked times", asked <= 1)
                val page = a.appUpdatesPage()
                if (page.items.isEmpty()) assertNull("the same words twice", page.body)
            }
        }
    }

    @Test
    fun anAppForANewerAndroidIsNamedButNotInstalled() {
        assertTrue(eq in CoreApps.missing(context))
        CoreApps.remote = mapOf("eq" to CoreApps.Remote("2.0", 90, UpdateRules.APK_PREFIX + eq.apk, sha, minSdk = 33))
        assertFalse(eq in CoreApps.missing(context))
        assertEquals(CoreApps.APPS.size - 1, CoreApps.missing(context).size)
        ActivityScenario.launch(LauncherActivity::class.java).use { s ->
            s.onActivity { a ->
                val row = a.coreAppsPage().items.first { it.title == eq.name }
                assertEquals("Needs Android 13", row.value)
                row.onSelect()
                assertEquals("OK says why and downloads nothing", CoreApps.State.Idle, CoreApps.state(eq))
            }
        }
    }
}
