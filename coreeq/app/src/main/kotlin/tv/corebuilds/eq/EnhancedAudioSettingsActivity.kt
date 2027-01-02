package tv.corebuilds.eq

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import tv.corebuilds.eq.apply.EqService
import tv.corebuilds.eq.apply.LowVolumeBass
import tv.corebuilds.eq.apply.OutputRoute
import tv.corebuilds.eq.apply.SurroundOutput
import tv.corebuilds.eq.apply.VolumeLevel
import tv.corebuilds.eq.dsp.TimeBasedSuggestions
import tv.corebuilds.eq.ui.EnhancedAudioPrefs
import tv.corebuilds.eq.dsp.NightMode
import tv.corebuilds.eq.ui.showLevel
import tv.corebuilds.eq.ui.showSwitch
import tv.corebuilds.eq.ui.stepWithLeftRight

/**
 * Extra effects: the opt-in layers on top of room correction.
 *
 * Dialogue boost and Low-volume bass (1.3.0) are tone layers summed into the
 * correction itself ([ToneLayers]); bass boost and the loudness enhancer are
 * separate platform effects on each corrected session; night mode tightens
 * the DynamicsProcessing limiter. All are off until switched on here, and
 * each change applies at once. Room correction itself never changes on this
 * screen. Since 1.3.0 the explanation sits in one panel that follows focus
 * ([Row]), so all five switches fit on one screen.
 *
 * 1.10.0 adds Stereo speakers, for 5.1 on two speakers: a tone layer (the
 * centre the fold buries, and a guard below the speaker's roll-off) plus the
 * one system setting it needs, Surround sound set to Never, which Core EQ
 * changes itself on Android 12+ once allowed and puts back when switched off
 * ([SurroundOutput]).
 *
 * Unreachable in 1.2.0 (not in the manifest, no way in), while every one
 * of these effects except night mode ran by default.
 */
class EnhancedAudioSettingsActivity : TvActivity() {

    private lateinit var prefs: EnhancedAudioPrefs
    private lateinit var btnStereo: Button
    private lateinit var btnDialogue: Button
    private lateinit var btnLowBass: Button
    private lateinit var btnBass: Button
    private lateinit var btnLoudness: Button
    private lateinit var btnNight: Button
    private lateinit var btnAutoLoudness: Button
    private lateinit var btnAutoLoudnessUpgrade: Button
    private lateinit var btnReset: Button
    private lateinit var textDetailTitle: TextView
    private lateinit var textDetailBody: TextView
    private lateinit var textDetailStatus: TextView

    /** The six switches, each with the name and note the panel shows while it has focus. */
    private enum class Row(@StringRes val title: Int, @StringRes val note: Int) {
        STEREO(R.string.extras_name_stereo, R.string.extras_stereo_note),
        DIALOGUE(R.string.extras_name_dialogue, R.string.extras_dialogue_note),
        LOW_BASS(R.string.extras_name_low_bass, R.string.extras_low_bass_note),
        BASS(R.string.extras_name_bass, R.string.extras_bass_note),
        LOUDNESS(R.string.extras_name_loudness, R.string.extras_loudness_note),
        NIGHT(R.string.extras_name_night, R.string.extras_night_note),
        AUTO_LOUDNESS(R.string.extras_name_auto_loudness, R.string.extras_auto_loudness_note),
        AUTO_LOUDNESS_UPGRADE(R.string.extras_name_auto_loudness_upgrade, R.string.extras_auto_loudness_upgrade_note),
        RESET(R.string.extras_name_reset, R.string.extras_reset_note)
    }

    private var shown = Row.STEREO

