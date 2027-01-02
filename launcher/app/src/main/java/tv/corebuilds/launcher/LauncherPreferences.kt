package tv.corebuilds.launcher

import android.content.Context
import android.content.SharedPreferences

/** Where the card art comes from: the app's own art, or an installed icon pack. */
internal sealed class ArtworkChoice {
    /** Not chosen yet: Core Builds banners when that pack is installed, else app art. */
    object Automatic : ArtworkChoice()
    object AppArtwork : ArtworkChoice()
    data class IconPack(val packageName: String) : ArtworkChoice()

    fun stored(): String = when (this) {
        Automatic -> ""
        AppArtwork -> APP
        is IconPack -> packageName
    }

    companion object {
        private const val APP = "app"
        fun parse(value: String?): ArtworkChoice = when {
            value.isNullOrEmpty() -> Automatic
            value == APP -> AppArtwork
            else -> IconPack(value)
        }
    }
}

internal enum class Backdrop { FOCUSED_APP, WALLPAPER, CORE_BUILDS, VOID, MOTION, LIVE }

/** Space between shelves. */
internal enum class RowSpacing(val dp: Int) { TIGHT(0), STANDARD(6), ROOMY(20) }

/** Where the rows sit: under the headline (at the Rows start position), from the top bar down, or locked to the bottom edge. */
/** Where the rows sit. Split: the first row (Continue watching when it shows) under the top bar, the rest at the bottom, the wallpaper open between. */
internal enum class RowsPlace { HEADLINE, FILL, BOTTOM, SPLIT }

/** Behind the all-apps grid: nothing, frosted glass, or a clear pane with only a faint tint and an edge. */
internal enum class GridPanel { NONE, GLASS, CLEAR }

/** How a row with room to spare lines up, and the headline with it. */
internal enum class RowsAlign { LEFT, CENTRE, RIGHT }

/** How the page follows focus: the focused row snaps to one line, or the page glides only as far as it must. */
internal enum class ScrollMode { SNAP, GLIDE }

/** What the rows above the focused one do while still on screen. */
internal enum class RowsAbove { SHOW, DIM, HIDE }

/** How long the fade is where rows leave the screen. */
internal enum class EdgeFade(val dp: Int) { OFF(0), SOFT(24), LONG(72) }

/** How much the scrim darkens the background, as an alpha over black. */
internal enum class Dim(val scrimAlpha: Int) { LIGHT(90), MEDIUM(140), STRONG(196) }

/** What sits behind an icon card's icon: the tinted plate, frosted glass, or nothing (the wallpaper shows). */
internal enum class IconPlate { SOLID, GLASS, NONE, LOGO }

/** A card size of your own, in percent of Standard; 0 is none, and one of [CardSize] applies. */
internal object CardScale {
    const val MIN = 70
    const val MAX = 180
    const val STEP = 5
    /** Art is made no wider than Large's: apps' own TV banners are 320 px wide, and 41 apps' art at 180% would take 29 MB. */
    const val ART_MAX = 130
    /** Full art cards are 2.5 to a screen already: past this one alone is taller than the rows' space. */
    const val FULL_MAX = 130

    fun valid(v: Int?): Int = if (v == null || v <= 0) 0 else v.coerceIn(MIN, MAX)

    fun step(now: Int, direction: Int): Int = (now + direction * STEP).coerceIn(MIN, MAX)

    fun gapDp(scale: Int): Int = if (scale <= 85) 16 else 20
}

/** [tileScale]: the same choice for the app tiles of Control Room and Now Line, against Standard. */
internal enum class CardSize(val perRow: Int, val tileScale: Float) { COMPACT(6, 0.8f), STANDARD(5, 1f), LARGE(4, 1.3f) }

/** How a row of apps is ordered (Projectivy's per-category sort, Google TV's recent or custom). */
internal enum class AppOrder { CUSTOM, LAST_USED, MOST_USED, NAME, FOR_NOW }

/**
 * When an app was last opened from Home, how many times, and how many of
 * those in each part of the day ([DayPart]). Kept on the TV; nothing is sent.
 */
internal data class Usage(val lastMs: Long, val count: Int, val parts: List<Int> = List(DayPart.COUNT) { 0 }) {
    fun at(part: Int) = parts.getOrElse(part) { 0 }
}

/** Morning 5-12, afternoon 12-17, evening 17-22, night 22-5: what "For this time of day" sorts by. */
internal object DayPart {
    const val COUNT = 4
    fun of(hour: Int) = when (hour) {
        in 5..11 -> 0
        in 12..16 -> 1
        in 17..21 -> 2
        else -> 3
    }
    fun now() = of(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))
}

