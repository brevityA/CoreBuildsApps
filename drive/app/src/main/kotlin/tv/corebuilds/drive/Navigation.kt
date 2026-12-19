package tv.corebuilds.drive

import java.net.URLEncoder

/** The maps apps Core Drive hands a destination to. [ANY] lets Android ask (any app that takes `geo:`). */
enum class MapsApp(val packageName: String?) {
    GOOGLE("com.google.android.apps.maps"),
    WAZE("com.waze"),
    OSMAND("net.osmand"),
    OSMAND_PLUS("net.osmand.plus"),
    ANY(null),
}

/** What to open: a URI string, in a given package or (null) whichever app takes it. */
data class NavTarget(val uri: String, val packageName: String?)

/**
 * Turn-by-turn links for each maps app. Kept to strings (no android.net.Uri) so they are
 * checked on the JVM. Each app's own scheme starts navigation; the others only search.
 */
object Navigation {
    private fun enc(text: String) = URLEncoder.encode(text.trim(), "UTF-8").replace("+", "%20")

    /** Start navigating to [destination] (an address or "lat,lng") in [app]. */
    fun to(app: MapsApp, destination: String): NavTarget = when (app) {
        // Google Maps' own scheme goes straight into driving directions.
        MapsApp.GOOGLE -> NavTarget("google.navigation:q=${enc(destination)}&mode=d", app.packageName)
        // Waze's documented deep link; navigate=yes starts the route.
        MapsApp.WAZE -> NavTarget("https://waze.com/ul?q=${enc(destination)}&navigate=yes", app.packageName)
        // OsmAnd takes geo: queries; it opens the search result to start from.
        MapsApp.OSMAND, MapsApp.OSMAND_PLUS -> NavTarget("geo:0,0?q=${enc(destination)}", app.packageName)
        MapsApp.ANY -> NavTarget("geo:0,0?q=${enc(destination)}", null)
    }

    /** Search near here ("petrol station", "coffee"): every maps app takes a geo: query. Waze searches too. */
    fun search(app: MapsApp, what: String): NavTarget = when (app) {
        MapsApp.WAZE -> NavTarget("https://waze.com/ul?q=${enc(what)}", app.packageName)
        else -> NavTarget("geo:0,0?q=${enc(what)}", app.packageName)
    }

    /** The first of [preferred] then the others that is installed; ANY when none is. */
    fun pick(preferred: MapsApp, installed: Set<String>): MapsApp {
        if (preferred != MapsApp.ANY && preferred.packageName in installed) return preferred
        return MapsApp.entries.firstOrNull { it.packageName != null && it.packageName in installed } ?: MapsApp.ANY
    }
}
