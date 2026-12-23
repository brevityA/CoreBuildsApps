package tv.corebuilds.launcher

/**
 * Simple: for the people other launchers lose with "too many settings". Chosen in setup (or in
 * Customise), it sets a plain Home — Rows with Favourites, Continue watching and all apps, no
 * feeds, widgets or recent apps — and Customise shows only [ESSENTIALS], with Show all settings
 * under them. Nothing is taken away: Show all settings, Search and Undo still reach everything,
 * and switching Simple off leaves Home as it is.
 */
internal object Simple {
    /** Customise's top-level items Simple keeps, in order. */
    enum class Item { SEARCH, LOOK, BACKGROUND, APPS, INPUTS, REMOTE, SYSTEM }

    val ESSENTIALS: List<Item> = Item.entries

    fun apply(s: HomeSettings): HomeSettings = s.copy(
        simple = true,
        homeLayout = HomeLayout.ROWS,
        showFavourites = true,
        showContinue = true,
        showAllApps = true,
        showRecents = false,
        showChannels = false,
        mediaRows = false,
        showWidgets = false,
    )

    /** Back to every setting. Home stays as Simple left it; Undo or Make it yours change it. */
    fun leave(s: HomeSettings): HomeSettings = s.copy(simple = false)
}
