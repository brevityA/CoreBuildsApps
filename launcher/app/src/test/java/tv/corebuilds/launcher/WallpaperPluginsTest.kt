package tv.corebuilds.launcher

import android.content.ComponentName
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A plugin written against Projectivy's API (Apache-2.0, API version 1), played
 * by a Binder that reads and writes the parcels as AIDL and kotlin-parcelize
 * lay them out: the interface token, a not-null flag, the Event's type int;
 * back, no exception, a typed list of Wallpaper(uri, type, displayMode,
 * title, source, author, actionUri).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WallpaperPluginsTest {
    private val descriptor = "tv.projectivy.plugin.wallpaperprovider.api.IWallpaperProviderService"

    private inner class FakePlugin : Binder() {
        var eventType = -1
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != IBinder.FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(descriptor)
            assertEquals(1, data.readInt())
            eventType = data.readInt()
            reply!!.writeNoException()
            reply.writeInt(3)
            fun wallpaper(uri: String, type: Int, author: String?) {
                reply.writeInt(1)
                reply.writeString(uri); reply.writeInt(type); reply.writeInt(1)
                reply.writeString(null); reply.writeString(null); reply.writeString(author); reply.writeString(null)
            }
            wallpaper("https://example.org/a.jpg", 0, "Pixabay")
            wallpaper("android.resource://plugin/raw/light", 4, null)
            wallpaper("#ffaa00", 5, null)
            return true
        }
    }

    @Test
    fun corePlaysProjectivysPluginContract() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val component = ComponentName("org.example.plugin", "org.example.plugin.WallpaperProviderService")
        val plugin = FakePlugin()
        shadowOf(app).setComponentNameAndServiceForBindServiceForIntent(
            android.content.Intent(WallpaperPlugins.ACTION).setComponent(component), component, plugin)
        // As on the TV: fetch blocks a worker thread while the connection arrives on the main looper.
        var items: List<WallpaperPlugins.Item> = emptyList()
        val worker = Thread { items = WallpaperPlugins.fetch(app, component, timeoutMs = 5000) }.apply { start() }
        while (worker.isAlive) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertEquals(1, plugin.eventType) // TIME_ELAPSED
        assertEquals(3, items.size)
        assertEquals("https://example.org/a.jpg", items[0].uri)
        assertEquals("Pixabay", items[0].author)
        assertTrue(items[0].supported)
        assertFalse(items[1].supported) // VIDEO is skipped
        assertTrue(items[2].supported)
        assertNull(items[2].title)
    }

    @Test
    fun aColourWallpaperBecomesAPicture() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val png = WallpaperPlugins.picture(app, WallpaperPlugins.Item("#ffaa00", WallpaperPlugins.TYPE_COLOR, 1, null, null, null, null))
        assertTrue(png != null && png.isNotEmpty())
    }
}
