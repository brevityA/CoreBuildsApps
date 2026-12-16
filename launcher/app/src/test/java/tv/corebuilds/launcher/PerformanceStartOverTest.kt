package tv.corebuilds.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Cycling the Performance row must not wipe what Auto measured; only holding OK starts over. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PerformanceStartOverTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var measured: PerfTier

    @Before fun stepDown() {
        // A tier the hardware would not pick, saved the way Auto's watch saves a step.
        measured = PerfTier.entries.first { it != Performance.detect(context) }
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        context.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE).edit()
            .putString("perf_mode", PerfMode.AUTO.name)
            .putString("perf_auto_tier", "${measured.name}@${info.longVersionCode}:${info.lastUpdateTime}")
            .commit()
        assertEquals(measured, Performance.autoTier(context))
    }

    @Test fun cyclingAllTheWayRoundKeepsTheStep() {
        listOf(PerfMode.SMOOTH, PerfMode.BALANCED, PerfMode.LIGHT, PerfMode.AUTO).forEach { Performance.setMode(context, it) }
        assertEquals(PerfMode.AUTO, Performance.mode(context))
        assertEquals(measured, Performance.autoTier(context))
        assertEquals(measured, Performance.apply(context))
    }

    @Test fun rightThenLeftKeepsTheStep() {
        Performance.setMode(context, PerfMode.SMOOTH)
        Performance.setMode(context, PerfMode.AUTO)
        assertEquals(measured, Performance.autoTier(context))
    }

    @Test fun holdingOkStartsOverFromTheHardware() {
        Performance.setMode(context, PerfMode.LIGHT)
        Performance.startOver(context)
        assertEquals(PerfMode.AUTO, Performance.mode(context))
        assertEquals(Performance.detect(context), Performance.autoTier(context))
    }
}
