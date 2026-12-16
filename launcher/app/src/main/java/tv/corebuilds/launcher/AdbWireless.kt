package tv.corebuilds.launcher

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import android.util.Log
import java.net.NetworkInterface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Android's Wireless debugging, found on this TV: adbd advertises its pairing port and its
 * connect port over mDNS while they are open. Only services at one of this TV's own
 * addresses count, so a phone pairing on the same network is never picked up.
 */
internal object AdbWireless {
    const val PAIRING = "_adb-tls-pairing._tcp"
    const val CONNECT = "_adb-tls-connect._tcp"
    private const val TAG = "CoreAdb"
    private const val PREFS = "adb_wireless"
    private const val KEY_PAIRED = "paired"
    private const val KEY_LAST_HOST = "last_host"
    private const val KEY_LAST_PORT = "last_port"
    private const val ADB_WIFI = "adb_wifi_enabled"

    data class Service(val hosts: List<String>, val port: Int)

    fun developerOptions(context: Context) =
        Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1

    fun on(context: Context) = Settings.Global.getInt(context.contentResolver, ADB_WIFI, 0) == 1

    /** Switches Wireless debugging; works once the adb grant gave Core WRITE_SECURE_SETTINGS. */
    fun setOn(context: Context, on: Boolean): Boolean = try {
        Settings.Global.putInt(context.contentResolver, ADB_WIFI, if (on) 1 else 0)
    } catch (_: SecurityException) { false }

    fun paired(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_PAIRED, false) && AdbIdentity.exists(context)

    /** The Wireless debugging connect port that last worked, as host and port. */
    fun lastConnect(context: Context): Pair<String, Int>? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val host = p.getString(KEY_LAST_HOST, null) ?: return null
        val port = p.getInt(KEY_LAST_PORT, 0).takeIf { it in 1..65535 } ?: return null
        return host to port
    }

    fun rememberConnect(context: Context, at: Pair<String, Int>?) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
            if (at == null) { remove(KEY_LAST_HOST); remove(KEY_LAST_PORT) } else { putString(KEY_LAST_HOST, at.first); putInt(KEY_LAST_PORT, at.second) }
        }.apply()
    }

    fun setPaired(context: Context, paired: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_PAIRED, paired).apply()
    }

    fun ownAddresses(): Set<String> = try {
        NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
            .filter { !it.isLoopbackAddress }.mapNotNull { it.hostAddress?.substringBefore('%') }.toSet()
    } catch (_: Exception) { emptySet() }

    /** Loopback first (adbd listens on every address), then this TV's own Wi-Fi address. */
    fun hostsFor(found: List<String>): List<String> = (listOf("127.0.0.1") + found.filter { !it.contains(':') }).distinct()

    /**
     * Watches for [type] at this TV's addresses: [onFound] with each one that appears, [onLost]
     * when it goes. Callbacks come on NsdManager's thread. Returns the stop action.
     */
    fun watch(context: Context, type: String, onFound: (Service) -> Unit, onLost: () -> Unit = {}): () -> Unit {
        val nsd = context.getSystemService(NsdManager::class.java) ?: return {}
        val own = ownAddresses()
        val resolving = java.util.concurrent.Executors.newSingleThreadExecutor()
        val mine = HashSet<String>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { Log.w(TAG, "discovery of $type failed: $errorCode") }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceFound(info: NsdServiceInfo) {
                // NsdManager resolves one service at a time: queue them.
                resolving.execute {
                    val s = resolve(nsd, info) ?: return@execute
                    if (s.hosts.none { it in own } && own.isNotEmpty()) return@execute
                    synchronized(mine) { mine += info.serviceName }
                    Log.i(TAG, "$type on port ${s.port}")
                    onFound(s)
                }
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                if (synchronized(mine) { mine.remove(info.serviceName) }) onLost()
            }
        }
        try {
            nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: RuntimeException) {
            Log.w(TAG, "discovery refused", e)
            return {}
        }
        return {
            try { nsd.stopServiceDiscovery(listener) } catch (_: RuntimeException) {}
            resolving.shutdown()
        }
    }

    @Suppress("DEPRECATION")
    private fun resolve(nsd: NsdManager, info: NsdServiceInfo): Service? {
        val done = CountDownLatch(1)
        var result: Service? = null
        try {
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { done.countDown() }
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val hosts = if (Build.VERSION.SDK_INT >= 34) serviceInfo.hostAddresses.mapNotNull { it.hostAddress }
                    else listOfNotNull(serviceInfo.host?.hostAddress)
                    result = Service(hosts.map { it.substringBefore('%') }, serviceInfo.port)
                    done.countDown()
                }
            })
        } catch (_: RuntimeException) { return null }
        done.await(5, TimeUnit.SECONDS)
        return result
    }

    /** The first [type] this TV advertises within [timeoutMs], or null. Blocks: off the main thread. */
    fun find(context: Context, type: String, timeoutMs: Long): Service? {
        val found = CountDownLatch(1)
        var result: Service? = null
        val stop = watch(context, type, { s -> if (result == null) { result = s; found.countDown() } })
        try { found.await(timeoutMs, TimeUnit.MILLISECONDS) } finally { stop() }
        return result
    }
}

