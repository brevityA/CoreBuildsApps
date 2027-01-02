package tv.corebuilds.launcher

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Keeping the Home button: a crashed Core Keys is seen and restarted, never cycled in a loop. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HomeHoldTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val am get() = shadowOf(context.getSystemService(AccessibilityManager::class.java))

    companion object {
        /** Core Keys installed and on Android's list. */
        fun core(context: Context) {
            shadowOf(context.packageManager).installPackage(PackageInfo().apply { packageName = Bridge.addonPackage(context) })
            Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, Bridge.keysComponent(context))
        }
    }

    @Before
    fun listed() = core(context)

    private fun bound(on: Boolean) {
        val info = AccessibilityServiceInfo().apply {
            val ri = ResolveInfo().apply { serviceInfo = ServiceInfo().apply { packageName = Bridge.addonPackage(context); name = CoreKeysService::class.java.name } }
            javaClass.getDeclaredMethod("setResolveInfo", ResolveInfo::class.java).apply { isAccessible = true }.invoke(this, ri)
        }
        am.setEnabledAccessibilityServiceList(if (on) listOf(info) else emptyList())
    }

    @Test
    fun listedButNotRunningIsStalledAndRunningIsOn() {
        // Until this TV's list has once shown Core Keys running, "not running" is not believed.
        bound(false)
        assertEquals(Bridge.Keys.ON, Bridge.keys(context))
        bound(true)
        assertEquals(Bridge.Keys.ON, Bridge.keys(context))
        bound(false)
        assertEquals(Bridge.Keys.STALLED, Bridge.keys(context))
        // Off the list after a force-stop: stopped, as before.
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "")
        assertEquals(Bridge.Keys.STOPPED, Bridge.keys(context))
    }

    @Test
    fun itFixesWhenAllowedWaitsAfterBootAndAfterAFixAndTellsWhenItMayNot() {
        val up = 10 * 60_000L
        val long = Long.MAX_VALUE
        assertEquals(HomeHold.Action.FIX, HomeHold.decide(Bridge.Keys.STALLED, true, true, up, long))
        assertEquals(HomeHold.Action.FIX, HomeHold.decide(Bridge.Keys.STOPPED, true, true, up, long))
        // A service that may still be starting after boot.
        assertEquals(HomeHold.Action.LATER, HomeHold.decide(Bridge.Keys.STALLED, true, true, 30_000L, long))
        // One that crashes on start is not switched off and on every time Home opens.
        assertEquals(HomeHold.Action.LATER, HomeHold.decide(Bridge.Keys.STALLED, true, true, up, HomeHold.FIX_EVERY_MS - 1))
        // No grant, or Keep Core Keys on switched off: the user is told instead.
        assertEquals(HomeHold.Action.TELL, HomeHold.decide(Bridge.Keys.STALLED, false, true, up, long))
        assertEquals(HomeHold.Action.TELL, HomeHold.decide(Bridge.Keys.STOPPED, true, false, up, long))
        // Nothing to keep.
        for (s in listOf(Bridge.Keys.ON, Bridge.Keys.OFF, Bridge.Keys.PARKED, Bridge.Keys.MISSING, Bridge.Keys.RESTRICTED)) {
            assertEquals(s.name, HomeHold.Action.NONE, HomeHold.decide(s, true, true, up, long))
        }
    }

    @Test
    fun runningCoreKeysIsLeftAlone() {
        bound(true)
        assertFalse(HomeHold.check(context, "test"))
        assertEquals(Bridge.keysComponent(context), Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES))
        assertTrue(HomeHold.checkedAt(context) > 0L)
        assertEquals(0L, HomeHold.fixedAt(context))
    }

    @Test
    fun xiaomisHomeButtonIsHomeAndOnlyThere() {
        assertTrue(HomeKeys.isHome(KeyEvent.KEYCODE_HOME, "Google"))
        assertTrue(HomeKeys.isHome(KeyEvent.KEYCODE_ALL_APPS, "Xiaomi"))
        assertTrue(HomeKeys.isHome(KeyEvent.KEYCODE_ALL_APPS, "XIAOMI"))
        assertFalse(HomeKeys.isHome(KeyEvent.KEYCODE_ALL_APPS, "TCL"))
        assertFalse(HomeKeys.isHome(KeyEvent.KEYCODE_ALL_APPS, null))
    }

    @Test
    fun autoStartIsAskedOnlyOnTclAndXiaomi() {
        val pkgs = listOf("core", "core.keys")
        assertEquals("dumpsys deviceidle whitelist +core ; dumpsys deviceidle whitelist +core.keys", AdbCommands.keepShell(pkgs, "Google"))
        val tcl = AdbCommands.keepShell(pkgs, "TCL")
        for (p in pkgs) {
            assertTrue(tcl.contains("dumpsys deviceidle whitelist +$p"))
            assertTrue(tcl.contains("cmd appops set $p AUTO_START allow 2>/dev/null"))
        }
        assertTrue(AdbCommands.keepShell(pkgs, "Xiaomi").contains("APP_AUTO_START"))
    }

    @Test
    fun coreKeysThatMissedHomesWindowIsDeafButOnlyOnceItHasEverHeard() {
        val shown = 1_000_000L
        // Saw Home come up (a little before counts: it writes at most once a second).
        assertFalse(HomeHold.deaf(heardAt = shown + 200, shownAt = shown))
        assertFalse(HomeHold.deaf(heardAt = shown - 2_000, shownAt = shown))
        // Heard nothing since long before Home came up: bound, but getting no events.
        assertTrue(HomeHold.deaf(heardAt = shown - 60_000, shownAt = shown))
        // A Core Keys from before this check existed never wrote: not called deaf.
        assertFalse(HomeHold.deaf(heardAt = 0L, shownAt = shown))
        // No Home window to judge by (the 30-minute job): never deaf.
        assertFalse(HomeHold.deaf(heardAt = shown - 60_000, shownAt = 0L))
    }

    @Test
    fun coreKeysWritesWhenItHearsAndCoreReadsIt() {
        assertEquals(0L, Bridge.heardAt(context))
        context.getSharedPreferences(Bridge.PREFS, android.content.Context.MODE_PRIVATE).edit().putLong(Bridge.KEY_HEARD, 42L).commit()
        assertEquals(42L, Bridge.heardAt(context))
    }

    @Test
    fun theCompileCoversBothApps() {
        val core = Bridge.launcherPackage(context)
        // Core from the startup profile it ships, Core Keys whole because it has none, then what Android made of it.
        assertEquals("am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE -n $core/androidx.profileinstaller.ProfileInstallReceiver" +
            " ; cmd package compile -m speed-profile $core ; cmd package compile -m speed ${Bridge.addonPackage(context)}" +
            " ; dumpsys -t 60 package dexopt",
            Optimise.command(context))
        // Not trusted to run adb on itself: nothing is due, so nothing can prompt.
        assertFalse(Optimise.due(context))
    }
}
