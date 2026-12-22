package dev.corebuilds.line

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Core Line's games as a Home feed for the Core Builds Launcher: the launcher finds this by
 * its `tv.corebuilds.action.HOME_FEED` intent filter and reads `items` and `info` (spec:
 * launcher/docs/core-home-feed.md).
 *
 * Read-only, and readable by any app on the TV, so it carries game names, scores and channel
 * *names* only: never a stream URL, the playlist link or a login.
 *
 * A read never waits on the network. It answers with what is known and, when a league is
 * due, reads it in the background and tells the launcher (notifyChange) when it changed.
 */
class HomeFeedProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val ctx = context?.applicationContext ?: return null
        val cursor = when (uri.pathSegments.firstOrNull()) {
            "items" -> items(ctx)
            "info" -> MatrixCursor(arrayOf("title")).apply { addRow(arrayOf<Any>(HomeFeed.TITLE)) }
            else -> return null
        }
        cursor.setNotificationUri(ctx.contentResolver, base(ctx))
        return cursor
    }

    private fun items(ctx: Context): MatrixCursor {
        val now = System.currentTimeMillis()
        val config = HomeFeedCache.config(ctx)
        val cards = HomeFeed.cards(HomeFeedCache.snapshot(ctx, now), config, now)
        return MatrixCursor(COLUMNS).apply {
            for (c in cards) addRow(arrayOf<Any>(c.id, HomeFeed.ROW, c.title, c.subtitle, c.state, c.startMs, c.link, c.category))
        }
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("read-only")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("read-only")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("read-only")

    companion object {
        val COLUMNS = arrayOf("_id", "row", "title", "subtitle", "state", "start_time", "intent_uri", "category")

        fun base(context: Context): Uri = Uri.parse("content://${context.packageName}.homefeed")
    }
}

/**
 * The games the feed shows, per league, kept for the life of the process and read again on
 * the launcher's Scores schedule: every minute while a game is live, every 5 minutes when one
 * starts within the hour, else every 30 minutes; 3 minutes after a failure. One read at a time.
 *
 * Reads happen when the launcher asks (it asks each time Home comes back). While a game is
 * live or about to start, and the launcher read the feed in the last [WATCHED_MS], the cache
 * also reads again on its own when due, and tells the launcher only when something changed:
 * a score on a Home left in front stays current without the launcher polling.
 */
object HomeFeedCache {
    private const val TAG = "CoreLineFeed"
    const val LIVE_MS = 60_000L
    const val SOON_MS = 5 * 60_000L
    const val IDLE_MS = 30 * 60_000L
    const val RETRY_MS = 3 * 60_000L
    /** Self-refresh stops once the launcher has not read the feed for this long: nobody is looking. */
    const val WATCHED_MS = 10 * 60_000L
    /**
     * Self-refresh at most this often. A live game's clock changes every read, and each change
     * rebuilds the launcher's rows: the launcher holds its own score rows to one rebuild in 2 minutes.
     */
    const val REFRESH_MIN_MS = 2 * 60_000L

