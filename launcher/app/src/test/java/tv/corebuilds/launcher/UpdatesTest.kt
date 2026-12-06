package tv.corebuilds.launcher

import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The installer's answer must reach Updates.ResultReceiver, or Android's confirmation never opens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdatesTest {
    @Test
    fun theInstallersAnswerReachesTheReceiver() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val receivers = app.packageManager.queryBroadcastReceivers(Updates.resultIntent(app), PackageManager.ResolveInfoFlags.of(0))
        assertEquals(listOf(Updates.ResultReceiver::class.java.name), receivers.map { it.activityInfo.name })
    }
}
