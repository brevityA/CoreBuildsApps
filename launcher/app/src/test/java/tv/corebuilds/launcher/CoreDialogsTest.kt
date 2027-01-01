package tv.corebuilds.launcher

import android.app.AlertDialog
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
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
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast

/** Core's own messages, pop-ups and PIN pad. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
class CoreDialogsTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Before fun tv() = HomeHarness.prepareTv()

    private fun home(body: (LauncherActivity) -> Unit): Unit = ActivityScenario.launch(LauncherActivity::class.java).use { s ->
        s.onActivity { a -> HomeHarness.waitForApps(a); HomeHarness.settle(); body(a) }
    }

    private fun press(d: AlertDialog, code: Int) {
        d.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)); d.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)); HomeHarness.settle()
    }

    private fun key(d: AlertDialog, text: String) = HomeHarness.descendants(d.window!!.decorView).filterIsInstance<TextView>().first { it !is android.widget.EditText && it.text.toString() == text && it.isClickable && it.isShown }

    @Test
    fun aPinIsTypedOnThePadOrWithNumberKeys() = home { a ->
        val got = ArrayList<String>()
        a.pinDialog("PIN", "Enter it") { pin, _, field -> got += pin; field.setText("") }
        HomeHarness.settle()
        val d = ShadowDialog.getLatestDialog() as AlertDialog
        assertEquals("1", (d.currentFocus as TextView).text.toString())
        for (t in listOf("1", "9", "0", "4")) key(d, t).performClick()
        key(d, app.getString(android.R.string.ok)).performClick()
        // The remote's or a keyboard's own numbers, a wrong one taken back, then Enter.
        for (c in listOf(KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_5, KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_ENTER)) press(d, c)
        assertEquals(listOf("1904", "2586"), got)
        // No longer than a PIN can be.
        repeat(12) { key(d, "3").performClick() }
        key(d, app.getString(android.R.string.ok)).performClick()
        assertEquals("3".repeat(AppLock.MAX_DIGITS), got.last())
        // One OK, not the dialog's as well, and no keyboard.
        assertEquals(View.GONE, d.getButton(AlertDialog.BUTTON_POSITIVE).visibility)
        assertEquals(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN, d.window!!.attributes.softInputMode and 0xF)
        d.dismiss()
    }

    @Test
    fun aMessageIsCoresOverHomeAndAndroidsElsewhere() {
        home { a ->
            a.toast("That is 6 already")
            @Suppress("DEPRECATION") val view = ShadowToast.getLatestToast().view
            assertEquals("That is 6 already", (view as TextView).text.toString())
        }
        assertFalse(LauncherActivity.inFront)
        Notice.show(app, "From the background")
        // Android shows no drawn message for an app that is not in front.
        @Suppress("DEPRECATION") assertNull(ShadowToast.getLatestToast().view)
    }

    @Test
    fun widgetsSayWhenTheLayoutDoesNotShowThem() = home { a ->
        fun first() = a.widgetsPage().let { it to it.items.first() }
        a.updateSettings { it.copy(homeLayout = HomeLayout.ROWS) }
        assertEquals(0, first().first.start)
        for (layout in HomeLayout.entries - HomeLayout.ROWS) {
            a.updateSettings { it.copy(homeLayout = layout) }
            val (page, notice) = first()
            assertTrue(a.homeLayoutLabel(layout) in notice.title)
            assertEquals("opens on the first switch, not the notice", 1, page.start)
            notice.onSelect()
            assertEquals(HomeLayout.ROWS, a.state.settings.homeLayout)
        }
    }
}
