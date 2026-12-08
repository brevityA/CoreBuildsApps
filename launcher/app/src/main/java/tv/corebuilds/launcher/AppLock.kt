package tv.corebuilds.launcher

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * A PIN in front of chosen apps, inputs and Customise. It guards what Home
 * opens: an app started some other way (another launcher, a voice command,
 * Start-up, auto-switch to a console) is not stopped. The PIN is kept as a
 * salted SHA-256 on the TV, never as itself.
 */
internal object AppLock {
    private const val FILE = "lock"
    const val MIN_DIGITS = 4
    const val MAX_DIGITS = 8
    /** Five wrong PINs in a row: the next try waits this long. */
    const val COOLDOWN_MS = 30_000L
    private const val TRIES = 5

    fun inputKey(id: String) = "input:$id"

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun hasPin(c: Context) = prefs(c).getString("hash", null) != null

    fun validPin(pin: String) = pin.length in MIN_DIGITS..MAX_DIGITS && pin.all { it.isDigit() }

    internal fun hash(pin: String, salt: String): String =
        MessageDigest.getInstance("SHA-256").digest("$salt:$pin".toByteArray()).joinToString("") { "%02x".format(it) }

    fun setPin(c: Context, pin: String) {
        require(validPin(pin))
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        prefs(c).edit().putString("salt", salt).putString("hash", hash(pin, salt)).putInt("wrong", 0).apply()
    }

    /** Off: the PIN and every lock go. */
    fun clear(c: Context) {
        prefs(c).edit().clear().apply()
        unlocked = false
    }

    /** Milliseconds until another try is allowed; 0 when one is. */
    fun waitMs(c: Context, now: Long = System.currentTimeMillis()): Long {
        val until = prefs(c).getLong("until", 0L)
        return if (until > now) until - now else 0L
    }

    fun check(c: Context, pin: String, now: Long = System.currentTimeMillis()): Boolean {
        val p = prefs(c)
        if (waitMs(c, now) > 0) return false
        val ok = p.getString("hash", null) == hash(pin, p.getString("salt", "") ?: "")
        if (ok) {
            p.edit().putInt("wrong", 0).apply()
        } else {
            val wrong = p.getInt("wrong", 0) + 1
            p.edit().putInt("wrong", if (wrong >= TRIES) 0 else wrong).putLong("until", if (wrong >= TRIES) now + COOLDOWN_MS else 0L).apply()
        }
        return ok
    }

    fun locked(c: Context): Set<String> = if (hasPin(c)) prefs(c).getStringSet("keys", emptySet())!!.toSet() else emptySet()
    fun isLocked(c: Context, key: String) = key in locked(c)

    fun setLocked(c: Context, key: String, on: Boolean) {
        val now = prefs(c).getStringSet("keys", emptySet())!!.toMutableSet()
        if (on) now += key else now -= key
        prefs(c).edit().putStringSet("keys", now).apply()
    }

    fun customiseLocked(c: Context) = hasPin(c) && prefs(c).getBoolean("customise", false)
    fun setCustomiseLocked(c: Context, on: Boolean) = prefs(c).edit().putBoolean("customise", on).apply()

    /** The PIN was given for Customise while Home has been in front; Home leaving locks it again. */
    @Volatile var unlocked = false
}
