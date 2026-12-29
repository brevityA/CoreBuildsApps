package tv.corebuilds.launcher

import android.content.Context
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Restart Core, and what tells Core Keys that Core is being replaced. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RestartTest {
    private val app: Context = RuntimeEnvironment.getApplication()
    private fun bridge() = app.getSharedPreferences(Bridge.PREFS, Context.MODE_PRIVATE)

    /** The main thread is this one, busy waiting: a stuck screen must not hold a restart up. */
    @Test fun endsWithoutTheMainThread() {
        val ended = CountDownLatch(1)
        Restart.end(app) { ended.countDown() }
        assertTrue(ended.await(5, TimeUnit.SECONDS))
    }

    @Test fun aChangeJustMadeIsKept() {
        val p = app.getSharedPreferences("restart_probe", Context.MODE_PRIVATE)
        p.edit().putString("a", "1").commit()
        p.edit().putString("a", "2").apply()
        Restart.save(app)
        assertEquals("2", p.getString("a", null))
        val file = java.io.File(app.applicationInfo.dataDir, "shared_prefs/restart_probe.xml")
        assertTrue(file.readText().contains(">2<"))
    }

    @Test fun anUpdateIsKnownWhileItRunsAndOverAfter() {
        assertFalse(Bridge.isUpdating(Bridge.updatingSince(bridge())))
        Bridge.updating(app, true)
        assertTrue(Bridge.isUpdating(Bridge.updatingSince(bridge())))
        Bridge.updating(app, false)
        assertFalse(Bridge.isUpdating(Bridge.updatingSince(bridge())))
    }

    /** A question nobody answered must not cover the TV's Home for ever, nor a clock set back. */
    @Test fun anOldUpdateDoesNotCount() {
        val now = System.currentTimeMillis()
        assertFalse(Bridge.isUpdating(now - 6 * 60_000L))
        assertFalse(Bridge.isUpdating(now + 60_000L))
    }

    @Test fun quickSettingsHasTheTile() {
        assertTrue(QsTile.RESTART in QsConfig.read(app).shown)
    }
}
