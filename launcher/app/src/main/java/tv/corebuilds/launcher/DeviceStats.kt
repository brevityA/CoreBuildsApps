package tv.corebuilds.launcher

import android.app.ActivityManager
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.net.TrafficStats
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.Locale

/**
 * What the TV is doing, from what an app may read without root: memory from
 * ActivityManager, CPU clock and temperature from sysfs (where the vendor leaves
 * them readable), and network throughput from TrafficStats. Each part is null
 * when this TV does not expose it, and the overlay leaves it out.
 */
internal object DeviceStats {

    data class Snapshot(
        val ramUsedMb: Long,
        val ramTotalMb: Long,
        val cpuMhz: Int?,
        val tempC: Float?,
        val downKbps: Long?,
        val upKbps: Long?,
        /** What the TV is sending to the screen: size, refresh rate and HDR formats. */
        val display: Screen? = null,
        /** Android's thermal status (PowerManager.THERMAL_STATUS_*), null where unknown. */
        val thermal: Int? = null,
        /** Internal storage: the share in use and the bytes free. */
        val storageUsed: Float? = null,
        val storageFreeBytes: Long? = null,
    ) {
        /** Android says the TV is throttling or about to: moderate or worse. */
        val hot: Boolean get() = (thermal ?: 0) >= android.os.PowerManager.THERMAL_STATUS_MODERATE
        val ramPercent: Int get() = if (ramTotalMb > 0) (ramUsedMb * 100 / ramTotalMb).toInt() else 0
    }

    private var lastRx = -1L
    private var lastTx = -1L
    private var lastAt = 0L

