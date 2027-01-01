package tv.corebuilds.iconpack

import java.text.Normalizer
import java.util.Locale

/**
 * What counts as a match in Home's search.
 *
 * People type a name the way they say it on a TV remote: "disney plus", "tele
 * quebec", "you tube", or the name the app had last year. So names and queries
 * are compared without accents, case, spaces or punctuation, "+" reads as
 * "plus" and "&" as "and", and an icon also answers to its old names
 * (tools/icon_aliases.json).
 */
object IconSearch {

    private val MARKS = Regex("\\p{Mn}+")
    private val GAPS = Regex("[^\\p{L}\\p{N}]+")

    /** Lower case words with single spaces between them. */
    fun fold(text: String): String =
        MARKS.replace(Normalizer.normalize(text, Normalizer.Form.NFD), "")
            .lowercase(Locale.ROOT)
            .replace('ı', 'i').replace('ł', 'l').replace('ø', 'o')
            .replace("+", " plus ").replace("&", " and ")
            .replace(GAPS, " ").trim()

    private fun squash(folded: String) = folded.replace(" ", "")

    /** One icon's names, folded once. */
    class Key(name: String, aliases: String) {
        internal val name = fold(name)
        internal val joined = squash(this.name)
        internal val aliases =
            if (aliases.isEmpty()) emptyList() else aliases.split('|').map(::fold)
    }

    class Query(text: String) {
        private val raw = text.trim().lowercase(Locale.ROOT)
        private val folded = fold(raw)
        private val joined = squash(folded)
        private val words = folded.split(' ')

        fun matches(item: IconAdapter.IconItem): Boolean {
            if (raw.isEmpty() || item.drawable.contains(raw)) return true
            // Nothing but punctuation: there is no word to compare.
            if (folded.isEmpty()) return item.name.contains(raw)
            val key = item.searchKey
            return words.all(key.name::contains) ||
                // Two letters that only meet across a space are not a match.
                (joined.length > 3 && joined in key.joined) ||
                key.aliases.any(::startsAWordOf)
        }

        /**
         * An old name is never on screen, so it has to be typed from the start
         * of a word: a tile that matched the middle of a name nobody can see
         * looks like a fault.
         */
        private fun startsAWordOf(alias: String): Boolean =
            squash(alias).startsWith(joined) ||
                alias.split(' ').let { parts -> words.all { w -> parts.any { it.startsWith(w) } } }
    }
}
