package tv.corebuilds.launcher

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout

/**
 * Remote keys for the whole TV. The Settings key opens Core Quick Settings in
 * an accessibility overlay, on top of whatever app is in front, instead of
 * Google TV's dashboard. Every other key passes straight through. While the
 * sheet is open its window has input focus, so the D-pad drives the sheet.
 *
 * It ships in the Core Keys add-on, not the launcher (see [Bridge]): it runs
 * on the launcher's settings and opens the launcher's activity by name.
 */
class CoreKeysService : AccessibilityService() {

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Bridge.wrap(base))

    private var host: OverlayHost? = null
    private var quick: QuickSettings? = null

    /** The app in front, from window changes: Auto-switch's "only from Home" reads it. */
    private var front: String? = null
    /** Last voice/assistant/search key and last time the assistant app was in front ([VoiceGrace]). */
    private var voiceKeyAt = 0L
    private var assistantAt = 0L
    /** The TV's voice assistant app (katniss on Google TV), read once when the service connects. */
    private var assistant: String? = null
    private var inputs: AutoInput.Watcher? = null

    /** Per-app scenes: set while their app is in front, put back after. Off the main thread. */
    private val scenes = Scenes.Player(::sceneRead, ::sceneWrite)
    private val sceneWorker = java.util.concurrent.Executors.newSingleThreadExecutor()

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "connected")
        // Boot: Google TV's own Home is already starting. Open Core now, from Core Keys' own
        // copy of the setting: reading Core's settings starts Core's whole app first, which on
        // a busy TV kept Google TV on screen for seconds. A dark cover hides it until Core draws.
        escape.load()
        if (android.os.SystemClock.elapsedRealtime() < BOOT_HOME_MS) fastBootHome()
        Bridge.syncLearning(this)
        stockHome = findStockHome()
        assistant = findAssistant()
        Log.i(TAG, "TV home: $stockHome")
        inputs = AutoInput.Watcher(this, { front }) { input ->
            try {
                startActivity(TvInputs.intent(this, input.id))
                // Auto-switch is in use on this TV: Core Keys is not idle.
                pairPrefs?.takeIf { !it.getBoolean(KeysPark.KEY_SWITCHED, false) }?.edit()?.putBoolean(KeysPark.KEY_SWITCHED, true)?.apply()
            } catch (e: Exception) {
                Log.w(TAG, "could not switch to ${input.label}", e)
            }
        }.also { it.start() }
        // Start-up: once per boot when the service first connects, and on every wake if chosen.
        if (android.os.SystemClock.elapsedRealtime() < 10 * 60_000L) {
            val action = Startup.forBoot(this)
            if (action != null) { dropBootCover(); handler.postDelayed({ perform(action) }, 3000) }
            else if (android.os.SystemClock.elapsedRealtime() < BOOT_HOME_MS) handler.postDelayed({ bootHome() }, 800)
        }
        rememberForBoot()
        registerReceiver(wake, android.content.IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) })
        registerReceiver(coreReplaced, android.content.IntentFilter(Intent.ACTION_PACKAGE_REPLACED).apply { addDataScheme("package") })
        pairPrefs = getSharedPreferences(Bridge.PREFS, MODE_PRIVATE).also { it.registerOnSharedPreferenceChangeListener(pairWatch) }
        updatingSince = pairPrefs?.let(Bridge::updatingSince) ?: 0L
        pairChanged()
        handler.post(kidsLook)
        handler.post(phoneLook)
        // Switched on (or back on): not parked. A connect at boot keeps the day counted so far;
        // one mid-session is someone switching it on, who gets a fresh day to set up a remap.
        pairPrefs?.let { p ->
            val e = p.edit().putBoolean(KeysPark.KEY_PARKED, false).putBoolean(KeysPark.KEY_PARK, false)
            if (p.getLong(KeysPark.KEY_ON_SINCE, 0L) == 0L || android.os.SystemClock.elapsedRealtime() > 10 * 60_000L) e.putLong(KeysPark.KEY_ON_SINCE, System.currentTimeMillis())
            e.apply()
        }
        statsPrefs = getSharedPreferences(QuickSettings.PREFS, MODE_PRIVATE).also { it.registerOnSharedPreferenceChangeListener(statsWatch) }
        statsChanged()
    }

    // ---------------------------------------------------------------- kids' limits

    private var kidsLeft = Long.MAX_VALUE
    private var kidsAsking = false

    /** While there is a limit and the TV is awake: Core counts, this says it over an app and leaves the app when time is up. */
    private val kidsLook: Runnable = Runnable { lookKids() }

    private fun lookKids() {
        handler.removeCallbacks(kidsLook)
        val p = pairPrefs ?: return
        if (!p.getBoolean(KidsLimits.KEY_ON, false)) {
            kidsLeft = Long.MAX_VALUE
            // Nothing at all in the file: Core did not answer, as it may not just after Core Keys starts. That is not "no limits".
            if (p.all.isEmpty()) handler.postDelayed(kidsLook, KidsLimits.TICK_MS)
            return
        }
        if (getSystemService(android.os.PowerManager::class.java)?.isInteractive == false || kidsAsking) return
        kidsAsking = true
        val unknown = front == null
        watchWorker.execute {
            val s = Bridge.kids(this)
            // Started with an app already open, as after an update: no window has said which one.
            val open = unknown && s != null && !Bridge.inFront(this)
            handler.post { kidsAsking = false; kidsSeen(s, open) }
        }
    }

    /** [open]: something other than Core is in front, and [front] does not say what. */
    private fun kidsSeen(s: KidsLimits.State?, open: Boolean) {
        handler.postDelayed(kidsLook, s?.let { KidsLimits.next(it) } ?: KidsLimits.TICK_MS)
        // No answer: nobody is sent anywhere on a guess.
        if (s == null) return
        val left = s.leftMs ?: Long.MAX_VALUE
        val warn = KidsLimits.warning(kidsLeft, left)
        kidsLeft = left
        val pkg = front
        if (pkg == Bridge.launcherPackage(this) || pkg == null && !open) return
        if (s.why != null) {
            if (pkg == null || kidsLeaves(pkg)) { Log.i(TAG, "TV time is up: leaving $pkg"); goHome() }
        } else if (warn > 0) say(KidsLimits.warningText(this, left))
    }

    /** An app or an input. Never the TV's own Home or settings: nobody is shut out of the TV. */
    private fun kidsLeaves(pkg: String): Boolean {
        if (pkg == ANDROID || pkg == stockHome?.packageName || pkg == tvHome) return false
        if (pkg == try { Intent(Settings.ACTION_SETTINGS).resolveActivity(packageManager)?.packageName } catch (_: RuntimeException) { null }) return false
        return sceneApp(pkg) || pkg == try { TvInputs.intent(this, "x").resolveActivity(packageManager)?.packageName } catch (_: RuntimeException) { null }
    }

    // ---------------------------------------------------------------- the phone link

    private var phoneOn = false
    private var phoneSign: android.view.View? = null
    /** Held only while the link is on: Android may freeze Core behind another app, and the phone talks to Core. */
    private var phoneHold: android.content.ContentProviderClient? = null
    private val phoneLook = Runnable {
        val on = pairPrefs?.getBoolean(PhoneLink.KEY_ON, false) == true
        if (on != phoneOn) if (on) phoneOn() else phoneOff()
    }

    private fun phoneOn() {
        phoneOn = true
        Log.i(TAG, "phone link on")
        phoneTyping(true)
        // Unstable: Android ends an app that holds a dying one's provider the usual way.
        phoneHold = try { contentResolver.acquireUnstableContentProviderClient(Bridge.uri(this, Bridge.PREFS)) } catch (_: RuntimeException) { null }
        watchCore()
        showPhoneSign()
    }

    private fun phoneOff() {
        if (!phoneOn) return
        phoneOn = false
        Log.i(TAG, "phone link off")
        phoneTyping(false)
        phoneHold?.close()
        phoneHold = null
        showPhoneSign()
    }

    /** Android's way for a service to type into the field that has the keyboard. Asked for only while the link is on; what is in the field is never read. */
    private fun phoneTyping(on: Boolean) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return
        try {
            val info = serviceInfo ?: return
            val bit = android.accessibilityservice.AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR
            info.flags = if (on) info.flags or bit else info.flags and bit.inv()
            serviceInfo = info
        } catch (e: RuntimeException) {
            Log.w(TAG, "typing refused", e)
        }
    }

    /** Over apps only: Home has its own. */
    private fun showPhoneSign() {
        val want = phoneOn && front != null && front != Bridge.launcherPackage(this)
        if (want == (phoneSign != null)) return
        val wm = getSystemService(WindowManager::class.java) ?: return
        phoneSign?.let { try { wm.removeView(it) } catch (_: IllegalArgumentException) {} }
        phoneSign = null
        if (!want) return
        val fit = Screen.fit(this)
        val view = phoneSignView(fit)
        val params = WindowManager.LayoutParams(
            fit.dp(PHONE_SIGN), fit.dp(PHONE_SIGN), WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = android.view.Gravity.BOTTOM or android.view.Gravity.RIGHT
            x = fit.dp(PHONE_SIGN_MARGIN); y = fit.dp(PHONE_SIGN_MARGIN)
            title = getString(R.string.phone_title)
        }
        try { wm.addView(view, params); phoneSign = view } catch (e: RuntimeException) { Log.w(TAG, "phone sign refused", e) }
    }

    private fun fromPhone(m: android.os.Message) {
        val r = try { if (!phoneOn) PhoneInput.Result.NO_WAY else if (m.what == PhoneInput.TEXT) phoneText(m.data?.getString("text").orEmpty()) else phoneKey(m.arg1) }
            catch (e: RuntimeException) { Log.w(TAG, "phone: ${e.javaClass.simpleName}"); PhoneInput.Result.NO_WAY }
        try { m.replyTo?.send(android.os.Message.obtain(null, m.what, r.ordinal, 0)) } catch (_: android.os.RemoteException) {}
    }

    private fun phoneKey(code: Int): PhoneInput.Result {
        val done = when (code) {
            KeyEvent.KEYCODE_BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            // As the remote's Home button, the way out included.
            KeyEvent.KEYCODE_HOME -> if (escape.escaped) { openTvHome(); true } else if (homeButtonEnabled()) goHome() else performGlobalAction(GLOBAL_ACTION_HOME)
            else -> {
                if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return PhoneInput.Result.NO_WAY
                when (code) {
                    KeyEvent.KEYCODE_DPAD_UP -> performGlobalAction(GLOBAL_ACTION_DPAD_UP)
                    KeyEvent.KEYCODE_DPAD_DOWN -> performGlobalAction(GLOBAL_ACTION_DPAD_DOWN)
                    KeyEvent.KEYCODE_DPAD_LEFT -> performGlobalAction(GLOBAL_ACTION_DPAD_LEFT)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> performGlobalAction(GLOBAL_ACTION_DPAD_RIGHT)
                    // Android offers no held press here: a held OK arrives as a short one.
                    KeyEvent.KEYCODE_DPAD_CENTER -> performGlobalAction(GLOBAL_ACTION_DPAD_CENTER)
                    KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_ENTER -> {
                        val field = inputMethod?.currentInputConnection ?: return PhoneInput.Result.NO_FIELD
                        val action = (inputMethod?.currentInputEditorInfo?.imeOptions ?: 0) and android.view.inputmethod.EditorInfo.IME_MASK_ACTION
                        if (code == KeyEvent.KEYCODE_ENTER && action > android.view.inputmethod.EditorInfo.IME_ACTION_NONE) field.performEditorAction(action)
                        else for (a in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) field.sendKeyEvent(KeyEvent(a, code))
                        true
                    }
                    else -> false
                }
            }
        }
        return if (done) PhoneInput.Result.DONE else PhoneInput.Result.NO_WAY
    }

    private fun phoneText(text: String): PhoneInput.Result {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return PhoneInput.Result.NO_WAY
        val field = inputMethod?.currentInputConnection ?: return PhoneInput.Result.NO_FIELD
        field.commitText(text, 1, null)
        return PhoneInput.Result.DONE
    }

    // ---------------------------------------------------------------- stats card

    private var statsPrefs: android.content.SharedPreferences? = null
    private var statsView: StatsOverlay? = null
    private val statsWatch = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> handler.post { statsChanged() } }

    /** Quick settings › Stats switched the card on or off. Not focusable: the remote never lands on it. */
    private fun statsChanged() {
        val on = statsPrefs?.getBoolean(QuickSettings.KEY_STATS, false) == true
        if (on == (statsView != null)) return
        val wm = getSystemService(WindowManager::class.java) ?: return
        if (!on) {
            statsView?.let { try { wm.removeView(it) } catch (_: IllegalArgumentException) {} }
            statsView = null
            return
        }
        val view = StatsOverlay(Screen.fit(this))
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = StatsOverlay.GRAVITY
            val m = (24 * resources.displayMetrics.density).toInt()
            x = m; y = m
            title = getString(R.string.qs_stats)
        }
        try {
            wm.addView(view, params)
            statsView = view
        } catch (e: RuntimeException) {
            Log.w(TAG, "stats card failed", e)
        }
    }

    // ---------------------------------------------------------------- pairing code box

    private var pairPrefs: android.content.SharedPreferences? = null
    private var pairHost: PairCodeBox? = null
    private val pairWatch = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        // Core found nothing for Core Keys to do: step aside, so other apps stop paying for a bound service.
        if (pairPrefs?.getBoolean(KeysPark.KEY_PARK, false) == true) {
            Log.i(TAG, "parked by Core: nothing to do")
            handler.post { try { disableSelf() } catch (e: RuntimeException) { Log.w(TAG, "could not step aside", e) } }
            return@OnSharedPreferenceChangeListener
        }
        if (key != KeysPark.KEY_SETTINGS_SEEN && key != KeysPark.KEY_ON_SINCE && key != KeysPark.KEY_SWITCHED && key != Bridge.KEY_HEARD) pairChanged()
        // Without asking which key: the add-on's copy of the file never says.
        handler.post(kidsLook)
        handler.post(phoneLook)
        // Over: cancelled or did not take (Core is still the old one, and there), or done.
        handler.post {
            updatingSince = pairPrefs?.let(Bridge::updatingSince) ?: 0L
            // Core on this TV › Core opens on Home: the user turned it back on.
            if (escape.escaped && (pairPrefs?.getLong(HomeEscape.RESUMED_AT, 0L) ?: 0L) > escape.since) {
                Log.i(TAG, "Home opens Core again")
                escape.resume()
            }
            if (coverUpdating && !Bridge.isUpdating(updatingSince)) {
                // Updated: the new Core says so before its Home is up, whose window then drops the cover.
                val there = front == Bridge.launcherPackage(this)
                handler.removeCallbacks(dropCover)
                handler.postDelayed(dropCover, if (there) COVER_AFTER_CORE_MS else COVER_MAX_MS)
            }
        }
    }
    private val pairClose = Runnable { removePairBox() }

    /**
     * The launcher found the TV's pairing screen: the code box goes over it, since leaving that
     * screen stops the pairing. It follows the launcher's state until done, then leaves.
     */
    private fun pairChanged() {
        val prefs = pairPrefs ?: return
        val state = prefs.getString(AdbSetup.STATE, AdbSetup.IDLE) ?: AdbSetup.IDLE
        val detail = prefs.getString(AdbSetup.DETAIL, "") ?: ""
        val box = pairHost
        when {
            box == null && state == AdbSetup.READY -> showPairBox()
            box != null && (state == AdbSetup.IDLE || state == AdbSetup.WAITING) -> removePairBox()
            box != null -> {
                box.show(state, detail)
                handler.removeCallbacks(pairClose)
                if (state == AdbSetup.DONE) handler.postDelayed(pairClose, 6000)
            }
        }
    }

    private fun showPairBox() {
        val wm = getSystemService(WindowManager::class.java) ?: return
        val box = PairCodeBox(Screen.fit(this), { code -> Bridge.pairCall(this, BridgeProvider.PAIR, code) }) {
            Bridge.pairCall(this, BridgeProvider.PAIR_CANCEL)
            removePairBox()
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply { title = getString(R.string.pair_title) }
        try {
            wm.addView(box, params)
        } catch (e: RuntimeException) {
            Log.w(TAG, "pairing box refused", e)
            return
        }
        pairHost = box
        box.requestFocus()
    }

    private fun removePairBox() {
        handler.removeCallbacks(pairClose)
        val box = pairHost ?: return
        pairHost = null
        try { getSystemService(WindowManager::class.java)?.removeViewImmediate(box) } catch (_: RuntimeException) {}
    }

    /** The TV woke from standby: run the start-up action if it is set for waking. */
    private val wake = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                // Holding Home was for this sitting; and a TV going to sleep shows no Home.
                onTvHome = false
                escape.dropped()
                handler.removeCallbacks(kidsLook)
                return
            }
            handler.post(kidsLook)
            Startup.forWake(context)?.let { action -> handler.postDelayed({ perform(action) }, 1500) }
        }
    }

    /**
     * Core was updated. While Android swapped it, the TV's own Home came up and opening Core
     * failed (it was still being installed), so the TV sat on the stock Home. Now Core is
     * back: open it, unless something else (an app, an input) came to the front meanwhile.
     */
    private val coreReplaced = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.data?.schemeSpecificPart != Bridge.launcherPackage(context)) return
            Log.i(TAG, "Core updated; front is $front")
            // Core put in again gets a fresh start; Android ending the old one for it was no failure.
            escape.resume()
            reopenAfterUpdate(0)
        }
    }

    /** Quick settings › Restart Core: a dark cover while Core ends its process and comes back. */
    private fun restartCore() {
        showBootCover()
        homeWorker.execute {
            Bridge.restart(this)
            // Core has gone by now ([Restart.end] settles first): opening it sooner would reach the old one.
            Thread.sleep(RESTART_GAP_MS)
            handler.post { if (!goHome()) dropBootCover() }
        }
    }

    /** Kept here: Core cannot be asked anything while it is being replaced, and asking holds this service up for seconds. */
    private var updatingSince = 0L

    /**
     * Core is being updated: Android ends it, and the TV's own Home would show until the new one
     * is in. From the moment Android's question closes a cover says what is happening instead.
     * [from] was in front before [pkg].
     */
    private fun coverUpdate(from: String?, pkg: String) {
        if (!Bridge.isUpdating(updatingSince) || !bootLocal().getBoolean(KEY_BOOT_HOME, false)) return
        val core = Bridge.launcherPackage(this)
        val stock = stockHome?.packageName
        when {
            // Back to Core from the question, or already on the TV's Home.
            pkg == stock -> showBootCover(updating = true)
            // A moment later: Core says at once when it was Home that brought it back, not an answer.
            pkg == core && from != null && from != core -> handler.postDelayed({
                if (Bridge.isUpdating(updatingSince) && (front == core || front == stock)) showBootCover(updating = true)
            }, COVER_AFTER_ANSWER_MS)
            pkg != core -> if (coverUpdating) dropBootCover()
        }
    }

    private fun reopenAfterUpdate(attempt: Int) {
        handler.postDelayed({
            val home = stockHome
            val now = front
            val onStock = now == null || now == home?.packageName || now == Bridge.launcherPackage(this)
            if (!onStock || escape.escaped || !homeButtonEnabled()) return@postDelayed
            if (!goHome() && attempt < UPDATE_RETRIES) reopenAfterUpdate(attempt + 1)
        }, if (attempt == 0) 200L else 700L)
    }

    override fun onDestroy() {
        phoneOff()
        dropBootCover()
        homeWorker.shutdown()
        coreWatch?.let { try { it.unlinkToDeath(coreEnded, 0) } catch (_: RuntimeException) {} }
        coreWatch = null
        watchWorker.shutdown()
        handler.removeCallbacksAndMessages(null)
        try { unregisterReceiver(wake) } catch (_: Exception) {}
        try { unregisterReceiver(coreReplaced) } catch (_: Exception) {}
        pairPrefs?.unregisterOnSharedPreferenceChangeListener(pairWatch)
        statsPrefs?.unregisterOnSharedPreferenceChangeListener(statsWatch)
        statsView?.let { v -> try { getSystemService(WindowManager::class.java)?.removeView(v) } catch (_: IllegalArgumentException) {} }
        statsView = null
        unsay.run()
        removePairBox()
        inputs?.stop()
        inputs = null
        super.onDestroy()
    }

    /**
     * Never lets a key crash the service: Android waits up to 30 minutes to start a crashed
     * accessibility service again, and stops after two crashes in two minutes. A key that
     * fails here goes on to the app as if Core Keys were not there.
     */
    override fun onKeyEvent(event: KeyEvent): Boolean = try {
        handleKey(event)
    } catch (e: RuntimeException) {
        Log.w(TAG, "key ${event.keyCode} failed", e)
        false
    }

    private fun handleKey(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && VoiceGrace.isVoiceKey(event.keyCode)) voiceKeyAt = System.currentTimeMillis()
        if (event.action == KeyEvent.ACTION_DOWN) {
            // Every press, with its remote's name: only with `setprop log.tag.CoreKeys DEBUG`, never by default.
            if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, "key ${KeyEvent.keyCodeToString(event.keyCode)} scan=${event.scanCode} dev=${event.device?.name} front=$front maps=${KeyRemap.all(this).size}")
        }
        // Learning a button for the Customise panel: the press is captured, never acted on.
        KeyRemap.learner?.let { learn ->
            if (!KeyRemap.learnable(event.keyCode) || event.keyCode == KeyEvent.KEYCODE_BACK && event.repeatCount == 0 && event.action == KeyEvent.ACTION_DOWN) {
                // D-pad, OK and Back still move around the panel (Back cancels).
            } else {
                if (event.action == KeyEvent.ACTION_UP) handler.post { learn(event) }
                return true
            }
        }
        if (homeHold(event)) return true
        if (remapped(event)) return true
        if (escape.escaped && HomeKeys.isHome(event.keyCode, android.os.Build.MANUFACTURER)) {
            // The TV's own Home answers, unless Core is what the TV opens for Home.
            if (stockHome != null) return false
            if (event.action == KeyEvent.ACTION_UP) openTvHome()
            return true
        }
        if (HomeKeys.isHome(event.keyCode, android.os.Build.MANUFACTURER) && homeButtonEnabled()) {
            // Home always lands on Core, from any app; the system launcher never sees it.
            if (event.action == KeyEvent.ACTION_UP) goHome()
            return true
        }
        if (!isSettingsKey(event)) return false
        if (event.action == KeyEvent.ACTION_UP && event.repeatCount == 0) {
            // Quick settings over apps is in use on this TV: Core Keys is not idle.
            pairPrefs?.takeIf { !it.getBoolean(KeysPark.KEY_SETTINGS_SEEN, false) }?.edit()?.putBoolean(KeysPark.KEY_SETTINGS_SEEN, true)?.apply()
            toggle()
        }
        // Both halves are consumed, so the system dashboard never opens.
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        try {
            windowChanged(event)
        } catch (e: RuntimeException) {
            Log.w(TAG, "window event failed", e)
        }
    }

    /** When this service last told Core it hears Core's windows. */
    private var heardWritten = 0L

    private fun windowChanged(event: AccessibilityEvent?) {
        // Core's window (or a pane of it) reached us: tell Core this service is really getting
        // events. Android can keep a crashed service bound but deaf, with no keys and no events.
        if (event != null && event.packageName == Bridge.launcherPackage(this)) {
            val now = System.currentTimeMillis()
            if (!WallClock.within(now, heardWritten, HEARD_EVERY_MS) && !Bridge.isUpdating(updatingSince)) {
                heardWritten = now
                // Home's window: written once Home has drawn, as the write is a call into Core's
                // process. A pane change is Core asking for proof after a repair: written at once.
                val write = Runnable { pairPrefs?.edit()?.putLong(Bridge.KEY_HEARD, now)?.apply() }
                if (isPaneEvent(event)) handler.post(write) else handler.postDelayed(write, HEARD_DELAY_MS)
            }
        }
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            // Core's Home is up: the boot cover has done its job.
            // Not while it is being updated: that is the old one, about to go.
            if (bootCover != null && event.packageName == Bridge.launcherPackage(this) && !(coverUpdating && Bridge.isUpdating(updatingSince))) handler.postDelayed(dropCover, COVER_AFTER_CORE_MS)
            if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, "window ${event.packageName} ${event.className} change=${event.contentChangeTypes}")
            // Only a window coming forward says which app is in front. A pane event (a panel
            // closing in Core while it goes to the background) arrives after the next app's
            // window and would put Core back as "in front": that app's own button mappings and
            // scene were then skipped. Our own overlay is not an app either.
            event.takeIf { !isPaneEvent(it) }?.packageName?.toString()
                ?.takeIf { it != "com.android.systemui" && it != packageName }?.let { pkg ->
                if (pkg != front && sceneApp(pkg)) sceneWorker.execute {
                    try { scenes.onFront(pkg, Scenes.all(this)[pkg]) } catch (e: RuntimeException) { Log.w(TAG, "scene failed", e) }
                }
                coverUpdate(front, pkg)
                val core = Bridge.launcherPackage(this)
                if (front == core && pkg != core) { leftCoreAt = System.currentTimeMillis(); coreUp = false }
                front = pkg
                showPhoneSign()
                // An app came up: ask about TV time now, not in half a minute.
                if (pkg != core) handler.post(kidsLook)
                // Core's own screen: the splash Android puts up first is a window of Core's too, and shows even when Core is stuck.
                if (pkg == core) { if (event.className == LauncherActivity::class.java.name) { coreUp = true; coreShowed() } }
                // An app was opened from the TV's Home: from here on Home is Core again.
                else if (where() == HomeEscape.Where.ELSEWHERE) { onTvHome = false; escape.dropped() }
                if (pkg == assistant) assistantAt = System.currentTimeMillis()
            }
            // Google TV keeps its own launcher as Home even when Core holds the Home role
            // (launcherx's Home filter has priority 2, every other launcher's 0). So, like
            // Monet, when its Home screen comes up (Home, Back out of an app, waking from
            // standby) Core opens instead. Only that screen: its other activities stay.
            val home = stockHome
            if (home != null && event.packageName == home.packageName && event.className == home.className) {
                val enabled = !escape.escaped && !onTvHome && homeButtonEnabled()
                val answer = VoiceGrace.holdBack(System.currentTimeMillis(), voiceKeyAt, assistantAt)
                if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, "stock Home came up; Home button kept: $enabled; voice answer: $answer")
                if (enabled && !answer) replaceStockHome()
            }
        }
    }

    private fun isPaneEvent(event: AccessibilityEvent): Boolean = isPaneChange(event.contentChangeTypes)

    /** The TV's own Home screen when it is not Core, read once when the service connects. */
    private var stockHome: android.content.ComponentName? = null

    /** The app that answers the voice key (katniss on Google TV), or null. */
    private fun findAssistant(): String? = try {
        // The same lookup as the Assistant tile: VOICE_COMMAND can name a third-party app (Tasker).
        Shortcuts.assistant(packageManager)?.first
    } catch (_: RuntimeException) {
        null
    }

    private fun findStockHome(): android.content.ComponentName? = try {
        val info = packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            android.content.pm.PackageManager.MATCH_DEFAULT_ONLY,
        )?.activityInfo
        info?.takeIf { it.packageName != Bridge.launcherPackage(this) && it.packageName != "android" }
            // A window event names the activity itself; Home can be an alias for it (Android TV's launcher).
            ?.let { android.content.ComponentName(it.packageName, it.targetActivity ?: it.name) }
    } catch (_: RuntimeException) {
        null
    }

    /** Apps a scene can follow: ones with a launcher entry, and Core (going Home ends a scene). Not keyboards or ourselves. */
    private fun sceneApp(pkg: String): Boolean {
        if (pkg == packageName) return false
        if (pkg == Bridge.launcherPackage(this)) return true
        val ime = try { Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) } catch (_: RuntimeException) { null }
        if (ime != null && ime.startsWith("$pkg/")) return false
        return try {
            packageManager.getLeanbackLaunchIntentForPackage(pkg) != null || packageManager.getLaunchIntentForPackage(pkg) != null
        } catch (_: RuntimeException) { false }
    }

    private fun sceneRead(s: Scenes.Player.Setting): Int? = try {
        when (s) {
            Scenes.Player.Setting.VOLUME -> getSystemService(android.media.AudioManager::class.java)?.let { a ->
                val max = a.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                Math.round(a.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) * 100f / max)
            }
            Scenes.Player.Setting.SLEEP -> Settings.Secure.getString(contentResolver, "sleep_timeout")?.toLongOrNull()
                ?.let { ms -> if (ms <= 0) 0 else (ms / 60_000).toInt() }
            Scenes.Player.Setting.FRAME_RATE -> Settings.Secure.getString(contentResolver, "match_content_frame_rate")?.toIntOrNull()
        }
    } catch (_: RuntimeException) {
        null
    }

    private fun sceneWrite(s: Scenes.Player.Setting, v: Int) {
        try {
            when (s) {
                Scenes.Player.Setting.VOLUME -> getSystemService(android.media.AudioManager::class.java)?.let { a ->
                    val max = a.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
                    a.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, Math.round(v.coerceIn(0, 100) * max / 100f), 0)
                }
                // Through the launcher, which holds the adb grant: the add-on asks for no settings permission.
                Scenes.Player.Setting.SLEEP -> Bridge.writeSceneSetting(this, "sleep_timeout", if (v <= 0) "-1" else (v * 60_000L).toString())
                Scenes.Player.Setting.FRAME_RATE -> Bridge.writeSceneSetting(this, "match_content_frame_rate", v.toString())
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "scene: no grant for $s")
        } catch (e: RuntimeException) {
            Log.w(TAG, "scene: could not set $s", e)
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        dropBootCover()
        sceneWorker.execute { scenes.restore() }
        inputs?.stop()
        inputs = null
        removeOverlay()
        return super.onUnbind(intent)
    }

    /**
     * The gear on the XGIMI remote arrives as BUTTON_6 (scan code 66, F8) from
     * "XGIMI RC Consumer Control". BUTTON_6 is also a gamepad button, so it only
     * counts from the remote; KEYCODE_SETTINGS counts from anything.
     */
    private fun isSettingsKey(event: KeyEvent): Boolean = when (event.keyCode) {
        KeyEvent.KEYCODE_SETTINGS -> true
        KeyEvent.KEYCODE_BUTTON_6 -> event.device?.name?.startsWith("XGIMI RC") == true
        else -> false
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var holdFired = false
    private var holdKey = 0
    /** The app the press began in, so an app's own mappings apply to the whole press. */
    private var pressApp: String? = null
    private val hold = Runnable {
        holdFired = true
        KeyRemap.find(this, holdKey, Press.LONG, pressApp)?.let { perform(it) }
    }
    /** A first press waiting [KeyRemap.DOUBLE_MS] to see whether a second one follows. */
    private var pendingKey = 0
    private var pending: Runnable? = null
    private var doubleHit = false

    /**
     * A remapped button. With a hold action, the decision waits for the
     * release (or for [KeyRemap.HOLD_MS]); with a double-press action, a single
     * press waits [KeyRemap.DOUBLE_MS] for a second one. Otherwise the short
     * action runs on release. A short press with no short action does the
     * button's normal job where the service can (Back, Home, the gear); other
     * buttons lose it while a hold or double press is mapped, which the
     * Customise panel says. An app's own mappings win over the everywhere ones.
     */
    private fun remapped(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && pendingKey != event.keyCode) pressApp = front
        if (!KeyRemap.learnable(event.keyCode) || !KeyRemap.hasAny(this, event.keyCode, pressApp)) return false
        val short = KeyRemap.find(this, event.keyCode, Press.SHORT, pressApp)
        val long = KeyRemap.find(this, event.keyCode, Press.LONG, pressApp)
        val double = KeyRemap.find(this, event.keyCode, Press.DOUBLE, pressApp)
        val settings = isSettingsKey(event)
        val code = event.keyCode
        fun single() = when {
            short != null -> perform(short)
            code == KeyEvent.KEYCODE_BACK -> { performGlobalAction(GLOBAL_ACTION_BACK); Unit }
            code == KeyEvent.KEYCODE_HOME -> if (escape.escaped) openTvHome() else if (homeButtonEnabled()) goHome() else { performGlobalAction(GLOBAL_ACTION_HOME); Unit }
            settings -> toggle()
            else -> Unit
        }
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                holdFired = false
                holdKey = code
                handler.removeCallbacks(hold)
                val waiting = pending
                if (waiting != null && pendingKey == code) {
                    handler.removeCallbacks(waiting)
                    pending = null
                    pendingKey = 0
                    doubleHit = true
                } else {
                    // Another button: the first one's single press runs now, not late.
                    waiting?.let { handler.removeCallbacks(it); pending = null; it.run() }
                    doubleHit = false
                    if (long != null) handler.postDelayed(hold, KeyRemap.HOLD_MS)
                }
            }
            KeyEvent.ACTION_UP -> {
                handler.removeCallbacks(hold)
                when {
                    holdFired -> Unit
                    doubleHit -> { doubleHit = false; double?.let { perform(it) } }
                    double != null -> {
                        val later = Runnable { pending = null; pendingKey = 0; single() }
                        pending = later
                        pendingKey = code
                        handler.postDelayed(later, KeyRemap.DOUBLE_MS)
                    }
                    else -> single()
                }
                holdFired = false
            }
        }
        return true
    }

    private fun perform(action: KeyAction) {
        try {
            when (action) {
                KeyAction.Nothing -> Unit
                KeyAction.CoreHome -> goHome()
                KeyAction.QuickSettings -> toggle()
                KeyAction.Customise -> startActivity(Bridge.launcherIntent(this)
                    .putExtra(LauncherActivity.EXTRA_OPEN_CUSTOMISE, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                KeyAction.AppSwitcher -> startActivity(Bridge.launcherIntent(this)
                    .putExtra(LauncherActivity.EXTRA_OPEN_SWITCHER, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                KeyAction.LiveGuide -> startActivity(Bridge.launcherIntent(this)
                    .putExtra(LauncherActivity.EXTRA_OPEN_LIVE, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                KeyAction.Back -> performGlobalAction(GLOBAL_ACTION_BACK)
                // Google TV has no recents screen: there, Recent apps opens Core's switcher.
                KeyAction.RecentApps -> if (KeyRemap.systemRecents(this)) performGlobalAction(GLOBAL_ACTION_RECENTS)
                    else startActivity(Bridge.launcherIntent(this).putExtra(LauncherActivity.EXTRA_OPEN_SWITCHER, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                KeyAction.Notifications -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                KeyAction.PlayPause -> getSystemService(android.media.AudioManager::class.java)?.let { audio ->
                    audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
                    audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
                }
                KeyAction.Mute -> getSystemService(android.media.AudioManager::class.java)
                    ?.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_TOGGLE_MUTE, android.media.AudioManager.FLAG_SHOW_UI)
                is KeyAction.OpenApp -> {
                    quick?.takeIf { it.isOpen }?.close()
                    // A Google shortcut (Gemini, the screensaver) mapped to a button opens like an app.
                    val launch = Shortcuts.kindOf(action.packageName)?.let { Shortcuts.intent(this, it) }
                        ?: packageManager.getLeanbackLaunchIntentForPackage(action.packageName)
                        ?: packageManager.getLaunchIntentForPackage(action.packageName)
                    launch?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
                is KeyAction.Input -> startActivity(TvInputs.intent(this, action.id))
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "remap action failed", e)
        }
    }

    /**
     * Just after boot the TV's own Home is usually up before this service connects, so no
     * window event ever reaches [onAccessibilityEvent] and the TV stays on it. Open Core
     * instead, unless something else (an HDMI input, an app) has come to the front since.
     */
    private fun bootHome() {
        // Android can drop and reconnect this service minutes into a boot. It has seen no window by then,
        // so it would take whatever is in front, an app or Customise, for the TV's Home and close it.
        if (!BootOnce.claim(bootLocal(), bootCount())) return
        val home = stockHome ?: return
        if (escape.escaped || onTvHome) return
        val now = front
        if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, "boot: front is $now")
        if (!homeButtonEnabled()) return
        if (now != null && now != home.packageName) return
        Log.i(TAG, "boot: opening Core over $home")
        goHome()
    }

    /** Core is Home is on, and the TV's Home is a stock launcher or Core, not one the user picked. */
    private fun homeButtonEnabled(): Boolean = try {
        LauncherPreferences.readSettings(this).homeButton && OnlyHome.otherHome(this, Bridge.launcherPackage(this)) == null
    } catch (e: RuntimeException) {
        Log.w(TAG, "could not read the Home button setting", e)
        false
    }

    // ------------------------------------------------ boot, without waiting for Core's app

    /** Core Keys' own preferences (the service's context reads Core's): what boot needs, kept here. */
    private fun bootLocal() = applicationContext.getSharedPreferences(BOOT_LOCAL, MODE_PRIVATE)

    /** Copies what boot needs from Core's settings, read the usual way once Core answers. */
    private fun rememberForBoot() {
        val home = homeButtonEnabled()
        val startup = try { Startup.whenRuns(this).let { it == StartupWhen.BOOT || it == StartupWhen.BOTH } } catch (_: RuntimeException) { true }
        val p = bootLocal()
        if (p.getBoolean(KEY_BOOT_HOME, false) != home || p.getBoolean(KEY_BOOT_STARTUP, true) != startup) {
            p.edit().putBoolean(KEY_BOOT_HOME, home).putBoolean(KEY_BOOT_STARTUP, startup).apply()
        }
    }

    /**
     * Once per boot, when Core Keys first connects: Core opens over the TV's own Home straight
     * away, under a dark cover. Only when the copy says Core is Home and no start-up app or
     * input is chosen (those open something else). The usual path runs after and finds Core up.
     */
    private fun fastBootHome() {
        val p = bootLocal()
        val boot = bootCount()
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "boot: kept Home ${p.getBoolean(KEY_BOOT_HOME, false)}, start-up ${p.getBoolean(KEY_BOOT_STARTUP, true)}, boot $boot, done ${p.getInt(KEY_BOOT_DONE, -2)}")
        }
        if (!p.getBoolean(KEY_BOOT_HOME, false) || p.getBoolean(KEY_BOOT_STARTUP, true)) return
        if (boot != -1 && p.getInt(KEY_BOOT_DONE, -2) == boot) return
        if (escape.escaped) return
        p.edit().putInt(KEY_BOOT_DONE, boot).apply()
        showBootCover()
        Log.i(TAG, "boot: opening Core straight away")
        if (!goHome()) dropBootCover()
    }

    /** Which start of the TV this is, or -1 when it does not say. */
    private fun bootCount(): Int = try { android.provider.Settings.Global.getInt(contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1) } catch (_: Exception) { -1 }

    private var bootCover: View? = null
    /** The cover is up for an update, and says so. */
    private var coverUpdating = false
    private val dropCover = Runnable { dropBootCover() }

    /** A plain dark screen over everything, taking no keys or touches, gone within [COVER_MAX_MS]. */
    private fun showBootCover(updating: Boolean = false) {
        if (bootCover != null) return
        val wm = getSystemService(WindowManager::class.java) ?: return
        val cover = android.widget.TextView(this).apply {
            setBackgroundColor(getColor(R.color.cb_night))
            gravity = android.view.Gravity.CENTER
            setTextColor(0xFFD0D7DE.toInt())
            textSize = 22f
            if (updating) text = getString(R.string.update_cover)
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.OPAQUE,
        ).apply { title = "Core boot cover" }
        try {
            wm.addView(cover, params)
        } catch (e: RuntimeException) {
            Log.w(TAG, "boot cover refused", e)
            return
        }
        bootCover = cover
        coverUpdating = updating
        handler.postDelayed(dropCover, if (updating) COVER_UPDATE_MS else COVER_MAX_MS)
    }

    private fun dropBootCover() {
        handler.removeCallbacks(dropCover)
        val cover = bootCover ?: return
        bootCover = null
        coverUpdating = false
        try { getSystemService(WindowManager::class.java)?.removeViewImmediate(cover) } catch (_: RuntimeException) {}
    }

    /** Opens Core as Home. False when Android refused (Core mid-update, or not installed). */
    /** Its own thread: a slow adb answer must not hold up scenes. */
    private val homeWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var replacing = false

    /** The TV's own Home came up: Core instead. Android 9 makes an app wait 5 seconds, so Core tries adb first. */
    private fun replaceStockHome() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) { goHome(); return }
        // One press sends this window twice.
        if (replacing) return
        replacing = true
        homeWorker.execute {
            val opened = Bridge.homeNow(this)
            handler.post {
                if (opened) coreOpening()
                // Something else may have come up while adb answered.
                if (!opened && front == stockHome?.packageName) goHome()
                replacing = false
            }
        }
    }

    private fun goHome(): Boolean {
        quick?.takeIf { it.isOpen }?.close()
        return try {
            startActivity(Bridge.launcherIntent(this)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
            onTvHome = false
            coreOpening()
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "home refused", e)
            false
        }
    }

    // ------------------------------------------------ the way out when Core cannot start

    /** Its own store: Core cannot be asked while it is failing. */
    private val escape by lazy { HomeEscape(bootLocal()) { HomeEscape.version(this, Bridge.launcherPackage(this)) } }
    /** The user asked for the TV's own Home by holding Home: left alone until an app opens, Home is pressed or the TV sleeps. */
    private var onTvHome = false
    /** The app whose Home [openTvHome] opens. */
    private var tvHome: String? = null
    private var leftCoreAt = 0L
    /** Core's Home itself is in front, not only its splash. */
    private var coreUp = false
    /** Core on this TV has been told that Home is the TV's for now, and the user with it. */
    private var escapeTold = false

    private var homeHeld = false
    private val homeHeldLong = Runnable {
        Log.i(TAG, "Home held: opening the TV's own Home")
        homeHeld = true
        handler.removeCallbacks(hold)
        openTvHome()
    }

    /**
     * Holding Home for [HomeEscape.HOLD_MS] opens the TV's own Home, also when a hold action is
     * mapped to it (that one ran long before). True for the rest of a press that did.
     */
    private fun homeHold(event: KeyEvent): Boolean {
        if (!HomeKeys.isHome(event.keyCode, android.os.Build.MANUFACTURER)) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            homeHeld = false
            handler.removeCallbacks(homeHeldLong)
            // Only where Core keeps the button; elsewhere it already goes to the TV.
            if (!escape.escaped && homeButtonEnabled()) handler.postDelayed(homeHeldLong, HomeEscape.HOLD_MS)
            return false
        }
        if (event.action == KeyEvent.ACTION_UP) handler.removeCallbacks(homeHeldLong)
        val rest = homeHeld
        if (event.action == KeyEvent.ACTION_UP) homeHeld = false
        return rest
    }

    /** The TV's own Home, without asking Core for anything. With none left on the TV, its settings. */
    private fun openTvHome() {
        quick?.takeIf { it.isOpen }?.close()
        dropBootCover()
        escape.dropped()
        val home = stockHome ?: otherHomeScreen()
        onTvHome = true
        tvHome = home?.packageName
        if (stockHome != null && performGlobalAction(GLOBAL_ACTION_HOME)) return
        try {
            startActivity((home?.let { Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setComponent(it) } ?: Intent(Settings.ACTION_SETTINGS))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: RuntimeException) {
            Log.w(TAG, "the TV's Home refused", e)
        }
    }

    /** Where Core is what the TV opens for Home: another Home screen that is still switched on. */
    private fun otherHomeScreen(): android.content.ComponentName? = try {
        packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            // Android's stand-in while a TV starts has a priority far below zero.
            .filter { it.priority >= 0 && it.activityInfo.packageName != Bridge.launcherPackage(this) }
            .sortedByDescending { it.activityInfo.packageName in OnlyHome.STOCK || it.activityInfo.packageName == OnlyHome.FIRE_TV }
            .firstOrNull()?.activityInfo?.let { android.content.ComponentName(it.packageName, it.name) }
    } catch (_: RuntimeException) {
        null
    }

    private val watchWorker = java.util.concurrent.Executors.newSingleThreadExecutor()
    /** Core's process, while it runs ([Bridge.alive]). */
    private var coreWatch: android.os.IBinder? = null
    private var linking = false
    private var coreLeaving = false
    private val leaving = android.os.Messenger(android.os.Handler(android.os.Looper.getMainLooper()) { m ->
        when (m.what) {
            PhoneInput.KEY, PhoneInput.TEXT -> fromPhone(m)
            else -> coreLeaving = true
        }
        true
    })
    private val coreEnded = android.os.IBinder.DeathRecipient { handler.post { coreDied() } }

    private val lateCheck = Runnable {
        val awake = getSystemService(android.os.PowerManager::class.java)?.isInteractive != false
        if (!awake || Bridge.isUpdating(updatingSince) || !homeButtonEnabled()) { escape.dropped(); return@Runnable }
        // Its window can have come up unheard: Core Keys only started after it, or a keyboard closed over it.
        var decided = false
        fun decide(there: Boolean) {
            if (decided) return
            decided = true
            if (there) { coreUp = true; coreShowed() }
            else if (escape.late(System.currentTimeMillis())) giveUp("it did not come up")
        }
        watchWorker.execute { val there = Bridge.inFront(this); handler.post { decide(there) } }
        // A Core that is stuck may not answer that either.
        handler.postDelayed({ decide(false) }, ANSWER_MS)
    }

    private fun where(): HomeEscape.Where = when (front) {
        Bridge.launcherPackage(this) -> HomeEscape.Where.CORE
        // [ANDROID]: "Core keeps stopping" is a window of the system's own.
        null, ANDROID, stockHome?.packageName, tvHome -> HomeEscape.Where.TV_HOME
        else -> HomeEscape.Where.ELSEWHERE
    }

    /** Core has just been asked to open. */
    private fun coreOpening() {
        if (!coreUp && escape.opened(System.currentTimeMillis())) {
            handler.removeCallbacks(lateCheck)
            handler.postDelayed(lateCheck, if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) HomeEscape.SHOW_MS else HomeEscape.SHOW_OLD_MS)
        }
        watchCore()
    }

    private fun coreShowed() {
        handler.removeCallbacks(lateCheck)
        if (escape.showed()) Log.i(TAG, "Core was only slow: Home opens it again")
        watchCore()
        if (!escape.escaped) { escapeTold = false; return }
        if (escapeTold) return
        escapeTold = true
        // Once its screen has drawn, like [Bridge.KEY_HEARD].
        handler.postDelayed({
            if (!escape.escaped || front != Bridge.launcherPackage(this)) { escapeTold = false; return@postDelayed }
            pairPrefs?.edit()?.putLong(HomeEscape.TOLD_AT, escape.since)
                ?.putLong(HomeEscape.TOLD_VERSION, HomeEscape.version(this, Bridge.launcherPackage(this)))?.apply()
            say(getString(R.string.escape_still))
        }, HEARD_DELAY_MS)
    }

    private fun watchCore() {
        if (coreWatch != null || linking || escape.escaped) return
        linking = true
        watchWorker.execute {
            // Asked again after a moment: the first call can reach a process that is just ending.
            val core = Bridge.alive(this, leaving.binder)
                ?: try { Thread.sleep(ASK_AGAIN_MS); Bridge.alive(this, leaving.binder) } catch (_: InterruptedException) { null }
            val linked = try { core?.linkToDeath(coreEnded, 0); core != null } catch (_: android.os.RemoteException) { false }
            handler.post {
                linking = false
                coreLeaving = false
                if (linked) coreWatch = core
                // It ended between answering and being watched, or as it opened, before it could answer.
                else if (core != null || escape.waiting) coreDied()
            }
        }
    }

    private fun coreDied() {
        coreWatch = null
        coreUp = false
        // It went with Core.
        phoneOff()
        val meant = coreLeaving || Bridge.isUpdating(updatingSince)
        coreLeaving = false
        if (meant) return
        Log.w(TAG, "Core ended by itself; front is $front")
        handler.removeCallbacks(lateCheck)
        if (!homeButtonEnabled()) { escape.dropped(); return }
        if (escape.died(System.currentTimeMillis(), where(), leftCoreAt)) giveUp("its process ended")
    }

    /** Core failed [HomeEscape.LIMIT] times: Home is the TV's until the user or an update says otherwise. */
    private fun giveUp(why: String) {
        Log.w(TAG, "Core failed ${HomeEscape.LIMIT} times, last because $why: Home goes to the TV")
        escapeTold = false
        // Home stays put from here on. The words wait: Android also ends Core to put a new one in,
        // which only shows once it is there ([coreReplaced]) and takes this back.
        handler.postDelayed({
            if (escape.escaped && front != null && where() != HomeEscape.Where.ELSEWHERE) openTvHome()
            if (escape.escaped) say(getString(R.string.escape_now, HomeEscape.LIMIT))
        }, SETTLE_MS)
    }

    private var said: android.view.View? = null
    private val unsay: Runnable = Runnable {
        said?.let { try { getSystemService(WindowManager::class.java)?.removeView(it) } catch (_: IllegalArgumentException) {} }
        said = null
    }

    /**
     * A message over whatever is on, for a few seconds. Core Keys' own window, not a toast: from
     * Android 13 on an app that may not post notifications, as Core Keys may not, has its toasts dropped.
     */
    private fun say(text: String) {
        handler.removeCallbacks(unsay)
        unsay.run()
        val wm = getSystemService(WindowManager::class.java) ?: return
        Bridge.applyLook(this)
        val fit = Screen.fit(this)
        val view = Notice.plate(fit, text)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = android.view.Gravity.BOTTOM or android.view.Gravity.LEFT
            x = fit.dp(Notice.SIDE_DP); y = fit.dp(Notice.FOOT_DP)
            title = text
        }
        try {
            wm.addView(view, params)
            said = view
            handler.postDelayed(unsay, SAY_MS)
        } catch (e: RuntimeException) {
            Log.w(TAG, "message not shown: $text", e)
        }
    }

    private fun toggle() {
        val sheet = quick
        if (sheet != null && sheet.isOpen) {
            sheet.close()
            return
        }
        show()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun show() {
        removeOverlay()
        val wm = getSystemService(WindowManager::class.java) ?: return
        Bridge.applyLook(this)
        val sheet = QuickSettings(Screen.fit(this)).apply {
            returnFocus = { null }
            onHidden = { removeOverlay() }
            onRestart = { restartCore() }
            onPhone = {
                startActivity(Bridge.launcherIntent(this@CoreKeysService).putExtra(LauncherActivity.EXTRA_OPEN_PHONE, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            // Core asks for the PIN, and has the pages and pickers.
            onLocked = { openCore(LauncherActivity.EXTRA_OPEN_KEY, it) }
            onEdit = { openCore(LauncherActivity.EXTRA_QS_EDIT, it) }
            onCustomise = {
                startActivity(Bridge.launcherIntent(this@CoreKeysService)
                    .putExtra(LauncherActivity.EXTRA_OPEN_CUSTOMISE, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        val root = OverlayHost(this, sheet)
        root.addView(sheet, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply { title = getString(R.string.qs_title) }
        try {
            wm.addView(root, params)
        } catch (e: RuntimeException) {
            Log.w(TAG, "overlay refused", e)
            return
        }
        host = root
        quick = sheet
        root.post { sheet.open() }
    }

    private fun openCore(extra: String, value: String) =
        startActivity(Bridge.launcherIntent(this).putExtra(extra, value).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun removeOverlay() {
        val root = host ?: return
        host = null
        quick = null
        try {
            getSystemService(WindowManager::class.java)?.removeViewImmediate(root)
        } catch (_: RuntimeException) {
        }
    }

    /** The overlay's root: arrows go to the sheet's own navigation, Back closes it. */
    private class OverlayHost(context: Context, private val sheet: QuickSettings) : FrameLayout(context) {
        init {
            isFocusable = true
            descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            val direction = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT
                KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT
                KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
                KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
                else -> null
            }
            if (direction != null) {
                if (event.action == KeyEvent.ACTION_DOWN && sheet.isOpen) sheet.move(direction)
                return true
            }
            when (event.keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_HOME -> {
                    if (event.action == KeyEvent.ACTION_UP) { if (event.keyCode == KeyEvent.KEYCODE_HOME) sheet.close() else sheet.back() }
                    // Home still goes home after the sheet closes.
                    return event.keyCode != KeyEvent.KEYCODE_HOME
                }
                KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> {
                    postDelayed({ sheet.syncVolume() }, 120)
                    return false
                }
            }
            return super.dispatchKeyEvent(event)
        }
    }

    companion object {
        /** Tries to open Core after its update, while Android finishes the install. */
        private const val UPDATE_RETRIES = 8
        private const val TAG = "CoreKeys"
        private const val ASK_AGAIN_MS = 400L
        private const val SETTLE_MS = 2_000L
        private const val ANSWER_MS = 2_000L
        private const val SAY_MS = 10_000L
        /** Android itself: its "keeps stopping" question is a window too. */
        private const val ANDROID = "android"
        /** How long after boot the service still puts Core over the TV's own Home. */
        private const val BOOT_HOME_MS = 3 * 60_000L
        private const val BOOT_LOCAL = "keys_boot"
        /** At most one "heard" write to Core's settings per this long. */
        private const val HEARD_EVERY_MS = 1_000L
        /** How long after Core's window the "heard" write waits, to stay out of Home's first frames. */
        private const val HEARD_DELAY_MS = 700L
        private const val KEY_BOOT_HOME = "home"
        private const val KEY_BOOT_STARTUP = "startup"
        private const val KEY_BOOT_DONE = "boot_done"
        /** The cover never stays longer than this, whatever happens to Core. */
        private const val COVER_MAX_MS = 10_000L
        /** An update on a slow TV; the reopen that follows it drops the cover long before. */
        private const val COVER_UPDATE_MS = 60_000L
        private const val COVER_AFTER_ANSWER_MS = 300L
        private const val RESTART_GAP_MS = 700L
        /** Core's window is up; its first frame follows. */
        private const val COVER_AFTER_CORE_MS = 400L

        private const val PANE_CHANGES = AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_TITLE or
            AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED or AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_DISAPPEARED

        /** A window-state event about a pane inside a window, not a window coming forward. */
        internal fun isPaneChange(contentChangeTypes: Int): Boolean = (contentChangeTypes and PANE_CHANGES) != 0
    }
}
