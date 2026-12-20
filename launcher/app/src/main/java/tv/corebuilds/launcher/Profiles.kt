package tv.corebuilds.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/**
 * People sharing the TV, each with their own Core: favourites and hidden apps, Home's layout
 * and look, feed rows and teams, remote buttons (everything in [SettingsSnapshot.FILES]).
 * The profile being worn lives in the ordinary settings files; the others wait here as
 * snapshots, and switching swaps them. A profile can have a PIN to switch into it, kept as
 * a salted SHA-256 like the PIN lock's, never as itself.
 *
 * With fewer than two profiles there is nothing to switch, and Home shows no profile button.
 */
// Written with commit(): a switch must be on disk before Home redraws from it.
@android.annotation.SuppressLint("ApplySharedPref")
internal object Profiles {
    const val FILE = "profiles"
    const val MAX = 6
    const val NAME_MAX = 24
    const val ACTIVE = "active"
    const val WRONG = "wrong:"
    const val UNTIL = "until:"
    private const val LIST = "list"
    private const val DATA = "data:"
    private const val TRIES = 5

    /** The colours a profile's button can take, in the order new profiles get them. */
    val COLOURS = intArrayOf(0xFF22D3EE.toInt(), 0xFFF472B6.toInt(), 0xFFA3E635.toInt(), 0xFFFBBF24.toInt(), 0xFFA78BFA.toInt(), 0xFFF87171.toInt())

    data class Profile(val id: String, val name: String, val colour: Int, val salt: String? = null, val hash: String? = null) {
        val hasPin: Boolean get() = hash != null
        /** The letter on its button. */
        val initial: String get() = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    }

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun list(c: Context): List<Profile> {
        val raw = prefs(c).getString(LIST, null) ?: return emptyList()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                Profile(id, o.optString("name").ifBlank { "?" }, o.optInt("colour", COLOURS[0]),
                    o.optString("salt").takeIf { it.isNotEmpty() }, o.optString("hash").takeIf { it.isNotEmpty() })
            }
        } catch (_: Exception) { emptyList() }
    }

    private fun save(c: Context, list: List<Profile>) {
        val a = JSONArray()
        for (p in list) a.put(JSONObject().put("id", p.id).put("name", p.name).put("colour", p.colour).apply {
            if (p.salt != null && p.hash != null) put("salt", p.salt).put("hash", p.hash)
        })
        prefs(c).edit().putString(LIST, a.toString()).commit()
    }

    /** Two or more: there is someone to switch to. */
    fun shown(c: Context) = list(c).size >= 2

    fun active(c: Context): Profile? {
        val all = list(c)
        val id = prefs(c).getString(ACTIVE, null)
        return all.firstOrNull { it.id == id } ?: all.firstOrNull()
    }

    fun cleanName(name: String) = name.trim().replace(Regex("\\s+"), " ").take(NAME_MAX)

    private fun newId() = ByteArray(6).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /**
     * A new profile, or null at [MAX]. The first one added also makes the set-up in use into a
     * profile, [firstName], so nothing is lost. [copyCurrent]: start as the profile in use is now;
     * else from Core's defaults.
     */
    fun add(c: Context, name: String, copyCurrent: Boolean, firstName: String): Profile? {
        ensureFirst(c, firstName)
        val all = list(c)
        if (all.size >= MAX) return null
        val used = all.map { it.colour }.toSet()
        val colour = COLOURS.firstOrNull { it !in used } ?: COLOURS[all.size % COLOURS.size]
        val p = Profile(newId(), cleanName(name).ifEmpty { (all.size + 1).toString() }, colour)
        val data = if (copyCurrent) SettingsSnapshot.take(c) else SettingsSnapshot.empty()
        prefs(c).edit().putString(DATA + p.id, SettingsSnapshot.toJson(data)).commit()
        save(c, all + p)
        return p
    }

    /** With no profiles yet, makes the set-up in use into the first one, named [name]; else the one in use. */
    fun ensureFirst(c: Context, name: String): Profile {
        active(c)?.let { return it }
        val first = Profile(newId(), cleanName(name).ifEmpty { "1" }, COLOURS[0])
        save(c, listOf(first))
        prefs(c).edit().putString(ACTIVE, first.id).commit()
        return first
    }

    private fun update(c: Context, id: String, change: (Profile) -> Profile) =
        save(c, list(c).map { if (it.id == id) change(it) else it })

    fun rename(c: Context, id: String, name: String) {
        val clean = cleanName(name)
        if (clean.isNotEmpty()) update(c, id) { it.copy(name = clean) }
    }

    fun setColour(c: Context, id: String, colour: Int) = update(c, id) { it.copy(colour = colour) }

    /** A PIN to switch into [id]; null takes it away. */
    fun setPin(c: Context, id: String, pin: String?) {
        if (pin == null) { update(c, id) { it.copy(salt = null, hash = null) }; return }
        require(AppLock.validPin(pin))
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        update(c, id) { it.copy(salt = salt, hash = AppLock.hash(pin, salt)) }
    }

    /** Milliseconds until another PIN try for [id] is allowed; 0 when one is. */
    fun waitMs(c: Context, id: String, now: Long = System.currentTimeMillis()): Long {
        val until = prefs(c).getLong(UNTIL + id, 0L)
        return if (until > now) until - now else 0L
    }

    /** Five wrong in a row: the next try waits [AppLock.COOLDOWN_MS], as the PIN lock does. */
    fun checkPin(c: Context, id: String, pin: String, now: Long = System.currentTimeMillis()): Boolean {
        val p = list(c).firstOrNull { it.id == id } ?: return false
        if (!p.hasPin) return true
        if (waitMs(c, id, now) > 0) return false
        val ok = AppLock.hash(pin, p.salt ?: "") == p.hash
        val prefs = prefs(c)
        if (ok) prefs.edit().remove(WRONG + id).remove(UNTIL + id).apply()
        else {
            val wrong = prefs.getInt(WRONG + id, 0) + 1
            prefs.edit().putInt(WRONG + id, if (wrong >= TRIES) 0 else wrong)
                .putLong(UNTIL + id, if (wrong >= TRIES) now + AppLock.COOLDOWN_MS else 0L).apply()
        }
        return ok
    }

    /** Takes [id] and its settings away; never the one in use. */
    fun remove(c: Context, id: String): Boolean {
        if (active(c)?.id == id) return false
        val all = list(c)
        if (all.none { it.id == id }) return false
        prefs(c).edit().remove(DATA + id).remove(WRONG + id).remove(UNTIL + id).commit()
        save(c, all.filterNot { it.id == id })
        return true
    }

    /**
     * Wears [id]: the set-up in use is kept as the current profile's, and [id]'s is written into
     * the settings files (Core's defaults when it has none). False when [id] is unknown or worn.
     */
    fun switchTo(c: Context, id: String): Boolean {
        val all = list(c)
        val current = active(c) ?: return false
        if (current.id == id || all.none { it.id == id }) return false
        val target = SettingsSnapshot.fromJson(prefs(c).getString(DATA + id, null)) ?: SettingsSnapshot.empty()
        prefs(c).edit().putString(DATA + current.id, SettingsSnapshot.toJson(SettingsSnapshot.take(c))).commit()
        // Files a profile saved before a later version added one start at their defaults.
        SettingsSnapshot.write(c, SettingsSnapshot.empty() + target.filterKeys { it in SettingsSnapshot.FILES })
        prefs(c).edit().putString(ACTIVE, id).remove(DATA + id).commit()
        return true
    }
}
