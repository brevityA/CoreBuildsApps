package tv.corebuilds.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager

/** A hardware HDMI input, with the name of the CEC device behind it (an Xbox, say) when it reports one. */
internal data class HdmiInput(val id: String, val label: String, val device: String?)

/** The TV's HDMI inputs and how to switch to one. Shared by the Inputs shelf and Quick Settings. */
internal object TvInputs {
    const val TV_APP_PACKAGE = "com.mediatek.tv.oneworld.tvcenter"
    const val TV_APP_ACTIVITY = "com.mediatek.tv.oneworld.tvcenter.nav.TurnkeyUiMainActivity"

    fun hdmi(context: Context): List<HdmiInput> {
        val manager = context.getSystemService(TvInputManager::class.java) ?: return emptyList()
        val all = try { manager.tvInputList } catch (_: Exception) { return emptyList() }
        return all.filter { it.type == TvInputInfo.TYPE_HDMI && it.parentId == null && !it.isHidden(context) }
            .map { info ->
                val child = all.firstOrNull { it.parentId == info.id }
                HdmiInput(
                    id = info.id,
                    label = (info.loadCustomLabel(context) ?: info.loadLabel(context)).toString(),
                    device = child?.let { (it.loadCustomLabel(context) ?: it.loadLabel(context)).toString() }
                        ?.takeIf { it.isNotBlank() },
                )
            }
            .sortedBy { it.label }
    }

    /** The intent that switches to [id]: the MediaTek TV app when present, else whatever handles passthrough. */
    fun intent(context: Context, id: String): Intent {
        val uri = TvContract.buildChannelUriForPassthroughInput(id)
        val explicit = Intent(Intent.ACTION_VIEW, uri).setComponent(ComponentName(TV_APP_PACKAGE, TV_APP_ACTIVITY))
        val resolves = context.packageManager.queryActivities(explicit).isNotEmpty()
        return (if (resolves) explicit else Intent(Intent.ACTION_VIEW, uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
