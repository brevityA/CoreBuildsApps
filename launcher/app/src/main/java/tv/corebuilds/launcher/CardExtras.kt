package tv.corebuilds.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Nova's swipe actions on a remote: double-press OK on an app's card for a
 * second thing it does (another app, an input, a Core panel). Only cards with
 * one wait for a second press, so every other card still opens at once.
 */
internal object CardShortcuts {
    private const val FILE = "card_extras"
    private const val KEY = "double_press"
    /** How long a card with a shortcut waits for the second press. */
    const val WINDOW_MS = 320L

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun all(context: Context): Map<String, KeyAction> = try {
        val o = JSONObject(prefs(context).getString(KEY, null) ?: "{}")
        o.keys().asSequence().mapNotNull { k -> KeyAction.parse(o.getString(k))?.let { k to it } }.toMap()
    } catch (_: Exception) {
        emptyMap()
    }

    fun find(context: Context, packageName: String): KeyAction? = all(context)[packageName]

    fun set(context: Context, packageName: String, action: KeyAction?) {
        val o = JSONObject()
        (all(context) - packageName).forEach { (k, v) -> o.put(k, v.stored) }
        if (action != null && action != KeyAction.Nothing) o.put(packageName, action.stored)
        prefs(context).edit().putString(KEY, o.toString()).apply()
    }
}

/**
 * Action Launcher's Covers, for a remote: one favourite card holds a stack of
 * apps. OK opens the card's own app; Down opens the stack under it. The rows
 * stay one card long for a whole family of apps ("Sport", "Kids").
 */
internal object AppStacks {
    private const val FILE = "card_extras"
    private const val KEY = "stacks"
    const val MAX = 8

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Card app → the other apps in its stack, in order. */
    fun all(context: Context): Map<String, List<String>> = try {
        val o = JSONObject(prefs(context).getString(KEY, null) ?: "{}")
        o.keys().asSequence().associateWith { k -> o.getJSONArray(k).let { a -> (0 until a.length()).map { a.getString(it) } } }
            .filterValues { it.isNotEmpty() }
    } catch (_: Exception) {
        emptyMap()
    }

    fun of(context: Context, packageName: String): List<String> = all(context)[packageName].orEmpty()

    fun set(context: Context, packageName: String, members: List<String>) {
        val o = JSONObject()
        all(context).forEach { (k, v) -> if (k != packageName) o.put(k, JSONArray(v)) }
        val clean = members.filter { it != packageName }.distinct().take(MAX)
        if (clean.isNotEmpty()) o.put(packageName, JSONArray(clean))
        prefs(context).edit().putString(KEY, o.toString()).apply()
    }

    /** Adds or takes away one app; returns the new stack. */
    fun toggle(context: Context, packageName: String, member: String): List<String> {
        val now = of(context, packageName)
        val next = if (member in now) now - member else (now + member)
        set(context, packageName, next)
        return of(context, packageName)
    }
}

/**
 * What an app's scene sets while it is in front: the volume, the sleep timer
 * and frame-rate matching. Core Keys sees the app come to the front, applies
 * the scene, and puts the TV back as it was when you leave it.
 */
internal data class Scene(
    /** Media volume, 0..100 % of the TV's maximum; null leaves it. */
    val volume: Int? = null,
    /** Minutes before the TV sleeps; 0 = never; null leaves it. Needs the adb grant. */
    val sleepMinutes: Int? = null,
    /** 0 never, 1 seamless only, 2 always; null leaves it. Needs the adb grant. */
    val frameRate: Int? = null,
) {
    val isEmpty get() = volume == null && sleepMinutes == null && frameRate == null

    fun toJson(): JSONObject = JSONObject().apply {
        volume?.let { put("vol", it) }
        sleepMinutes?.let { put("sleep", it) }
        frameRate?.let { put("fr", it) }
    }

    companion object {
        fun from(o: JSONObject) = Scene(
            volume = if (o.has("vol")) o.getInt("vol").coerceIn(0, 100) else null,
            sleepMinutes = if (o.has("sleep")) o.getInt("sleep").coerceAtLeast(0) else null,
            frameRate = if (o.has("fr")) o.getInt("fr").coerceIn(0, 2) else null,
        )
    }
}

internal object Scenes {
    private const val FILE = "card_extras"
    private const val KEY = "scenes"

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun all(context: Context): Map<String, Scene> = try {
        val o = JSONObject(prefs(context).getString(KEY, null) ?: "{}")
        o.keys().asSequence().associateWith { Scene.from(o.getJSONObject(it)) }.filterValues { !it.isEmpty }
    } catch (_: Exception) {
        emptyMap()
    }

