package tv.corebuilds.launcher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which devices switch the TV to themselves when they come on. */
class AutoInputTest {
    private val xbox = HdmiInput("hdmi2", "HDMI 2", "XBOX")
    private val bar = HdmiInput("hdmi1", "HDMI 1", "JBL Bar 2.0")
    private val bare = HdmiInput("hdmi3", "HDMI 3", null)

    @Test
    fun consolesAreKnownByTheirCecName() {
        listOf("XBOX", "Xbox Series X", "PlayStation 5", "PS5", "Nintendo Switch").forEach { assertTrue(it, AutoInput.isConsole(it)) }
        listOf("JBL Bar 2.0", "Chromecast", "Apple TV", null).forEach { assertFalse("$it", AutoInput.isConsole(it)) }
    }

    @Test
    fun eachModeSwitchesTheRightDevices() {
        val consoles = AutoInputSettings(AutoSwitch.CONSOLES)
        assertTrue(AutoInput.wants(consoles, xbox))
        assertFalse(AutoInput.wants(consoles, bar))
        val any = AutoInputSettings(AutoSwitch.ANY)
        assertTrue(AutoInput.wants(any, bar) && AutoInput.wants(any, bare))
        val chosen = AutoInputSettings(AutoSwitch.CHOSEN, chosen = setOf("hdmi1"))
        assertTrue(AutoInput.wants(chosen, bar))
        assertFalse(AutoInput.wants(chosen, xbox))
        assertFalse(AutoInput.wants(AutoInputSettings(AutoSwitch.OFF), xbox))
    }
}
