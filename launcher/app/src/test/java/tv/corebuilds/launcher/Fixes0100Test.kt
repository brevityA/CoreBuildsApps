package tv.corebuilds.launcher

import android.Manifest
import android.app.Application
import android.app.role.RoleManager
import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowRoleManager

/** The 0.10.0 review fixes that can be checked off a TV. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Fixes0100Test {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun secure(key: String): String? = Settings.Secure.getString(context.contentResolver, key)
    private fun boot(n: Int) = Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, n)

    @Before
    fun clean() {
        context.getSharedPreferences("core_dream", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("adb_commands", Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(app).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
    }

    // ------------------------------------------------ screensaver

    @Test
    fun screensaverOffPutsBackTheChoiceAndTheSwitch() {
        Settings.Secure.putString(context.contentResolver, "screensaver_components", "com.example/.Ambient")
        Settings.Secure.putInt(context.contentResolver, "screensaver_enabled", 0)
        assertTrue(DreamChoice.set(context, true))
        assertTrue(DreamChoice.isCore(context))
        assertEquals(1, Settings.Secure.getInt(context.contentResolver, "screensaver_enabled"))
        assertTrue(DreamChoice.set(context, false))
        assertEquals("com.example/.Ambient", secure("screensaver_components"))
        assertEquals(0, Settings.Secure.getInt(context.contentResolver, "screensaver_enabled"))
    }

    @Test
    fun screensaverOffWithNothingKeptTakesOnlyCoreOut() {
        // Core's screensaver picked in the TV's own settings: Core kept nothing to put back.
        Settings.Secure.putString(context.contentResolver, "screensaver_components", DreamChoice.component(context) + ",com.example/.Ambient")
        assertTrue(DreamChoice.set(context, false))
        assertEquals("com.example/.Ambient", secure("screensaver_components"))
        Settings.Secure.putString(context.contentResolver, "screensaver_components", DreamChoice.component(context))
        assertTrue(DreamChoice.set(context, false))
        assertNull(secure("screensaver_components"))
    }

    @Test
    fun screensaverOnTwiceKeepsTheFirstChoice() {
        Settings.Secure.putString(context.contentResolver, "screensaver_components", "com.example/.Ambient")
        DreamChoice.set(context, true)
        DreamChoice.set(context, true)
        DreamChoice.set(context, false)
        assertEquals("com.example/.Ambient", secure("screensaver_components"))
    }

    @Test
    fun screensaverNeedsTheGrant() {
        shadowOf(app).denyPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
        assertFalse(DreamChoice.set(context, true))
    }

    // ------------------------------------------------ adb repair after a restart

    private val roles: ShadowRoleManager get() = Shadow.extract(context.getSystemService(RoleManager::class.java))
    private fun keepRunning(on: Boolean) =
        shadowOf(context.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(context.packageName, on)
    private fun repairIds() = AdbCommands.toRepair(context).map { it.id }

    @Test
    fun aRestartThatUndidACommandRepairsIt() {
        boot(1)
        roles.addHeldRole(RoleManager.ROLE_HOME)
        keepRunning(true)
        AdbCommands.note(context)
        boot(2)
        roles.removeHeldRole(RoleManager.ROLE_HOME)
        // The first look after the restart does not count the missing role as the user's doing.
        AdbCommands.note(context)
        assertEquals(listOf(AdbCommands.HOME), repairIds())
    }

    @Test
    fun aCommandTheUserUndidStaysUndone() {
        boot(1)
        roles.addHeldRole(RoleManager.ROLE_HOME)
        keepRunning(true)
        AdbCommands.note(context)
        // Turned off in the TV's settings while the TV was on, and seen so on Home's next resume.
        keepRunning(false)
        AdbCommands.note(context)
        boot(2)
        roles.removeHeldRole(RoleManager.ROLE_HOME)
        assertEquals(listOf(AdbCommands.HOME), repairIds())
    }

    @Test
    fun nothingIsRepairedThatWasNeverInEffect() {
        boot(1)
        keepRunning(false)
        AdbCommands.note(context)
        boot(2)
        assertEquals(emptyList<String>(), repairIds())
    }

    @Test
    fun anUpdateCountsAsARestart() {
        boot(1)
        keepRunning(true)
        context.getSharedPreferences("adb_commands", Context.MODE_PRIVATE).edit()
            .putStringSet("wanted", setOf(AdbCommands.KEEP)).putStringSet("last_seen", setOf(AdbCommands.KEEP))
            .putString("last_seen_at", "1:0").commit() // seen by an older build in this same run
        keepRunning(false)
        AdbCommands.note(context)
        assertEquals(listOf(AdbCommands.KEEP), repairIds())
    }

    // ------------------------------------------------ cached card pictures

    @Test
    fun cachedCardsStayWithinTheBudget() {
        // One list for the whole process: start from empty, whatever tests ran before this one.
        (CardLayers::class.java.getDeclaredField("held").apply { isAccessible = true }.get(CardLayers) as MutableSet<*>).clear()
        val cards = (0 until CardLayers.MAX + 1).map { View(context) }
        cards.take(CardLayers.MAX).forEach { assertTrue(CardLayers.take(it, evict = false)); it.setLayerType(View.LAYER_TYPE_HARDWARE, null) }
        // Built after the budget is spent: draws live.
        assertFalse(CardLayers.take(cards.last(), evict = false))
        // Left by focus: takes the place of the card cached longest ago.
        assertTrue(CardLayers.take(cards.last(), evict = true))
        assertEquals(View.LAYER_TYPE_NONE, cards.first().layerType)
        assertEquals(CardLayers.MAX, CardLayers.count)
        cards.forEach { CardLayers.drop(it) }
        assertEquals(0, CardLayers.count)
    }

    /** One long row used to take every picture, leaving the rows on screen below it to be redrawn each frame. */
    @Test
    fun cachedCardsFollowTheScreen() {
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val page = android.widget.FrameLayout(activity)
        fun card(x: Int, y: Int) = FocusCard(activity, RowKind.WIDGETS).also {
            page.addView(it, android.widget.FrameLayout.LayoutParams(60, 40).apply { leftMargin = x; topMargin = y })
        }
        val row = List(CardLayers.MAX * 2) { card(it * 70, 0) }
        val below = card(0, 100)
        activity.setContentView(page)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val right = activity.window.decorView.width
        assertTrue("the row runs off the screen", row.last().left > right + 200)
        CardLayers.arrange()
        assertEquals(View.LAYER_TYPE_HARDWARE, row.first().layerType)
        assertEquals(View.LAYER_TYPE_HARDWARE, below.layerType)
        assertEquals("far off to the right", View.LAYER_TYPE_NONE, row.last().layerType)
        assertTrue(CardLayers.count <= CardLayers.MAX)
        // The page moves on: the pictures go with it.
        page.scrollTo(row.last().left - 100, 0)
        CardLayers.arrange()
        assertEquals(View.LAYER_TYPE_NONE, row.first().layerType)
        assertEquals(View.LAYER_TYPE_HARDWARE, row.last().layerType)
        page.removeAllViews()
        assertEquals("cards that are gone hold nothing", View.LAYER_TYPE_NONE, row.last().layerType)
    }
}

/** The widget waiting on Android's answer survives Core being recreated meanwhile. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
class PendingWidgetTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun tv() = HomeHarness.prepareTv()

    private fun pending(activity: LauncherActivity): Int =
        LauncherActivity::class.java.getDeclaredField("pendingWidget").apply { isAccessible = true }.getInt(activity)

    @Test
    fun thePendingWidgetOutlivesARecreate() {
        LauncherPreferences.saveSettings(context, HomeSettings().copy(weather = false))
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                LauncherActivity::class.java.getDeclaredField("pendingWidget").apply { isAccessible = true }.setInt(activity, 42)
                activity.recreate()
            }
            scenario.onActivity { activity -> assertEquals(42, pending(activity)) }
        }
    }
}
