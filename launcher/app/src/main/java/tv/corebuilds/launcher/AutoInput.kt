package tv.corebuilds.launcher

import android.content.Context
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/** Which devices switch the TV to themselves when they come on. */
internal enum class AutoSwitch { OFF, CONSOLES, ANY, CHOSEN }

internal data class AutoInputSettings(
    val mode: AutoSwitch = AutoSwitch.CONSOLES,
    /** Input ids (the HDMI port's) that switch when [mode] is CHOSEN. */
    val chosen: Set<String> = emptySet(),
    /** Only switch when Home is in front, never over an app you are watching. */
    val homeOnly: Boolean = false,
)

/**
 * One-touch play for a TV that does not do it itself. When a device turns on,
 * HDMI-CEC announces it and Android adds (or updates) a TV input for it under
 * its HDMI port; this switches to that port, if the settings say this device
 * should. It runs in [CoreKeysService], so it works over any app, not only
 * while Home is open.
 */
internal object AutoInput {
    private const val TAG = "CoreInputs"
    private const val KEY_MODE = "auto_input_mode"
    private const val KEY_CHOSEN = "auto_input_chosen"
    private const val KEY_HOME_ONLY = "auto_input_home_only"

    /** Names a console reports over CEC. */
    private val CONSOLE = Regex("xbox|playstation|\\bps[345]\\b|nintendo|switch|steam ?deck|ayaneo|rog ally|nvidia shield", RegexOption.IGNORE_CASE)

    fun isConsole(name: String?) = name != null && CONSOLE.containsMatchIn(name)

    fun read(context: Context): AutoInputSettings {
        val p = context.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE)
        return AutoInputSettings(
            mode = AutoSwitch.entries.firstOrNull { it.name == p.getString(KEY_MODE, null) } ?: AutoInputSettings().mode,
            chosen = p.getStringSet(KEY_CHOSEN, emptySet())!!.toSet(),
            homeOnly = p.getBoolean(KEY_HOME_ONLY, false),
        )
    }

    fun write(context: Context, s: AutoInputSettings) {
        context.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, s.mode.name)
            .putStringSet(KEY_CHOSEN, s.chosen)
            .putBoolean(KEY_HOME_ONLY, s.homeOnly)
            .apply()
    }

    /** Whether [input] switches by itself under [s]. */
    fun wants(s: AutoInputSettings, input: HdmiInput): Boolean = when (s.mode) {
        AutoSwitch.OFF -> false
        AutoSwitch.CONSOLES -> isConsole(TvInputs.cecDevice(input))
        AutoSwitch.ANY -> true
        AutoSwitch.CHOSEN -> input.id in s.chosen
    }

    /**
     * Watches the TV's inputs while [context] (the key service) lives.
     * [foreground] says which app is in front; [switch] does the switching.
     */
    class Watcher(
        private val context: Context,
        private val foreground: () -> String?,
        private val switch: (HdmiInput) -> Unit,
    ) {
        private val handler = Handler(Looper.getMainLooper())
        private val manager = context.getSystemService(TvInputManager::class.java)
        private val startedAt = SystemClock.elapsedRealtime()
        private val lastSwitch = HashMap<String, Long>()
        /** The CEC device names already present on each port, so only a newcomer counts. */
        private var known: Map<String, String?> = snapshot()

        private val callback = object : TvInputManager.TvInputCallback() {
            override fun onInputAdded(inputId: String) = changed(inputId, "added")
            override fun onInputUpdated(inputId: String) = changed(inputId, "updated")
            override fun onTvInputInfoUpdated(inputInfo: TvInputInfo) = changed(inputInfo.id, "updated")
            override fun onInputStateChanged(inputId: String, state: Int) {
                if (state == TvInputManager.INPUT_STATE_CONNECTED) changed(inputId, "connected")
            }
            override fun onInputRemoved(inputId: String) {
                handler.postDelayed({ known = snapshot() }, 500)
            }
        }

        fun start() {
            try { manager?.registerCallback(callback, handler) } catch (e: Exception) { Log.w(TAG, "no TV input callbacks", e) }
            Log.i(TAG, "watching ${known.size} HDMI inputs")
        }

        fun stop() {
            try { manager?.unregisterCallback(callback) } catch (_: Exception) {}
            handler.removeCallbacksAndMessages(null)
        }

        private fun snapshot(): Map<String, String?> = TvInputs.hdmi(context, fresh = true).associate { it.id to it.device }

        private fun changed(inputId: String, why: String) {
            // CEC fills in the device's name a moment after it appears: read the inputs once it has.
            handler.postDelayed({ check(inputId, why) }, 1500)
        }

        private fun check(inputId: String, why: String) {
            val before = known
            val now = TvInputs.hdmi(context, fresh = true)
            known = now.associate { it.id to it.device }
            val all = try { manager?.tvInputList.orEmpty() } catch (_: Exception) { emptyList() }
            // A CEC device's input sits under its HDMI port: the port is what we switch to.
            val portId = all.firstOrNull { it.id == inputId }?.parentId ?: inputId
            val input = now.firstOrNull { it.id == portId } ?: return
            Log.i(TAG, "$why $inputId → ${input.label} (${input.device ?: "no CEC name"})")
            // At start-up every input reports in; that is not a device turning on.
            if (SystemClock.elapsedRealtime() - startedAt < 15_000) return
            // A device that was already there and kept its name only refreshed.
            if (why == "updated" && before[portId] == input.device && input.device != null) return
            val s = read(context)
            if (!wants(s, input)) return
            val front = foreground()
            if (s.homeOnly && front != null && front != Bridge.launcherPackage(context)) {
                Log.i(TAG, "not switching: $front is in front"); return
            }
            val at = SystemClock.elapsedRealtime()
            if (at - (lastSwitch[portId] ?: 0L) < 60_000) return
            lastSwitch[portId] = at
            Log.i(TAG, "switching to ${input.label}")
            switch(input)
        }
    }
}
