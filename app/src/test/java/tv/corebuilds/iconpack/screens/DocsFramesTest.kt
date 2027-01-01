package tv.corebuilds.iconpack.screens

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.view.View
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.corebuilds.iconpack.AppAudit
import tv.corebuilds.iconpack.AuditorActivity
import tv.corebuilds.iconpack.Distribution
import tv.corebuilds.iconpack.FaqActivity
import tv.corebuilds.iconpack.InspectorActivity
import tv.corebuilds.iconpack.LauncherCompatActivity
import tv.corebuilds.iconpack.MainActivity
import tv.corebuilds.iconpack.R
import tv.corebuilds.iconpack.SettingsActivity
import tv.corebuilds.iconpack.SuiteActivity
import tv.corebuilds.iconpack.UpdateChecker
import tv.corebuilds.iconpack.WallpapersActivity

/**
 * The app's screens as docs/ and the store listing show them: the real layouts
 * on an example TV, written to build/screens/docs-<frame>.png.
 * tools/build_app_ui_mockups.py adds the caption and commits them.
 *
 * Several are Google Play screenshots, so nothing on this TV carries another
 * company's name: the matched apps are Core Builds' own and the unmatched ones
 * are invented.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = ScreenHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DocsFramesTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    private companion object {
        const val PROJECTIVY = "com.spocky.projengmenu"
    }

    private class Example(val label: String, val pkg: String, val activity: String,
                          val tv: Boolean = true, val system: Boolean = false)

    /** The first is an app the pack has an icon for, under another entry point. */
    private val unmatched = listOf(
        Example("Core Motion", "tv.corebuilds.motion", ".HomeActivity"),
        Example("Photo Frame", "com.example.photoframe", ".MainActivity"),
        Example("Garden Camera", "com.example.gardencamera", ".HomeActivity"),
        Example("File Manager", "com.example.filemanager", ".MainActivity", tv = false, system = true),
    )

    private val matched = listOf("coredoctor", "coreeq", "coreline", "coreshift",
        "corebuilds_glyphs", "corebuilds_glyphs_pack")

    @Before
    fun exampleTv() {
        ScreenHarness.prepareTv()
        val pm = shadowOf(app.packageManager)
        val home = ComponentName(PROJECTIVY, "$PROJECTIVY.MainActivity")
        pm.addActivityIfNotPresent(home)
        pm.addIntentFilterForActivity(home, IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addCategory(Intent.CATEGORY_DEFAULT)
        })
        val art = AppAudit.parseArt(app.assets.open("appfilter.xml").bufferedReader().use { it.readText() })
        for (d in matched) {
            val key = art.entries.last { it.value == d }.key
            install(Example(d, key.substringBefore('/'), key.substringAfter('/')))
        }
        unmatched.forEach(::install)
    }

    private fun install(e: Example) {
        val name = if (e.activity.startsWith(".")) e.pkg + e.activity else e.activity
        val pm = shadowOf(app.packageManager)
        pm.addOrUpdateActivity(ActivityInfo().apply {
            packageName = e.pkg
            this.name = name
            nonLocalizedLabel = e.label
        })
        pm.getInternalMutablePackageInfo(e.pkg).applicationInfo!!.apply {
            nonLocalizedLabel = e.label
            if (e.system) flags = flags or ApplicationInfo.FLAG_SYSTEM
        }
        pm.addIntentFilterForActivity(ComponentName(e.pkg, name), IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(if (e.tv) Intent.CATEGORY_LEANBACK_LAUNCHER else Intent.CATEGORY_LAUNCHER)
        })
    }

    private fun <A : Activity> shoot(type: Class<A>, frame: String, extras: Intent.() -> Unit = {},
                                     ready: (A) -> Boolean = { true }, setUp: (A) -> Unit = {}) {
        ActivityScenario.launch<A>(Intent(app, type).apply(extras)).use { s ->
            var done = false
            var waited = 0
            while (!done && waited < 10_000) {
                s.onActivity { ScreenHarness.idle(); done = ready(it) }
                if (!done) { Thread.sleep(50); waited += 50 }
            }
            assertTrue("$frame never settled", done)
            s.onActivity {
                setUp(it)
                ScreenHarness.idle()
                assertTrue(ScreenHarness.render(it, "docs-$frame").length() > 0)
            }
        }
    }

    private fun Activity.text(id: Int) = findViewById<TextView>(id).text.toString()
    private fun scanned(a: MainActivity) =
        a.text(R.id.grid_title) != a.getString(R.string.heading_on_tv_checking)

    @Test
    fun catalogue() = shoot(MainActivity::class.java,
        if (Distribution.PLAY) "catalogue-play" else "catalogue", ready = ::scanned)

    @Test
    fun catalogueUpdate() {
        if (Distribution.PLAY) return
        shoot(MainActivity::class.java, "catalogue-update", ready = ::scanned) { a ->
            val show = MainActivity::class.java.getDeclaredMethod(
                "showUpdateAvailable", UpdateChecker.Result.Available::class.java)
            show.isAccessible = true
            show.invoke(a, UpdateChecker.Result.Available("9.9.9", 999,
                a.resources.getStringArray(R.array.icon_pack).count { "_alt" !in it }, "", null, listOf("New icons for your apps")))
        }
    }

    @Test fun wallpapers() = shoot(WallpapersActivity::class.java, "wallpapers")
    @Test fun faq() = shoot(FaqActivity::class.java, "faq")
    @Test fun suite() = shoot(SuiteActivity::class.java, "suite")
    @Test fun launcherCompat() = shoot(LauncherCompatActivity::class.java, "launcher-compat")

    @Test
    fun settings() = shoot(SettingsActivity::class.java, "settings",
        ready = { it.findViewById<View>(R.id.set_audit_value).visibility == View.VISIBLE })

    @Test
    fun settingsDisplay() = shoot(SettingsActivity::class.java, "settings-display") {
        it.findViewById<View>(R.id.set_menu_look).requestFocus()
    }

    @Test
    fun inspector() = shoot(InspectorActivity::class.java, "inspector", {
        putExtra(InspectorActivity.EXTRA_DRAWABLE, "coreline_banner")
        putExtra(InspectorActivity.EXTRA_NAME, "Core Line")
        putExtra(InspectorActivity.EXTRA_CATEGORY, "Tools")
    }, ready = { it.text(R.id.inspector_status).isNotEmpty() })

    private fun rows(a: AuditorActivity) = a.findViewById<RecyclerView>(R.id.audit_list)

    @Test
    fun auditor() = shoot(AuditorActivity::class.java, "auditor", ready = { rows(it).childCount > 0 })

    @Test
    fun auditorQr() = shoot(AuditorActivity::class.java, "auditor-qr", ready = { rows(it).childCount > 0 }) { a ->
        val item = AppAudit.scan(app).items.first { it.label == "Photo Frame" }
        val show = AuditorActivity::class.java.getDeclaredMethod("showQr", AppAudit.Item::class.java)
        show.isAccessible = true
        show.invoke(a, item)
    }
}
