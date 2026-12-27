package tv.corebuilds.launcher

import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The last items each home feed sent, kept in Core's cache so a restart (of the TV, or of Core) does not
 * leave the feed's rows empty while its app answers with nothing until it has run (Stadium Sync 3.121
 * does). Only the columns [AppFeeds] reads are kept, as sent, and read back through the same code at the
 * time of reading, so nothing shown from it is older than the times it carries.
 */
internal object FeedStore {
    private const val TAG = "CoreFeeds"
    private const val VERSION = 1
    /** A copy older than this is not shown: overnight, but not last week's games. */
    private const val KEEP_MS = 12 * 3_600_000L
    private const val MAX_ROWS = 300

    /** The items columns Core reads; [AppFeeds] reads nothing else from a saved copy. */
    private val COLUMNS = arrayOf(
        "_id", "row", "title", "subtitle", "state", "start_time", "end_time", "poster_uri", "intent_uri", "progress",
        "category", "league", "home_badge", "away_badge", "home_color", "away_color", "home_name", "away_name",
    )

    /** What each feed's file last held, so an unchanged feed is not written again on every read. */
    private val written = HashMap<String, Int>()

    /** The current row's columns as sent: numbers stay numbers, text stays text, anything else is left out. */
    fun columns(c: Cursor): JSONObject {
        val o = JSONObject()
        for (name in COLUMNS) {
            val i = c.getColumnIndex(name)
            if (i < 0) continue
            when (c.getType(i)) {
                Cursor.FIELD_TYPE_INTEGER -> o.put(name, c.getLong(i))
                Cursor.FIELD_TYPE_FLOAT -> o.put(name, c.getDouble(i))
                Cursor.FIELD_TYPE_STRING -> o.put(name, c.getString(i))
            }
        }
        return o
    }

    fun save(context: Context, authority: String, savedAt: Long, rows: List<JSONObject>) {
        if (rows.isEmpty()) return
        val items = JSONArray().apply { rows.take(MAX_ROWS).forEach { put(it) } }
        val hash = items.toString().hashCode()
        // Two reads of the feed at once (Home and Customise's row list, say) write one at a time.
        try { synchronized(written) {
            val file = file(context, authority)
            if (written[authority] == hash && file.isFile) return
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(JSONObject().put("v", VERSION).put("at", savedAt).put("items", items).toString())
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
            written[authority] = hash
        } } catch (e: Exception) {
            Log.w(TAG, "feed $authority not saved", e)
        }
    }

    /** When the copy was saved and its items, or null when there is none, it is too old, or it can't be read. */
    fun load(context: Context, authority: String, now: Long): Pair<Long, Cursor>? = try {
        val file = file(context, authority)
        if (!file.isFile) null else {
            val o = JSONObject(file.readText())
            val at = o.optLong("at")
            if (o.optInt("v") != VERSION || at > now || now - at > KEEP_MS) null else {
                val items = o.optJSONArray("items") ?: JSONArray()
                val cursor = MatrixCursor(COLUMNS)
                for (i in 0 until minOf(items.length(), MAX_ROWS)) {
                    val row = items.optJSONObject(i) ?: continue
                    cursor.addRow(COLUMNS.map { name -> row.opt(name)?.takeUnless { it == JSONObject.NULL } })
                }
                at to cursor
            }
        }
    } catch (e: Exception) {
        Log.w(TAG, "saved feed $authority unreadable", e)
        null
    }

    internal fun forget() = synchronized(written) { written.clear() }

    private fun file(context: Context, authority: String) =
        File(File(context.cacheDir, "feeds"), authority.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".json")
}
