package tv.corebuilds.launcher

import android.content.Context
import android.content.Intent
import android.media.tv.TvContentRating
import android.media.tv.TvContract
import android.media.tv.TvInputManager
import android.util.Log

/**
 * "On TV now": what is airing on the TV's own channels, from the guide the TV's tuner and
 * channel apps (antenna, vendor channels, apps that publish live channels to Android TV) write
 * to the TV provider. Read with READ_TV_LISTINGS, the permission app rows already use. OK on a
 * card asks Android to tune that channel, which opens the app that owns it.
 *
 * With the TV's parental controls on, a channel locked there and a programme whose rating is
 * blocked there are left out, as the TV's own guide would.
 */
internal object TvGuide {
    private const val TAG = "CoreGuide"
    private const val MAX_CARDS = 15
    /** The row's id: fixed, so hiding it in Customise sticks. */
    val ROW_ID = -1L - ("coreguide/now".hashCode().toLong() and 0x7FFFFFFFL)

    /** One row of channels with something on now, in channel-number order; null when the TV has none. */
    fun homeChannel(context: Context, now: Long = System.currentTimeMillis()): AppChannel? {
        val controls = Controls.of(context)
        val channels = channels(context).filter { !(controls.on && it.locked) }
        if (channels.isEmpty()) return null
        val cards = channels.mapNotNull { ch ->
            val on = nowOn(context, ch.id, now) ?: return@mapNotNull null
            if (blocked(on.ratings, controls.on, controls.blocks)) return@mapNotNull null
            WatchItem(
                id = -1L - (("coreguide/${ch.id}").hashCode().toLong() and 0x7FFFFFFFL),
                title = on.title,
                season = null, episode = null,
                episodeTitle = listOfNotNull(ch.number, ch.name).joinToString(" · ").ifBlank { null },
                positionMs = now - on.start,
                durationMs = (on.end - on.start).coerceAtLeast(0),
                packageName = ch.pkg,
                art = on.art,
                intentUri = Intent(Intent.ACTION_VIEW, TvContract.buildChannelUri(ch.id)).toUri(Intent.URI_INTENT_SCHEME),
            )
        }.take(MAX_CARDS)
        if (cards.isEmpty()) return null
        return AppChannel(ROW_ID, context.packageName, context.getString(R.string.guide_row_name), cards)
    }

    data class Channel(val id: Long, val pkg: String?, val number: String?, val name: String?, val locked: Boolean = false)
    data class Programme(val title: String, val start: Long, val end: Long, val art: String?, val ratings: String? = null)

    /** The TV's parental controls: whether they are on, and which ratings they block. */
    class Controls(val on: Boolean, val blocks: (TvContentRating) -> Boolean) {
        companion object {
            fun of(context: Context): Controls = try {
                val tim = context.getSystemService(TvInputManager::class.java)
                if (tim != null && tim.isParentalControlsEnabled) Controls(true) { r -> try { tim.isRatingBlocked(r) } catch (_: RuntimeException) { true } }
                else Controls(false) { false }
            } catch (e: RuntimeException) {
                // No TV input service (not a TV, or an emulator without one): no controls to honour.
                Log.w(TAG, "parental controls unreadable", e)
                Controls(false) { false }
            }
        }
    }

    /**
     * True when parental controls are [on] and any of [ratings] (the provider's comma-separated
     * flattened ratings) is blocked. A rating that doesn't read counts as blocked: unknown is not safe.
     */
    internal fun blocked(ratings: String?, on: Boolean, blocks: (TvContentRating) -> Boolean): Boolean {
        if (!on || ratings.isNullOrBlank()) return false
        return ratings.split(',').map { it.trim() }.filter { it.isNotEmpty() }.any { s ->
            val r = try { TvContentRating.unflattenFromString(s) } catch (_: RuntimeException) { null }
            r == null || blocks(r)
        }
    }

    /** Browsable tuner and app channels, not the preview channels app rows come from. */
    private fun channels(context: Context): List<Channel> = try {
        val out = ArrayList<Channel>()
        context.contentResolver.query(
            TvContract.Channels.CONTENT_URI,
            arrayOf(TvContract.Channels._ID, TvContract.Channels.COLUMN_PACKAGE_NAME, TvContract.Channels.COLUMN_DISPLAY_NUMBER,
                TvContract.Channels.COLUMN_DISPLAY_NAME, TvContract.Channels.COLUMN_TYPE, TvContract.Channels.COLUMN_BROWSABLE, TvContract.Channels.COLUMN_LOCKED),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(4) == TvContract.Channels.TYPE_PREVIEW) continue
                if (!c.isNull(5) && c.getInt(5) == 0) continue
                out += Channel(c.getLong(0), c.getString(1), c.getString(2)?.takeIf { it.isNotBlank() }, c.getString(3)?.takeIf { it.isNotBlank() },
                    locked = !c.isNull(6) && c.getInt(6) == 1)
            }
        }
        sortByNumber(out)
    } catch (e: Exception) {
        Log.w(TAG, "channels unreadable", e)
        emptyList()
    }

    /** "2", "2-1", "10", "100": by each part as a number, channels without one last. */
    internal fun sortByNumber(list: List<Channel>): List<Channel> = list.sortedWith(compareBy<Channel> { it.number == null }
        .thenComparator { a, b -> compareNumbers(a.number.orEmpty(), b.number.orEmpty()) })

    private fun compareNumbers(a: String, b: String): Int {
        val pa = a.split('-', '.', ' ').map { it.toIntOrNull() ?: Int.MAX_VALUE }
        val pb = b.split('-', '.', ' ').map { it.toIntOrNull() ?: Int.MAX_VALUE }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val c = pa.getOrElse(i) { -1 }.compareTo(pb.getOrElse(i) { -1 })
            if (c != 0) return c
        }
        return 0
    }

    private fun nowOn(context: Context, channel: Long, now: Long): Programme? = try {
        context.contentResolver.query(
            TvContract.buildProgramsUriForChannel(channel, now, now + 1),
            arrayOf(TvContract.Programs.COLUMN_TITLE, TvContract.Programs.COLUMN_START_TIME_UTC_MILLIS,
                TvContract.Programs.COLUMN_END_TIME_UTC_MILLIS, TvContract.Programs.COLUMN_POSTER_ART_URI, TvContract.Programs.COLUMN_THUMBNAIL_URI,
                TvContract.Programs.COLUMN_CONTENT_RATING),
            null, null, null,
        )?.use { c ->
            if (!c.moveToFirst()) null
            else c.getString(0)?.takeIf { it.isNotBlank() }?.let { Programme(it, c.getLong(1), c.getLong(2), c.getString(4) ?: c.getString(3), c.getString(5)) }
        }
    } catch (e: Exception) {
        Log.w(TAG, "guide of $channel unreadable", e)
        null
    }
}
