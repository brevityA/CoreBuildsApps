package tv.corebuilds.eq.apply

import android.content.Context
import tv.corebuilds.eq.mode.ContentModeStore

/** Whether Core EQ can tell which app is playing; Listening and What this TV supports must agree. */
object PlayingApps {
    /** The developer permission alone misses players on some Android versions, so finding none proves nothing. */
    fun visible(context: Context, modes: ContentModeStore): Boolean = MediaSessionDiscovery.hasAccess(context) ||
        (DumpsysDiscovery.hasGrant(context) && EqService.running && modes.lastActivePackages().isNotEmpty())
}
