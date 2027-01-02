package tv.corebuilds.eq

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import tv.corebuilds.eq.apply.DynamicsProcessingEngine
import tv.corebuilds.eq.apply.EqService
import tv.corebuilds.eq.apply.OutputRoute
import tv.corebuilds.eq.apply.ProfileOutputIdentity
import tv.corebuilds.eq.apply.RuntimeTimings
import tv.corebuilds.eq.dsp.Correction
import tv.corebuilds.eq.dsp.CorrectionReport
import tv.corebuilds.eq.dsp.CustomTarget
import tv.corebuilds.eq.dsp.DspConstants
import tv.corebuilds.eq.dsp.ImportResult
import tv.corebuilds.eq.dsp.AdaptiveRepeatAverage
import tv.corebuilds.eq.dsp.AutoApplyPolicy
import tv.corebuilds.eq.dsp.MeasurementQuality
import tv.corebuilds.eq.dsp.MeasurementException
import tv.corebuilds.eq.dsp.CorrectionRefinement
import tv.corebuilds.eq.dsp.PostCorrectionCheck
import tv.corebuilds.eq.dsp.RefinementTrust
import tv.corebuilds.eq.dsp.RepeatAveragePath
import tv.corebuilds.eq.dsp.RepeatabilityAnalysis
import tv.corebuilds.eq.dsp.RepeatabilityComparison
import tv.corebuilds.eq.dsp.RewImport
import tv.corebuilds.eq.dsp.SeatAverage
import tv.corebuilds.eq.dsp.Sweep
import tv.corebuilds.eq.dsp.SweepAnalysis
import tv.corebuilds.eq.dsp.SweepResult
import tv.corebuilds.eq.dsp.TargetCurveImport
import tv.corebuilds.eq.ui.FilePicker
import tv.corebuilds.eq.dsp.Targets
import tv.corebuilds.eq.export.AppBuild
import tv.corebuilds.eq.export.ProfileOrigin
import tv.corebuilds.eq.export.CaptureInfo
import tv.corebuilds.eq.export.CurvePoint
import tv.corebuilds.eq.export.PlatformBand
import tv.corebuilds.eq.export.Profile
import tv.corebuilds.eq.export.RepeatabilityCheck
import tv.corebuilds.eq.export.ProfileStore
import tv.corebuilds.eq.measure.CaptureEngine
import tv.corebuilds.eq.measure.CaptureListener
import tv.corebuilds.eq.measure.ListenPreview
import tv.corebuilds.eq.measure.StimulusPlayer
import tv.corebuilds.eq.companion.CompanionActivity
import tv.corebuilds.eq.ui.CurveGraphView
import tv.corebuilds.eq.ui.MeasureSummary
import tv.corebuilds.eq.ui.QualityText
import tv.corebuilds.eq.ui.RoomCurveView
import tv.corebuilds.eq.ui.Series
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Measure: play the sweep, record it through the remote, analyse it with
 * [SweepAnalysis], and save what was measured. Every number the saved
 * profile carries comes from this capture or from a choice made on screen.
 *
 * The screen asks one thing at a time ([Page]): the room, where to sit, then it
 * listens and says what it found in plain words. Everything exact or optional
 * is on [Page.MORE].
 */
class MeasureActivity : TvActivity() {

    private data class RoomSize(val label: String, val volumeM3: Double?)
    private data class TargetChoice(val key: String, val label: String)
    private data class RewMeasurement(val frequenciesHz: DoubleArray, val magnitudesDb: DoubleArray)
    private data class SweepCapture(
        val result: SweepResult,
        val samples: DoubleArray,
        val rate: Int,
        val captureInfo: CaptureInfo?,
        val micName: String?,
        val output: OutputRoute.Output?,
        val targetIndex: Int,
        val roomIndex: Int
    )

    /** The four steps in order, then the page of extra choices, which is not a step. */
    private enum class Page { ROOM, SIT, LISTEN, RESULT, MORE }

    /** What a sweep is for: a new measurement, or evidence about the one on screen. */
    private enum class SweepKind { PRIMARY, REPEAT, SEAT, CHECK }

    /** Repeat comparison/average computed on the analysis worker, never on the UI thread. */
    private data class RepeatAnalysis(
        val pathMismatch: String?,
        val comparison: RepeatabilityComparison,
        val averaged: AdaptiveRepeatAverage.Averaged?,
        val averageRefusal: String?
    )

    /** Everything a sweep is analysed with, fixed when it starts. */
    private data class SweepPlan(
        val kind: SweepKind,
        val target: String,
        val volumeM3: Double?,
        /** Top of the corrected band, as chosen when the sweep started. */
        val ceilingHz: Double,
        val targetIndex: Int,
        val roomIndex: Int,
        /** SEAT: the seats so far, first seat first. */
        val seatsBefore: List<SweepCapture> = emptyList(),
        /** CHECK: the result whose correction the sweep plays through. */
        val checked: SweepResult? = null,
        /** REPEAT: the first sweep this repeat may be averaged with. */
        val repeatAgainst: SweepCapture? = null,
        /** The bass budget that correction used, so a refinement obeys the same one. */
        val boostBudgetDb: Double = Correction.boostBudgetDb(1)
    )

    private lateinit var profileStore: ProfileStore
    private lateinit var stimulusPlayer: StimulusPlayer
    private lateinit var captureEngine: CaptureEngine

    private lateinit var graphMeasure: CurveGraphView
    private lateinit var progressMeasure: ProgressBar
    private lateinit var textStatus: TextView
    private lateinit var textQuality: TextView
    private lateinit var textRepeatability: TextView
    private lateinit var pages: Map<Page, View>
    private lateinit var textNotice: TextView
    private lateinit var textCountdown: TextView
    private lateinit var textListenTitle: TextView
    private lateinit var textListenSub: TextView
    private lateinit var graphResult: RoomCurveView
    private lateinit var btnListen: Button
    private lateinit var btnListenStop: Button
    private lateinit var btnAgain: Button
    private lateinit var btnResultMore: Button
    private lateinit var btnMoreDone: Button
    private lateinit var listenPreview: ListenPreview
    private var page = Page.ROOM
    /** The side of the preview being heard; the solid line on the result curve. */
    private var hearingCorrected = true

    /** The profile the automatic first save wrote, and the result it holds. */
    private data class AutoSaved(val profileId: String, val result: SweepResult)
    private var autoSaved: AutoSaved? = null

    private lateinit var btnStart: Button
    private lateinit var btnRepeat: Button
    private lateinit var btnStop: Button
    private lateinit var btnSave: Button
    private lateinit var btnImport: Button
    private lateinit var btnRoom: Button
    private lateinit var btnTarget: Button
    private lateinit var btnCeiling: Button
    private lateinit var cardRefine: View
    private lateinit var btnAddSeat: Button
    private lateinit var btnCheck: Button
    private lateinit var btnRefine: Button