/**
 * The adb commands Core can use, with what each unlocks and whether it is already in effect.
 * One list for the adb commands page and for what pairing runs.
 */
internal object AdbCommands {
    data class Command(val title: Int, val shell: String, val done: Boolean)

    fun list(context: Context): List<Command> {
        val launcher = Bridge.launcherPackage(context)
        val addon = Bridge.addonPackage(context)
        val keys = Bridge.addonInstalled(context)
        return buildList {
            add(Command(R.string.adb_grant_launcher, "pm grant $launcher android.permission.WRITE_SECURE_SETTINGS", Bridge.canWriteSecure(context)))
            if (keys) add(Command(R.string.adb_keys_service, "settings put secure enabled_accessibility_services ${keysServices(context)}", Bridge.keysOn(context)))
            if (keys) add(Command(R.string.adb_media, "cmd notification allow_listener $addon/${MediaListener::class.java.name}", Bridge.mediaOn(context)))
            add(Command(R.string.adb_home_role, "cmd role add-role-holder android.app.role.HOME $launcher", holdsHomeRole(context)))
            // Off the TV's battery and memory saving list, so it does not stop Core Keys or Core's refreshes.
            val keep = listOfNotNull(launcher, addon.takeIf { keys })
            add(Command(R.string.adb_keep_running, keep.joinToString(" ; ") { "dumpsys deviceidle whitelist +$it" }, keep.all { exempt(context, it) }))
        }
    }

    /**
     * Core Keys added to the accessibility services already on, never in their place (Button
     * Mapper and the like stay on). The adb commands page shows the plain form.
     */
    fun keysServices(context: Context): String {
        val mine = Bridge.keysComponent(context)
        val now = try { Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) } catch (_: Exception) { null }
        val list = now.orEmpty().split(':').filter { it.isNotBlank() && it != mine }
        return (list + mine).joinToString(":")
    }

    /**
     * Whether Android's Home role is Core's: what the adb command sets. Google TV's own launcher
     * can still answer the Home button above the role holder.
     */
    fun exempt(context: Context, pkg: String): Boolean = try {
        context.getSystemService(android.os.PowerManager::class.java)?.isIgnoringBatteryOptimizations(pkg) == true
    } catch (_: Exception) { false }

    fun holdsHomeRole(context: Context): Boolean = try {
        context.getSystemService(android.app.role.RoleManager::class.java)?.isRoleHeld(android.app.role.RoleManager.ROLE_HOME) == true
    } catch (_: Exception) { false }

    /** What stopped the last [runMissing] before adb let it in; null when it got through or had nothing to do. */
    @Volatile var lastProblem: SelfAdb.Result? = null

    /** Runs every command not yet in effect, in one adb session. How many are in effect after. */
    fun runMissing(context: Context): Pair<Int, Int> {
        val all = list(context)
        val missing = all.filter { !it.done }
        lastProblem = null
        if (missing.isNotEmpty()) {
            val r = SelfAdb.shell(context, missing.joinToString(" ; ") { it.shell })
            if (r !is SelfAdb.Result.Ok) lastProblem = r
            Log.i("CoreAdb", "ran ${missing.size}: ${r.name()}")
        }
        val after = list(context)
        return after.count { it.done } to after.size
    }
}

