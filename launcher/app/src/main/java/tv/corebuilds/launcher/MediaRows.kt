package tv.corebuilds.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Rows from media apps' libraries: apps that offer Android's media browser service (music,
 * podcasts, audiobooks, some video apps) are asked for the top of their library, and each
 * answer becomes a row. Many apps answer only callers they know (Android Auto, Google), so
 * an app that turns Core away is skipped. OK on a card asks the app to play that item and
 * opens the app; anything not playable just opens the app.
 */
internal object MediaRows {
    private const val TAG = "CoreMedia"
    private const val ACTION = "android.media.browse.MediaBrowserService"
    private const val MAX_ROWS = 4
    private const val MAX_CARDS = 15
    private const val CONNECT_MS = 2500L
    /** However many media apps the TV has, a refresh gives up waiting after this long. */
    private const val DEADLINE_MS = 5000L
    /** Libraries asked for at most, in the order Android lists the apps. */
    private const val MAX_SERVICES = 12
    /** Libraries change slowly: asked again after this long. */
    private const val FRESH_MS = 15 * 60_000L
    const val CARD_PREFIX = "coremedia:"

    private val thread by lazy { HandlerThread("core-media").apply { start() } }
    private val handler by lazy { Handler(thread.looper) }
    @Volatile private var cached: List<AppChannel> = emptyList()
    @Volatile private var cachedAt = 0L
    @Volatile private var loadedOnce = false
    private val refreshing = java.util.concurrent.atomic.AtomicBoolean(false)
    /** Four libraries asked at once; daemon threads, so a stuck app never holds Core open. */
    private val pool by lazy {
        java.util.concurrent.Executors.newFixedThreadPool(4) { r -> Thread(r, "core-media-load").apply { isDaemon = true } }
    }

    fun isCardLink(uri: String?) = uri?.startsWith(CARD_PREFIX) == true

    /**
     * Media apps' rows. The first call binds to the apps' services and waits, at most
     * [DEADLINE_MS]: off the main thread. After that the rows already read come back at once,
     * and a stale set is read again in the background for the next call.
     */
    fun homeChannels(context: Context, hidden: Set<Long>): List<AppChannel> {
        if (!WallClock.within(System.currentTimeMillis(), cachedAt, FRESH_MS)) {
            if (!loadedOnce) refresh(context)
            else if (refreshing.compareAndSet(false, true)) {
                val app = context.applicationContext
                Thread({ try { refresh(app) } finally { refreshing.set(false) } }, "core-media-refresh").apply { isDaemon = true }.start()
            }
        }
        return cached.filter { it.id !in hidden }
    }

    /**
     * Asks the libraries side by side and keeps the first [MAX_ROWS] that answer with something,
     * in the order Android lists the apps. Stops waiting at [DEADLINE_MS] or once the rows are
     * full; libraries still loading then are let go.
     */
    private fun refresh(context: Context) {
        val started = android.os.SystemClock.elapsedRealtime()
        val jobs = services(context).take(MAX_SERVICES).map { s -> pool.submit<AppChannel?> { load(context, s) } }
        val rows = ArrayList<AppChannel>()
        for (job in jobs) {
            if (rows.size >= MAX_ROWS) break
            val left = DEADLINE_MS - (android.os.SystemClock.elapsedRealtime() - started)
            if (left <= 0) break
            try { job.get(left, TimeUnit.MILLISECONDS)?.let { rows += it } } catch (_: Exception) { }
        }
        jobs.forEach { it.cancel(true) }
        Log.i(TAG, "${rows.size} media rows from ${jobs.size} apps in ${android.os.SystemClock.elapsedRealtime() - started} ms")
        cached = rows
        cachedAt = System.currentTimeMillis()
        loadedOnce = true
    }

    private fun services(context: Context): List<ComponentName> = try {
        context.packageManager.queryIntentServices(Intent(ACTION), 0)
            .map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
            .filter { it.packageName != context.packageName && !it.packageName.startsWith("com.android.") }
            .distinctBy { it.packageName }
    } catch (e: RuntimeException) {
        Log.w(TAG, "media services unreadable", e)
        emptyList()
    }

    private fun rowId(pkg: String) = -1L - (("coremedia/$pkg").hashCode().toLong() and 0x7FFFFFFFL)

