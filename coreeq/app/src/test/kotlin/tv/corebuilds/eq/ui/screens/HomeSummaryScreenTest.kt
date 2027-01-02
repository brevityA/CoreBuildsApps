package tv.corebuilds.eq.ui.screens

import android.app.Application
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import tv.corebuilds.eq.MainActivity
import tv.corebuilds.eq.R
import tv.corebuilds.eq.apply.OutputRoute
import tv.corebuilds.eq.apply.RouteProbeState
import tv.corebuilds.eq.dsp.NightMode
import tv.corebuilds.eq.export.ProfileStore
import tv.corebuilds.eq.ui.EnhancedAudioPrefs

/** Home on the real screen; the service itself is not running here. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = ScreenHarness.TV)
class HomeSummaryScreenTest {

    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun tv() {
        ScreenHarness.prepareTv()
        ScreenSeed.measuredRoom()
    }

    private fun home(block: (MainActivity) -> Unit): Unit =
        ActivityScenario.launch(MainActivity::class.java).use { it.onActivity { a -> ScreenHarness.idle(); block(a) } }

    private fun MainActivity.text(id: Int) = findViewById<TextView>(id).text.toString()
    private fun MainActivity.shown(id: Int) = findViewById<View>(id).isShown

    private fun confirmSpeaker() {
        val state = OutputRoute::class.java.getDeclaredField("probeState").apply { isAccessible = true }.get(OutputRoute)
        val speaker = OutputRoute.Output(OutputRoute.SPEAKER, OutputRoute.label(OutputRoute.SPEAKER), OutputRoute.Evidence.TRACK_PROBE)
        @Suppress("UNCHECKED_CAST")
        (state as RouteProbeState<OutputRoute.ProbeResult>).publish(
            state.generation(), SystemClock.elapsedRealtime(), OutputRoute.ProbeResult(speaker, null), true
        )
    }

    @After fun forgetRoute() = OutputRoute.invalidateProbeCache()

    @Test fun `a measured room shows its curve and opens on the switch`() {
        confirmSpeaker()
        home { a ->
            assertEquals("Correction is off", a.text(R.id.text_home_title))
            assertEquals("Turn it on for TV speakers, using Living room.", a.text(R.id.text_home_detail))
            assertTrue(a.shown(R.id.graph_home))
            assertFalse(a.shown(R.id.text_home_empty))
            assertFalse(a.shown(R.id.btn_measure_first))
            assertTrue(a.shown(R.id.btn_remeasure))
            assertEquals(a.getString(R.string.home_key_off_target), a.text(R.id.text_home_key))
            assertEquals(R.id.btn_toggle_correction, ScreenHarness.focused(a)?.id)
            assertEquals(emptyList<String>(), ScreenHarness.textProblems(a))
        }
    }

    @Test fun `with nothing measured the one thing to do is measure`() {
        app.getSharedPreferences("core_eq_profiles", 0).edit().clear().commit()
        confirmSpeaker()
        home { a ->
            assertEquals("Measure this room to get started.", a.text(R.id.text_home_detail))
            assertTrue(a.shown(R.id.text_home_empty))
            assertFalse(a.shown(R.id.graph_home))
            assertFalse(a.shown(R.id.btn_remeasure))
            assertEquals(R.id.btn_measure_first, ScreenHarness.focused(a)?.id)
            assertEquals(emptyList<String>(), ScreenHarness.textProblems(a))
            a.findViewById<View>(R.id.btn_toggle_correction).performClick()
            ScreenHarness.idle()
            assertTrue(a.text(R.id.text_home_detail).startsWith("Measure this room or open Manual EQ"))
            assertEquals(emptyList<String>(), ScreenHarness.textProblems(a))
        }
    }

    @Test fun `OK on Night steps the level Extra effects uses`(): Unit = home { a ->
        val night = a.findViewById<TextView>(R.id.btn_home_night)
        assertEquals("Night: Off", night.text.toString())
        night.performClick()
        assertEquals("Night: Light", night.text.toString())
        assertEquals(NightMode.Level.LIGHT, EnhancedAudioPrefs(app).nightLevel)
        night.performClick()
        night.performClick()
        assertEquals(NightMode.Level.OFF, EnhancedAudioPrefs(app).nightLevel)
    }

    @Test fun `Details holds the exact wording and gives focus back`() {
        EnhancedAudioPrefs(app).nightLevel = NightMode.Level.LIGHT
        confirmSpeaker()
        home { a ->
            val button = a.findViewById<View>(R.id.btn_home_details)
            button.requestFocus()
            button.performClick()
            ScreenHarness.idle()
            val dialog = ShadowDialog.getLatestDialog()
            val lines = dialog.findViewById<TextView>(R.id.details_summary).text.split("\n")
            assertEquals("Correction is off. Nothing Core EQ does is applied.", lines[0])
            assertEquals("Listening: night light.", lines[1])
            assertTrue(dialog.findViewById<TextView>(R.id.details_profile).text.contains("Living room"))
            dialog.dismiss()
            ScreenHarness.idle()
            assertEquals(R.id.btn_home_details, ScreenHarness.focused(a)?.id)
        }
    }

    @Test fun `the service facts round-trip and clear`() {
        val store = ProfileStore(app)
        store.measurementPaused = true
        store.appliedEngine = "DynamicsProcessing"
        assertTrue(ProfileStore(app).measurementPaused)
        assertEquals("DynamicsProcessing", ProfileStore(app).appliedEngine)
        store.appliedEngine = null
        store.measurementPaused = false
        assertNull(ProfileStore(app).appliedEngine)
        assertEquals(false, ProfileStore(app).measurementPaused)
    }
}
