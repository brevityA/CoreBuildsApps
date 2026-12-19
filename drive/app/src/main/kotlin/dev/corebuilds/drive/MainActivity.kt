package dev.corebuilds.drive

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
import kotlinx.coroutines.launch
import java.util.Locale

/** An app on the phone, for favourite tiles. */
data class PhoneApp(val packageName: String, val label: String, val icon: ImageBitmap?)

enum class Screen { HOME, SETTINGS, FAVOURITES }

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

    private val iconCache = HashMap<String, ImageBitmap?>()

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
        lifecycleScope.launch { CarEvents.close.collect { finishAndRemoveTask() } }
        setContent { DriveApp(this) }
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
    }

    private fun refreshAccess() {
        mediaAccess = MediaHub.accessGranted(this)
        locationAccess = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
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

    fun openMaps() {
        val app = mapsApp()
        val launchIntent = app.packageName?.let { packageManager.getLaunchIntentForPackage(it) }
        launch(launchIntent ?: Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0")))
    }

    fun navigateTo(destination: String) {
        val t = Navigation.to(mapsApp(), destination)
        launch(Intent(Intent.ACTION_VIEW, Uri.parse(t.uri)).apply { t.packageName?.let { setPackage(it) } })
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
    }
}
