package tv.corebuilds.launcher

import android.app.Application
import android.content.Context
import android.graphics.Rect
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.corebuilds.launcher.HomeHarness.focused
import tv.corebuilds.launcher.HomeHarness.press

/** Holding OK on an app: a small menu beside its card, and the page with the rest of its settings. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppMenuTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext<Application>()

    @Before fun tv() = HomeHarness.prepareTv()

    private fun home(block: (LauncherActivity) -> Unit) {
        ActivityScenario.launch(LauncherActivity::class.java).use { s -> s.onActivity { HomeHarness.waitForApps(it); block(it) } }
    }

    private fun panel(a: LauncherActivity) = HomeHarness.descendants(a.window.decorView).filterIsInstance<SidePanel>().single()
    private fun titles(p: SidePanel) = HomeHarness.descendants(p).filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }.toList()
    private fun s(id: Int) = context.getString(id)
    private fun at(v: View) = Rect().also { v.getGlobalVisibleRect(it) }

    private fun hold(a: LauncherActivity, card: View = focused(a)!!): SidePanel {
        card.performLongClick()
        HomeHarness.settle()
        return panel(a)
    }

    private fun row(p: SidePanel, id: Int) = HomeHarness.descendants(p).first { it.isFocusable && it.contentDescription?.toString().orEmpty().startsWith(s(id)) }

    /** As the remote does it: to the row, then OK. */
    private fun ok(p: SidePanel, id: Int) { row(p, id).let { it.requestFocus(); HomeHarness.settle(); it.performClick() }; HomeHarness.settle() }
    private fun more(p: SidePanel) = ok(p, R.string.app_more_title)

    @Test fun theMenuSitsBesideTheCardAndNeverOverIt() = home { a ->
        val card = focused(a) as AppCard
        val p = hold(a, card)
        assertEquals(PanelForm.MENU, p.form)
        assertEquals("Home stays at its size", false, a.staged)
        val lit = HomeHarness.descendants(p).filterIsInstance<AppCard>().single()
        assertEquals(card.app.packageName, lit.app.packageName)
        assertEquals("the lit card is exactly over the real one", card.width to card.height, lit.width to lit.height)
        val first = at(row(p, R.string.option_open))
        val last = at(row(p, R.string.app_more_title))
        assertFalse("menu over its card", Rect.intersects(Rect(first).apply { union(last) }, at(lit)))
        assertTrue("whole on the screen: $first $last", first.top > 0 && last.bottom < a.window.decorView.height && first.left > 0 && first.right < a.window.decorView.width)
        HomeHarness.render(a, "app-menu")
    }

    @Test fun theLastCardInARowHasItsMenuOnTheLeft() = home { a ->
        val card = HomeHarness.cards(a).filterIsInstance<AppCard>().filter { it.isShown }.maxBy { at(it).right }
        card.requestFocus(); HomeHarness.settle()
        val p = hold(a, card)
        val lit = at(HomeHarness.descendants(p).filterIsInstance<AppCard>().single())
        val menu = at(row(p, R.string.option_open))
        if (lit.right + a.dp(SidePanel.MENU_WIDTH_DP + 42) > a.window.decorView.width) assertTrue("$menu left of $lit", menu.right <= lit.left)
        assertTrue(menu.right <= a.window.decorView.width)
    }

    @Test fun backGoesFromThePageToTheMenuToTheCard() = home { a ->
        val card = focused(a) as AppCard
        val p = hold(a, card)
        more(p)
        assertEquals(PanelForm.BOARD, p.form)
        assertEquals(card.app.label, p.topTitle())
        a.handleBack(); HomeHarness.settle()
        assertEquals(PanelForm.MENU, p.form)
        assertSame("back on More settings", row(p, R.string.app_more_title), focused(a))
        a.handleBack(); HomeHarness.settle()
        assertFalse(p.isOpen)
        assertEquals(PanelForm.SHEET, p.form)
        assertSame(card, focused(a))
    }

    @Test fun everySettingOfTheOldListIsInTheMenuOrThePage() = home { a ->
        val p = hold(a)
        val seen = titles(p).toMutableSet()
        more(p)
        seen += titles(p)
        HomeHarness.render(a, "app-page")
        ok(p, R.string.app_section_every)
        seen += titles(p)
        for (id in listOf(R.string.option_open, R.string.app_name_title, R.string.option_change_artwork, R.string.app_launch_title, R.string.option_remove_favourite,
            R.string.folder_option_add, R.string.lock_add, R.string.tidy_keep_list, R.string.option_hide, R.string.option_double_press, R.string.option_stack, R.string.option_scene,
            R.string.option_app_info, R.string.row_settings, R.string.option_move, R.string.option_sort_row, R.string.option_move_row, R.string.option_remove_row,
            R.string.option_style_cards, R.string.option_style_rows)) assertTrue("${s(id)} in $seen", s(id) in seen)
    }

    @Test fun theArrowsReachEverythingOnThePage() = home { a ->
        val p = hold(a)
        more(p)
        assertSame("starts on the first setting", row(p, R.string.app_name_title), focused(a))
        val seen = HashSet<View>()
        fun go(key: Int) { press(a, key); HomeHarness.settle(); assertTrue("focus left the page", p.hasFocus()); seen += focused(a)!! }
        // Down and up each column, then along the buttons.
        repeat(3) { column ->
            repeat(6) { go(KeyEvent.KEYCODE_DPAD_DOWN) }
            repeat(6) { go(KeyEvent.KEYCODE_DPAD_UP) }
            assertTrue("Up ends on the buttons", at(focused(a)!!).top < at(row(p, R.string.app_name_title)).top)
            repeat(3) { go(KeyEvent.KEYCODE_DPAD_LEFT) }
            repeat(column) { go(KeyEvent.KEYCODE_DPAD_RIGHT) }
            go(KeyEvent.KEYCODE_DPAD_DOWN)
            if (column < 2) go(KeyEvent.KEYCODE_DPAD_RIGHT)
        }
        repeat(8) { go(KeyEvent.KEYCODE_DPAD_UP) }
        repeat(3) { go(KeyEvent.KEYCODE_DPAD_LEFT) }
        repeat(3) { go(KeyEvent.KEYCODE_DPAD_RIGHT) }
        val all = HomeHarness.descendants(p).filter { it.isFocusable && it.isShown && it.isClickable && it.contentDescription != null && it !is AppCard }.toSet()
        assertEquals("never reached: ${(all - seen).map { it.contentDescription }}", emptySet<View>(), all - seen)
    }

    @Test fun leftAndRightWalkThePageAndOkChangesTheValue() = home { a ->
        val pkg = (focused(a) as AppCard).app.packageName
        val p = hold(a)
        more(p)
        row(p, R.string.app_launch_title).requestFocus(); HomeHarness.settle()
        press(a, KeyEvent.KEYCODE_DPAD_RIGHT); HomeHarness.settle()
        assertEquals("Right only moves", null, AppTweaks.launch(a, pkg))
        row(p, R.string.app_launch_title).let { it.requestFocus(); it.performClick() }; HomeHarness.settle()
        assertEquals(LaunchStyle.entries.first(), AppTweaks.launch(a, pkg))
        assertSame("still on it", row(p, R.string.app_launch_title), focused(a))
        row(p, R.string.app_launch_title).performLongClick(); HomeHarness.settle()
        assertEquals("a held OK puts it back", null, AppTweaks.launch(a, pkg))
    }

    @Test fun aSheetOpenedFromThePageMakesRoomAndBackPutsHomeBack() = home { a ->
        val p = hold(a)
        more(p)
        ok(p, R.string.row_settings)
        assertEquals(PanelForm.SHEET, p.form)
        assertEquals(a.state.settings.livePreview, a.staged)
        a.handleBack(); HomeHarness.settle()
        assertEquals(PanelForm.BOARD, p.form)
        assertFalse(a.staged)
        assertSame(row(p, R.string.row_settings), focused(a))
        a.handleBack(); a.handleBack(); HomeHarness.settle()
        // And Customise still opens as the sheet it was.
        a.openCustomise(); HomeHarness.settle()
        assertEquals(PanelForm.SHEET, p.form)
        assertTrue(at(HomeHarness.descendants(p).first { it.isFocused }).left > a.window.decorView.width / 2)
    }
}
