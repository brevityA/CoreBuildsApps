package tv.corebuilds.eq.companion

import android.app.Application
import android.content.Context
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.corebuilds.eq.R
import tv.corebuilds.eq.ui.screens.ScreenHarness
import java.util.Base64

/** Found by tools/core_eq_walk.py: its second run could not pair, because the first one had. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = ScreenHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CompanionRepairTest {

    private fun codeStays(paired: Boolean) {
        ScreenHarness.prepareTv()
        val prefs = ApplicationProvider.getApplicationContext<Application>()
            .getSharedPreferences("core_eq_companion", Context.MODE_PRIVATE)
        prefs.edit().clear().apply {
            if (paired) {
                putString("paired_phone_token", Base64.getEncoder().encodeToString(ByteArray(CompanionCrypto.TOKEN_BYTES) { 1 }))
                putString("paired_phone_name", "Old phone")
            }
        }.commit()
        ActivityScenario.launch(CompanionActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                ScreenHarness.idle()
                assertEquals(paired, activity.findViewById<View>(R.id.btn_companion_revoke).isEnabled)
                activity.findViewById<View>(R.id.btn_companion_start).performClick()
                ScreenHarness.idle()
                assertTrue("the code was hidden again", activity.findViewById<View>(R.id.btn_companion_stop).isEnabled)
            }
        }
    }

    @Test fun `a first phone gets a code`() = codeStays(paired = false)

    @Test fun `a second phone gets a code while the first is still paired`() = codeStays(paired = true)
}
