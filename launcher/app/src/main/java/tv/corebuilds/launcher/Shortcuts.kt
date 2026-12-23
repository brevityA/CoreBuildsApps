package tv.corebuilds.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent

/**
 * Google TV's own features, kept within reach once Core is Home: for now the voice assistant
 * (Gemini or Google Assistant, katniss underneath). Each is a card like an app's, under a
 * reserved name ([PREFIX]), so favourites, rows, folders, hiding, profiles and Undo carry it with
 * no new storage, and a version without it drops it like an uninstalled app. A shortcut only
 * exists where the TV can open it.
 *
 * Found the way Core's voice search already opens the microphone (web search, then the
 * voice-assist action). VOICE_COMMAND and ASSIST are left out on purpose: on the Google TV
 * emulator they resolve to Tasker and to Android's chooser, not to the assistant. The screensaver
 * stays out too: Android's Somnambulator started nothing on either emulator, even from the shell.
 */
internal object Shortcuts {
    const val PREFIX = "core.shortcut."
    private const val KATNISS = "com.google.android.katniss"
    internal val VOICE_ACTIONS = listOf(RecognizerIntent.ACTION_WEB_SEARCH, "android.intent.action.VOICE_ASSIST")

    enum class Kind(val id: String) { ASSISTANT("assistant") }

    fun isShortcut(packageName: String) = packageName.startsWith(PREFIX)
    fun packageOf(kind: Kind) = PREFIX + kind.id
    fun kindOf(packageName: String): Kind? = Kind.entries.firstOrNull { packageOf(it) == packageName }

    /** The app that answers the voice actions and the action it answers, or null where there is none. */
    fun assistant(pm: PackageManager): Pair<String, String>? = VOICE_ACTIONS.firstNotNullOfOrNull { action ->
        try {
            pm.resolveActivity(Intent(action), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
                ?.takeIf { it != "android" }?.let { it to action }
        } catch (_: RuntimeException) { null }
    }

    fun available(context: Context): List<Kind> =
        if (assistant(context.packageManager) != null) listOf(Kind.ASSISTANT) else emptyList()

    fun intent(context: Context, kind: Kind): Intent? = when (kind) {
        Kind.ASSISTANT -> assistant(context.packageManager)?.let { (pkg, action) -> Intent(action).setPackage(pkg) }
    }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun label(context: Context, kind: Kind): String = when (kind) {
        Kind.ASSISTANT -> {
            val pkg = assistant(context.packageManager)?.first
            if (pkg == null || pkg == KATNISS) context.getString(R.string.shortcut_gemini)
            else try {
                context.packageManager.getApplicationInfo(pkg, 0).loadLabel(context.packageManager).toString()
            } catch (_: Exception) { context.getString(R.string.shortcut_gemini) }
        }
    }

    fun icon(kind: Kind): Int = when (kind) {
        Kind.ASSISTANT -> R.drawable.shortcut_assistant
    }

    /** Drawn art by card spec and pick, so a return to Home redraws nothing that is unchanged. */
    private val artCache = HashMap<String, CardArt>()

    /** The cards for the catalog: one per shortcut this TV can open. */
    fun cards(context: Context, spec: ArtSpec, custom: Map<String, CustomArt>, names: Map<String, String>): List<LaunchableApp> =
        available(context).map { kind ->
            val pkg = packageOf(kind)
            val label = label(context, kind)
            val pick = custom[pkg]
            val key = "$pkg:$spec:${pick?.stored()}"
            val art = synchronized(artCache) { artCache[key] } ?: CardArtFactory.create(
                spec = spec,
                packArt = pick?.let { CustomArtStore.load(context, it) },
                packSource = ArtSource.CUSTOM,
                appBanner = { null },
                appIcon = { context.getDrawable(icon(kind)) ?: context.packageManager.defaultActivityIcon },
            ).also { drawn -> synchronized(artCache) { artCache.keys.removeAll { it.startsWith("$pkg:") }; artCache[key] = drawn } }
            LaunchableApp(pkg, kind.id, names[pkg] ?: label, tvOptimized = true, lastUpdateTime = 0L, art = art,
                artKey = pick?.stored().orEmpty(), artCacheKey = "")
        }
}