    /** Connects, reads the root's children (one level down when the root holds only folders), disconnects. */
    private fun load(context: Context, service: ComponentName): AppChannel? {
        val pkg = service.packageName
        val label = try { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString() } catch (_: Exception) { pkg }
        var browser: MediaBrowser? = null
        val connected = CountDownLatch(1)
        var ok = false
        handler.post {
            browser = MediaBrowser(context.applicationContext, service, object : MediaBrowser.ConnectionCallback() {
                override fun onConnected() { ok = true; connected.countDown() }
                override fun onConnectionFailed() { connected.countDown() }
                override fun onConnectionSuspended() { connected.countDown() }
            }, null).also { b -> try { b.connect() } catch (e: RuntimeException) { connected.countDown() } }
        }
        try {
            if (!connected.await(CONNECT_MS, TimeUnit.MILLISECONDS) || !ok) return null
            val b = browser ?: return null
            var items = children(b, b.root)
            // A root of folders only ("Recent", "Playlists"): the first folder's contents are the row.
            if (items.isNotEmpty() && items.none { it.isPlayable }) items = children(b, items.first().mediaId.orEmpty())
            val cards = items.filter { it.mediaId != null }.take(MAX_CARDS).map { item ->
                val d = item.description
                WatchItem(
                    id = -1L - (("coremedia/$pkg/${item.mediaId}").hashCode().toLong() and 0x7FFFFFFFL),
                    title = d.title?.toString().orEmpty().ifBlank { label },
                    season = null, episode = null,
                    episodeTitle = d.subtitle?.toString(),
                    positionMs = 0, durationMs = 0,
                    packageName = pkg,
                    art = d.iconUri?.toString()?.takeIf { it.startsWith("https://") || it.startsWith("http://") },
                    intentUri = link(service, item.mediaId!!, item.isPlayable),
                )
            }
            if (cards.isEmpty()) return null
            return AppChannel(rowId(pkg), pkg, label, cards)
        } catch (e: Exception) {
            Log.i(TAG, "$pkg library unreadable: ${e.javaClass.simpleName}")
            return null
        } finally {
            handler.post { try { browser?.disconnect() } catch (_: RuntimeException) {} }
        }
    }

    private fun children(b: MediaBrowser, parent: String): List<MediaBrowser.MediaItem> {
        val done = CountDownLatch(1)
        var out: List<MediaBrowser.MediaItem> = emptyList()
        val callback = object : MediaBrowser.SubscriptionCallback() {
            override fun onChildrenLoaded(parentId: String, children: MutableList<MediaBrowser.MediaItem>) { out = children.toList(); done.countDown() }
            override fun onError(parentId: String) { done.countDown() }
        }
        handler.post { try { b.subscribe(parent, callback) } catch (e: RuntimeException) { done.countDown() } }
        done.await(CONNECT_MS, TimeUnit.MILLISECONDS)
        handler.post { try { b.unsubscribe(parent) } catch (_: RuntimeException) {} }
        return out
    }

    /** "coremedia:<package>/<service class>|<p or b>|<media id>". */
    internal fun link(service: ComponentName, mediaId: String, playable: Boolean): String =
        CARD_PREFIX + android.net.Uri.encode(service.flattenToString()) + "|" + (if (playable) "p" else "b") + "|" + android.net.Uri.encode(mediaId)

    internal data class Link(val service: ComponentName, val playable: Boolean, val mediaId: String)

    internal fun parse(uri: String): Link? {
        val parts = uri.removePrefix(CARD_PREFIX).split('|')
        if (parts.size != 3) return null
        val service = ComponentName.unflattenFromString(android.net.Uri.decode(parts[0])) ?: return null
        return Link(service, parts[1] == "p", android.net.Uri.decode(parts[2]))
    }

    /** Opens the app; for a playable item, also asks it to play that item. */
    fun open(context: Context, uri: String): Boolean {
        val link = parse(uri) ?: return false
        val pm = context.packageManager
        val launch = pm.getLeanbackLaunchIntentForPackage(link.service.packageName) ?: pm.getLaunchIntentForPackage(link.service.packageName)
        if (link.playable) handler.post {
            var browser: MediaBrowser? = null
            browser = MediaBrowser(context.applicationContext, link.service, object : MediaBrowser.ConnectionCallback() {
                override fun onConnected() {
                    try {
                        val b = browser ?: return
                        MediaController(context.applicationContext, b.sessionToken).transportControls.playFromMediaId(link.mediaId, null)
                    } catch (e: RuntimeException) {
                        Log.i(TAG, "play refused: ${e.javaClass.simpleName}")
                    }
                    // Kept a moment so the app takes the command before Core lets go.
                    handler.postDelayed({ try { browser?.disconnect() } catch (_: RuntimeException) {} }, 5000)
                }
            }, null).also { try { it.connect() } catch (_: RuntimeException) {} }
        }
        launch ?: return link.playable
        return try { context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (_: Exception) { false }
    }
}
