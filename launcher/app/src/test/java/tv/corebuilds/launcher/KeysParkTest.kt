package tv.corebuilds.launcher

import android.content.Context
import android.content.pm.PackageInfo
import android.provider.Settings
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KeysParkTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val day = KeysPark.GRACE_MS
    private val now = 1_800_000_000_000L
    private fun bridge() = context.getSharedPreferences(Bridge.PREFS, Context.MODE_PRIVATE)

    @Before
    fun keysOn() {
        shadowOf(context.packageManager).installPackage(PackageInfo().apply { packageName = Bridge.addonPackage(context) })
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, Bridge.keysComponent(context))
    }

    @Test
    fun itStepsAsideOnlyWhenIdleForADay() {
        val none = emptySet<KeysPark.Job>()
        assertTrue(KeysPark.shouldPark(auto = true, on = true, onSince = now - day, now = now, jobs = none, busy = false))
        // A day to set up a remap after switching it on.
        assertFalse(KeysPark.shouldPark(true, true, now - day + 60_000, now, none, false))
        // Any job keeps it.
        for (job in KeysPark.Job.entries) assertFalse(job.name, KeysPark.shouldPark(true, true, now - day, now, setOf(job), false))
        // Not while a button is being learned or a pairing is under way, not when switched off in Customise, not when never seen connecting.
        assertFalse(KeysPark.shouldPark(true, true, now - day, now, none, busy = true))
        assertFalse(KeysPark.shouldPark(auto = false, on = true, onSince = now - day, now = now, jobs = none, busy = false))
        assertFalse(KeysPark.shouldPark(true, true, 0L, now, none, false))
        assertFalse(KeysPark.shouldPark(true, on = false, onSince = now - day, now = now, jobs = none, busy = false))
    }

    @Test
    fun autoSwitchIsAJobOnlyWithSomethingToSwitchTo() {
        val bare = listOf(HdmiInput("hdmi1", "HDMI 1", null), HdmiInput("hdmi2", "HDMI 2", null))
        val console = bare + HdmiInput("hdmi3", "HDMI 3", "PlayStation 5")
        val consoles = AutoInputSettings(mode = AutoSwitch.CONSOLES)
        // The default, on a projector with empty HDMI ports: idle.
        assertFalse(KeysPark.autoSwitchJob(consoles, { bare }, switched = false))
        // A console plugged in, or a switch already made: in use.
        assertTrue(KeysPark.autoSwitchJob(consoles, { console }, switched = false))
        assertTrue(KeysPark.autoSwitchJob(consoles, { bare }, switched = true))
        // Off is never a job, even after switching; a box with no HDMI input never reads them.
        assertFalse(KeysPark.autoSwitchJob(AutoInputSettings(mode = AutoSwitch.OFF), { error("not read") }, switched = true))
        assertFalse(KeysPark.autoSwitchJob(AutoInputSettings(mode = AutoSwitch.ANY), { emptyList() }, false))
        // Chosen on purpose: any device, or a chosen port that is still there.
        assertTrue(KeysPark.autoSwitchJob(AutoInputSettings(mode = AutoSwitch.ANY), { bare }, false))
        assertTrue(KeysPark.autoSwitchJob(AutoInputSettings(mode = AutoSwitch.CHOSEN, chosen = setOf("hdmi2")), { bare }, false))
        assertFalse(KeysPark.autoSwitchJob(AutoInputSettings(mode = AutoSwitch.CHOSEN, chosen = setOf("hdmi9")), { bare }, false))
    }

    @Test
    fun theHomeButtonCountsOnlyWhileItRedirects() {
        // Core is the TV's own Home: the Home key reaches it without Core Keys.
        assertFalse(KeysPark.Job.HOME_BUTTON in KeysPark.jobs(context))
        // Google TV's launcher answers Home first: the takeover (on by default) has work.
        val home = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME)
        val pm = shadowOf(context.packageManager)
        pm.removeResolveInfosForIntent(home, context.packageName)
        pm.addResolveInfoForIntent(home, android.content.pm.ResolveInfo().apply {
            activityInfo = android.content.pm.ActivityInfo().apply {
                packageName = "com.google.android.apps.tv.launcherx"; name = "$packageName.home.HomeActivity"
                applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = "com.google.android.apps.tv.launcherx" }
            }
        })
        assertTrue(KeysPark.Job.HOME_BUTTON in KeysPark.jobs(context))
        noHomeButton()
        assertFalse(KeysPark.Job.HOME_BUTTON in KeysPark.jobs(context))
    }

    private fun noHomeButton() = LauncherPreferences.saveSettings(context, LauncherPreferences.readSettings(context).copy(homeButton = false))

    @Test
    fun parkedIsNotStoppedAndAJobBringsItBack() {
        noHomeButton()
        bridge().edit().putLong(KeysPark.KEY_ON_SINCE, now - day - 1).putBoolean("keys_seen_on", true).apply()
        // Auto-switch is on by default, but with no HDMI input it is not a job.
        assertEquals(emptySet<KeysPark.Job>(), KeysPark.jobs(context))
        assertTrue(KeysPark.check(context, now))
        assertTrue(bridge().getBoolean(KeysPark.KEY_PARK, false))
        // The service steps aside: Android's list no longer has it.
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "")
        assertEquals(Bridge.Keys.PARKED, Bridge.keys(context))
        // Neither the resume repair nor the boot notice treats it as stopped by Android.
        assertFalse(Bridge.restoreKeys(context))
        // Nothing to do yet: it stays parked.
        assertFalse(KeysPark.check(context, now + day))
        // The Settings key's overlay or any other job: back. Without the adb grant it reads as never switched on.
        context.getSharedPreferences(QuickSettings.PREFS, Context.MODE_PRIVATE).edit().putBoolean(QuickSettings.KEY_STATS, true).apply()
        assertEquals(setOf(KeysPark.Job.STATS_CARD), KeysPark.jobs(context))
        assertTrue(KeysPark.check(context, now + day))
        assertFalse(KeysPark.parked(context))
        assertFalse(bridge().getBoolean(KeysPark.KEY_PARK, true))
        assertEquals(Bridge.Keys.OFF, Bridge.keys(context))
    }

    @Test
    fun aSettingsKeyPressOrTheSwitchKeepsItOn() {
        noHomeButton()
        bridge().edit().putLong(KeysPark.KEY_ON_SINCE, now - day - 1).putBoolean(KeysPark.KEY_SETTINGS_SEEN, true).apply()
        assertEquals(setOf(KeysPark.Job.SETTINGS_KEY), KeysPark.jobs(context))
        assertFalse(KeysPark.check(context, now))
        bridge().edit().remove(KeysPark.KEY_SETTINGS_SEEN).apply()
        KeysPark.setAuto(context, false)
        assertFalse(KeysPark.check(context, now))
        assertFalse(KeysPark.parked(context))
    }
}
