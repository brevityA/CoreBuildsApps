package tv.corebuilds.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** A folder: one card on Home that opens into its apps. Members are package names, as every other row keeps them. */
internal data class Folder(val id: String, val name: String, val members: List<String>)

/**
 * The folders, kept in memory and saved as one versioned JSON document. Saving writes with
 * commit(), which Android does by writing a new file and renaming it over the old one, so a
 * failed write leaves the previous folders as they were. An app is in at most one folder;
 * an app hidden or uninstalled stays a member and comes back where it was.
 */
internal object Folders {
    private const val FILE = "folders"
    private const val KEY = "collections"
    const val SCHEMA = 1
    const val NAME_MAX = 24
    /** A folder card's id in a row's app list or All apps' order. */
    const val PREFIX = "folder:"

    @Volatile private var cache: List<Folder>? = null
    /** package → folder id: what All apps asks for every app on every render. */
    @Volatile private var owner: Map<String, String> = emptyMap()

    fun all(context: Context): List<Folder> = cache ?: load(context).also { remember(it) }

    fun get(context: Context, id: String): Folder? = all(context).firstOrNull { it.id == id }

    /** The folder [pkg] is in, if any. */
    fun of(context: Context, pkg: String): Folder? { all(context); return owner[pkg]?.let { get(context, it) } }

    fun isFolderKey(key: String) = key.startsWith(PREFIX)
    fun key(folder: Folder) = PREFIX + folder.id
    fun idOf(key: String) = key.removePrefix(PREFIX)

    fun create(context: Context, name: String, first: String? = null): Folder? {
        val folder = Folder(java.util.UUID.randomUUID().toString(), clean(name), emptyList())
        if (!write(context, all(context) + folder)) return null
        return if (first != null) add(context, folder.id, first) else folder
    }

    fun rename(context: Context, id: String, name: String): Boolean = update(context, id) { it.copy(name = clean(name)) }

    /** Moves [pkg] into [id], out of any other folder it was in. */
    fun add(context: Context, id: String, pkg: String): Folder? {
        val list = all(context).map { f -> if (f.id != id) f.copy(members = f.members - pkg) else if (pkg in f.members) f else f.copy(members = f.members + pkg) }
        return if (write(context, list)) get(context, id) else null
    }

    fun remove(context: Context, id: String, pkg: String): Boolean = update(context, id) { it.copy(members = it.members - pkg) }

    /** The folder goes; its apps go back to All apps. Nothing is hidden or uninstalled. */
    fun delete(context: Context, id: String): Boolean = write(context, all(context).filter { it.id != id })

    private fun update(context: Context, id: String, change: (Folder) -> Folder): Boolean =
        write(context, all(context).map { if (it.id == id) change(it) else it })

    private fun clean(name: String) = name.trim().take(NAME_MAX).ifEmpty { "Folder" }

    private fun remember(list: List<Folder>) {
        cache = list
        owner = buildMap { list.forEach { f -> f.members.forEach { putIfAbsent(it, f.id) } } }
    }

    private fun write(context: Context, list: List<Folder>): Boolean {
        val ok = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, encode(list)).commit()
        if (ok) remember(list)
        return ok
    }

    private fun load(context: Context): List<Folder> =
        decode(context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null))

    internal fun encode(list: List<Folder>): String = JSONObject()
        .put("schemaVersion", SCHEMA)
        .put("collections", JSONArray().apply {
            list.forEachIndexed { i, f ->
                put(JSONObject().put("id", f.id).put("type", "folder").put("name", f.name).put("order", i)
                    .put("members", JSONArray(f.members)))
            }
        }).toString()

    /** A document from a newer schema, or a broken one, reads as no folders rather than wrong ones. */
    internal fun decode(json: String?): List<Folder> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val o = JSONObject(json)
            if (o.optInt("schemaVersion", 0) > SCHEMA) return emptyList()
            val a = o.getJSONArray("collections")
            val seen = HashSet<String>()
            (0 until a.length()).map { a.getJSONObject(it) }
                .filter { it.optString("type") == "folder" }
                .sortedBy { it.optInt("order") }
                .map { j ->
                    val m = j.optJSONArray("members") ?: JSONArray()
                    // At most one folder per app: the first folder that lists it keeps it.
                    val members = (0 until m.length()).map { m.getString(it) }.distinct().filter { seen.add(it) }
                    Folder(j.getString("id"), j.optString("name").ifBlank { "Folder" }, members)
                }
        } catch (_: Exception) { emptyList() }
    }

    /** For tests: forget what is in memory. */
    internal fun reset() { cache = null; owner = emptyMap() }
}
