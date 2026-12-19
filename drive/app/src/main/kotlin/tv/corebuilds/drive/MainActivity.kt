package tv.corebuilds.drive

import android.Manifest
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.ContactsContract
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/** An app on the phone, for favourite tiles. */
data class PhoneApp(val packageName: String, val label: String, val icon: ImageBitmap?)

enum class Screen { HOME, SETTINGS, FAVOURITES, CONTACTS }

/** The voice strip over Home. */
sealed interface VoiceUi {
    data object Idle : VoiceUi
    /** Listening for a command, or for a reply to [replyTo]. */
    data class Listening(val replyTo: IncomingMessage?, val partial: String = "") : VoiceUi
    /** A spoken reply about to go, unless the driver cancels. */
    data class Sending(val to: IncomingMessage, val text: String, val secondsLeft: Int) : VoiceUi
    /** One line of feedback, shown for a few seconds. */
    data class Said(val text: String) : VoiceUi
}

class MainActivity : ComponentActivity() {
    var settings by mutableStateOf(DriveSettings())
        private set
    var screen by mutableStateOf(Screen.HOME)
        private set
    /** Where Back goes from Favourites: Home or Settings, whichever opened it. */
    private var favouritesFrom = Screen.HOME

    fun go(to: Screen) {
        if (to == Screen.FAVOURITES) favouritesFrom = screen
        screen = to
    }

    fun back() {
        screen = if (screen == Screen.FAVOURITES) favouritesFrom else Screen.HOME
    }
    var mediaAccess by mutableStateOf(false)
        private set
    var locationAccess by mutableStateOf(false)
        private set
    /** Last GPS speed (m/s) and when it was taken, on the elapsed-realtime clock. */
    var speedMps by mutableStateOf<Float?>(null)
        private set
    var speedAt by mutableLongStateOf(0L)
        private set

    var micAccess by mutableStateOf(false)
        private set
    var callAccess by mutableStateOf(false)
        private set
    var quietAccess by mutableStateOf(false)
        private set
    var voiceUi by mutableStateOf<VoiceUi>(VoiceUi.Idle)
        private set
    /** Offline speech pack for the phone's language: ready, missing, or unknown (null). */
    var offlineVoice by mutableStateOf<Boolean?>(null)
        private set
    /** Sharing the screen (split screen with the maps app): Home becomes a slim panel. */
    var multiWindow by mutableStateOf(false)
        private set
    var overlayAccess by mutableStateOf(false)
        private set

    fun checkOfflineVoice() = voice.checkOffline { offlineVoice = it }
    fun downloadOfflineVoice() = voice.downloadOffline()

