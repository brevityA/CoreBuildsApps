package tv.corebuilds.launcher

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow

/** A copy signed with another key is offered GitHub's version once, and again only when the copy is a different one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OtherKeyUpdateTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val pkg = "org.jellyfin.androidtv"
    private val repo = "jellyfin/jellyfin-androidtv"

    private fun installed(version: String, key: String) = shadowOf(context.packageManager).installPackage(PackageInfo().apply {
        packageName = pkg
        versionName = version
        longVersionCode = 1
        signingInfo = Shadow.newInstanceOf(SigningInfo::class.java).also { shadowOf(it).setSignatures(arrayOf(Signature(key))) }
    })

    /** What an earlier check saved, read back without a network. */
    private fun released(tag: String) {
        val asset = JSONObject().put("name", "jellyfin-androidtv-$tag-release.apk").put("size", 1)
            .put("browser_download_url", "https://github.com/$repo/releases/download/$tag/jellyfin-androidtv-$tag-release.apk")
        context.getSharedPreferences("app_updates", Context.MODE_PRIVATE).edit()
            .putString("body:$repo", JSONObject().put("tag_name", tag).put("assets", JSONArray().put(asset)).toString())
            .putLong("checked", System.currentTimeMillis()).commit()
        AppUpdates::class.java.getDeclaredField("releases").apply { isAccessible = true }.set(AppUpdates, emptyMap<String, Any>())
        AppUpdates.checkQuietly(context)
    }

    @Test
    fun itIsNotOfferedAgainUntilTheCopyIsAnother() {
        installed("0.19.10", "aa")
        released("v0.20.3")
        assertEquals("0.20.3", UpdateBell.waiting(context).single().to)
        AppUpdates.refuse(context, pkg)
        assertTrue("the bell lets it go", UpdateBell.waiting(context).isEmpty())
        assertTrue("App updates says why", AppUpdates.tracked(context).single().otherKey)
        installed("0.19.11", "aa")
        released("v0.21.0")
        assertTrue("nor is the next release, or the store's own update", AppUpdates.updates(context).isEmpty())
        installed("0.20.0", "bb")
        assertFalse(AppUpdates.tracked(context).single().otherKey)
        assertEquals("GitHub's own copy is kept current", "0.21.0", UpdateBell.waiting(context).single().to)
    }

    @Test
    fun anInputsGlyphInHiveIsNoLargerThanAllAppsGrid() {
        context.setTheme(R.style.Theme_CoreBuildsLauncher)
        val side = 300
        fun drawn(glyph: Bitmap): android.graphics.Rect {
            fun shot(s: StageSource) = HexCell(context, s, null).run {
                measure(View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY))
                layout(0, 0, side, side)
                Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }
            }
            val with = shot(StageSource("hdmi", "Xbox", null, glyph = glyph))
            val clear = Bitmap.createBitmap(glyph.width, glyph.height, Bitmap.Config.ARGB_8888)
            val without = shot(StageSource("hdmi", "Xbox", null, glyph = clear))
            val box = android.graphics.Rect(side, side, 0, 0)
            for (y in 0 until side) for (x in 0 until side) if (with.getPixel(x, y) != without.getPixel(x, y)) box.union(x, y, x + 1, y + 1)
            return box
        }
        val r = side / 2f
        for ((w, h) in listOf(100 to 100, 190 to 100)) {
            val got = drawn(Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) })
            assertFalse("$w × $h is drawn", got.isEmpty)
            assertTrue("$w × $h came out ${got.width()} × ${got.height()}", got.width() <= r * 0.6f + 2 && got.height() <= r * 0.46f + 2)
        }
    }
}
