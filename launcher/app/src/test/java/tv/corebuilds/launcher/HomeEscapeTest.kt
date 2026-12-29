package tv.corebuilds.launcher

import android.content.Context
import android.os.Binder
import android.os.Handler
import android.os.Looper
import android.os.Messenger
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tv.corebuilds.launcher.HomeEscape.Where

/** A Core that cannot start gives Home back to the TV; a slow one, or one Android tidied away, does not. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HomeEscapeTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = context.getSharedPreferences("escape_test", Context.MODE_PRIVATE)
    private var version = 38L
    private lateinit var escape: HomeEscape
    private var now = 1_000_000_000L

    @Before
    fun fresh() {
        prefs.edit().clear().commit()
        escape = HomeEscape(prefs) { version }.apply { load() }
    }

    /** Opened from the TV's Home, and its process ends a second later. */
    private fun crash(gap: Long = 10_000L): Boolean {
        now += gap
        escape.opened(now)
        return escape.died(now + 1_000, Where.TV_HOME, 0L)
    }

    @Test
    fun threeFailedStartsGiveHomeBackAndTwoDoNot() {
        assertFalse(crash())
        assertFalse(crash())
        assertFalse(escape.escaped)
        assertTrue(crash())
        assertTrue(escape.escaped)
        // Nothing more is counted, and nothing more is timed.
        assertFalse(crash())
        assertFalse(escape.opened(now))
    }

    @Test
    fun failuresSpreadOutAreNotALoop() {
        repeat(6) { assertFalse(crash(gap = 3 * 60_000L)) }
        assertFalse(escape.escaped)
    }

    @Test
    fun oneStartCountsOnceHoweverItIsNoticed() {
        repeat(2) {
            now += 10_000
            assertTrue(escape.opened(now))
            // Opened again while it is still coming: the same start.
            assertFalse(escape.opened(now + 2_000))
            assertFalse(escape.late(now + HomeEscape.SHOW_MS))
            assertFalse(escape.died(now + HomeEscape.SHOW_MS + 5_000, Where.TV_HOME, 0L))
        }
        assertFalse(escape.escaped)
    }

    @Test
    fun aSlowStartIsTakenBackWhenItShows() {
        repeat(5) {
            now += 20_000
            escape.opened(now)
            assertFalse(escape.late(now + HomeEscape.SHOW_MS))
            escape.showed()
        }
        assertFalse(escape.escaped)
        // Even when it was the third: Home is Core's again as soon as Core is there.
        crash(); crash()
        now += 10_000
        escape.opened(now)
        assertTrue(escape.late(now + HomeEscape.SHOW_MS))
        assertTrue(escape.showed())
        assertFalse(escape.escaped)
    }

    @Test
    fun aFrozenCoreIsLeftAfterThreePressesAndAllAreTakenBackIfItComesRound() {
        fun press(): Boolean { now += 12_000; assertTrue(escape.opened(now)); return escape.late(now + HomeEscape.SHOW_MS) }
        assertFalse(press()); assertFalse(press()); assertTrue(press())
        assertTrue(escape.escaped)
        assertTrue(escape.showed())
        assertFalse(escape.escaped)
        // None of the three is left over to count against the next start.
        assertFalse(crash()); assertFalse(crash())
        // One that ended instead of coming round stays counted, once.
        fresh()
        assertFalse(press())
        assertFalse(escape.died(now + 9_000, Where.CORE, 0L))
        assertFalse(escape.showed())
        assertFalse(crash())
        assertTrue(crash())
    }

    @Test
    fun androidTidyingCoreAwayBehindAnAppIsNotAFailure() {
        repeat(5) {
            now += 10_000
            escape.opened(now)
            escape.showed()
            assertFalse(escape.died(now + 3_000, Where.ELSEWHERE, now + 2_500))
        }
        assertFalse(escape.escaped)
    }

    @Test
    fun aCrashInFrontCountsWhicheverIsToldFirst() {
        // Its end is told while Core is still the app in front.
        assertFalse(escape.died(now, Where.CORE, 0L))
        // The TV's Home is told first.
        now += 20_000
        assertFalse(escape.died(now, Where.TV_HOME, leftAt = now - 200))
        // Opened over an app, and gone before it showed.
        now += 20_000
        escape.opened(now)
        assertTrue(escape.died(now + 500, Where.ELSEWHERE, 0L))
    }

    @Test
    fun aStartThatWasCalledOffIsNotLate() {
        repeat(5) {
            now += 10_000
            escape.opened(now)
            escape.dropped()
            assertFalse(escape.late(now + HomeEscape.SHOW_MS))
        }
        assertFalse(escape.escaped)
    }

    @Test
    fun itOutlivesCoreKeysAndEndsWithAnotherVersionOrTheUser() {
        crash(); crash()
        // Core Keys itself was ended with the crash: what was counted is kept.
        escape = HomeEscape(prefs) { version }.apply { load() }
        assertTrue(crash())
        escape = HomeEscape(prefs) { version }.apply { load() }
        assertTrue(escape.escaped)
        assertEquals(now + 1_000, escape.since)
        version = 39L
        escape = HomeEscape(prefs) { version }.apply { load() }
        assertFalse(escape.escaped)
        // A fresh start: three more, not one.
        assertFalse(crash())
        assertFalse(crash())
        assertTrue(crash())
        escape.resume()
        assertFalse(escape.escaped)
        assertFalse(crash())
    }

    @Test
    fun coreKnowsOnlyOfAnEscapeFromThisVersionAndCanEndIt() {
        val shared = context.getSharedPreferences(Bridge.PREFS, Context.MODE_PRIVATE)
        shared.edit().clear().commit()
        assertFalse(HomeEscape.told(context))
        val mine = HomeEscape.version(context, context.packageName)
        shared.edit().putLong(HomeEscape.TOLD_AT, 5L).putLong(HomeEscape.TOLD_VERSION, mine + 1).commit()
        assertFalse(HomeEscape.told(context))
        shared.edit().putLong(HomeEscape.TOLD_VERSION, mine).commit()
        assertTrue(HomeEscape.told(context))
        HomeEscape.turnBackOn(context)
        assertFalse(HomeEscape.told(context))
        assertTrue(shared.getLong(HomeEscape.RESUMED_AT, 0L) > 5L)
    }

    @Test
    fun aRestartTellsCoreKeysItWasMeant() {
        var told = 0
        Restart.keys = Messenger(Handler(Looper.getMainLooper()) { told = it.what; true })
        val ended = java.util.concurrent.CountDownLatch(1)
        Restart.end(context) { ended.countDown() }
        assertTrue(ended.await(10, java.util.concurrent.TimeUnit.SECONDS))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(Restart.LEAVING, told)
        // One nobody listens to any more must not stop the restart.
        Restart.keys = Messenger(Binder())
        val again = java.util.concurrent.CountDownLatch(1)
        Restart.end(context) { again.countDown() }
        assertTrue(again.await(10, java.util.concurrent.TimeUnit.SECONDS))
        Restart.keys = null
    }
}
