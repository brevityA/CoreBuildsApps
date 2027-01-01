package tv.corebuilds.iconpack

import android.content.Context

/**
 * After an update: which apps on this TV got a new or redrawn icon.
 *
 * Home's scan writes a note of where things stood ([remember]): the apps the
 * pack did not cover, and the art it marked as new. The first look after an
 * update compares against that note ([find]). An icon counts when its app had
 * none before, or when its art is on the new list for the first time. An app
 * installed since the note is neither, so it is left out.
 *
 * With no note, which is an update from before 2.8.0, only the new list counts.
 */
object IconNews {

    /** Drawables, without the banner suffix, of the icons to announce. */
    fun find(result: AppAudit.Result, fresh: Set<String>, before: Note?): Set<String> {
        val uncovered = before?.uncovered.orEmpty()
        val had = before?.fresh.orEmpty()
        return result.art.filter { (pkg, icon) ->
            pkg in uncovered || (icon in fresh && icon !in had)
        }.values.toSet()
    }

    /** Where things stood at the last scan before an update. */
    data class Note(val uncovered: Set<String>, val fresh: Set<String>)

    /** Icons the pack marks as added or redrawn: R.array.icon_new. */
    fun fresh(context: Context): Set<String> {
        val pack = context.resources.getStringArray(R.array.icon_pack)
        val flags = context.resources.getIntArray(R.array.icon_new)
        return pack.indices
            .filter { flags.getOrElse(it) { 0 } == 1 }
            .map { pack[it].replace(IconAdapter.IconItem.ALTERNATE, "") }
            .toSet()
    }

    /**
     * Keep the note current. Not between an update and its What's new, or the
     * answer would be overwritten before anyone read it.
     */
    fun remember(context: Context, result: AppAudit.Result) {
        if (Prefs.whatsNewSeen(context) != BuildConfig.VERSION_CODE) return
        Prefs.setIconNote(context, Note(result.items.map { it.pkg }.toSet(), fresh(context)))
    }

    /**
     * What to show now. Worked out once per update and kept, so opening What's
     * new again from Settings still shows it. Scans, so not on the main thread.
     */
    fun load(context: Context): Set<String> {
        if (Prefs.whatsNewSeen(context) == BuildConfig.VERSION_CODE) return Prefs.iconNews(context)
        val news = find(AppAudit.scan(context), fresh(context), Prefs.iconNote(context))
        Prefs.setIconNews(context, news)
        return news
    }
}
