package dev.corebuilds.drive

enum class SpeedUnit { KMH, MPH }

/** The speed readout: GPS speed in the driver's unit, or a dash when there is none or it is old. */
object Speed {
    /** A fix older than this is not "now": a tunnel or a lost signal shows a dash, not a frozen number. */
    const val STALE_MS = 5_000L

    fun value(metresPerSecond: Float?, ageMs: Long, unit: SpeedUnit): Int? {
        if (metresPerSecond == null || metresPerSecond.isNaN() || ageMs > STALE_MS) return null
        val v = metresPerSecond.coerceAtLeast(0f) * if (unit == SpeedUnit.KMH) 3.6f else 2.236936f
        // GPS drifts a few km/h while parked: below 2 reads as standing still.
        return if (v < 2f) 0 else Math.round(v)
    }

    fun text(metresPerSecond: Float?, ageMs: Long, unit: SpeedUnit): String =
        value(metresPerSecond, ageMs, unit)?.toString() ?: "—"
}
