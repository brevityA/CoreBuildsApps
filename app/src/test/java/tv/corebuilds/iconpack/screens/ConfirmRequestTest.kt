package tv.corebuilds.iconpack.screens

import android.app.Application
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import tv.corebuilds.iconpack.AuditorActivity
import tv.corebuilds.iconpack.R
import java.time.Duration

/**
 * The confirm panel in front of an icon request: Send sends once, a double
 * press, Cancel and Back send nothing, and the fullest version (ten apps with
 * Premium) fits on a 1080p TV.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = ScreenHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConfirmRequestTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val note = "Scanned on Example TV 4K, Android 14, pack 2.7.4, Projectivy Launcher"

    @Before
    fun tv() = ScreenHarness.prepareTv()

    private fun on(block: (AuditorActivity) -> Unit) {
        ActivityScenario.launch<AuditorActivity>(Intent(app, AuditorActivity::class.java)).use { s ->
            s.onActivity { ScreenHarness.idle(); block(it) }
        }
    }

    private fun AuditorActivity.panel() = findViewById<View>(R.id.audit_confirm_panel)
    private fun AuditorActivity.click(id: Int) { findViewById<View>(id).performClick(); ScreenHarness.idle() }
    private fun settle() = ShadowSystemClock.advanceBy(Duration.ofSeconds(1))

    @Test
    fun `Send sends once and closes the panel`(): Unit = on { a ->
        var sent = 0
        a.showConfirm("Photo Frame", "com.example.photoframe/.MainActivity", note, false) { sent++ }
        ScreenHarness.idle()
        assertTrue(a.panel().isShown)
        assertEquals(R.id.audit_confirm_send, ScreenHarness.focused(a)?.id)
        assertFalse(a.findViewById<View>(R.id.audit_confirm_premium).isShown)
        assertEquals(note, a.findViewById<TextView>(R.id.audit_confirm_note).text.toString())
        a.click(R.id.audit_confirm_send)
        assertEquals("a double press on the row must not send", 0, sent)
        ScreenHarness.render(a, "confirm-one")
        settle()
        a.click(R.id.audit_confirm_send)
        a.click(R.id.audit_confirm_send)
        assertEquals(1, sent)
        assertFalse(a.panel().isShown)
    }

    @Test
    fun `Cancel and Back send nothing and stay on the screen`(): Unit = on { a ->
        var sent = 0
        for (leave in listOf<() -> Unit>(
            { a.click(R.id.audit_confirm_cancel) },
            { a.click(R.id.audit_back) },
            { a.onBackPressedDispatcher.onBackPressed(); ScreenHarness.idle() },
        )) {
            a.showConfirm("Photo Frame", "com.example.photoframe/.MainActivity", note, false) { sent++ }
            settle()
            leave()
            assertFalse(a.panel().isShown)
            assertFalse(a.isFinishing)
            a.click(R.id.audit_confirm_send)
        }
        assertEquals(0, sent)
    }

    @Test
    fun `ten apps with Premium fit on the screen`(): Unit = on { a ->
        val detail = (1..10).joinToString("\n") {
            "Example Application $it  com.example.application$it/com.example.application$it.ui.LauncherActivity"
        }
        a.showConfirm(app.getString(R.string.audit_confirm_batch_fmt, 10, 10, 3), detail, note, true) {}
        ScreenHarness.idle()
        ScreenHarness.render(a, "confirm-ten")
        val panel = a.panel() as ViewGroup
        val last = panel.getChildAt(panel.childCount - 1)
        assertTrue("buttons end at ${last.bottom}, panel is ${panel.height}", last.bottom <= panel.height)
        assertTrue("buttons are squashed", a.findViewById<View>(R.id.audit_confirm_send).height >= 80)
    }
}
