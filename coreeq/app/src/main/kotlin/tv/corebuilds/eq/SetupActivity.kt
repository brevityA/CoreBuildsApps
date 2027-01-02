package tv.corebuilds.eq

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.media.AudioManager
import android.media.Spatializer
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.RequiresApi
import tv.corebuilds.eq.apply.DumpsysDiscovery
import tv.corebuilds.eq.apply.MediaSessionDiscovery
import tv.corebuilds.eq.apply.OutputRoute
import tv.corebuilds.eq.apply.SetupGuide
import tv.corebuilds.eq.apply.SpatialStatus
import tv.corebuilds.eq.dsp.DeviceIdentity
import tv.corebuilds.eq.export.ProfileStore
import tv.corebuilds.eq.ui.OverlayPermission

/**
 * Set-up check (1.4.0). Every row is re-read from Android each time the
 * screen resumes, so a permission granted in Settings shows up without a
 * restart. Core EQ cannot run ADB itself, so the commands here are copied
 * for a computer; see [SetupGuide].
 */
class SetupActivity : TvActivity() {

    private lateinit var rows: LinearLayout
    private lateinit var status: TextView
    private var lastSteps: List<SetupGuide.Step> = emptyList()
    private var lastReportDetails: List<String> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setup)
        rows = findViewById(R.id.setup_rows)
        status = findViewById(R.id.text_setup_status)
        // Other screens focus a first control on open; without this the D-pad
        // starts on a row and has nowhere sensible to go.
        findViewById<Button>(R.id.btn_setup_check).apply {
            setOnClickListener { refresh(userAsked = true) }
            focusOnOpen(this)
        }
        findViewById<Button>(R.id.btn_setup_copy_report).setOnClickListener {
            copy(SetupGuide.report(lastSteps, lastReportDetails), getString(R.string.setup_report_copied))
        }
        findViewById<Button>(R.id.btn_setup_done).setOnClickListener { finish() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh(userAsked: Boolean = false) {
        // Rows are rebuilt on every resume. Removing a focused row drops focus
        // with it, so remember whether focus was in the list and give it back.
        val focusWasInRows = rows.findFocus() != null
        val previous = lastSteps.map { it.state }
        val output = OutputRoute.current(this)
        val detection = DeviceIdentity.detect(
            Build.MANUFACTURER,
            output?.kind,
            output?.name,
            OutputRoute.connectedNames(this, output?.kind)
        )
        val store = ProfileStore(this)
        val picked = OutputRoute.pick(
            store.getAllProfiles(),
            store.chosenId(),
            output?.kind,
            output?.name
        )
        val measured = picked.profile != null
        lastReportDetails = buildList {
            add("TV: ${DeviceName.current()}")
            add("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            val version = packageManager.getPackageInfo(packageName, 0)
            add("Core EQ: ${version.versionName} (${version.longVersionCode})")
            val outputSummary = output?.let {
                val label = OutputRoute.label(it.kind)
                val name = it.name.trim().takeIf { value -> value.isNotEmpty() && value != label }
                "Android route indication: $label${name?.let { value -> ": $value" }.orEmpty()} (${OutputRoute.evidenceDescription(it.evidence)})"
            } ?: "Current output: not named"
            add(outputSummary)
            picked.profile?.let { profile ->
                add("Matched profile: ${profile.name}")
                profile.captureInfo?.summary()?.let { add(it) }
            }
        }
        lastSteps = SetupGuide.steps(
            dumpGranted = DumpsysDiscovery.hasGrant(this),
            overlayAllowed = OverlayPermission.allowed(this),
            outputKind = output?.kind,
            outputName = output?.name,
            hardware = detection.hardware,
            detection = detection,
            measured = measured,
            passthroughRisk = OutputRoute.mayPassThrough(this, output?.kind),
            spatialDetail = spatialDetail(),
            mediaSessionAccessGranted = MediaSessionDiscovery.hasAccess(this)
        )
        rows.removeAllViews()
        for ((index, step) in lastSteps.withIndex()) {
            if (step.computer && lastSteps.getOrNull(index - 1)?.computer != true) rows.addView(computerHeading())
            rows.addView(rowFor(step))
        }
        if (focusWasInRows) findViewById<Button>(R.id.btn_setup_check).requestFocus()
        val needed = lastSteps.count { it.state == SetupGuide.State.NEEDED }
        val summary = if (needed == 0) {
            getString(R.string.setup_status_ready)
        } else {
            resources.getQuantityString(R.plurals.setup_status_needed, needed, needed)
        }
        // "Check again" used to rebuild identical rows and say nothing, so a press
        // looked like a dead button whenever nothing had changed. It now says when
        // it checked and whether anything moved.
        status.text = if (userAsked) {
            val changed = previous.zip(lastSteps.map { it.state }).count { (a, b) -> a != b } +
                kotlin.math.abs(previous.size - lastSteps.size)
            val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
            val outcome = if (changed == 0) getString(R.string.setup_checked_nothing_changed)
            else resources.getQuantityString(R.plurals.setup_checked_changed, changed, changed)
            "$summary ${getString(R.string.setup_checked_at, time, outcome)}"
        } else {
            summary
        }
    }

    /** Read-only: Android 12L and later report the spatializer state; older versions get a plain note. */
    private fun spatialDetail(): String {
        // The version check is written against Build.VERSION.SDK_INT here, in the
        // same method as the call, so lint's NewApi check can see the guard.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S_V2) {
            return SpatialStatus.detail(Build.VERSION.SDK_INT, null, null, null)
        }
        return readSpatializer(Build.VERSION.SDK_INT)
    }

    @RequiresApi(Build.VERSION_CODES.S_V2)
    private fun readSpatializer(sdk: Int): String {
        val spatializer = getSystemService(AudioManager::class.java)?.spatializer
            ?: return SpatialStatus.detail(sdk, false, null, null)
        return SpatialStatus.detail(
            sdk,
            supported = spatializer.immersiveAudioLevel != Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_NONE,
            enabled = spatializer.isEnabled,
            available = spatializer.isAvailable
        )
    }

    private fun computerHeading(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(12), 0, dp(8))
        addView(line(getString(R.string.setup_computer_heading), bold = true))
        addView(line(getString(R.string.setup_computer_sub), bold = false))
    }

    private fun rowFor(step: SetupGuide.Step): LinearLayout {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // A section: its buttons take focus, or the row itself when it has none.
            setBackgroundResource(R.drawable.bg_section)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val tag = when (step.state) {
            SetupGuide.State.DONE -> getString(R.string.setup_tag_done)
            SetupGuide.State.NEEDED -> getString(R.string.setup_tag_needed)
            SetupGuide.State.INFO -> null
        }
        column.addView(line(listOfNotNull(tag, step.title).joinToString(" · "), bold = true))
        column.addView(line(step.detail, bold = false))
        step.command?.let { column.addView(line(it, bold = false, mono = true)) }

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
        }
        step.command?.let { command ->
            actions.addView(button(getString(R.string.setup_copy_command)) {
                copy(command, getString(R.string.setup_command_copied))
            })
        }
        if (step.id == "adb-basics") {
            actions.addView(button(getString(R.string.setup_open_platform_tools)) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SetupGuide.PLATFORM_TOOLS_URL)))
                } catch (_: ActivityNotFoundException) {
                    status.text = getString(R.string.setup_no_browser)
                }
            })
        }
        if (step.id == "overlay" && step.state == SetupGuide.State.NEEDED) {
            // Inside apply(), `this` is the row, not the Activity: name it.
            actions.addView(button(getString(R.string.setup_open_overlay)) {
                if (!OverlayPermission.open(this@SetupActivity)) {
                    status.text = getString(R.string.setup_no_overlay_screen)
                }
            })
        }
        if (actions.childCount > 0) {
            column.addView(actions)
        } else {
            // Without this the remote cannot scroll to a row that has nothing to press.
            column.isFocusable = true
            column.setBackgroundResource(R.drawable.bg_section_focusable)
            column.setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        return column
    }

    private fun line(value: String, bold: Boolean, mono: Boolean = false): TextView = TextView(this).apply {
        text = value
        setTextColor(getColor(if (bold) R.color.cb_ink else R.color.cb_slate))
        textSize = if (mono) 13f else 14f
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        if (mono) typeface = android.graphics.Typeface.MONOSPACE
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(2) }
    }

    private fun button(label: String, onClick: () -> Unit): Button = Button(this).apply {
        this.text = label
        isAllCaps = false
        gravity = Gravity.CENTER
        // The theme's button style makes this a pill; the compact height keeps
        // a row with two actions from towering over its text.
        minHeight = dp(40)
        textSize = 14f
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8); marginEnd = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun copy(value: String, message: String) {
        val clipboard = getSystemService(ClipboardManager::class.java)
        if (clipboard == null) {
            status.text = getString(R.string.setup_no_clipboard)
            return
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("Core EQ", value))
        status.text = message
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
