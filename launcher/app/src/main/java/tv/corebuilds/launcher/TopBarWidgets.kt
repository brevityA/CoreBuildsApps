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

/** Where the weather sits in the top bar. */
internal enum class WeatherPlace { LEFT, CENTRE, RIGHT }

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
    fun label(): String = when (code) {
        0 -> "Clear"
        1, 2 -> "Partly cloudy"
        3 -> "Cloudy"
        45, 48 -> "Fog"
        in 51..57 -> "Drizzle"
        in 61..67, in 80..82 -> "Rain"
        in 71..77, 85, 86 -> "Snow"
        in 95..99 -> "Storm"
        else -> ""
    }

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

/**
 * Weather from Open-Meteo (no account, no key). The place is the TV's own
 * time zone city ("Europe/London" is London): the only thing sent is that
 * city name, once, to find its coordinates, then those coordinates rounded to
 * a tenth of a degree. Refreshed at most every 30 minutes.
 */
internal object WeatherStore {
    private const val PREFS = "weather"
    private const val FRESH_MS = 30 * 60_000L

    fun cached(context: Context): Weather? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // "tc" is Celsius; the older "t" could be either unit, so it is not trusted.
        if (!p.contains("tc")) return null
        return Weather(p.getFloat("tc", 0f).toDouble(), p.getInt("c", -1))
    }

    fun fresh(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains("tc") &&
        System.currentTimeMillis() - context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("at", 0) < FRESH_MS

    fun regionFahrenheit() = Locale.getDefault().country in setOf("US", "LR", "MM", "BS", "BZ", "KY", "PW")

    /** Network: off the main thread. Null when offline or the place is unknown. */
    fun load(context: Context): Weather? = try {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val zone = TimeZone.getDefault().id
        var lat = p.getFloat("lat", Float.NaN)
        var lon = p.getFloat("lon", Float.NaN)
        if (p.getString("zone", null) != zone || lat.isNaN()) {
            val city = zone.substringAfterLast('/').replace('_', ' ')
            val geo = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=1&name=" + URLEncoder.encode(city, "UTF-8")))
            val first = geo.getJSONArray("results").getJSONObject(0)
            lat = (Math.round(first.getDouble("latitude") * 10) / 10.0).toFloat()
            lon = (Math.round(first.getDouble("longitude") * 10) / 10.0).toFloat()
            p.edit().putString("zone", zone).putFloat("lat", lat).putFloat("lon", lon).apply()
        }
        // Always Celsius: the unit is a display choice, so switching it needs no new request.
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code"
        val current = JSONObject(get(url)).getJSONObject("current")
        val w = Weather(current.getDouble("temperature_2m"), current.getInt("weather_code"))
        p.edit().remove("t").remove("u").putFloat("tc", w.celsius.toFloat()).putInt("c", w.code).putLong("at", System.currentTimeMillis()).apply()
        w
    } catch (_: Exception) {
        null
    }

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
            val sub = meta.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)
                ?: meta.getString(android.media.MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            NowPlaying(title, sub, c.packageName, c.playbackState?.state == PlaybackState.STATE_PLAYING)
        }
        withTitle.firstOrNull { it.playing } ?: withTitle.firstOrNull()
    } catch (_: SecurityException) {
        null
    } catch (_: RuntimeException) {
        null
    }
}
