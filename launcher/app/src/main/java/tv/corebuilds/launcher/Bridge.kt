package tv.corebuilds.launcher

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Messenger
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import java.util.concurrent.CopyOnWriteArraySet

/**
 * The launcher and its Core Keys add-on, two APKs built from the same source.
 *
 * Google Play Protect blocks a sideloaded app that declares an accessibility
 * service or a notification listener, so the launcher declares neither: the
 * key service (Quick settings over any app, remote buttons, auto-switch,
 * start-up) and the media listener (Now playing) ship in the add-on,
 * `<launcher package>.keys`, signed with the same key.
 *
 * The add-on keeps no settings of its own. Its services run inside a
 * [BridgeContext], whose preferences are the launcher's, read and written
 * through [BridgeProvider]; the provider answers only the add-on (same
 * signature permission, same package name stem).
 */
internal object Bridge {
    const val SUFFIX = ".keys"
    const val PREFS = "bridge"
    const val NOW_PLAYING = "now_playing"
    private const val KEY_LEARNING = "learning"
    private const val TAG = "CoreBridge"

    fun isAddon(context: Context) = context.packageName.endsWith(SUFFIX)
    fun launcherPackage(context: Context) = context.packageName.removeSuffix(SUFFIX)
    fun addonPackage(context: Context) = launcherPackage(context) + SUFFIX
    fun authority(context: Context) = launcherPackage(context) + ".bridge"
    fun permission(context: Context) = launcherPackage(context) + ".permission.BRIDGE"
    fun uri(context: Context, file: String): Uri = Uri.parse("content://${authority(context)}/$file")

    /** Core's Home, from either APK. */
    fun launcherIntent(context: Context): Intent = Intent().setClassName(launcherPackage(context), LauncherActivity::class.java.name)

    /** The add-on's installed versionCode, or null when it is not installed. */
    fun addonVersion(context: Context): Long? = try {
        context.packageManager.getPackageInfo(addonPackage(context), 0).longVersionCode
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    fun addonVersionName(context: Context): String = try {
        context.packageManager.getPackageInfo(addonPackage(context), 0).versionName ?: "?"
    } catch (_: PackageManager.NameNotFoundException) {
        "?"
    }

    fun addonInstalled(context: Context) = addonVersion(context) != null

    /** The add-on's key service is switched on in Accessibility. */
    fun keysOn(context: Context) = enabled(context, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)

    /** Where Core Keys stands, as the launcher shows it. */
    enum class Keys {
        /** The add-on is not installed. */
        MISSING,
        /** Installed, never switched on. */
        OFF,
        /** Installed from a file on Android 13+: Android will not let it be switched on. */
        RESTRICTED,
        /** It was on and Android switched it off: a force-stop or a cleaner app does this. */
        STOPPED,
        /** Core switched it off while none of its jobs was set up ([KeysPark]); it comes back with one. */
        PARKED,
        /**
         * On the list but not running: it crashed and Android waits up to 30 minutes before
         * starting it again. Home goes to the TV's own screen meanwhile. [HomeHold] restarts it.
         */
        STALLED,
        ON,
    }

    private const val KEY_SEEN_ON = "keys_seen_on"
    /** When Core Keys last saw one of Core's windows: written by Core Keys, read by [HomeHold]. */
    const val KEY_HEARD = "keys_heard_at"

    /** When Android was last asked to replace Core with its update; 0 once that is over. Written by Core, read by Core Keys. */
    private const val KEY_UPDATING = "core_updating_at"
    /** An update nobody answered is not one any more. */
    private const val UPDATING_MS = 5 * 60_000L

    @android.annotation.SuppressLint("ApplySharedPref")
    fun updating(context: Context, on: Boolean) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (on || p.contains(KEY_UPDATING)) p.edit().apply { if (on) putLong(KEY_UPDATING, System.currentTimeMillis()) else remove(KEY_UPDATING) }.commit()
    }

