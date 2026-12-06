package tv.corebuilds.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Wallpaper plugins written for Projectivy Launcher, hosted by Core.
 *
 * The contract is Projectivy's published plugin API (Apache-2.0,
 * github.com/spocky/projectivy-plugin-wallpaper-provider, API version 1): a
 * service with the action [ACTION] and meta-data apiVersion, uuid, name,
 * settingsActivity, itemsCacheDurationMillis, updateMode, whose binder is
 * `IWallpaperProviderService { List<Wallpaper> getWallpapers(in Event) ... }`.
 * Core speaks that binder directly (no AIDL stubs, no parcelize): the parcel
 * layouts are written out in [request] and [readWallpapers].
 *
 * Core sends only TIME_ELAPSED and shows IMAGE, DRAWABLE and COLOR results;
 * VIDEO, LOTTIE and ANIMATED_DRAWABLE are skipped.
 */
internal object WallpaperPlugins {
    const val ACTION = "tv.projectivy.plugin.WALLPAPER_PROVIDER"
    const val ACTION_UPDATED = "tv.projectivy.plugin.action.WALLPAPER_PROVIDER_UPDATED"
    const val EXTRA_PROVIDER_ID = "tv.projectivy.plugin.extra.PROVIDER_ID"
    private const val DESCRIPTOR = "tv.projectivy.plugin.wallpaperprovider.api.IWallpaperProviderService"
    private const val API_VERSION = 1
    private const val EVENT_TIME_ELAPSED = 1
    private const val TAG = "CorePlugins"
    private const val PREFS = "wallpaper_plugin"
    private const val KEY_SELECTED = "selected"
    private const val MAX_BYTES = 25 * 1024 * 1024

    const val TYPE_IMAGE = 0
    const val TYPE_DRAWABLE = 1
    const val TYPE_COLOR = 5

    data class Plugin(
        val component: ComponentName,
        val name: String,
        val uuid: String?,
        val settings: ComponentName?,
        val cacheMs: Long,
    )

    data class Item(
        val uri: String,
        val type: Int,
        val displayMode: Int,
        val title: String?,
        val source: String?,
        val author: String?,
        val actionUri: String?,
    ) {
        val supported get() = type == TYPE_IMAGE || type == TYPE_DRAWABLE || type == TYPE_COLOR
    }

    /** Installed plugins that speak API version 1. */
    fun list(context: Context): List<Plugin> = try {
        context.packageManager.queryIntentServices(Intent(ACTION), PackageManager.GET_META_DATA).mapNotNull { info ->
            val s = info.serviceInfo ?: return@mapNotNull null
            val meta = s.metaData
            val api = meta?.get("apiVersion")?.toString()?.toIntOrNull() ?: API_VERSION
            if (api != API_VERSION) return@mapNotNull null
            val pm = context.packageManager
            val res = try { pm.getResourcesForApplication(s.applicationInfo) } catch (_: Exception) { null }
            fun text(key: String): String? {
                val id = meta?.getInt(key, 0) ?: 0
                if (id != 0 && res != null) try { return res.getString(id) } catch (_: Exception) { }
                return meta?.get(key)?.toString()
            }
            fun long(key: String): Long? {
                val id = meta?.getInt(key, 0) ?: 0
                if (id != 0 && res != null) try { return res.getInteger(id).toLong() } catch (_: Exception) { }
                return meta?.get(key)?.toString()?.toLongOrNull()
            }
            val settings = text("settingsActivity")?.let { cls ->
                ComponentName(s.packageName, if (cls.startsWith(".")) s.packageName + cls else cls)
            }
            Plugin(
                component = ComponentName(s.packageName, s.name),
                name = text("name") ?: s.loadLabel(pm).toString(),
                uuid = text("uuid"),
                settings = settings,
                cacheMs = (long("itemsCacheDurationMillis") ?: 0L).coerceAtLeast(5 * 60_000L),
            )
        }.sortedBy { it.name.lowercase() }
    } catch (_: RuntimeException) {
        emptyList()
    }

