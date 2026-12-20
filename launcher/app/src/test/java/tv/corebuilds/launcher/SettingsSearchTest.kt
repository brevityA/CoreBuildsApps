package tv.corebuilds.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings search: Customise is read row by row without showing or doing anything, and a found row is remembered with its route. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsSearchTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun row(title: String, meta: String? = null, trail: List<String> = listOf("Customise", "Look"), path: List<Int> = listOf(0, 3)) =
        SmartSearch.SettingRow(title, meta, trail, path, trail)

    @Test
    fun aSettingIsFoundByNameAndByItsDescription() {
        val rows = listOf(
            row("Card size"),
            row("Clock style", trail = listOf("Customise", "Top bar")),
            row("Show names", meta = "The app's name under its card"),
        )
        val byName = SmartSearch.search(context, "card", emptyList(), emptyList(), rows)
        assertTrue(byName.any { it.title == "Card size" && it.kind == SmartSearch.Kind.CORE && it.meta == "Customise${SmartSearch.TRAIL}Look" })
        val byMeta = SmartSearch.search(context, "name", emptyList(), emptyList(), rows)
        assertTrue(byMeta.any { it.title == "Show names" })
        // One letter is too little to list settings.
        assertTrue(SmartSearch.settingResults("c", rows).isEmpty())
    }

    @Test
    fun anAppOutranksASettingOfTheSameName() {
        val results = SmartSearch.search(context, "clock", listOf(SmartSearch.AppEntry("a.clock", "Clock")), emptyList(), listOf(row("Clock")))
        assertEquals(SmartSearch.Kind.APP, results.first().kind)
        assertTrue(results.any { it.kind == SmartSearch.Kind.CORE && it.title == "Clock" })
    }

    @Test
    fun aFoundSettingIsRememberedWithItsRoute() {
        val r = SmartSearch.settingResults("card", listOf(row("Card size", trail = listOf("Customise", "Look", "Cards"), path = listOf(1, 4, 2)))).single()
        val back = SmartSearch.decode(SmartSearch.encode(r)!!)!!
        assertEquals(SmartSearch.Target.CoreSetting(listOf(1, 4, 2), listOf("Customise", "Look", "Cards")), back.target)
        assertEquals(r.meta, back.meta)
        assertEquals(null, SmartSearch.decode("CORE\u001FX\u001F\u001Fset:1,x\u001EA\u001EB"))
    }

    @Test
    fun theCrawlReadsEveryPageAndRunsNothingElse() {
        val panel = SidePanel(context)
        var sideEffects = 0
        fun leaf() = PanelPage("E", "Cards", items = listOf(PanelItem("Card size") {}, PanelItem("Opacity") { sideEffects++ }))
        fun root() = PanelPage("E", "Customise", items = listOf(
            PanelItem("Look", kind = ItemKind.NAV) { panel.push { leaf() } ; sideEffects++ },
            PanelItem("Guide", kind = ItemKind.NAV) { panel.close(); sideEffects++ },
            PanelItem("Lock", kind = ItemKind.NAV) { if (panel.crawling) throw SidePanel.CrawlStop; sideEffects++ },
            PanelItem("Apps", kind = ItemKind.NAV) { panel.push { PanelPage("E", "Apps", items = listOf(PanelItem("Netflix", kind = ItemKind.NAV) { panel.push { leaf() } }), rail = true) } },
        ))
        val found = panel.crawl({ root() })
        assertEquals(0, sideEffects)
        assertFalse(panel.crawling)
        assertFalse(panel.isOpen)
        val size = found.single { it.title == "Card size" && it.trail == listOf("Customise", "Cards") }
        assertEquals(listOf(0, 0), size.path.toList())
        assertEquals(listOf("Customise", "Cards"), size.names.toList())
        // An A–Z list is listed but not walked into.
        assertTrue(found.any { it.title == "Netflix" })
        assertEquals(1, found.count { it.title == "Card size" })
    }

    /**
     * Every NAV row in Customise either only opens a page, or its first step is one the crawl stops at.
     * A new row that does something else first must add its own `panel.crawling` guard.
     */
    @Test
    fun everyNavRowIsSafeToCrawl() {
        val src = java.io.File("src/main/java/tv/corebuilds/launcher/LauncherActivity.kt").readText()
        val safe = listOf("panel.close()", "withPin {", "openFolderArtPicker(", "openInputArtPicker(", "folderPickFrom =", "if (!panel.crawling)", "if (!openSettingsAction(", "withProfilePin(")
        val unsafe = ArrayList<String>()
        Regex("kind = ItemKind\\.NAV").findAll(src).forEach { m ->
            var i = m.range.last + 1
            var depth = 0
            while (i < src.length) {
                val c = src[i]
                if (c == '(') depth++ else if (c == ')') { if (depth == 0) break; depth-- }
                i++
            }
            val open = src.indexOf('{', i)
            var d = 0
            var j = open
            while (true) {
                if (src[j] == '{') d++ else if (src[j] == '}') { d--; if (d == 0) break }
                j++
            }
            val body = src.substring(open + 1, j).trim().replace(Regex("\\s+"), " ")
            val pure = Regex("panel\\.push \\{ \\w+\\([^)]*\\) \\}").matches(body)
            if (!pure && safe.none { body.startsWith(it) }) unsafe += body.take(120)
        }
        assertTrue("NAV rows the crawl could run: $unsafe", unsafe.isEmpty())
    }
}
