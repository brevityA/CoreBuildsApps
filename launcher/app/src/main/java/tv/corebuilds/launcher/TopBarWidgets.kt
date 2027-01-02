package tv.corebuilds.launcher

import android.content.ComponentName
import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.TimeZone

/** How the clock in the top bar looks. */
internal enum class ClockStyle { CAPSULE, LARGE, MINIMAL }

/** The Core Builds mark and wordmark in the top bar: tinted from the wallpaper, Core's own colours, or hidden. */
internal enum class BrandMark { ADAPTIVE, CLASSIC, OFF }

/** Where the weather sits in the top bar. */
internal enum class WeatherPlace { LEFT, CENTRE, RIGHT }

/** The clock everywhere in Core. Automatic follows the TV, but many TVs have no such setting of their own. */
internal enum class HourFormat { AUTO, H12, H24 }

/** How Core writes a time of day, from the setting read last ([LauncherPreferences] keeps [mode] up to date). */
internal object CoreTime {
    @Volatile var mode = HourFormat.AUTO

    fun is24(context: Context): Boolean = when (mode) {
        HourFormat.AUTO -> android.text.format.DateFormat.is24HourFormat(context)
        HourFormat.H12 -> false
        HourFormat.H24 -> true
    }

    fun format(context: Context): java.text.DateFormat = if (mode == HourFormat.AUTO) android.text.format.DateFormat.getTimeFormat(context)
        else Locale.getDefault().let { java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(it, if (mode == HourFormat.H24) "Hmm" else "hmma"), it) }
}

/** Automatic follows the region (Fahrenheit only where it is the everyday unit). */
internal enum class TempUnit { AUTO, CELSIUS, FAHRENHEIT }

/** Current conditions for the top bar. */
internal data class Weather(val celsius: Double, val code: Int) {
    fun fahrenheit(unit: TempUnit) = when (unit) {
        TempUnit.CELSIUS -> false
        TempUnit.FAHRENHEIT -> true
        TempUnit.AUTO -> WeatherStore.regionFahrenheit()
    }

    /** "21°" or "70°", whole degrees in the chosen unit. */
    fun degrees(unit: TempUnit): Int = Math.round(if (fahrenheit(unit)) celsius * 9 / 5 + 32 else celsius).toInt()

    fun shortUnit(unit: TempUnit) = if (fahrenheit(unit)) "°F" else "°C"

    /** A short word for WMO weather [code]. */
    /** The condition in the TV's language, or null for a code Open-Meteo did not name. */
    fun label(context: android.content.Context): String = when (code) {
        0 -> R.string.weather_clear
        1, 2 -> R.string.weather_partly_cloudy
        3 -> R.string.weather_cloudy
        45, 48 -> R.string.weather_fog
        in 51..57 -> R.string.weather_drizzle
        in 61..67, in 80..82 -> R.string.weather_rain
        in 71..77, 85, 86 -> R.string.weather_snow
        in 95..99 -> R.string.weather_storm
        else -> 0
    }.let { if (it == 0) "" else context.getString(it) }

    /** A single symbol for the condition (drawn by the system emoji font). */
    fun symbol(): String = when (code) {
        0 -> "☀"
        1, 2 -> "⛅"
        3, 45, 48 -> "☁"
        in 51..67, in 80..82 -> "🌧"
        in 71..77, 85, 86 -> "❄"
        in 95..99 -> "⚡"
        else -> ""
    }
}

/** A place the weather is for: what the user typed (or the time zone city) found on a map. */
internal data class WeatherSpot(val label: String, val lat: Float, val lon: Float)

/**
 * Weather from Open-Meteo (no account, no key). The place is the one set in
 * Top bar › Weather location (a city, "City, State", or a postcode), or else
 * the TV's own time zone city ("Europe/London" is London). The only things
 * sent are that place name, once, to find its coordinates, then those
 * coordinates rounded to a tenth of a degree. Refreshed at most every 30 minutes.
 */