    private val sampler = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "CoreStats").apply { isDaemon = true } }
    @Volatile private var last: Snapshot? = null
    private val sampling = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * For the main thread: the last reading, at once, and a new one started in the background
     * for next time. The cpufreq and thermal files are disk reads (StrictMode counted 60 in
     * the first seconds of Home) and the This TV widget asks every second, scrolling or not.
     * Before the first reading there is memory only, which is a binder call, not a file.
     */
    fun latest(context: Context): Snapshot {
        val app = context.applicationContext
        if (sampling.compareAndSet(false, true)) {
            try {
                sampler.execute { try { last = read(app) } catch (_: RuntimeException) { } finally { sampling.set(false) } }
            } catch (_: java.util.concurrent.RejectedExecutionException) { sampling.set(false) }
        }
        return last ?: run {
            val mem = ActivityManager.MemoryInfo()
            app.getSystemService(ActivityManager::class.java)?.getMemoryInfo(mem)
            Snapshot((mem.totalMem - mem.availMem) / MB, mem.totalMem / MB, null, null, null, null)
        }
    }

    /** Small file reads and one binder call: off the main thread ([latest] there). One at a time: the throughput reading keeps state. */
    @Synchronized
    fun read(context: Context): Snapshot {
        val mem = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(mem)
        val total = mem.totalMem / MB
        val used = (mem.totalMem - mem.availMem) / MB
        val (down, up) = throughput()
        val (storeUsed, storeFree) = storage()
        return Snapshot(used, total, cpuMhz(), tempC(), down, up, screen(context), thermal(context), storeUsed, storeFree)
    }

    private var storageAt = 0L
    private var storageCached: Pair<Float?, Long?> = null to null

    /** Internal storage, read at most once a minute: it fills by downloads, not by the second. */
    private fun storage(): Pair<Float?, Long?> {
        val now = SystemClock.elapsedRealtime()
        if (storageAt != 0L && now - storageAt < 60_000L) return storageCached
        storageAt = now
        storageCached = try {
            val fs = android.os.StatFs(android.os.Environment.getDataDirectory().path)
            val totalBytes = fs.totalBytes.coerceAtLeast(1)
            (1f - fs.availableBytes.toFloat() / totalBytes) to fs.availableBytes
        } catch (_: RuntimeException) { null to null }
        return storageCached
    }

    /** The output mode now, the best the TV offers, and the HDR formats it takes. */
    data class Screen(val width: Int, val height: Int, val hz: Float, val bestWidth: Int, val bestHeight: Int, val hdr: List<String>) {
        /** The box sends less than the TV can show (a 4K TV fed 1080p). */
        val belowBest: Boolean get() = width * height < bestWidth * bestHeight
    }

    private var screenAt = 0L
    private var screenCached: Screen? = null

    /** Read at most every ten seconds: the mode only changes when an app or the owner switches it. */
    private fun screen(context: Context): Screen? {
        val now = SystemClock.elapsedRealtime()
        if (screenCached != null && now - screenAt < 10_000) return screenCached
        screenAt = now
        screenCached = try {
            val d = context.getSystemService(android.hardware.display.DisplayManager::class.java)
                ?.getDisplay(android.view.Display.DEFAULT_DISPLAY) ?: return null
            val mode = d.mode
            val best = d.supportedModes.maxByOrNull { it.physicalWidth.toLong() * it.physicalHeight } ?: mode
            @Suppress("DEPRECATION")
            val types = d.hdrCapabilities?.supportedHdrTypes ?: IntArray(0)
            Screen(mode.physicalWidth, mode.physicalHeight, mode.refreshRate, best.physicalWidth, best.physicalHeight, hdrNames(types))
        } catch (_: RuntimeException) { null }
        return screenCached
    }

    internal fun hdrNames(types: IntArray): List<String> = types.toList().distinct().sorted().mapNotNull {
        when (it) {
            android.view.Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
            android.view.Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
            android.view.Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
            android.view.Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
            else -> null
        }
    }

    /** "3840×2160 · 60 Hz · HDR10, HLG". */
    fun screenLine(s: Screen): String = listOfNotNull(
        "${s.width}×${s.height}",
        String.format(Locale.ROOT, "%.0f Hz", s.hz),
        s.hdr.takeIf { it.isNotEmpty() }?.joinToString(", "),
    ).joinToString(" · ")

    private fun thermal(context: Context): Int? = try {
        if (android.os.Build.VERSION.SDK_INT < 29) null
        else context.getSystemService(android.os.PowerManager::class.java)?.currentThermalStatus
    } catch (_: RuntimeException) { null }

    /** kbit/s since the last call; null on the first call or where TrafficStats is unsupported. */
    private fun throughput(): Pair<Long?, Long?> {
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        val now = SystemClock.elapsedRealtime()
        if (rx == TrafficStats.UNSUPPORTED.toLong() || tx == TrafficStats.UNSUPPORTED.toLong()) return null to null
        val result = if (lastRx >= 0 && now > lastAt) {
            val ms = now - lastAt
            ((rx - lastRx).coerceAtLeast(0) * 8 / ms) to ((tx - lastTx).coerceAtLeast(0) * 8 / ms)
        } else null to null
        lastRx = rx; lastTx = tx; lastAt = now
        return result
    }

    /** The fastest core's current clock, in MHz. */
    /** The files that exist on this TV, looked up once rather than 28 times a second. */
    private val cpuFiles by lazy { (0 until 16).map { "/sys/devices/system/cpu/cpu$it/cpufreq/scaling_cur_freq" }.filter { File(it).exists() } }
    private val thermalFiles by lazy { (0 until 12).map { "/sys/class/thermal/thermal_zone$it/temp" }.filter { File(it).exists() } }

    private fun cpuMhz(): Int? = fastestMhz(cpuFiles.mapNotNull { readLong(it) })

    /**
     * The fastest core in MHz from cpufreq readings in kHz. A reading under 100 MHz is not a
     * real clock (the Android TV emulator reports 1 kHz), so the CPU line is left out.
     */
    fun fastestMhz(khz: List<Long>): Int? = khz.filter { it >= 100_000 }.maxOrNull()?.let { (it / 1000).toInt() }

    /** The hottest thermal zone that reads like a temperature (millidegrees on most kernels). */
    private fun tempC(): Float? = thermalFiles.mapNotNull { readLong(it) }.map { celsius(it) }.filter { it in 10f..125f }.maxOrNull()

    /** 52000 and 52 both mean 52 °C: kernels differ. */
    internal fun celsius(raw: Long): Float = if (raw > 1000) raw / 1000f else raw.toFloat()

    /**
     * Files this TV refused once (SELinux often blocks thermal zones even where canRead() says
     * yes) are never tried again: each refused read writes an audit line to the system log.
     */
    private val refused = java.util.Collections.synchronizedSet(HashSet<String>())

    private fun readLong(path: String): Long? {
        if (path in refused) return null
        return try {
            File(path).readText().trim().toLongOrNull()
        } catch (_: Exception) {
            refused += path
            null
        }
    }

    /** "1.2 of 2.0 GB". */
    fun ramLine(s: Snapshot): String = String.format(Locale.ROOT, "%.1f / %.1f GB", s.ramUsedMb / 1024f, s.ramTotalMb / 1024f)

    /** "3.4 Mb/s" or "820 kb/s". */
    fun rate(kbps: Long): String = when {
        kbps >= 999_950 -> // %.1f Mb/s would round up to 1000.0
        String.format(Locale.ROOT, "%.2f Gb/s", kbps / 1_000_000f)
        kbps >= 1000 -> String.format(Locale.ROOT, "%.1f Mb/s", kbps / 1000f)
        else -> "$kbps kb/s"
    }

    /** The tile's second line: "RAM 61% · 52 °C". */
    fun brief(s: Snapshot): String = listOfNotNull(
        "RAM ${s.ramPercent}%",
        s.tempC?.let { String.format(Locale.ROOT, "%.0f °C", it) },
        if (s.hot) "HOT" else null,
    ).joinToString(" · ")

    private const val MB = 1024L * 1024L
}

