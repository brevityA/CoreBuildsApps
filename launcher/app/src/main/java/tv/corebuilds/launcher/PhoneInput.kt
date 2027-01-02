package tv.corebuilds.launcher

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The buttons the phone page has, and nothing else: a phone cannot send a key of its choosing. */
internal enum class PhoneKey(val code: Int) {
    UP(KeyEvent.KEYCODE_DPAD_UP), DOWN(KeyEvent.KEYCODE_DPAD_DOWN), LEFT(KeyEvent.KEYCODE_DPAD_LEFT), RIGHT(KeyEvent.KEYCODE_DPAD_RIGHT),
    OK(KeyEvent.KEYCODE_DPAD_CENTER), HOLD(KeyEvent.KEYCODE_DPAD_CENTER), BACK(KeyEvent.KEYCODE_BACK), HOME(KeyEvent.KEYCODE_HOME),
    PLAY(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE), LOUDER(KeyEvent.KEYCODE_VOLUME_UP), QUIETER(KeyEvent.KEYCODE_VOLUME_DOWN), MUTE(KeyEvent.KEYCODE_VOLUME_MUTE),
    ERASE(KeyEvent.KEYCODE_DEL), ENTER(KeyEvent.KEYCODE_ENTER);

    companion object {
        fun of(name: String) = entries.firstOrNull { it.name.lowercase() == name }
    }
}

/**
 * A key or words from the phone, sent where the remote's would go. In Core: to its window in
 * front, a PIN box included. In another app: through Core Keys, which from Android 13 on may move
 * the focus and type without seeing the screen; else through the TV's own debug connection, if
 * the user has set that up ([SelfAdb]). Off the main thread.
 */
internal object PhoneInput {
    enum class Result(val why: String) { DONE(""), NO_WAY("apps"), NO_FIELD("field"), LETTERS("letters"), BUSY("busy") }

    private val main = Handler(Looper.getMainLooper())

