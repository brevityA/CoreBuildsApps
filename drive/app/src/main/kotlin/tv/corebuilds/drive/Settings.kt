package tv.corebuilds.drive

import android.content.Context

data class DriveSettings(
    val maps: MapsApp = MapsApp.GOOGLE,
    val home: String = "",
    val work: String = "",
    val unit: SpeedUnit = SpeedUnit.KMH,
    val shade: Shade = Shade.AUTO,
    /** Package names, in tile order. */
    val favourites: List<String> = emptyList(),
    /** The car's Bluetooth address and name, once chosen. */
    val carAddress: String? = null,
    val carName: String? = null,
    val openWithCar: Boolean = true,
    val closeWithCar: Boolean = true,
    /** Read new messages aloud while driving. */
    val readAloud: Boolean = true,
    /** Answer each person once per drive with [autoReplyText]. Off until the driver turns it on. */
    val autoReply: Boolean = false,
    /** Blank means the built-in wording. */
    val autoReplyText: String = "",
    /** Messaging apps the driver turned auto-reply off for. */
    val autoReplyMuted: Set<String> = emptySet(),
    /** Do Not Disturb (priority only) while driving. Off until the driver turns it on. */
    val quietWhileDriving: Boolean = false,
    /** Maps open beside Core Drive (split screen), like a car's dashboard. Off: full screen. */
    val mapsSideBySide: Boolean = true,
    /** A small Core Drive bar over full-screen apps during a drive. Needs "Display over other apps". */
    val floatingBar: Boolean = false,
    /** One-tap people on Home, in order. */
    val contacts: List<Contact> = emptyList(),
) {
    companion object {
        const val MAX_FAVOURITES = 8
        const val MAX_CONTACTS = 6
    }
}

data class Contact(val name: String, val number: String)

/** Plain SharedPreferences: a handful of values, no extra library. */
object DrivePrefs {
    private const val FILE = "drive"

    private inline fun <reified E : Enum<E>> parse(name: String?, default: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: default

    /** Favourites are stored as one line: package names cannot hold a comma. */
    fun joinFavourites(list: List<String>) = list.distinct().take(DriveSettings.MAX_FAVOURITES).joinToString(",")
    fun splitFavourites(text: String?) = text.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /** Contacts as one line: unit and record separators cannot appear in a name or number. */
    fun joinContacts(list: List<Contact>) = list.take(DriveSettings.MAX_CONTACTS).joinToString("\u001E") { "${it.name}\u001F${it.number}" }
    fun splitContacts(text: String?): List<Contact> = text.orEmpty().split('\u001E').mapNotNull { r ->
        val f = r.split('\u001F')
        if (f.size == 2 && f[1].isNotBlank()) Contact(f[0], f[1]) else null
    }

    /** Messaging apps seen during drives, for the per-app auto-reply switches. */
    fun messagingApps(context: Context): List<String> =
        splitFavourites(context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("messaging_apps", null))

    fun noteMessagingApp(context: Context, packageName: String) {
        val known = messagingApps(context)
        if (packageName in known) return
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString("messaging_apps", (known + packageName).joinToString(",")).apply()
    }

    fun read(context: Context): DriveSettings {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val d = DriveSettings()
        return DriveSettings(
            maps = parse(p.getString("maps", null), d.maps),
            home = p.getString("home", "") ?: "",
            work = p.getString("work", "") ?: "",
            unit = parse(p.getString("unit", null), d.unit),
            shade = parse(p.getString("shade", null), d.shade),
            favourites = splitFavourites(p.getString("favourites", null)),
            carAddress = p.getString("car_address", null),
            carName = p.getString("car_name", null),
            openWithCar = p.getBoolean("open_with_car", d.openWithCar),
            closeWithCar = p.getBoolean("close_with_car", d.closeWithCar),
            readAloud = p.getBoolean("read_aloud", d.readAloud),
            autoReply = p.getBoolean("auto_reply", d.autoReply),
            autoReplyText = p.getString("auto_reply_text", "") ?: "",
            autoReplyMuted = splitFavourites(p.getString("auto_reply_muted", null)).toSet(),
            quietWhileDriving = p.getBoolean("quiet_while_driving", d.quietWhileDriving),
            contacts = splitContacts(p.getString("contacts", null)),
            mapsSideBySide = p.getBoolean("maps_side_by_side", d.mapsSideBySide),
            floatingBar = p.getBoolean("floating_bar", d.floatingBar),
        )
    }

    fun write(context: Context, s: DriveSettings) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString("maps", s.maps.name)
            .putString("home", s.home)
            .putString("work", s.work)
            .putString("unit", s.unit.name)
            .putString("shade", s.shade.name)
            .putString("favourites", joinFavourites(s.favourites))
            .putString("car_address", s.carAddress)
            .putString("car_name", s.carName)
            .putBoolean("open_with_car", s.openWithCar)
            .putBoolean("close_with_car", s.closeWithCar)
            .putBoolean("read_aloud", s.readAloud)
            .putBoolean("auto_reply", s.autoReply)
            .putString("auto_reply_text", s.autoReplyText)
            .putString("auto_reply_muted", s.autoReplyMuted.joinToString(","))
            .putBoolean("quiet_while_driving", s.quietWhileDriving)
            .putString("contacts", joinContacts(s.contacts))
            .putBoolean("maps_side_by_side", s.mapsSideBySide)
            .putBoolean("floating_bar", s.floatingBar)
            .apply()
    }
}
