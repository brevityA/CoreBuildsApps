package tv.corebuilds.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Core Keys opens Core over the TV's Home once per start: a reconnect later in it must not close what is on screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BootOnceTest {
    private val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("boot_once_test", Context.MODE_PRIVATE)

    @Test
    fun onlyTheFirstConnectOfEachStart() {
        assertTrue(BootOnce.claim(prefs, 7))
        assertFalse(BootOnce.claim(prefs, 7))
        assertFalse(BootOnce.claim(prefs, 7))
        assertTrue(BootOnce.claim(prefs, 8))
        assertFalse(BootOnce.claim(prefs, 8))
    }

    @Test
    fun aTvThatDoesNotCountItsStartsStillOpensCore() {
        assertTrue(BootOnce.claim(prefs, -1))
        assertTrue(BootOnce.claim(prefs, -1))
    }
}