/** Everything the Customise panel can change. */
internal data class HomeSettings(
    val artwork: ArtworkChoice = ArtworkChoice.Automatic,
    val backdrop: Backdrop = Backdrop.FOCUSED_APP,
    val dim: Dim = Dim.MEDIUM,
    val cardSize: CardSize = CardSize.STANDARD,
    val showRecents: Boolean = true,
    val showClock: Boolean = true,
    /** Shelves top to bottom. Each can be switched off, Favourites included. */
    val rowOrder: List<RowKind> = DEFAULT_ROW_ORDER,
    val showFavourites: Boolean = true,
    val showInputs: Boolean = true,
    /** Continue watching, from Android TV's Watch Next list. */
    val showContinue: Boolean = true,
    /** Rows of the channels apps publish (Google TV's app rows), and the channels switched off. */
    val showChannels: Boolean = true,
    /** The search button in the top bar (OK: search, hold: voice). */
    val showSearch: Boolean = true,
    /** The top bar fades out a little after focus leaves it, and comes back when focus does. */
    val topBarFade: Boolean = false,
    /** The glance line under the clock: live games, updates, what you were watching, weather. */
    val glance: Boolean = true,
    /** The faint honeycomb over the background. */
    val honeycomb: Boolean = true,
    /** Rows from media apps' libraries (MediaRows). */
    val mediaRows: Boolean = true,
    /** An app's home feed rows gathered into one framed section with tabs ([AppSections]). First-run setup turns it on; an update never does. */
    val appSections: Boolean = false,
    /** Control Room's monitor shows the focused HDMI input live. */
    val inputPreview: Boolean = true,
    /** The Core Builds logo in the top bar. */
    val brandMark: BrandMark = BrandMark.ADAPTIVE,
    /** The mark builds itself once when Core starts (BootIntro). */
    val bootIntro: Boolean = true,
    /** Hide the TV's own utilities (system updater, keystone, vendor tools) from Home. */
    val hideSystem: Boolean = true,
    val hiddenChannels: Set<Long> = emptySet(),
    /** Apps whose shows stay out of Continue watching, by package. */
    val hiddenWatchApps: Set<String> = emptySet(),
    /** Names under icon cards. Off: the focused app's name is the headline. */
    val showNames: Boolean = false,
    /** Where the first row starts, as a share of the screen height (Projectivy's top margin). */
    val rowsTop: Int = ROWS_TOP_DEFAULT,
    /** Left and right margin, as a share of the screen width. 5% is Google TV's 48dp on 960dp. */
    val sideMargin: Int = SIDE_DEFAULT,
    /** The big name and meta line above the rows. */
    val showHeadline: Boolean = true,
    /** The remote hints in the headline's meta line ("OK to open · Hold OK for options"); off leaves only what the card is. */
    val showHints: Boolean = true,
    /** Customise shrinks Home into a live preview beside the menu, instead of laying the menu over it. */
    val livePreview: Boolean = true,
    /** How opaque cards are while not focused, in percent. Focus always brings a card to full. */
    val cardOpacity: Int = 100,
    val iconPlate: IconPlate = IconPlate.SOLID,
    val theme: LauncherTheme = LauncherTheme.CORE,
    /** The remote's Home button opens Core (through the key service), whatever app is in front. */
    val homeButton: Boolean = true,
    /** Wallpaper and Core Motion blur: 0 off to 3 strong. */
    val wallBlur: Int = 0,
    /** Minutes between Core Builds wallpapers; 0 is off. */
    val slideshow: Int = 0,
    val accent: AccentMode = AccentMode.CORE,
    val clockStyle: ClockStyle = ClockStyle.CAPSULE,
    val weatherPlace: WeatherPlace = WeatherPlace.RIGHT,
    val tempUnit: TempUnit = TempUnit.AUTO,
    val hourFormat: HourFormat = HourFormat.AUTO,
    val weather: Boolean = true,
    /** Where the weather is for: a city, "City, State" or a postcode. Blank: the TV time zone's city. */
    val weatherLocation: String = "",
    val nowPlaying: Boolean = true,
    /** Top bar status: Wi-Fi strength, Ethernet or offline. */
    val statusNetwork: Boolean = true,
    /** Top bar status: Bluetooth on (shown only while it is on). */
    val statusBluetooth: Boolean = true,
    /** Favourites: the user's own order, or last used first, most used, or A to Z. */
    val favOrder: AppOrder = AppOrder.CUSTOM,
    val appsOrder: AppOrder = AppOrder.NAME,
    val showAllApps: Boolean = true,
    /** The Widgets row (off until chosen) and which widgets it holds, in order. */
    /** On for new installs (the Core Signal dashboard); existing installs keep what they stored. */
    val showWidgets: Boolean = true,
    /** Control Room for new installs; an install from before 0.8 keeps Rows until the user picks another. */
    val homeLayout: HomeLayout = HomeLayout.CONTROL_ROOM,
    /**
     * Control Room, Now Line and Hive: Down from the bottom of the layout goes on to the rows, laid out as Rows.
     * Off unless asked for: a layout is the whole of Home, and Down stops at its bottom.
     */
    val rowsBelow: Boolean = false,
    /** Control Room's, Now Line's and Hive's own settings. */
    val layoutLooks: LayoutLooks = LayoutLooks(),
    /** Core's screensaver, over an idle Home and as the TV's own. */
    val saver: SaverLook = SaverLook(),
    /** Which animation [Backdrop.LIVE] plays. */
    val live: SaverShow = SaverShow.DAY,
    /** Simple: a plain Home and only the essential Customise items, with Show all settings below them ([Simple]). */
    val simple: Boolean = false,
    val widgets: List<WidgetKind> = WidgetKind.DEFAULTS,
    /** The music app the Radio widget follows; null until one is chosen. */
    val radioApp: String? = null,
    /** Row (first): widgets sit in the Widgets row. Free: they float where the user put them ([widgetSpots]); Move lifts them out. */
    val widgetPlace: WidgetPlace = WidgetPlace.HUB,
    val widgetSpots: Map<WidgetKind, WidgetSpot> = emptyMap(),
    /** Card, glass or no box, per widget; a widget not in here uses [WidgetStyle.default]. */
    val widgetStyles: Map<WidgetKind, WidgetStyle> = emptyMap(),
    /** One widget's own box, colour, see-through and text size over the shared look; only the ones changed are in here. */
    val widgetLooks: Map<WidgetKind, WidgetLook> = emptyMap(),
    /** What the widgets leave out, and how much Up next and Scores show. */
    val widgetShows: WidgetShows = WidgetShows(),
    val countdown: Countdown = Countdown(),
    val widgetPhotos: WidgetPhotos = WidgetPhotos(),
    /** App shortcuts' apps in order; empty: the first favourites. */
    val widgetApps: List<String> = emptyList(),
    /** The same three for the further ones of each ([countdownOf], [photosOf], [appsOf]); one that is as it came is left out. */
    val countdowns: Map<WidgetKind, Countdown> = emptyMap(),
    val photoSets: Map<WidgetKind, WidgetPhotos> = emptyMap(),
    val appSets: Map<WidgetKind, List<String>> = emptyMap(),
    /** How the hub draws its widgets; free widgets keep [widgetStyles]. */
    val hubLook: HubLook = HubLook.SHAPES,
    /** Where the top bar sits. */
    val topBarPlace: TopBarPlace = TopBarPlace.TOP_RIGHT,
    /** Extra space above each row, in dp, from moving a row down the screen. */
    val rowGaps: Map<RowKind, Int> = emptyMap(),
    /** All apps as a grid (true) or as one scrolling shelf like the others. */
    val allAppsGrid: Boolean = true,
    /** What the all-apps grid sits on: nothing, a glass panel, or a clear one that lets the wallpaper through. */
    val gridPanel: GridPanel = GridPanel.NONE,
    val rowSpacing: RowSpacing = RowSpacing.STANDARD,
    val rowsPlace: RowsPlace = RowsPlace.HEADLINE,
    val rowsAlign: RowsAlign = RowsAlign.LEFT,
    val scrollMode: ScrollMode = ScrollMode.SNAP,
    val rowsAbove: RowsAbove = RowsAbove.SHOW,
    val edgeFade: EdgeFade = EdgeFade.SOFT,
    val fadeBottom: Boolean = true,
    /** Per-row layout, Continue Watching details, fonts, text size and colours. */
    val style: StyleSettings = StyleSettings(),
    /** A card size of your own ([CardScale]); 0 follows [cardSize]. */
    val cardScale: Int = 0,
)

