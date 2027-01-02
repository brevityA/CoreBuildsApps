package tv.corebuilds.eq.apply

import tv.corebuilds.eq.dsp.DeviceIdentity
import tv.corebuilds.eq.dsp.HardwarePresets

/**
 * The setup check: what Core EQ can see and the exact, optional ADB steps for
 * anything Android does not let it grant itself. This screen never runs ADB.
 *
 * Android TV's ADB workflow depends on the TV OS: legacy Network debugging
 * uses the TCP port the TV exposes (often 5555); Wireless debugging with a
 * pairing code is supported on Android TV 13+ and uses separate, dynamic pair
 * and connect ports. The screen keeps those paths separate rather than
 * promising that 5555 works on every TV.
 *
 * Pure Kotlin on purpose: the decisions are unit-tested without Android.
 */
object SetupGuide {

    const val PACKAGE = "tv.corebuilds.eq"

    /** Classic ADB-over-TCP default only; use the port displayed by the TV if different. */
    const val CLASSIC_ADB_PORT = 5555

    const val PLATFORM_TOOLS_URL = "https://developer.android.com/tools/releases/platform-tools"

    val connectTemplate: String = "adb connect <TV-IP>:$CLASSIC_ADB_PORT"
    val wirelessPairTemplate: String = "adb pair <TV-IP>:<PAIRING-PORT>"
    val wirelessConnectTemplate: String = "adb connect <TV-IP>:<CONNECT-PORT>"
    val deviceListCommand: String = "adb devices -l"
    val dumpCommand: String = "adb shell pm grant $PACKAGE android.permission.DUMP"
    val overlayCommand: String = "adb shell appops set $PACKAGE SYSTEM_ALERT_WINDOW allow"
    val logcatCommand: String = "adb logcat -d -t 500 -s CoreEqCapture CoreEqStimulus CoreEqService CoreEqProfiles"

    enum class State { DONE, NEEDED, INFO }

    /** One row on the screen. [command] is what its Copy button puts on the clipboard. */
    data class Step(
        val id: String,
        val title: String,
        val state: State,
        val detail: String,
        val command: String?
    ) {
        /** Needs a computer, so the screen lists it last, under its own heading. */
        val computer: Boolean get() = id in COMPUTER_STEPS
    }

    private val COMPUTER_STEPS = listOf(
        "adb-basics", "connect", "wireless-pair", "wireless-connect", "adb-check", "dump", "logs", "adb-troubleshooting", "adb-security"
    )
    private val TV_STEPS = listOf("overlay", "measure", "output", "passthrough", "media-sessions", "device", "hardware", "spatial")