    fun selected(context: Context): ComponentName? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SELECTED, null)?.let(ComponentName::unflattenFromString)

    fun select(context: Context, plugin: ComponentName?) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
            if (plugin == null) remove(KEY_SELECTED) else putString(KEY_SELECTED, plugin.flattenToString())
        }.apply()
    }

    /** Binds, asks for wallpapers, unbinds. Blocks: call off the main thread. */
    fun fetch(context: Context, plugin: ComponentName, timeoutMs: Long = 10_000): List<Item> {
        var binder: IBinder? = null
        val ready = CountDownLatch(1)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) { binder = service; ready.countDown() }
            override fun onServiceDisconnected(name: ComponentName?) {}
            override fun onNullBinding(name: ComponentName?) { ready.countDown() }
        }
        val bound = try {
            context.bindService(Intent(ACTION).setComponent(plugin), connection, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            Log.w(TAG, "bind $plugin refused", e); false
        }
        if (!bound) return emptyList()
        return try {
            ready.await(timeoutMs, TimeUnit.MILLISECONDS)
            binder?.let { request(it) }.orEmpty().also { Log.i(TAG, "${plugin.packageName}: ${it.size} wallpapers") }
        } catch (e: Exception) {
            Log.w(TAG, "getWallpapers from $plugin failed", e)
            emptyList()
        } finally {
            try { context.unbindService(connection) } catch (_: IllegalArgumentException) { }
        }
    }

    /** getWallpapers(Event.TimeElapsed): transaction 1 of the interface. */
    private fun request(binder: IBinder): List<Item> {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeInt(1) // the "in Event" is not null
            data.writeInt(EVENT_TIME_ELAPSED) // Event.CREATOR peeks the type; TimeElapsed has no fields
            binder.transact(IBinder.FIRST_CALL_TRANSACTION, data, reply, 0)
            reply.readException()
            return readWallpapers(reply)
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    /** A typed list of Wallpaper: count, then per item a not-null flag and its fields in constructor order. */
    internal fun readWallpapers(reply: Parcel): List<Item> {
        val count = reply.readInt()
        if (count <= 0) return emptyList()
        return buildList {
            repeat(count.coerceAtMost(500)) {
                if (reply.readInt() == 0) return@repeat
                val uri = reply.readString() ?: return@repeat
                add(Item(uri, reply.readInt(), reply.readInt(), reply.readString(), reply.readString(), reply.readString(), reply.readString()))
            }
        }
    }

    /** One wallpaper's picture at most 1920 x 1080, or null when Core cannot show it. Network and disk: off the main thread. */
    fun picture(context: Context, item: Item): ByteArray? = try {
        when (item.type) {
            TYPE_COLOR -> png(solid(Color.parseColor(item.uri)))
            else -> {
                val uri = Uri.parse(item.uri)
                when (uri.scheme) {
                    "https" -> download(item.uri)
                    "content", "android.resource", "file" -> resource(context, uri)
                    else -> null // http: the launcher sends no clear-text traffic
                }
            }
        }
    } catch (e: Exception) {
        Log.w(TAG, "wallpaper ${item.uri} unreadable", e)
        null
    }

    private fun resource(context: Context, uri: Uri): ByteArray? {
        val bytes = try { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } } catch (_: Exception) { null }
        if (bytes != null) {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth > 0) return bytes
        }
        // A vector or shape drawable: draw it at screen size from the plugin's own resources.
        if (uri.scheme != "android.resource") return null
        val pkg = uri.authority ?: return null
        val res = context.packageManager.getResourcesForApplication(pkg)
        val id = uri.pathSegments.lastOrNull()?.toIntOrNull()
            ?: uri.pathSegments.takeIf { it.size == 2 }?.let { res.getIdentifier(it[1], it[0], pkg) }
            ?: return null
        val drawable = res.getDrawable(id, null)
        val bitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, bitmap.width, bitmap.height)
        drawable.draw(Canvas(bitmap))
        return png(bitmap)
    }

    private fun solid(color: Int) = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    private fun png(bitmap: Bitmap): ByteArray =
        java.io.ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    private fun download(url: String): ByteArray? {
        var target = URL(url)
        repeat(4) {
            require(target.protocol == "https") { "not https" }
            val c = target.openConnection() as HttpURLConnection
            c.connectTimeout = 8000
            c.readTimeout = 20000
            c.instanceFollowRedirects = false
            try {
                when (c.responseCode) {
                    in 300..399 -> { target = URL(target, c.getHeaderField("Location") ?: return null); return@repeat }
                    200 -> {
                        if (c.contentLengthLong > MAX_BYTES) return null
                        return c.inputStream.use { input ->
                            val out = java.io.ByteArrayOutputStream()
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                if (out.size() > MAX_BYTES) return null
                            }
                            out.toByteArray()
                        }
                    }
                    else -> return null
                }
            } finally {
                c.disconnect()
            }
        }
        return null
    }
}
