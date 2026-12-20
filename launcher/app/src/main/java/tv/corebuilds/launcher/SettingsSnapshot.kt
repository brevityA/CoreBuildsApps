package tv.corebuilds.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * One person's Core: every settings file that says how Home looks and behaves, as a value.
 * Profiles keep one per person and swap them; Undo keeps the one from before each change and
 * writes it back.
 *
 * Shared by everyone and never in it: Live TV's playlist and guide, the PIN lock, Android
 * widgets, saved looks, and what use changes rather than the viewer (recent apps, how often
 * each app is opened, cached date formats).
 */
// Written with commit(): a switch must be on disk before Home redraws from it.
@android.annotation.SuppressLint("ApplySharedPref")
internal object SettingsSnapshot {
    /** Home, Quick settings, remote buttons, folders, each app's page, feed rows' filters, Scores. */
    val FILES = listOf(LauncherPreferences.FILE, QuickSettings.PREFS, KeyRemap.FILE, "folders", "card_extras", "feed_filters", "scores")

    // Profiles' own: which one is worn, and PIN tries. Undo never switches profile or resets a wait.
    private val USE_KEYS = setOf("recent_packages", "usage", "look_saved_at", Profiles.ACTIVE)
    private val USE_PREFIXES = listOf("date_pattern_", Profiles.WRONG, Profiles.UNTIL)

    /** A key that changes by use, not by choice: left out of snapshots and left alone when one is written back. */
    fun isUse(key: String) = key in USE_KEYS || USE_PREFIXES.any { key.startsWith(it) }

    /** File name to its settings. Values are Boolean, Int, Long, Float, String or Set<String>, so two snapshots compare with ==. */
    fun take(context: Context, files: List<String> = FILES): Map<String, Map<String, Any>> = files.associateWith { name ->
        context.getSharedPreferences(name, Context.MODE_PRIVATE).all.entries
            .filter { (k, v) -> v != null && !isUse(k) }
            .associate { (k, v) -> k to (if (v is Set<*>) v.map { it.toString() }.toSet() else v!!) }
    }

    /**
     * Puts [snapshot] back: each file it names is made to hold exactly its settings (use keys
     * kept). A file it does not name is left alone; an empty map for a file means Core's defaults.
     */
    fun write(context: Context, snapshot: Map<String, Map<String, Any>>) {
        for ((name, entries) in snapshot) {
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val edit = prefs.edit()
            for (key in prefs.all.keys) if (!isUse(key) && key !in entries) edit.remove(key)
            for ((key, value) in entries) {
                if (isUse(key)) continue
                @Suppress("UNCHECKED_CAST")
                when (value) {
                    is Boolean -> edit.putBoolean(key, value)
                    is Int -> edit.putInt(key, value)
                    is Long -> edit.putLong(key, value)
                    is Float -> edit.putFloat(key, value)
                    is String -> edit.putString(key, value)
                    is Set<*> -> edit.putStringSet(key, (value as Set<String>).toSet())
                }
            }
            edit.commit()
        }
    }

    /** Every file at Core's defaults (a fresh profile). */
    fun empty(): Map<String, Map<String, Any>> = FILES.associateWith { emptyMap() }

    fun toJson(snapshot: Map<String, Map<String, Any>>): String {
        val root = JSONObject()
        for ((name, entries) in snapshot) {
            val o = JSONObject()
            for ((key, value) in entries) {
                o.put(key, when (value) {
                    is Boolean -> JSONObject().put("t", "b").put("v", value)
                    is Int -> JSONObject().put("t", "i").put("v", value)
                    is Long -> JSONObject().put("t", "l").put("v", value)
                    is Float -> JSONObject().put("t", "f").put("v", value.toDouble())
                    is String -> JSONObject().put("t", "s").put("v", value)
                    is Set<*> -> JSONObject().put("t", "ss").put("v", JSONArray(value.map { it.toString() }))
                    else -> continue
                })
            }
            root.put(name, o)
        }
        return root.toString()
    }

    /** [toJson]'s text back; unreadable entries are dropped, an unreadable text is null. */
    fun fromJson(text: String?): Map<String, Map<String, Any>>? {
        if (text.isNullOrBlank()) return null
        val root = try { JSONObject(text) } catch (_: Exception) { return null }
        val out = LinkedHashMap<String, Map<String, Any>>()
        for (name in root.keys()) {
            val o = root.optJSONObject(name) ?: continue
            val entries = LinkedHashMap<String, Any>()
            for (key in o.keys()) {
                val e = o.optJSONObject(key) ?: continue
                val value: Any = try {
                    when (e.getString("t")) {
                        "b" -> e.getBoolean("v")
                        "i" -> e.getInt("v")
                        "l" -> e.getLong("v")
                        "f" -> e.getDouble("v").toFloat()
                        "s" -> e.getString("v")
                        "ss" -> e.getJSONArray("v").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
                        else -> continue
                    }
                } catch (_: Exception) { continue }
                entries[key] = value
            }
            out[name] = entries
        }
        return out
    }
}