internal object WeatherStore {
    private const val PREFS = "weather"
    private const val FRESH_MS = 30 * 60_000L
    private const val RECENT_MS = 3 * 3_600_000L

    fun cached(context: Context): Weather? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // "tc" is Celsius; the older "t" could be either unit, so it is not trusted.
        if (!p.contains("tc")) return null
        return Weather(p.getFloat("tc", 0f).toDouble(), p.getInt("c", -1))
    }

    fun fresh(context: Context): Boolean {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Saved by a version that did not ask for the days: asked for again now, not in half an hour.
        val old = p.getString("outlook", null)?.let { it.count { c -> c == ';' } < 3 } == true
        return p.contains("tc") && !old && WallClock.within(System.currentTimeMillis(), p.getLong("at", 0), FRESH_MS)
    }

    /** The place the last reading was for, or null before there has been one. */
    fun spot(context: Context): WeatherSpot? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lat = p.getFloat("lat", Float.NaN)
        val lon = p.getFloat("lon", Float.NaN)
        return if (lat.isNaN() || lon.isNaN()) null else WeatherSpot(p.getString("label", null).orEmpty(), lat, lon)
    }

    /** The last reading, unless it is too old to call the weather now. */
    fun recent(context: Context): Weather? = cached(context)?.takeIf {
        System.currentTimeMillis() - context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("at", 0) < RECENT_MS
    }

    fun regionFahrenheit() = Locale.getDefault().country in setOf("US", "LR", "MM", "BS", "BZ", "KY", "PW")

    /** Today's high and low and the coming hours (hour of day, °C), from the last load. */
    data class Outlook(
        val highC: Double, val lowC: Double, val hours: List<Pair<Int, Double>>,
        /** The sky for each of [hours], in step with it; empty in a reading an older version saved. */
        val codes: List<Int> = emptyList(),
        /** The days after today. */
        val days: List<Day> = emptyList(),
    ) {
        fun stored(): String = "$highC;$lowC;" + hours.withIndex().joinToString(",") { (i, h) -> "${h.first}:${h.second}" + codes.getOrNull(i)?.let { ":$it" }.orEmpty() } +
            ";" + days.joinToString(",") { "${it.epochDay}:${it.code}:${it.highC}:${it.lowC}" }

        companion object {
            fun parse(s: String?): Outlook? = try {
                val parts = s?.split(';') ?: emptyList()
                if (parts.size !in 3..4) null else {
                    val hours = parts[2].split(',').filter { it.isNotBlank() }.map { it.split(':') }
                    Outlook(parts[0].toDouble(), parts[1].toDouble(), hours.map { it[0].toInt() to it[1].toDouble() },
                        hours.mapNotNull { it.getOrNull(2)?.toInt() }.takeIf { it.size == hours.size }.orEmpty(),
                        parts.getOrNull(3).orEmpty().split(',').filter { it.isNotBlank() }.map { it.split(':') }.map { Day(it[0].toLong(), it[1].toInt(), it[2].toDouble(), it[3].toDouble()) }
                            // A day no calendar has would crash Home each time it drew the saved forecast.
                            .filter { it.epochDay in 0L..100_000L })
                }
            } catch (_: NumberFormatException) {
                null
            } catch (_: IndexOutOfBoundsException) {
                null
            }
        }
    }

    data class Day(val epochDay: Long, val code: Int, val highC: Double, val lowC: Double)

    fun outlook(context: Context): Outlook? =
        Outlook.parse(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("outlook", null))

    /** Open-Meteo's daily and hourly blocks; times are local to the place ("2026-12-12T14:00"). Null if either is missing. */
    fun outlookOf(json: JSONObject): Outlook? = try {
        val daily = json.getJSONObject("daily")
        val hourly = json.getJSONObject("hourly")
        val times = hourly.getJSONArray("time")
        val temps = hourly.getJSONArray("temperature_2m")
        Outlook(
            daily.getJSONArray("temperature_2m_max").getDouble(0),
            daily.getJSONArray("temperature_2m_min").getDouble(0),
            (0 until minOf(times.length(), temps.length())).map { i -> times.getString(i).substring(11, 13).toInt() to temps.getDouble(i) },
            hourly.optJSONArray("weather_code")?.let { c -> (0 until minOf(times.length(), temps.length())).map { i -> c.optInt(i, -1) } }.orEmpty(),
            daysOf(daily),
        )
    } catch (_: Exception) {
        null
    }

    private fun daysOf(daily: JSONObject): List<Day> {
        val dates = daily.optJSONArray("time") ?: return emptyList()
        val codes = daily.optJSONArray("weather_code") ?: return emptyList()
        val high = daily.getJSONArray("temperature_2m_max")
        val low = daily.getJSONArray("temperature_2m_min")
        return (1 until minOf(dates.length(), codes.length(), high.length(), low.length())).map { i ->
            Day(java.time.LocalDate.parse(dates.getString(i)).toEpochDay(), codes.optInt(i, -1), high.getDouble(i), low.getDouble(i))
        }
    }

    /** The place the shown weather is for ("Springfield, Ohio, US"), once found. */
    fun spotLabel(context: Context): String? = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("label", null)

    /** The new place takes over at once: the old place's reading is dropped. */
    fun forget(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("key").remove("zone").remove("lat").remove("lon").remove("label")
            .remove("tc").remove("c").remove("at").remove("outlook").apply()
    }

    /** The time zone's city: "America/Los_Angeles" is "Los Angeles". Null for GMT, UTC and Etc/ zones, which name no place. */
    fun zoneCity(zone: String = TimeZone.getDefault().id): String? =
        zone.takeIf { '/' in it && !it.startsWith("Etc/") }?.substringAfterLast('/')?.replace('_', ' ')

    /**
     * "Springfield, OH" → ("Springfield", "OH"); "90210" → ("90210", null).
     * The part after the first comma picks among places with the same name.
     */
    fun split(typed: String): Pair<String, String?> {
        val name = typed.substringBefore(',').trim()
        val qualifier = typed.substringAfter(',', "").trim().takeIf { it.isNotEmpty() }
        return name to qualifier
    }

    /**
     * The result the qualifier means: it matches the state or region, the country,
     * the country code, or a US state's two letters. With no qualifier, or none that
     * matches, the geocoder's own first (most likely) result.
     */
    fun pick(results: List<Map<String, String?>>, qualifier: String?): Map<String, String?>? {
        if (results.isEmpty()) return null
        val q = qualifier?.lowercase(Locale.ROOT)?.trim() ?: return results.first()
        val state = US_STATES[q.uppercase(Locale.ROOT)]?.lowercase(Locale.ROOT)
        return results.firstOrNull { r ->
            val admin = r["admin1"]?.lowercase(Locale.ROOT)
            val country = r["country"]?.lowercase(Locale.ROOT)
            val code = r["country_code"]?.lowercase(Locale.ROOT)
            admin == state && state != null || admin?.startsWith(q) == true || country?.startsWith(q) == true || code == q
        } ?: results.first()
    }

    fun label(r: Map<String, String?>): String =
        listOfNotNull(r["name"], r["admin1"]?.takeIf { it != r["name"] }, r["country_code"]).joinToString(", ")

    /** Network: finds a typed place. Null when nothing matches or offline. */
    fun find(typed: String): WeatherSpot? = try {
        val (name, qualifier) = split(typed)
        if (name.length < 2) null else {
            val geo = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=10&name=" + URLEncoder.encode(name, "UTF-8")))
            val list = geo.optJSONArray("results")
            val results = (0 until (list?.length() ?: 0)).map { i ->
                val o = list!!.getJSONObject(i)
                mapOf(
                    "name" to o.optString("name").ifEmpty { null },
                    "admin1" to o.optString("admin1").ifEmpty { null },
                    "country" to o.optString("country").ifEmpty { null },
                    "country_code" to o.optString("country_code").ifEmpty { null },
                    "lat" to o.getDouble("latitude").toString(),
                    "lon" to o.getDouble("longitude").toString(),
                )
            }
            pick(results, qualifier)?.let { r ->
                WeatherSpot(
                    label(r),
                    (Math.round(r["lat"]!!.toDouble() * 10) / 10.0).toFloat(),
                    (Math.round(r["lon"]!!.toDouble() * 10) / 10.0).toFloat(),
                )
            }
        }
    } catch (_: Exception) {
        null
    }

    /** Network: off the main thread. Null when offline or the place is unknown. [place] blank = the time zone city. */
    fun load(context: Context, place: String): Weather? = try {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val typed = place.trim()
        val key = if (typed.isEmpty()) "zone:" + TimeZone.getDefault().id else "place:" + typed.lowercase(Locale.ROOT)
        var lat = p.getFloat("lat", Float.NaN)
        var lon = p.getFloat("lon", Float.NaN)
        if (p.getString("key", null) != key || lat.isNaN()) {
            val spot = find(typed.ifEmpty { zoneCity() ?: error("time zone names no place") }) ?: error("place not found")
            lat = spot.lat
            lon = spot.lon
            p.edit().putString("key", key).putFloat("lat", lat).putFloat("lon", lon).putString("label", spot.label).apply()
        }
        // Always Celsius: the unit is a display choice, so switching it needs no new request.
        // The same request also brings the next hours and days, for the Clock & weather and Weather widgets.
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code" +
            "&hourly=temperature_2m,weather_code&forecast_hours=6&daily=weather_code,temperature_2m_max,temperature_2m_min&forecast_days=6&timezone=auto"
        val json = JSONObject(get(url))
        val current = json.getJSONObject("current")
        val w = Weather(current.getDouble("temperature_2m"), current.getInt("weather_code"))
        val e = p.edit().remove("t").remove("u").putFloat("tc", w.celsius.toFloat()).putInt("c", w.code).putLong("at", System.currentTimeMillis())
        e.putString("outlook", outlookOf(json)?.stored()).apply()
        w
    } catch (_: Exception) {
        null
    }

    private val US_STATES = mapOf(
        "AL" to "Alabama", "AK" to "Alaska", "AZ" to "Arizona", "AR" to "Arkansas", "CA" to "California",
        "CO" to "Colorado", "CT" to "Connecticut", "DE" to "Delaware", "DC" to "District of Columbia", "FL" to "Florida",
        "GA" to "Georgia", "HI" to "Hawaii", "ID" to "Idaho", "IL" to "Illinois", "IN" to "Indiana",
        "IA" to "Iowa", "KS" to "Kansas", "KY" to "Kentucky", "LA" to "Louisiana", "ME" to "Maine",
        "MD" to "Maryland", "MA" to "Massachusetts", "MI" to "Michigan", "MN" to "Minnesota", "MS" to "Mississippi",
        "MO" to "Missouri", "MT" to "Montana", "NE" to "Nebraska", "NV" to "Nevada", "NH" to "New Hampshire",
        "NJ" to "New Jersey", "NM" to "New Mexico", "NY" to "New York", "NC" to "North Carolina", "ND" to "North Dakota",
        "OH" to "Ohio", "OK" to "Oklahoma", "OR" to "Oregon", "PA" to "Pennsylvania", "RI" to "Rhode Island",
        "SC" to "South Carolina", "SD" to "South Dakota", "TN" to "Tennessee", "TX" to "Texas", "UT" to "Utah",
        "VT" to "Vermont", "VA" to "Virginia", "WA" to "Washington", "WV" to "West Virginia", "WI" to "Wisconsin", "WY" to "Wyoming",
    )

    private fun get(url: String): String {
        val parsed = URL(url)
        require(parsed.protocol == "https" && parsed.host in setOf("api.open-meteo.com", "geocoding-api.open-meteo.com"))
        val c = parsed.openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 10000
        c.instanceFollowRedirects = false
        try {
            if (c.responseCode != 200) error("HTTP ${c.responseCode}")
            return String(c.inputStream.use(InputStream::readBytes))
        } finally {
            c.disconnect()
        }
    }
}