/**
 * The stats card Core Keys draws in the top-left corner over any app: updated once a
 * second while shown, and stopped (no timer left) when taken off screen.
 */
internal class StatsOverlay(context: Context) : LinearLayout(context) {
    private val ui = Handler(Looper.getMainLooper())
    private val lines = List(4) { context.text("", 13f, 0xFFE6EDF3.toInt(), weight = 500).apply { typeface = android.graphics.Typeface.MONOSPACE } }
    private val tick = object : Runnable {
        override fun run() {
            update()
            ui.postDelayed(this, 1000L)
        }
    }

    init {
        orientation = VERTICAL
        setPadding(context.dp(14), context.dp(10), context.dp(14), context.dp(10))
        background = GradientDrawable().apply {
            cornerRadius = context.dp(12).toFloat()
            setColor(0xCC0B0F14.toInt())
            setStroke(context.dp(1), 0x3322D3EE)
        }
        addView(context.eyebrow("CORE · STATS", 0xFF22D3EE.toInt(), sizeSp = 10f))
        // As wide as the longest line can get, so a fast download never cuts the line short
        // and the card does not change size every second.
        val widest = lines[0].paint.measureText(WIDEST).toInt() + context.dp(2)
        lines.forEach { it.minWidth = widest; addView(it) }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private fun update() {
        val s = DeviceStats.latest(context)
        val values = listOf(
            "RAM  " + DeviceStats.ramLine(s) + "  (${s.ramPercent}%)",
            s.cpuMhz?.let { String.format(Locale.ROOT, "CPU  %.2f GHz", it / 1000f) },
            s.tempC?.let { String.format(Locale.ROOT, "TEMP %.0f °C", it) },
            if (s.downKbps != null && s.upKbps != null) "NET  ↓ ${DeviceStats.rate(s.downKbps)}  ↑ ${DeviceStats.rate(s.upKbps)}" else null,
        ).filterNotNull()
        lines.forEachIndexed { i, v ->
            v.text = values.getOrNull(i).orEmpty()
            v.visibility = if (i < values.size) VISIBLE else GONE
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ui.removeCallbacks(tick)
        tick.run()
    }

    override fun onDetachedFromWindow() {
        ui.removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    companion object {
        val GRAVITY = Gravity.TOP or Gravity.START
        /** The longest line [update] writes: both rates at their widest ("999.9 Mb/s"). */
        const val WIDEST = "NET  ↓ 999.9 Mb/s  ↑ 999.9 Mb/s"
    }
}
