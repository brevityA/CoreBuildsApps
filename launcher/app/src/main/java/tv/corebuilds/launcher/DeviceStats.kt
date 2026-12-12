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
    ) {
        val ramPercent: Int get() = if (ramTotalMb > 0) (ramUsedMb * 100 / ramTotalMb).toInt() else 0
    }

    private var lastRx = -1L
    private var lastTx = -1L
    private var lastAt = 0L

    /** Small file reads and one binder call: fine once a second on the main thread. */
    fun read(context: Context): Snapshot {
        val mem = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(mem)
        val total = mem.totalMem / MB
        val used = (mem.totalMem - mem.availMem) / MB
        val (down, up) = throughput()
        return Snapshot(used, total, cpuMhz(), tempC(), down, up)
    }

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
        val s = DeviceStats.read(context)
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
