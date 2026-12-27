package tv.corebuilds.eq

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.corebuilds.eq.apply.OutputRoute
import tv.corebuilds.eq.apply.SetupGuide
import tv.corebuilds.eq.apply.SetupGuide.State
import tv.corebuilds.eq.dsp.DeviceIdentity
import tv.corebuilds.eq.dsp.HardwarePresets

class SetupGuideTest {

    private fun step(steps: List<SetupGuide.Step>, id: String) = steps.single { it.id == id }

    @Test
    fun aFullyGrantedSetupNeedsNoPermissionCommands() {
        val steps = SetupGuide.steps(true, true, OutputRoute.SPEAKER, null, null)
        assertEquals(State.DONE, step(steps, "dump").state)
        assertEquals(State.DONE, step(steps, "overlay").state)
        assertNull(step(steps, "dump").command)
        assertNull(step(steps, "overlay").command)
        assertTrue(steps.none { it.id == "hardware" })
    }

    @Test
    fun missingPermissionsGiveTheExactCommandForThisPackage() {
        val steps = SetupGuide.steps(false, false, null, null, null)
        assertEquals(State.INFO, step(steps, "dump").state)
        assertEquals("adb shell pm grant tv.corebuilds.eq android.permission.DUMP", step(steps, "dump").command)
        assertEquals("adb shell appops set tv.corebuilds.eq SYSTEM_ALERT_WINDOW allow", step(steps, "overlay").command)
    }

    @Test
    fun beginnerHelpExplainsOptionalAdbAndLinksOnlyToGooglePlatformTools() {
        val steps = SetupGuide.steps(false, false, null, null, null)
        val basics = step(steps, "adb-basics")
        val troubleshooting = step(steps, "adb-troubleshooting")
        assertEquals(State.INFO, basics.state)
        assertTrue(basics.detail.contains("not needed for room measurement"))
        assertTrue(SetupGuide.PLATFORM_TOOLS_URL.startsWith("https://developer.android.com/"))
        assertTrue(troubleshooting.detail.contains("unauthorized"))
        assertTrue(troubleshooting.detail.contains("different pair and connect ports"))
        assertTrue(troubleshooting.detail.contains("choose the sound yourself"))
    }

    @Test
    fun theClassicConnectLineKeepsAPlaceholderAndNamesItsPortLimit() {
        val steps = SetupGuide.steps(true, true, null, null, null)
        val connect = step(steps, "connect")
        assertEquals("adb connect <TV-IP>:5555", connect.command)
        assertTrue(connect.detail.contains("often 5555"))
        assertTrue(connect.detail.contains("not the Wireless debugging pairing port"))
    }

    @Test
    fun wirelessDebuggingUsesSeparatePairAndConnectPortPlaceholders() {
        val steps = SetupGuide.steps(true, true, null, null, null)
        assertEquals("adb pair <TV-IP>:<PAIRING-PORT>", step(steps, "wireless-pair").command)
        assertEquals("adb connect <TV-IP>:<CONNECT-PORT>", step(steps, "wireless-connect").command)
        assertTrue(step(steps, "wireless-pair").detail.contains("Android TV 13+"))
        assertTrue(step(steps, "wireless-connect").detail.contains("not the pairing-dialog port"))
    }

    @Test
    fun setupOffersAFilteredLogCommandAndRemindsPeopleToTurnAdbOff() {
        val steps = SetupGuide.steps(true, true, null, null, null)
        val logs = step(steps, "logs")
        val command = logs.command ?: error("log row should have a copyable command")
        assertTrue(command.contains("CoreEqCapture"))
        assertTrue(command.contains("CoreEqService"))
        assertNull(step(steps, "adb-security").command)
        assertTrue(step(steps, "adb-security").detail.contains("turn off"))
    }

    @Test
    fun aDetectedSoundbarAddsItsRowAndAnOutputNameOnlyWhenItDiffers() {
        val bar = HardwarePresets.MODELS.single { it.id == "jbl-bar-2-0-all-in-one" }
        val steps = SetupGuide.steps(true, true, OutputRoute.HDMI_ARC, "JBL BAR 2.0", bar)
        assertEquals("Detected: JBL Bar 2.0", step(steps, "hardware").title)
        assertEquals("Playing through HDMI ARC (soundbar or receiver): JBL BAR 2.0.", step(steps, "output").detail)

        val generic = SetupGuide.steps(true, true, OutputRoute.HDMI_ARC, OutputRoute.label(OutputRoute.HDMI_ARC), null)
        assertEquals("Playing through HDMI ARC (soundbar or receiver).", step(generic, "output").detail)
    }

