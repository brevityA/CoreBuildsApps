package tv.corebuilds.eq.companion

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.corebuilds.eq.mode.Listening
import tv.corebuilds.eq.mode.ListeningSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CompanionServerListeningTest {

    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private fun choose(server: CompanionServer, mode: String, listening: String): JSONObject =
        CompanionServer::class.java.getDeclaredMethod("setMode", String::class.java, String::class.java)
            .apply { isAccessible = true }.invoke(server, mode, listening) as JSONObject

    @Test
    fun `the phone can choose all five, and an older phone still chooses its three`() {
        CompanionServer(app).use { server ->
            server.start()
            for (kind in Listening.entries) {
                assertEquals(kind.key, choose(server, kind.mode.key, kind.key).getString("listening"))
                assertEquals(kind, ListeningSettings(app).current())
            }
            assertEquals("gaming", choose(server, "gaming", "").getString("listening"))
            assertEquals(Listening.GAMING, ListeningSettings(app).current())
            // A choice that contradicts the mode is not trusted.
            assertEquals("movies", choose(server, "movie_tv", "music").getString("listening"))
        }
    }
}
