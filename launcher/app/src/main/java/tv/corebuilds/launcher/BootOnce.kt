package tv.corebuilds.launcher

import android.content.SharedPreferences

/** Something Core Keys does once each time the TV starts, however often Android reconnects it after that. */
internal object BootOnce {
    private const val KEY = "boot_opened"

    /** True the first time it is asked in start number [boot], and always when the TV does not count its starts (-1). */
    fun claim(p: SharedPreferences, boot: Int): Boolean {
        if (boot == -1) return true
        if (p.getInt(KEY, -2) == boot) return false
        p.edit().putInt(KEY, boot).apply()
        return true
    }
}
