package tv.corebuilds.launcher

import android.content.Context
import android.content.Intent
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.util.Log
import java.io.File
import kotlin.concurrent.thread

/**
 * Restart Core: ends Core's own process and opens it again, for when something on Home looks
 * stuck. From Core itself, or from Core Keys over any app ([BridgeProvider.RESTART]), which
 * works even when Core's screen has stopped answering: nothing here waits on the main thread.
 */
internal object Restart {
    /** [context] is an activity in front, so Android lets it open the next one. */
    fun now(context: Context) {
        context.startActivity(Bridge.launcherIntent(context).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        end(context)
    }

    /** Ends this process once what was just changed is on disk, or after [WAIT_MS] if that hangs. */
    fun end(context: Context, kill: () -> Unit = { Process.killProcess(Process.myPid()) }) {
        val app = context.applicationContext
        Log.i("CoreRestart", "restarting")
        // Core Keys counts a Core that ends by itself as a failed start ([HomeEscape]); this is not one.
        try { keys?.send(Message.obtain(null, LEAVING)) } catch (_: Exception) { /* Core Keys is not there */ }
        val save = thread(name = "restart-save") { save(app) }
        thread(name = "restart") {
            // Long enough for the caller over the bridge to have its answer.
            Thread.sleep(SETTLE_MS)
            save.join(WAIT_MS)
            kill()
        }
    }

    /** Settings are written in the background; an empty commit waits for those still on their way. */
    @android.annotation.SuppressLint("ApplySharedPref")
    internal fun save(app: Context) {
        val files = File(app.applicationInfo.dataDir, "shared_prefs").list().orEmpty()
        files.filter { it.endsWith(".xml") }.forEach { app.getSharedPreferences(it.removeSuffix(".xml"), Context.MODE_PRIVATE).edit().commit() }
    }

    /** Core Keys, while it watches this process ([BridgeProvider.ALIVE]). */
    @Volatile var keys: Messenger? = null
    const val LEAVING = 1
    /** It is new enough to take the phone's keys ([PhoneInput]); an older one takes any message for [LEAVING]. */
    @Volatile var keysTakePhone = false

    private const val SETTLE_MS = 150L
    private const val WAIT_MS = 1_500L
}
