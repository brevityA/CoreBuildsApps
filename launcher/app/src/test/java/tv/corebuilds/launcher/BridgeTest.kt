package tv.corebuilds.launcher

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The launcher and its Core Keys add-on find each other by package name alone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BridgeTest {
    private fun as_(pkg: String): Context = object : ContextWrapper(ApplicationProvider.getApplicationContext()) {
        override fun getPackageName() = pkg
    }

    @Test
    fun theLauncherAndItsAddonNameEachOther() {
        val launcher = as_("tv.corebuilds.launcher.prototype.beta")
        val addon = as_("tv.corebuilds.launcher.prototype.beta.keys")
        assertEquals("tv.corebuilds.launcher.prototype.beta.keys", Bridge.addonPackage(launcher))
        assertEquals("tv.corebuilds.launcher.prototype.beta.keys", Bridge.addonPackage(addon))
        assertEquals("tv.corebuilds.launcher.prototype.beta", Bridge.launcherPackage(addon))
        assertEquals(Bridge.authority(launcher), Bridge.authority(addon))
        assertEquals(Bridge.permission(launcher), Bridge.permission(addon))
        assertFalse(Bridge.isAddon(launcher))
        assertTrue(Bridge.isAddon(addon))
        // Home and Customise open the launcher's activity, from the add-on too.
        val home = Bridge.launcherIntent(addon).component!!
        assertEquals("tv.corebuilds.launcher.prototype.beta", home.packageName)
        assertEquals(LauncherActivity::class.java.name, home.className)
    }

    @Test
    fun onlyTheAddonReadsSettingsOverTheBridge() {
        val launcher = as_("tv.corebuilds.launcher.prototype.beta")
        assertSame(launcher, Bridge.wrap(launcher))
        val wrapped = Bridge.wrap(as_("tv.corebuilds.launcher.prototype.beta.keys"))
        assertTrue(wrapped is BridgeContext)
        // A configuration context (Quick settings is drawn in one) stays on the bridge.
        assertTrue(wrapped.createConfigurationContext(wrapped.resources.configuration) is BridgeContext)
        assertSame(wrapped, Bridge.wrap(wrapped))
    }

    @Test
    fun coreKeysStatesAndTheirComponent() {
        val launcher = as_("tv.corebuilds.launcher.prototype.beta")
        // Not installed here: missing, never restricted, and nothing to restore.
        assertEquals(Bridge.Keys.MISSING, Bridge.keys(launcher))
        assertFalse(Bridge.restoreKeys(launcher))
        assertEquals("tv.corebuilds.launcher.prototype.beta.keys/tv.corebuilds.launcher.CoreKeysService", Bridge.keysComponent(launcher))
        assertTrue(Bridge.keepKeysOn(launcher))
        Bridge.setKeepKeysOn(launcher, false)
        assertFalse(Bridge.keepKeysOn(launcher))
    }

    @Test
    fun everyPreferenceTypeCrossesTheBridge() {
        val b = BridgeProvider.toBundle(mapOf("s" to "x", "i" to 1, "l" to 2L, "f" to 1.5f, "b" to true, "set" to setOf("a", "b")))
        assertEquals("x", b.getString("s"))
        assertEquals(1, b.getInt("i"))
        assertEquals(2L, b.getLong("l"))
        assertEquals(1.5f, b.getFloat("f"), 0f)
        assertTrue(b.getBoolean("b"))
        assertEquals(setOf("a", "b"), b.getStringArrayList("set")!!.toSet())
    }
}
