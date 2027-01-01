package tv.corebuilds.iconpack.screens

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.recyclerview.widget.RecyclerView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.corebuilds.iconpack.Plus
import tv.corebuilds.iconpack.PlusState
import tv.corebuilds.iconpack.PlusStore
import tv.corebuilds.iconpack.R
import tv.corebuilds.iconpack.RequestsActivity
import tv.corebuilds.iconpack.SettingsActivity
import tv.corebuilds.iconpack.SupportActivity
import tv.corebuilds.iconpack.WallpapersActivity

/** The Core Premium page, walked with a remote in every state Google Play can put it in. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = ScreenHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PremiumPageTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val cards = listOf(R.id.premium_walls, R.id.premium_loop, R.id.premium_night,
                               R.id.premium_projectivy, R.id.premium_priority, R.id.premium_requests)

    @Before
    fun tv() {
        assumeTrue("Google Play build only", PlusStore.AVAILABLE)
        ScreenHarness.prepareTv()
    }

    /** As a confirmed purchase leaves this TV. */
    private fun own() = app.getSharedPreferences("plus", Context.MODE_PRIVATE).edit()
        .putString("purchase_token", "test").commit()

    private fun on(state: PlusState?, asked: Plus.Extra? = null, owned: Boolean = false, block: (SupportActivity) -> Unit) {
        val intent = Intent(app, SupportActivity::class.java).putExtra(SupportActivity.EXTRA_FOR, asked?.key)
        ActivityScenario.launch<SupportActivity>(intent).use { scenario ->
            scenario.onActivity { a ->
                ScreenHarness.idle()
                // After the page's own first answer, which may be "not bought".
                if (owned) own()
                a.show(state)
                block(a)
            }
        }
    }

    private fun SupportActivity.show(state: PlusState?) {
        val render = SupportActivity::class.java.getDeclaredMethod("render", PlusState::class.java)
        render.isAccessible = true
        render.invoke(this, state)
        ScreenHarness.idle()
    }

    private fun SupportActivity.says(id: Int) = findViewById<TextView>(id).text.toString()
    private fun SupportActivity.focused() = ScreenHarness.focused(this)?.id ?: View.NO_ID
    private fun SupportActivity.shown(id: Int) = findViewById<View>(id).visibility == View.VISIBLE
    private fun SupportActivity.press(key: Int) = ScreenHarness.press(this, key)
    private fun SupportActivity.name(id: Int) = if (id == View.NO_ID) "nothing" else resources.getResourceEntryName(id)
    private fun SupportActivity.assertFocus(id: Int) = assertEquals(name(id), name(focused()))
    private fun SupportActivity.click(id: Int) { findViewById<View>(id).performClick(); ScreenHarness.idle() }

    @Test
    fun `for sale it opens on the buy button and a remote reaches everything`() = on(PlusState.ForSale("$4.99")) { a ->
        a.assertFocus(R.id.premium_first)
        assertTrue("$4.99" in a.says(R.id.premium_first))
        a.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        a.assertFocus(R.id.premium_second)
        a.press(KeyEvent.KEYCODE_DPAD_UP)
        a.assertFocus(R.id.support_back)
        a.press(KeyEvent.KEYCODE_DPAD_DOWN)
        a.assertFocus(R.id.premium_first)
        a.press(KeyEvent.KEYCODE_DPAD_DOWN)
        for (id in cards) {
            a.assertFocus(id)
            a.press(KeyEvent.KEYCODE_DPAD_RIGHT)
        }
        a.assertFocus(cards.last())
        a.press(KeyEvent.KEYCODE_DPAD_UP)
        a.assertFocus(R.id.premium_first)
    }

    @Test
    fun `the card under the cursor describes itself and the buttons do not move`() = on(PlusState.ForSale("$4.99")) { a ->
        val offer = a.says(R.id.premium_title)
        val top = a.findViewById<View>(R.id.premium_first).top
        for (id in cards) {
            a.findViewById<View>(id).requestFocus()
            ScreenHarness.idle()
            assertEquals(a.findViewById<View>(id).findViewById<TextView>(R.id.premium_card_title).text.toString(),
                         a.says(R.id.premium_title))
            assertEquals(top, a.findViewById<View>(R.id.premium_first).top)
        }
        a.findViewById<View>(R.id.premium_first).requestFocus()
        assertEquals(offer, a.says(R.id.premium_title))
    }

    @Test
    fun `a locked control's page names it and offers the trial first`() =
        on(PlusState.ForSale("$4.99"), Plus.Extra.NIGHT) { a ->
            assertEquals(a.getString(R.string.plus_feature_night_locked), a.says(R.id.premium_title))
            a.assertFocus(R.id.premium_first)
            assertEquals(a.getString(R.string.plus_trial_button), a.says(R.id.premium_first))
            a.click(R.id.premium_first)
            assertTrue(Plus.active(a))
            // On now: the cursor is on the extra that was asked for, and OK opens it.
            a.assertFocus(R.id.premium_night)
            a.click(R.id.premium_night)
            val next = shadowOf(a).nextStartedActivity
            assertEquals(SettingsActivity::class.java.name, next.component?.className)
            assertEquals("night", next.getStringExtra(SettingsActivity.EXTRA_PLUS_ROW))
        }

    @Test
    fun `priority is not in the trial, so buying comes first`() =
        on(PlusState.ForSale("$4.99"), Plus.Extra.PRIORITY) { a ->
            assertTrue("$4.99" in a.says(R.id.premium_first))
            Plus.startTrial(a)
            a.show(PlusState.ForSale("$4.99"))
            a.click(R.id.premium_priority)
            assertNull("priority stays shut in the trial", shadowOf(a).nextStartedActivity)
            a.assertFocus(R.id.premium_first)
        }

    @Test
    fun `an owner is never told Premium is unavailable`() {
        for (state in listOf(PlusState.Loading, PlusState.Away, PlusState.Unavailable(), PlusState.Owned)) on(state, owned = true) { a ->
            assertEquals("$state", a.getString(R.string.plus_owned_title), a.says(R.id.premium_title))
            assertFalse(a.shown(R.id.premium_first))
            a.assertFocus(R.id.premium_walls)
            a.click(R.id.premium_walls)
            val walls = shadowOf(a).nextStartedActivity
            assertEquals(WallpapersActivity::class.java.name, walls.component?.className)
            assertTrue(walls.getBooleanExtra(WallpapersActivity.EXTRA_PREMIUM, false))
            a.click(R.id.premium_requests)
            assertEquals(RequestsActivity::class.java.name, shadowOf(a).nextStartedActivity.component?.className)
        }
    }

    @Test
    fun `when Google Play is away the page can try again`() = on(PlusState.Away) { a ->
        assertEquals(a.getString(R.string.plus_away_title), a.says(R.id.premium_title))
        assertEquals(a.getString(R.string.plus_retry_button), a.says(R.id.premium_first))
        a.assertFocus(R.id.premium_first)
        a.show(PlusState.ForSale("$4.99"))
        a.assertFocus(R.id.premium_first)
        assertTrue("$4.99" in a.says(R.id.premium_first))
    }

    @Test
    fun `an answer that arrives later does not move the cursor`() = on(PlusState.ForSale("$4.99")) { a ->
        a.findViewById<View>(R.id.premium_night).requestFocus()
        a.show(PlusState.ForSale("$4.99"))
        a.assertFocus(R.id.premium_night)
    }

    @Test
    fun `buying hands the cursor to the extras`() = on(PlusState.ForSale("$4.99")) { a ->
        a.assertFocus(R.id.premium_first)
        own()
        a.show(PlusState.Owned)
        a.assertFocus(R.id.premium_walls)
    }

    @Test
    fun `nothing is cut off, in any state, at either text size`() {
        val states = listOf(PlusState.Loading, PlusState.ForSale("CA$14.99"), PlusState.Pending, PlusState.Owned,
                            PlusState.Away, PlusState.Unavailable(), PlusState.Unavailable(notSoldHere = true), null)
        for (scale in listOf(1f, 1.3f)) {
            RuntimeEnvironment.setFontScale(scale)
            for (asked in listOf(null, Plus.Extra.NIGHT)) for (state in states) on(state, asked) { a ->
                for (look in listOf(View.NO_ID) + cards) {
                    if (look != View.NO_ID) a.findViewById<View>(look).requestFocus()
                    ScreenHarness.idle()
                    val where = "$state, asked $asked, on ${a.name(look)}, at $scale"
                    val body = a.findViewById<TextView>(R.id.premium_body)
                    assertTrue("the words run into the buttons: $where",
                               body.bottom <= (body.parent as View).height)
                    for (id in listOf(R.id.premium_title, R.id.premium_body, R.id.premium_note,
                                      R.id.premium_first, R.id.premium_second) + cards) {
                        val view = a.findViewById<View>(id)
                        if (view.visibility != View.VISIBLE) continue
                        val seen = Rect()
                        assertTrue("${a.name(id)} is off the screen: $where",
                                   view.getGlobalVisibleRect(seen) && seen.height() >= view.height && seen.width() >= view.width)
                        if (view is TextView) assertTrue("${a.name(id)} is cut short: $where",
                            (0 until view.layout.lineCount).all { view.layout.getEllipsisCount(it) == 0 } &&
                                view.layout.height <= view.height + 2)
                    }
                }
            }
        }
    }

    @Test
    fun `a card's screen opens where the card says`() {
        val rows = mapOf(Plus.Extra.LOOP to R.id.set_rotate_row, Plus.Extra.NIGHT to R.id.set_night_row,
                         Plus.Extra.PROJECTIVY to R.id.set_walls_row)
        for ((extra, row) in rows) {
            val intent = Intent(app, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_PLUS_ROW, extra.key)
            ActivityScenario.launch<SettingsActivity>(intent).use { s ->
                s.onActivity { a ->
                    ScreenHarness.idle()
                    assertEquals(a.resources.getResourceEntryName(row),
                                 ScreenHarness.focused(a)?.let { a.resources.getResourceEntryName(it.id) })
                }
            }
        }
        val walls = Intent(app, WallpapersActivity::class.java).putExtra(WallpapersActivity.EXTRA_PREMIUM, true)
        ActivityScenario.launch<WallpapersActivity>(walls).use { s ->
            s.onActivity { a ->
                ScreenHarness.idle()
                assertEquals(24, a.findViewById<RecyclerView>(R.id.wp_grid).adapter!!.itemCount)
            }
        }
    }

    /** Pictures of the states for a person to look at; written beside the other screens' renders. */
    @Test
    fun pictures() {
        fun shoot(name: String, state: PlusState?, asked: Plus.Extra? = null, look: Int = View.NO_ID,
                  owned: Boolean = false) =
            on(state, asked, owned) { a ->
                if (look != View.NO_ID) a.findViewById<View>(look).requestFocus()
                // The pictures are read on another thread.
                repeat(20) { Thread.sleep(25); ScreenHarness.idle() }
                assertTrue(ScreenHarness.render(a, "premium-$name").length() > 0)
            }
        shoot("sale", PlusState.ForSale("$4.99"))
        shoot("look", PlusState.ForSale("$4.99"), look = R.id.premium_walls)
        shoot("locked", PlusState.ForSale("$4.99"), Plus.Extra.NIGHT)
        shoot("away", PlusState.Away)
        shoot("tv", PlusState.Unavailable())
        RuntimeEnvironment.setFontScale(1.3f)
        shoot("sale-large-text", PlusState.ForSale("$4.99"), Plus.Extra.NIGHT)
        RuntimeEnvironment.setFontScale(1f)
        shoot("owned", PlusState.Owned, owned = true)
    }
}