/**
 * Lives in the Core Keys add-on: Android only shares media sessions with an
 * enabled notification listener. It reads no notifications. While allowed it
 * publishes what is playing (title, subtitle, app, playing or paused) into the
 * launcher's [Bridge.NOW_PLAYING] file, which the top bar reads.
 */
class MediaListener : NotificationListenerService() {
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val watched = HashMap<MediaSession.Token, MediaController.Callback>()
    private var sessions: MediaSessionManager? = null

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Bridge.wrap(base))

    private val onSessions = MediaSessionManager.OnActiveSessionsChangedListener { list -> follow(list.orEmpty()) }

    override fun onListenerConnected() {
        super.onListenerConnected()
        val msm = getSystemService(MediaSessionManager::class.java) ?: return
        sessions = msm
        try {
            msm.addOnActiveSessionsChangedListener(onSessions, NowPlayingReader.component(this), main)
            follow(msm.getActiveSessions(NowPlayingReader.component(this)))
        } catch (_: SecurityException) {
        }
    }

    override fun onListenerDisconnected() {
        try { sessions?.removeOnActiveSessionsChangedListener(onSessions) } catch (_: RuntimeException) {}
        follow(emptyList())
        super.onListenerDisconnected()
    }

    private fun follow(list: List<MediaController>) {
        val now = list.associateBy { it.sessionToken }
        watched.keys.filter { it !in now }.forEach { watched.remove(it) }
        for ((token, c) in now) if (token !in watched) {
            val cb = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: android.media.MediaMetadata?) = publish()
                override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
            }
            c.registerCallback(cb, main)
            watched[token] = cb
        }
        publish()
    }

    private fun publish() {
        val now = NowPlayingReader.read(this)
        val e = getSharedPreferences(Bridge.NOW_PLAYING, MODE_PRIVATE).edit().clear()
        if (now != null) e.putString("title", now.title).putString("sub", now.subtitle).putString("pkg", now.packageName).putBoolean("playing", now.playing)
        e.apply()
    }
}

