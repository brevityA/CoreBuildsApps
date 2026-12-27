package tv.corebuilds.eq.apply

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowService
import tv.corebuilds.eq.R
import tv.corebuilds.eq.export.ProfileStore
import tv.corebuilds.eq.ui.screens.ScreenSeed

/** Real service entry points, without constructing any audio effects. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EqServiceLifecycleTest {
    @Test
    fun `a late start with the switch off goes foreground before it stops and applies nothing`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = ProfileStore(app)
        store.correctionEnabled = false
        val controller = Robolectric.buildService(EqService::class.java).create()
        try {
            val service = controller.get()
            val shadow = shadowOf(service)
            assertFalse(EqService.running)
            // enable() uses startForegroundService(): Android crashes the app if the
            // service stops before startForeground(), so it must go foreground first.
            // stopForeground(REMOVE) clears the shadow's notification but keeps its id.
            assertNotEquals(0, shadow.lastForegroundNotificationId)
            assertNull(shadow.lastForegroundNotification)
            assertTrue(shadow.isForegroundStopped)
            assertTrue(shadow.notificationShouldRemoved)
            assertTrue(shadow.isStoppedBySelf)
            for (action in listOf(null, EqService.ACTION_START, EqService.ACTION_REAPPLY, EqService.ACTION_RESUME, EqService.ACTION_STOP)) {
                val intent = action?.let { Intent(app, EqService::class.java).setAction(it) }
                assertEquals(Service.START_NOT_STICKY, service.onStartCommand(intent, 0, 1))
                assertFalse(store.correctionEnabled)
            }
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `a refused start leaves a reminder, and the next allowed start removes it`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ScreenSeed.measuredRoom()
        ProfileStore(app).correctionEnabled = true
        val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))

        val refused = Robolectric.buildService(EqService::class.java)
        shadowOf(refused.get()).setThrowInStartForeground(IllegalStateException("not allowed at boot"))
        refused.create()
        val reminder = notifications.getNotification(RestartReminder.ID)
        assertNotNull("nothing told the person", reminder)
        assertEquals(app.getString(R.string.reminder_title), reminder.extras.getString(Notification.EXTRA_TITLE))
        assertTrue(shadowOf(refused.get()).isStoppedBySelf)
        assertTrue("the choice is kept", ProfileStore(app).correctionEnabled)
        refused.destroy()

        val allowed = Robolectric.buildService(EqService::class.java).create()
        try {
            assertNull(notifications.getNotification(RestartReminder.ID))
        } finally {
            allowed.destroy()
        }
    }

    /** Android 15 after a restart: media playback is refused, special use is not. */
    @Implements(Service::class)
    class RefusesMediaPlayback : ShadowService() {
        @Implementation(minSdk = 29)
        override fun startForeground(id: Int, notification: Notification, type: Int) {
            if (type == ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) throw IllegalStateException("not allowed at boot")
            super.startForeground(id, notification, type)
        }
    }

    @Test
    @Config(shadows = [RefusesMediaPlayback::class])
    fun `correction starts as special use when Android refuses media playback`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ScreenSeed.measuredRoom()
        ProfileStore(app).correctionEnabled = true
        val controller = Robolectric.buildService(EqService::class.java).create()
        try {
            val service = controller.get()
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, service.foregroundServiceType)
            assertFalse(shadowOf(service).isStoppedBySelf)
            assertNull(shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(RestartReminder.ID))
        } finally {
            controller.destroy()
        }
    }
}
