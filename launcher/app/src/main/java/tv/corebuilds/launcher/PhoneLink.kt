package tv.corebuilds.launcher

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The phone as a remote, a keyboard and a way to arrange Home: a page this TV serves on the home
 * network ([PhoneServer]) to a phone that scanned the code on screen. Off until started, a new key
 * every time, and off again after [IDLE_MS] with nothing sent, when Core ends, or from either end.
 *
 * It does no more than someone holding the remote: keys go to the window in front, so a PIN or the
 * kids' lock stops the phone as it stops the remote, and arranging Home needs Home on screen.
 */
internal object PhoneLink {
    const val IDLE_MS = 30 * 60_000L
    /** In [Bridge.PREFS]: Core Keys shows the sign over other apps and keeps Core awake while it is on. */
    const val KEY_ON = "phone_on"
    private const val TAG = "CorePhone"
    private const val MAX_TEXT = 2_000
    private const val MAX_JSON = 256 * 1024
    private const val MAX_PAGES = 256

    private class Live(val key: ByteArray, val address: InetAddress, val app: Context) {
        lateinit var server: PhoneServer
        /** The last number each opened page used: a message sent twice is refused. */
        val pages = HashMap<String, Long>()
    }

    @Volatile private var live: Live? = null
    @Volatile private var usedAt = 0L
    /** Home, while its screen exists. */
    @Volatile var home: PhoneHome? = null
    /** On the main thread: it started, stopped, or a phone joined. */
    var onChange: (() -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())
    private val idle = Runnable { lookIdle() }

    val on get() = live != null
    val joined get() = live?.let { l -> synchronized(l) { l.pages.isNotEmpty() } } == true

    /** What the QR code says; the key is after the #, which a browser keeps to itself. */
    val link: String? get() = live?.let { "http://${it.address.hostAddress}:${it.server.port}/#${Base64.encodeToString(it.key, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)}" }

    /** False when the TV is on no home network, or would not open a port. Blocks briefly: off the main thread. */
    @Synchronized
    fun start(context: Context, address: InetAddress? = PhoneServer.lanAddress()): Boolean {
        val app = context.applicationContext
        if (Bridge.isAddon(app)) return false
        stop()
        val l = Live(PhoneCrypto.newKey(), address ?: return false, app)
        val page = page(app)
        l.server = PhoneServer({ page }) { handle(l, it) }
        try {
            l.server.start(l.address)
        } catch (e: java.io.IOException) {
            Log.w(TAG, "no port: ${e.javaClass.simpleName}")
            l.server.close()
            return false
        }
        live = l
        usedAt = SystemClock.elapsedRealtime()
        main.removeCallbacks(idle)
        main.postDelayed(idle, IDLE_MS)
        tell(app, true)
        Log.i(TAG, "on")
        return true
    }

    @Synchronized
    fun stop() {
        val l = live ?: return
        live = null
        main.removeCallbacks(idle)
        l.server.close()
        l.key.fill(0)
        tell(l.app, false)
        Log.i(TAG, "off")
    }

