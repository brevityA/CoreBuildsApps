package tv.corebuilds.eq.ui

import android.app.Activity
import android.content.Intent
import android.view.View
import tv.corebuilds.eq.AdvancedActivity
import tv.corebuilds.eq.CapabilityActivity
import tv.corebuilds.eq.EnhancedAudioSettingsActivity
import tv.corebuilds.eq.ListeningActivity
import tv.corebuilds.eq.MainActivity
import tv.corebuilds.eq.ManualEqActivity
import tv.corebuilds.eq.ProfilesActivity
import tv.corebuilds.eq.R
import tv.corebuilds.eq.SetupActivity
import tv.corebuilds.eq.SupportActivity
import tv.corebuilds.eq.companion.CompanionActivity

/**
 * The rail's clicks (1.12.0), the same on every screen that has one.
 *
 * Each item opens its screen; the item for the screen you are on is marked
 * (activated) and moves focus into the stage instead. Moving sideways from one
 * screen to another closes the one you leave, so Back never walks through every
 * screen you passed on the way. The Home item brings
 * the existing Home forward rather than opening a second one.
 */
object RailNav {

    /** Rail item id to the screen it opens, in rail order. */
    val TARGETS: List<Pair<Int, Class<out Activity>>> = listOf(
        R.id.rail_home to MainActivity::class.java,
        R.id.btn_nav_listening to ListeningActivity::class.java,
        R.id.btn_nav_manual_eq to ManualEqActivity::class.java,
        R.id.btn_nav_extras to EnhancedAudioSettingsActivity::class.java,
        R.id.btn_nav_profiles to ProfilesActivity::class.java,
        R.id.btn_nav_companion to CompanionActivity::class.java,
        R.id.btn_nav_advanced to AdvancedActivity::class.java
    )

    /** Screens under Advanced: its item is the marked one while they are open. */
    private val UNDER_ADVANCED =
        setOf(CapabilityActivity::class.java, SetupActivity::class.java, SupportActivity::class.java)

    /** The rail item marked while [screen] is open; null on a screen the rail does not lead to. */
    fun markedFor(screen: Class<out Activity>): Class<out Activity>? =
        if (screen in UNDER_ADVANCED) AdvancedActivity::class.java
        else TARGETS.firstOrNull { it.second == screen }?.second

    fun attach(activity: Activity) {
        for ((id, target) in TARGETS) {
            val item = activity.findViewById<View>(id) ?: continue
            val current = target == activity.javaClass
            item.isActivated = target == markedFor(activity.javaClass)
            item.setOnClickListener {
                if (current) enterStage(item) else open(activity, target)
            }
        }
    }

    fun open(from: Activity, target: Class<out Activity>) {
        val intent = Intent(from, target)
        if (target == MainActivity::class.java) {
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        from.startActivity(intent)
        if (from !is MainActivity) from.finish()
    }

    private fun enterStage(item: View) {
        var parent = item.parent
        while (parent != null && parent !is RailStageLayout) parent = parent.parent
        (parent as? RailStageLayout)?.enterStage()
    }
}
