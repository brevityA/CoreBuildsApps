package tv.corebuilds.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import org.json.JSONArray
import java.io.File

/** One Core Motion loop from the suite's published live feed. */
internal data class MotionLoop(val title: String, val group: String, val url: String, val thumb: String) {
    val key: String get() = url.substringAfterLast('/').substringBeforeLast('.')
}

/**
 * Core Motion video wallpapers. The list is the Core Motion live feed (the
 * same raw.githubusercontent.com host as the still wallpapers); the chosen
 * loop is downloaded once (a few MB) to files/motion.mp4 and plays from there,
 * muted and looping, so the home never streams.
 */
internal object CoreMotion {
    private const val FEED = "https://raw.githubusercontent.com/brevityA/CoreBuildsApps/main/Motion/live-feed.json"

    private fun file(context: Context) = File(context.filesDir, "motion.mp4")
    private fun keyFile(context: Context) = File(context.filesDir, "motion.key")
    private fun thumbDir(context: Context) = File(context.cacheDir, "motion_thumbs").apply { mkdirs() }

    /** What the loop is made of, for [LookGallery] to keep a copy. */
    val FILES = listOf("motion.mp4", "motion.key")

    fun has(context: Context) = file(context).isFile
    fun path(context: Context): String? = file(context).takeIf { it.isFile }?.path
    fun currentKey(context: Context): String? = keyFile(context).takeIf { it.isFile }?.readText()

    fun clear(context: Context) {
        file(context).delete()
        keyFile(context).delete()
    }

    /** The feed's loops; cached so the browser opens instantly the second time. Network: off the main thread. */
    fun catalog(context: Context): List<MotionLoop> {
        val cache = File(context.cacheDir, "motion_feed.json")
        val text = try {
            String(WallpaperStore.fetch(FEED)).also { cache.writeText(it) }
        } catch (_: Exception) {
            cache.takeIf { it.isFile }?.readText() ?: return emptyList()
        }
        return try {
            val array = JSONArray(text)
            (0 until array.length()).mapNotNull { i ->
                val o = array.getJSONObject(i)
                val url = o.optString("url_1080p")
                if (url.isEmpty()) null
                else MotionLoop(o.optString("title"), o.optString("location").substringAfter("· ", "Motion"), url, o.optString("url_img"))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun thumb(context: Context, loop: MotionLoop) = try {
        val cached = File(thumbDir(context), loop.key + ".jpg")
        if (!cached.isFile && loop.thumb.isNotEmpty()) cached.writeBytes(WallpaperStore.fetch(loop.thumb))
        android.graphics.BitmapFactory.decodeFile(cached.path)
    } catch (_: Exception) {
        null
    }

    /** Downloads [loop] and makes it the video wallpaper. False when it could not be fetched. */
    fun download(context: Context, loop: MotionLoop): Boolean = try {
        save(context, loop.key, WallpaperStore.fetch(loop.url))
    } catch (_: Exception) {
        false
    }

    /** Makes [bytes] the video wallpaper. */
    fun save(context: Context, key: String, bytes: ByteArray): Boolean = try {
        val tmp = File(context.filesDir, "motion.tmp")
        tmp.writeBytes(bytes)
        tmp.renameTo(file(context)) && run { keyFile(context).writeText(key); true }
    } catch (_: java.io.IOException) {
        false
    }
}

/**
 * Plays the saved Core Motion loop behind the home: muted, looping, faded in
 * on its first frame. Paused with the activity; the decoder is released when
 * the view leaves the screen.
 */
internal class MotionView(context: Context) : TextureView(context), TextureView.SurfaceTextureListener {
    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var source: String? = null
    private var playing = false

    init {
        surfaceTextureListener = this
        alpha = 0f
        isOpaque = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** The file to loop, or null to stop and hide. */
    fun play(path: String?) {
        if (path == source && player != null) { resume(); return }
        source = path
        release()
        if (path != null && surface != null) start()
        if (path == null) animate().alpha(0f).setDuration(300).start()
    }

    fun pause() {
        playing = false
        try { player?.pause() } catch (_: IllegalStateException) { }
    }

    fun resume() {
        playing = true
        if (player == null) { if (source != null && surface != null) start(); return }
        try { player?.start() } catch (_: IllegalStateException) { }
    }

    /**
     * Home is no longer on screen: give the video decoder back. Cheap TV chips have one or
     * two, and a paused player keeps its own while Netflix or YouTube needs one. [resume]
     * opens the same loop again.
     */
    fun suspend() {
        playing = false
        release()
    }

    private fun start() {
        val path = source ?: return
        val s = surface ?: return
        playing = true
        try {
            player = MediaPlayer().apply {
                setDataSource(path)
                setSurface(s)
                isLooping = true
                setVolume(0f, 0f)
                setOnPreparedListener { if (playing) it.start() }
                setOnInfoListener { _, what, _ ->
                    if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                        animate().alpha(1f).setDuration(600).start()
                    }
                    false
                }
                setOnErrorListener { _, _, _ -> release(); true }
                prepareAsync()
            }
        } catch (_: Exception) {
            release()
        }
    }

    private fun release() {
        try { player?.release() } catch (_: Exception) { }
        player = null
        if (ValueAnimator.areAnimatorsEnabled()) animate().alpha(0f).setDuration(200).start() else alpha = 0f
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        surface = Surface(texture)
        if (source != null) start()
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        release()
        surface?.release()
        surface = null
        return true
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
}