    private var roomIndex = 1
    private var targetIndex = 0
    private var ceilingIndex = CorrectionLimits.CeilingChoice.DEFAULT.index
    private var useCustomTarget = false
    private lateinit var btnTargetImport: Button
    private var result: SweepResult? = null
    /** A REW import replaces the sweep result for display and saving (plan M10). */
    private var importResult: ImportResult? = null
    private var importInput: RewMeasurement? = null
    private var importing = false
    private var importThread: Thread? = null
    private var micName: String? = null
    private var captureInfo: CaptureInfo? = null
    private var measuredOutput: OutputRoute.Output? = null
    /** The first sweep keeps the profile provenance; an accepted repeat average replaces only the correction curve. */
    private var repeatBaseline: SweepCapture? = null
    private var repeatCapture: SweepCapture? = null
    private var repeatComparison: RepeatabilityComparison? = null
    private var repeatabilityCheck: RepeatabilityCheck? = null
    private var repeatComparisonClearedDueToSettings = false
    /** Accepted same-position repeat average; null when the repeat is evidence only. */
    private var repeatAverage: AdaptiveRepeatAverage.Averaged? = null
    private var activeMicName: String? = null
    private var activeOutput: OutputRoute.Output? = null
    /** The sweep to start once the microphone permission is granted. */
    private var pendingKind: SweepKind? = null
    private var measurementKind = SweepKind.PRIMARY
    /** Seats averaged into [result], first seat first; empty while [result] is one seat. */
    private var seats: List<SweepCapture> = emptyList()
    private var seatAverage: SeatAverage.Averaged? = null
    /** The last check sweep of [result]'s correction; cleared whenever [result] changes. */
    private var correctionCheck: PostCorrectionCheck.Comparison? = null
    /** Why the check's chain differed from the measurement's, when it did. */
    private var correctionCheckNote: String? = null
    /** The refinement the last check bought, waiting for the user to accept it (1.8.0). */
    private var pendingRefinement: CorrectionRefinement.Refined? = null
    /** Why a refinement that should have been possible was not offered or moved nothing. */
    private var refinementNote: String? = null
    /** The refinement this correction is carrying, once accepted; null for a plain sweep. */
    private var appliedRefinement: CorrectionRefinement.Refined? = null
    /** The correction a check sweep plays through; released when the sweep ends. */
    private var checkEffect: AudioEffect? = null
    /** Current media-route estimate captured when an external REW file is imported. */
    private var importedOutputEstimate: OutputRoute.Output? = null
    /** Bumped per measurement, so a late callback from an earlier one is ignored. */
    @Volatile private var measurementGeneration = 0
    private var sweepReanalysisGeneration = 0
    private var sweepReanalysisInProgress = false
    private var measuring = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_measure)

        profileStore = ProfileStore(this)
        stimulusPlayer = StimulusPlayer(this)
        captureEngine = CaptureEngine(this)

        graphMeasure = findViewById(R.id.graph_measure)
        progressMeasure = findViewById(R.id.progress_measure)
        textStatus = findViewById(R.id.text_measure_status)
        textQuality = findViewById(R.id.text_measure_quality)
        textRepeatability = findViewById(R.id.text_measure_repeatability)
        btnStart = findViewById(R.id.btn_measure_start)
        btnRepeat = findViewById(R.id.btn_measure_repeat)
        btnStop = findViewById(R.id.btn_measure_stop)
        btnStop.isEnabled = false // only a running sweep can be stopped
        btnSave = findViewById(R.id.btn_measure_save)
        btnImport = findViewById(R.id.btn_measure_import)
        btnRoom = findViewById(R.id.btn_room_size)
        btnTarget = findViewById(R.id.btn_target)
        btnCeiling = findViewById(R.id.btn_ceiling)
        btnTargetImport = findViewById(R.id.btn_target_import)
        cardRefine = findViewById(R.id.card_refine)
        btnAddSeat = findViewById(R.id.btn_measure_add_seat)
        btnCheck = findViewById(R.id.btn_measure_check)
        btnRefine = findViewById(R.id.btn_measure_refine)
        pages = mapOf(
            Page.ROOM to findViewById(R.id.page_room), Page.SIT to findViewById(R.id.page_sit),
            Page.LISTEN to findViewById(R.id.page_listen), Page.RESULT to findViewById(R.id.page_result),
            Page.MORE to findViewById(R.id.page_more)
        )
        textNotice = findViewById(R.id.text_measure_notice)
        textCountdown = findViewById(R.id.text_measure_countdown)
        textListenTitle = findViewById(R.id.text_listen_title)
        textListenSub = findViewById(R.id.text_listen_sub)
        graphResult = findViewById(R.id.graph_result)
        btnListen = findViewById(R.id.btn_measure_listen)
        btnListenStop = findViewById(R.id.btn_listen_stop)
        btnAgain = findViewById(R.id.btn_measure_again)
        btnResultMore = findViewById(R.id.btn_result_more)
        btnMoreDone = findViewById(R.id.btn_more_done)
        listenPreview = ListenPreview(this)

        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        roomIndex = prefs.getInt(KEY_ROOM, 1).coerceIn(ROOMS.indices)
        targetIndex = prefs.getInt(KEY_TARGET, 0).coerceIn(TARGETS.indices)
        // A stored index from a build with a different list is clamped by
        // CeilingChoice rather than trusted.
        ceilingIndex = prefs.getInt(KEY_CEILING, CorrectionLimits.CeilingChoice.DEFAULT.index)
        restoreCustomTarget(prefs)

        btnRoom.setOnClickListener {
            roomIndex = (roomIndex + 1) % ROOMS.size
            prefs.edit().putInt(KEY_ROOM, roomIndex).apply()
            clearRepeatComparisonForSettingsChange()
            refreshChoices()
        }
        btnTarget.setOnClickListener {
            // The first press leaves an imported target and returns to the built-in choice.
            if (useCustomTarget) {
                useCustomTarget = false
            } else {
                targetIndex = (targetIndex + 1) % TARGETS.size
            }
            prefs.edit().putInt(KEY_TARGET, targetIndex).putBoolean(KEY_USE_CUSTOM, useCustomTarget).apply()
            clearRepeatComparisonForSettingsChange()
            refreshChoices()
        }
        btnTargetImport.setOnClickListener { pickTargetFile() }
        btnCeiling.setOnClickListener {
            ceilingIndex = CorrectionLimits.CeilingChoice(ceilingIndex).next().index
            prefs.edit().putInt(KEY_CEILING, ceilingIndex).apply()
            clearRepeatComparisonForSettingsChange()
            renderCeiling()
            refreshChoices()
        }
        btnStart.setOnClickListener { startMeasurement() }
        btnRepeat.setOnClickListener { startRepeatMeasurement() }
        btnAddSeat.setOnClickListener { startMeasurement(SweepKind.SEAT) }
        btnCheck.setOnClickListener { startMeasurement(SweepKind.CHECK) }
        btnRefine.setOnClickListener { applyRefinement() }
        btnStop.setOnClickListener { cancelMeasurement("Stopped. Nothing was saved.") }
        for ((index, id) in ROOM_BUTTONS.withIndex()) {
            findViewById<View>(id).setOnClickListener {
                roomIndex = index
                prefs.edit().putInt(KEY_ROOM, index).apply()
                refreshChoices()
                goTo(Page.SIT, btnStart)
            }
        }
        findViewById<View>(R.id.btn_measure_more).setOnClickListener { goTo(Page.MORE, btnRoom) }
        findViewById<View>(R.id.btn_measure_phone).setOnClickListener {
            startActivity(Intent(this, CompanionActivity::class.java))
        }
        btnListen.setOnClickListener { listenOrSwitch() }
        btnListenStop.setOnClickListener { stopListening() }
        btnAgain.setOnClickListener { goTo(Page.SIT, btnStart) }
        btnResultMore.setOnClickListener { goTo(Page.MORE, btnMoreDone) }
        btnMoreDone.setOnClickListener { leaveMore() }
        btnSave.setOnClickListener { saveAndFinish(turnOn = true) }
        btnImport.setOnClickListener { pickRewImport() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = back()
        })

        refreshChoices()
        textStatus.text = getString(R.string.measure_more_ready)
        val output = OutputRoute.current(this)?.takeIf { OutputRoute.isIdentified(it.kind) }
        findViewById<TextView>(R.id.text_room_sub).text = output
            ?.let { getString(R.string.measure_room_sub_output, OutputRoute.label(it.kind)) }
            ?: getString(R.string.measure_room_sub)
        findViewById<TextView>(R.id.text_sit_sub).text = getString(R.string.measure_sit_sub, TOTAL_SECONDS.roundToInt())
        renderSteps()
        focusOnOpen(roomButton())
    }

    private fun roomButton(): View = findViewById(ROOM_BUTTONS[roomIndex])

    private fun hasResult() = result != null || importResult != null

    /**
     * Show [next] and put focus on the first of [focus] that can take it. The old
     * page goes only after focus has moved, so focus never lands on a control
     * nobody chose. [notice] is the one line under the step.
     */
    private fun goTo(next: Page, vararg focus: View, notice: String? = null) {
        if (next != Page.RESULT) stopListening()
        page = next
        pages.getValue(next).visibility = View.VISIBLE
        if (focus.none { it.isShown && it.requestFocus() }) pages.getValue(next).requestFocus()
        for ((other, view) in pages) if (other != next) view.visibility = View.GONE
        showNotice(notice)
        renderSteps()
    }

    private fun showNotice(text: String?) {
        textNotice.text = text.orEmpty()
        textNotice.visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    private fun renderSteps() {
        val bar = findViewById<View>(R.id.step_bar)
        bar.visibility = if (page == Page.MORE) View.INVISIBLE else View.VISIBLE
        bar.contentDescription = getString(R.string.measure_step_spoken, minOf(page.ordinal, 3) + 1)
        STEP_BARS.forEachIndexed { index, id -> findViewById<View>(id).isActivated = index <= page.ordinal }
    }

    private fun leaveMore() {
        if (hasResult()) goTo(Page.RESULT, btnSave, btnAgain, notice = outputWarning()) else goTo(Page.ROOM, roomButton())
    }

    /** Back undoes one thing: the preview, the sweep, the page, and only then the screen. */
    private fun back() {
        when {
            listenPreview.active -> stopListening()
            measuring -> cancelMeasurement("Stopped. Nothing was saved.")
            page == Page.MORE -> leaveMore()
            page == Page.SIT && hasResult() -> goTo(Page.RESULT, btnSave, btnAgain, notice = outputWarning())
            page == Page.SIT -> goTo(Page.ROOM, roomButton())
            else -> leaveOrAsk()
        }
    }

    /** True while the automatic save already holds exactly what is on screen. */
    private fun alreadySaved(): Boolean =
        autoSaved != null && autoSaved?.result === result && repeatabilityCheck == null && correctionCheck == null

    private fun outputWarning(): String? =
        if (importResult == null && measuredOutput?.kind == OutputRoute.AMBIGUOUS) getString(R.string.measure_output_ambiguous) else null

    /** The result page, drawn from the same result Save keeps. */
    private fun renderResult() {
        val sweep = result
        val imported = importResult
        val text = when {
            imported != null -> MeasureSummary.of(imported)
            sweep != null -> MeasureSummary.of(sweep)
            else -> return
        }
        findViewById<TextView>(R.id.text_result_title).text = text.title
        findViewById<TextView>(R.id.text_result_detail).text =
            if (alreadySaved()) getString(R.string.measure_result_saved, text.detail) else text.detail
        val hz = imported?.centresHz ?: sweep!!.centresHz
        val measured = imported?.measuredDb ?: sweep!!.measuredDb
        val correction = imported?.correctionDb ?: sweep!!.correctionDb
        graphResult.setCurves(hz, measured, DoubleArray(hz.size) { measured[it] + correction[it] }, hearingCorrected, imported?.targetDb ?: sweep!!.targetDb)
        findViewById<TextView>(R.id.text_result_key).setText(if (hearingCorrected) R.string.home_key_on_target else R.string.home_key_off_target)
        val on = profileStore.correctionEnabled
        btnSave.setText(
            when {
                imported != null -> R.string.measure_import_save
                alreadySaved() -> if (on) R.string.measure_saved_done else R.string.measure_saved_on
                else -> if (on) R.string.measure_save_use else R.string.measure_save_on
            }
        )
        val listening = listenPreview.active
        // An import is saved for export; the chain it measured may not be this TV's.
        btnListen.visibility = if (imported == null) View.VISIBLE else View.GONE
        btnListen.setText(
            when {
                !listening -> R.string.measure_listen
                hearingCorrected -> R.string.ab_hear_bypass
                else -> R.string.ab_hear_corrected
            }
        )
        btnListenStop.visibility = if (listening) View.VISIBLE else View.GONE
        btnAgain.visibility = if (listening) View.GONE else View.VISIBLE
        btnResultMore.visibility = btnAgain.visibility
    }

    /** First press plays the sample through the unsaved correction; later presses switch sides. */
    private fun listenOrSwitch() {
        val r = result ?: return
        if (measuring || importing || sweepReanalysisInProgress) return
        try {
            if (listenPreview.active) {
                listenPreview.hear(!hearingCorrected)
                hearingCorrected = !hearingCorrected
            } else {
                EqService.send(this, EqService.ACTION_SUSPEND) // or the sample would be corrected twice
                listenPreview.start(buildSweepProfile(r, System.currentTimeMillis())) { reason -> listeningEnded(reason) }
                showNotice(getString(R.string.measure_listening))
            }
            renderResult()
        } catch (e: Exception) {
            Log.w(TAG, "Preview refused", e)
            listenPreview.stop()
            listeningEnded(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun stopListening() {
        if (!listenPreview.active) return
        listenPreview.stop()
        listeningEnded(null)
    }

    private fun listeningEnded(refusal: String?) {
        hearingCorrected = true
        EqService.send(this, EqService.ACTION_RESUME)
        if (isFinishing || isDestroyed) return
        // Stop is about to disappear, so focus leaves it first.
        if (page == Page.RESULT && btnListenStop.isFocused) btnListen.requestFocus()
        renderResult()
        showNotice(refusal?.let { getString(R.string.measure_listen_refused, it.trimEnd('.')) } ?: outputWarning())
    }

    /** A finished sweep or import that Save has not kept yet. */
    private fun hasUnsavedResult(): Boolean =
        !measuring && !importing && hasResult() && !alreadySaved() && btnSave.isVisible

    private var leaveDialogOpen = false

    /**
     * Back used to close this screen and silently throw away a finished,
     * unsaved measurement. Now it asks, with Save one press away and
     * Keep focused, so a second Back press cannot discard by accident.
     */
    private fun leaveOrAsk() {
        if (!hasUnsavedResult()) {
            finish()
            return
        }
        if (leaveDialogOpen) return
        leaveDialogOpen = true
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.measure_discard_title)
            .setMessage(R.string.measure_discard_message)
            .setPositiveButton(R.string.measure_discard_save) { _, _ -> saveAndFinish(turnOn = false) }
            .setNeutralButton(R.string.measure_discard_confirm) { _, _ -> finish() }
            .setNegativeButton(R.string.measure_discard_keep, null)
            .setOnDismissListener {
                leaveDialogOpen = false
                if (!isFinishing && btnSave.isShown) btnSave.requestFocus()
            }
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.let { keep -> keep.post { keep.requestFocus() } }
    }

    /**
     * The ceiling the next analysis will use. [CorrectionLimits.ceilingHz]
     * clamps it, so a corrupt pref cannot widen the band.
     */
    private fun chosenCeilingHz(): Double = CorrectionLimits.CeilingChoice(ceilingIndex).hz

    private fun renderCeiling() {
        val choice = CorrectionLimits.CeilingChoice(ceilingIndex)
        btnCeiling.text = if (choice.isFullBand) {
            getString(R.string.measure_ceiling_full, choice.hz.toInt())
        } else {
            getString(R.string.measure_ceiling_button, choice.hz.toInt())
        }
    }

    private fun refreshChoices() {
        btnRoom.text = getString(R.string.measure_room_button, ROOMS[roomIndex].label)
        btnTarget.text = if (useCustomTarget) {
            getString(R.string.measure_target_custom)
        } else {
            getString(R.string.measure_target_button, TARGETS[targetIndex].label)
        }
        renderCeiling()
        val capture = lastCapture
        val imported = importInput
        if (imported != null && importResult != null && !measuring && !importing) {
            // The same imported measurement is re-analysed for the new target
            // and room choice; the graph and saved profile cannot drift apart.
            reanalyzeImport(imported)
        } else if (capture != null && !measuring) {
            // Re-run the correction for the new choices from the same capture.
            // Lock the controls until the matching analysis completes so Save
            // cannot combine a new target label with the previous correction.
            val generation = ++sweepReanalysisGeneration
            val target = activeTargetKey()
            val volume = ROOMS[roomIndex].volumeM3
            val ceiling = chosenCeilingHz()
            val selectedTargetIndex = targetIndex
            val selectedRoomIndex = roomIndex
            val seatCaptures = seats
            setSweepReanalysisBusy(true)
            textStatus.text = getString(R.string.measure_analysing)
            thread(name = "CoreEqReanalysis") {
                // Every seat is analysed again and re-averaged: one seat on the old target
                // would put a different correction under the new label.
                val updated: Triple<SweepResult, List<SweepCapture>, SeatAverage.Averaged?>? = try {
                    if (seatCaptures.size >= 2) {
                        val again = seatCaptures.map {
                            it.copy(
                                result = RuntimeTimings.time(RuntimeTimings.Op.MEASUREMENT_ANALYSIS) { SweepAnalysis.analyze(
                                    it.samples, it.rate, target, volume, ceilingHz = ceiling,
                                    micResponse = it.captureInfo?.microphoneResponse ?: emptyList(),
                                    activeMicrophones = it.captureInfo?.activeMicrophoneCount
                                ) },
                                targetIndex = selectedTargetIndex,
                                roomIndex = selectedRoomIndex
                            )
                        }
                        val averaged = SeatAverage.average(again.map { it.result }, target, volume)
                        Triple(averaged.result, again, averaged)
                    } else {
                        Triple(
                            RuntimeTimings.time(RuntimeTimings.Op.MEASUREMENT_ANALYSIS) { SweepAnalysis.analyze(
                                capture, lastRate, target, volume, ceilingHz = ceiling,
                                micResponse = seatCaptures.firstOrNull()?.captureInfo?.microphoneResponse
                                    ?: emptyList(),
                                activeMicrophones = seatCaptures.firstOrNull()?.captureInfo?.activeMicrophoneCount
                            ) },
                            emptyList(), null
                        )
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Re-analysis failed", e)
                    null
                }
                runOnUiThread {
                    if (generation != sweepReanalysisGeneration || isFinishing || isDestroyed) return@runOnUiThread
                    correctionCheck = null
                    correctionCheckNote = null
                    clearRefinement()
                    if (updated != null) {
                        result = updated.first
                        seats = updated.second
                        seatAverage = updated.third
                        setSweepReanalysisBusy(false)
                        showResult(updated.first)
                    } else {
                        result = null
                        seats = emptyList()
                        seatAverage = null
                        setSweepReanalysisBusy(false)
                        btnSave.visibility = View.GONE
                        btnRepeat.visibility = View.GONE
                        showTargetOnly()
                        val message = getString(
                            R.string.measure_failed,
                            "The saved sweep could not be re-analysed for this room and target. Measure again."
                        )
                        textStatus.text = message
                        if (page == Page.RESULT) goTo(Page.SIT, btnStart, notice = message)
                    }
                }
            }
        } else {
            showTargetOnly()
        }
    }

    private fun clearRepeatComparisonForSettingsChange() {
        if (repeatCapture == null && repeatabilityCheck == null && repeatAverage == null) return
        repeatBaseline = null
        repeatCapture = null
        repeatComparison = null
        repeatabilityCheck = null
        repeatAverage = null
        repeatComparisonClearedDueToSettings = true
        renderRepeatabilityText()
    }

    private fun showTargetOnly() {
        val centres = DspConstants.ISO_CENTRES_HZ.filter { it <= DspConstants.F_MAX }.toDoubleArray()
        graphMeasure.setData(
            centres,
            listOf(Series("TARGET", ContextCompat.getColor(this, R.color.cb_signal_cyan),
                Targets.targetCurve(activeTargetKey(), centres))),
            "TARGET · ${activeTargetTitle().uppercase(Locale.US)}",
            20.0,
            Correction.transitionHz(ROOMS[roomIndex].volumeM3, null)
        )
        renderQuality()
        updateRefineButtons()
    }

    /** Add a seat and Check belong to a sweep on screen; an import or no result hides them. */
    private fun updateRefineButtons() {
        val sweep = result != null && importResult == null
        val seatCount = maxOf(1, seats.size)
        cardRefine.visibility = if (sweep) View.VISIBLE else View.GONE
        btnAddSeat.visibility = if (sweep && seatCount < SeatAverage.MAX_SEATS) View.VISIBLE else View.GONE
        btnAddSeat.text = getString(R.string.measure_add_seat_button, seatCount + 1, SeatAverage.MAX_SEATS)
        // A same-spot repeat describes one seat; once seats are averaged it has nothing to compare.
        // An accepted average is a completed single-seat result; start a new sweep to repeat again.
        if (seats.size >= 2 || repeatAverage != null) btnRepeat.visibility = View.GONE
        val idle = !measuring && !importing && !sweepReanalysisInProgress
        btnAddSeat.isEnabled = idle
        btnCheck.isEnabled = idle
        // A refinement is only offered once a check has been scored against this correction.
        btnRefine.visibility = if (sweep && pendingRefinement != null) View.VISIBLE else View.GONE
        btnRefine.isEnabled = idle
    }

    /** The seats and check lines, under whatever the repeat line says. */
    private fun evidenceLines(): List<String> {
        if (result == null || importResult != null) return emptyList()
        val lines = mutableListOf<String>()
        repeatAverage?.let { avg ->
            lines += String.format(
                Locale.US, getString(R.string.measure_repeat_average_summary),
                avg.usableBands, avg.levelOffsetDb, avg.agreementRmsDb
            )
            avg.note?.let { lines += it }
        }
        val averaged = seatAverage
        if (averaged != null && seats.size >= 2) {
            lines += String.format(
                Locale.US, getString(R.string.measure_seats_summary),
                averaged.seatsUsed, averaged.boostBudgetDb
            )
            val out = averaged.leftOut
            val offDb = averaged.leftOutDb
            if (out != null && offDb != null) {
                lines += String.format(Locale.US, getString(R.string.measure_seats_left_out), out + 1, offDb)
            }
        }
        val check = correctionCheck
        if (check != null) {
            val after = check.after
            val summary = String.format(
                Locale.US, getString(R.string.measure_check_summary),
                after.bands, after.rmsDb ?: 0.0, check.before.rmsDb ?: 0.0, check.predicted.rmsDb ?: 0.0,
                after.worstDb ?: 0.0, hzLabel(after.worstHz ?: 0.0)
            )
            lines += correctionCheckNote?.let { getString(R.string.measure_check_provisional, "$summary $it") } ?: summary
        }
        appliedRefinement?.let { ref ->
            lines += String.format(
                Locale.US, getString(R.string.measure_refine_summary),
                ref.changed, if (ref.changed == 1) "" else "s", ref.largestDb,
                ref.before.rmsDb ?: 0.0, ref.after.rmsDb ?: 0.0,
                ref.heldBack, if (ref.heldBack == 1) "" else "s"
            )
        }
        refinementNote?.let { lines += it }
        return lines
    }

    private fun hzLabel(hz: Double): String =
        if (hz >= 1000.0) String.format(Locale.US, "%.1f kHz", hz / 1000.0) else String.format(Locale.US, "%.0f Hz", hz)

    /**
     * The quality line follows whatever result is on screen: a sweep shows its
     * recording score, then what it found about the room with no points
     * (1.3.2), a REW import says why it is not scored, and nothing shows
     * otherwise.
     */
    private fun renderQuality() {
        val sweep = result
        when {
            sweep != null -> {
                val score = MeasurementQuality.score(sweep)
                val room = MeasurementQuality.room(sweep)
                val line = SpannableStringBuilder(QualityText.text(this, score))
                line.setSpan(ForegroundColorSpan(QualityText.color(this, score)), 0, line.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                line.append("\n").append(
                    getString(
                        R.string.measure_room_line,
                        resources.getQuantityString(R.plurals.measure_room_dips, room.dips, room.dips),
                        resources.getQuantityString(R.plurals.measure_room_gated, room.phaseGatedBands, room.phaseGatedBands),
                        room.transitionHz.roundToInt()
                    )
                ).append("\n").append(getString(R.string.quality_accuracy_caveat))
                textQuality.text = line
                textQuality.setTextColor(ContextCompat.getColor(this, R.color.cb_slate))
                textQuality.visibility = View.VISIBLE
            }
            importResult != null -> {
                textQuality.setText(R.string.quality_not_scored)
                textQuality.setTextColor(ContextCompat.getColor(this, R.color.cb_slate))
                textQuality.visibility = View.VISIBLE
            }
            else -> textQuality.visibility = View.GONE
        }
        renderRepeatabilityText()
    }

    private fun renderRepeatabilityText() {
        val check = repeatabilityCheck
        val sweepAvailable = result != null && importResult == null
        when {
            repeatComparisonClearedDueToSettings && sweepAvailable -> {
                textRepeatability.setText(R.string.measure_repeat_changed)
                textRepeatability.visibility = View.VISIBLE
            }
            check?.metrics != null -> {
                val metrics = check.metrics
                val summary = String.format(
                    Locale.US,
                    getString(R.string.measure_repeat_summary),
                    metrics.comparedBands,
                    metrics.lowFrequencyHz,
                    metrics.highFrequencyHz / 1000.0,
                    metrics.medianAbsDifferenceDb,
                    metrics.rmsDifferenceDb,
                    metrics.p95AbsDifferenceDb,
                    metrics.levelOffsetDb
                )
                textRepeatability.text = listOfNotNull(summary, check.note).joinToString("\n")
                textRepeatability.visibility = View.VISIBLE
            }
            check != null -> {
                textRepeatability.text = getString(
                    R.string.measure_repeat_uncompared,
                    check.note ?: "too few clean shared bands"
                )
                textRepeatability.visibility = View.VISIBLE
            }
            sweepAvailable && seats.size < 2 -> {
                textRepeatability.setText(R.string.measure_repeat_intro)
                textRepeatability.visibility = View.VISIBLE
            }
            else -> {
                textRepeatability.text = ""
                textRepeatability.visibility = View.GONE
            }
        }
        val extra = evidenceLines()
        if (extra.isNotEmpty()) {
            textRepeatability.text = (listOf(textRepeatability.text.toString()).filter { it.isNotBlank() } + extra)
                .joinToString("\n")
            textRepeatability.visibility = View.VISIBLE
        }
    }

    /** The single sweep on screen (the first seat, once seats are averaged) as a capture. */
    private fun currentCapture(): SweepCapture? {
        seats.firstOrNull()?.let { return it }
        val current = result ?: return null
        val samples = lastCapture ?: return null
        if (importResult != null) return null
        return SweepCapture(
            result = current,
            samples = samples,
            rate = lastRate,
            captureInfo = captureInfo,
            micName = micName,
            output = measuredOutput,
            targetIndex = targetIndex,
            roomIndex = roomIndex
        )
    }

    private fun startRepeatMeasurement() {
        if (seats.size >= 2 || repeatAverage != null) return
        val baseline = currentCapture() ?: return
        startMeasurement(SweepKind.REPEAT, baseline)
    }

    private fun startMeasurement(kind: SweepKind = SweepKind.PRIMARY, repeatAgainst: SweepCapture? = null) {
        if (measuring || importing || sweepReanalysisInProgress) return
        // Seats and checks add to a sweep on screen; without one there is nothing to add to.
        val seatsBefore = if (kind == SweepKind.SEAT) {
            // A repeat average is single-seat evidence. Adding another seat starts from the
            // original first capture so seat re-analysis never averages an average as a seat.
            seats.ifEmpty { listOfNotNull(if (repeatAverage != null) repeatBaseline ?: currentCapture() else currentCapture()) }
        } else emptyList()
        if (kind == SweepKind.SEAT && (seatsBefore.isEmpty() || seatsBefore.size >= SeatAverage.MAX_SEATS)) return
        val checked = if (kind == SweepKind.CHECK) (result?.takeIf { importResult == null } ?: return) else null
        if (kind == SweepKind.REPEAT && repeatAgainst == null) return
        sweepReanalysisGeneration += 1
        if (!captureEngine.hasPermission()) {
            pendingKind = kind
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        pendingKind = null
        // The check plays through the correction itself, on a session of its own: the
        // service stays suspended below, so the sweep is corrected once, by exactly this
        // profile, whether the service would have reached it through the output mix or not.
        val playbackSession = if (checked != null) {
            try {
                openCheckCorrection(buildSweepProfile(checked, System.currentTimeMillis()))
            } catch (e: Exception) {
                Log.w(TAG, "Check correction refused", e)
                releaseCheckCorrection()
                btnMoreDone.requestFocus()
                textStatus.text = "${textStatus.text}\nCheck not run: this TV refused to run the correction on the " +
                    "check sweep (${e.message ?: e.javaClass.simpleName}). The correction is unchanged."
                return
            }
        } else {
            null
        }
        measurementKind = kind
        repeatComparisonClearedDueToSettings = false
        // A seat or a check leaves the same-spot repeat as it is until it succeeds.
        if (kind == SweepKind.CHECK) clearRefinement()
        if (kind == SweepKind.PRIMARY || kind == SweepKind.REPEAT) {
            repeatBaseline = repeatAgainst
            repeatCapture = null
            repeatComparison = null
            repeatabilityCheck = null
            repeatAverage = null
        }
        if (kind == SweepKind.PRIMARY) {
            result = null
            lastCapture = null
            importResult = null
            importInput = null
            importedOutputEstimate = null
            measuredOutput = null
            micName = null
            captureInfo = null
            seats = emptyList()
            seatAverage = null
            correctionCheck = null
            correctionCheckNote = null
            clearRefinement()
            autoSaved = null
            btnRepeat.visibility = View.GONE
        }
        activeMicName = null
        activeOutput = null
        measuring = true
        btnStop.visibility = View.VISIBLE
        btnStop.isEnabled = true
        textListenTitle.text = when (kind) {
            SweepKind.PRIMARY -> getString(R.string.measure_listen_title)
            SweepKind.REPEAT -> getString(R.string.measure_listen_repeat)
            SweepKind.SEAT -> getString(R.string.measure_listen_seat, seatsBefore.size + 1)
            SweepKind.CHECK -> getString(R.string.measure_listen_check)
        }
        textListenSub.setText(R.string.measure_listen_sub)
        textCountdown.visibility = View.VISIBLE
        textCountdown.text = countdown(0f, TOTAL_SECONDS.toFloat())
        goTo(Page.LISTEN, btnStop)
        measurementGeneration += 1
        val generation = measurementGeneration
        val selectedTargetIndex = targetIndex
        val selectedRoomIndex = roomIndex
        val plan = SweepPlan(
            kind = kind,
            target = activeTargetKey(),
            volumeM3 = ROOMS[selectedRoomIndex].volumeM3,
            ceilingHz = chosenCeilingHz(),
            targetIndex = selectedTargetIndex,
            roomIndex = selectedRoomIndex,
            seatsBefore = seatsBefore,
            checked = checked,
            repeatAgainst = repeatAgainst,
            // The budget the correction on screen was built with: a refinement must not raise it.
            boostBudgetDb = seatAverage?.boostBudgetDb ?: Correction.boostBudgetDb(1)
        )
        btnStart.isEnabled = false
        btnRepeat.isEnabled = false
        btnRoom.isEnabled = false
        btnTarget.isEnabled = false
        btnCeiling.isEnabled = false
        btnSave.visibility = View.GONE
        btnImport.isEnabled = false
        updateRefineButtons()
        progressMeasure.progress = 0
        textStatus.text = getString(R.string.measure_opening_mic)
        renderQuality()
        EqService.send(this, EqService.ACTION_SUSPEND) // the service's correction must not colour the sweep

        captureEngine.start(TOTAL_SECONDS, object : CaptureListener {
            override fun onRecording(info: CaptureInfo) {
                if (measurementGeneration != generation) return
                activeMicName = info.inputDeviceName?.takeIf { it.isNotBlank() }
                    ?: info.inputDeviceType?.takeIf { it.isNotBlank() }
                    ?: if (info.activeMicrophoneCount != null) "Android microphone input" else "remote microphone"
                // Keep an output estimate as a fallback if Android does not
                // report which device receives the sweep's own AudioTrack.
                val ranked = OutputRoute.current(this@MeasureActivity)
                activeOutput = ranked
                btnStart.postDelayed({
                    if (measuring && measurementGeneration == generation) stimulusPlayer.playSweep(
                        onError = { msg ->
                            runOnUiThread {
                                if (measuring && measurementGeneration == generation) fail(msg, kind)
                            }
                        },
                        onRouted = { devices ->
                            val tagged = OutputRoute.tag(ranked, devices)
                            runOnUiThread {
                                if (measuring && measurementGeneration == generation) activeOutput = tagged
                            }
                        },
                        sessionId = playbackSession
                    )
                }, (LEAD_SECONDS * 1000).toLong())
            }

            override fun onLevel(secondsElapsed: Float, totalSeconds: Float, rmsDbfs: Float, peakDbfs: Float) {
                runOnUiThread {
                    if (!measuring || measurementGeneration != generation) return@runOnUiThread
                    progressMeasure.progress = ((secondsElapsed / totalSeconds) * 100f).roundToInt().coerceIn(0, 100)
                    val left = countdown(secondsElapsed, totalSeconds)
                    if (left != textCountdown.text.toString()) textCountdown.text = left
                    if (peakDbfs > CLIP_DBFS) textListenSub.setText(R.string.measure_listen_loud)
                    // The recording is complete; converting it can take a moment on a slow TV.
                    if (secondsElapsed >= totalSeconds - 0.01f) showWorking()
                }
            }

            override fun onCaptured(samples: DoubleArray, sampleRate: Int, info: CaptureInfo) {
                if (measurementGeneration != generation) return
                val outputAtCapture = activeOutput
                val micAtCapture = activeMicName
                runOnUiThread {
                    if (measuring && measurementGeneration == generation) {
                        showWorking()
                    }
                }
                analyse(samples, sampleRate, info, plan, micAtCapture, outputAtCapture, generation)
            }

            override fun onError(message: String) {
                runOnUiThread {
                    if (measuring && measurementGeneration == generation) fail(message, kind)
                }
            }
        })
    }

    /**
     * A fresh audio session with [profile]'s correction on it, for a check sweep to play
     * into. The effect goes on before the track exists, so Android does not make the
     * sweep a fast track, which cannot carry one. The limiter is the default protection-only
     * one, and the tone layers are left off: they are not the correction being checked.
     */
    private fun openCheckCorrection(profile: Profile): Int {
        releaseCheckCorrection()
        val audio = getSystemService(AudioManager::class.java)
        val session = audio.generateAudioSessionId()
        check(session > 0) { "Android gave no audio session (generateAudioSessionId returned $session)" }
        checkEffect = DynamicsProcessingEngine.create(session, profile).effect
        return session
    }

    private fun releaseCheckCorrection() {
        val effect = checkEffect ?: return
        checkEffect = null
        runCatching { effect.enabled = false }
        runCatching { effect.release() }
    }

    private var lastCapture: DoubleArray? = null
    private var lastRate = CaptureEngine.ANALYSIS_RATE

    private fun analyse(
        samples: DoubleArray,
        rate: Int,
        info: CaptureInfo,
        plan: SweepPlan,
        capturedMicName: String?,
        capturedOutput: OutputRoute.Output?,
        generation: Int
    ) {
        thread(name = "CoreEqAnalysis") {
            if (measurementGeneration != generation) return@thread
            val (peakDbfs, _) = SweepAnalysis.levelsDbfs(samples)
            val outcome: Result<SweepResult> = if (peakDbfs > CLIP_DBFS) {
                Result.failure(MeasurementException(
                    String.format(Locale.US,
                        "The remote microphone clipped (peak %.1f dBFS), so the loud part of the sweep is distorted. " +
                            "Turn the TV down two or three steps and measure again.", peakDbfs)
                ))
            } else {
                try {
                    Result.success(
                        RuntimeTimings.time(RuntimeTimings.Op.MEASUREMENT_ANALYSIS) { SweepAnalysis.analyze(
                            samples, rate, plan.target, plan.volumeM3,
                            ceilingHz = plan.ceilingHz,
                            micResponse = info.microphoneResponse,
                            activeMicrophones = info.activeMicrophoneCount
                        ) }
                    )
                } catch (e: MeasurementException) {
                    Result.failure(e)
                } catch (e: Exception) {
                    Log.e(TAG, "Analysis crashed", e)
                    Result.failure(MeasurementException("Analysis failed: ${e.javaClass.simpleName}: ${e.message}"))
                }
            }
            if (measurementGeneration != generation) return@thread
            // The average and the comparison refit and re-read whole curves: worker-thread work.
            val analyzed = outcome.getOrNull()
            val averaged = if (plan.kind == SweepKind.SEAT && analyzed != null) {
                try {
                    SeatAverage.average(plan.seatsBefore.map { it.result } + analyzed, plan.target, plan.volumeM3)
                } catch (e: Exception) {
                    Log.w(TAG, "Seat average failed", e)
                    null
                }
            } else null
            val comparison = if (plan.kind == SweepKind.CHECK && analyzed != null) {
                plan.checked?.let { PostCorrectionCheck.compare(it, analyzed) }
            } else null
            // The refinement is a peaking fit over the whole curve, so it is worker work too.
            // It is only *offered*: nothing changes until the user accepts it.
            val refinement = if (plan.kind == SweepKind.CHECK && analyzed != null && comparison != null) {
                plan.checked?.let { base ->
                    try {
                        CorrectionRefinement.refine(base, analyzed, plan.boostBudgetDb)
                    } catch (e: Exception) {
                        Log.w(TAG, "Refinement failed", e)
                        null
                    }
                }
            } else null
            if (measurementGeneration != generation) return@thread
            val repeatAnalysis = if (plan.kind == SweepKind.REPEAT && analyzed != null) {
                plan.repeatAgainst?.let { baseline ->
                    val repeatCapture = SweepCapture(
                        result = analyzed,
                        samples = samples,
                        rate = rate,
                        captureInfo = info,
                        micName = capturedMicName,
                        output = capturedOutput,
                        targetIndex = plan.targetIndex,
                        roomIndex = plan.roomIndex
                    )
                    computeRepeatAnalysis(baseline, repeatCapture, plan)
                }
            } else null
            runOnUiThread {
                if (!measuring || measurementGeneration != generation || isFinishing || isDestroyed) return@runOnUiThread
                outcome.onSuccess { sweep ->
                    finishMeasuring()
                    val capture = SweepCapture(
                        result = sweep,
                        samples = samples,
                        rate = rate,
                        captureInfo = info,
                        micName = capturedMicName,
                        output = capturedOutput,
                        targetIndex = plan.targetIndex,
                        roomIndex = plan.roomIndex
                    )
                    when (plan.kind) {
                        SweepKind.PRIMARY -> installPrimaryCapture(capture)
                        SweepKind.REPEAT -> completeRepeat(capture, repeatAnalysis)
                        SweepKind.SEAT -> completeSeat(plan.seatsBefore, capture, averaged)
                        SweepKind.CHECK -> completeCheck(capture, comparison, refinement)
                    }
                }.onFailure { fail(it.message ?: it.javaClass.simpleName, plan.kind) }
            }
        }
    }

    private fun installPrimaryCapture(capture: SweepCapture) {
        result = capture.result
        lastCapture = capture.samples
        lastRate = capture.rate
        captureInfo = capture.captureInfo
        micName = capture.micName
        measuredOutput = capture.output
        importResult = null
        importInput = null
        importedOutputEstimate = null
        repeatBaseline = null
        repeatCapture = null
        repeatComparison = null
        repeatabilityCheck = null
        repeatAverage = null
        seats = emptyList()
        seatAverage = null
        correctionCheck = null
        correctionCheckNote = null
        clearRefinement()
        btnRepeat.visibility = View.VISIBLE
        btnRepeat.isEnabled = true
        btnSave.visibility = View.VISIBLE
        val saveFailed = maybeAutoApply(capture)
        showResult(capture.result)
        // A poor recording is better measured again than saved.
        val poor = MeasurementQuality.tier(MeasurementQuality.score(capture.result)) == MeasurementQuality.Tier.RED
        goTo(Page.RESULT, if (poor) btnAgain else btnSave, notice = saveFailed ?: outputWarning())
    }

    /**
     * Once per output kind, a clean (GREEN) first measurement is saved and applied without a
     * tap. Later measurements, weaker recordings, and outputs Android did not name are only
     * shown, as before. The applied kinds are kept on the TV. Returns why the save failed, if it did.
     */
    private fun maybeAutoApply(capture: SweepCapture): String? {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val device = OutputRoute.keyFor(capture.output).takeIf { it != OutputRoute.UNKNOWN }
        val applied = prefs.getStringSet(KEY_AUTO_APPLIED, emptySet()) ?: emptySet()
        if (AutoApplyPolicy.decide(device, applied) != AutoApplyPolicy.Action.AUTO_APPLY) return null
        val tier = MeasurementQuality.tier(MeasurementQuality.score(capture.result))
        if (tier != MeasurementQuality.Tier.GREEN) return null
        val profile = buildSweepProfile(capture.result, System.currentTimeMillis())
        // A failed save must not count as applied: the next clean measurement may still auto-apply.
        try {
            profileStore.saveProfile(profile, setAsActive = true)
        } catch (e: Exception) {
            Log.w(TAG, "Auto-apply could not save the profile", e)
            return getString(R.string.measure_auto_apply_failed)
        }
        EqService.send(this, EqService.ACTION_REAPPLY)
        prefs.edit()
            .putStringSet(KEY_AUTO_APPLIED, AutoApplyPolicy.recordApplied(device!!, applied))
            .apply()
        autoSaved = AutoSaved(profile.id, capture.result)
        return null
    }

    /**
     * A new seat joins the average only on the chain the first seat was measured on: another
     * output or microphone would average two different systems.
     */
    private fun completeSeat(before: List<SweepCapture>, capture: SweepCapture, averaged: SeatAverage.Averaged?) {
        val first = before.firstOrNull()
        val refused = when {
            first == null -> "The first seat is no longer available."
            else -> repeatPathMismatch(first, capture)?.let { "$it Keep the same output and remote for every seat." }
                ?: if (averaged == null) "The seats could not be averaged." else null
        }
        if (refused != null || averaged == null) {
            keepResultAfter("Seat not added: $refused The result on screen is unchanged.")
            return
        }
        // A same-spot repeat described the first seat alone; the average replaces it.
        repeatBaseline = null
        repeatCapture = null
        repeatComparison = null
        repeatabilityCheck = null
        repeatAverage = null
        repeatComparisonClearedDueToSettings = false
        seats = before + capture
        seatAverage = averaged
        correctionCheck = null
        correctionCheckNote = null
        clearRefinement()
        result = averaged.result
        btnSave.visibility = View.VISIBLE
        showResult(averaged.result)
        goTo(Page.MORE, btnMoreDone)
    }

    /**
     * A check changes nothing but the evidence shown: the correction and what Save keeps stay
     * put. A scored check also *offers* a refinement of the correction (1.8.0), which the user
     * accepts with its own button; this method never applies it.
     */
    private fun completeCheck(
        capture: SweepCapture,
        comparison: PostCorrectionCheck.Comparison?,
        refinement: CorrectionRefinement.Refined?
    ) {
        if (result == null) {
            fail("The measurement being checked is no longer on screen.", SweepKind.CHECK)
            return
        }
        if (comparison == null) {
            keepResultAfter(getString(R.string.measure_check_unscored))
            return
        }
        pendingRefinement = null
        appliedRefinement = null
        correctionCheck = comparison
        correctionCheckNote = currentCapture()?.let { repeatPathMismatch(it, capture) }
        // A refinement read from a sweep taken on another chain would move the correction on
        // evidence that does not describe the same measurement, so it is not offered at all.
        refinementNote = when {
            correctionCheckNote != null ->
                getString(R.string.measure_refine_unavailable, correctionCheckNote!!)
            refinement == null -> getString(R.string.measure_refine_nothing)
            !RefinementTrust.verdict(refinement).worthwhile -> {
                // The check proposed a step the figures do not prove (1.11.0): it may
                // not be an improvement, or the worst band would get worse. The check's
                // numbers stay on screen as evidence; the button does not appear.
                getString(R.string.measure_refine_withheld)
            }
            else -> {
                pendingRefinement = refinement
                null
            }
        }
        keepResultAfter(null)
    }

    /**
     * Accept the refinement the last check offered: the correction on screen becomes the one the
     * check implies, and Save keeps it. The check's own figures stay on screen as the evidence
     * for the change.
     */
    private fun applyRefinement() {
        val refined = pendingRefinement ?: return
        result = refined.result
        seatAverage = seatAverage?.copy(result = refined.result)
        pendingRefinement = null
        appliedRefinement = refined
        refinementNote = null
        keepResultAfter(null)
        textStatus.text = "${getString(R.string.measure_refine_applied)}\n${textStatus.text}"
    }

    /** A refinement belongs to one correction: a new sweep, seat or repeat drops it. */
    private fun clearRefinement() {
        pendingRefinement = null
        appliedRefinement = null
        refinementNote = null
    }

    /** Back to the result on screen after a seat or check sweep, with [note] under the summary. */
    private fun keepResultAfter(note: String?) {
        val r = result ?: return
        btnRepeat.visibility = View.VISIBLE
        btnRepeat.isEnabled = true
        btnSave.visibility = View.VISIBLE
        showResult(r, repeatComparison)
        if (note != null) textStatus.text = "$note\n${textStatus.text}"
        goTo(Page.MORE, btnMoreDone)
    }

    /** Worker-thread repeat comparison and path-gated averaging. */
    private fun computeRepeatAnalysis(baseline: SweepCapture, capture: SweepCapture, plan: SweepPlan): RepeatAnalysis {
        val pathMismatch = repeatPathMismatch(baseline, capture)
        val identityRefusal = RepeatAveragePath.refusal(
            repeatAveragePathCapture(baseline),
            repeatAveragePathCapture(capture)
        )
        val comparison = RepeatabilityAnalysis.compare(baseline.result, capture.result)
        val averageRefusal = pathMismatch ?: identityRefusal
        val averaged = if (averageRefusal == null) {
            try {
                AdaptiveRepeatAverage.average(baseline.result, capture.result, plan.target, plan.volumeM3)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Repeat average refused", e)
                null
            } catch (e: Exception) {
                Log.w(TAG, "Repeat average failed", e)
                null
            }
        } else null
        return RepeatAnalysis(pathMismatch, comparison, averaged, averageRefusal)
    }

    /** The built-in speaker kind is an identity; external kinds need more than a generic port label. */
    private fun repeatAveragePathCapture(capture: SweepCapture): RepeatAveragePath.Capture {
        val output = capture.output
        val kind = output?.kind
        val nameSpecific = kind == OutputRoute.SPEAKER ||
            ProfileOutputIdentity.specificName(OutputRoute.label(kind), output?.name) != null
        return RepeatAveragePath.Capture(
            outputKind = kind,
            outputName = output?.name,
            outputTrackReported = output?.evidence == OutputRoute.Evidence.TRACK_REPORTED,
            outputNameSpecific = nameSpecific,
            info = capture.captureInfo
        )
    }

    private fun completeRepeat(capture: SweepCapture, analysis: RepeatAnalysis?) {
        val baseline = repeatBaseline
        if (baseline == null || analysis == null) {
            fail("The first sweep is no longer available. Measure again.", SweepKind.REPEAT)
            return
        }
        val pathMismatch = analysis.pathMismatch
        val canCompare = pathMismatch == null
        val inputUnknown = listOf(baseline.captureInfo, capture.captureInfo).any { info ->
            info == null || (info.inputDeviceType.isNullOrBlank() && info.inputDeviceName.isNullOrBlank())
        }
        val metadataUnknown = inputUnknown || baseline.output == null || capture.output == null ||
            OutputRoute.keyFor(baseline.output) == OutputRoute.UNKNOWN ||
            OutputRoute.keyFor(capture.output) == OutputRoute.UNKNOWN
        val averageRefusal = analysis.averageRefusal
        val averaged = analysis.averaged
        val averageNote = when {
            averageRefusal != null -> "$averageRefusal Nothing was averaged."
            averaged == null -> "The repeat could not be averaged safely; the first sweep remains the correction."
            else -> null
        }
        val metrics = if (canCompare) analysis.comparison.metrics else null
        val note = when {
            pathMismatch != null -> "$pathMismatch No same-path repeatability summary was calculated."
            metrics == null -> analysis.comparison.reason ?: "There were not enough comparable bands for a repeatability summary."
            metadataUnknown -> getString(R.string.measure_repeat_unknown_output)
            else -> null
        }
        repeatCapture = capture
        repeatComparison = analysis.comparison.takeIf { canCompare }
        repeatAverage = averaged
        repeatabilityCheck = RepeatabilityCheck(
            metrics = metrics,
            comparisonCurve = capture.result.centresHz.indices.map { index ->
                CurvePoint(capture.result.centresHz[index], capture.result.measuredDb[index], capture.result.correctionDb[index])
            },
            captureInfo = capture.captureInfo,
            outputKind = OutputRoute.keyFor(capture.output),
            outputName = capture.output?.name,
            snrDb = capture.result.snrDb,
            driftPpm = capture.result.driftPpm,
            note = listOfNotNull(note, averageNote).joinToString(" ").takeIf { it.isNotBlank() }
        )
        // An accepted average becomes the correction; a refused average leaves the first sweep
        // as the correction and keeps the repeat only as evidence.
        val savedResult = averaged?.result ?: baseline.result
        result = savedResult
        clearRefinement()
        lastCapture = baseline.samples
        lastRate = baseline.rate
        captureInfo = baseline.captureInfo
        micName = baseline.micName
        measuredOutput = baseline.output
        btnRepeat.visibility = View.VISIBLE
        btnRepeat.isEnabled = true
        btnSave.visibility = View.VISIBLE
        showResult(savedResult, repeatComparison)
        goTo(Page.MORE, btnMoreDone)
    }

    private fun repeatPathMismatch(first: SweepCapture, second: SweepCapture): String? {
        if (first.targetIndex != second.targetIndex || first.roomIndex != second.roomIndex) {
            return "Target or room-size settings changed between sweeps."
        }
        val outputMismatch = RepeatabilityAnalysis.reportedOutputMismatch(
            OutputRoute.keyFor(first.output), first.output?.name,
            OutputRoute.keyFor(second.output), second.output?.name
        )
        return outputMismatch ?: RepeatabilityAnalysis.reportedInputMismatch(first.captureInfo, second.captureInfo)
    }

    private fun showResult(r: SweepResult, comparison: RepeatabilityComparison? = null) {
        val graphSeries = mutableListOf(
            Series("MEASURED", ContextCompat.getColor(this, R.color.cb_slate), r.measuredDb)
        )
        val alignedRepeat = comparison?.alignedRepeatDb?.takeIf { values -> values.any { it.isFinite() } }
        if (alignedRepeat != null) {
            graphSeries += Series("REPEAT · LEVEL-ALIGNED", ContextCompat.getColor(this, R.color.cb_warning), alignedRepeat)
        } else {
            repeatCapture?.let { repeat ->
                graphSeries += Series("REPEAT · RAW, NOT COMPARED", ContextCompat.getColor(this, R.color.cb_warning), repeat.result.measuredDb)
            }
        }
        graphSeries += Series("TARGET", ContextCompat.getColor(this, R.color.cb_dusk_violet), r.targetDb)
        graphSeries += Series("CORRECTION", ContextCompat.getColor(this, R.color.cb_signal_cyan), r.correctionDb)
        correctionCheck?.let { check ->
            // Drawn over the bands both sweeps share; past those the line simply ends.
            val values = DoubleArray(r.centresHz.size) { k -> check.afterDb.getOrElse(k) { Double.NaN } }
            graphSeries += Series("CHECK · CORRECTION ON", ContextCompat.getColor(this, R.color.cb_success), values)
        }
        val averagedSeats = if (seats.size >= 2) seats.size - (if (seatAverage?.leftOut != null) 1 else 0) else 0
        val title = when {
            repeatAverage != null ->
                String.format(Locale.US, "SAME-POSITION REPEAT AVERAGE · FULL CORRECTION BELOW %.0f HZ", r.transitionHz)
            repeatCapture != null ->
                String.format(Locale.US, "SAME-POSITION REPEAT · FULL CORRECTION BELOW %.0f HZ", r.transitionHz)
            averagedSeats >= 2 ->
                String.format(Locale.US, "%d-SEAT AVERAGE vs TARGET · FULL CORRECTION BELOW %.0f HZ", averagedSeats, r.transitionHz)
            else ->
                String.format(Locale.US, "MEASURED vs TARGET · FULL CORRECTION BELOW %.0f HZ", r.transitionHz)
        }
        // The ceiling line is the dashed red rule: measured (grey) and proposed
        // correction (blue) on one graph, with the band the correction stops at visible.
        graphMeasure.setData(r.centresHz, graphSeries, title, 20.0, r.transitionHz, r.fMaxHz)
        val rt = r.rt60Seconds?.let { String.format(Locale.US, "RT60 %.2f s", it) } ?: "RT60 not measurable (noisy decay)"
        val nulls = r.nullMask.count { it }
        val gated = r.centresHz.indices.count { !r.minPhaseOk[it] && r.centresHz[it] >= r.floorHz }
        val noisy = r.centresHz.indices.count {
            r.centresHz[it] >= r.floorHz && r.bandSnrDb.getOrElse(it) { Double.MAX_VALUE } < SweepAnalysis.BAND_MIN_SNR_DB
        }
        // The graph's last band is where the *measurement* stopped; the
        // correction may have stopped earlier at the user's ceiling. Reporting
        // the band edge as the corrected range was the old, wrong claim.
        val top = r.fMaxHz.coerceAtMost(r.centresHz.lastOrNull() ?: DspConstants.F_MAX)
        val clock = r.driftPpm?.takeIf { kotlin.math.abs(it) > SweepAnalysis.MIN_DRIFT_PPM }
            ?.let { String.format(Locale.US, " · clock drift %+.0f ppm corrected", it) } ?: ""
        val resultSummary = String.format(
            Locale.US,
            "%s · corrects %.0f Hz–%.1f kHz · %d null%s, %d non-minimum-phase band%s and %d noisy band%s left alone · SNR %.0f dB%s",
            rt, r.floorHz, top / 1000, nulls, if (nulls == 1) "" else "s",
            gated, if (gated == 1) "" else "s", noisy, if (noisy == 1) "" else "s", r.snrDb, clock
        )
        val output = measuredOutput
        val outputSummary = when {
            output?.kind == OutputRoute.AMBIGUOUS -> getString(R.string.measure_output_ambiguous)
            output != null -> getString(
                R.string.measure_output_evidence,
                output.name,
                OutputRoute.evidenceDescription(output.evidence)
            )
            else -> getString(R.string.measure_output_unreported)
        }
        // Why bands were left alone, and what the room does that EQ cannot fix.
        val reportLines = CorrectionReport.summaryLines(r, limit = 2)
        val adviceLines = CorrectionReport.roomAdvice(r)
        textStatus.text = (
            listOfNotNull(resultSummary, outputSummary, captureInfo?.summary()) +
                reportLines + adviceLines
            ).joinToString("\n")
        renderQuality()
        updateRefineButtons()
        renderResult()
    }

    /** REW measurement import (plan M10): File → Export → Measurement as text. */
    /** The key the analysis and the saved profile use: "custom" while an imported target is active. */
    private fun activeTargetKey(): String =
        if (useCustomTarget && CustomTarget.points != null) CustomTarget.KEY else TARGETS[targetIndex].key

    /** The imported curve a profile saved now must keep, so it still draws its own target after the next import. */
    private fun activeTargetPoints(): List<Pair<Double, Double>> =
        if (activeTargetKey() == CustomTarget.KEY) CustomTarget.points.orEmpty() else emptyList()

    private fun activeTargetTitle(): String =
        if (useCustomTarget && CustomTarget.points != null) getString(R.string.measure_target_custom_title)
        else TARGETS[targetIndex].label

    private fun restoreCustomTarget(prefs: android.content.SharedPreferences) {
        useCustomTarget = prefs.getBoolean(KEY_USE_CUSTOM, false)
        val saved = prefs.getString(KEY_CUSTOM_TARGET, null)
        val parsed = saved?.let { TargetCurveImport.parse(it) }
        CustomTarget.points = (parsed as? TargetCurveImport.Result.Ok)?.points
        if (CustomTarget.points == null) useCustomTarget = false
    }

    private fun pickTargetFile() {
        if (measuring || importing) return
        if (!FilePicker.open(this, REQ_TARGET_IMPORT, FilePicker.TEXT_TYPES)) {
            textStatus.text = getString(R.string.measure_target_import_failed,
                getString(R.string.measure_target_picker_missing))
        }
    }

    /** Reads a GraphicEQ file as the target. Nothing changes unless the whole file parses. */
    private fun loadCustomTarget(uri: Uri) {
        val text = try {
            contentResolver.openInputStream(uri)?.use { stream ->
                // Read at most MAX_BYTES + 1 bytes; readNBytes needs API 33, and minSdk is 30.
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(4096)
                var total = 0
                while (total <= TargetCurveImport.MAX_BYTES) {
                    val n = stream.read(buf, 0, minOf(buf.size, TargetCurveImport.MAX_BYTES + 1 - total))
                    if (n < 0) break
                    out.write(buf, 0, n)
                    total += n
                }
                if (total > TargetCurveImport.MAX_BYTES) null else out.toString(Charsets.UTF_8.name())
            }
        } catch (e: Exception) {
            Log.w(TAG, "Target file could not be read", e)
            null
        }
        if (text == null) {
            textStatus.text = getString(R.string.measure_target_import_failed,
                getString(R.string.measure_target_unreadable))
            return
        }
        when (val parsed = TargetCurveImport.parse(text)) {
            is TargetCurveImport.Result.Error ->
                textStatus.text = getString(R.string.measure_target_import_failed, parsed.message)
            is TargetCurveImport.Result.Ok -> {
                CustomTarget.points = parsed.points
                useCustomTarget = true
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(KEY_CUSTOM_TARGET, text)
                    .putBoolean(KEY_USE_CUSTOM, true)
                    .apply()
                clearRepeatComparisonForSettingsChange()
                refreshChoices()
                if (parsed.notes.isNotEmpty()) textStatus.text = parsed.notes.joinToString(" ")
            }
        }
    }

    private fun pickRewImport() {
        if (measuring || importing) return
        if (!FilePicker.open(this, REQ_IMPORT)) {
            importFailed("This TV has no file picker. Install a file manager or use a TV file-transfer app, then try again.")
        }
    }

    private fun importRewFile(uri: Uri) {
        if (measuring || importing) return
        val target = activeTargetKey()
        val volume = ROOMS[roomIndex].volumeM3
        val ceiling = chosenCeilingHz()
        setImportBusy(true)
        textStatus.text = getString(R.string.measure_importing)

        val worker = thread(name = "CoreEqRewImport", start = false) {
            val outcome = try {
                val text = readRewText(uri)
                val (freqs, mags) = RewImport.parseMagnitudeText(text)
                val source = RewMeasurement(freqs, mags)
                val analyzed = RewImport.analyze(freqs, mags, target, volume, ceilingHz = ceiling)
                Result.success(source to analyzed)
            } catch (e: Exception) {
                Log.w(TAG, "REW import failed", e)
                Result.failure<Pair<RewMeasurement, ImportResult>>(e)
            }
            runOnUiThread {
                importThread = null
                if (isFinishing || isDestroyed) return@runOnUiThread
                setImportBusy(false)
                outcome.onSuccess { (source, analyzed) ->
                    result = null
                    importInput = source
                    importResult = analyzed
                    // REW's file does not identify the TV output it measured.
                    // Tag it to the route estimate now, never as an all-output profile.
                    importedOutputEstimate = OutputRoute.current(this@MeasureActivity)
                    showImportResult(analyzed)
                    goTo(Page.RESULT, btnSave)
                }.onFailure { error ->
                    importFailed(error.message ?: "the file could not be read")
                }
            }
        }
        importThread = worker
        worker.start()
    }

    /** Bounded read: reject an oversized provider stream before it can exhaust TV memory. */
    private fun readRewText(uri: Uri): String {
        val input = contentResolver.openInputStream(uri)
            ?: throw MeasurementException("That file could not be opened.")
        val output = java.io.ByteArrayOutputStream()
        input.use { stream ->
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                if (total > IMPORT_MAX_BYTES) {
                    throw MeasurementException("The file is larger than 1 MB. Export one REW measurement as text and try again.")
                }
                output.write(buffer, 0, count)
            }
        }
        return String(output.toByteArray(), Charsets.UTF_8)
    }

    private fun reanalyzeImport(source: RewMeasurement) {
        val target = activeTargetKey()
        val volume = ROOMS[roomIndex].volumeM3
        val ceiling = chosenCeilingHz()
        setImportBusy(true)
        textStatus.text = getString(R.string.measure_importing)
        val worker = thread(name = "CoreEqRewReanalysis", start = false) {
            val analyzed = try {
                RewImport.analyze(source.frequenciesHz, source.magnitudesDb, target, volume, ceilingHz = ceiling)
            } catch (e: Exception) {
                Log.w(TAG, "REW re-analysis failed", e)
                null
            }
            runOnUiThread {
                importThread = null
                if (isFinishing || isDestroyed) return@runOnUiThread
                setImportBusy(false)
                if (analyzed != null) {
                    importResult = analyzed
                    showImportResult(analyzed)
                } else {
                    // Do not leave an old correction available under the new
                    // target/room label if the re-analysis ever fails.
                    importResult = null
                    importInput = null
                    importedOutputEstimate = null
                    btnSave.visibility = View.GONE
                    showTargetOnly()
                    if (page != Page.MORE) goTo(Page.MORE, btnImport)
                    importFailed("the imported data could not be analysed for this target")
                }
            }
        }
        importThread = worker
        worker.start()
    }

    private fun setSweepReanalysisBusy(busy: Boolean) {
        sweepReanalysisInProgress = busy
        val enabled = !busy && !measuring && !importing
        btnStart.isEnabled = enabled
        btnRepeat.isEnabled = enabled && result != null && importResult == null
        btnImport.isEnabled = enabled
        btnRoom.isEnabled = enabled
        btnTarget.isEnabled = enabled
        btnCeiling.isEnabled = enabled
        btnSave.isEnabled = !busy && !importing
        updateRefineButtons()
    }

    private fun setImportBusy(busy: Boolean) {
        importing = busy
        val enabled = !busy && !measuring && !sweepReanalysisInProgress
        btnStart.isEnabled = enabled
        btnRepeat.isEnabled = enabled && result != null && importResult == null
        btnImport.isEnabled = enabled
        btnRoom.isEnabled = enabled
        btnTarget.isEnabled = enabled
        btnCeiling.isEnabled = enabled
        btnSave.isEnabled = !busy && !sweepReanalysisInProgress
        updateRefineButtons()
    }

    private fun importFailed(reason: String) {
        // Preserve any previous unsaved result; a bad file must not destroy it.
        progressMeasure.progress = 0
        textStatus.text = getString(R.string.measure_import_failed, reason)
        btnImport.requestFocus()
    }

    private fun showImportResult(imp: ImportResult) {
        repeatBaseline = null
        repeatCapture = null
        repeatComparison = null
        repeatabilityCheck = null
        repeatAverage = null
        repeatComparisonClearedDueToSettings = false
        seats = emptyList()
        seatAverage = null
        correctionCheck = null
        correctionCheckNote = null
        clearRefinement()
        btnRepeat.visibility = View.GONE
        graphMeasure.setData(
            imp.centresHz,
            listOf(
                Series("MEASURED", ContextCompat.getColor(this, R.color.cb_slate), imp.measuredDb),
                Series("TARGET", ContextCompat.getColor(this, R.color.cb_dusk_violet), imp.targetDb),
                Series("CORRECTION", ContextCompat.getColor(this, R.color.cb_signal_cyan), imp.correctionDb)
            ),
            String.format(Locale.US, "REW MAGNITUDE · PHASE UNVERIFIED · %.0f HZ", imp.transitionHz),
            20.0,
            imp.transitionHz
        )
        val nulls = imp.nullMask.count { it }
        val analysisStatus = String.format(
            Locale.US,
            "REW %d pts · %.0f Hz–%.0f kHz · %d null%s untouched · %.0f Hz fallback; room size unused; min-phase unverified",
            imp.pointsRead, imp.floorHz, imp.fMaxHz / 1000,
            nulls, if (nulls == 1) "" else "s", imp.transitionHz
        )
        val outputStatus = importedOutputEstimate?.let {
            getString(R.string.measure_import_output_estimate, it.name)
        } ?: getString(R.string.measure_import_output_unknown)
        textStatus.text = listOf(analysisStatus, outputStatus)
            .plus(CorrectionReport.summaryLines(imp, limit = 2))
            .joinToString("\n")
        renderQuality()
        updateRefineButtons()
        btnSave.visibility = View.VISIBLE
        renderResult()
    }

    private fun fail(message: String, kind: SweepKind = measurementKind) {
        finishMeasuring()
        profileStore.recordMeasurement("failed", kind.name.lowercase(), message)
        progressMeasure.progress = 0
        val kept = result
        if (kind != SweepKind.PRIMARY && kept != null) {
            if (kind == SweepKind.REPEAT) {
                repeatBaseline = null
                repeatCapture = null
                repeatComparison = null
                repeatabilityCheck = null
                repeatAverage = null
            }
            btnRepeat.visibility = View.VISIBLE
            btnRepeat.isEnabled = true
            btnSave.visibility = View.VISIBLE
            showResult(kept, repeatComparison)
            // Most failure messages end in a full stop already; the templates add their own.
            val reason = message.trimEnd().trimEnd('.')
            val note = when (kind) {
                SweepKind.SEAT -> "Seat not added: $reason. The result on screen is unchanged."
                SweepKind.CHECK -> "Check not run: $reason. The correction is unchanged."
                else -> "Repeat not compared: $reason. The first sweep remains available; nothing was averaged."
            }
            textStatus.text = "$note\n${textStatus.text}"
            goTo(Page.MORE, btnMoreDone)
            return
        }
        result = null
        importResult = null
        importInput = null
        importedOutputEstimate = null
        repeatBaseline = null
        repeatCapture = null
        repeatComparison = null
        repeatabilityCheck = null
        repeatAverage = null
        repeatComparisonClearedDueToSettings = false
        seats = emptyList()
        seatAverage = null
        correctionCheck = null
        correctionCheckNote = null
        clearRefinement()
        btnRepeat.visibility = View.GONE
        btnSave.visibility = View.GONE
        textStatus.text = getString(R.string.measure_failed, message)
        renderQuality()
        goTo(Page.SIT, btnStart, notice = getString(R.string.measure_failed, message))
    }

    private fun finishMeasuring() {
        measuring = false
        measurementGeneration += 1 // invalidate late callbacks from the capture just ended
        measurementKind = SweepKind.PRIMARY
        btnStop.isEnabled = false
        btnStop.visibility = View.GONE
        stimulusPlayer.stop()
        releaseCheckCorrection()
        captureEngine.stop()
        btnStart.isEnabled = true
        btnRepeat.isEnabled = result != null && importResult == null
        btnRoom.isEnabled = true
        btnTarget.isEnabled = true
        btnCeiling.isEnabled = true
        btnImport.isEnabled = true
        updateRefineButtons()
        EqService.send(this, EqService.ACTION_RESUME)
    }

    private fun cancelMeasurement(message: String) {
        if (!measuring) return
        val kind = measurementKind
        finishMeasuring()
        profileStore.recordMeasurement("cancelled", kind.name.lowercase(), message)
        progressMeasure.progress = 0
        if (kind != SweepKind.PRIMARY && result != null) {
            if (kind == SweepKind.REPEAT) {
                repeatBaseline = null
                repeatCapture = null
                repeatComparison = null
                repeatabilityCheck = null
                repeatAverage = null
            }
            btnRepeat.visibility = View.VISIBLE
            btnRepeat.isEnabled = true
            btnSave.visibility = View.VISIBLE
            updateRefineButtons()
            result?.let { showResult(it, repeatComparison) }
            val note = when (kind) {
                SweepKind.SEAT -> "$message The seat was not added; the result on screen is unchanged."
                SweepKind.CHECK -> "$message The check did not finish; the correction is unchanged."
                else -> "$message The first sweep remains available; nothing was averaged."
            }
            textStatus.text = "$note\n${textStatus.text}"
            goTo(Page.MORE, btnMoreDone)
        } else {
            textStatus.text = message
            goTo(Page.SIT, btnStart, notice = message)
        }
    }

    /**
     * Save keeps one profile per measurement: what the automatic first save wrote is
     * updated, never copied. [turnOn] is the button that says so; the leave dialog's
     * Save only keeps the profile.
     */
    private fun saveAndFinish(turnOn: Boolean) {
        val now = System.currentTimeMillis()
        val imp = importResult
        if (imp != null) {
            saveImportProfile(imp, now)
            return
        }
        val r = result ?: return
        stopListening()
        // Gone if someone deleted it from the phone meanwhile: then this is a new save.
        val stored = autoSaved?.let { saved -> profileStore.getAllProfiles().firstOrNull { it.id == saved.profileId } }
        val profile = if (stored != null && alreadySaved()) {
            stored
        } else {
            val built = buildSweepProfile(r, now)
            val kept = if (stored == null) built else {
                built.copy(id = stored.id, name = stored.name, manualFilters = stored.manualFilters)
            }
            try {
                profileStore.saveProfile(kept, setAsActive = true)
            } catch (e: Exception) {
                Log.w(TAG, "Save failed", e)
                showNotice(getString(R.string.measure_save_failed, e.message ?: e.javaClass.simpleName))
                return
            }
            profileStore.recordMeasurement("saved", "sweep", "Saved as a profile.", now)
            kept
        }
        val refused = if (turnOn && !profileStore.correctionEnabled) EqService.enable(this) else null
        if (refused != null) profileStore.setStatus(refused, isError = true) // Home says why
        EqService.send(this, EqService.ACTION_REAPPLY)
        Toast.makeText(this, getString(R.string.measure_saved, profile.name), Toast.LENGTH_SHORT).show()
        finish()
    }

    /** The profile Save keeps for [r]; a check sweep plays this same profile's correction. */
    private fun buildSweepProfile(r: SweepResult, now: Long): Profile {
        val bands = Correction.collapseToBands(
            DISPLAY_BANDS_HZ, { hz -> interpolate(hz, r.centresHz, r.correctionDb) }, -1500, 1500
        ).map { PlatformBand(it.first, it.second) }
        val output = measuredOutput
        val savedRepeatability = repeatabilityCheck
        val averaged = seatAverage?.takeIf { seats.size >= 2 }
        val check = correctionCheck
        val baseName = getString(R.string.measure_profile_name, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(now)))
        return Profile(
            // This TV build played, recorded and analysed the sweep.
            origin = ProfileOrigin.tvMeasurement(AppBuild.current()),
            id = "profile-$now",
            name = if (output != null) "$baseName · ${output.name}" else baseName,
            timestampMs = now,
            target = activeTargetKey(),
            targetPoints = activeTargetPoints(),
            micType = micName ?: "microphone",
            captureInfo = captureInfo,
            repeatabilityCheck = savedRepeatability,
            deviceName = DeviceName.current(),
            stimulus = "sweep_${Sweep.SECONDS.roundToInt()}s",
            captureSeconds = TOTAL_SECONDS,
            volumeM3 = ROOMS[roomIndex].volumeM3,
            rt60Seconds = r.rt60Seconds,
            schroederHz = r.schroederHz,
            transitionHz = r.transitionHz,
            rolloffHz = r.floorHz,
            correctionCeilingHz = r.fMaxHz,
            snrDb = r.snrDb,
            qualityScore = MeasurementQuality.score(r),
            nullsUntouchedHz = r.centresHz.indices.filter { r.nullMask[it] }.map { r.centresHz[it] },
            preampDb = r.preampDb,
            filters = r.filters,
            platformBands = bands,
            curve = r.centresHz.indices.map { CurvePoint(r.centresHz[it], r.measuredDb[it], r.correctionDb[it]) },
            outputKind = OutputRoute.keyFor(output),
            outputName = output?.name,
            measurementNotes = buildList {
                if (savedRepeatability != null) {
                    val repeatAvg = repeatAverage
                    if (repeatAvg != null) {
                        add(String.format(Locale.US,
                            "Same-position repeat average: two identified captures were level-aligned and energy-averaged over %d shared bands (offset %+.1f dB, agreement %.1f dB RMS). The correction uses the weaker trust of the two captures; the first sweep's microphone, output and capture details are retained. Descriptive only; it does not generalize to other seats or rooms.",
                            repeatAvg.usableBands, repeatAvg.levelOffsetDb, repeatAvg.agreementRmsDb))
                        repeatAvg.note?.let { add(it) }
                    } else {
                        add("Optional same-position repeat retained as a separate trace; captures were not averaged. The comparison is descriptive only, with no qualified pass/fail threshold, and does not generalize to other seats or rooms.")
                    }
                    savedRepeatability.note?.let { add(it) }
                }
                if (averaged != null) {
                    add(String.format(Locale.US,
                        "Energy average of %d seats (%d measured): each band is the mean power across seats, then corrected with the limits unchanged apart from the bass budget, which rises to %.0f dB below the transition because more than one seat agreed on the dip. A band is corrected only where every seat measured it cleanly, and only as far as the weakest seat is trusted. The microphone, output and capture details are the first seat's.",
                        averaged.seatsUsed, seats.size, averaged.boostBudgetDb))
                    val out = averaged.leftOut
                    val offDb = averaged.leftOutDb
                    if (out != null && offDb != null) {
                        add(String.format(Locale.US,
                            "Seat %d left out of the average: its 300 Hz-3 kHz response sat %.1f dB RMS from the other seats.",
                            out + 1, offDb))
                    }
                }
                if (check != null) {
                    add(String.format(Locale.US,
                        "Check sweep with this correction on, one position: %.1f dB RMS from the target over %d bands (room alone %.1f dB, predicted %.1f dB). Bands the correction leaves alone are not counted. Descriptive only.",
                        check.after.rmsDb ?: 0.0, check.after.bands, check.before.rmsDb ?: 0.0, check.predicted.rmsDb ?: 0.0))
                    correctionCheckNote?.let { add("Check chain: $it") }
                }
                appliedRefinement?.let { ref ->
                    add(String.format(Locale.US,
                        "Correction refined by a check sweep played through it: %d bands moved by up to %.1f dB (%d raised, %d lowered, %d refused by the rules), predicted residual %.1f -> %.1f dB RMS over the bands both sweeps could speak for. One capture at one position; the room was not measured again, and the measurement above is unchanged.",
                        ref.changed, ref.largestDb, ref.raised, ref.lowered, ref.heldBack,
                        ref.before.rmsDb ?: 0.0, ref.after.rmsDb ?: 0.0))
                }
            }
        )
    }

    /**
     * The profile an import builds (plan M10): no invented decay, SNR or
     * stimulus data. Because REW exports do not name a TV output, the profile is
     * tagged to the current Android route estimate, not treated as all-output.
     */
    private fun saveImportProfile(imp: ImportResult, now: Long) {
        val bands = Correction.collapseToBands(
            DISPLAY_BANDS_HZ, { hz -> interpolate(hz, imp.centresHz, imp.correctionDb) }, -1500, 1500
        ).map { PlatformBand(it.first, it.second) }
        val output = importedOutputEstimate
        val baseName = getString(R.string.measure_profile_name, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(now)))
        val profile = Profile(
            // This build read the file; the measurement was made outside Core EQ.
            origin = ProfileOrigin.rewImport(AppBuild.current()),
            id = "profile-$now",
            name = if (output != null) "$baseName · ${output.name}" else baseName,
            timestampMs = now,
            target = activeTargetKey(),
            targetPoints = activeTargetPoints(),
            micType = "REW import",
            deviceName = "REW",
            stimulus = "rew_import",
            captureSeconds = 0.0,
            volumeM3 = ROOMS[roomIndex].volumeM3,
            rt60Seconds = null,
            schroederHz = null,
            transitionHz = imp.transitionHz,
            rolloffHz = imp.floorHz,
            correctionCeilingHz = imp.fMaxHz,
            snrDb = null,
            nullsUntouchedHz = imp.centresHz.indices.filter { imp.nullMask[it] }.map { imp.centresHz[it] },
            preampDb = imp.preampDb,
            filters = imp.filters,
            platformBands = bands,
            curve = imp.centresHz.indices.map { CurvePoint(imp.centresHz[it], imp.measuredDb[it], imp.correctionDb[it]) },
            outputKind = OutputRoute.keyFor(output),
            outputName = output?.name,
            measurementNotes = listOf(
                REW_IMPORT_MEASUREMENT_NOTE,
                if (output == null) REW_IMPORT_OUTPUT_UNKNOWN_NOTE else REW_IMPORT_OUTPUT_ESTIMATE_NOTE
            )
        )
        // An AVR or soundbar may already correct this response. Save the
        // imported profile for export only; choosing it in Profiles is the
        // explicit action that applies it. Its output tag is only the Android
        // route estimate captured at import time; the REW file itself names none.
        profileStore.saveProfile(profile, setAsActive = false)
        profileStore.recordMeasurement("saved", "rew import", "Imported as a profile (not applied until chosen).", now)
        Toast.makeText(this, getString(R.string.measure_import_saved, profile.name), Toast.LENGTH_SHORT).show()
        finish()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_TARGET_IMPORT) {
            val targetUri = data?.data
            if (resultCode == RESULT_OK && targetUri != null) loadCustomTarget(targetUri)
            return
        }
        if (requestCode != REQ_IMPORT) return
        val uri = data?.data
        if (resultCode == RESULT_OK && uri != null) {
            importRewFile(uri)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_MIC) return
        val kind = pendingKind ?: SweepKind.PRIMARY
        pendingKind = null
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            if (kind == SweepKind.REPEAT) startRepeatMeasurement() else startMeasurement(kind)
        } else {
            val message = getString(R.string.measure_failed,
                "Core EQ needs the microphone to hear the sweep. Allow it when asked, or in Settings → Apps → Core EQ → Permissions.")
            textStatus.text = message
            showNotice(message)
        }
    }

    override fun onResume() {
        super.onResume()
        EqService.resultOnScreen = true
    }

    override fun onPause() {
        super.onPause()
        EqService.resultOnScreen = false
        stopListening()
        cancelMeasurement("Measurement stopped because Core EQ left the screen. Nothing was saved.")
    }

    override fun onDestroy() {
        importThread?.interrupt()
        importThread = null
        listenPreview.stop()
        releaseCheckCorrection()
        super.onDestroy()
    }

    private fun showWorking() {
        progressMeasure.progress = 100
        textCountdown.visibility = View.INVISIBLE
        textListenTitle.setText(R.string.measure_analysing)
        textListenSub.setText(R.string.measure_analysing_sub)
    }

    /** Whole seconds left, so the count ends on 1 as the capture does. */
    private fun countdown(elapsed: Float, total: Float): String =
        ceil(total - elapsed).toInt().coerceAtLeast(1).toString()

    private fun interpolate(x: Double, xs: DoubleArray, ys: DoubleArray): Double {
        if (xs.isEmpty()) return 0.0
        if (x <= xs[0]) return ys[0]
        if (x >= xs[xs.size - 1]) return 0.0
        for (i in 0 until xs.size - 1) {
            if (x in xs[i]..xs[i + 1]) {
                val frac = (x - xs[i]) / (xs[i + 1] - xs[i])
                return ys[i] + frac * (ys[i + 1] - ys[i])
            }
        }
        return 0.0
    }

    companion object {
        private const val TAG = "CoreEqMeasure"
        private const val REQ_MIC = 42
        private const val REQ_IMPORT = 43
        private const val REQ_TARGET_IMPORT = 44
        private const val REW_IMPORT_MEASUREMENT_NOTE =
            "REW magnitude-only import: no decay analysis; optional phase column is not analysed; room size cannot inform transition; transition defaults to 300 Hz; minimum-phase gate unverified."
        private const val REW_IMPORT_OUTPUT_ESTIMATE_NOTE =
            "Output association is Android's current media-route estimate at import time; confirm it matches the chain measured in REW."
        private const val REW_IMPORT_OUTPUT_UNKNOWN_NOTE =
            "Android reported no recognized media route at import time; output association is unknown and does not identify the REW measurement chain."
        /** A normal REW response is far smaller; keep a hostile provider file bounded. */
        private const val IMPORT_MAX_BYTES = 1024 * 1024
        private const val PREFS = "core_eq_measure"
        private const val KEY_ROOM = "room_index"
        private const val KEY_TARGET = "target_index"
        private const val KEY_USE_CUSTOM = "use_custom_target"
        private const val KEY_AUTO_APPLIED = "auto_applied_outputs"
        private const val KEY_CUSTOM_TARGET = "custom_target_text"
        private const val KEY_CEILING = "ceiling_index"
        /** Silence recorded before the sweep, so the noise estimate and latency have room. */
        private const val LEAD_SECONDS = 0.5
        /** One whole capture: the lead, the stimulus and the room's decay after it. */
        private const val TOTAL_SECONDS = LEAD_SECONDS + Sweep.STIMULUS_SECONDS + SweepAnalysis.TAIL_SECONDS
        private const val CLIP_DBFS = -0.5
        /** One button per entry of [ROOMS], in the same order. */
        private val ROOM_BUTTONS = intArrayOf(
            R.id.btn_room_small, R.id.btn_room_medium, R.id.btn_room_large, R.id.btn_room_open, R.id.btn_room_unsure
        )
        private val STEP_BARS = intArrayOf(R.id.step_bar_1, R.id.step_bar_2, R.id.step_bar_3, R.id.step_bar_4)
        /** Saved common 5-band preview; Home uses the live engine's read-back bands while correction is active. */
        private val DISPLAY_BANDS_HZ = doubleArrayOf(60.0, 230.0, 910.0, 3600.0, 14000.0)

        private val ROOMS = listOf(
            RoomSize("Small (bedroom, ~30 m³)", 30.0),
            RoomSize("Medium (living room, ~55 m³)", 55.0),
            RoomSize("Large (lounge, ~90 m³)", 90.0),
            RoomSize("Open plan (~150 m³)", 150.0),
            RoomSize("Not sure", null)
        )
        private val TARGETS = listOf("dialogue", "room", "bk", "flat")
            .map { TargetChoice(it, tv.corebuilds.eq.dsp.Targets.label(it)) }
    }
}
