package tv.corebuilds.launcher

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The update card's buttons stay on screen however long the release notes are. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
class UpdatePromptTest {
    /** Text comes out smaller here than on a TV, so a shorter screen stands in for the difference. */
    private fun prompt(heightDp: Int, notes: Int): UpdatePrompt {
        val c = ApplicationProvider.getApplicationContext<Context>()
        c.setTheme(R.style.Theme_CoreBuildsLauncher)
        val list = (1..notes).map { Updates.Note("Note $it", "A detail long enough to need a second line in its column, as most of them are in a release") }
        val p = UpdatePrompt(c)
        val home = FrameLayout(c).apply { addView(p) }
        fun lay() {
            val w = c.dp(960); val h = c.dp(heightDp)
            home.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            home.layout(0, 0, w, h)
        }
        lay()
        p.show("NEW", "Core 1.0 is out", "You have 0.9", list, list,
            listOf(UpdatePrompt.Action("Update now", true) {}, UpdatePrompt.Action("Later", false) {}))
        lay()
        return p
    }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    @Test
    fun longNotesNeverPushTheButtonsOffTheScreen() {
        for (height in listOf(540, 440, 360)) {
            val p = prompt(height, 8)
            val card = p.getChildAt(0) as ViewGroup
            val row = card.getChildAt(card.childCount - 1) as ViewGroup
            assertTrue("card inside the screen at $height dp", card.top >= 0 && card.bottom <= p.height)
            assertTrue("buttons whole at $height dp", row.getChildAt(0).height > p.context.dp(24))
            assertTrue("buttons inside the card at $height dp", row.bottom <= card.height)
            assertTrue(texts(p).containsAll(listOf("Update now", "Later")))
        }
    }

    @Test
    fun notesThatFitAreAllShown() {
        val shown = texts(prompt(540, 3))
        assertEquals(6, shown.count { it.startsWith("Note ") })
    }

    @Test
    fun whatIsLeftOutIsCounted() {
        val p = prompt(400, 8)
        val each = texts(p).count { it.startsWith("Note ") } / 2
        assertTrue("fewer than the four that fit on a roomy screen: $each", each < 4)
        assertTrue(p.context.getString(R.string.update_prompt_more, 8 - each) in texts(p))
    }
}
