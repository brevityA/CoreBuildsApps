package tv.corebuilds.launcher

import android.os.Build
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import org.json.JSONObject

/**
 * A look another TV can use: theme, colours, fonts, cards, row styles and spacing,
 * and nothing about this TV's apps or owner. Unlike a backup, it carries no
 * favourites, hidden apps, recents, PIN, remote buttons, weather place or usage,
 * and importing it changes only the keys it names.
 */
internal object LookShare {
    const val FILE_NAME = "core-launcher-look.json"
    const val KIND = "look"

    /** Settings that make up a look. Anything else in the preferences stays on this TV. */
    private val KEYS = setOf(
        "theme", "accent", "backdrop", "backdrop_live", "backdrop_dim", "wall_blur",
        "card_size", "card_scale", "card_opacity", "icon_plate", "show_names", "all_apps_grid",
        "row_spacing", "rows_place", "rows_align", "rows_top_v2", "side_margin",
        "scroll_mode", "rows_above", "edge_fade", "fade_bottom",
        "show_headline", "clock_style",
        "watch_info", "font_headline", "font_body", "text_scale", "accent_color",
        "surface_tone", "text_tone", "high_contrast", "add_card", "colour_theme",
        "accent_gradient", "bold_focus", "motion_level", "motion_feel", "card_shape",
        "grid_panel", "hub_look", "widget_styles", "widget_looks", "top_bar_place", "show_hints", "launch_style",
        "icon_effect", "icon_effect_colour", "icon_effect_strength",
        "home_layout", "layout_looks", "diamonds", "honeycomb",
    )
    private const val ROW_STYLE = "row_style_"

    fun isLookKey(key: String) = key in KEYS || key.startsWith(ROW_STYLE)

    fun toJson(context: Context, name: String): String {
        val entries = JSONObject()
        for ((key, value) in context.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE).all) {
            if (!isLookKey(key)) continue
            // A font file the user imported is not in the look: the other TV keeps its own.
            if ((key == "font_headline" || key == "font_body") && value == FontChoice.CUSTOM.name) continue
            val typed = when (value) {
                is Boolean -> JSONObject().put("t", "b").put("v", value)
                is Int -> JSONObject().put("t", "i").put("v", value)
                is Long -> JSONObject().put("t", "l").put("v", value)
                is Float -> JSONObject().put("t", "f").put("v", value.toDouble())
                is String -> JSONObject().put("t", "s").put("v", value)
                else -> continue
            }
            entries.put(key, typed)
        }
        val root = JSONObject().put("app", "core-launcher").put("kind", KIND).put("v", 1).put("name", name)
        // The name of a Core Builds wallpaper or loop, for the look gallery. A picture of the user's own is not mentioned.
        when (entries.optJSONObject("backdrop")?.optString("v")) {
            Backdrop.WALLPAPER.name -> WallpaperStore.currentKey(context)?.takeIf { it.startsWith("corebuilds-") }?.let { root.put("wallpaper", it) }
            Backdrop.MOTION.name -> CoreMotion.currentKey(context)?.let { root.put("motion", it) }
        }
        return root.put("settings", entries).toString(2)
    }

    /**
     * Applies [json]'s look over this TV's settings. Returns how many settings changed hands,
     * or -1 when it is not a look. A Wallpaper or Motion background is kept only when this TV
     * has a wallpaper or loop of its own; the picture itself is not in the file.
     */
    fun apply(context: Context, json: String): Int = try {
        val root = JSONObject(json)
        if (root.optString("app") != "core-launcher" || root.optString("kind") != KIND) -1 else {
            put(context.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE), root.getJSONObject("settings")) { key, value ->
                key != "backdrop" || backdropFits(context, value)
            }
        }
    } catch (_: Exception) {
        -1
    }

    /** Puts the look settings of [entries] that [fits] into [prefs]. Returns how many. */
    private fun put(prefs: android.content.SharedPreferences, entries: JSONObject, fits: (String, String) -> Boolean = { _, _ -> true }): Int {
        var n = 0
        for (key in entries.keys()) {
            if (!isLookKey(key)) continue
            val e = entries.optJSONObject(key) ?: continue
            if (!fits(key, e.optString("v"))) continue
            val before = prefs.all[key]
            val edit = prefs.edit()
            try {
                when (e.getString("t")) {
                    "b" -> edit.putBoolean(key, e.getBoolean("v"))
                    "i" -> edit.putInt(key, e.getInt("v"))
                    "l" -> edit.putLong(key, e.getLong("v"))
                    "f" -> edit.putFloat(key, e.getDouble("v").toFloat().takeIf { it.isFinite() } ?: continue)
                    "s" -> edit.putString(key, e.getString("v").takeIf { it.length <= MAX_TEXT } ?: continue)
                    else -> continue
                }
            } catch (_: Exception) {
                continue
            }
            edit.apply()
            // A file from anyone: keep a value only if Home can still read every setting with it.
            if (LauncherPreferences.reads(prefs)) n++ else restore(prefs, key, before)
        }
        prefs.edit().commit()
        return n
    }

    /** Every look setting with [entries] over Core's defaults; Home is not touched. */
    fun whole(context: Context, entries: JSONObject): Map<String, Any> {
        val prefs = context.getSharedPreferences("look_scratch", Context.MODE_PRIVATE)
        val all = LauncherPreferences.scratch(prefs) { put(prefs, entries) }
        return all.entries.filter { (k, v) -> v != null && isLookKey(k) }.associate { (k, v) -> k to v!! }.also { prefs.edit().clear().commit() }
    }

    private const val MAX_TEXT = 4096

    private fun restore(prefs: android.content.SharedPreferences, key: String, value: Any?) {
        val edit = prefs.edit()
        when (value) {
            null -> edit.remove(key)
            is Boolean -> edit.putBoolean(key, value)
            is Int -> edit.putInt(key, value)
            is Long -> edit.putLong(key, value)
            is Float -> edit.putFloat(key, value)
            is String -> edit.putString(key, value)
            else -> edit.remove(key)
        }
        edit.apply()
    }

    private fun backdropFits(context: Context, value: String) = when (value) {
        Backdrop.WALLPAPER.name -> WallpaperStore.has(context)
        Backdrop.MOTION.name -> CoreMotion.has(context)
        else -> true
    }

    /** Writes the look to Downloads, replacing this app's earlier one. Returns where, or null. */
    fun saveToDownloads(context: Context, name: String): String? = if (Build.VERSION.SDK_INT < 29) OwnFiles.save(context, FILE_NAME, toJson(context, name)) else try {
        val resolver = context.contentResolver
        own(context)?.let { resolver.delete(it, null, null) }
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, FILE_NAME)
            put(MediaStore.Downloads.MIME_TYPE, "application/json")
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        uri?.let { u -> resolver.openOutputStream(u)?.use { it.write(toJson(context, name).toByteArray()) } }?.let { "Download/$FILE_NAME" }
    } catch (_: Exception) {
        null
    }

    @android.annotation.TargetApi(29)
    private fun own(context: Context): Uri? = try {
        context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.DISPLAY_NAME} = ?", arrayOf(FILE_NAME), null,
        )?.use { c -> if (c.moveToFirst()) android.content.ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)) else null }
    } catch (_: Exception) {
        null
    }
}
