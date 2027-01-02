package tv.corebuilds.eq.apply

import android.app.Application
import android.view.View
import android.widget.TextView
import android.content.Intent
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers.ClassParameter
import tv.corebuilds.eq.CapabilityActivity
import tv.corebuilds.eq.R
import tv.corebuilds.eq.export.ProfileStore
import tv.corebuilds.eq.mode.ContentType
import tv.corebuilds.eq.ui.screens.ScreenHarness
import tv.corebuilds.eq.ui.screens.ScreenSeed
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

/**
 * The real service against a TV that refuses the output-mix effect and later
 * accepts it: another equaliser held it, or the audio server was restarting.
 * Up to 1.14.0 one refusal lasted until the service was restarted.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [ControlledEffect::class, RefusingDynamics::class, RefusingEqualizer::class])
class OutputMixRefusalServiceTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val store get() = ProfileStore(app)
    private fun status() = store.status()?.message.orEmpty()
    private val releaseProbes = CountDownLatch(1)

    @Before fun tv() {
        ScreenHarness.prepareTv()
        holdRouteProbes()
        ScreenSeed.measuredRoom()
        store.correctionEnabled = true
        confirmSpeaker()
        EffectGate.refuse = true
        EffectGate.attempts = 0
    }

    @After fun clear() {
        EffectGate.refuse = false
        OutputRoute.invalidateProbeCache()
        releaseProbes.countDown()
        awaitRouteProbes { }
    }

    @Test fun `a refused output-mix effect is asked for again and then applied`() = service {
        val first = EffectGate.attempts
        assertTrue("the service never asked for an effect", first > 0)
        assertTrue(status(), status().contains("busy"))

        EffectGate.refuse = false
        after(OutputMixRetry.DELAYS_MS.first() - 500)
        assertEquals("asked before the wait was over", first, EffectGate.attempts)
        after(1_000)
        assertTrue("never asked again", EffectGate.attempts > first)
        assertTrue(status(), status().startsWith("Output-mix effect configured"))
        assertFalse(status(), status().contains("busy"))
    }

    @Test fun `opening a screen asks again at once`() = service { service ->
        EffectGate.refuse = false
        service.onStartCommand(
            Intent(app, EqService::class.java).setAction(EqService.ACTION_REFRESH_PLAYBACK_HUD), 0, 2
        )
        ScreenHarness.idle()
        assertTrue(status(), status().startsWith("Output-mix effect configured"))
    }

    @Test fun `a TV that always refuses is not asked forever`() = service {
        var asked = EffectGate.attempts
        for (delay in OutputMixRetry.DELAYS_MS) {
            after(delay - 1_000)
            after(1_000)
            assertTrue("not asked after $delay ms", EffectGate.attempts > asked)
            asked = EffectGate.attempts
        }
        after(3_600_000)
        assertEquals(asked, EffectGate.attempts)
    }

    @Test fun `switching correction off leaves no retry behind`() = service { service ->
        store.correctionEnabled = false
        service.onStartCommand(Intent(app, EqService::class.java).setAction(EqService.ACTION_STOP), 0, 2)
        val asked = EffectGate.attempts
        EffectGate.refuse = false
        after(OutputMixRetry.DELAYS_MS.sum() + 1_000)
        assertEquals(asked, EffectGate.attempts)
    }

    @Test fun `another kind of app changes the content type even when the mode stays the same`() {
        EffectGate.refuse = false
        service { service ->
            assertEquals(ContentType.GENERAL, appliedType(service))
            plays(service, "com.spotify.tv.android")
            assertEquals(ContentType.MUSIC, appliedType(service))
            plays(service, "com.cnn.mobile.android.tv")
            assertEquals(ContentType.NEWS, appliedType(service))
            val asked = EffectGate.attempts
            plays(service, "com.foxnews.android")
            assertEquals("the same kind of app needs nothing new", asked, EffectGate.attempts)
            assertTrue(status(), status().startsWith("Output-mix effect configured"))
        }
    }

    @Test fun `opening What this TV supports leaves a running correction alone and shows its real bands`() {
        EffectGate.refuse = false
        service {
            val bands = store.runtimeBands().size
            assertTrue("no correction to protect", store.appliedEngine != null && bands > 0)
            val asked = EffectGate.attempts
            val screen = Robolectric.buildActivity(CapabilityActivity::class.java).setup()
            try {
                val shown = supportText(screen.get())
                assertEquals("a trial effect resets the running one", asked, EffectGate.attempts)
                assertEquals(app.getString(R.string.cap_verdict_working), shown)
                assertEquals(
                    app.resources.getQuantityString(R.plurals.cap_bands_fine, bands, bands),
                    screen.get().findViewById<TextView>(R.id.status_bands).text.toString()
                )
            } finally {
                screen.pause().stop().destroy()
            }
        }
    }

    @Test fun `with nothing running the screen asks the TV`() {
        EffectGate.refuse = false
        val screen = Robolectric.buildActivity(CapabilityActivity::class.java).setup()
        assertEquals(app.getString(R.string.cap_verdict_ready), supportText(screen.get()))
        assertTrue(EffectGate.attempts > 0)
        assertEquals(View.GONE, screen.get().findViewById<View>(R.id.row_adb).visibility)
        screen.pause().stop().destroy()
    }

    /** The verdict, once the screen's background read is in. */
    private fun supportText(screen: CapabilityActivity): String {
        val verdict = screen.findViewById<TextView>(R.id.text_verdict)
        val until = System.nanoTime() + 5_000_000_000
        while (verdict.text.toString() == app.getString(R.string.cap_checking) && System.nanoTime() < until) {
            Thread.sleep(10)
            ScreenHarness.idle()
        }
        return verdict.text.toString()
    }

    private fun plays(service: EqService, app: String) {
        confirmSpeaker()
        EqService::class.java.getDeclaredMethod("applyMediaSessionSnapshot", MediaSessionSnapshot::class.java)
            .apply { isAccessible = true }.invoke(service, MediaSessionSnapshot(setOf(app), complete = true, available = true))
        ScreenHarness.idle()
    }

    private fun appliedType(service: EqService): ContentType =
        (EqService::class.java.getDeclaredField("activeLayers").apply { isAccessible = true }.get(service) as ToneLayers).contentType

    private fun service(block: (EqService) -> Unit) {
        val controller = Robolectric.buildService(EqService::class.java).create()
        try {
            controller.get().onStartCommand(Intent(app, EqService::class.java).setAction(EqService.ACTION_START), 0, 1)
            ScreenHarness.idle()
            block(controller.get())
        } finally {
            controller.destroy()
        }
    }

    /**
     * Keeps the real route probe off its thread for the length of a test. One
     * left over from an earlier test ends whenever this test moves the clock,
     * and its "unconfirmed" answer replaced [confirmSpeaker]'s: correction then
     * paused and no retry was made.
     */
    private fun holdRouteProbes() = awaitRouteProbes { releaseProbes.await(60, TimeUnit.SECONDS) }

    /** Lets every probe already asked for end, then runs [next] on the probe thread. */
    private fun awaitRouteProbes(next: () -> Unit) {
        val probes = OutputRoute::class.java.getDeclaredField("probeExecutor").apply { isAccessible = true }
            .get(OutputRoute) as ExecutorService
        val reached = CountDownLatch(1)
        probes.execute { reached.countDown(); next() }
        val until = System.nanoTime() + 10_000_000_000
        // A probe under way waits for the clock, which starts again for every
        // test, so its deadline can be an hour off. Move on in large steps.
        while (!reached.await(10, TimeUnit.MILLISECONDS) && System.nanoTime() < until) {
            SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + 600_000)
        }
        assertEquals("an earlier route probe never ended", 0L, reached.count)
    }

    private fun after(ms: Long) {
        // A confirmed route is trusted for two seconds here; this test is not about that.
        confirmSpeaker()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    }

    @Suppress("UNCHECKED_CAST")
    private fun confirmSpeaker() {
        val state = OutputRoute::class.java.getDeclaredField("probeState").apply { isAccessible = true }
            .get(OutputRoute) as RouteProbeState<OutputRoute.ProbeResult>
        val speaker = OutputRoute.Output(OutputRoute.SPEAKER, OutputRoute.label(OutputRoute.SPEAKER), OutputRoute.Evidence.TRACK_PROBE)
        state.publish(state.generation(), SystemClock.elapsedRealtime(), 
            OutputRoute.ProbeResult(speaker, null, OutputRoute.identity(OutputRoute.indication(app))), true)
    }
}