    // While this screen is up, the Low-volume bass line follows the volume
    // keys the same way the service does (Settings.System plus the
    // system's volume broadcast), instead of showing the volume at open.
    private val volumeObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refresh()
    }
    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_enhanced_audio_settings)
        prefs = EnhancedAudioPrefs(this)

        btnStereo = findViewById(R.id.btn_extras_stereo)
        btnDialogue = findViewById(R.id.btn_extras_dialogue)
        btnLowBass = findViewById(R.id.btn_extras_low_bass)
        btnBass = findViewById(R.id.btn_extras_bass)
        btnLoudness = findViewById(R.id.btn_extras_loudness)
        btnNight = findViewById(R.id.btn_extras_night)
        btnAutoLoudness = findViewById(R.id.btn_extras_auto_loudness)
        btnAutoLoudnessUpgrade = findViewById(R.id.btn_extras_auto_loudness_upgrade)
        btnReset = findViewById(R.id.btn_extras_reset)
        textDetailTitle = findViewById(R.id.text_extras_detail_title)
        textDetailBody = findViewById(R.id.text_extras_detail_body)
        textDetailStatus = findViewById(R.id.text_extras_detail_status)

        for ((button, row) in listOf(
            btnStereo to Row.STEREO,
            btnDialogue to Row.DIALOGUE,
            btnLowBass to Row.LOW_BASS,
            btnBass to Row.BASS,
            btnLoudness to Row.LOUDNESS,
            btnNight to Row.NIGHT,
            btnAutoLoudness to Row.AUTO_LOUDNESS,
            btnAutoLoudnessUpgrade to Row.AUTO_LOUDNESS_UPGRADE,
            btnReset to Row.RESET
        )) {
            button.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    shown = row
                    renderDetail()
                }
            }
        }

        btnStereo.setOnClickListener {
            if (prefs.stereoSpeakersEnabled) stereoOff() else stereoOn()
            changed()
        }
        // Clarity (was the Dialogue boost switch): OK cycles 0 → +3 dB, Left/Right step.
        btnDialogue.setOnClickListener {
            setClarity(if (prefs.clarityDb >= EnhancedAudioPrefs.CLARITY_MAX_DB) 0.0 else prefs.clarityDb + EnhancedAudioPrefs.CLARITY_STEP_DB)
        }
        btnDialogue.stepWithLeftRight(
            canDown = { prefs.clarityDb > 0.0 },
            down = { setClarity(prefs.clarityDb - EnhancedAudioPrefs.CLARITY_STEP_DB) },
            canUp = { prefs.clarityDb < EnhancedAudioPrefs.CLARITY_MAX_DB },
            up = { setClarity(prefs.clarityDb + EnhancedAudioPrefs.CLARITY_STEP_DB) }
        )
        btnLowBass.setOnClickListener {
            val on = !prefs.lowVolumeBassEnabled
            // Turning it on starts afresh: this output's volume right now
            // becomes its reference (recorded by the refresh below), and every
            // other output records its own the first time it is used.
            if (on) prefs.clearLowVolumeReferences()
            prefs.lowVolumeBassEnabled = on
            changed()
        }
        btnBass.setOnClickListener {
            prefs.bassBoostEnabled = !prefs.bassBoostEnabled
            changed()
        }
        btnLoudness.setOnClickListener {
            prefs.loudnessEnhancerEnabled = !prefs.loudnessEnhancerEnabled
            changed()
        }
        // Night mode (was a switch): OK cycles Off → Light → Strong, Left/Right step.
        btnNight.setOnClickListener { setNight(prefs.nightLevel.next()) }
        btnNight.stepWithLeftRight(
            canDown = { prefs.nightLevel != NightMode.Level.OFF },
            down = { setNight(prefs.nightLevel.previous()) },
            canUp = { prefs.nightLevel != NightMode.Level.STRONG },
            up = { setNight(prefs.nightLevel.next()) }
        )
        btnReset.setOnClickListener { resetAll() }
        btnAutoLoudness.setOnClickListener {
            if (prefs.autoLoudnessEnabled) {
                prefs.autoLoudnessEnabled = false
                changed()
            } else autoLoudnessOn()
        }
        btnAutoLoudnessUpgrade.setOnClickListener {
            btnAutoLoudness.requestFocus() // before refresh() hides the focused button
            autoLoudnessOn()
        }
        refresh()
        focusOnOpen(btnStereo)
    }

    override fun onStart() {
        super.onStart()
        contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, volumeObserver)
        ContextCompat.registerReceiver(
            this, volumeReceiver, IntentFilter(VOLUME_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onResume() {
        super.onResume()
        // Back from "Modify system settings": finish what switching Stereo
        // speakers on asked for, once.
        if (prefs.stereoSpeakersEnabled && prefs.surroundPending && SurroundOutput.canChange(this)) {
            prefs.surroundPending = false
            setSurroundNever()
            changed()
        }
        // Switched off while the old mode could not be put back: try again.
        if (!prefs.stereoSpeakersEnabled && prefs.surroundRestoreMode != null) restoreSurround()
        refresh() // the volume may have moved while this screen was away
    }

    override fun onStop() {
        contentResolver.unregisterContentObserver(volumeObserver)
        unregisterReceiver(volumeReceiver)
        super.onStop()
    }

    /**
     * The tone layer goes on at once; the Surround sound setting changes only
     * where this output could carry a bitstream, and only to Never.
     */
    private fun stereoOn() {
        prefs.stereoSpeakersEnabled = true
        val action = SurroundOutput.onAction(
            SurroundOutput.read(this), Build.VERSION.SDK_INT, SurroundOutput.canChange(this), bitstreamOutput()
        )
        when (action) {
            SurroundOutput.OnAction.SET_NEVER -> setSurroundNever()
            SurroundOutput.OnAction.ASK_PERMISSION -> {
                prefs.surroundPending = true
                askWriteSettings()
            }
            else -> Unit
        }
    }

    /** Puts back the Surround sound mode Core EQ replaced, if it is still Never. */
    private fun stereoOff() {
        prefs.stereoSpeakersEnabled = false
        prefs.surroundPending = false
        restoreSurround()
    }

    /**
     * The saved mode is forgotten only once it is back, or no longer Core EQ's
     * to restore. If Android refuses (the permission was taken away), it is
     * kept, retried on the next visit, and the panel says how to do it by hand.
     */
    private fun restoreSurround() {
        // The saved mode comes back only once Android has accepted it (SurroundOutput.restore);
        // until then it stays, so a withdrawn permission cannot lose the user's own setting.
        prefs.surroundRestoreMode = SurroundOutput.restore(
            prefs.surroundRestoreMode,
            SurroundOutput.read(this)
        ) { mode -> SurroundOutput.write(this, mode) }
    }

    private fun setSurroundNever() {
        val before = SurroundOutput.read(this)
        if (!SurroundOutput.mayBypass(before)) return
        if (SurroundOutput.write(this, SurroundOutput.NEVER)) prefs.surroundRestoreMode = before
    }

    /** Android's "Modify system settings" page for Core EQ; where a TV has none, the panel gives the ADB line. */
    private fun askWriteSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName"))
            )
        } catch (_: ActivityNotFoundException) {
            // Shown in the panel instead: SurroundOutput.adbAllowCommand().
        }
    }

    private fun bitstreamOutput(): Boolean =
        OutputRoute.mayCarryBitstream(this, OutputRoute.current(this)?.kind)

    private fun setClarity(db: Double) {
        prefs.clarityDb = db
        changed()
    }

    private fun setNight(level: NightMode.Level) {
        prefs.nightLevel = level
        changed()
    }

    /**
     * Every effect on this screen back to off, Stereo speakers through
     * its own switch-off so Surround sound is put back. Room correction,
     * profiles and manual EQ are not on this screen and are not touched. No
     * confirmation: each one is a single press to turn back on, and the panel
     * says what was reset.
     */
    private fun resetAll() {
        if (prefs.stereoSpeakersEnabled) stereoOff()
        prefs.lowVolumeBassEnabled = false
        prefs.bassBoostEnabled = false
        prefs.loudnessEnhancerEnabled = false
        prefs.autoLoudnessEnabled = false
        prefs.resetListening()
        changed()
        textDetailStatus.setText(R.string.extras_reset_done)
        textDetailStatus.visibility = View.VISIBLE
    }

    /**
     * The corrected Auto loudness. Like Low-volume bass it starts afresh: the
     * volume now becomes this output's reference, so nothing is added until
     * the volume goes below it. The two are mutually exclusive.
     */
    private fun autoLoudnessOn() {
        prefs.clearLowVolumeReferences()
        prefs.lowVolumeBassEnabled = false
        prefs.autoLoudnessEnabled = true
        LowVolumeBass.read(this, prefs) // records the reference, so the panel is right at once
        changed()
    }

    private fun changed() {
        refresh()
        if (EqService.running) EqService.send(this, EqService.ACTION_RELOAD_PREFS)
    }

    private fun refresh() {
        btnStereo.showSwitch(prefs.stereoSpeakersEnabled, R.string.extras_stereo_on, R.string.extras_stereo_off)
        val clarity = prefs.clarityDb
        btnDialogue.showLevel(
            if (clarity > 0.0) getString(R.string.extras_clarity_level, clarity) else getString(R.string.extras_clarity_off),
            clarity > 0.0,
            getString(R.string.extras_clarity_spoken, if (clarity > 0.0) getString(R.string.extras_clarity_value, clarity) else getString(R.string.extras_level_off))
        )
        btnLowBass.showSwitch(prefs.lowVolumeBassEnabled, R.string.extras_low_bass_on, R.string.extras_low_bass_off)
        btnBass.showSwitch(prefs.bassBoostEnabled, R.string.extras_bass_on, R.string.extras_bass_off)
        btnLoudness.showSwitch(prefs.loudnessEnhancerEnabled, R.string.extras_loudness_on, R.string.extras_loudness_off)
        val night = prefs.nightLevel
        btnNight.showLevel(
            getString(R.string.extras_night_level, night.title),
            night != NightMode.Level.OFF,
            getString(R.string.extras_night_spoken, night.title)
        )
        val legacyLoudness = prefs.autoLoudnessLegacy
        btnAutoLoudness.showSwitch(
            prefs.autoLoudnessEnabled,
            if (legacyLoudness) R.string.extras_auto_loudness_on_old else R.string.extras_auto_loudness_on,
            R.string.extras_auto_loudness_off
        )
        btnAutoLoudnessUpgrade.visibility = if (legacyLoudness) View.VISIBLE else View.GONE
        renderDetail()
    }

    /** The focused switch's name and note; for Low-volume bass, also where this output's reference sits now. */
    private fun renderDetail() {
        textDetailTitle.setText(shown.title)
        textDetailBody.setText(shown.note)
        val status = when (shown) {
            Row.LOW_BASS -> lowBassStatus()
            Row.STEREO -> stereoStatus()
            Row.AUTO_LOUDNESS -> autoLoudnessStatus()
            Row.NIGHT -> nightStatus()
            else -> null
        }
        textDetailStatus.text = status.orEmpty()
        textDetailStatus.visibility = if (status == null) View.GONE else View.VISIBLE
        fitDetailPanel()
    }

    /**
     * The panel stays put beside the list (1.12.0). A new explanation starts at
     * its top; if it runs past the panel, the panel takes focus on Right so the
     * rest can be scrolled into view, says so at its foot, and Left goes back to
     * the switch it explains. Otherwise it is not a stop at all.
     */
    private fun fitDetailPanel() {
        val panel = findViewById<ScrollView>(R.id.scroll_extras_detail)
        val more = findViewById<View>(R.id.text_extras_detail_more)
        panel.scrollTo(0, 0)
        val switch = rowButton(shown)
        panel.nextFocusLeftId = switch.id
        panel.post {
            more.visibility = View.GONE
            val content = panel.getChildAt(0) ?: return@post
            content.measure(
                View.MeasureSpec.makeMeasureSpec(panel.width - panel.paddingLeft - panel.paddingRight, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            val overflows = content.measuredHeight > panel.height - panel.paddingTop - panel.paddingBottom
            more.visibility = if (overflows) View.VISIBLE else View.GONE
            panel.isFocusable = overflows
        }
    }

    private fun rowButton(row: Row): Button = when (row) {
        Row.STEREO -> btnStereo
        Row.DIALOGUE -> btnDialogue
        Row.LOW_BASS -> btnLowBass
        Row.BASS -> btnBass
        Row.LOUDNESS -> btnLoudness
        Row.NIGHT -> btnNight
        Row.AUTO_LOUDNESS -> btnAutoLoudness
        Row.AUTO_LOUDNESS_UPGRADE -> btnAutoLoudnessUpgrade
        Row.RESET -> btnReset
    }

    /** While Low-volume bass is on: where this output's reference sits and what it adds right now; null while off. */
    private fun lowBassStatus(): String? {
        if (!prefs.lowVolumeBassEnabled) return null
        val reading = LowVolumeBass.read(this, prefs)
        val reference = reading.referenceDb
        val now = reading.nowDb
        if (reference == null || now == null) return getString(R.string.extras_low_bass_unknown)
        val effect = if (reading.liftDb > 0.0) {
            getString(R.string.extras_low_bass_lift, reading.liftDb)
        } else {
            getString(R.string.extras_low_bass_flat)
        }
        return getString(R.string.extras_low_bass_status, reference, now, effect)
    }

    /** While Night mode is focused: time-based suggestion if it is evening or night; null otherwise. */
    private fun nightStatus(): String? {
        val suggestion = TimeBasedSuggestions.suggestionAt()
        return if (suggestion != null) suggestion.message else null
    }

    /** While Auto loudness is on: where this output's reference sits and what it adds right now; null while off. */
    private fun autoLoudnessStatus(): String? {
        if (!prefs.autoLoudnessEnabled) return null
        if (prefs.autoLoudnessLegacy) return getString(R.string.extras_auto_loudness_old_status)
        val route = OutputRoute.current(this)?.let { "${it.kind}|${it.name}" } ?: OutputRoute.UNKNOWN
        val reference = prefs.lowVolumeReferenceDb(route)
        val now = VolumeLevel.mediaDb(this)
        if (reference == null || now == null) return getString(R.string.extras_auto_loudness_unknown)
        val dbBelowRef = reference - now
        if (dbBelowRef <= 0.0) return getString(R.string.extras_auto_loudness_flat)
        return getString(R.string.extras_auto_loudness_status, reference, now, dbBelowRef)
    }

    /**
     * While Stereo speakers is on: whether Android folds 5.1 before Core EQ on
     * this output, and if not, what to change; null while off.
     */
    private fun stereoStatus(): String? {
        val mode = SurroundOutput.read(this)
        // One decision table ([SurroundOutput.status], unit-tested): with the write
        // permission in hand and the setting still not Never, asking for the
        // permission again would be a lie (#413 finding 5) — say how to finish.
        return when (
            SurroundOutput.status(
                stereoOn = prefs.stereoSpeakersEnabled,
                restoreOwed = prefs.surroundRestoreMode != null,
                mode = mode,
                sdk = Build.VERSION.SDK_INT,
                canWrite = SurroundOutput.canChange(this),
                bitstreamOutput = bitstreamOutput()
            )
        ) {
            SurroundOutput.Status.HIDDEN -> null
            SurroundOutput.Status.OFF_RESTORE_STUCK -> getString(
                R.string.extras_stereo_restore_failed, SurroundOutput.label(prefs.surroundRestoreMode)
            )
            SurroundOutput.Status.PCM_ONLY -> getString(R.string.extras_stereo_pcm_only)
            SurroundOutput.Status.SETTLED -> {
                val never = getString(R.string.extras_stereo_never)
                val restored = prefs.surroundRestoreMode
                if (restored == null) never
                else never + " " + getString(R.string.extras_stereo_restore, SurroundOutput.label(restored))
            }
            SurroundOutput.Status.UNREADABLE ->
                getString(R.string.extras_stereo_unknown, SurroundOutput.ADB_NEVER_COMMAND)
            SurroundOutput.Status.ASK_PERMISSION -> getString(
                R.string.extras_stereo_ask, SurroundOutput.label(mode), SurroundOutput.adbAllowCommand(packageName)
            )
            SurroundOutput.Status.NEEDS_MANUAL -> getString(
                R.string.extras_stereo_needs_manual, SurroundOutput.label(mode), SurroundOutput.ADB_NEVER_COMMAND
            )
            SurroundOutput.Status.MANUAL_ONLY -> getString(
                R.string.extras_stereo_manual, SurroundOutput.label(mode), SurroundOutput.ADB_NEVER_COMMAND
            )
        }
    }

    private companion object {
        /** AudioManager.VOLUME_CHANGED_ACTION: sent by the system on most builds, but hidden API. */
        const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
    }
}