    private fun tell(app: Context, on: Boolean) {
        app.getSharedPreferences(Bridge.PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply()
        main.post { onChange?.invoke() }
    }

    /** The TV moved to another network: the code on screen would lead nowhere. */
    fun moved(): Boolean = live?.let { it.address != PhoneServer.lanAddress() } == true

    private fun lookIdle() {
        if (!on) return
        val left = usedAt + IDLE_MS - SystemClock.elapsedRealtime()
        if (left > 0) main.postDelayed(idle, left) else stop()
    }

    /** The page with this TV's words in it. They are the app's own strings, kept from ending the script they sit in. */
    internal fun page(context: Context): ByteArray {
        val words = JSONObject()
        WORDS.forEach { (name, id) -> words.put(name, context.getString(id)) }
        val lang = context.resources.configuration.locales[0].toLanguageTag()
        return context.assets.open("phone/index.html").use { String(it.readBytes()) }
            .replace("__LANG__", lang.filter { it.isLetterOrDigit() || it == '-' })
            .replace("__WORDS__", words.toString().replace("<", "\\u003c")).toByteArray()
    }

    // ------------------------------------------------------------ messages

    /** [4 bytes: the JSON's length][JSON][a picture, or nothing] */
    internal fun pack(json: JSONObject): ByteArray {
        val text = json.toString().toByteArray()
        return ByteBuffer.allocate(4 + text.size).putInt(text.size).put(text).array()
    }

    private fun handle(l: Live, sealed: ByteArray): ByteArray? {
        val plain = PhoneCrypto.open(l.key, PhoneCrypto.TO_TV, sealed) ?: return null
        if (live !== l || plain.size < 4) return null
        // The timer stands still while the TV sleeps; the clock does not.
        if (SystemClock.elapsedRealtime() - usedAt >= IDLE_MS) { main.post { if (live === l) stop() }; return null }
        val size = ByteBuffer.wrap(plain).int
        if (size !in 2..minOf(plain.size - 4, MAX_JSON)) return null
        val ask = try { JSONObject(String(plain, 4, size)) } catch (_: org.json.JSONException) { return null }
        val id = ask.optString("page").takeIf { it.length in 8..64 } ?: return null
        val n = ask.optLong("n", -1L)
        val first = synchronized(l) {
            if (n <= (l.pages[id] ?: 0L) || id !in l.pages && l.pages.size >= MAX_PAGES) return null
            l.pages.isEmpty().also { l.pages[id] = n }
        }
        if (first) main.post { onChange?.invoke() }
        usedAt = SystemClock.elapsedRealtime()
        // The number goes back with the answer: one answer cannot stand in for another.
        val out = (answer(l.app, ask, plain, 4 + size) ?: JSONObject().put("ok", true)).put("n", n).put("page", id)
        val bytes = PhoneCrypto.seal(l.key, PhoneCrypto.TO_PHONE, pack(out))
        if (ask.optString("do") == "bye") main.postDelayed({ if (live === l) stop() }, 300)
        return bytes
    }

    private fun no(why: String) = JSONObject().put("ok", false).put("why", why)

    /** Null is a plain yes. */
    private fun answer(app: Context, ask: JSONObject, plain: ByteArray, at: Int): JSONObject? {
        val h = home
        return when (ask.optString("do")) {
            "hello" -> JSONObject().put("ok", true).put("tv", android.os.Build.MODEL)
            "bye" -> null
            "key" -> send(PhoneInput.key(app, PhoneKey.of(ask.optString("key")) ?: return no("bad")))
            "text" -> ask.optString("text").let { if (it.isEmpty() || it.length > MAX_TEXT) no("bad") else send(PhoneInput.text(app, it)) }
            "home" -> if (h == null) no("home") else onMain { h.describe() }
            "favourites" -> change(h) { it.order(strings(ask.optJSONArray("order"))) }
            "rows" -> change(h) { it.rows(strings(ask.optJSONArray("order"))) }
            "row" -> change(h) { it.row(ask.optString("id"), ask.optBoolean("on")) }
            "app" -> change(h) {
                if (ask.has("favourite")) it.favourite(ask.optString("id"), ask.optBoolean("favourite")) else it.hide(ask.optString("id"), ask.optBoolean("hidden"))
            }
            "picture" -> when {
                plain.size <= at -> no("bad")
                h == null || !onHome(h) -> no("home")
                // Read and saved here, then shown on the main thread.
                else -> {
                    val picture = WallpaperStore.importBytes(app, plain.copyOfRange(at, plain.size), "phone") ?: return no("picture")
                    change(h) { it.wallpaper(picture) }
                }
            }
            "look" -> JSONObject().put("ok", true).put("look", LookShare.toJson(app, app.getString(R.string.look_name, android.os.Build.MODEL)))
            "use look" -> change(h) { it.look(ask.optString("look")) }
            else -> no("bad")
        }
    }

    private fun send(r: PhoneInput.Result): JSONObject? = if (r == PhoneInput.Result.DONE) null else no(r.why)

    private fun strings(a: JSONArray?): List<String> = a?.let { (0 until minOf(it.length(), 2_000)).map { i -> it.optString(i) } }.orEmpty()

    private fun onHome(h: PhoneHome) = onMain { JSONObject().put("yes", h.ready()) }.optBoolean("yes")

    private fun change(h: PhoneHome?, act: (PhoneHome) -> Boolean): JSONObject? {
        if (h == null) return no("home")
        val r = onMain { if (!h.ready()) no("home") else JSONObject().put("ok", act(h)).put("why", "bad") }
        return if (r.optBoolean("ok")) null else r
    }

    /** Home's state belongs to the main thread. A TV too busy to answer says so, and the change is not made later behind the user's back. */
    private fun onMain(act: () -> JSONObject): JSONObject {
        val done = CountDownLatch(1)
        val taken = AtomicBoolean(false)
        var out = no("busy")
        main.post {
            if (taken.compareAndSet(false, true)) {
                out = try { act() } catch (e: RuntimeException) { Log.w(TAG, "not done: ${e.javaClass.simpleName}"); no("bad") }
                done.countDown()
            }
        }
        if (!done.await(4, TimeUnit.SECONDS) && !taken.compareAndSet(false, true)) done.await(6, TimeUnit.SECONDS)
        return out
    }

    /** What the page says, by the name it uses for it. */
    private val WORDS = linkedMapOf(
        "title" to R.string.phone_title, "remote" to R.string.phone_tab_remote, "type" to R.string.phone_tab_type,
        "picture" to R.string.phone_tab_look, "home" to R.string.phone_tab_home,
        "up" to R.string.phone_up, "down" to R.string.phone_down, "left" to R.string.phone_left, "right" to R.string.phone_right,
        "ok" to R.string.phone_ok, "back" to R.string.phone_back, "homeKey" to R.string.phone_home_key, "play" to R.string.phone_play,
        "louder" to R.string.phone_louder, "quieter" to R.string.phone_quieter, "mute" to R.string.phone_mute,
        "typeHint" to R.string.phone_type_hint, "send" to R.string.phone_send, "erase" to R.string.phone_erase, "enter" to R.string.phone_enter,
        "pictureHint" to R.string.phone_picture_hint, "pick" to R.string.phone_picture_pick, "set" to R.string.phone_picture_set,
        "lookHint" to R.string.phone_look_hint, "lookSave" to R.string.phone_look_save, "lookUse" to R.string.phone_look_use,
        "favourites" to R.string.phone_favourites, "rows" to R.string.phone_rows, "apps" to R.string.phone_apps,
        "moveUp" to R.string.phone_move_up, "moveDown" to R.string.phone_move_down, "favourite" to R.string.phone_favourite, "shown" to R.string.phone_shown,
        "done" to R.string.phone_done, "off" to R.string.phone_turn_off, "sending" to R.string.phone_sending,
        "whyHome" to R.string.phone_why_home, "whyApps" to R.string.phone_why_apps, "whyField" to R.string.phone_why_field,
        "whyLetters" to R.string.phone_why_letters, "whyPicture" to R.string.phone_why_picture, "whyBusy" to R.string.phone_why_busy,
        "whyBad" to R.string.phone_why_bad, "gone" to R.string.phone_gone, "scan" to R.string.phone_scan_again,
    )
}

/** What the phone may do to Home, on the main thread. [LauncherActivity] is the only one ([PhonePages]). */
internal interface PhoneHome {
    /** Home is on screen with nothing locked over it. */
    fun ready(): Boolean
    fun describe(): JSONObject
    fun order(favourites: List<String>): Boolean
    fun rows(order: List<String>): Boolean
    fun row(id: String, on: Boolean): Boolean
    fun favourite(id: String, on: Boolean): Boolean
    fun hide(id: String, hidden: Boolean): Boolean
    fun wallpaper(bitmap: android.graphics.Bitmap): Boolean
    fun look(json: String): Boolean
}