    /** Core is being replaced right now, or Android is asking whether it may be. */
    fun isUpdating(since: Long): Boolean = since > 0L && System.currentTimeMillis() - since in 0..UPDATING_MS
    fun updatingSince(prefs: SharedPreferences): Long = prefs.getLong(KEY_UPDATING, 0L)

    fun heardAt(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_HEARD, 0L)
    /** This TV's accessibility manager has once listed Core Keys as running: its "not running" can be believed. */
    private const val KEY_SEEN_BOUND = "keys_seen_bound"
    private const val KEY_KEEP_ON = "keep_keys_on"

    /** Launcher side; also remembers that Core Keys was on, which is how [Keys.STOPPED] is told from [Keys.OFF]. */
    fun keys(context: Context): Keys {
        if (!addonInstalled(context)) return Keys.MISSING
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (keysOn(context)) {
            if (!p.getBoolean(KEY_SEEN_ON, false)) p.edit().putBoolean(KEY_SEEN_ON, true).apply()
            // Listed is not running: a crashed service stays listed. Unknown counts as running, and
            // so does "not running" until this TV's list has once shown Core Keys running: a
            // firmware whose list never shows it would otherwise have it restarted every 10 minutes.
            return when (keysBound(context)) {
                true -> { if (!p.getBoolean(KEY_SEEN_BOUND, false)) p.edit().putBoolean(KEY_SEEN_BOUND, true).apply(); Keys.ON }
                false -> if (p.getBoolean(KEY_SEEN_BOUND, false)) Keys.STALLED else Keys.ON
                null -> Keys.ON
            }
        }
        return when {
            KeysPark.parked(context) -> Keys.PARKED
            keysRestricted(context) -> Keys.RESTRICTED
            p.getBoolean(KEY_SEEN_ON, false) -> Keys.STOPPED
            else -> Keys.OFF
        }
    }