internal const val OPACITY_MIN = 20
internal const val ROWS_TOP_MIN = 20
internal const val ROWS_TOP_MAX = 80
internal const val ROWS_TOP_DEFAULT = 46
internal const val SIDE_MIN = 2
internal const val SIDE_MAX = 15
internal const val SIDE_DEFAULT = 5

internal val DEFAULT_ROW_ORDER = listOf(RowKind.WIDGETS, RowKind.FAVOURITES, RowKind.CONTINUE, RowKind.INPUTS, RowKind.RECENT, RowKind.CHANNELS, RowKind.ALL_APPS)

/** A saved order with any missing row appended and unknown names dropped, so an update never loses a shelf. */
internal fun parseRowOrder(stored: String?): List<RowKind> {
    val saved = stored.orEmpty().split(',').mapNotNull { name -> RowKind.entries.firstOrNull { it.name == name } }.distinct()
    // A row added in an update goes in at its default place, not at the bottom.
    val order = saved.toMutableList()
    DEFAULT_ROW_ORDER.forEachIndexed { index, kind -> if (kind !in order) order.add(index.coerceAtMost(order.size), kind) }
    return order
}

/** One consistent read of the saved layout, taken off the main thread with each catalog scan. */
internal data class HomeState(
    /** Favourites in the user's order that are launchable now. */
    val favourites: List<String>,
    val hidden: Set<String>,
    /** Recently opened, newest first, never a favourite or a hidden app. */
    val recents: List<String>,
    val settings: HomeSettings,
    /** Artwork the user chose per app, by package. Kept while an app is uninstalled. */
    val customArt: Map<String, CustomArt> = emptyMap(),
    /** Launches from Home, by package. */
    val usage: Map<String, Usage> = emptyMap(),
    /** The user's own All apps order (packages placed so far). */
    val appsOrder: List<String> = emptyList(),
)

/** Small, device-local state only. No account, network sync, or analytics. */
internal object LauncherPreferences {
    const val FILE = "launcher_private_preferences"

