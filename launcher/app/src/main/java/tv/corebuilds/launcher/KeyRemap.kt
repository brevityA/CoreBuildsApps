package tv.corebuilds.launcher

import android.content.Context
import android.view.KeyEvent
import java.util.Locale

/** A short press, two quick presses, or holding the button down. */
internal enum class Press { SHORT, LONG, DOUBLE }

/** What a remapped button does. Stored as a short string ("app:com.netflix.ninja", "qs", ...). */
internal sealed class KeyAction(val stored: String) {
    object Nothing : KeyAction("none")
    object CoreHome : KeyAction("home")
    object QuickSettings : KeyAction("qs")
    object Customise : KeyAction("customise")
    object AppSwitcher : KeyAction("switcher")
    object LiveGuide : KeyAction("live")
    object Back : KeyAction("back")
    object RecentApps : KeyAction("recents")
    object Notifications : KeyAction("notifications")
    object PlayPause : KeyAction("playpause")
    object Mute : KeyAction("mute")
    class OpenApp(val packageName: String) : KeyAction("app:$packageName")
    class Input(val id: String) : KeyAction("input:$id")

    override fun equals(other: Any?) = other is KeyAction && other.stored == stored
    override fun hashCode() = stored.hashCode()

    companion object {
        val SIMPLE = listOf(CoreHome, QuickSettings, Customise, AppSwitcher, LiveGuide, Back, RecentApps, Notifications, PlayPause, Mute, Nothing)

        fun parse(value: String): KeyAction? = when {
            value.startsWith("app:") -> OpenApp(value.removePrefix("app:"))
            value.startsWith("input:") -> Input(value.removePrefix("input:"))
            else -> SIMPLE.firstOrNull { it.stored == value }
        }
    }
}

/** One remapped button: its key code, the press, the action, and the one app it applies in (null: everywhere). */
internal data class KeyMapping(val keyCode: Int, val press: Press, val action: KeyAction, val app: String? = null)

/**
 * Button Mapper's job, inside the launcher: any remote button that reaches
 * the Core key service can open an app, an input or a Core panel, on a short
 * press and on a hold. The D-pad and OK are never remapped, so the remote can
 * always find its way back. The mappings live in one small preferences file
 * that the key service (in the Core Keys add-on, over [Bridge]) and the
 * Customise panel share.
 */
internal object KeyRemap {
    const val FILE = "key_remap"
    private const val KEY = "mappings"
    const val HOLD_MS = 550L
    /** How long after a release a second press still counts as a double press. */
    const val DOUBLE_MS = 300L

    /** While the Customise panel is learning a button, the next press goes here instead of acting. */
    @Volatile var learner: ((KeyEvent) -> Unit)? = null

