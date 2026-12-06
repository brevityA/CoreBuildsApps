package tv.corebuilds.launcher

import android.content.Context
import android.provider.Settings
import android.view.KeyEvent
import java.util.Locale

/** A short press, or holding the button down. */
internal enum class Press { SHORT, LONG }

/** What a remapped button does. Stored as a short string ("app:com.netflix.ninja", "qs", ...). */
internal sealed class KeyAction(val stored: String) {
    object Nothing : KeyAction("none")
    object CoreHome : KeyAction("home")
    object QuickSettings : KeyAction("qs")
    object Customise : KeyAction("customise")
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
        val SIMPLE = listOf(CoreHome, QuickSettings, Customise, Back, RecentApps, Notifications, PlayPause, Mute, Nothing)

        fun parse(value: String): KeyAction? = when {
            value.startsWith("app:") -> OpenApp(value.removePrefix("app:"))
            value.startsWith("input:") -> Input(value.removePrefix("input:"))
            else -> SIMPLE.firstOrNull { it.stored == value }
        }
    }
}

/** One remapped button: its key code, short or hold, and the action. */
internal data class KeyMapping(val keyCode: Int, val press: Press, val action: KeyAction)

/**
 * Button Mapper's job, inside the launcher: any remote button that reaches
 * the Core key service can open an app, an input or a Core panel, on a short
 * press and on a hold. The D-pad and OK are never remapped, so the remote can
 * always find its way back. The mappings live in one small preferences file
 * that the key service and the Customise panel share (same process).
 */
internal object KeyRemap {
    private const val PREFS = "key_remap"
    private const val KEY = "mappings"
    const val HOLD_MS = 550L

    /** While the Customise panel is learning a button, the next press goes here instead of acting. */
    @Volatile var learner: ((KeyEvent) -> Unit)? = null

    /** Buttons that stay as they are: navigation must always work. */
    fun learnable(keyCode: Int) = keyCode !in setOf(
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_UNKNOWN,
    )

    private var cache: List<KeyMapping>? = null

    fun all(context: Context): List<KeyMapping> = cache ?: context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(KEY, "").orEmpty().lines().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size != 3) return@mapNotNull null
            val code = p[0].toIntOrNull() ?: return@mapNotNull null
            val press = Press.entries.firstOrNull { it.name == p[1] } ?: return@mapNotNull null
            KeyAction.parse(p[2])?.let { KeyMapping(code, press, it) }
        }.also { cache = it }

    fun find(context: Context, keyCode: Int, press: Press): KeyAction? =
        all(context).firstOrNull { it.keyCode == keyCode && it.press == press }?.action

    fun hasAny(context: Context, keyCode: Int) = all(context).any { it.keyCode == keyCode }

    /** Sets [action] for (key, press), or with null puts the button back to normal. */
    fun set(context: Context, keyCode: Int, press: Press, action: KeyAction?) {
        val next = all(context).filterNot { it.keyCode == keyCode && it.press == press } +
            listOfNotNull(action?.let { KeyMapping(keyCode, press, it) })
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, next.joinToString("\n") { "${it.keyCode}\t${it.press.name}\t${it.action.stored}" })
            .apply()
        cache = next
    }

    fun clearAll(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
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

    /** True when the Core key service is switched on in Accessibility (it is what sees every button). */
    fun serviceOn(context: Context): Boolean =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.contains(context.packageName + "/") == true
}