/**
 * One pairing, from "Pair Core with this TV" to the commands run. Its state lives in the
 * bridge preferences so Core Keys, drawing the code box over the TV's pairing screen, reads
 * it too. Runs in the launcher's process: only the launcher has the network and the key.
 */
internal object AdbSetup {
    const val STATE = "pair_state"
    const val DETAIL = "pair_detail"
    const val IDLE = ""
    const val WAITING = "waiting"
    const val READY = "ready"
    const val PAIRING = "pairing"
    const val RUNNING = "running"
    const val DONE = "done"
    const val WRONG = "wrong"
    const val FAILED = "failed"
    /** Waiting for the pairing screen stops after this long. */
    private const val ARMED_MS = 10 * 60_000L

    @Volatile private var service: AdbWireless.Service? = null
    @Volatile private var stopWatch: (() -> Unit)? = null
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private val timeout = Runnable { stopWatch?.invoke(); stopWatch = null }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(Bridge.PREFS, Context.MODE_PRIVATE)

    fun state(context: Context): String = prefs(context).getString(STATE, IDLE) ?: IDLE
    fun detail(context: Context): String = prefs(context).getString(DETAIL, "") ?: ""

    private fun set(context: Context, state: String, detail: String = "") {
        prefs(context).edit().putString(STATE, state).putString(DETAIL, detail).apply()
    }

    /** Watch for this TV's pairing screen; Core Keys shows the code box once it is up. */
    fun arm(context: Context) {
        val app = context.applicationContext
        stopWatch?.invoke()
        service = null
        set(app, WAITING)
        stopWatch = AdbWireless.watch(app, AdbWireless.PAIRING, { s ->
            service = s
            if (state(app) in setOf(WAITING, WRONG, FAILED)) set(app, READY)
        }, {
            service = null
            if (state(app) == READY) set(app, WAITING)
        })
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, ARMED_MS)
    }

    fun cancel(context: Context) {
        main.removeCallbacks(timeout)
        stopWatch?.invoke()
        stopWatch = null
        service = null
        set(context.applicationContext, IDLE)
    }

    /** Whether the TV's pairing screen is up right now. */
    fun ready(context: Context) = state(context) == READY && service != null

    fun validCode(code: String) = code.length == 6 && code.all { it in '0'..'9' }

    /** The code from the TV's screen: pair, then run the commands. Returns at once. */
    fun submit(context: Context, code: String) {
        val app = context.applicationContext
        val s = service
        if (!validCode(code) || s == null) { set(app, FAILED, if (s == null) "no pairing screen" else "bad code"); return }
        set(app, PAIRING)
        Thread({
            var result: AdbPairing.Result = AdbPairing.Result.Failed("no address")
            for (host in AdbWireless.hostsFor(s.hosts)) {
                result = AdbPairing.pair(app, host, s.port, code)
                if (!(result is AdbPairing.Result.Failed && result.why == "pairing port closed")) break
            }
            Log.i("CoreAdb", "pairing: $result")
            when (result) {
                AdbPairing.Result.Paired -> {
                    AdbWireless.setPaired(app, true)
                    stopWatch?.invoke(); stopWatch = null
                    main.removeCallbacks(timeout)
                    set(app, RUNNING)
                    val (done, of) = AdbCommands.runMissing(app)
                    set(app, DONE, "$done/$of")
                }
                AdbPairing.Result.WrongCode -> set(app, WRONG)
                is AdbPairing.Result.Failed -> set(app, FAILED, result.why)
            }
        }, "core-adb-pair").start()
    }
}