    // 0.1 kept favourites as an unordered string set. 0.2 keeps an ordered list
    // and migrates the set once, in the order 0.1 showed it (A-Z by app name).
    private const val KEY_LEGACY_PINS = "pinned_packages"
    private const val KEY_FAVOURITES = "favourite_order"
    private const val KEY_HIDDEN = "hidden_packages"
    private const val KEY_RECENTS = "recent_packages"
    private const val KEY_ARTWORK = "artwork"
    private const val KEY_BACKDROP = "backdrop"
    private const val KEY_LIVE = "backdrop_live"
    private const val KEY_DIM = "backdrop_dim"
    private const val KEY_CARD_SIZE = "card_size"
    private const val KEY_CARD_SCALE = "card_scale"
    private const val KEY_SHOW_RECENTS = "show_recents"
    private const val KEY_SHOW_CLOCK = "show_clock"
    private const val KEY_ROW_ORDER = "row_order"
    private const val KEY_SHOW_INPUTS = "show_inputs"
    private const val KEY_SHOW_ALL_APPS = "show_all_apps"
    private const val KEY_SHOW_WIDGETS = "show_widgets"
    private const val KEY_HOME_LAYOUT = "home_layout"
    /** Not "rows_below": 0.13 and 0.14 saved that as on for everyone, chosen or not. */
    private const val KEY_ROWS_BELOW = "rows_below_chosen"
    private const val KEY_LAYOUT_LOOKS = "layout_looks"
    private const val KEY_SAVER = "saver"
    private const val KEY_SIMPLE = "simple"
    private const val KEY_WIDGETS = "widgets"
    private const val KEY_WIDGET_PLACE = "widget_place"
    private const val KEY_RADIO_APP = "radio_app"
    private const val KEY_WIDGET_SPOTS = "widget_spots"
    private const val KEY_WIDGET_STYLES = "widget_styles"
    private const val KEY_WIDGET_LOOKS = "widget_looks"
    private const val KEY_WIDGET_SHOWS = "widget_shows"
    private const val KEY_WIDGET_COUNTDOWN = "widget_countdown"
    const val KEY_WIDGET_PHOTOS = "widget_photos"
    private const val KEY_WIDGET_APPS = "widget_apps"
    /** Where a further one of a widget is saved: "widget_photos_2". The first keeps the key it always had. */
    fun copyKey(key: String, kind: WidgetKind) = if (kind.number == 1) key else "${key}_${kind.number}"
    private fun <T> copies(p: android.content.SharedPreferences, base: WidgetKind, key: String, parse: (String?) -> T): Map<WidgetKind, T> =
        WidgetKind.entries.filter { it.base == base && it.number > 1 }.mapNotNull { k -> p.getString(copyKey(key, k), null)?.let { k to parse(it) } }.toMap()
    private fun appList(stored: String?) = stored.orEmpty().split(',').filter { it.isNotEmpty() }.distinct()
    private const val KEY_HUB_LOOK = "hub_look"
    private const val KEY_TOP_BAR_PLACE = "top_bar_place"
    private const val KEY_TOP_BAR_FADE = "top_bar_fade"
    private const val KEY_ROW_GAPS = "row_gaps"
    private const val KEY_SHOW_FAVOURITES = "show_favourites"
    private const val KEY_ALL_APPS_GRID = "all_apps_grid"
    private const val KEY_GRID_PANEL = "grid_panel"
    private const val KEY_ROW_SPACING = "row_spacing"
    private const val KEY_ROWS_PLACE = "rows_place"
    private const val KEY_ROWS_ALIGN = "rows_align"
    private const val KEY_SCROLL_MODE = "scroll_mode"
    private const val KEY_ROWS_ABOVE = "rows_above"
    private const val KEY_EDGE_FADE = "edge_fade"
    private const val KEY_FADE_BOTTOM = "fade_bottom"
    private const val KEY_SHOW_CONTINUE = "show_continue"
    private const val KEY_SHOW_CHANNELS = "show_channels"
    private const val KEY_SHOW_SEARCH = "show_search"
    private const val KEY_GLANCE = "glance"
    private const val KEY_HONEYCOMB = "honeycomb"
    private const val KEY_MEDIA_ROWS = "media_rows"
    private const val KEY_APP_SECTIONS = "app_sections"
    private const val KEY_INPUT_PREVIEW = "input_preview"
    private const val KEY_BRAND_MARK = "brand_mark"
    private const val KEY_BOOT_INTRO = "boot_intro"
    private const val KEY_HIDE_SYSTEM = "hide_system_apps"
    private const val KEY_HIDDEN_CHANNELS = "hidden_channels"
    private const val KEY_HIDDEN_WATCH_APPS = "hidden_watch_apps"
    private const val KEY_SHOW_NAMES = "show_names"
    private const val KEY_ROWS_TOP = "rows_top_v2"
    private const val KEY_SIDE_MARGIN = "side_margin"
    private const val KEY_SHOW_HEADLINE = "show_headline"
    private const val KEY_SHOW_HINTS = "show_hints"
    private const val KEY_LIVE_PREVIEW = "live_preview"
    private const val KEY_CARD_OPACITY = "card_opacity"
    private const val KEY_ICON_PLATE = "icon_plate"
    private const val KEY_THEME = "theme"
    private const val KEY_HOME_BUTTON = "home_button"
    private const val KEY_WALL_BLUR = "wall_blur"
    private const val KEY_SLIDESHOW = "wall_slideshow"
    private const val KEY_ACCENT = "accent"
    private const val KEY_CLOCK_STYLE = "clock_style"
    private const val KEY_WEATHER_PLACE = "weather_place"
    private const val KEY_TEMP_UNIT = "temp_unit"
    private const val KEY_HOUR_FORMAT = "hour_format"
    private const val KEY_WEATHER = "weather"
    private const val KEY_WEATHER_LOCATION = "weather_location"
    private const val KEY_NOW_PLAYING = "now_playing"
    private const val KEY_STATUS_NETWORK = "status_network"
    private const val KEY_STATUS_BLUETOOTH = "status_bluetooth"
    private const val KEY_FAV_ORDER = "fav_order"
    private const val KEY_APPS_ORDER = "apps_order"
    private const val KEY_APPS_CUSTOM = "apps_custom_order"
    private const val KEY_USAGE = "usage"
    private const val KEY_CUSTOM_ART = "custom_art"

    private const val RECENTS_LIMIT = 5
    private const val SEPARATOR = "\n"

    // On first run, surface the Core Builds apps that are actually installed.
    // After the user edits favourites, their explicit list is the source of truth.
    // Each entry is one app. Where it ships as a sideload and a Google Play build,
    // one installed build is seeded (the sideload one first), so a TV with both gets one card.
    private val coreBuildsPackages = listOf(
        IconPacks.CORE_BUILDS_BANNERS,
        listOf("dev.corebuilds.line"),
        listOf("dev.corebuilds.shift"),
        listOf("tv.corebuilds.eq"),
        listOf("dev.corebuilds.doctor"),
    )

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun SharedPreferences.list(key: String): List<String> =
        getString(key, null).orEmpty().split(SEPARATOR).filter { it.isNotBlank() }.distinct()

    private fun SharedPreferences.Editor.putList(key: String, value: List<String>): SharedPreferences.Editor =
        putString(key, value.distinct().joinToString(SEPARATOR))

    /**
     * Reads the whole layout at once. [installedInOrder] is every launchable
     * package, A-Z by label: the order a 0.1 favourite set is migrated in.
     */
    fun snapshot(context: Context, installedInOrder: List<String>): HomeState {
        val preferences = prefs(context)
        val installed = installedInOrder.toSet()
        // Keep a user's choice while an app is uninstalled; never show it.
        val favourites = savedFavourites(preferences, installedInOrder).filter { it in installed }
        val hidden = preferences.list(KEY_HIDDEN).toSet()
        return HomeState(
            favourites = favourites,
            hidden = hidden,
            recents = recentPackages(preferences, installed, exclude = favourites.toSet() + hidden),
            settings = settings(preferences),
            customArt = customArt(preferences),
            usage = usage(preferences),
            appsOrder = preferences.list(KEY_APPS_CUSTOM),
        )
    }