/** What is playing now, from the active media sessions. */
internal data class NowPlaying(val title: String, val subtitle: String?, val packageName: String, val playing: Boolean)

internal object NowPlayingReader {
    fun component(context: Context) = ComponentName(context, MediaListener::class.java)

    /** False until the add-on's media listener is allowed. */
    fun allowed(context: Context): Boolean = Bridge.mediaOn(context)

    /** In the launcher: what the add-on last published; null when nothing has media or access is off. */
    fun current(context: Context): NowPlaying? {
        if (!allowed(context)) return null
        val p = context.getSharedPreferences(Bridge.NOW_PLAYING, Context.MODE_PRIVATE)
        val title = p.getString("title", null) ?: return null
        return NowPlaying(title, p.getString("sub", null), p.getString("pkg", "").orEmpty(), p.getBoolean("playing", false))
    }

    /** In the add-on: the playing session, else the most recent paused one with a title. */
    fun read(context: Context): NowPlaying? = try {
        val sessions = context.getSystemService(MediaSessionManager::class.java)?.getActiveSessions(component(context)).orEmpty()
        val withTitle = sessions.mapNotNull { c ->
            val meta = c.metadata ?: return@mapNotNull null
            val title = meta.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)
                ?: meta.getString(android.media.MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: return@mapNotNull null
            val sub = subtitle(title, meta.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)
                ?: meta.getString(android.media.MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE))
            NowPlaying(title, sub, c.packageName, c.playbackState?.state == PlaybackState.STATE_PLAYING)
        }
        withTitle.firstOrNull { it.playing } ?: withTitle.firstOrNull()
    } catch (_: SecurityException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    /** The second line under [title]: none when blank, or when it only repeats the title (a radio station named as both, as Stadium Sync 3.121 does). */
    fun subtitle(title: String, sub: String?): String? =
        sub?.takeUnless { it.isBlank() || it.trim().equals(title.trim(), ignoreCase = true) }
}
