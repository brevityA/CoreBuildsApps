package tv.corebuilds.eq

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ResolveInfo
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import tv.corebuilds.eq.apply.DumpsysDiscovery
import tv.corebuilds.eq.apply.EqService
import tv.corebuilds.eq.apply.MediaSessionDiscovery
import tv.corebuilds.eq.export.ProfileStore
import tv.corebuilds.eq.mode.ContentModeStore
import tv.corebuilds.eq.mode.ContentTypeRegistry
import tv.corebuilds.eq.mode.Listening
import tv.corebuilds.eq.mode.ListeningSettings
import tv.corebuilds.eq.ui.showSwitch

/** What are you watching? One list for what used to be Listening mode and Content type. */
class ListeningActivity : TvActivity() {

    private lateinit var modeStore: ContentModeStore
    private lateinit var listening: ListeningSettings
    private lateinit var btnPick: Button
    private lateinit var btnApps: Button
    private lateinit var btnAccess: Button
    private lateinit var textWhy: TextView
    private var statusReceiverRegistered = false

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = render()
    }

    private data class AppChoice(val packageName: String, val label: String)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_listening)
        modeStore = ContentModeStore(this)
        listening = ListeningSettings(this, modeStore)
        btnPick = findViewById(R.id.btn_listening_pick)
        btnApps = findViewById(R.id.btn_listening_apps)
        btnAccess = findViewById(R.id.btn_listening_access)
        textWhy = findViewById(R.id.text_listening_why)

        btnPick.setOnClickListener {
            listening.setPickForMe(!listening.pickForMe)
            changed()
        }
        for ((kind, id) in ROWS) {
            findViewById<View>(id).setOnClickListener {
                listening.choose(kind)
                changed()
            }
        }
        btnApps.setOnClickListener { showAppPicker() }
        btnAccess.setOnClickListener { openPlayingAppAccess() }
        render()
        focusOnOpen(if (listening.pickForMe) btnPick else findViewById<View>(ROWS.getValue(listening.current())))
    }

    override fun onResume() {
        super.onResume()
        if (!statusReceiverRegistered) {
            ContextCompat.registerReceiver(
                this, statusReceiver, IntentFilter(EqService.ACTION_STATUS_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED
            )
            statusReceiverRegistered = true
        }
        if (EqService.running) EqService.send(this, EqService.ACTION_REFRESH_DISCOVERY)
        render()
    }

    override fun onPause() {
        if (statusReceiverRegistered) {
            unregisterReceiver(statusReceiver)
            statusReceiverRegistered = false
        }
        super.onPause()
    }

    private fun changed() {
        if (EqService.running) EqService.send(this, EqService.ACTION_RELOAD_PREFS)
        render()
    }

    private fun render() {
        val picking = listening.pickForMe
        val current = listening.current()
        btnPick.showSwitch(picking, R.string.listening_pick_on, R.string.listening_pick_off)
        for ((kind, id) in ROWS) {
            findViewById<View>(id).apply {
                isActivated = kind == current
                contentDescription = getString(
                    if (kind == current) R.string.listening_row_on else R.string.listening_row_off, kind.title, kind.examples
                )
            }
        }
        textWhy.text = why(current)
        val seesApps = canSeeApps()
        btnApps.isVisible = picking || modeStore.automaticSwitching()
        val offerAccess = (picking || listening.onlyPartFollowsApp) && !seesApps
        // Back from the TV's screen with access given: the button goes, focus must not go with it.
        if (!offerAccess && btnAccess.isFocused) btnPick.requestFocus()
        btnAccess.isVisible = offerAccess
    }

    /** The developer permission alone misses players on some Android versions, so finding none proves nothing. */
    private fun canSeeApps() = MediaSessionDiscovery.hasAccess(this) ||
        (DumpsysDiscovery.hasGrant(this) && (!EqService.running || modeStore.lastActivePackages().isNotEmpty()))

    /** One or two plain sentences: what is lit, and why. */
    private fun why(current: Listening): String {
        if (!listening.pickForMe) {
            return getString(if (listening.onlyPartFollowsApp) R.string.listening_why_part else R.string.listening_why_fixed)
        }
        modeStore.currentOverride()?.let { chosen ->
            return getString(
                if (chosen.sticky) R.string.listening_why_chosen_sticky else R.string.listening_why_chosen, current.title
            )
        }
        if (!ProfileStore(this).correctionEnabled) return getString(R.string.listening_why_off)
        if (!canSeeApps()) return getString(R.string.listening_why_no_access)
        val playing = if (EqService.running) modeStore.lastActivePackages() else emptySet()
        val decision = modeStore.currentDecision()
        return when {
            playing.isEmpty() && !decision.hasUnidentifiedPlayer -> getString(R.string.listening_why_idle)
            playing.isEmpty() -> getString(R.string.listening_why_hidden_app)
            playing.size > 1 || decision.hasUnidentifiedPlayer -> getString(R.string.listening_why_several, current.title)
            else -> {
                val app = appLabel(playing.single())
                val known = playing.single() in modeStore.appRules() ||
                    ContentTypeRegistry.lookup(playing.single()) != null
                getString(if (known) R.string.listening_why_app else R.string.listening_why_unknown_app, app, current.title)
            }
        }
    }

    private fun openPlayingAppAccess() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (_: Exception) {
            Toast.makeText(this, R.string.listening_access_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    private fun showAppPicker() {
        val apps = launchableApps()
        if (apps.isEmpty()) {
            Toast.makeText(this, R.string.listening_apps_empty, Toast.LENGTH_LONG).show()
            return
        }
        val rules = listening.appRules()
        val labels = apps.map { app -> app.label + rules[app.packageName]?.let { " · ${it.title}" }.orEmpty() }
        AlertDialog.Builder(this)
            .setTitle(R.string.listening_apps)
            .setItems(labels.toTypedArray()) { dialog, index ->
                dialog.dismiss()
                showRulePicker(apps[index], rules[apps[index].packageName])
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showRulePicker(app: AppChoice, existing: Listening?) {
        val labels = Listening.entries.map { it.title } +
            listOfNotNull(existing?.let { getString(R.string.listening_rule_remove) })
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.listening_rule_title, app.label))
            .setItems(labels.toTypedArray()) { _, index ->
                listening.setAppRule(app.packageName, Listening.entries.getOrNull(index))
                changed()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun launchableApps(): List<AppChoice> {
        val discovered = linkedMapOf<String, String>()
        val categories = listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
        for (category in categories) {
            val query = Intent(Intent.ACTION_MAIN).addCategory(category)
            val resolved: List<ResolveInfo> = try {
                @Suppress("DEPRECATION")
                packageManager.queryIntentActivities(query, 0)
            } catch (_: Exception) {
                emptyList()
            }
            for (item in resolved) {
                val pkg = item.activityInfo?.packageName ?: continue
                if (pkg == packageName) continue
                val label = try {
                    item.loadLabel(packageManager).toString().trim().ifEmpty { pkg }
                } catch (_: Exception) {
                    pkg
                }
                discovered[pkg] = label
            }
        }
        // DUMP-discovered players may lack a TV launcher activity.
        val recentPlayers = if (EqService.running) modeStore.lastActivePackages() else emptySet()
        for (pkg in recentPlayers) {
            if (pkg == packageName || pkg in discovered) continue
            discovered[pkg] = appLabel(pkg)
        }
        for (pkg in modeStore.appRules().keys) {
            if (pkg !in discovered) discovered[pkg] = appLabel(pkg)
        }
        return discovered.map { (pkg, label) -> AppChoice(pkg, label) }
            .sortedWith(compareBy<AppChoice, String>(String.CASE_INSENSITIVE_ORDER) { it.label }.thenBy { it.packageName })
    }

    private fun appLabel(pkg: String): String = try {
        @Suppress("DEPRECATION")
        val info = packageManager.getApplicationInfo(pkg, 0)
        packageManager.getApplicationLabel(info).toString()
    } catch (_: Exception) {
        pkg
    }

    private companion object {
        val ROWS = mapOf(
            Listening.MOVIES to R.id.row_listening_movies,
            Listening.EVERYDAY to R.id.row_listening_everyday,
            Listening.GAMING to R.id.row_listening_gaming,
            Listening.MUSIC to R.id.row_listening_music,
            Listening.NEWS to R.id.row_listening_news
        )
    }
}
