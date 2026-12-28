package tv.corebuilds.eq.mode

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.corebuilds.eq.dsp.PeakingFilter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ModeFiltersReadTest {

    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `a sound is read once, until any store changes it`() {
        val screen = ContentModeStore(app)
        val service = ContentModeStore(app)
        fun gain(profile: String = "room", mode: ContentMode = ContentMode.EVERYDAY) =
            screen.modeFilters(profile, mode).singleOrNull()?.gain
        fun save(gain: Double, profile: String = "room", mode: ContentMode = ContentMode.EVERYDAY) =
            service.saveModeFilters(profile, mode, listOf(PeakingFilter(1_000.0, 1.0, gain)))

        assertEquals(null, gain())
        save(2.0)
        assertEquals(2.0, gain())
        assertSame(screen.modeFilters("room", ContentMode.EVERYDAY), screen.modeFilters("room", ContentMode.EVERYDAY))
        save(-3.0)
        assertEquals("another store's change was missed", -3.0, gain())
        save(4.0, mode = ContentMode.GAMING)
        save(5.0, profile = "other")
        assertEquals(4.0, gain(mode = ContentMode.GAMING))
        assertEquals(5.0, gain(profile = "other"))
        assertEquals(-3.0, gain())
        service.deleteProfileOverlays("room")
        assertEquals(null, gain())
        assertEquals(5.0, gain(profile = "other"))
    }
}