    /**
     * Has the system a recents screen to show? Not on a TV (Google TV, Android TV): Android's own
     * Recents action does nothing there, so Core's App switcher stands in.
     */
    fun systemRecents(context: Context): Boolean =
        !context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)

    /** Buttons that stay as they are: navigation must always work. */
    fun learnable(keyCode: Int) = keyCode !in setOf(
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_UNKNOWN,
    )

    @Volatile private var cache: List<KeyMapping>? = null

    /** The file changed in another process (the Core Keys add-on reads the launcher's): read it again. */
    fun forget() { cache = null }

    fun all(context: Context): List<KeyMapping> = cache ?: context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        .getString(KEY, "").orEmpty().lines().mapNotNull { line ->
            parseLine(line)
        }.also { cache = it }

    /** "code TAB press TAB action", with a fourth field naming the one app it applies in. */
    internal fun parseLine(line: String): KeyMapping? {
        val p = line.split('\t')
        if (p.size != 3 && p.size != 4) return null
        val code = p[0].toIntOrNull() ?: return null
        val press = Press.entries.firstOrNull { it.name == p[1] } ?: return null
        val app = p.getOrNull(3)?.takeIf { it.isNotBlank() }
        return KeyAction.parse(p[2])?.let { KeyMapping(code, press, it, app) }
    }

    internal fun line(m: KeyMapping) = "${m.keyCode}\t${m.press.name}\t${m.action.stored}" + (m.app?.let { "\t$it" } ?: "")

    /**
     * The action for (key, press) with [front] in front: that app's own mapping first, then the
     * everywhere one. With [exact], only the mapping for exactly that scope (the settings pages).
     */
    fun find(context: Context, keyCode: Int, press: Press, front: String? = null, exact: Boolean = false): KeyAction? =
        pick(all(context), keyCode, press, front, exact)

    internal fun pick(all: List<KeyMapping>, keyCode: Int, press: Press, front: String?, exact: Boolean = false): KeyAction? {
        val mine = all.filter { it.keyCode == keyCode && it.press == press }
        if (exact) return mine.firstOrNull { it.app == front }?.action
        return (front?.let { f -> mine.firstOrNull { it.app == f } } ?: mine.firstOrNull { it.app == null })?.action
    }

    /** True when the button does something other than normal with [front] in front (null: any app). */
    fun hasAny(context: Context, keyCode: Int, front: String? = null) =
        all(context).any { it.keyCode == keyCode && (it.app == null || front == null || it.app == front) }

    /** The apps that have their own mapping for [keyCode]. */
    fun apps(context: Context, keyCode: Int): List<String> = all(context).filter { it.keyCode == keyCode }.mapNotNull { it.app }.distinct()

    /** Sets [action] for (key, press) in [app] (null: everywhere), or with null puts it back to normal. */
    fun set(context: Context, keyCode: Int, press: Press, action: KeyAction?, app: String? = null) {
        val next = all(context).filterNot { it.keyCode == keyCode && it.press == press && it.app == app } +
            listOfNotNull(action?.let { KeyMapping(keyCode, press, it, app) })
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString(KEY, next.joinToString("\n", transform = ::line))
            .apply()
        cache = next
    }

    /** Puts every press of [keyCode] in [app] back to normal (null: the everywhere mappings). */
    fun reset(context: Context, keyCode: Int, app: String?) = Press.entries.forEach { set(context, keyCode, it, null, app) }

    fun clearAll(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().clear().apply()
        cache = emptyList()
    }

    /** The buttons that have a mapping, in the order they were first set. */
    fun keys(context: Context): List<Int> = all(context).map { it.keyCode }.distinct()

    /** A readable name: the XGIMI gear is "Settings (gear)", the rest from Android's key names. */
    fun keyName(keyCode: Int): String = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_6, KeyEvent.KEYCODE_SETTINGS -> "Settings (gear)"
        KeyEvent.KEYCODE_HOME -> "Home"
        KeyEvent.KEYCODE_BACK -> "Back"
        KeyEvent.KEYCODE_MENU -> "Menu"
        KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_ASSIST, KeyEvent.KEYCODE_VOICE_ASSIST -> "Assistant / microphone"
        KeyEvent.KEYCODE_TV_INPUT -> "Input"
        KeyEvent.KEYCODE_GUIDE -> "Guide"
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> "Play / pause"
        KeyEvent.KEYCODE_VOLUME_MUTE -> "Mute"
        KeyEvent.KEYCODE_PROG_RED -> "Red"
        KeyEvent.KEYCODE_PROG_GREEN -> "Green"
        KeyEvent.KEYCODE_PROG_YELLOW -> "Yellow"
        KeyEvent.KEYCODE_PROG_BLUE -> "Blue"
        else -> KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_").split('_')
            .joinToString(" ") { it.lowercase(Locale.ROOT).replaceFirstChar(Char::uppercase) }
    }

    /**
     * Every button Core Keys acts on, by name: Home while Core keeps it, the Settings button,
     * and each button with a mapping. Everything else goes on to the TV untouched; the Status
     * page says so, so a user can see voice, volume and app buttons are not Core's.
     */
    fun taken(mappings: List<KeyMapping>, homeKept: Boolean): List<String> = buildList {
        if (homeKept) add(keyName(KeyEvent.KEYCODE_HOME))
        add(keyName(KeyEvent.KEYCODE_SETTINGS))
        mappings.map { it.keyCode }.distinct().sorted().forEach { add(keyName(it)) }
    }.distinct()

    /** True when the add-on's key service is switched on in Accessibility (it is what sees every button). */
    fun serviceOn(context: Context): Boolean = Bridge.keysOn(context)
}