    /**
     * Android 13+ keeps an app installed from a file (Downloader, a file manager)
     * out of Accessibility, and Google TV's Settings accepts OK and silently does
     * nothing: no "Allow restricted settings" either. Core's own install (a session
     * with no file source) is not restricted. True only when Android says so.
     */
    fun keysRestricted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        // The restriction itself is an app-op the launcher may not read (SecurityException on
        // Android 14), so read what sets it: Android restricts installs whose source is a file.
        return try {
            val source = context.packageManager.getInstallSourceInfo(addonPackage(context)).packageSource
            source == android.content.pm.PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE ||
                source == android.content.pm.PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE
        } catch (_: Exception) {
            false
        }
    }

    /** The launcher may write Accessibility itself: granted once over adb, as Monet and Projectivy ask. */
    fun canWriteSecure(context: Context) =
        context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun keepKeysOn(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_KEEP_ON, true)

    fun setKeepKeysOn(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_KEEP_ON, on).apply()
    }

    fun keysComponent(context: Context) = "${addonPackage(context)}/${CoreKeysService::class.java.name}"

    /**
     * Launcher side, on resume: Core Keys was on, Android switched it off, and
     * the user granted the permission and left "Keep Core Keys on" on: switch
     * it back on. Never switches on a service that was never on.
     */
    fun restoreKeys(context: Context): Boolean {
        if (isAddon(context)) return false
        // keys() first: it is what remembers Core Keys was on, even while the grant is missing.
        if (keys(context) != Keys.STOPPED) return false
        if (!canWriteSecure(context) || !keepKeysOn(context)) return false
        return try {
            val cr = context.contentResolver
            val list = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                ?.split(':')?.filter { it.isNotBlank() && !it.startsWith(addonPackage(context) + "/") }.orEmpty()
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (list + keysComponent(context)).joinToString(":"))
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            Log.i(TAG, "Core Keys switched back on")
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "could not switch Core Keys back on", e)
            false
        }
    }

    /**
     * Launcher side, with the adb grant: Core Keys on or off Android's accessibility list, other
     * services kept. [KeysPark] takes an idle one off and puts it back when it has work again.
     */
    fun setKeysListed(context: Context, on: Boolean): Boolean = try {
        val cr = context.contentResolver
        val others = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.split(':')?.filter { it.isNotBlank() && !it.startsWith(addonPackage(context) + "/") }.orEmpty()
        Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (if (on) others + keysComponent(context) else others).joinToString(":"))
        if (on) Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        true
    } catch (e: RuntimeException) {
        Log.w(TAG, "could not switch Core Keys ${if (on) "on" else "off"}", e)
        false
    }

    /**
     * Core Keys is bound, that is running, as Android's accessibility manager sees it: its list of
     * enabled services holds only bound ones, while the setting also keeps a crashed one. Null
     * when Android would not say.
     */
    fun keysBound(context: Context): Boolean? = try {
        val am = context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
        val addon = addonPackage(context)
        am?.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            ?.any { it.resolveInfo?.serviceInfo?.packageName == addon }
    } catch (_: RuntimeException) {
        null
    }

    /** The add-on's media listener is allowed in Notification access. */
    fun mediaOn(context: Context) = enabled(context, "enabled_notification_listeners")

    private fun enabled(context: Context, key: String) = try {
        Settings.Secure.getString(context.contentResolver, key)?.split(':')?.any { it.startsWith(addonPackage(context) + "/") } == true
    } catch (_: RuntimeException) {
        false
    }

    /** In the add-on, a context whose preferences are the launcher's; in the launcher, [context] itself. */
    fun wrap(context: Context): Context = if (isAddon(context) && context !is BridgeContext) BridgeContext(context) else context

    // ------------------------------------------------------------ the look, for Quick settings over other apps

    /** Launcher side, on leaving Home: the accent it showed, which may come from the wallpaper or an app. */
    fun publishAccent(context: Context) {
        if (isAddon(context)) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt("accent1", Accent.primary).putInt("accent2", Accent.secondary).apply()
    }

    /**
     * Add-on side, before the sheet is drawn: in one process this was simply
     * the launcher's state; here it is read from the launcher's settings.
     * Imported font files stay in the launcher's storage, so a custom font
     * falls back to the system face here.
     */
    fun applyLook(context: Context) {
        val s = try { LauncherPreferences.readSettings(context) } catch (_: RuntimeException) { return }
        Motion.level = Performance.motion(s.style.motion)
        Motion.feel = s.style.feel
        Fonts.use(context, s.style.headlineFont, s.style.bodyFont)
        Palette.use(s.style.surface, s.style.textTone, s.style.highContrast)
        Look.current = Look.of(s.theme).withShape(s.style.cardShape).withFeel(s.style.feel)
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p.contains("accent1")) Accent.restore(p.getInt("accent1", Accent.CORE_PRIMARY), p.getInt("accent2", Accent.CORE_SECONDARY))
    }

    // ------------------------------------------------------------ learning a remote button

    /** Launcher side: the Customise panel is (or stops) waiting for a button; the add-on's service hears it. */
    fun setLearning(context: Context, on: Boolean) {
        if (isAddon(context)) return
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_LEARNING, on).apply()
        } catch (_: RuntimeException) {
        }
    }

    /**
     * Add-on side: a per-app scene's sleep timer or frame-rate setting. The
     * add-on holds no settings permission of its own; the launcher writes it
     * with the user's adb grant, and only these two keys. False when it could not.
     */
    /** From Core Keys: the pairing code, or giving up. The launcher does the pairing. */
    fun pairCall(context: Context, method: String, code: String? = null) {
        val app = context.applicationContext
        try {
            call(app, method, code, null)
        } catch (e: RuntimeException) {
            Log.w(TAG, "pairing call refused", e)
        }
    }

    fun writeSceneSetting(context: Context, key: String, value: String): Boolean = try {
        val app = context.applicationContext
        call(app, BridgeProvider.SCENE, key, Bundle().apply { putString("value", value) })
            ?.getBoolean("ok") == true
    } catch (e: RuntimeException) {
        Log.w(TAG, "scene setting not delivered", e)
        false
    }

    /** Add-on side: the launcher opens Home through adb. Blocks: off the main thread. */
    fun homeNow(context: Context): Boolean = try {
        val app = context.applicationContext
        call(app, BridgeProvider.HOME_NOW, null, null)?.getBoolean("ok") == true
    } catch (e: RuntimeException) {
        Log.w(TAG, "home not delivered", e)
        false
    }

    /**
     * Add-on side: something of Core's process to watch, which Android reports on when that
     * process ends; [leaving] hears first when Core ends it on purpose. Null when Core did not
     * answer. Blocks while Core starts: off the main thread.
     */
    fun alive(context: Context, leaving: IBinder): IBinder? = try {
        call(context, BridgeProvider.ALIVE, null, Bundle().apply { putBinder("leaving", leaving); putBoolean("phone", true) })?.getBinder("core")
    } catch (e: RuntimeException) {
        Log.w(TAG, "Core did not answer", e)
        null
    }

    /** Add-on side: Core says its Home is on screen. False when it did not answer. Blocks: off the main thread. */
    fun inFront(context: Context): Boolean = try {
        call(context, BridgeProvider.IN_FRONT, null, null)?.getBoolean("ok") == true
    } catch (e: RuntimeException) {
        Log.w(TAG, "Core did not answer", e)
        false
    }

    /** Add-on side: counts TV time and says what is left; null when Core did not answer. Blocks: off the main thread. */
    fun kids(context: Context): KidsLimits.State? = try {
        call(context, BridgeProvider.KIDS, null, null)?.let { b ->
            KidsLimits.State(if (b.containsKey("left")) b.getLong("left") else null, b.getString("why")?.let { w -> KidsLimits.Why.entries.firstOrNull { it.name == w } }, b.getLong("again"))
        }
    } catch (e: RuntimeException) {
        Log.w(TAG, "no TV time from Core", e)
        null
    }

    /**
     * One call to Core that Core Keys survives. Through the resolver itself, Android ends an app
     * whose call is under way when the other side crashes, and Core Keys is what notices that
     * Core crashes. A dead Core is a RuntimeException here, like any other refusal.
     */
    fun call(context: Context, method: String, arg: String?, extras: Bundle?, file: String = PREFS): Bundle? {
        val app = context.applicationContext
        val client = app.contentResolver.acquireUnstableContentProviderClient(uri(app, file)) ?: throw IllegalStateException("Core is not there")
        return try {
            client.use { it.call(method, arg, extras) }
        } catch (e: android.os.RemoteException) {
            throw IllegalStateException("Core ended", e)
        }
    }

    /** Add-on side: Core ends its own process. The caller opens it again. Blocks: off the main thread. */
    fun restart(context: Context) {
        val app = context.applicationContext
        try {
            // Unstable: Android ends an app that holds a dying one's provider the usual way, and Core Keys must live to open Core again.
            app.contentResolver.acquireUnstableContentProviderClient(uri(app, PREFS))?.use { it.call(BridgeProvider.RESTART, null, null) }
        } catch (e: Exception) {
            Log.w(TAG, "restart not delivered", e)
        }
    }

    /** Add-on side: follow the launcher's learning flag; a captured press goes back over the bridge. */
    fun syncLearning(context: Context) {
        if (!isAddon(context)) return
        val on = wrap(context).getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_LEARNING, false)
        val app = context.applicationContext
        KeyRemap.learner = if (on) { event ->
            try {
                app.contentResolver.call(uri(app, PREFS), BridgeProvider.LEARNED, null, Bundle().apply { putInt("key", event.keyCode) })
            } catch (e: RuntimeException) {
                Log.w(TAG, "learned key not delivered", e)
            }
        } else null
    }

    /** Add-on side: a launcher file changed, so drop what was cached from it. */
    internal fun changed(context: Context, file: String) {
        when (file) {
            KeyRemap.FILE -> KeyRemap.forget()
            PREFS -> syncLearning(context)
        }
    }
}

