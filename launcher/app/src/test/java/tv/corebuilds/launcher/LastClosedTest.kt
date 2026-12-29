package tv.corebuilds.launcher

import android.app.ActivityManager.RunningAppProcessInfo
import android.app.ApplicationExitInfo
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Why Core last closed: the right end, the right words, and nothing private in them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LastClosedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun record(at: Long, why: LastClosed.Why, error: String = "") = LastClosed.Record(at, why, "", error)

    @Test
    fun aCrashIsNotedAndReadBack() {
        LastClosed.note(context, IllegalStateException("no rows"), 1234L)
        val r = LastClosed.read(context)
        assertNotNull(r)
        assertEquals(1234L, r!!.at)
        assertEquals(LastClosed.Why.ERROR, r.why)
        assertTrue(r.error.startsWith("java.lang.IllegalStateException: no rows"))
        assertTrue(LastClosed.report(context, r).contains("no rows"))
    }

    @Test
    fun addressesNeverReachTheNote() {
        val said = LastClosed.clean("failed: http://tv.example/get.php?username=me&password=secret at once, content://media/7 too")
        assertFalse(said.contains("secret"))
        assertFalse(said.contains("example"))
        assertEquals("failed: (address) at once, (address) too", said)
    }

    @Test
    fun onlyEndsNobodyAskedForAreReported() {
        val front = RunningAppProcessInfo.IMPORTANCE_FOREGROUND
        val cached = RunningAppProcessInfo.IMPORTANCE_CACHED
        assertEquals(LastClosed.Why.ERROR, LastClosed.why(ApplicationExitInfo.REASON_CRASH, front))
        assertEquals(LastClosed.Why.ERROR, LastClosed.why(ApplicationExitInfo.REASON_CRASH_NATIVE, front))
        assertEquals(LastClosed.Why.FROZE, LastClosed.why(ApplicationExitInfo.REASON_ANR, front))
        assertEquals(LastClosed.Why.MEMORY, LastClosed.why(ApplicationExitInfo.REASON_LOW_MEMORY, front))
        // Making room while a film plays is what Android is meant to do.
        assertNull(LastClosed.why(ApplicationExitInfo.REASON_LOW_MEMORY, cached))
        for (r in listOf(ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_EXIT_SELF,
            ApplicationExitInfo.REASON_PERMISSION_CHANGE, ApplicationExitInfo.REASON_DEPENDENCY_DIED)) assertNull("$r", LastClosed.why(r, front))
    }

    @Test
    fun theNoteWinsForTheSameCrashAndTheNewerOneOtherwise() {
        val note = record(100_000L, LastClosed.Why.ERROR, "the error")
        assertEquals(note, LastClosed.newest(note, record(100_300L, LastClosed.Why.ERROR, "crash")))
        val froze = record(100_300L, LastClosed.Why.FROZE)
        assertEquals(froze, LastClosed.newest(note, froze))
        assertEquals(note, LastClosed.newest(note, record(50_000L, LastClosed.Why.FROZE)))
        assertEquals(froze, LastClosed.newest(null, froze))
        assertNull(LastClosed.newest(null, null))
    }

    @Test
    fun aFreezeShowsWhatTheMainThreadWasDoing() {
        val trace = """
            |----- pid 1 -----
            |"Signal Catcher" daemon
            |  at elsewhere.Thing.run(Thing.kt:1)
            |
            |"main" prio=5 tid=1 Sleeping
            |  | group="main"
            |  at java.lang.Thread.sleep(Native method)
            |  at tv.corebuilds.launcher.LauncherActivity.onResume(LauncherActivity.kt:300)
            |
            |"other" prio=5
            |  at elsewhere.Other.run(Other.kt:1)
        """.trimMargin()
        val main = LastClosed.mainThread(trace.lineSequence())
        assertFalse(main.contains("elsewhere"))
        assertEquals("LauncherActivity.onResume(LauncherActivity.kt:300)", LastClosed.short(main))
    }

    @Test
    fun theLastCauseIsTheOneShown() {
        val e = "java.lang.RuntimeException: Unable to start activity\n\tat android.app.ActivityThread.main(ActivityThread.java:1)\n" +
            "Caused by: java.lang.IllegalStateException: no rows\n\tat tv.corebuilds.launcher.LauncherActivity.onCreate(LauncherActivity.kt:9)\n\t... 11 more"
        assertEquals("java.lang.IllegalStateException: no rows\nLauncherActivity.onCreate(LauncherActivity.kt:9)", LastClosed.short(e))
        assertEquals("boom\nLauncherActivity.onCreate(line 994)", LastClosed.short("boom\n\tat tv.corebuilds.launcher.LauncherActivity.onCreate(r8-map-id-f7a9:994)"))
    }

    @Test
    fun theHandlerIsPutInOnceAndPassesTheErrorOn() {
        val old = Thread.getDefaultUncaughtExceptionHandler()
        try {
            var passed: Throwable? = null
            Thread.setDefaultUncaughtExceptionHandler { _, e -> passed = e }
            LastClosed.install(context)
            val mine = Thread.getDefaultUncaughtExceptionHandler()
            LastClosed.install(context)
            assertEquals(mine, Thread.getDefaultUncaughtExceptionHandler())
            val e = RuntimeException("boom")
            mine!!.uncaughtException(Thread.currentThread(), e)
            assertEquals(e, passed)
            assertTrue(LastClosed.read(context)!!.error.contains("boom"))
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(old)
        }
    }
}
