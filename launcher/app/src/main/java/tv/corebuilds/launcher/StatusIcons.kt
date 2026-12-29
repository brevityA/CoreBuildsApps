package tv.corebuilds.launcher

import android.os.Build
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
/** [WIFI_NO_INTERNET]: joined to a Wi-Fi network that does not reach the internet (router up, line down). */
internal enum class NetState { WIFI, WIFI_NO_INTERNET, ETHERNET, OFFLINE, OTHER }

/** The pure part: which icon a network state and Wi-Fi level (0 to 3) draw, and what TalkBack says. */
internal object StatusRules {
    fun networkIcon(state: NetState, bars: Int): Int? = when (state) {
        NetState.WIFI -> when (bars.coerceIn(1, 3)) { 1 -> R.drawable.status_wifi_1; 2 -> R.drawable.status_wifi_2; else -> R.drawable.status_wifi_3 }
        NetState.WIFI_NO_INTERNET -> R.drawable.status_wifi_alert
        NetState.ETHERNET -> R.drawable.status_ethernet
        NetState.OFFLINE -> R.drawable.status_offline
        // A phone hotspot over USB, a VPN with nothing under it: connected, nothing worth an icon.
        NetState.OTHER -> null
    }

    fun networkWords(context: Context, state: NetState, bars: Int): String = when (state) {
        NetState.WIFI -> context.getString(R.string.status_wifi, bars.coerceIn(1, 3))
        NetState.WIFI_NO_INTERNET -> context.getString(R.string.status_wifi_no_internet)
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

    fun state(caps: NetworkCapabilities?): NetState = state(
        caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
        caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
        caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
        caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
    )

    /**
     * Android marks a network validated once it has reached the internet; Wi-Fi that is joined
     * but not validated is a router with no line behind it (or a sign-in page), and says so.
     */
    fun state(internet: Boolean, validated: Boolean, wifi: Boolean, ethernet: Boolean): NetState = when {
        !internet -> NetState.OFFLINE
        ethernet -> NetState.ETHERNET
        wifi -> if (validated) NetState.WIFI else NetState.WIFI_NO_INTERNET
        else -> NetState.OTHER
    }

    /** Problems take the warm colour: offline, or Wi-Fi with no internet. */
    fun warn(state: NetState) = state == NetState.OFFLINE || state == NetState.WIFI_NO_INTERNET
}

/**
 * The top bar's status icons: network (Wi-Fi strength, Wi-Fi with no internet, Ethernet, or
 * offline) and Bluetooth (dimmed while off). Each is a button: OK opens Android's Wi-Fi or
 * Bluetooth settings ([onNetwork], [onBluetooth]). Each listens only while Home is in front
 * ([start] / [stop]), reads the current state when it starts, and changes arrive by callback,
 * never by polling.
 */
internal class StatusIcons(context: Context) : LinearLayout(context) {
    private val main = Handler(Looper.getMainLooper())
    private val networkIcon = icon()
    private val bluetoothIcon = icon().apply { setImageResource(R.drawable.status_bluetooth) }
    /** The two buttons, for the top bar's left and right moves. */
    val networkButton: android.widget.FrameLayout = button(networkIcon)
    val bluetoothButton: android.widget.FrameLayout = button(bluetoothIcon)
    var onNetwork: () -> Unit = {}
    var onBluetooth: () -> Unit = {}
    /** Called when a button takes focus, with what it shows, for the headline. */
    var onFocus: (title: String, meta: String) -> Unit = { _, _ -> }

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
        clipChildren = false
        clipToPadding = false
        isFocusable = false
        networkButton.setOnClickListener { onNetwork() }
        bluetoothButton.setOnClickListener { onBluetooth() }
        addView(networkButton, LayoutParams(context.dp(34), context.dp(34)))
        addView(bluetoothButton, LayoutParams(context.dp(34), context.dp(34)).apply { marginStart = context.dp(2) })
        render()
    }

    private fun icon() = ImageView(context).apply {
        imageTintList = ColorStateList.valueOf(context.getColor(R.color.cb_text2))
        scaleType = ImageView.ScaleType.FIT_CENTER
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** A round button around [icon]: nothing behind it until it has focus, then the accent disc of the bar's other buttons. */
    private fun button(icon: ImageView): android.widget.FrameLayout = android.widget.FrameLayout(context).apply {
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        addView(icon, android.widget.FrameLayout.LayoutParams(context.dp(18), context.dp(18), Gravity.CENTER))
        setOnFocusChangeListener { view, focused ->
            background = if (focused) android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(context.getColor(R.color.cb_cyan))
            } else null
            render()
            view.animateFocus(focused, 1.14f)
            if (focused) onFocus(view.contentDescription?.toString().orEmpty(), context.getString(
                if (view === networkButton) R.string.status_open_network else R.string.status_open_bluetooth))
        }
    }

    fun start() {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        if (callback == null && cm != null) {
            val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
            fun read(caps: NetworkCapabilities?): Pair<NetState, Int> {
                val state = StatusRules.state(caps)
                // Android 9 gives the strength only with a Wi-Fi permission Core does not ask for: full bars.
                if (Build.VERSION.SDK_INT < 30) return state to 3
                val rssi = caps?.signalStrength ?: NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED
                val b = if (state == NetState.WIFI && rssi != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED && wifi != null)
                    StatusRules.bars(wifi.calculateSignalLevel(rssi), wifi.maxSignalLevel) else 3
                return state to b
            }
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) {
                    val (state, b) = read(caps)
                    main.post { netState = state; bars = b; render() }
                }
                override fun onLost(n: Network) { main.post { netState = NetState.OFFLINE; render() } }
            }
            try {
                // What it is now, before any callback: Wi-Fi may have dropped while Home was away.
                read(cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }).let { (state, b) -> netState = state; bars = b }
                cm.registerDefaultNetworkCallback(cb)
                callback = cb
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
        if (res != null) networkIcon.setImageResource(res)
        networkButton.visibility = if (res != null) View.VISIBLE else View.GONE
        networkButton.contentDescription = StatusRules.networkWords(context, netState, bars)
        val dark = 0xFF04131A.toInt()
        // Problems are the states worth noticing: they take the warm colour.
        networkIcon.imageTintList = ColorStateList.valueOf(when {
            networkButton.isFocused -> dark
            StatusRules.warn(netState) -> context.getColor(R.color.cb_warning)
            else -> context.getColor(R.color.cb_text2)
        })
        // Bluetooth stays as a button while off, dimmed, so it can be turned on from here.
        bluetoothButton.visibility = if (showBluetooth) View.VISIBLE else View.GONE
        bluetoothButton.contentDescription = context.getString(if (bluetoothOn) R.string.status_bluetooth else R.string.status_bluetooth_off)
        bluetoothIcon.imageTintList = ColorStateList.valueOf(if (bluetoothButton.isFocused) dark else context.getColor(R.color.cb_text2))
        bluetoothIcon.alpha = if (bluetoothOn || bluetoothButton.isFocused) 1f else 0.4f
        (bluetoothButton.layoutParams as? LayoutParams)?.marginStart = if (networkButton.visibility == View.VISIBLE) context.dp(2) else 0
        visibility = if (networkButton.visibility == View.VISIBLE || bluetoothButton.visibility == View.VISIBLE) View.VISIBLE else View.GONE
    }
}