/** The add-on's services run in this: same resources, the launcher's preferences. */
internal class BridgeContext(base: Context) : ContextWrapper(base) {
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = RemotePrefs.of(baseContext, name)
    override fun createConfigurationContext(overrideConfiguration: Configuration): Context =
        BridgeContext(super.createConfigurationContext(overrideConfiguration))
}

/**
 * One of the launcher's preference files, seen from the add-on: read whole
 * over [BridgeProvider], cached, and dropped when the launcher says it changed.
 */
internal class RemotePrefs private constructor(private val app: Context, private val name: String) : SharedPreferences {
    private val uri = Bridge.uri(app, name)
    @Volatile private var map: Map<String, Any?>? = null
    private val listeners = CopyOnWriteArraySet<SharedPreferences.OnSharedPreferenceChangeListener>()
    private val main = Handler(Looper.getMainLooper())

    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) {
            // Keep answering from the copy we have; read the new one off the main thread.
            // A Home press must never wait on (or cold-start) the launcher's process.
            refresher.execute {
                fetch()?.let { map = it }
                main.post {
                    Bridge.changed(app, name)
                    listeners.forEach { it.onSharedPreferenceChanged(this@RemotePrefs, null) }
                }
            }
        }
    }

    /** One thread per file, so refreshes never run out of order. */
    private val refresher = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** When a read last failed: retried only after [RETRY_MS], never cached as "no settings". */
    @Volatile private var failedAt = 0L

    init {
        try {
            app.contentResolver.registerContentObserver(uri, false, observer)
        } catch (e: RuntimeException) {
            Log.w("CoreBridge", "cannot watch $name", e)
        }
    }

    private fun load(): Map<String, Any?> {
        map?.let { return it }
        if (android.os.SystemClock.elapsedRealtime() - failedAt < RETRY_MS) return emptyMap()
        return fetch()?.also { map = it } ?: emptyMap()
    }

    /** The whole file from the launcher, or null when it cannot be read (not cached). */
    @Suppress("DEPRECATION")
    private fun fetch(): Map<String, Any?>? = try {
        val b = Bridge.call(app, BridgeProvider.GET, name, null, name) ?: Bundle()
        b.keySet().associateWith { k ->
            when (val v = b.get(k)) {
                is ArrayList<*> -> v.filterIsInstance<String>().toSet()
                else -> v
            }
        }
    } catch (e: RuntimeException) {
        // No launcher, or not the right signature: the add-on runs on defaults.
        Log.w("CoreBridge", "cannot read $name", e)
        failedAt = android.os.SystemClock.elapsedRealtime()
        null
    }

    override fun getAll(): MutableMap<String, *> = HashMap(load())
    override fun getString(key: String, defValue: String?): String? = load()[key] as? String ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        (load()[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String, defValue: Int): Int = load()[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long): Long = load()[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = load()[key] as? Float ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = load()[key] as? Boolean ?: defValue
    override fun contains(key: String): Boolean = load().containsKey(key)
    override fun edit(): SharedPreferences.Editor = Edit()
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) { listeners += listener }
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) { listeners -= listener }

    private inner class Edit : SharedPreferences.Editor {
        private val puts = LinkedHashMap<String, Any?>()
        private val removes = LinkedHashSet<String>()
        private var clear = false

        override fun putString(key: String, value: String?) = apply { if (value == null) remove(key) else puts[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?) = apply { if (values == null) remove(key) else puts[key] = values.toSet() }
        override fun putInt(key: String, value: Int) = apply { puts[key] = value }
        override fun putLong(key: String, value: Long) = apply { puts[key] = value }
        override fun putFloat(key: String, value: Float) = apply { puts[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { puts[key] = value }
        override fun remove(key: String) = apply { puts.remove(key); removes += key }
        override fun clear() = apply { clear = true }

        override fun commit(): Boolean {
            val extras = Bundle().apply {
                putBundle("put", BridgeProvider.toBundle(puts))
                putStringArrayList("remove", ArrayList(removes))
                putBoolean("clear", clear)
            }
            val next = HashMap(if (clear) emptyMap() else load())
            removes.forEach { next.remove(it) }
            next.putAll(puts)
            map = next
            return try {
                Bridge.call(app, BridgeProvider.PUT, name, extras, name)
                true
            } catch (e: RuntimeException) {
                Log.w("CoreBridge", "cannot write $name", e)
                false
            }
        }

        override fun apply() {
            commit()
        }
    }

    companion object {
        private const val RETRY_MS = 5_000L
        private val files = HashMap<String, RemotePrefs>()
        fun of(context: Context, name: String): RemotePrefs = synchronized(files) {
            files.getOrPut(name) { RemotePrefs(context.applicationContext, name) }
        }
    }
}

/**
 * The launcher's side of the bridge. Only the add-on may call it: the caller
 * must hold the signature permission and be `<this package>.keys`.
 */
class BridgeProvider : ContentProvider() {
    private val main = Handler(Looper.getMainLooper())
    /** Strong references: SharedPreferences only keeps weak ones. */
    private val watching = HashMap<String, SharedPreferences.OnSharedPreferenceChangeListener>()

    override fun onCreate(): Boolean {
        // The first of Core to run in its process: a screen that crashes as it opens is noted too.
        context?.let(LastClosed::install)
        // The files the add-on reads from its first press, watched from the start.
        listOf(LauncherPreferences.FILE, KeyRemap.FILE, QuickSettings.PREFS, Bridge.PREFS).forEach(::watch)
        // The phone link lives in this process: a new one starts without it, whatever the last one left behind.
        // After watch: Core Keys hears of it.
        context?.getSharedPreferences(Bridge.PREFS, Context.MODE_PRIVATE)?.let { if (it.getBoolean(PhoneLink.KEY_ON, false)) it.edit().putBoolean(PhoneLink.KEY_ON, false).apply() }
        return true
    }

    private fun watch(file: String) {
        val ctx = context ?: return
        synchronized(watching) {
            if (file in watching) return
            val l = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
                try { ctx.contentResolver.notifyChange(Bridge.uri(ctx, file), null) } catch (_: RuntimeException) {}
            }
            watching[file] = l
            ctx.getSharedPreferences(file, Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(l)
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        if (ctx.checkCallingPermission(Bridge.permission(ctx)) != PackageManager.PERMISSION_GRANTED ||
            callingPackage != Bridge.addonPackage(ctx)
        ) throw SecurityException("only the Core Keys add-on may use the bridge")
        return when (method) {
            GET -> {
                val file = requireNotNull(arg).also(::checkName)
                watch(file)
                toBundle(ctx.getSharedPreferences(file, Context.MODE_PRIVATE).all)
            }
            PUT -> {
                val file = requireNotNull(arg).also(::checkName)
                watch(file)
                val e = ctx.getSharedPreferences(file, Context.MODE_PRIVATE).edit()
                if (extras?.getBoolean("clear") == true) e.clear()
                extras?.getStringArrayList("remove")?.forEach { e.remove(it) }
                extras?.getBundle("put")?.let { b ->
                    @Suppress("DEPRECATION")
                    for (k in b.keySet()) when (val v = b.get(k)) {
                        is String -> e.putString(k, v)
                        is Int -> e.putInt(k, v)
                        is Long -> e.putLong(k, v)
                        is Float -> e.putFloat(k, v)
                        is Boolean -> e.putBoolean(k, v)
                        is ArrayList<*> -> e.putStringSet(k, v.filterIsInstance<String>().toSet())
                    }
                }
                e.commit()
                null
            }
            LEARNED -> {
                val code = extras?.getInt("key", KeyEvent.KEYCODE_UNKNOWN) ?: KeyEvent.KEYCODE_UNKNOWN
                main.post { KeyRemap.learner?.invoke(KeyEvent(KeyEvent.ACTION_UP, code)) }
                null
            }
            SCENE -> {
                val key = requireNotNull(arg)
                require(key in SCENE_KEYS) { "not a scene setting" }
                val value = requireNotNull(extras?.getString("value"))
                require(value.matches(Regex("^-?\\d{1,9}$"))) { "bad value" }
                val ok = try { Settings.Secure.putString(ctx.contentResolver, key, value) } catch (_: SecurityException) { false }
                Bundle().apply { putBoolean("ok", ok) }
            }
            PAIR -> {
                val code = requireNotNull(arg)
                require(AdbSetup.validCode(code)) { "not a pairing code" }
                AdbSetup.submit(ctx, code)
                null
            }
            PAIR_CANCEL -> { AdbSetup.cancel(ctx); null }
            // One fixed command, Core's own Home: the add-on cannot choose what runs.
            HOME_NOW -> Bundle().apply { putBoolean("ok", AdbCommands.openHomeNow(ctx)) }
            // Core ends its own process, never another's; answered on a binder thread, so a stuck screen cannot stop it.
            RESTART -> { Restart.end(ctx); null }
            IN_FRONT -> Bundle().apply { putBoolean("ok", LauncherActivity.inFront) }
            KIDS -> KidsLimits.tick(ctx).let { s ->
                Bundle().apply { s.leftMs?.let { putLong("left", it) }; putString("why", s.why?.name); putLong("again", s.again) }
            }
            ALIVE -> {
                Restart.keysTakePhone = extras?.getBoolean("phone") == true
                Restart.keys = extras?.getBinder("leaving")?.let(::Messenger)
                Bundle().apply { putBinder("core", alive) }
            }
            else -> null
        }
    }

    /** Lives as long as this process, which is all it says. */
    private val alive = Binder()

    private fun checkName(file: String) = require(file.matches(Regex("^[A-Za-z0-9_.-]{1,64}$"))) { "bad file name" }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        const val GET = "get"
        const val PUT = "put"
        const val LEARNED = "learned"
        const val SCENE = "scene"
        /** The code typed in Core Keys' box over the TV's pairing screen; the launcher pairs. */
        const val PAIR = "pair"
        const val PAIR_CANCEL = "pair_cancel"
        /** Open Core's Home without Android 9's wait ([AdbCommands.openHomeNow]). */
        const val HOME_NOW = "home_now"
        /** End Core's process so it starts afresh ([Restart]). */
        const val RESTART = "restart"
        /** Something to watch, to know when Core's process ends ([HomeEscape]). */
        const val ALIVE = "alive"
        /** Whether Core's Home is on screen. */
        const val IN_FRONT = "in_front"
        /** TV time left, counted as it is asked ([KidsLimits]). */
        const val KIDS = "kids"
        /** The only settings a scene may change through the launcher. */
        val SCENE_KEYS = setOf("sleep_timeout", "match_content_frame_rate")

        fun toBundle(values: Map<String, *>): Bundle = Bundle().apply {
            for ((k, v) in values) when (v) {
                is String -> putString(k, v)
                is Int -> putInt(k, v)
                is Long -> putLong(k, v)
                is Float -> putFloat(k, v)
                is Boolean -> putBoolean(k, v)
                is Set<*> -> putStringArrayList(k, ArrayList(v.filterIsInstance<String>()))
            }
        }
    }
}
