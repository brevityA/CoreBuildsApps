package tv.corebuilds.eq

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import tv.corebuilds.eq.apply.BandMapping
import tv.corebuilds.eq.apply.EqService
import tv.corebuilds.eq.companion.CompanionActivity
import tv.corebuilds.eq.companion.PhoneCompanionActivity
import tv.corebuilds.eq.apply.OutputRoute
import tv.corebuilds.eq.ui.HomeSummary
import tv.corebuilds.eq.ui.StatusFacts
import tv.corebuilds.eq.dsp.DspConstants
import tv.corebuilds.eq.dsp.ManualEq
import tv.corebuilds.eq.dsp.NightMode
import tv.corebuilds.eq.export.EqStatus
import tv.corebuilds.eq.export.PlatformBand
import tv.corebuilds.eq.export.Profile
import tv.corebuilds.eq.export.ProfileStore
import tv.corebuilds.eq.mode.ContentModeStore
import tv.corebuilds.eq.mode.ListeningSettings
import tv.corebuilds.eq.ui.BandSlidersView
import tv.corebuilds.eq.ui.EnhancedAudioPrefs
import tv.corebuilds.eq.ui.OverlayPermission
import tv.corebuilds.eq.ui.QualityText
import tv.corebuilds.eq.ui.RoomCurveView
import tv.corebuilds.eq.ui.showLevel
import tv.corebuilds.eq.ui.showSwitch
import tv.corebuilds.eq.update.UpdateChecker
import tv.corebuilds.eq.update.UpdateInstaller
import tv.corebuilds.eq.update.UpdatePrefs
import tv.corebuilds.eq.apply.RuntimeTimings
import tv.corebuilds.eq.ui.ScreenTiming
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : TvActivity() {

    /** Home's first draw and readiness, kept apart ([ScreenTiming]). */
    private val screenTiming = ScreenTiming(RuntimeTimings.Op.HOME_FIRST_DRAW, RuntimeTimings.Op.HOME_READY)

    private lateinit var profileStore: ProfileStore
    private lateinit var modeStore: ContentModeStore
    private lateinit var enhancedPrefs: EnhancedAudioPrefs
    private lateinit var textTitle: TextView
    private lateinit var textDetail: TextView
    private lateinit var textKey: TextView
    private lateinit var textEmpty: TextView
    private lateinit var btnToggle: Button
    private lateinit var btnAbBypass: Button
    private lateinit var graphHome: RoomCurveView
    private lateinit var btnMeasureFirst: Button
    private lateinit var btnRemeasure: Button
    private lateinit var btnNight: Button
    private lateinit var btnModes: Button
    private lateinit var updateBar: View
    private lateinit var updateBarText: TextView
    private lateinit var updateBarInstall: Button
    private lateinit var updatePrefs: UpdatePrefs
    private lateinit var cardPermissionBar: View
    private var pendingUpdate: UpdateChecker.Result.Available? = null
    private var updateChecked = false
    private var focusChosen = false
    private var details: AlertDialog? = null
    private var routingToPhone = false
    private var statusReceiverRegistered = false

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            loadActiveProfile() // runtime effect bands are published with status changes
            refreshModeButton()
            refreshStatus()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) {
            routingToPhone = true
            startActivity(Intent(this, PhoneCompanionActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_main)
        screenTiming.watchFirstDraw(window.decorView)

        profileStore = ProfileStore(this)
        modeStore = ContentModeStore(this)
        updatePrefs = UpdatePrefs(this)

        enhancedPrefs = EnhancedAudioPrefs(this)
        textTitle = findViewById(R.id.text_home_title)
        textDetail = findViewById(R.id.text_home_detail)
        textKey = findViewById(R.id.text_home_key)
        textEmpty = findViewById(R.id.text_home_empty)
        btnToggle = findViewById(R.id.btn_toggle_correction)
        graphHome = findViewById(R.id.graph_home)
        btnMeasureFirst = findViewById(R.id.btn_measure_first)
        btnRemeasure = findViewById(R.id.btn_remeasure)
        btnNight = findViewById(R.id.btn_home_night)
        btnModes = findViewById(R.id.btn_nav_modes)
        updateBar = findViewById(R.id.update_bar)
        updateBarText = findViewById(R.id.update_bar_text)
        updateBarInstall = findViewById(R.id.update_bar_install)
        cardPermissionBar = findViewById(R.id.card_permission_bar)

        for (measure in listOf(btnMeasureFirst, btnRemeasure)) {
            measure.setOnClickListener { startActivity(Intent(this, MeasureActivity::class.java)) }
        }
        btnNight.setOnClickListener { stepNight() }
        findViewById<Button>(R.id.btn_home_details).setOnClickListener { showDetails(it) }
        btnToggle.setOnClickListener { toggleCorrection() }
        btnAbBypass = findViewById(R.id.btn_ab_bypass)
        btnAbBypass.setOnClickListener { toggleBypass() }
        // The screens Home used to list are in the rail now; RailNav (wired by
        // TvActivity.onContentChanged) opens them, the same screens as before.
        btnModes.setOnClickListener { startActivity(Intent(this, ListeningActivity::class.java)) }
        updateBarInstall.setOnClickListener { startPendingUpdate() }
        findViewById<Button>(R.id.update_bar_later).setOnClickListener {
            pendingUpdate?.let { updatePrefs.dismiss(it.versionCode) }
            pendingUpdate = null
            updateBar.visibility = View.GONE
        }

        findViewById<Button>(R.id.card_permission_allow).setOnClickListener { allowCard(it) }
        findViewById<Button>(R.id.card_permission_later).setOnClickListener {
            profileStore.cardPromptDismissed = true
            cardPermissionBar.visibility = View.GONE
        }

        maybeShowFirstRunGuide()
    }

    /** Existing installs are not interrupted by an upgrade; only a fresh TV install gets the guide. */
    private fun maybeShowFirstRunGuide() {
        val preferences = getSharedPreferences(FirstRunActivity.PREFS, MODE_PRIVATE)
        val packageInfo = packageManager.getPackageInfo(packageName, 0)
        val shouldShow = FirstRunPolicy.shouldOffer(
            isLeanback = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK),
            alreadyCompleted = preferences.getBoolean(FirstRunActivity.KEY_COMPLETED, false),
            firstInstallTime = packageInfo.firstInstallTime,
            lastUpdateTime = packageInfo.lastUpdateTime
        )
        if (shouldShow) startActivity(Intent(this, FirstRunActivity::class.java))
        else if (!preferences.getBoolean(FirstRunActivity.KEY_COMPLETED, false)) {
            // Mark an upgraded install as seen without showing onboarding.
            preferences.edit().putBoolean(FirstRunActivity.KEY_COMPLETED, true).apply()
        }
    }

    /**
     * Home's permission bar for requested overlay features: shown while a
     * notice or playback chip is enabled and Android will not let Core EQ draw
     * over other apps. Re-read on resume after the permission screen.
     */
    private fun refreshCardPermissionBar() {
        val visible = OverlayPermission.homePromptVisible(
            noticeOn = profileStore.announceApplied || profileStore.playbackHudEnabled,
            allowed = OverlayPermission.allowed(this),
            dismissed = profileStore.cardPromptDismissed
        )
        cardPermissionBar.visibility = if (visible) View.VISIBLE else View.GONE
    }

    /** Android's screen for the permission, or the ADB line where this TV has none. */
    private fun allowCard(allow: View) {
        if (OverlayPermission.open(this)) return
        findViewById<TextView>(R.id.card_permission_text).text =
            getString(R.string.profiles_card_no_settings, packageName)
        allow.visibility = View.GONE
        findViewById<Button>(R.id.card_permission_later).requestFocus()
    }

    override fun onResume() {
        super.onResume()
        if (routingToPhone) return
        refreshCardPermissionBar()
        ContextCompat.registerReceiver(
            this, statusReceiver, IntentFilter(EqService.ACTION_STATUS_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        statusReceiverRegistered = true
        // Correction that was on but is not running (a reboot Android would not
        // restart it after, or the system stopping it) resumes now that Core EQ
        // is on screen, which is the one moment Android allows it.
        if (profileStore.correctionEnabled && !EqService.running) {
            EqService.enable(this)?.let { profileStore.setStatus(it, isError = true) }
        }
        EqService.send(this, EqService.ACTION_REFRESH_PLAYBACK_HUD)
        loadActiveProfile()
        refreshModeButton()
        refreshStatus()
        if (!focusChosen) {
            focusChosen = true
            focusOnOpen(if (shownProfile == null) btnMeasureFirst else btnToggle)
        }
        // Ready: the summary now reads from the loaded profiles and the service status.
        screenTiming.ready()
        maybeCheckForUpdate()
    }

    /**
     * One check per app process, and only when the user has left checks on.
     * The result is a bar, never a download: nothing is fetched until Update is
     * pressed, and a version the user already pushed away does not come back.
     */
    private fun maybeCheckForUpdate() {
        if (updateChecked || !updatePrefs.checksEnabled) return
        if (pendingUpdate != null) return
        updateChecked = true
        UpdateChecker.check(this) { result ->
            if (isFinishing || isDestroyed) return@check
            when (result) {
                is UpdateChecker.Result.Available -> {
                    if (result.versionCode == updatePrefs.dismissedVersionCode()) return@check
                    pendingUpdate = result
                    val lead = result.highlights.firstOrNull()
                    updateBarText.text = if (lead.isNullOrBlank()) {
                        getString(R.string.update_available, result.versionName)
                    } else {
                        getString(R.string.update_available, result.versionName) + " · " + lead
                    }
                    updateBar.visibility = View.VISIBLE
                    updateBarInstall.requestFocus()
                }
                // Up to date and failures are both "nothing to say" on Home.
                // Capability names the reason when the user asks for a check.
                else -> Unit
            }
        }
    }

    /**
     * Download and verify the offered release, then hand it to the installer.
     * The bar's own line carries progress and every refusal in words; the
     * screen behind it stays usable, but this is deliberately the only thing
     * the update bar does.
     */
    private fun startPendingUpdate() {
        val update = pendingUpdate ?: return
        if (!UpdateInstaller.canInstall(this)) {
            UpdateInstaller.requestInstallPermission(this)
            updateBarText.text = getString(R.string.update_permission_needed)
            return
        }
        updateBarInstall.isEnabled = false
        updateBarText.text = getString(R.string.update_downloading, 0)
        UpdateInstaller.download(this, update.apkUrl, update.versionCode, update.apkSha256) { event ->
            if (isFinishing || isDestroyed) return@download
            when (event) {
                is UpdateInstaller.Event.Progress -> {
                    val percent = if (event.total > 0) {
                        ((event.received * 100) / event.total).toInt()
                    } else {
                        0
                    }
                    updateBarText.text = getString(R.string.update_downloading, percent)
                }
                is UpdateInstaller.Event.Ready -> {
                    updateBarText.text = getString(R.string.update_verifying)
                    updateBarInstall.isEnabled = true
                    updatePrefs.dismiss(update.versionCode)
                    UpdateInstaller.installForResult(this, event.file, REQ_INSTALL)
                }
                is UpdateInstaller.Event.Failed -> {
                    updateBarInstall.isEnabled = true
                    updateBarText.text = getString(R.string.update_install_failed, event.reason)
                }
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_INSTALL) return
        // RESULT_CANCELED also arrives when Android tears the activity down to
        // replace it, so silence here is correct in both readings: an installed
        // update restarts Core EQ by itself, and a declined one needs no note.
        if (resultCode == RESULT_OK) {
            updateBarText.text = getString(R.string.update_installed_done)
        }
    }

    override fun onDestroy() {
        details?.dismiss()
        super.onDestroy()
    }

    override fun onPause() {
        if (statusReceiverRegistered) {
            unregisterReceiver(statusReceiver)
            statusReceiverRegistered = false
        }
        super.onPause()
    }

    private fun toggleCorrection() {
        if (profileStore.correctionEnabled) {
            EqService.disable(this)
        } else {
            val refused = EqService.enable(this)
            if (refused != null) profileStore.setStatus(refused, isError = true)
            if (refused == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                // Optional: correction runs either way; the notification only reports it.
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY)
            }
        }
        refreshStatus()
    }

    /**
     * The A/B switch. It changes the *shape* only: the bypass plays the same
     * correction at its own average level, so a listener is comparing what the
     * room correction does, not which setting is louder.
     *
     * The preference is written first and the button re-reads it, so the label
     * always describes the state the service will apply.
     */
    private fun toggleBypass() {
        val next = !profileStore.bypassEnabled
        EqService.setBypass(this, next)
        refreshStatus()
    }

    private fun refreshModeButton() {
        btnModes.text = getString(R.string.home_listening_button, ListeningSettings(this, modeStore).current().title)
    }

    /** Off, Light, Strong, the same level Extra effects sets. */
    private fun stepNight() {
        enhancedPrefs.nightLevel = enhancedPrefs.nightLevel.next()
        if (EqService.running) EqService.send(this, EqService.ACTION_RELOAD_PREFS)
        refreshStatus()
    }

    // What loadActiveProfile() last found, for the summary: it always runs first,
    // so the summary never parses every profile again on each status broadcast.
    private var lastAnyProfile = false
    private var lastProfileForOutput = false
    private var lastOutputKnown = false
    private var lastOutputLabel: String? = null
    private var shownProfile: Profile? = null

    private fun facts(status: EqStatus?) = StatusFacts.facts(
        this, profileStore, status,
        anyProfile = lastAnyProfile,
        profileForOutput = lastProfileForOutput,
        outputKnown = lastOutputKnown,
        outputLabel = lastOutputLabel
    )

    private fun refreshStatus() {
        val status = profileStore.status()
        val facts = facts(status)
        val state = HomeSummary.stateOf(facts)
        val profile = shownProfile
        val on = facts.correctionOn
        btnToggle.showSwitch(on, R.string.correction_on, R.string.correction_off)

        val headline = HomeSummary.headline(facts, profile?.takeUnless { it.manualOnly }?.name)
        textTitle.setTextIfChanged(headline.title)
        textDetail.setTextIfChanged(headline.detail)
        textTitle.setTextColor(
            ContextCompat.getColor(this, if (state == HomeSummary.State.FAULT) R.color.cb_warning else R.color.cb_ink)
        )

        // The A/B switch only means something while a correction can be heard.
        btnAbBypass.text = getString(if (facts.bypass) R.string.ab_hear_corrected else R.string.ab_hear_bypass)
        setShown(btnAbBypass, on && profile != null, fallback = btnToggle)
        setShown(btnMeasureFirst, profile == null, fallback = btnToggle)
        setShown(btnRemeasure, profile != null, fallback = btnMeasureFirst)
        btnRemeasure.text = getString(if (profile?.manualOnly == true) R.string.home_measure_first else R.string.home_measure_again)

        val night = facts.night
        val nightIdle = night != NightMode.Level.OFF && facts.appliedEngine != null &&
            facts.appliedEngine != HomeSummary.DYNAMICS_PROCESSING
        btnNight.showLevel(
            getString(if (nightIdle) R.string.home_night_unavailable else R.string.home_night, night.title),
            night != NightMode.Level.OFF && !nightIdle,
            getString(R.string.home_night_spoken, night.title)
        )

        renderCurve(profile, hearing = state == HomeSummary.State.APPLIED && !facts.bypass)
        findViewById<TextView>(R.id.text_passthrough_warning).visibility = if (mayPassThrough()) View.VISIBLE else View.GONE
    }

    // The title is a live region: setting the same words again would speak them again.
    private fun TextView.setTextIfChanged(value: String) {
        if (text.toString() != value) text = value
    }

    /** Hiding the control that has focus would drop focus to the first view on screen. */
    private fun setShown(view: View, shown: Boolean, fallback: View) {
        val lostFocus = !shown && view.hasFocus()
        view.visibility = if (shown) View.VISIBLE else View.GONE
        if (lostFocus) {
            fallback.visibility = View.VISIBLE
            fallback.requestFocus()
        }
    }

    // A bitstream output silently undoes everything, so Home says it whenever it may apply (1.3.0).
    private fun mayPassThrough() = OutputRoute.mayPassThrough(this, OutputRoute.current(this)?.kind)

    private fun renderCurve(profile: Profile?, hearing: Boolean) {
        val measured = profile?.takeIf { it.curve.size > 1 }
        val manual = profile?.takeIf { it.manualOnly }
        graphHome.visibility = if (measured != null || manual != null) View.VISIBLE else View.GONE
        textKey.visibility = graphHome.visibility
        textEmpty.visibility = if (profile == null) View.VISIBLE else View.GONE
        if (measured != null) {
            val hz = DoubleArray(measured.curve.size) { measured.curve[it].hz }
            val room = DoubleArray(hz.size) { measured.curve[it].measuredDb }
            val expected = DoubleArray(hz.size) {
                room[it] + measured.correctionAt(hz[it]) + ManualEq.responseDb(measured.manualFilters, hz[it])
            }
            val target = measured.targetDb(hz)
            graphHome.setCurves(hz, room, expected, hearing, target)
            textKey.setText(
                when {
                    target == null -> if (hearing) R.string.home_key_on else R.string.home_key_off
                    hearing -> R.string.home_key_on_target
                    else -> R.string.home_key_off_target
                }
            )
        } else if (manual != null) {
            val hz = DspConstants.ISO_CENTRES_HZ.filter { it in DspConstants.F_MIN..DspConstants.F_MAX }.toDoubleArray()
            graphHome.setCurves(hz, null, DoubleArray(hz.size) { ManualEq.responseDb(manual.manualFilters, hz[it]) }, hearing)
            textKey.setText(R.string.home_key_manual)
        }
    }

    /** Everything exact that Home leaves out: engine, effects, bands, the profile and the last message. */
    private fun showDetails(returnFocus: View) {
        if (details?.isShowing == true) return
        val status = profileStore.status()
        val facts = facts(status)
        val summary = HomeSummary.of(facts)
        val content = layoutInflater.inflate(R.layout.dialog_home_details, null)
        content.findViewById<TextView>(R.id.details_summary).text =
            getString(R.string.home_summary_lines, summary.applied, summary.listening)
        content.findViewById<View>(R.id.details_passthrough).visibility = if (mayPassThrough()) View.VISIBLE else View.GONE

        val profile = shownProfile
        val live = if (EqService.running) profileStore.runtimeBands() else emptyList()
        val bands = live.ifEmpty { profile?.let(::previewBands).orEmpty() }
        val bandsTitle = content.findViewById<TextView>(R.id.details_bands_title)
        val bandsView = content.findViewById<BandSlidersView>(R.id.details_bands)
        bandsTitle.setText(if (live.isNotEmpty()) R.string.details_bands_live else R.string.details_bands_preview)
        bandsView.setBands(bands)
        for (view in listOf(bandsTitle, bandsView)) view.visibility = if (bands.isEmpty()) View.GONE else View.VISIBLE

        val profileText = content.findViewById<TextView>(R.id.details_profile)
        profileText.text = profile?.let { android.text.TextUtils.concat(it.name, "\n", describe(it)) }
        profileText.visibility = if (profile == null) View.GONE else View.VISIBLE
        val message = status?.message?.takeIf { facts.correctionOn || status.isError }
        val messageText = content.findViewById<TextView>(R.id.details_status)
        messageText.text = message?.let { getString(R.string.details_last_message, it) }
        messageText.visibility = if (message == null) View.GONE else View.VISIBLE

        details = AlertDialog.Builder(this)
            .setTitle(R.string.details_title)
            .setView(content)
            .setPositiveButton(R.string.details_close, null)
            .setOnDismissListener {
                details = null
                returnFocus.requestFocus()
            }
            .show()
    }

    private fun previewBands(profile: Profile): List<PlatformBand> {
        if (profile.platformBands.isEmpty()) return emptyList()
        val centres = profile.platformBands.map { it.centerHz }
        val gains = BandMapping.gainsDb(profile, centres)
        return centres.mapIndexed { index, hz -> PlatformBand(hz, (gains[index] * 100.0).roundToInt()) }
    }

    private fun describe(profile: Profile): CharSequence {
        val output = profile.outputName ?: profile.outputKind?.let { OutputRoute.label(it) } ?: "any output"
        val bands = profile.manualFilters.size.let { if (it == 1) "1 tone band" else "$it tone bands" }
        if (profile.manualOnly) return "Manual EQ · no room measurement · $bands · $output"
        val targetName = "${tv.corebuilds.eq.dsp.Targets.label(profile.target)} target"
        val rt = profile.rt60Seconds?.let { String.format(Locale.US, "RT60 %.2f s", it) } ?: "RT60 unknown"
        val limit = if (profile.measurementNotes.isNotEmpty()) " · magnitude-only; phase unverified" else ""
        val manual = if (profile.manualFilters.isNotEmpty()) " · $bands" else ""
        return QualityText.prependTo(
            this,
            "$targetName · ${profile.filters.size} filters$manual · $rt · ${profile.micType} · $output$limit",
            QualityText.scoreOf(profile)
        )
    }

    private fun loadActiveProfile() {
        val output = OutputRoute.current(this)
        val profiles = profileStore.getAllProfiles()
        val routed = OutputRoute.pick(
            profiles,
            profileStore.chosenId(),
            output?.kind,
            output?.name
        ).profile
        lastAnyProfile = profiles.isNotEmpty()
        lastProfileForOutput = routed != null
        lastOutputKnown = OutputRoute.isIdentified(output?.kind)
        lastOutputLabel = output?.kind?.let { OutputRoute.label(it) }
        shownProfile = routed?.let { modeStore.effectiveProfile(it, modeStore.currentDecision().mode) }
    }

    private companion object {
        const val REQ_NOTIFY = 7
        const val REQ_INSTALL = 8
    }
}
