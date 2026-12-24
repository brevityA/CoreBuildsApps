package tv.corebuilds.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo

/** One launchable activity per installed package, preferring its TV entry point. */
internal data class LaunchableApp(
    val packageName: String,
    val activityName: String,
    val label: String,
    val tvOptimized: Boolean,
    val lastUpdateTime: Long,
    val art: CardArt,
    /** The user's artwork choice for this app, as stored; empty for none. */
    val artKey: String = "",
    /** One of the TV's own tools (its updater, keystone, a vendor app), which Home hides by default. */
    val utility: Boolean = false,
    /** Where [LauncherAppCatalog] keeps this card's art: kept with the home cache so a cold start reuses it. */
    val artCacheKey: String = "",
) {
    /** Changes whenever what the card shows could change: a new label, entry point, update or art. */
    // The art cache key carries the art spec (card size, corners, icons only), so new art redraws the card.
    val renderKey: String get() = "$packageName/$activityName:$label:$tvOptimized:$lastUpdateTime:${art.source}:$artKey:${artCacheKey.hashCode()}"
}

/**
 * The TV maker's own tools: preinstalled, and nothing you would open from
 * Home (the system updater, keystone correction, factory and diagnostics
 * apps, a chip vendor's utilities). Preinstalled streaming apps (Netflix,
 * Prime Video, YouTube Music, Play Store) are system apps too, and stay.
 */
internal object SystemApps {
    private val TOOL = Regex(
        "updat|upgrad|\\bota\\b|fota|factory|diagnos|trapezoid|keystone|bugreport|feedback|setupwizard|logger|\\btest|\\bdemo|user ?manual|remote ?service",
        RegexOption.IGNORE_CASE,
    )
    /** Chip and panel makers' packages: tools, never streaming apps. */
    private val VENDORS = listOf(
        "com.mediatek.", "com.xgimi.", "com.amlogic.", "com.droidlogic.", "com.realtek.", "com.hisilicon.",
        "com.rockchip.", "com.mstar.", "com.tcl.", "com.hisense.", "com.skyworth.", "com.changhong.",
    )
    /** Kept whatever the rules say: you do want to reach the TV's settings. */
    private val KEEP = setOf("com.android.tv.settings", "com.google.android.tv.settings")

    fun isUtility(packageName: String, label: String, flags: Int): Boolean {
        val system = flags and (android.content.pm.ApplicationInfo.FLAG_SYSTEM or android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        if (!system || packageName in KEEP) return false
        return TOOL.containsMatchIn(packageName) || TOOL.containsMatchIn(label) || VENDORS.any { packageName.startsWith(it) }
    }
}

internal object LauncherAppCatalog {
    /**
     * Card art keyed by app version and [ArtSpec], so a refresh on every return
     * to Home re-renders only apps that changed. Pruned to the apps still installed.
     */
    private val artCache = HashMap<String, CardArt>()

    fun load(context: Context, spec: ArtSpec, pack: IconPack?, custom: Map<String, CustomArt> = emptyMap(), names: Map<String, String> = emptyMap()): List<LaunchableApp> {
        val pm = context.packageManager
        val chosen = linkedMapOf<String, Pair<ResolveInfo, Boolean>>()
        val queries = listOf(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) to true,
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER) to false,
        )
        for ((intent, tvOptimized) in queries) {
            for (resolved in pm.queryActivities(intent)) {
                val activity = resolved.activityInfo ?: continue
                val packageName = activity.packageName
                if (packageName == context.packageName) continue
                // An entry guarded by a permission this launcher does not hold
                // throws SecurityException on launch. Skip it, so the package's
                // other launchable entry (often its LAUNCHER one) is kept instead
                // of a card that can only show the "not allowed" toast.
                if (!canStart(pm, context.packageName, activity.permission)) continue
                val previous = chosen[packageName]
                // A package can expose both mobile and TV activities. Keep the
                // TV-specific one; otherwise keep the first launchable entry.
                if (previous == null || (tvOptimized && !previous.second)) chosen[packageName] = resolved to tvOptimized
            }
        }