    fun key(app: Context, key: PhoneKey): Result {
        val audio = app.getSystemService(AudioManager::class.java)
        when (key) {
            PhoneKey.LOUDER -> audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            PhoneKey.QUIETER -> audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            PhoneKey.MUTE -> audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
            PhoneKey.PLAY -> for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) audio?.dispatchMediaKeyEvent(KeyEvent(action, key.code))
            else -> return inCore(app, key) ?: inApp(app, key)
        }
        return Result.DONE
    }

    /** Null when Core has no window in front. */
    private fun inCore(app: Context, key: PhoneKey): Result? = onMain {
        val root = windowInFront() ?: return@onMain null
        val field = root.findFocus() as? EditText
        when {
            key == PhoneKey.HOME -> app.startActivity(Bridge.launcherIntent(app).setAction(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_HOME).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            key == PhoneKey.ENTER && field != null -> field.onEditorAction((field.imeOptions and EditorInfo.IME_MASK_ACTION).let { if (it == EditorInfo.IME_ACTION_UNSPECIFIED) EditorInfo.IME_ACTION_DONE else it })
            // Not as a key: the TV keyboard takes that first, and ignores it until it has caught up with what was just put in.
            key == PhoneKey.ERASE && field != null -> erase(field)
            else -> press(root, key.code, held = key == PhoneKey.HOLD)
        }
        Result.DONE
    }

    /** The selection, or the character before the cursor, whole emoji included. */
    private fun erase(field: EditText) {
        val from = minOf(field.selectionStart, field.selectionEnd).coerceAtLeast(0)
        val to = maxOf(field.selectionStart, field.selectionEnd).coerceAtLeast(from)
        if (to > from) field.text.delete(from, to) else if (to > 0) field.text.delete(android.text.TextUtils.getOffsetBefore(field.text, to), to)
    }

    private fun inApp(app: Context, key: PhoneKey): Result {
        when (val r = throughKeys(Message.obtain(null, KEY, key.code, 0))) {
            null, Result.NO_WAY -> Unit
            else -> return r
        }
        return if (debug(app, if (key == PhoneKey.HOLD) "input keyevent --longpress ${key.code}" else "input keyevent ${key.code}")) Result.DONE else Result.NO_WAY
    }

    fun text(app: Context, text: String): Result {
        onMain {
            val root = windowInFront() ?: return@onMain null
            val field = root.findFocus() as? EditText
            when {
                field != null -> {
                    val from = minOf(field.selectionStart, field.selectionEnd).coerceAtLeast(0)
                    field.text.replace(from, maxOf(field.selectionStart, field.selectionEnd).coerceAtLeast(from), text)
                    Result.DONE
                }
                // A PIN pad takes the number keys, as from a remote that has them.
                text.length <= 12 && text.all { it in '0'..'9' } -> { text.forEach { press(root, KeyEvent.KEYCODE_0 + (it - '0')) }; Result.DONE }
                else -> Result.NO_FIELD
            }
        }?.let { return it }
        when (val r = throughKeys(Message.obtain(null, TEXT).apply { data = Bundle().apply { putString("text", text) } })) {
            null, Result.NO_WAY -> Unit
            else -> return r
        }
        if (!SelfAdb.trusted(app)) return Result.NO_WAY
        val typed = shellText(text) ?: return Result.LETTERS
        return if (debug(app, "input text '$typed'")) Result.DONE else Result.NO_WAY
    }

    /** Android's own `input text` types plain letters only. Null for anything a shell could read as more than that. */
    internal fun shellText(text: String): String? =
        if (text.matches(Regex("[A-Za-z0-9 @._+:/,?=#-]{1,500}"))) text.replace(" ", "%s") else null

    private fun debug(app: Context, command: String): Boolean =
        SelfAdb.trusted(app) && SelfAdb.shell(app, command, allowWaitMs = 2_000, quietMs = 5_000) is SelfAdb.Result.Ok

    /** Core's window that has the keys now: Home, a dialog, the PIN box or the kids' lock. */
    private fun windowInFront(): View? = CoreWindows.all().lastOrNull { it.isAttachedToWindow && it.hasWindowFocus() }

    /** Down and up, by the way a keyboard's keys come in, so that the arrows move the focus too. */
    private fun press(root: View, code: Int, held: Boolean = false) {
        val keys = BaseInputConnection(root, false)
        val at = android.os.SystemClock.uptimeMillis()
        keys.sendKeyEvent(KeyEvent(at, at, KeyEvent.ACTION_DOWN, code, 0))
        val up = { keys.sendKeyEvent(KeyEvent(at, android.os.SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0)) }
        if (!held) { up(); return }
        // As a remote does it: the key repeats while it is down, and Android calls the first repeat a long press.
        main.postDelayed({
            keys.sendKeyEvent(KeyEvent(at, android.os.SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, code, 1, 0, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_LONG_PRESS))
            up()
        }, HOLD_MS)
    }

    private fun onMain(act: () -> Result?): Result? {
        var out: Result? = Result.BUSY
        val done = CountDownLatch(1)
        val gone = java.util.concurrent.atomic.AtomicBoolean(false)
        main.post { if (gone.compareAndSet(false, true)) { out = act(); done.countDown() } }
        // Too busy to take it: dropped, never pressed seconds later.
        if (!done.await(2, TimeUnit.SECONDS) && !gone.compareAndSet(false, true)) done.await(5, TimeUnit.SECONDS)
        return out
    }

    // ------------------------------------------------------------ Core Keys

    private const val HOLD_MS = 650L
    const val KEY = 2
    const val TEXT = 3

    /** Null when Core Keys is not there or did not answer. */
    private fun throughKeys(m: Message): Result? {
        val keys = Restart.keys?.takeIf { Restart.keysTakePhone } ?: return null
        var out: Result? = null
        val done = CountDownLatch(1)
        m.replyTo = Messenger(Handler(Looper.getMainLooper()) { r -> out = Result.entries.getOrNull(r.arg1); done.countDown(); true })
        try { keys.send(m) } catch (_: android.os.RemoteException) { return null }
        // Sent: an answer that is late must not be followed by the same key another way.
        return if (done.await(2, TimeUnit.SECONDS)) out else Result.BUSY
    }
}

/** Every window Core has open. */
internal object CoreWindows {
    /** Android 9 has no list of them: Home and each dialog are noted as they open ([note]). */
    private val noted = ArrayList<java.lang.ref.WeakReference<View>>()

    fun note(root: View?) {
        if (Build.VERSION.SDK_INT >= 29 || root == null) return
        noted.removeAll { it.get().let { v -> v == null || v === root } }
        noted += java.lang.ref.WeakReference(root)
    }

    fun all(): List<View> = if (Build.VERSION.SDK_INT >= 29) android.view.inspector.WindowInspector.getGlobalWindowViews() else noted.mapNotNull { it.get() }
}
