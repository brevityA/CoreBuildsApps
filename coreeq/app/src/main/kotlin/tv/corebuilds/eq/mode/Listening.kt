package tv.corebuilds.eq.mode

import android.content.Context
import tv.corebuilds.eq.dsp.PeakingFilter

/**
 * What a person says they are watching: one choice for the two things it sets.
 *
 * [mode] picks which saved Manual EQ sound is used; [type] picks how strong the
 * optional Extra effects are, and whether the stereo speech lift applies
 * ([tv.corebuilds.eq.apply.ToneLayers.presenceScale]). They were two screens
 * until 1.15.0. Room correction is the same for all of them.
 */
enum class Listening(
    val key: String,
    val title: String,
    val examples: String,
    val mode: ContentMode,
    val type: ContentType,
    private val alsoCovers: Set<ContentType> = emptySet()
) {
    MOVIES(
        "movies", "Movies and TV", "Films, series, anime", ContentMode.MOVIE_TV, ContentType.MOVIE,
        setOf(ContentType.TV_SHOW, ContentType.ANIME, ContentType.SITCOM, ContentType.DOCUMENTARY)
    ),
    EVERYDAY("everyday", "Everyday", "A bit of everything", ContentMode.EVERYDAY, ContentType.GENERAL),
    GAMING("gaming", "Gaming", "Consoles, game streaming", ContentMode.GAMING, ContentType.GAMING),
    MUSIC("music", "Music", "Songs and concerts", ContentMode.EVERYDAY, ContentType.MUSIC),
    NEWS("news", "News and talk", "News and podcasts", ContentMode.EVERYDAY, ContentType.NEWS, setOf(ContentType.PODCAST));

    fun covers(other: ContentType): Boolean = other == type || other in alsoCovers

    companion object {
        fun fromKey(key: String?): Listening? = entries.firstOrNull { it.key == key }

        fun of(type: ContentType): Listening = entries.first { it.covers(type) }

        /** The row for what is applied. A chosen Movies or Gaming sound says more than the content type. */
        fun of(mode: ContentMode, type: ContentType): Listening = when (mode) {
            ContentMode.MOVIE_TV -> MOVIES
            ContentMode.GAMING -> GAMING
            ContentMode.EVERYDAY -> of(type)
        }
    }
}

/**
 * The Listening screen's settings, over the two stores that were there before it.
 *
 * Reading never changes anything: whatever was chosen on the two old screens
 * keeps its sound until the person changes it here.
 */
class ListeningSettings(context: Context, private val modes: ContentModeStore = ContentModeStore(context)) {

    private val prefs = context.applicationContext
        .getSharedPreferences(ContentTypePrefs.PREFS_NAME, Context.MODE_PRIVATE)

    private val typeFollowsApp get() = prefs.getBoolean(ContentTypePrefs.KEY_AUTO_SWITCH, true)

    /**
     * On when nothing was chosen by hand; a new install starts here. Off while
     * sounds saved before 1.15.0 for Movies or Gaming still wait to be used for
     * the apps Core EQ knows: starting them is the person's choice.
     */
    val pickForMe: Boolean get() = typeFollowsApp && (modes.automaticSwitching() || modes.neverChosen()) &&
        (modes.usesKnownApps() || !modes.hasSpecialSounds())

    /** The old screens could leave one half following the app and the other fixed. */
    val onlyPartFollowsApp: Boolean get() = !pickForMe && (typeFollowsApp || modes.automaticSwitching())

    /** The content type for [activePackages]: a choice made just now, then the app's, then the fixed one. */
    fun contentType(activePackages: Set<String> = modes.lastActivePackages()): ContentType =
        modes.overrideType()
            ?: if (typeFollowsApp) ContentTypeRegistry.resolve(activePackages, modes.appRuleTypes()) ?: ContentType.GENERAL
            else ContentType.fromKey(prefs.getString(ContentTypePrefs.KEY_MANUAL_TYPE, null))

    fun current(): Listening = Listening.of(modes.currentDecision().mode, contentType())

    fun setPickForMe(on: Boolean) {
        if (on) {
            followApps()
            modes.setStickyManualOverride(false)
        } else {
            // Stay on what is playing now.
            fix(contentType())
            modes.setAutomaticSwitching(false)
        }
    }

    /**
     * Choose [kind]. With Pick for me on it lasts until another app plays;
     * otherwise it stays. A finer type picked on the old screen (Anime) is kept
     * when its own row is chosen again.
     */
    fun choose(kind: Listening) {
        val type = contentType().takeIf(kind::covers) ?: kind.type
        if (pickForMe) {
            followApps()
            modes.selectMode(kind.mode, type = type)
        } else {
            fix(type)
            if (modes.automaticSwitching()) modes.setAutomaticSwitching(false)
            modes.selectMode(kind.mode)
        }
    }

    /** What [packageName] always uses, or null to forget it. */
    fun setAppRule(packageName: String, kind: Listening?) {
        if (kind != null && pickForMe) followApps()
        modes.setAppRule(packageName, kind?.mode, kind?.type)
    }

    fun appRules(): Map<String, Listening> {
        val types = modes.appRuleTypes()
        return modes.appRules().mapValues { (pkg, mode) ->
            // A rule from the old screen has no type: it only chose the mode.
            Listening.of(mode, types[pkg] ?: ContentType.GENERAL)
        }
    }

    private fun followApps() {
        prefs.edit().putBoolean(ContentTypePrefs.KEY_AUTO_SWITCH, true).apply()
        modes.setUseKnownApps(true)
        // Already on: switching it on again would drop a choice made just now.
        if (!modes.automaticSwitching()) modes.setAutomaticSwitching(true)
    }

    /**
     * Save a Manual EQ sound. The first one for Movies or Gaming lets the apps
     * Core EQ knows use it, or the lit row would name a sound that never plays.
     * Nothing else changes: until then those modes had no sound of their own.
     */
    fun saveSound(profileId: String, mode: ContentMode, filters: List<PeakingFilter>) {
        if (mode != ContentMode.EVERYDAY && filters.isNotEmpty() && pickForMe) followApps()
        modes.saveModeFilters(profileId, mode, filters)
    }

    private fun fix(type: ContentType) {
        prefs.edit().putBoolean(ContentTypePrefs.KEY_AUTO_SWITCH, false)
            .putString(ContentTypePrefs.KEY_MANUAL_TYPE, type.key).apply()
    }
}
