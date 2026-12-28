package tv.corebuilds.launcher

import android.content.Context
import android.content.pm.PackageInfo
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The bell lists what the update engines found, honours a skipped version, and shows only while something waits. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
class UpdateBellTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val line = CoreApps.APPS.first { it.key == "line" }
    private val apk = UpdateRules.APK_PREFIX + "coreline/coreline-release.apk"

    private fun installed(pkg: String, name: String, code: Long, by: String? = null) {
        shadowOf(context.packageManager).installPackage(PackageInfo().apply { packageName = pkg; versionName = name; longVersionCode = code })
        by?.let { shadowOf(context.packageManager).setInstallSourceInfo(pkg, it, it) }
    }

    private fun out(name: String, code: Long) { CoreApps.remote = mapOf("line" to CoreApps.Remote(name, code, apk, null)) }

    @After
    fun clear() { CoreApps.remote = emptyMap() }

    @Test
    fun onlyAnOlderInstalledCopyWaits() {
        out("1.6.0", 20)
        assertTrue("not installed: nothing to update", UpdateBell.waiting(context).isEmpty())
        installed(line.installPackage, "1.5.0", 10)
        val w = UpdateBell.waiting(context).single()
        assertEquals(listOf("Core Line", "1.5.0", "1.6.0"), listOf(w.name, w.from, w.to))
        assertFalse(w.busy)
        installed(line.installPackage, "1.6.0", 20)
        assertTrue("up to date", UpdateBell.waiting(context).isEmpty())
    }

    @Test
    fun aCopyFromThePlayStoreIsLeftToIt() {
        installed(line.installPackage, "1.5.0", 10, by = "com.android.vending")
        out("1.6.0", 20)
        assertTrue(UpdateBell.waiting(context).isEmpty())
    }

    @Test
    fun aSkippedVersionStaysAwayUntilTheNextOne() {
        installed(line.installPackage, "1.5.0", 10)
        out("1.6.0", 20)
        UpdateBell.skip(context, UpdateBell.waiting(context).single())
        assertTrue(UpdateBell.waiting(context).isEmpty())
        out("1.7.0", 21)
        assertEquals("1.7.0", UpdateBell.waiting(context).single().to)
    }

    @Test
    fun coresOwnFeedIsKeptAndOfferedUntilPutOff() {
        fun feed(code: Long) = JSONObject().put("versionName", "9.9.9").put("versionCode", code).put("apkUrl", UpdateRules.APK_PREFIX + "launcher/x.apk")
        val have = Updates.installedCode(context)
        assertNull(Updates.parseFeed(context, feed(have), have))
        assertNull(Updates.offer(context))
        Updates.parseFeed(context, feed(have + 1), have)
        val w = UpdateBell.waiting(context).single()
        assertEquals(UpdateBell.CORE, w.key)
        UpdateBell.skip(context, w)
        assertNull("its prompt on Home stays away too", Updates.offer(context))
        Updates.parseFeed(context, feed(have), have)
    }

    @Test
    fun theBellShowsOnlyWithSomethingToSay() {
        context.setTheme(R.style.Theme_CoreBuildsLauncher)
        val bell = BellButton(context)
        assertEquals(View.GONE, bell.visibility)
        bell.show(3)
        assertEquals(View.VISIBLE, bell.visibility)
        assertTrue(bell.contentDescription.contains("3 updates"))
        bell.show(0)
        assertEquals(View.GONE, bell.visibility)
    }

    @Test
    fun theSoftBackgroundHasNoHardEdges() {
        val w = 48; val h = 27
        val hard = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        for (y in 0 until h) for (x in 0 until w) hard.setPixel(x, y, if (x < w / 2) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
        val soft = AppChannels.soften(hard)
        val row = (0 until w).map { soft.getPixel(it, h / 2) and 255 }
        assertEquals(0, row.first())
        assertEquals(255, row.last())
        assertTrue("a white edge fades over several steps", row.zipWithNext().maxOf { (a, b) -> b - a } < 64)
        assertTrue(row.zipWithNext().all { (a, b) -> b >= a })
    }
}
