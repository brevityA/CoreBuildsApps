package tv.corebuilds.launcher

import android.content.Context

/** A row the user made: a name and the apps in it, in their order. */
internal data class MyRow(val kind: RowKind, val name: String, val apps: List<String>)

/**
 * Up to three rows of the user's own ("Games", "Kids", "Music"). Each takes one of the
 * MY_ row kinds, so it gets the same row settings, order and Move as the built-in rows.
 * Stored in the launcher's preferences, so a backup carries them; a shared look does not.
 */
internal object MyRows {
    val KINDS = listOf(RowKind.MY_1, RowKind.MY_2, RowKind.MY_3, RowKind.MY_4, RowKind.MY_5, RowKind.MY_6)
    const val NAME_MAX = 24
    private const val SEP = "\n"

    fun isMine(kind: RowKind) = kind in KINDS
    private fun nameKey(kind: RowKind) = "my_row_${kind.name}_name"
    private fun appsKey(kind: RowKind) = "my_row_${kind.name}_apps"
    private fun prefs(context: Context) = context.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE)

    fun get(context: Context, kind: RowKind): MyRow? {
        val p = prefs(context)
        val name = p.getString(nameKey(kind), null) ?: return null
        val apps = p.getString(appsKey(kind), "").orEmpty().split(SEP).filter { it.isNotBlank() }.distinct()
        return MyRow(kind, name, apps)
    }

    fun all(context: Context): List<MyRow> = KINDS.mapNotNull { get(context, it) }

    /** A new, empty row in the first free slot; null when all three are taken. */
    fun create(context: Context, name: String): MyRow? {
        val kind = KINDS.firstOrNull { get(context, it) == null } ?: return null
        val row = MyRow(kind, clean(name), emptyList())
        save(context, row)
        return row
    }

    fun save(context: Context, row: MyRow) {
        prefs(context).edit()
            .putString(nameKey(row.kind), clean(row.name))
            .putString(appsKey(row.kind), row.apps.distinct().joinToString(SEP))
            .apply()
    }

    fun delete(context: Context, kind: RowKind) {
        prefs(context).edit().remove(nameKey(kind)).remove(appsKey(kind)).remove("row_style_${kind.name}").apply()
    }

    /** Adds [pkg] at the end, or takes it out. */
    fun toggle(context: Context, kind: RowKind, pkg: String): MyRow? {
        val row = get(context, kind) ?: return null
        val apps = if (pkg in row.apps) row.apps - pkg else row.apps + pkg
        return row.copy(apps = apps).also { save(context, it) }
    }

    /** One line, trimmed, at most [NAME_MAX] characters; never blank. */
    fun clean(name: String): String = name.replace(Regex("\\s+"), " ").trim().take(NAME_MAX).ifEmpty { "My row" }
}