    /**
     * Checklist for the current state.
     *
     * - [dumpGranted]: `android.permission.DUMP` is granted (see DumpsysDiscovery.hasGrant).
     * - [overlayAllowed]: "Display over other apps" is allowed (see OverlayPermission.allowed).
     * - [outputKind] and [outputName]: current Android route (see OutputRoute.current).
     * - [hardware]: model matched from that route, or null (see HardwarePresets.detect).
     * - [detection]: TV/output brand detection, or null to omit that row.
     * - [measured]: whether this output has a profile, or null to omit that row.
     * - [passthroughRisk]: HDMI may bypass Android's mixer; it is not proof of bitstream playback.
     * - [spatialDetail]: read-only Android spatializer status, or null to omit the row.
     * - [mediaSessionAccessGranted]: whether optional Android Notification access is enabled.
     */
    fun steps(
        dumpGranted: Boolean,
        overlayAllowed: Boolean,
        outputKind: String?,
        outputName: String?,
        hardware: HardwarePresets.Model?,
        detection: DeviceIdentity.Detection? = null,
        measured: Boolean? = null,
        passthroughRisk: Boolean = false,
        spatialDetail: String? = null,
        mediaSessionAccessGranted: Boolean = false
    ): List<Step> = buildList {
        add(
            Step(
                id = "adb-basics",
                title = "Getting a computer ready",
                state = State.INFO,
                detail = "ADB is Google's free tool for sending commands to a TV. It is not needed for room measurement or for choosing a sound yourself. Download Platform-Tools on a Windows, Mac or Linux computer, unzip it, and open PowerShell or Terminal in that folder. On Windows type .\\adb.exe instead of adb; on Mac or Linux type ./adb. Use your own home network, and say yes on the TV when it asks.",
                command = null
            )
        )
        add(
            Step(
                id = "connect",
                title = "Connect to an older TV",
                state = State.INFO,
                detail = "Turn on Network debugging in the TV's Developer options. Put the TV's address in place of <TV-IP>, and use the port the TV shows (often 5555). This is not the Wireless debugging pairing port.",
                command = connectTemplate
            )
        )
        add(
            Step(
                id = "wireless-pair",
                title = "Connect to a newer TV · 1. Pair",
                state = State.INFO,
                detail = "On Android TV 13+, open Developer options → Wireless debugging → Pair device with pairing code. Put the address and port it shows into this command. Type the six-digit code when the computer asks, and never share it.",
                command = wirelessPairTemplate
            )
        )
        add(
            Step(
                id = "wireless-connect",
                title = "Connect to a newer TV · 2. Connect",
                state = State.INFO,
                detail = "Use the port on the main Wireless debugging screen (not the pairing-dialog port). Some computers connect by themselves after pairing.",
                command = wirelessConnectTemplate
            )
        )
        add(
            Step(
                id = "adb-check",
                title = "Check that it worked",
                state = State.INFO,
                detail = "The TV should be listed as device, not unauthorized or offline. With more than one TV, add adb -s and the name shown here to the commands that follow.",
                command = deviceListCommand
            )
        )
        add(
            Step(
                id = "adb-troubleshooting",
                title = "If it does not connect",
                state = State.INFO,
                detail = "‘adb’ not found: open the window in the unzipped Platform-Tools folder. ‘unauthorized’: say yes on the TV, then check again. ‘offline’ or refused: use the same home network, not guest Wi-Fi, turn debugging off and on, and copy the address and port exactly. Wireless debugging has different pair and connect ports. If the TV refuses the DUMP command, it doesn't allow that extra; choose the sound yourself in Listening.",
                command = null
            )
        )
        add(
            if (dumpGranted) {
                Step("dump", "See more playing apps (optional)", State.DONE, "Allowed. Core EQ can see more of the apps that play, though some TVs still hide a few.", null)
            } else {
                Step(
                    "dump",
                    "See more playing apps (optional)",
                    State.INFO,
                    "Not allowed yet. This Android permission (DUMP) lets Core EQ find more playing apps and correct one app at a time. Some TVs refuse it. Pick for me can work without it, using Notification access.",
                    dumpCommand
                )
            }
        )
        add(
            if (mediaSessionAccessGranted) {
                Step(
                    "media-sessions",
                    "Knowing which app is playing",
                    State.DONE,
                    "Allowed. Core EQ sees which app is playing, so Pick for me can choose the sound. It does not read notification text or anything else in the app.",
                    null
                )
            } else {
                Step(
                    "media-sessions",
                    "Knowing which app is playing (optional)",
                    State.INFO,
                    "Not allowed yet. Open Listening to let Pick for me see which app is playing. You can always choose the sound yourself without it.",
                    null
                )
            }
        )
        add(
            if (overlayAllowed) {
                Step("overlay", "Show the on-screen card", State.DONE, "Allowed. A small card can say which profile is on, over whatever you watch.", null)
            } else {
                Step(
                    "overlay",
                    "Show the on-screen card",
                    State.NEEDED,
                    "Turn on Display over other apps to see which profile is on while you watch. If the TV has no screen for that, use this command on a computer.",
                    overlayCommand
                )
            }
        )
        add(
            Step(
                id = "adb-security",
                title = "Turn debugging off when finished",
                state = State.INFO,
                detail = "Debugging lets a computer control the TV. When you are done, turn off Wireless debugging or Network debugging in Developer options.",
                command = null
            )
        )
        add(
            Step(
                id = "logs",
                title = "Send a log when something goes wrong",
                state = State.INFO,
                detail = "Make the problem happen again, then run this. It shows only what Core EQ wrote. Read it before you share it.",
                command = logcatCommand
            )
        )
        add(
            Step(
                id = "output",
                title = "Sound output",
                state = State.INFO,
                detail = outputDetail(outputKind, outputName),
                command = null
            )
        )
        if (passthroughRisk) {
            add(
                Step(
                    id = "passthrough",
                    title = "Check Surround sound on the TV",
                    state = State.INFO,
                    detail = "Films in Dolby or DTS can skip Core EQ over HDMI or optical. To stop that, set Surround sound (or Audio format) to Never or PCM on the TV. Core EQ can't see how it is set now.",
                    command = null
                )
            )
        }
        detection?.let { add(deviceRow(it)) }
        spatialDetail?.let {
            add(Step("spatial", "Spatial audio", State.INFO, it, null))
        }
        if (measured == false) {
            add(
                Step(
                    id = "measure",
                    title = "Measure this output",
                    state = State.INFO,
                    detail = "These speakers have not been measured yet. Choose Measure on Home.",
                    command = null
                )
            )
        }
        if (hardware != null) {
            add(
                Step(
                    id = "hardware",
                    title = "Detected: ${hardware.name}",
                    state = State.INFO,
                    detail = "Its presets come first in Manual EQ. They are a starting point; measuring your room is better.",
                    command = null
                )
            )
        }
    }.sortedBy { (TV_STEPS + COMPUTER_STEPS).indexOf(it.id) }

    /** Plain-text support report. [deviceDetails] is supplied only on explicit Copy report. */
    fun report(steps: List<Step>, deviceDetails: List<String> = emptyList()): String = buildString {
        append("Core EQ setup check\n")
        append("Privacy: no IP address, serial number, pairing code or microphone audio is included. Review before sharing.\n")
        if (deviceDetails.isNotEmpty()) {
            append("Device and app\n")
            deviceDetails.forEach { detail -> append("  ").append(detail).append('\n') }
        }
        for (step in steps) {
            val tag = when (step.state) {
                State.DONE -> "[done]"
                State.NEEDED -> "[needed]"
                State.INFO -> "[info]"
            }
            append(tag).append(' ').append(step.title).append('\n')
            append("    ").append(step.detail).append('\n')
            step.command?.let { append("    ").append(it).append('\n') }
        }
    }

    private fun deviceRow(detection: DeviceIdentity.Detection): Step {
        val lines = mutableListOf<String>()
        val tv = detection.tvBrand
        lines += if (tv != null) "TV: ${tv.name}." else "TV: make not known."
        when {
            detection.ambiguous -> lines += "The speakers have the TV's own name, so it may be the TV itself."
            detection.outputBrand != null -> lines += "Output: ${detection.outputBrand.name}."
            else -> lines += "Speakers: make not known."
        }
        return Step("device", "Detected devices", State.INFO, lines.joinToString(" "), null)
    }

    private fun outputDetail(kind: String?, name: String?): String {
        if (kind == null) return "Android doesn't say where the sound goes."
        val label = OutputRoute.label(kind)
        val named = name?.trim()?.takeIf { it.isNotEmpty() && !it.equals(label, ignoreCase = true) }
        return if (named == null) "Playing through $label." else "Playing through $label: $named."
    }
}