/** Whether the pretend TV refuses effects, and how often it was asked. */
object EffectGate {
    @Volatile var refuse = false
    @Volatile var attempts = 0
    fun ask() {
        attempts++
        if (refuse) throw RuntimeException("busy")
    }
}

@Implements(DynamicsProcessing::class)
class RefusingDynamics : ControlledEffect() {
    @RealObject private lateinit var real: DynamicsProcessing

    @Suppress("TestFunctionName")
    @Implementation
    protected fun __constructor__(priority: Int, session: Int, config: DynamicsProcessing.Config?) {
        EffectGate.ask()
        Shadow.invokeConstructor(
            DynamicsProcessing::class.java, real,
            ClassParameter.from(Int::class.javaPrimitiveType, priority),
            ClassParameter.from(Int::class.javaPrimitiveType, session),
            ClassParameter.from(DynamicsProcessing.Config::class.java, config)
        )
    }
}

@Implements(Equalizer::class)
class RefusingEqualizer : ControlledEffect() {
    @RealObject private lateinit var real: Equalizer

    @Suppress("TestFunctionName")
    @Implementation
    protected fun __constructor__(priority: Int, session: Int) {
        EffectGate.ask()
        Shadow.invokeConstructor(
            Equalizer::class.java, real,
            ClassParameter.from(Int::class.javaPrimitiveType, priority),
            ClassParameter.from(Int::class.javaPrimitiveType, session)
        )
    }
}