    fun of(context: Context, packageName: String): Scene = all(context)[packageName] ?: Scene()

    fun set(context: Context, packageName: String, scene: Scene) {
        val o = JSONObject()
        all(context).forEach { (k, v) -> if (k != packageName) o.put(k, v.toJson()) }
        if (!scene.isEmpty) o.put(packageName, scene.toJson())
        prefs(context).edit().putString(KEY, o.toString()).apply()
    }

    /**
     * Key service side. [front] is the app now in front. Applies its scene,
     * first remembering the TV's own values; leaving for an app without a
     * scene puts them back. [read] and [write] reach the TV (volume, settings).
     */
    class Player(private val read: (Setting) -> Int?, private val write: (Setting, Int) -> Unit) {
        enum class Setting { VOLUME, SLEEP, FRAME_RATE }
        private val saved = HashMap<Setting, Int>()
        var playing: String? = null
            private set

        fun onFront(front: String, scene: Scene?) {
            if (front == playing) return
            if (scene == null || scene.isEmpty) {
                restore()
                playing = null
                return
            }
            val wanted = buildMap {
                scene.volume?.let { put(Setting.VOLUME, it) }
                scene.sleepMinutes?.let { put(Setting.SLEEP, it) }
                scene.frameRate?.let { put(Setting.FRAME_RATE, it) }
            }
            // Moving between two scenes: settings the new one leaves go back first.
            (saved.keys - wanted.keys).toList().forEach { s -> saved.remove(s)?.let { write(s, it) } }
            for ((s, v) in wanted) {
                if (s !in saved) read(s)?.let { saved[s] = it }
                write(s, v)
            }
            playing = front
        }

        fun restore() {
            saved.forEach { (s, v) -> write(s, v) }
            saved.clear()
        }
    }
}

/**
 * An app's own page: the name its card shows and how it opens. Both are
 * per package; an app with neither follows Home's settings.
 */
internal object AppTweaks {
    private const val FILE = "card_extras"
    private const val KEY_NAMES = "names"
    private const val KEY_LAUNCH = "launch"
    const val NAME_MAX = 40

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun read(context: Context, key: String): Map<String, String> = try {
        val o = JSONObject(prefs(context).getString(key, null) ?: "{}")
        o.keys().asSequence().associateWith { o.getString(it) }.filterValues { it.isNotBlank() }
    } catch (_: Exception) {
        emptyMap()
    }

    private fun write(context: Context, key: String, packageName: String, value: String?) {
        val o = JSONObject()
        read(context, key).forEach { (k, v) -> if (k != packageName) o.put(k, v) }
        if (!value.isNullOrBlank()) o.put(packageName, value)
        prefs(context).edit().putString(key, o.toString()).apply()
    }

    /** Names the user gave apps, by package. */
    fun names(context: Context): Map<String, String> = read(context, KEY_NAMES)

    /** A name as typed: one line, spaces tidied, at most [NAME_MAX] characters; blank means the app's own. */
    fun cleanName(typed: String): String = typed.replace(Regex("\\s+"), " ").trim().take(NAME_MAX).trim()

    /** Sets [packageName]'s name; blank, or the app's own [original], clears it. */
    fun setName(context: Context, packageName: String, typed: String, original: String) {
        val name = cleanName(typed)
        write(context, KEY_NAMES, packageName, name.takeIf { it.isNotEmpty() && it != original })
    }

    /** Opening styles chosen per app; an app not here opens the way Look says. */
    fun launches(context: Context): Map<String, LaunchStyle> =
        read(context, KEY_LAUNCH).mapNotNull { (k, v) -> LaunchStyle.entries.firstOrNull { it.name == v }?.let { k to it } }.toMap()

    @Volatile private var launchCache: Map<String, LaunchStyle>? = null

    /** [packageName]'s own opening style, or null to follow Look; read once, then kept. */
    fun launch(context: Context, packageName: String): LaunchStyle? =
        (launchCache ?: launches(context).also { launchCache = it })[packageName]

    fun setLaunch(context: Context, packageName: String, style: LaunchStyle?) {
        write(context, KEY_LAUNCH, packageName, style?.name)
        launchCache = null
    }

    /** After a restore: read the openings again. */
    fun reset() { launchCache = null }
}