    private fun usage(preferences: SharedPreferences): Map<String, Usage> =
        preferences.list(KEY_USAGE).mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size !in 3..4) null else parts[0] to Usage(
                parts[1].toLongOrNull() ?: 0,
                parts[2].toIntOrNull() ?: 0,
                // 0.3.x wrote three fields; those launches have no part of the day.
                parts.getOrNull(3)?.split(',')?.map { it.toIntOrNull() ?: 0 }?.let { p -> List(DayPart.COUNT) { p.getOrElse(it) { 0 } } }
                    ?: List(DayPart.COUNT) { 0 },
            )
        }.toMap()

    fun saveAppsOrder(context: Context, order: List<String>) {
        prefs(context).edit().putList(KEY_APPS_CUSTOM, order).apply()
    }

    /** One "package<TAB>art" line per app with chosen artwork. */
    private fun customArt(preferences: SharedPreferences): Map<String, CustomArt> =
        preferences.list(KEY_CUSTOM_ART).mapNotNull { line ->
            val app = line.substringBefore('\t', "")
            val art = CustomArt.parse(line.substringAfter('\t', ""))
            if (app.isBlank() || art == null) null else app to art
        }.toMap()

    fun readCustomArt(context: Context): Map<String, CustomArt> = customArt(prefs(context))

    /** Sets or (with null) clears [packageName]'s artwork and returns what it replaced. */
    fun setCustomArt(context: Context, packageName: String, art: CustomArt?): CustomArt? {
        val preferences = prefs(context)
        val current = customArt(preferences).toMutableMap()
        val previous = current.remove(packageName)
        if (art != null) current[packageName] = art
        preferences.edit().putList(KEY_CUSTOM_ART, current.map { (app, value) -> "$app\t${value.stored()}" }).apply()
        return previous
    }

    /** The saved order, migrating 0.1's set or seeding the first-run Core Builds favourites. */
    private fun savedFavourites(preferences: SharedPreferences, installedInOrder: List<String>): List<String> {
        if (preferences.contains(KEY_FAVOURITES)) return preferences.list(KEY_FAVOURITES)
        if (preferences.contains(KEY_LEGACY_PINS)) {
            // Uninstalled favourites go after the visible ones instead of being dropped.
            val legacy = preferences.getStringSet(KEY_LEGACY_PINS, emptySet()).orEmpty()
            val migrated = installedInOrder.filter { it in legacy } + legacy.filterNot { it in installedInOrder }.sorted()
            preferences.edit().putList(KEY_FAVOURITES, migrated).remove(KEY_LEGACY_PINS).apply()
            return migrated
        }
        return coreBuildsPackages.mapNotNull { builds -> builds.firstOrNull { it in installedInOrder } }
    }

    /** The five most recently opened launchable packages that are not favourites or hidden. */
    private fun recentPackages(preferences: SharedPreferences, installed: Set<String>, exclude: Set<String>): List<String> {
        val stored = preferences.list(KEY_RECENTS)
        val launchable = stored.filter { it in installed }
        if (preferences.contains(KEY_RECENTS) && launchable != stored) {
            // Drop uninstalled apps so the row can fill with launchable ones.
            preferences.edit().putList(KEY_RECENTS, launchable.take(RECENTS_LIMIT)).apply()
        }
        return launchable.filterNot { it in exclude }.take(RECENTS_LIMIT)
    }

    /** The Customise settings alone; the scan reads them first to size the card art. */
    fun readSettings(context: Context): HomeSettings = settings(prefs(context)).also { CoreTime.mode = it.hourFormat }

    /**
     * The stored Home layout. With none stored, settings saved by an earlier version mean an
     * install from before 0.8: it keeps Rows. A new install starts on Control Room.
     */
    private fun homeLayout(preferences: SharedPreferences): HomeLayout {
        preferences.getString(KEY_HOME_LAYOUT, null)?.let { stored -> return HomeLayout.entries.firstOrNull { it.name == stored } ?: HomeLayout.ROWS }
        return if (preferences.contains(KEY_DIM) || preferences.contains(KEY_SHOW_WIDGETS)) HomeLayout.ROWS else HomeSettings().homeLayout
    }

    private fun settings(preferences: SharedPreferences): HomeSettings {
        val defaults = HomeSettings()
        return HomeSettings(
            artwork = ArtworkChoice.parse(preferences.getString(KEY_ARTWORK, null)),
            backdrop = enumValue(preferences.getString(KEY_BACKDROP, null), defaults.backdrop),
            live = enumValue(preferences.getString(KEY_LIVE, null), defaults.live).takeIf { it in LiveView.CHOICES } ?: defaults.live,
            dim = enumValue(preferences.getString(KEY_DIM, null), defaults.dim),
            cardSize = enumValue(preferences.getString(KEY_CARD_SIZE, null), defaults.cardSize),
            cardScale = CardScale.valid(preferences.getInt(KEY_CARD_SCALE, 0)),
            showRecents = preferences.getBoolean(KEY_SHOW_RECENTS, defaults.showRecents),
            showClock = preferences.getBoolean(KEY_SHOW_CLOCK, defaults.showClock),
            rowOrder = parseRowOrder(preferences.getString(KEY_ROW_ORDER, null)),
            showInputs = preferences.getBoolean(KEY_SHOW_INPUTS, defaults.showInputs),
            showContinue = preferences.getBoolean(KEY_SHOW_CONTINUE, defaults.showContinue),
            showChannels = preferences.getBoolean(KEY_SHOW_CHANNELS, defaults.showChannels),
            showSearch = preferences.getBoolean(KEY_SHOW_SEARCH, defaults.showSearch),
            topBarFade = preferences.getBoolean(KEY_TOP_BAR_FADE, defaults.topBarFade),
            glance = preferences.getBoolean(KEY_GLANCE, defaults.glance),
            honeycomb = preferences.getBoolean(KEY_HONEYCOMB, defaults.honeycomb),
            mediaRows = preferences.getBoolean(KEY_MEDIA_ROWS, defaults.mediaRows),
            appSections = preferences.getBoolean(KEY_APP_SECTIONS, defaults.appSections),
            inputPreview = preferences.getBoolean(KEY_INPUT_PREVIEW, defaults.inputPreview),
            brandMark = enumValue(preferences.getString(KEY_BRAND_MARK, null), defaults.brandMark),
            bootIntro = preferences.getBoolean(KEY_BOOT_INTRO, defaults.bootIntro),
            hideSystem = preferences.getBoolean(KEY_HIDE_SYSTEM, defaults.hideSystem),
            hiddenChannels = preferences.getStringSet(KEY_HIDDEN_CHANNELS, emptySet())!!.mapNotNull { it.toLongOrNull() }.toSet(),
            hiddenWatchApps = preferences.getStringSet(KEY_HIDDEN_WATCH_APPS, emptySet())!!.toSet(),
            showNames = preferences.getBoolean(KEY_SHOW_NAMES, defaults.showNames),
            rowsTop = preferences.getInt(KEY_ROWS_TOP, defaults.rowsTop).coerceIn(ROWS_TOP_MIN, ROWS_TOP_MAX),
            sideMargin = preferences.getInt(KEY_SIDE_MARGIN, defaults.sideMargin).coerceIn(SIDE_MIN, SIDE_MAX),
            showHeadline = preferences.getBoolean(KEY_SHOW_HEADLINE, defaults.showHeadline),
            showHints = preferences.getBoolean(KEY_SHOW_HINTS, defaults.showHints),
            livePreview = preferences.getBoolean(KEY_LIVE_PREVIEW, defaults.livePreview),
            cardOpacity = preferences.getInt(KEY_CARD_OPACITY, defaults.cardOpacity).coerceIn(OPACITY_MIN, 100),
            iconPlate = enumValue(preferences.getString(KEY_ICON_PLATE, null), defaults.iconPlate),
            theme = enumValue(preferences.getString(KEY_THEME, null), defaults.theme),
            homeButton = preferences.getBoolean(KEY_HOME_BUTTON, defaults.homeButton),
            wallBlur = preferences.getInt(KEY_WALL_BLUR, defaults.wallBlur).coerceIn(0, 3),
            slideshow = preferences.getInt(KEY_SLIDESHOW, defaults.slideshow).coerceAtLeast(0),
            accent = enumValue(preferences.getString(KEY_ACCENT, null), defaults.accent),
            clockStyle = enumValue(preferences.getString(KEY_CLOCK_STYLE, null), defaults.clockStyle),
            weatherPlace = enumValue(preferences.getString(KEY_WEATHER_PLACE, null), defaults.weatherPlace),
            tempUnit = enumValue(preferences.getString(KEY_TEMP_UNIT, null), defaults.tempUnit),
            hourFormat = enumValue(preferences.getString(KEY_HOUR_FORMAT, null), defaults.hourFormat),
            weather = preferences.getBoolean(KEY_WEATHER, defaults.weather),
            weatherLocation = preferences.getString(KEY_WEATHER_LOCATION, null) ?: defaults.weatherLocation,
            nowPlaying = preferences.getBoolean(KEY_NOW_PLAYING, defaults.nowPlaying),
            statusNetwork = preferences.getBoolean(KEY_STATUS_NETWORK, defaults.statusNetwork),
            statusBluetooth = preferences.getBoolean(KEY_STATUS_BLUETOOTH, defaults.statusBluetooth),
            favOrder = enumValue(preferences.getString(KEY_FAV_ORDER, null), defaults.favOrder),
            appsOrder = enumValue(preferences.getString(KEY_APPS_ORDER, null), defaults.appsOrder),
            showAllApps = preferences.getBoolean(KEY_SHOW_ALL_APPS, defaults.showAllApps),
            showWidgets = preferences.getBoolean(KEY_SHOW_WIDGETS, defaults.showWidgets),
            homeLayout = homeLayout(preferences),
            rowsBelow = preferences.getBoolean(KEY_ROWS_BELOW, defaults.rowsBelow),
            layoutLooks = LayoutLooks.parse(preferences.getString(KEY_LAYOUT_LOOKS, null)),
            saver = SaverLook.parse(preferences.getString(KEY_SAVER, null)),
            simple = preferences.getBoolean(KEY_SIMPLE, defaults.simple),
            widgets = preferences.getString(KEY_WIDGETS, null)?.let(WidgetKind::parse) ?: defaults.widgets,
            radioApp = preferences.getString(KEY_RADIO_APP, null),
            widgetPlace = enumValue(preferences.getString(KEY_WIDGET_PLACE, null), defaults.widgetPlace),
            widgetSpots = Placement.parseSpots(preferences.getString(KEY_WIDGET_SPOTS, null)),
            widgetStyles = WidgetStyle.parse(preferences.getString(KEY_WIDGET_STYLES, null)),
            widgetLooks = WidgetLook.parse(preferences.getString(KEY_WIDGET_LOOKS, null)),
            widgetShows = WidgetShows.parse(preferences.getString(KEY_WIDGET_SHOWS, null)),
            countdown = Countdown.parse(preferences.getString(KEY_WIDGET_COUNTDOWN, null)),
            widgetPhotos = WidgetPhotos.parse(preferences.getString(KEY_WIDGET_PHOTOS, null)),
            widgetApps = appList(preferences.getString(KEY_WIDGET_APPS, null)),
            countdowns = copies(preferences, WidgetKind.COUNTDOWN, KEY_WIDGET_COUNTDOWN, Countdown::parse).filterValues { it != Countdown() },
            photoSets = copies(preferences, WidgetKind.PHOTOS, KEY_WIDGET_PHOTOS, WidgetPhotos::parse).filterValues { it != WidgetPhotos() },
            appSets = copies(preferences, WidgetKind.APPS, KEY_WIDGET_APPS, ::appList).filterValues { it.isNotEmpty() },
            hubLook = enumValue(preferences.getString(KEY_HUB_LOOK, null), defaults.hubLook),
            topBarPlace = enumValue(preferences.getString(KEY_TOP_BAR_PLACE, null), defaults.topBarPlace),
            rowGaps = Placement.parseGaps(preferences.getString(KEY_ROW_GAPS, null)),
            showFavourites = preferences.getBoolean(KEY_SHOW_FAVOURITES, defaults.showFavourites),
            allAppsGrid = preferences.getBoolean(KEY_ALL_APPS_GRID, defaults.allAppsGrid),
            gridPanel = enumValue(preferences.getString(KEY_GRID_PANEL, null), defaults.gridPanel),
            rowSpacing = enumValue(preferences.getString(KEY_ROW_SPACING, null), defaults.rowSpacing),
            rowsPlace = enumValue(preferences.getString(KEY_ROWS_PLACE, null), defaults.rowsPlace),
            rowsAlign = enumValue(preferences.getString(KEY_ROWS_ALIGN, null), defaults.rowsAlign),
            scrollMode = enumValue(preferences.getString(KEY_SCROLL_MODE, null), defaults.scrollMode),
            rowsAbove = enumValue(preferences.getString(KEY_ROWS_ABOVE, null), defaults.rowsAbove),
            edgeFade = enumValue(preferences.getString(KEY_EDGE_FADE, null), defaults.edgeFade),
            fadeBottom = preferences.getBoolean(KEY_FADE_BOTTOM, defaults.fadeBottom),
            style = StyleSettings.read(preferences),
        )
    }

    private inline fun <reified T : Enum<T>> enumValue(name: String?, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: fallback

    fun saveSettings(context: Context, settings: HomeSettings) {
        CoreTime.mode = settings.hourFormat
        write(prefs(context).edit(), settings).apply()
    }

    /** How many looks Customise › Look › Saved looks keeps. */
    const val LOOK_SLOTS = 3
    private const val KEY_LOOK_SAVED_AT = "look_saved_at"

    /** Core's defaults written into [prefs], which [fill] then changes: a whole set-up that is on nobody's Home. */
    fun scratch(prefs: SharedPreferences, fill: () -> Unit): Map<String, *> {
        write(prefs.edit().clear(), HomeSettings()).commit()
        fill()
        // Written out again from what Home reads, so a value it does not know is its default.
        val read = settings(prefs)
        write(prefs.edit().clear(), read).commit()
        return prefs.all
    }

    /** Whether Home can read every setting in [prefs]. */
    fun reads(prefs: SharedPreferences) = try { settings(prefs); true } catch (_: Exception) { false }

    private fun lookPrefs(context: Context, slot: Int): SharedPreferences =
        context.getSharedPreferences("core_look_$slot", Context.MODE_PRIVATE)

    /** Keeps Home's whole set-up in [slot] (1-based), each slot in its own file. */
    fun saveLook(context: Context, slot: Int, settings: HomeSettings) {
        write(lookPrefs(context, slot).edit().clear(), settings).putLong(KEY_LOOK_SAVED_AT, System.currentTimeMillis()).apply()
    }

    /** The look in [slot], or null while it is empty. */
    fun look(context: Context, slot: Int): HomeSettings? =
        lookPrefs(context, slot).takeIf { it.contains(KEY_LOOK_SAVED_AT) }?.let { settings(it) }

    fun lookSavedAt(context: Context, slot: Int): Long = lookPrefs(context, slot).getLong(KEY_LOOK_SAVED_AT, 0L)

    fun clearLook(context: Context, slot: Int) {
        lookPrefs(context, slot).edit().clear().apply()
    }

    private fun write(editor: SharedPreferences.Editor, settings: HomeSettings): SharedPreferences.Editor =
        editor
            .putString(KEY_ARTWORK, settings.artwork.stored())
            .putString(KEY_BACKDROP, settings.backdrop.name)
            .putString(KEY_LIVE, settings.live.name)
            .putString(KEY_DIM, settings.dim.name)
            .putString(KEY_CARD_SIZE, settings.cardSize.name)
            .putInt(KEY_CARD_SCALE, settings.cardScale)
            .putBoolean(KEY_SHOW_RECENTS, settings.showRecents)
            .putBoolean(KEY_SHOW_CLOCK, settings.showClock)
            .putString(KEY_ROW_ORDER, settings.rowOrder.joinToString(",") { it.name })
            .putBoolean(KEY_SHOW_INPUTS, settings.showInputs)
            .putBoolean(KEY_SHOW_CONTINUE, settings.showContinue)
            .putBoolean(KEY_SHOW_CHANNELS, settings.showChannels)
            .putBoolean(KEY_SHOW_SEARCH, settings.showSearch)
            .putBoolean(KEY_TOP_BAR_FADE, settings.topBarFade)
            .putBoolean(KEY_GLANCE, settings.glance)
            .putBoolean(KEY_HONEYCOMB, settings.honeycomb)
            .putBoolean(KEY_MEDIA_ROWS, settings.mediaRows)
            .putBoolean(KEY_APP_SECTIONS, settings.appSections)
            .putBoolean(KEY_INPUT_PREVIEW, settings.inputPreview)
            .putString(KEY_BRAND_MARK, settings.brandMark.name)
            .putBoolean(KEY_BOOT_INTRO, settings.bootIntro)
            .putBoolean(KEY_HIDE_SYSTEM, settings.hideSystem)
            .putStringSet(KEY_HIDDEN_CHANNELS, settings.hiddenChannels.map { it.toString() }.toSet())
            .putStringSet(KEY_HIDDEN_WATCH_APPS, settings.hiddenWatchApps)
            .putBoolean(KEY_SHOW_NAMES, settings.showNames)
            .putInt(KEY_ROWS_TOP, settings.rowsTop)
            .putInt(KEY_SIDE_MARGIN, settings.sideMargin)
            .putBoolean(KEY_SHOW_HEADLINE, settings.showHeadline)
            .putBoolean(KEY_SHOW_HINTS, settings.showHints)
            .putBoolean(KEY_LIVE_PREVIEW, settings.livePreview)
            .putInt(KEY_CARD_OPACITY, settings.cardOpacity)
            .putString(KEY_ICON_PLATE, settings.iconPlate.name)
            .putString(KEY_THEME, settings.theme.name)
            .putBoolean(KEY_HOME_BUTTON, settings.homeButton)
            .putInt(KEY_WALL_BLUR, settings.wallBlur)
            .putInt(KEY_SLIDESHOW, settings.slideshow)
            .putString(KEY_ACCENT, settings.accent.name)
            .putString(KEY_CLOCK_STYLE, settings.clockStyle.name)
            .putString(KEY_WEATHER_PLACE, settings.weatherPlace.name)
            .putString(KEY_TEMP_UNIT, settings.tempUnit.name)
            .putString(KEY_HOUR_FORMAT, settings.hourFormat.name)
            .putBoolean(KEY_WEATHER, settings.weather)
            .putString(KEY_WEATHER_LOCATION, settings.weatherLocation)
            .putBoolean(KEY_NOW_PLAYING, settings.nowPlaying)
            .putBoolean(KEY_STATUS_NETWORK, settings.statusNetwork)
            .putBoolean(KEY_STATUS_BLUETOOTH, settings.statusBluetooth)
            .putString(KEY_FAV_ORDER, settings.favOrder.name)
            .putString(KEY_APPS_ORDER, settings.appsOrder.name)
            .putBoolean(KEY_SHOW_ALL_APPS, settings.showAllApps)
            .putBoolean(KEY_SHOW_WIDGETS, settings.showWidgets)
            .putString(KEY_HOME_LAYOUT, settings.homeLayout.name)
            .putBoolean(KEY_ROWS_BELOW, settings.rowsBelow)
            .putString(KEY_LAYOUT_LOOKS, settings.layoutLooks.stored())
            .putString(KEY_SAVER, settings.saver.stored())
            .putBoolean(KEY_SIMPLE, settings.simple)
            .putString(KEY_WIDGETS, WidgetKind.stored(settings.widgets))
            .putString(KEY_WIDGET_PLACE, settings.widgetPlace.name)
            .putString(KEY_RADIO_APP, settings.radioApp)
            .putString(KEY_WIDGET_SPOTS, Placement.storeSpots(settings.widgetSpots))
            .putString(KEY_WIDGET_STYLES, WidgetStyle.stored(settings.widgetStyles))
            .putString(KEY_WIDGET_LOOKS, WidgetLook.stored(settings.widgetLooks))
            .putString(KEY_WIDGET_SHOWS, settings.widgetShows.stored())
            .putString(KEY_WIDGET_COUNTDOWN, settings.countdown.stored())
            .putString(KEY_WIDGET_PHOTOS, settings.widgetPhotos.stored())
            .putString(KEY_WIDGET_APPS, settings.widgetApps.joinToString(","))
            .apply {
                // Null takes the key away: one put back as it came leaves nothing behind.
                for (k in WidgetKind.entries) if (k.number > 1) when (k.base) {
                    WidgetKind.COUNTDOWN -> putString(copyKey(KEY_WIDGET_COUNTDOWN, k), settings.countdowns[k]?.stored())
                    WidgetKind.PHOTOS -> putString(copyKey(KEY_WIDGET_PHOTOS, k), settings.photoSets[k]?.stored())
                    else -> putString(copyKey(KEY_WIDGET_APPS, k), settings.appSets[k]?.joinToString(","))
                }
            }
            .putString(KEY_HUB_LOOK, settings.hubLook.name)
            .putString(KEY_TOP_BAR_PLACE, settings.topBarPlace.name)
            .putString(KEY_ROW_GAPS, Placement.storeGaps(settings.rowGaps))
            .putBoolean(KEY_SHOW_FAVOURITES, settings.showFavourites)
            .putBoolean(KEY_ALL_APPS_GRID, settings.allAppsGrid)
            .putString(KEY_GRID_PANEL, settings.gridPanel.name)
            .putString(KEY_ROW_SPACING, settings.rowSpacing.name)
            .putString(KEY_ROWS_PLACE, settings.rowsPlace.name)
            .putString(KEY_ROWS_ALIGN, settings.rowsAlign.name)
            .putString(KEY_SCROLL_MODE, settings.scrollMode.name)
            .putString(KEY_ROWS_ABOVE, settings.rowsAbove.name)
            .putString(KEY_EDGE_FADE, settings.edgeFade.name)
            .putBoolean(KEY_FADE_BOTTOM, settings.fadeBottom)
            .also { settings.style.write(it) }

    /**
     * Adds [packageName] at the end of the row or removes it. Writes the state
     * asked for rather than toggling, so a panel opened before the last render
     * still does what its label said. Saved apps that are not installed keep their place.
     */
    fun setFavourite(context: Context, packageName: String, favourite: Boolean, installedInOrder: List<String>) {
        val preferences = prefs(context)
        val saved = savedFavourites(preferences, installedInOrder).toMutableList()
        saved.remove(packageName)
        if (favourite) saved.add(packageName)
        preferences.edit().putList(KEY_FAVOURITES, saved).apply()
    }

    /**
     * Saves a new order for the favourites on screen. Favourites that are not
     * installed right now are not on screen; they keep their saved slots and the
     * on-screen ones fill the rest in the new order.
     */
    fun reorderFavourites(context: Context, visibleOrder: List<String>, installedInOrder: List<String>) {
        val preferences = prefs(context)
        val saved = savedFavourites(preferences, installedInOrder)
        val visible = visibleOrder.toSet()
        val queue = ArrayDeque(visibleOrder.filter { it in saved })
        val merged = saved.map { if (it in visible) queue.removeFirst() else it } + queue
        preferences.edit().putList(KEY_FAVOURITES, merged).apply()
    }

    fun setHidden(context: Context, packageName: String, hidden: Boolean) {
        val preferences = prefs(context)
        val current = preferences.list(KEY_HIDDEN).toMutableList()
        current.remove(packageName)
        if (hidden) current.add(packageName)
        preferences.edit().putList(KEY_HIDDEN, current).apply()
    }

    /**
     * Every app Core opened lately, newest first, favourites and hidden apps included: the App
     * switcher's list without ADB. The Recent row's list leaves those out (they have rows of their
     * own), which left the switcher empty after a fresh install, when the apps opened are favourites.
     */
    fun launchHistory(context: Context): List<String> = prefs(context).list(KEY_RECENTS)

    fun recordLaunch(context: Context, packageName: String) {
        val preferences = prefs(context)
        val updated = (listOf(packageName) + preferences.list(KEY_RECENTS).filterNot { it == packageName })
            .take(RECENTS_LIMIT)
        val usage = usage(preferences).toMutableMap()
        val before = usage[packageName]
        val part = DayPart.now()
        val parts = List(DayPart.COUNT) { (before?.at(it) ?: 0) + if (it == part) 1 else 0 }
        usage[packageName] = Usage(System.currentTimeMillis(), (before?.count ?: 0) + 1, parts)
        preferences.edit()
            .putList(KEY_RECENTS, updated)
            .putList(KEY_USAGE, usage.map { (pkg, u) -> "$pkg\t${u.lastMs}\t${u.count}\t${u.parts.joinToString(",")}" })
            .apply()
    }

    /** Favourites, hidden apps, history and settings back to first run. */
    fun reset(context: Context) {
        prefs(context).edit().clear().apply()
    }
}