    @Test
    fun theReportListsEveryRowAndEveryCommandToCopy() {
        val report = SetupGuide.report(SetupGuide.steps(false, true, null, null, null))
        assertTrue(report.startsWith("Core EQ setup check\n"))
        assertTrue(report.contains("[info] See more playing apps (optional)"))
        assertTrue(report.contains("[info] Knowing which app is playing (optional)"))
        assertTrue(report.contains("    adb shell pm grant tv.corebuilds.eq android.permission.DUMP"))
        assertTrue(report.contains("[done] Show the on-screen card"))
        assertTrue(report.contains("pairing code"))
    }

    @Test
    fun copiedReportCanIncludeUsefulDeviceDetailsWithoutSecrets() {
        val report = SetupGuide.report(
            SetupGuide.steps(true, true, OutputRoute.SPEAKER, null, null),
            listOf("TV: Example model", "Android: 16 (API 36)", "Core EQ: 1.5.1 (12)")
        )
        assertTrue(report.contains("Device and app"))
        assertTrue(report.contains("TV: Example model"))
        assertTrue(report.contains("no IP address, serial number, pairing code"))
        assertFalse(report.contains("123456"))
    }

    @Test
    fun aSoundbarNamedAfterTheTvIsNotClaimedAsOne() {
        val tv = DeviceIdentity.brandForManufacturer("sony")
        val detection = DeviceIdentity.detect("sony", OutputRoute.HDMI_ARC, "Sony TV", listOf("Sony TV"))
        val steps = SetupGuide.steps(true, true, OutputRoute.HDMI_ARC, "Sony TV", null, detection, measured = false)
        val device = step(steps, "device").detail
        assertTrue(device.contains("TV: Sony."))
        assertTrue(device.contains("may be the TV itself"))
        assertEquals(tv, detection.tvBrand)
        assertEquals("Measure this output", step(steps, "measure").title)
        assertEquals(State.INFO, step(steps, "measure").state)
    }

    @Test
    fun aMeasuredOutputShowsNoMeasureRow() {
        val steps = SetupGuide.steps(true, true, OutputRoute.SPEAKER, null, null, measured = true)
        assertTrue(steps.none { it.id == "measure" })
        assertTrue(steps.none { it.id == "device" })
    }

    @Test
    fun aPossiblePassthroughAddsAWarningRowWithNoCommand() {
        val steps = SetupGuide.steps(true, true, OutputRoute.HDMI, "TV", null, passthroughRisk = true)
        val row = step(steps, "passthrough")
        assertEquals(State.INFO, row.state)
        assertNull(row.command)
        assertTrue(row.detail.contains("PCM"))
        assertEquals(0, SetupGuide.steps(true, true, OutputRoute.HDMI, "TV", null, passthroughRisk = true)
            .count { it.state == State.NEEDED })
    }

    @Test
    fun noPassthroughRiskAddsNoRow() {
        val steps = SetupGuide.steps(true, true, OutputRoute.SPEAKER, null, null)
        assertTrue(steps.none { it.id == "passthrough" })
    }

    @Test
    fun aSpatialLineIsAReadOnlyInfoRow() {
        val steps = SetupGuide.steps(true, true, OutputRoute.SPEAKER, null, null, spatialDetail = "Spatial audio is on.")
        val row = step(steps, "spatial")
        assertEquals(State.INFO, row.state)
        assertNull(row.command)
    }

    @Test
    fun mediaSessionIdentityIsPresentedAsOptionalAndExplicitlyLimited() {
        val off = step(SetupGuide.steps(false, false, null, null, null), "media-sessions")
        assertEquals(State.INFO, off.state)
        assertNull(off.command)
        assertTrue(off.detail.contains("choose the sound yourself without it"))

        val on = step(
            SetupGuide.steps(false, false, null, null, null, mediaSessionAccessGranted = true),
            "media-sessions"
        )
        assertEquals(State.DONE, on.state)
        assertTrue(on.detail.contains("does not read notification text"))
    }

    @Test
    fun everythingThatNeedsAComputerComesLast() {
        val steps = SetupGuide.steps(false, false, OutputRoute.HDMI, "TV", null, measured = false, passthroughRisk = true, spatialDetail = "Off")
        assertEquals("overlay", steps.first().id)
        assertEquals(steps.sortedBy { it.computer }, steps)
        assertEquals("adb-basics", steps.first { it.computer }.id)
        assertEquals(steps.size, steps.map { it.id }.toSet().size)
    }

    @Test
    fun noSpatialLineWhenNotRead() {
        val steps = SetupGuide.steps(true, true, OutputRoute.SPEAKER, null, null)
        assertTrue(steps.none { it.id == "spatial" })
    }
}
