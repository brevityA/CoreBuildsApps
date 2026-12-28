package tv.corebuilds.launcher

import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout

/**
 * The top bar's bell: every app Core can update that has a newer version, in one place. Finding,
 * downloading and installing stay with [Updates] (Core and Core Keys), [CoreApps] and [AppUpdates];
 * this lists what they found and installs one at a time, so two of Android's confirmations are
 * never up at once. Apps from the Play Store are left to it: Android tells no other app about them.
 */
internal object UpdateBell {
    const val CORE = "core"
    const val KEYS = "keys"
    private const val TAG = "CoreBell"

    sealed class Progress {
        object None : Progress()
        object Queued : Progress()
        data class Downloading(val percent: Int) : Progress()
        object Installing : Progress()
        /** Android's question was left open: OK shows it again. */
        object Unanswered : Progress()
        data class Failed(val reason: String) : Progress()
    }

    /** An app with a newer version: [from] is on this TV, [to] is out. */
    data class Waiting(val key: String, val name: String, val packageName: String, val from: String, val to: String, val progress: Progress) {
        val busy get() = progress is Progress.Queued || progress is Progress.Downloading || progress is Progress.Installing || progress is Progress.Unanswered
    }

    private fun prefs(context: Context) = context.getSharedPreferences("update_bell", Context.MODE_PRIVATE)

    /** Leaves this version of the app out; the next one shows again. */
    fun skip(context: Context, w: Waiting) {
        prefs(context).edit().putString("skip:${w.key}", w.to).apply()
        // Core's own prompt on Home then stays away from that version too.
        if (w.key == CORE) Updates.offer(context)?.let { Updates.dismiss(context, it.versionCode) }
    }

    // The line, on the main thread only.
    private val line = ArrayDeque<String>()
    @Volatile private var now: String? = null

    /** What is waiting, Core itself last: once it is replaced its process ends. Reads installed versions, no network. */
    fun waiting(context: Context): List<Waiting> {
        val found = ArrayList<Waiting>()
        for (t in AppUpdates.updates(context)) {
            val pkg = t.source.packageName
            found += Waiting(pkg, t.source.name, pkg, t.versionName, AppUpdates.update(t)?.tag?.removePrefix("v") ?: continue, when (val s = AppUpdates.state(pkg)) {
                is AppUpdates.State.Downloading -> Progress.Downloading(s.percent)
                AppUpdates.State.Confirming -> Progress.Installing
                is AppUpdates.State.Failed -> Progress.Failed(s.reason)
                AppUpdates.State.Idle -> Progress.None
            })
        }
        for (app in CoreApps.APPS) {
            val (pkg, version) = CoreApps.installed(context, app) ?: continue
            val remote = CoreApps.update(context, app) ?: continue
            if (AppUpdates.byPlay(context, pkg)) continue
            found += Waiting(app.key, app.name, pkg, version, remote.versionName, when (val s = CoreApps.state(app)) {
                is CoreApps.State.Downloading -> Progress.Downloading(s.percent)
                CoreApps.State.Confirming -> Progress.Installing
                is CoreApps.State.Failed -> Progress.Failed(s.reason)
                CoreApps.State.Idle -> Progress.None
            })
        }
        val status = when (val s = Updates.status) {
            is Updates.Status.Downloading -> Progress.Downloading(s.percent)
            is Updates.Status.Installing -> Progress.Installing
            Updates.Status.Checking -> if (now == CORE || now == KEYS) Progress.Queued else Progress.None
            is Updates.Status.Failed -> Progress.Failed(s.reason)
            else -> Progress.None
        }
        // Core's own update brings Core Keys with it, so Keys is a row only when it is the only one of the two.
        val core = Updates.offer(context)
        if (core != null) {
            found += Waiting(CORE, context.getString(R.string.bell_core), context.packageName, Updates.installedName(context), core.versionName, status)
        } else Updates.addonOffer(context)?.takeIf { Bridge.addonInstalled(context) }?.let {
            found += Waiting(KEYS, context.getString(R.string.access_label), it.packageName, Bridge.addonVersionName(context), it.versionName, status)
        }
        val p = prefs(context)
        val lined = synchronized(line) { line.toSet() }
        return found.map {
            when {
                Updates.unanswered(it.packageName) -> it.copy(progress = Progress.Unanswered)
                it.key in lined && !it.busy -> it.copy(progress = Progress.Queued)
                else -> it
            }
        }
            .filter { it.busy || p.getString("skip:${it.key}", null) != it.to }
    }