    private val iconCache = HashMap<String, ImageBitmap?>()
    private val voice by lazy { VoiceInput(this) }
    private var voiceJob: Job? = null
    /** A listen waiting on the microphone permission. */
    private var pendingReplyTo: IncomingMessage? = null
    private var pendingListen = false

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refreshAccess()
        if (granted && pendingListen) listen(pendingReplyTo)
        pendingListen = false; pendingReplyTo = null
    }
    private val askCall = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refreshAccess() }
    private val pickContact = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.data?.let { addContact(it) }
    }

    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refreshAccess(); startSpeed() }
    private val chooseCar = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { }

    private val speedListener = LocationListener { l: Location ->
        speedMps = if (l.hasSpeed()) l.speed else null
        speedAt = l.elapsedRealtimeNanos / 1_000_000L
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A dash screen: never sleeps while it is in front.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        settings = DrivePrefs.read(this)
        DriveSession.screen(this, true)
        multiWindow = isInMultiWindowMode
        handle(intent)
        lifecycleScope.launch { CarEvents.close.collect { finishAndRemoveTask() } }
        setContent { DriveApp(this) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** From the floating bar: come to the front, and maybe start listening. */
    private fun handle(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_VOICE, false) == true) {
            intent.removeExtra(EXTRA_VOICE)
            window.decorView.post { listen() }
        }
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        multiWindow = isInMultiWindowMode
    }

    override fun onStart() {
        super.onStart()
        FloatingBar.hide()
    }

    override fun onStop() {
        super.onStop()
        // Out of sight during a drive (full-screen maps, another app): the floating bar takes over.
        if (!isChangingConfigurations && !isFinishing) FloatingBar.showIfWanted(this)
    }

    override fun onResume() {
        super.onResume()
        refreshAccess()
        MediaHub.start(this)
        startSpeed()
    }

    override fun onPause() {
        super.onPause()
        getSystemService(LocationManager::class.java).removeUpdates(speedListener)
        if (voiceUi is VoiceUi.Listening) { voice.cancel(); voiceUi = VoiceUi.Idle }
    }

    override fun onDestroy() {
        voice.cancel()
        if (isFinishing) DriveSession.screen(this, false)
        super.onDestroy()
    }

    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun refreshAccess() {
        mediaAccess = MediaHub.accessGranted(this)
        locationAccess = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        micAccess = granted(Manifest.permission.RECORD_AUDIO)
        callAccess = granted(Manifest.permission.CALL_PHONE)
        quietAccess = DriveSession.quietAllowed(this)
        overlayAccess = Settings.canDrawOverlays(this)
    }

    private fun startSpeed() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        try {
            getSystemService(LocationManager::class.java)
                .requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 0f, speedListener, mainLooper)
        } catch (e: RuntimeException) {
            Log.w(TAG, "no GPS updates", e)
        }
    }

    /** Dark status and navigation icons on the Day look, light ones at night. */
    fun lightBars(light: Boolean) {
        val bars = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (light) bars else 0, bars)
    }

    fun speedAgeMs() = if (speedAt == 0L) Long.MAX_VALUE else SystemClock.elapsedRealtime() - speedAt

    fun update(change: (DriveSettings) -> DriveSettings) {
        settings = change(settings)
        DrivePrefs.write(this, settings)
    }

    // ------------------------------------------------------------------ opening things

    private fun launch(intent: Intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show()
        }
    }

    private fun installed(): Set<String> = MapsApp.entries.mapNotNull { it.packageName }
        .filter { packageManager.getLaunchIntentForPackage(it) != null }.toSet()

    fun mapsApp() = Navigation.pick(settings.maps, installed())

    /**
     * Maps beside Core Drive (split screen) when that is the setting: Android 12L+ splits the
     * screen for an adjacent launch from a full-screen app. Otherwise full screen.
     */
    private fun launchMaps(intent: Intent) {
        if (settings.mapsSideBySide) intent.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        launch(intent)
    }

    fun openMaps() {
        val app = mapsApp()
        val launchIntent = app.packageName?.let { packageManager.getLaunchIntentForPackage(it) }
        launchMaps(launchIntent ?: Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0")))
    }

    fun navigateTo(destination: String) {
        val t = Navigation.to(mapsApp(), destination)
        launchMaps(Intent(Intent.ACTION_VIEW, Uri.parse(t.uri)).apply { t.packageName?.let { setPackage(it) } })
    }

    fun openOverlayAccess() = launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))

    fun setFloatingBar(on: Boolean) {
        if (on && !Settings.canDrawOverlays(this)) { openOverlayAccess(); return }
        update { it.copy(floatingBar = on) }
    }

    fun openApp(packageName: String) {
        packageManager.getLaunchIntentForPackage(packageName)?.let { launch(it) }
            ?: Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show()
    }

    fun openMediaAccess() = launch(
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, MediaHub.component(this).flattenToString()),
    )

    fun askForLocation() = askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))

    fun findNearby(what: String) {
        val t = Navigation.search(mapsApp(), what)
        launchMaps(Intent(Intent.ACTION_VIEW, Uri.parse(t.uri)).apply { t.packageName?.let { setPackage(it) } })
    }

    fun openQuietAccess() = launch(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))

    fun askForCalls() = askCall.launch(Manifest.permission.CALL_PHONE)

    fun askForMic() = askMic.launch(Manifest.permission.RECORD_AUDIO)

    fun setQuiet(on: Boolean) {
        update { it.copy(quietWhileDriving = on) }
        if (DriveSession.isActive(this)) DriveSession.quiet(this, on)
    }

    /** Back on Home keeps Core Drive running behind the app you go to, like a car's screen. */
    fun leaveHome() { moveTaskToBack(true) }

    // ------------------------------------------------------------------ voice

    fun say(text: String) {
        voiceUi = VoiceUi.Said(text)
        voiceJob?.cancel()
        voiceJob = lifecycleScope.launch { delay(3_500); if (voiceUi is VoiceUi.Said) voiceUi = VoiceUi.Idle }
    }

    /** The mic button, or Reply on a message. */
    fun listen(replyTo: IncomingMessage? = null) {
        if (!granted(Manifest.permission.RECORD_AUDIO)) {
            pendingListen = true; pendingReplyTo = replyTo
            askForMic(); return
        }
        if (!voice.available()) { say(getString(R.string.voice_unavailable)); return }
        Speaker.stop()
        voiceJob?.cancel()
        voiceUi = VoiceUi.Listening(replyTo)
        voice.listen(object : VoiceInput.Listener {
            override fun onPartial(text: String) {
                (voiceUi as? VoiceUi.Listening)?.let { voiceUi = it.copy(partial = text) }
            }

            override fun onResult(text: String) {
                if (replyTo != null) confirmReply(replyTo, text) else { voiceUi = VoiceUi.Idle; run(VoiceCommands.parse(text)) }
            }

            override fun onError(noSpeech: Boolean, noLanguage: Boolean) {
                say(getString(when { noSpeech -> R.string.voice_nothing; noLanguage -> R.string.voice_no_language; else -> R.string.voice_unavailable }))
            }
        })
    }

    fun stopVoice() {
        voice.cancel()
        voiceJob?.cancel()
        voiceUi = VoiceUi.Idle
    }

    /** Read the reply back and send it after a short countdown, so a misheard reply can be stopped. */
    private fun confirmReply(to: IncomingMessage, text: String) {
        voiceJob?.cancel()
        Speaker.say(this, getString(R.string.say_sending, text))
        voiceJob = lifecycleScope.launch {
            for (left in SEND_SECONDS downTo 1) {
                voiceUi = VoiceUi.Sending(to, text, left)
                delay(1_000)
            }
            sendReply(to, text)
        }
    }

    fun sendNow() {
        val s = voiceUi as? VoiceUi.Sending ?: return
        voiceJob?.cancel()
        sendReply(s.to, s.text)
    }

    fun sendReply(to: IncomingMessage, text: String) {
        if (MessageHub.reply(this, to, text)) {
            MessageHub.markAnswered(to)
            MessageHub.dismiss(to)
            say(getString(R.string.voice_sent))
        } else say(getString(R.string.reply_failed))
    }

    fun readAloud(m: IncomingMessage) = Speaker.say(this, Assistant.announce(this, m))

    private fun run(c: Command) {
        val s = settings
        when (c) {
            Command.NavigateHome -> if (s.home.isBlank()) say(getString(R.string.voice_no_home)) else navigateTo(s.home)
            Command.NavigateWork -> if (s.work.isBlank()) say(getString(R.string.voice_no_work)) else navigateTo(s.work)
            is Command.NavigateTo -> navigateTo(c.place)
            is Command.Find -> findNearby(c.what)
            Command.Play -> MediaHub.play()
            Command.Pause -> MediaHub.pause()
            Command.Next -> MediaHub.next()
            Command.Previous -> MediaHub.previous()
            is Command.Call -> {
                val i = VoiceCommands.bestMatch(s.contacts.map { it.name }, c.who)
                if (i >= 0) call(s.contacts[i]) else say(getString(R.string.voice_no_contact, c.who))
            }
            Command.ReadMessages -> {
                val list = MessageHub.messages.value.take(3)
                if (list.isEmpty()) { say(getString(R.string.voice_no_messages)); Speaker.say(this, getString(R.string.voice_no_messages)) }
                else list.forEach { readAloud(it) }
            }
            Command.Reply -> {
                val m = MessageHub.messages.value.firstOrNull { it.canReply }
                if (m == null) say(getString(R.string.voice_no_messages))
                else Speaker.say(this, getString(R.string.say_reply_to, m.sender)) { listen(m) }
            }
            is Command.Open -> {
                val list = apps()
                val i = VoiceCommands.bestMatch(list.map { it.label }, c.app)
                if (i >= 0) openApp(list[i].packageName) else say(getString(R.string.voice_no_app, c.app))
            }
            is Command.Unknown -> say(getString(R.string.voice_unknown, c.heard))
        }
    }

    // ------------------------------------------------------------------ messages and calls

    fun quickReply(m: IncomingMessage, text: String) = sendReply(m, text)

    fun answerCall() { CallHub.answer(this) }
    fun declineCall() { CallHub.decline(this) }
    fun hangUp() { CallHub.hangUp(this) }
    fun openCall() { CallHub.open(this) }

    /** One-tap call with the phone permission; without it the dialler opens with the number in. */
    fun call(c: Contact) {
        val uri = Uri.fromParts("tel", c.number, null)
        launch(Intent(if (callAccess) Intent.ACTION_CALL else Intent.ACTION_DIAL, uri))
    }

    /** Android's contact picker: Core Drive sees only the one number picked, no contacts permission. */
    fun addContactPicker() {
        try {
            pickContact.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show()
        }
    }

    private fun addContact(uri: Uri) {
        val cols = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
        val c = try {
            contentResolver.query(uri, cols, null, null, null)?.use { cur ->
                if (cur.moveToFirst()) Contact(cur.getString(0).orEmpty(), cur.getString(1).orEmpty()) else null
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "contact not readable", e); null
        } ?: return
        if (c.number.isBlank()) return
        update { s -> if (s.contacts.size >= DriveSettings.MAX_CONTACTS || s.contacts.any { it.number == c.number }) s else s.copy(contacts = s.contacts + c) }
    }

    fun removeContact(c: Contact) = update { s -> s.copy(contacts = s.contacts - c) }

    fun messagingApps() = (DrivePrefs.messagingApps(this) + MessageHub.messages.value.map { it.packageName }).distinct()

    // ------------------------------------------------------------------ apps

    fun apps(): List<PhoneApp> {
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(main, 0)
            .map { it.activityInfo.packageName }
            .distinct()
            .filter { it != packageName }
            .map { app(it) }
            .sortedBy { it.label.lowercase(Locale.getDefault()) }
    }

    fun app(packageName: String): PhoneApp {
        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            packageName
        }
        val icon = iconCache.getOrPut(packageName) {
            try {
                val d = packageManager.getApplicationIcon(packageName)
                val size = 144
                val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                d.setBounds(0, 0, size, size)
                d.draw(Canvas(b))
                b.asImageBitmap()
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }
        return PhoneApp(packageName, label, icon)
    }

    // ------------------------------------------------------------------ the car

    /** Android's own picker lists nearby and paired Bluetooth devices; the driver picks the car. */
    fun pickCar() {
        val cdm = getSystemService(CompanionDeviceManager::class.java) ?: return
        val request = AssociationRequest.Builder()
            .addDeviceFilter(BluetoothDeviceFilter.Builder().build())
            .setSingleDevice(false)
            .build()
        cdm.associate(request, mainExecutor, object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) {
                chooseCar.launch(IntentSenderRequest.Builder(intentSender).build())
            }

            override fun onAssociationCreated(associationInfo: AssociationInfo) {
                val address = associationInfo.deviceMacAddress?.toString() ?: return
                // One car at a time: a newly chosen car replaces the last one.
                dropCars(except = associationInfo.id)
                update { it.copy(carAddress = address, carName = associationInfo.displayName?.toString()) }
                observe(address)
            }

            override fun onFailure(error: CharSequence?) {
                Log.w(TAG, "car not chosen: $error")
            }
        })
    }

    @Suppress("DEPRECATION") // The address form works from Android 12; its replacement needs Android 16.
    private fun observe(address: String) {
        try {
            getSystemService(CompanionDeviceManager::class.java).startObservingDevicePresence(address)
        } catch (e: RuntimeException) {
            Log.w(TAG, "cannot watch the car", e)
        }
    }

    fun forgetCar() {
        dropCars(except = null)
        update { it.copy(carAddress = null, carName = null) }
    }

    @Suppress("DEPRECATION")
    private fun dropCars(except: Int?) {
        val cdm = getSystemService(CompanionDeviceManager::class.java) ?: return
        for (a in cdm.myAssociations) {
            if (a.id == except) continue
            try {
                a.deviceMacAddress?.toString()?.let { cdm.stopObservingDevicePresence(it) }
                cdm.disassociate(a.id)
            } catch (e: RuntimeException) {
                Log.w(TAG, "could not forget a car", e)
            }
        }
    }

    companion object {
        const val TAG = "CoreDrive"
        const val EXTRA_FROM_CAR = "from_car"
        const val SEND_SECONDS = 4
        const val EXTRA_VOICE = "voice"
    }
}
