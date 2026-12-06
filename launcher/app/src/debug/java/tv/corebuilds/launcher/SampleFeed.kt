package tv.corebuilds.launcher

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

/**
 * Debug only: a stand-in home feed shaped like a sports app's, so the feed rows
 * can be checked before a real app ships one. Empty until switched on from adb:
 * `adb shell am broadcast -a tv.corebuilds.launcher.SAMPLE_CHANNELS -p <pkg> --ez feed true`
 * (`--ez feed false` empties it again).
 */
class SampleFeed : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? {
        if (!on(context ?: return null)) return null
        val now = System.currentTimeMillis()
        val hour = 3_600_000L
        return when (uri.lastPathSegment) {
            "info" -> MatrixCursor(arrayOf("title", "guide_title", "guide_uri")).apply {
                addRow(arrayOf("Sample sports", "TV Guide", "intent:#Intent;action=android.settings.SETTINGS;end"))
            }
            "items" -> MatrixCursor(arrayOf("_id", "row", "title", "subtitle", "state", "start_time", "end_time", "poster_uri", "intent_uri")).apply {
                val open = "intent:#Intent;action=android.settings.SETTINGS;end"
                addRow(arrayOf(1, "Live & upcoming", "Indiana vs Western Illinois", "88 – 79 · 2nd half", "live", now - hour, now + hour, null, open))
                addRow(arrayOf(2, "Live & upcoming", "Toulouse vs Paris Saint-Germain", "Top 14", "upcoming", now + 2 * hour, now + 4 * hour, null, open))
                addRow(arrayOf(3, "Live & upcoming", "Bologna vs Roma", "Serie A", "upcoming", now + 26 * hour, now + 28 * hour, null, open))
                addRow(arrayOf(4, "Live & upcoming", "Abu Dhabi Grand Prix", "Formula 1 · Practice 2", "live", now - hour / 2, now + hour, null, open))
                addRow(arrayOf(5, "Results", "Bath Rugby vs Bristol Bears", "31 – 24", "final", now - 20 * hour, now - 18 * hour, null, open))
            }
            else -> null
        }
    }

    companion object {
        private fun prefs(context: android.content.Context) = context.getSharedPreferences("sample_feed", 0)
        fun on(context: android.content.Context) = prefs(context).getBoolean("on", false)
        fun set(context: android.content.Context, on: Boolean) {
            prefs(context).edit().putBoolean("on", on).commit()
            context.contentResolver.notifyChange(Uri.parse("content://${context.packageName}.samplefeed"), null)
        }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}
