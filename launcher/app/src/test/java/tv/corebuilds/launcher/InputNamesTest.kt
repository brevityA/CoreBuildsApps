package tv.corebuilds.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** An input named after what is plugged into it keeps its port in view. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class InputNamesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun aNameIsSavedTrimmedAndClearedByBlank() {
        TvInputs.setName(context, "hw1", "  Netflix  ")
        assertEquals("Netflix", TvInputs.name(context, "hw1"))
        TvInputs.setName(context, "hw1", " ")
        assertNull(TvInputs.name(context, "hw1"))
    }

    @Test
    fun thePortStaysFindable() {
        assertEquals("HDMI 1", TvInputs.portLabel(HdmiInput("hw1", "HDMI 1", "Xbox")))
        assertEquals("HDMI 1", TvInputs.portLabel(HdmiInput("hw1", "Netflix", "HDMI 1 · Xbox", named = true)))
        assertEquals("HDMI 2", TvInputs.portLabel(HdmiInput("hw2", "Netflix", "HDMI 2", named = true)))
        assertEquals("Xbox", TvInputs.cecDevice(HdmiInput("hw1", "Games", "HDMI 1 · Xbox", named = true)))
        assertNull(TvInputs.cecDevice(HdmiInput("hw2", "Netflix", "HDMI 2", named = true)))
    }
}