    /** Puts [keys] in the line, Core last, and starts it if it is not moving. */
    fun start(context: Context, keys: List<String>) {
        synchronized(line) {
            for (k in keys) if (k != now && k !in line) line.addLast(k)
            if (line.remove(CORE)) line.addLast(CORE)
        }
        step(context)
    }

    /** Called on every change the three report, and when Home is back in front: the next one starts once the last has ended. */
    fun step(context: Context) {
        val app = context.applicationContext
        now?.let { if (busy(it)) return }
        now = null
        while (true) {
            val key = synchronized(line) { line.removeFirstOrNull() } ?: return
            // Updated meanwhile, from its own page or by itself.
            if (waiting(app).none { it.key == key }) continue
            now = key
            Log.i(TAG, "starting $key")
            when (key) {
                // Asked again first: a build that came out since the last check has replaced the one offered.
                CORE -> Updates.check(app) { Updates.offer(app)?.let { Updates.install(app, it) } }
                KEYS -> Updates.check(app) { Updates.addonOffer(app)?.let { Updates.install(app, it) } }
                else -> CoreApps.APPS.firstOrNull { it.key == key }?.let { CoreApps.install(app, it) } ?: AppUpdates.install(app, listOf(key))
            }
            return
        }
    }

    private fun busy(key: String): Boolean = when (key) {
        CORE, KEYS -> Updates.status.let { it is Updates.Status.Checking || it is Updates.Status.Downloading || it is Updates.Status.Installing }
        else -> CoreApps.APPS.firstOrNull { it.key == key }?.let { CoreApps.busy(it) } ?: AppUpdates.busy(key)
    }
}

/** The bell, with how many apps wait on it. In the top bar only while there are some. */
internal class BellButton(context: Context) : FrameLayout(context) {
    private val button = context.circleButton(R.drawable.top_bell, "")
    private val count = context.text("", 10f, 0xFF04131A.toInt(), weight = 700, maxLines = 1).apply {
        gravity = Gravity.CENTER
        includeFontPadding = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = context.dp(8).toFloat()
            setColor(context.getColor(R.color.cb_cyan))
            setStroke(context.dp(1), context.getColor(R.color.cb_panel))
        }
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        clipChildren = false
        visibility = GONE
        // The circle only draws: this view takes the focus and the presses.
        button.isFocusable = false
        button.isFocusableInTouchMode = false
        button.isClickable = false
        button.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(button, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        count.minWidth = context.dp(16)
        count.setPadding(context.dp(4), 0, context.dp(4), 0)
        addView(count, LayoutParams(LayoutParams.WRAP_CONTENT, context.dp(16), Gravity.TOP or Gravity.END))
    }

    var waiting = 0
        private set

    fun show(n: Int) {
        waiting = n
        visibility = if (n > 0) VISIBLE else GONE
        if (n == 0) return
        count.text = if (n > 9) "9+" else n.toString()
        contentDescription = context.getString(R.string.bell_description, context.resources.getQuantityString(R.plurals.appupdates_count, n, n))
    }

    fun focusChanged(focused: Boolean) = button.onFocusChangeListener.onFocusChange(button, focused)
}