    private val games = ConcurrentHashMap<String, List<EspnFeed.Game>>()
    private val fetchedAt = ConcurrentHashMap<String, Long>()
    private val failedAt = ConcurrentHashMap<String, Long>()
    private val reading = AtomicBoolean(false)
    private val io = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "coreline-feed").apply { isDaemon = true } }
    @Volatile private var lastQuery = 0L
    @Volatile private var refresh: ScheduledFuture<*>? = null
    @Volatile private var config: HomeFeedConfig? = null
    private val configLock = Any()
    /** A read was asked for while one ran: read again for what is still due when it ends. */
    private val readAgain = AtomicBoolean(false)

    // Loading and forgetting share one lock, so a load begun before new settings arrived can never
    // publish the old leagues after them.
    fun config(context: Context): HomeFeedConfig = config ?: synchronized(configLock) {
        config ?: HomeFeedConfig.load(context).also { config = it }
    }

    /** The page sent new settings: forget leagues no longer chosen, and have the launcher read again. */
    fun configChanged(context: Context) {
        val keep = synchronized(configLock) {
            config = null
            config(context)
        }.leagues.map { it.id }.toSet()
        games.keys.retainAll(keep); fetchedAt.keys.retainAll(keep); failedAt.keys.retainAll(keep)
        notifyFeed(context)
    }

    /** What is known now, in league order; reads the leagues that are due in the background. */
    fun snapshot(context: Context, now: Long): List<EspnFeed.Game> {
        lastQuery = now
        val leagues = config(context).leagues
        readDue(context, leagues.filter { due(it.id, now) })
        return leagues.flatMap { games[it.id].orEmpty() }
    }

    /** True when a read started; its end notifies the launcher (if changed) and arms the next self-refresh. */
    private fun readDue(context: Context, due: List<HomeFeedConfig.League>): Boolean {
        if (due.isEmpty()) return false
        if (!reading.compareAndSet(false, true)) { readAgain.set(true); return false }
        return try {
            io.execute {
                var changed = false
                try {
                    for (league in due) {
                        try {
                            val got = EspnFeed.fetch(league)
                            if (games.put(league.id, got) != got) changed = true
                            fetchedAt[league.id] = System.currentTimeMillis()
                            failedAt.remove(league.id)
                        } catch (e: Exception) {
                            failedAt[league.id] = System.currentTimeMillis()
                            Log.w(TAG, "${league.id} failed: ${e.javaClass.simpleName}")
                        }
                    }
                } finally {
                    reading.set(false)
                }
                if (changed) notifyFeed(context)
                // A league chosen (or asked for) during this read: read it now rather than at the next query.
                val at = System.currentTimeMillis()
                if (!(readAgain.getAndSet(false) && readDue(context, config(context).leagues.filter { due(it.id, at) }))) scheduleRefresh(context)
            }
            true
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            reading.set(false)
            false
        }
    }

    /** The next self-refresh, while a game is live or soon and someone read the feed lately; else none. */
    private fun scheduleRefresh(context: Context) {
        refresh?.cancel(false)
        refresh = null
        val now = System.currentTimeMillis()
        val leagues = config(context).leagues
        val delay = refreshDelay(leagues.map { games[it.id].orEmpty() }, now, lastQuery) ?: return
        try {
            refresh = io.schedule({
                val at = System.currentTimeMillis()
                // Nothing due yet (a league resting after a failure): look again later rather than stop.
                if (at - lastQuery < WATCHED_MS && !readDue(context, config(context).leagues.filter { due(it.id, at) })) scheduleRefresh(context)
            }, delay, TimeUnit.MILLISECONDS)
        } catch (_: java.util.concurrent.RejectedExecutionException) { }
    }

    /** How long until the cache reads again on its own, or null when it should wait for the launcher. */
    internal fun refreshDelay(perLeague: List<List<EspnFeed.Game>>, now: Long, lastQuery: Long): Long? {
        if (now - lastQuery >= WATCHED_MS) return null
        val soonest = perLeague.minOfOrNull { interval(it, now) } ?: return null
        return if (soonest < IDLE_MS) maxOf(soonest, REFRESH_MIN_MS) else null
    }

    private fun notifyFeed(context: Context) {
        try { context.contentResolver.notifyChange(HomeFeedProvider.base(context), null) } catch (_: Exception) { }
    }

    internal fun due(id: String, now: Long): Boolean {
        failedAt[id]?.let { if (now - it < RETRY_MS) return false }
        val last = fetchedAt[id] ?: return true
        return now - last >= interval(games[id].orEmpty(), now)
    }

    internal fun interval(list: List<EspnFeed.Game>, now: Long): Long = when {
        list.any { it.state == EspnFeed.State.LIVE } -> LIVE_MS
        // A game whose start has passed without ESPN saying it began is about to: keep looking.
        list.any { it.state == EspnFeed.State.UPCOMING && it.startMs in 1..(now + 60 * 60_000L) } -> SOON_MS
        else -> IDLE_MS
    }
}
