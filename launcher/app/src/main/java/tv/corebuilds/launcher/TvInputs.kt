package tv.corebuilds.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager

/** A hardware HDMI input, with the name of the CEC device behind it (an Xbox, say) when it reports one. */
internal data class HdmiInput(val id: String, val label: String, val device: String?, val named: Boolean = false)

/** The TV's HDMI inputs and how to switch to one. Shared by the Inputs shelf and Quick Settings. */
internal object TvInputs {
    const val TV_APP_PACKAGE = "com.mediatek.tv.oneworld.tvcenter"
    const val TV_APP_ACTIVITY = "com.mediatek.tv.oneworld.tvcenter.nav.TurnkeyUiMainActivity"

    @Volatile private var cached: List<HdmiInput>? = null
    @Volatile private var cachedAt = 0L
    private var watching = false

    /** Kept for [CACHE_MS], or until an input or its CEC device comes or goes: Home asks on every render. */
    private const val CACHE_MS = 60_000L

    /** [fresh] reads the TV again: Auto-switch needs the CEC name the moment it arrives. */
    fun hdmi(context: Context, fresh: Boolean = false): List<HdmiInput> {
        val now = android.os.SystemClock.elapsedRealtime()
        if (!fresh) cached?.let { if (now - cachedAt < CACHE_MS) return named(context, it) }
        return named(context, read(context).also { cached = it; cachedAt = now; watch(context) })
    }

    private const val NAMES = "input_names"

    /**
     * A name the user gave an input ("Netflix" for the dongle on HDMI 1, the projector's
     * answer to losing its own Netflix app). The port, and the CEC device if any, move under it.
     */
    fun name(context: Context, id: String): String? =
        context.getSharedPreferences(NAMES, Context.MODE_PRIVATE).getString(id, null)?.takeIf { it.isNotBlank() }

    fun setName(context: Context, id: String, name: String?) {
        val p = context.getSharedPreferences(NAMES, Context.MODE_PRIVATE).edit()
        if (name.isNullOrBlank()) p.remove(id) else p.putString(id, name.trim().take(24))
        p.apply()
    }

    /** The original label ("HDMI 1") of an input that may carry a name of the user's. */
    fun portLabel(input: HdmiInput): String = input.device?.substringBefore(" · ")?.takeIf { input.named } ?: input.label

    /** The CEC device on the input ("Xbox"), whether or not the user named the input. */
    fun cecDevice(input: HdmiInput): String? =
        if (input.named) input.device?.substringAfter(" · ", "")?.takeIf { it.isNotEmpty() } else input.device

    /** The mark of an input with no picture of its own: a controller when a device answers on it. */
    fun icon(input: HdmiInput): Int = if (cecDevice(input) != null) R.drawable.qs_game else R.drawable.qs_input

    private fun named(context: Context, inputs: List<HdmiInput>): List<HdmiInput> = inputs.map { input ->
        val name = name(context, input.id) ?: return@map input
        input.copy(label = name, device = listOfNotNull(input.label, input.device).joinToString(" · "), named = true)
    }

    private fun watch(context: Context) {
        if (watching) return
        val manager = context.applicationContext.getSystemService(TvInputManager::class.java) ?: return
        try {
            manager.registerCallback(object : TvInputManager.TvInputCallback() {
                override fun onInputAdded(inputId: String) { cached = null }
                override fun onInputRemoved(inputId: String) { cached = null }
                override fun onInputUpdated(inputId: String) { cached = null }
                override fun onInputStateChanged(inputId: String, state: Int) { cached = null }
                override fun onTvInputInfoUpdated(inputInfo: TvInputInfo) { cached = null }
            }, android.os.Handler(android.os.Looper.getMainLooper()))
            watching = true
        } catch (_: Exception) { }
    }

    private fun read(context: Context): List<HdmiInput> {
        val manager = context.applicationContext.getSystemService(TvInputManager::class.java) ?: return emptyList()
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
