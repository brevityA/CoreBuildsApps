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

/**
 * Voice results are not "the TV's Home came up". On Google TV the search app (katniss) hands
 * results for TV and films to Google TV's own launcher, and that launcher shows them in its Home
 * activity, the very screen Core Keys replaces with Core. Opening Core there threw away the
 * answer: other launchers' trackers report it as "voice results bounce back". So for [GRACE_MS]
 * after a voice, assistant or search key, or after the assistant app was in front, that screen is
 * left alone. The Home button itself still always goes to Core (that is the key path, not this).
 */
internal object VoiceGrace {
    const val GRACE_MS = 10_000L

    fun isVoiceKey(keyCode: Int): Boolean = keyCode == KeyEvent.KEYCODE_SEARCH ||
        keyCode == KeyEvent.KEYCODE_VOICE_ASSIST || keyCode == KeyEvent.KEYCODE_ASSIST

    /** True while the stock Home screen coming up is likely an answer, not the TV going Home. */
    fun holdBack(now: Long, voiceKeyAt: Long, assistantAt: Long): Boolean =
        (voiceKeyAt > 0 && now - voiceKeyAt in 0..GRACE_MS) || (assistantAt > 0 && now - assistantAt in 0..GRACE_MS)
}
