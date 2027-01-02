package tv.corebuilds.eq.ui.screens

import android.Manifest
import android.app.Application
import android.content.Context
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import tv.corebuilds.eq.MeasureActivity
import tv.corebuilds.eq.R
import tv.corebuilds.eq.apply.OutputRoute
import tv.corebuilds.eq.companion.CompanionActivity
import tv.corebuilds.eq.dsp.SweepResult
import tv.corebuilds.eq.export.ProfileStore
import kotlin.math.abs
import kotlin.math.ln

/**
 * Measure's steps on the real screen, up to and after the microphone. A sweep
 * itself needs a TV; results are handed to the screen where analysis would.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = ScreenHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MeasureStepsTest {

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val store get() = ProfileStore(app)
    private val prefs get() = app.getSharedPreferences("core_eq_measure", Context.MODE_PRIVATE)

    @Before fun tv() {
        ScreenHarness.prepareTv()
        prefs.edit().clear().commit()
        app.getSharedPreferences("core_eq_profiles", 0).edit().clear().commit()
    }

    private fun measure(block: (MeasureActivity) -> Unit): Unit =
        ActivityScenario.launch(MeasureActivity::class.java).use { it.onActivity { a -> ScreenHarness.idle(); block(a) } }

    private fun MeasureActivity.press(id: Int) {
        assertTrue("${resources.getResourceEntryName(id)} is not on screen", findViewById<View>(id).isShown)
        findViewById<View>(id).performClick()
        ScreenHarness.idle()
    }
    private fun MeasureActivity.back() { onBackPressedDispatcher.onBackPressed(); ScreenHarness.idle() }
    private fun MeasureActivity.text(id: Int) = findViewById<TextView>(id).text.toString()
    private fun MeasureActivity.shown(id: Int) = findViewById<View>(id).isShown
    private fun focus(a: MeasureActivity) = ScreenHarness.name(ScreenHarness.focused(a))

    private fun sweep(snr: Double = 46.0): SweepResult {
        val hz = tv.corebuilds.eq.dsp.DspConstants.ISO_CENTRES_HZ.filter { it in 31.0..8000.0 }.toDoubleArray()
        val measured = DoubleArray(hz.size) { 7.0 / (1 + abs(ln(hz[it] / 63.0)) * 2) - if (hz[it] > 3000) 4.0 else 0.0 }
        return SweepResult(
            centresHz = hz, measuredDb = measured, targetDb = DoubleArray(hz.size),
            correctionDb = DoubleArray(hz.size) { -measured[it] * 0.7 }, nullMask = BooleanArray(hz.size),
            minPhaseOk = BooleanArray(hz.size) { true }, rt60Seconds = 0.4, schroederHz = null, transitionHz = 300.0,
            rolloffHz = 40.0, floorHz = 40.0, snrDb = snr, latencyMs = 0.0, filters = emptyList(), preampDb = 0.0,
            bandSnrDb = DoubleArray(hz.size) { 40.0 }, fMaxHz = 8000.0
        )
    }

    /** What the analysis worker hands over at the end of a first sweep. */
    private fun MeasureActivity.finishSweep(result: SweepResult, kind: String = OutputRoute.SPEAKER) {
        val capture = MeasureActivity::class.java.declaredClasses.first { it.simpleName == "SweepCapture" }
            .declaredConstructors.first { it.parameterCount == 8 }.apply { isAccessible = true }
            .newInstance(
                result, DoubleArray(16), 16000, null, "remote",
                OutputRoute.Output(kind, OutputRoute.label(kind), OutputRoute.Evidence.TRACK_REPORTED), 0, 1
            )
        MeasureActivity::class.java.declaredMethods.first { it.name == "installPrimaryCapture" }
            .apply { isAccessible = true }.invoke(this, capture)
        ScreenHarness.idle()
    }

    private fun checkPage(a: MeasureActivity, name: String) {
        ScreenHarness.render(a, "measure-$name")
        assertEquals(name, emptyList<String>(), ScreenHarness.textProblems(a))
        val missing = ScreenHarness.focusables(a) - ScreenHarness.reachable(a)
        assertEquals("$name: the D-pad cannot reach", emptyList<String>(), missing.map { ScreenHarness.name(it) })
        for (view in ScreenHarness.focusables(a)) {
            view.requestFocus(); ScreenHarness.idle()
            assertTrue("$name: ${ScreenHarness.name(view)} is cut off", ScreenHarness.onScreen(view))
        }
    }

    @Test fun `each room choice is kept and leads to where to sit`() {
        val rooms = listOf(R.id.btn_room_small, R.id.btn_room_medium, R.id.btn_room_large, R.id.btn_room_open, R.id.btn_room_unsure)
        rooms.forEachIndexed { index, id ->
            measure { a ->
                a.press(id)
                assertEquals(index, prefs.getInt("room_index", -1))
                assertEquals("btn_measure_start", focus(a))
                a.back()
                assertEquals("Back returns to the room, on the choice made", a.resources.getResourceEntryName(id), focus(a))
                a.back()
                assertTrue(a.isFinishing)
            }
        }
    }

    @Test fun `the seat step fits and offers the phone`() = measure { a ->
        a.press(R.id.btn_room_medium)
        assertTrue(a.text(R.id.text_sit_sub), a.text(R.id.text_sit_sub).contains("about 14 seconds"))
        checkPage(a, "sit")
        a.press(R.id.btn_measure_phone)
        assertEquals(CompanionActivity::class.java.name, shadowOf(a).nextStartedActivity.component?.className)
    }

    @Test fun `a refused microphone is explained where Start is`() = measure { a ->
        a.press(R.id.btn_room_medium)
        a.press(R.id.btn_measure_start)
        a.onRequestPermissionsResult(42, arrayOf(Manifest.permission.RECORD_AUDIO), intArrayOf(-1))
        assertTrue(a.shown(R.id.text_measure_notice))
        assertTrue(a.text(R.id.text_measure_notice).contains("needs the microphone"))
        assertEquals(emptyList<String>(), ScreenHarness.textProblems(a))
    }

    @Test fun `Back while listening stops the sweep and stays`() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        measure { a ->
            a.press(R.id.btn_room_medium)
            // Not idled: the capture must still be running.
            a.findViewById<View>(R.id.btn_measure_start).performClick()
            assertTrue(a.shown(R.id.btn_measure_stop))
            assertEquals("btn_measure_stop", focus(a))
            assertEquals("14", a.text(R.id.text_measure_countdown))
            a.onBackPressedDispatcher.onBackPressed()
            assertFalse(a.isFinishing)
            assertEquals("btn_measure_start", focus(a))
            assertEquals("Stopped. Nothing was saved.", a.text(R.id.text_measure_notice))
        }
    }

    @Test fun `the first clean sweep is saved once, and pressing the button does not save it again`() {
        measure { a ->
            a.finishSweep(sweep())
            assertEquals("Bass is boomy here", a.text(R.id.text_result_title))
            assertTrue(a.text(R.id.text_result_detail).endsWith("Already saved."))
            assertEquals("Turn on", a.text(R.id.btn_measure_save))
            assertEquals("btn_measure_save", focus(a))
            checkPage(a, "result")
            assertFalse("the automatic save must not switch correction on", store.correctionEnabled)
            a.press(R.id.btn_measure_save)
            assertTrue(a.isFinishing)
        }
        assertEquals(1, store.getAllProfiles().size)
        assertTrue(store.correctionEnabled)
    }

    @Test fun `Back after an automatic save has nothing to lose`() = measure { a ->
        a.finishSweep(sweep())
        val before = ShadowDialog.getLatestDialog()
        a.back()
        assertTrue(a.isFinishing)
        assertTrue(ShadowDialog.getLatestDialog() === before)
    }

    @Test fun `a changed result updates the automatic save instead of adding a copy`() {
        measure { a ->
            a.finishSweep(sweep())
            MeasureActivity::class.java.getDeclaredField("result").apply { isAccessible = true }
                .set(a, sweep().copy(correctionDb = DoubleArray(sweep().centresHz.size) { -1.0 }))
            a.press(R.id.btn_measure_save)
        }
        assertEquals(-1.0, store.getAllProfiles().single().curve.first().correctionDb, 1e-9)
    }

    @Test fun `a later sweep waits for Save, and a poor one opens on Measure again`() {
        prefs.edit().putStringSet("auto_applied_outputs", setOf(OutputRoute.SPEAKER)).commit()
        measure { a ->
            a.finishSweep(sweep())
            assertEquals("Save and turn on", a.text(R.id.btn_measure_save))
            assertEquals(0, store.getAllProfiles().size)
            a.finishSweep(sweep(snr = 23.0))
            assertEquals("btn_measure_again", focus(a))
            a.press(R.id.btn_measure_again)
            a.back()
            assertTrue("the result survives until a new sweep starts", a.shown(R.id.page_result))
        }
    }

    @Test fun `an ambiguous output is said on the result`() = measure { a ->
        a.finishSweep(sweep(), OutputRoute.AMBIGUOUS)
        assertEquals(a.getString(R.string.measure_output_ambiguous), a.text(R.id.text_measure_notice))
        checkPage(a, "result-ambiguous")
    }

    @Test fun `more choices keeps every control within reach and returns to the result`() = measure { a ->
        a.finishSweep(sweep())
        a.press(R.id.btn_result_more)
        assertTrue(a.text(R.id.text_measure_status).contains("RT60"))
        for (id in listOf(R.id.btn_measure_add_seat, R.id.btn_measure_check, R.id.btn_measure_repeat, R.id.btn_target, R.id.btn_ceiling)) {
            assertTrue(a.shown(id))
        }
        checkPage(a, "more")
        a.back()
        assertEquals("btn_measure_save", focus(a))
    }

    @Test fun `a preview the TV refuses leaves the result and the way to save it`() = measure { a ->
        a.finishSweep(sweep())
        a.press(R.id.btn_measure_listen)
        if (!a.shown(R.id.btn_listen_stop)) {
            assertTrue(a.text(R.id.text_measure_notice).startsWith("This TV can't play the preview"))
        } else {
            a.back()
        }
        assertFalse(a.isFinishing)
        assertTrue(a.shown(R.id.btn_measure_save) && a.shown(R.id.btn_measure_again))
        assertFalse(a.shown(R.id.btn_listen_stop))
    }
}
