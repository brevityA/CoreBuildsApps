package tv.corebuilds.launcher

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import org.json.JSONObject

/**
 * Tune this box: the handful of things that make a TV box feel quicker, on
 * one page, each with what it is now, what Core would set, and Undo. Core
 * changes nothing until you pick a row, and remembers what each one was.
 * Settings rows need the one-time adb grant (WRITE_SECURE_SETTINGS); without
 * it they say so and show the command.
 */
internal object TuneBox {
    private const val FILE = "tune_box"

    /** A setting Core can change, where it lives, and the values offered. */
    enum class Knob(val table: Table, val key: String, val values: List<String>) {
        /** Google TV's "sleep after": ms, -1 never. */
        SLEEP(Table.SECURE, "sleep_timeout", listOf("1800000", "3600000", "10800000", "21600000", "-1")),
        WINDOW_ANIM(Table.GLOBAL, "window_animation_scale", listOf("1.0", "0.5", "0")),
        TRANSITION_ANIM(Table.GLOBAL, "transition_animation_scale", listOf("1.0", "0.5", "0")),
        ANIMATOR(Table.GLOBAL, "animator_duration_scale", listOf("1.0", "0.5", "0")),
        /** Match the frame rate of what plays: 0 never, 1 seamless only, 2 always. */
        FRAME_RATE(Table.SECURE, "match_content_frame_rate", listOf("0", "1", "2")),
    }

    enum class Table { SECURE, GLOBAL }

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun read(context: Context, knob: Knob): String? = try {
        when (knob.table) {
            Table.SECURE -> Settings.Secure.getString(context.contentResolver, knob.key)
            Table.GLOBAL -> Settings.Global.getString(context.contentResolver, knob.key)
        }
    } catch (_: RuntimeException) {
        null
    }

    fun canWrite(context: Context) = Bridge.canWriteSecure(context)

    /** Sets [knob] to [value], remembering the value it had the first time Core touched it. */
    fun set(context: Context, knob: Knob, value: String): Boolean {
        if (!canWrite(context)) return false
        val p = prefs(context)
        if (!p.contains("was_${knob.name}")) p.edit().putString("was_${knob.name}", read(context, knob) ?: "").apply()
        return write(context, knob, value).also { if (it) log(context, knob.name) }
    }

    /** What the TV had before Core changed it, or null if Core never did. */
    fun original(context: Context, knob: Knob): String? = prefs(context).getString("was_${knob.name}", null)

    fun undo(context: Context, knob: Knob): Boolean {
        val was = original(context, knob) ?: return false
        val ok = if (was.isEmpty()) delete(context, knob) else write(context, knob, was)
        if (ok) prefs(context).edit().remove("was_${knob.name}").apply()
        return ok
    }

    fun changed(context: Context): List<Knob> = Knob.entries.filter { original(context, it) != null }

    private fun write(context: Context, knob: Knob, value: String): Boolean = try {
        when (knob.table) {
            Table.SECURE -> Settings.Secure.putString(context.contentResolver, knob.key, value)
            Table.GLOBAL -> Settings.Global.putString(context.contentResolver, knob.key, value)
        }
    } catch (_: SecurityException) {
        false
    }

    private fun delete(context: Context, knob: Knob): Boolean = try {
        // The TV had no value: put back its default (sleep: 3 h is not assumed; "never" is not either).
        when (knob) {
            Knob.SLEEP -> write(context, knob, "-1")
            Knob.FRAME_RATE -> write(context, knob, "1")
            else -> write(context, knob, "1.0")
        }
    } catch (_: SecurityException) {
        false
    }

    private fun log(context: Context, what: String) {
        val p = prefs(context)
        val o = try { JSONObject(p.getString("log", null) ?: "{}") } catch (_: Exception) { JSONObject() }
        o.put(what, System.currentTimeMillis())
        p.edit().putString("log", o.toString()).apply()
    }

    // ------------------------------------------------------------ memory

    data class Memory(val availMb: Long, val totalMb: Long, val low: Boolean)

    fun memory(context: Context): Memory {
        val am = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return Memory(info.availMem / (1024 * 1024), info.totalMem / (1024 * 1024), info.lowMemory)
    }

    /** The one-time grant from a computer that lets Core change these. */
    fun grantCommand(context: Context) = "adb shell pm grant ${Bridge.launcherPackage(context)} android.permission.WRITE_SECURE_SETTINGS"
}

/**
 * Projector mode: a dark-room Home. Plain black background, soft text, less
 * motion. Turning it off puts every setting back.
 */
internal object ProjectorMode {
    private const val FILE = "tune_box"
    private const val KEY_ON = "projector_on"
    private const val KEY_SAVED = "projector_saved"

    fun on(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_ON, false)

    /** True when this looks like a projector: a keystone page, or a projector maker's apps. */
    fun looksLikeProjector(context: Context): Boolean {
        val pm = context.packageManager
        if (pm.resolveActivity(Intent(QuickSettings.ACTION_KEYSTONE), 0) != null) return true
        return listOf("com.xgimi.", "com.hotack.", "com.dangbei.", "com.formovie.", "com.nebula.")
            .any { prefix -> pm.getInstalledApplications(0).any { it.packageName.startsWith(prefix) } }
    }

    /** The dark-room look applied to [s]; what it replaced is kept for [restore]. */
    fun apply(context: Context, s: HomeSettings): HomeSettings {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val saved = JSONObject()
            .put("backdrop", s.backdrop.name)
            .put("dim", s.dim.name)
            .put("motion", s.style.motion.name)
            .put("text", s.style.textTone.name)
        p.edit().putBoolean(KEY_ON, true).putString(KEY_SAVED, saved.toString()).apply()
        return s.copy(
            backdrop = Backdrop.VOID,
            dim = Dim.STRONG,
            style = s.style.copy(motion = MotionLevel.REDUCED, textTone = TextTone.SOFT),
        )
    }

    fun restore(context: Context, s: HomeSettings): HomeSettings {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val o = try { JSONObject(p.getString(KEY_SAVED, null) ?: "{}") } catch (_: Exception) { JSONObject() }
        p.edit().putBoolean(KEY_ON, false).remove(KEY_SAVED).apply()
        fun <E : Enum<E>> pick(entries: List<E>, key: String, now: E) = entries.firstOrNull { it.name == o.optString(key) } ?: now
        return s.copy(
            backdrop = pick(Backdrop.entries, "backdrop", s.backdrop),
            dim = pick(Dim.entries, "dim", s.dim),
            style = s.style.copy(
                motion = pick(MotionLevel.entries, "motion", s.style.motion),
                textTone = pick(TextTone.entries, "text", s.style.textTone),
            ),
        )
    }
}
