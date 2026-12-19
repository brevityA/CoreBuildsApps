package dev.corebuilds.drive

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
) {
    companion object {
        const val MAX_FAVOURITES = 8
    }
}

/** Plain SharedPreferences: a handful of values, no extra library. */
object DrivePrefs {
    private const val FILE = "drive"

    private inline fun <reified E : Enum<E>> parse(name: String?, default: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: default

    /** Favourites are stored as one line: package names cannot hold a comma. */
    fun joinFavourites(list: List<String>) = list.distinct().take(DriveSettings.MAX_FAVOURITES).joinToString(",")
    fun splitFavourites(text: String?) = text.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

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
            .apply()
    }
}
