package tv.corebuilds.launcher

import android.view.KeyEvent

/**
 * The remote's Home button, per TV maker. Most send KEYCODE_HOME; Xiaomi's remotes send
 * KEYCODE_ALL_APPS from the Home button, so on Xiaomi that is Home too while Core is Home.
 * A mapping the user set for the button in Customise › Remote is applied before this.
 */
internal object HomeKeys {
    fun isHome(keyCode: Int, manufacturer: String?): Boolean =
        keyCode == KeyEvent.KEYCODE_HOME ||
            keyCode == KeyEvent.KEYCODE_ALL_APPS && manufacturer.equals("Xiaomi", ignoreCase = true)
}
