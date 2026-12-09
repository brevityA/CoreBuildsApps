package tv.corebuilds.launcher

import android.content.Context
import android.content.res.ColorStateList
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout

/** What the network icon shows. */
internal enum class NetState { WIFI, ETHERNET, OFFLINE, OTHER }

/** The pure part: which icon a network state and Wi-Fi level (0 to 3) draw, and what TalkBack says. */
internal object StatusRules {
    fun networkIcon(state: NetState, bars: Int): Int? = when (state) {
        NetState.WIFI -> when (bars.coerceIn(1, 3)) { 1 -> R.drawable.status_wifi_1; 2 -> R.drawable.status_wifi_2; else -> R.drawable.status_wifi_3 }
        NetState.ETHERNET -> R.drawable.status_ethernet
        NetState.OFFLINE -> R.drawable.status_offline
        // A phone hotspot over USB, a VPN with nothing under it: connected, nothing worth an icon.
        NetState.OTHER -> null
    }

    fun networkWords(context: Context, state: NetState, bars: Int): String = when (state) {
        NetState.WIFI -> context.getString(R.string.status_wifi, bars.coerceIn(1, 3))
        NetState.ETHERNET -> context.getString(R.string.status_ethernet)
        NetState.OFFLINE -> context.getString(R.string.status_offline)
        NetState.OTHER -> ""
    }

    /** RSSI in dBm to 1-3 bars, the way Android's own 0-4 scale reads on a TV: 0-1 one bar, 2 two, 3-4 three. */
    fun bars(level: Int, max: Int): Int {
        if (max <= 0) return 3
        val share = level.toFloat() / max
        return when { share >= 0.75f -> 3; share >= 0.5f -> 2; else -> 1 }
    }

    fun state(caps: NetworkCapabilities?): NetState = when {
        caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> NetState.OFFLINE
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetState.ETHERNET
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetState.WIFI
        else -> NetState.OTHER
    }
}

/**
 * The top bar's status icons: network (Wi-Fi strength, Ethernet, or offline) and Bluetooth
 * while it is on. They only show; Quick settings is where they are changed. Each listens only
 * while Home is in front ([start] / [stop]), and changes arrive by callback, never by polling.
 */
internal class StatusIcons(context: Context) : LinearLayout(context) {
    private val main = Handler(Looper.getMainLooper())
    private val network = icon()
    private val bluetooth = icon().apply { setImageResource(R.drawable.status_bluetooth); contentDescription = context.getString(R.string.status_bluetooth) }

    var showNetwork = true
        set(v) { field = v; render() }
    var showBluetooth = true
        set(v) { field = v; render() }

    private var netState = NetState.OTHER
    private var bars = 3
    private var bluetoothOn = false
    private var callback: ConnectivityManager.NetworkCallback? = null
    /** True between [start] and [stop]. */
    val listening get() = callback != null || observer != null
    private var observer: ContentObserver? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        isFocusable = false
        addView(network, LayoutParams(context.dp(18), context.dp(18)))
        addView(bluetooth, LayoutParams(context.dp(18), context.dp(18)).apply { marginStart = context.dp(8) })
        render()
    }

    private fun icon() = ImageView(context).apply {
        imageTintList = ColorStateList.valueOf(context.getColor(R.color.cb_text2))
        scaleType = ImageView.ScaleType.FIT_CENTER
        isFocusable = false
    }

    fun start() {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        if (callback == null && cm != null) {
            val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) {
                    val state = StatusRules.state(caps)
                    val rssi = caps.signalStrength
                    val b = if (state == NetState.WIFI && rssi != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED && wifi != null)
                        StatusRules.bars(wifi.calculateSignalLevel(rssi), wifi.maxSignalLevel) else 3
                    main.post { netState = state; bars = b; render() }
                }
                override fun onLost(n: Network) { main.post { netState = NetState.OFFLINE; render() } }
            }
            try {
                cm.registerDefaultNetworkCallback(cb)
                callback = cb
                // No default network at all: the callback never fires, so say offline now.
                if (cm.activeNetwork == null) { netState = NetState.OFFLINE }
            } catch (_: RuntimeException) { }
        }
        if (observer == null) {
            val obs = object : ContentObserver(main) { override fun onChange(selfChange: Boolean) { readBluetooth() } }
            try {
                context.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.BLUETOOTH_ON), false, obs)
                observer = obs
            } catch (_: RuntimeException) { }
        }
        readBluetooth()
    }

    fun stop() {
        callback?.let { cb -> try { context.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) } catch (_: RuntimeException) { } }
        callback = null
        observer?.let { try { context.contentResolver.unregisterContentObserver(it) } catch (_: RuntimeException) { } }
        observer = null
    }

    /** Settings.Global.BLUETOOTH_ON needs no permission, unlike asking the adapter on Android 12+. */
    private fun readBluetooth() {
        bluetoothOn = Settings.Global.getInt(context.contentResolver, Settings.Global.BLUETOOTH_ON, 0) == 1
        render()
    }

    private fun render() {
        val res = if (showNetwork) StatusRules.networkIcon(netState, bars) else null
        if (res != null) network.setImageResource(res)
        network.visibility = if (res != null) View.VISIBLE else View.GONE
        network.contentDescription = StatusRules.networkWords(context, netState, bars)
        // Offline is the one state worth noticing: it takes the warm colour.
        network.imageTintList = ColorStateList.valueOf(context.getColor(if (netState == NetState.OFFLINE) R.color.cb_warning else R.color.cb_text2))
        bluetooth.visibility = if (showBluetooth && bluetoothOn) View.VISIBLE else View.GONE
        (bluetooth.layoutParams as? LayoutParams)?.marginStart = if (network.visibility == View.VISIBLE) context.dp(8) else 0
        visibility = if (network.visibility == View.VISIBLE || bluetooth.visibility == View.VISIBLE) View.VISIBLE else View.GONE
    }
}
