package tv.corebuilds.launcher

import android.content.Context
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A TV whose date was wrong and is put right: nothing may wait for the clock to catch up with an old stamp. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WallClockTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val now = 1_800_000_000_000L
    private val year = 365 * 24 * 3_600_000L

    @Test
    fun aStampFromAheadIsNotRecent() {
        assertTrue(WallClock.within(now, now, 10))
        assertTrue(WallClock.within(now, now - 9, 10))
        assertFalse(WallClock.within(now, now - 10, 10))
        assertFalse(WallClock.within(now, now + 1, 10))
        assertFalse("never", WallClock.within(now, 0, year))
    }

    @Test
    fun liveRowsAreReadAgain() {
        val rows = listOf(AppChannel(1, "pkg", "Live", listOf(WatchItem(1, "News", null, null, null, 0, 0, "pkg", null, null, live = true)), liveKey = "k"))
        assertFalse("just read", FeedLive.due(rows, now, now))
        assertTrue("read before the clock was put back", FeedLive.due(rows, now + year, now))
    }

    @Test
    fun theWeatherIsAskedForAgain() {
        val p = context.getSharedPreferences("weather", Context.MODE_PRIVATE)
        p.edit().putFloat("tc", 20f).putLong("at", System.currentTimeMillis()).commit()
        assertTrue(WeatherStore.fresh(context))
        p.edit().putLong("at", System.currentTimeMillis() + year).commit()
        assertFalse(WeatherStore.fresh(context))
    }

    /** It waited for the clock to reach the old time: a year here, and no other repair could start. */
    @Test
    fun theHomeCheckNeverWaitsForTheClock() {
        HomeHoldTest.core(context)
        context.getSharedPreferences(Bridge.PREFS, Context.MODE_PRIVATE).edit().putLong(Bridge.KEY_HEARD, 42L).commit()
        val began = SystemClock.elapsedRealtime()
        assertFalse(HomeHold.check(context, "home", shownAt = System.currentTimeMillis() + year))
        assertTrue("waited ${SystemClock.elapsedRealtime() - began} ms", SystemClock.elapsedRealtime() - began <= HomeHold.HEAR_MS)
        assertEquals("and mends nothing on the strength of it", 0L, HomeHold.fixedAt(context))
        assertFalse(HomeHold.running)
    }
}
