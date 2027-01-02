package tv.corebuilds.launcher

import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every page under Customise, drawn in every language Core has: no name, value or note may be cut short or split inside a word. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LanguageFitTest(private val tag: String) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun languages() = CoreLanguage.TAGS.map { arrayOf<Any>(it) }
    }

    @Test
    fun everySettingsPageFits() {
        RuntimeEnvironment.setQualifiers("+$tag")
        HomeHarness.prepareTv()
        ActivityScenario.launch(LauncherActivity::class.java).use { s ->
            s.onActivity { a ->
                HomeHarness.waitForApps(a, expectCards = false)
                val panel = HomeHarness.descendants(a.window.decorView).filterIsInstance<SidePanel>().single()
                val pages = ArrayList<PanelPage>()
                panel.crawl({ a.customisePage() }, each = { pages += it })
                assertTrue("only ${pages.size} pages", pages.size > 60)
                val cut = LinkedHashSet<String>()
                for (page in pages) {
                    // An A to Z list is apps' own names.
                    panel.open { if (page.rail) page.copy(items = page.items.take(1)) else page }
                    HomeHarness.settle()
                    for (t in HomeHarness.descendants(panel).filterIsInstance<TextView>()) fault(t)?.let { cut += "${page.title} › $it" }
                }
                // An app's own menu and page are not under Customise.
                panel.close(); HomeHarness.settle()
                HomeHarness.cards(a).first { it is AppCard && it.kind == RowKind.FAVOURITES }.performLongClick(); HomeHarness.settle()
                for (step in listOf("app menu", "app page")) {
                    for (t in HomeHarness.descendants(panel).filterIsInstance<TextView>()) fault(t)?.let { cut += "$step › $it" }
                    if (step == "app menu") HomeHarness.descendants(panel).first { it.contentDescription?.startsWith(a.getString(R.string.app_more_title)) == true }.performClick()
                    HomeHarness.settle()
                }
                assertEquals(PanelForm.BOARD, panel.form)
                HomeHarness.render(a, "app-page-$tag")
                java.io.File("build/language-fit").apply { mkdirs() }.resolve("$tag.txt").writeText("${pages.size} pages\n" + cut.joinToString("\n"))
                assertEquals("$tag:\n" + cut.joinToString("\n"), 0, cut.size)
            }
        }
    }

    private fun fault(t: TextView): String? {
        val l = t.layout ?: return null
        // A command to type and an app's own name are not ours to shorten.
        if (!t.isShown || l.lineCount == 0 || t.text.startsWith("adb ") || t.text.toString() in HomeHarness.ALL_APPS.map { it.label }) return null
        val text = l.text
        if (l.getEllipsisCount(l.lineCount - 1) > 0) return "cut: ${t.text}"
        for (i in 0 until l.lineCount - 1) {
            val end = l.getLineEnd(i)
            if (end in 1 until text.length && text[end - 1].isLetter() && text[end].isLetter()) return "split: ${t.text}"
        }
        return null
    }
}