/** Reads what is waiting off the main thread, and shows, counts or hides the bell. */
internal fun LauncherActivity.updateBell() {
    if (!bellReady || bellAsked) return
    // A download reports every percent: one read at a time answers them all.
    bellAsked = true
    runLocal {
        val n = try { UpdateBell.waiting(applicationContext).size } catch (e: RuntimeException) { Log.w("CoreBell", "not read", e); bellButton.waiting }
        runOnUiThread {
            bellAsked = false
            if (isDestroyed || n == bellButton.waiting) return@runOnUiThread
            val had = bellButton.hasFocus()
            bellButton.show(n)
            if (n == 0 && had) quickButton.requestFocus()
        }
    }
}

/** One of the three update engines changed: the line moves on, the open page and the bell follow. */
internal fun LauncherActivity.updatesChanged() {
    UpdateBell.step(applicationContext)
    if (panel.isOpen) panel.refresh()
    updateBell()
}

internal fun LauncherActivity.openUpdates() {
    openPanel(fromBell = true) { updatesPage() }
}

/** The bell's sheet: Update all, then each app, then the Play Store's own list. */
internal fun LauncherActivity.updatesPage(): PanelPage {
    val all = UpdateBell.waiting(this)
    val idle = all.filterNot { it.busy }
    val items = buildList {
        if (idle.size > 1) add(PanelItem(getString(R.string.appupdates_update_all, idle.size), meta = idle.joinToString(" \u00B7 ") { it.name }, icon = R.drawable.top_bell) {
            startWaiting(idle.map { it.key })
        })
        for (w in all) {
            val value = when (val p = w.progress) {
                UpdateBell.Progress.Queued -> getString(R.string.bell_queued)
                is UpdateBell.Progress.Downloading -> getString(R.string.update_downloading, p.percent)
                UpdateBell.Progress.Installing -> getString(R.string.update_installing)
                UpdateBell.Progress.Unanswered -> getString(R.string.bell_confirm)
                else -> getString(R.string.coreapps_update, w.from, w.to)
            }
            add(PanelItem(w.name, value = value,
                meta = (w.progress as? UpdateBell.Progress.Failed)?.let { getString(R.string.coreapps_failed, it.reason) },
                art = apps.firstOrNull { it.packageName == w.packageName }?.art,
                resetHint = R.string.hint_skip,
                reset = if (w.busy) null else ({ UpdateBell.skip(applicationContext, w); toast(getString(R.string.bell_skipped, w.name, w.to)); panel.refresh(); updateBell() }),
            ) { if (!Updates.askAgain(this@updatesPage, w.packageName) && !w.busy) startWaiting(listOf(w.key)) })
        }
        add(PanelItem(getString(R.string.bell_play), meta = getString(R.string.bell_play_meta), kind = ItemKind.NAV) { openPlayUpdates() })
    }
    return PanelPage(eyebrow = getString(R.string.bell_eyebrow), title = getString(R.string.appupdates_title), items = items,
        body = getString(if (all.isEmpty()) R.string.bell_none else R.string.bell_body))
}

private fun LauncherActivity.startWaiting(keys: List<String>) {
    if (!Updates.canInstall(this)) {
        toast(getString(R.string.update_permission))
        Updates.openInstallPermission(this)
        return
    }
    UpdateBell.start(applicationContext, keys)
    panel.refresh()
}

/** The Play Store's own page of updates, else the store. */
private fun LauncherActivity.openPlayUpdates() {
    val store = "com.android.vending"
    val tries = listOfNotNull(
        Intent("com.google.android.finsky.VIEW_MY_DOWNLOADS").setPackage(store),
        packageManager.getLeanbackLaunchIntentForPackage(store) ?: packageManager.getLaunchIntentForPackage(store),
    )
    for (i in tries) try {
        startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        panel.close()
        return
    } catch (_: RuntimeException) {
        // Not on this TV, or not open to other apps: the next one.
    }
    toast(getString(R.string.coreapps_no_screen, "Google Play"))
}