        val liveKeys = HashSet<String>()
        val apps = chosen.map { (packageName, entry) ->
            val (resolved, tvOptimized) = entry
            val activity = resolved.activityInfo
            val label = resolved.loadLabel(pm)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: activity.name.substringAfterLast('.')
            val updated = packageLastUpdateTime(pm, packageName)
            val pick = custom[packageName]
            val cacheKey = "$packageName/${activity.name}:$updated:$tvOptimized:${spec}:${pack?.packageName}:${pick?.stored()}"
            liveKeys += cacheKey
            val art = synchronized(artCache) { artCache[cacheKey] } ?: run {
                // The user's pick for this app wins; if its pack or file is gone, the app falls back.
                val customDrawable = pick?.let { CustomArtStore.load(context, it) }
                CardArtFactory.create(
                    spec = spec,
                    packArt = customDrawable ?: pack?.drawableFor(packageName, activity.name),
                    packSource = if (customDrawable != null) ArtSource.CUSTOM else ArtSource.PACK,
                    // TV apps publish a 16:9 banner; it fills the card. Others show their icon.
                    appBanner = { if (tvOptimized) loadSafely { activity.loadBanner(pm) } else null },
                    appIcon = { sharper(pm, resolved, loadSafely { resolved.loadIcon(pm) }, spec.iconSize) ?: pm.defaultActivityIcon },
                )
            }.also { synchronized(artCache) { artCache[cacheKey] = it } }
            // A name the user gave the app shows everywhere (card, search, A-Z); its own name still decides what is a TV tool.
            LaunchableApp(packageName, activity.name, names[packageName] ?: label, tvOptimized, updated, art, pick?.stored().orEmpty(),
                utility = SystemApps.isUtility(packageName, label, activity.applicationInfo?.flags ?: 0), artCacheKey = cacheKey)
        }
        synchronized(artCache) { artCache.keys.retainAll(liveKeys) }
        // Gemini and the screensaver as cards of their own, where the TV has them (Shortcuts).
        val shortcuts = try { Shortcuts.cards(context, spec, custom, names) } catch (_: RuntimeException) { emptyList() }
        return (apps + shortcuts).sortedWith(
            compareBy<LaunchableApp, String>(String.CASE_INSENSITIVE_ORDER) { it.label }.thenBy { it.packageName },
        )
    }

    /**
     * Art read back from the home cache, so the first scan after a cold start
     * redraws nothing it already has: an app keeps its cached art while its
     * version, entry point, art settings and pick are the same (all in the key).
     */
    fun seed(apps: List<LaunchableApp>) = synchronized(artCache) {
        for (app in apps) if (app.artCacheKey.isNotEmpty()) artCache.putIfAbsent(app.artCacheKey, app.art)
    }

    internal fun seeded(key: String): CardArt? = synchronized(artCache) { artCache[key] }

    /**
     * [icon], or the app's larger copy of it when it is a picture smaller than it will be drawn:
     * Android hands a 1080p TV the 96 px version even where the app ships a 192 px one.
     */
    private fun sharper(pm: PackageManager, resolved: ResolveInfo, icon: android.graphics.drawable.Drawable?, size: Int): android.graphics.drawable.Drawable? {
        if (icon !is android.graphics.drawable.BitmapDrawable || icon.intrinsicWidth >= size) return icon
        return try {
            val id = resolved.iconResource
            if (id == 0) icon else pm.getResourcesForApplication(resolved.activityInfo.applicationInfo)
                .getDrawableForDensity(id, android.util.DisplayMetrics.DENSITY_XXHIGH, null) ?: icon
        } catch (_: PackageManager.NameNotFoundException) {
            icon
        } catch (_: RuntimeException) {
            icon
        }
    }

    private inline fun <T> loadSafely(block: () -> T?): T? = try {
        block()
    } catch (_: RuntimeException) {
        null
    }

    /** True when [ownPackage] may start an activity guarded by [permission] (null means unguarded). */
    internal fun canStart(pm: PackageManager, ownPackage: String, permission: String?): Boolean =
        permission.isNullOrEmpty() || pm.checkPermission(permission, ownPackage) == PackageManager.PERMISSION_GRANTED

    private fun packageLastUpdateTime(pm: PackageManager, packageName: String): Long =
        pm.packageInfoOrNull(packageName)?.lastUpdateTime ?: 0L
}
