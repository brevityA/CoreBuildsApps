package tv.corebuilds.launcher

import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The installer's answer must reach Updates.ResultReceiver, or Android's confirmation never opens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdatesTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    private fun offer(code: Long) = Updates.Offer("0.$code", code, "", null, emptyList(), app.packageName)

    @Test
    fun theInstallersAnswerReachesTheReceiver() {
        val receivers = app.packageManager.queryBroadcastReceivers(Updates.resultIntent(app), PackageManager.ResolveInfoFlags.of(0))
        assertEquals(listOf(Updates.ResultReceiver::class.java.name), receivers.map { it.activityInfo.name })
    }

    @Test
    fun updatingCoreUpdatesAnInstalledCoreKeysFirst() {
        val core = offer(16)
        val keys = Updates.Offer("0.16", 16, "", null, emptyList(), app.packageName + ".keys")
        assertEquals(listOf(keys, core), Updates.installOrder(core, app.packageName, keys, keysInstalled = true))
        // Not installed: the add-on is not pushed on anyone.
        assertEquals(listOf(core), Updates.installOrder(core, app.packageName, keys, keysInstalled = false))
        // Already current (the feed's add-on is not newer): Core alone.
        assertEquals(listOf(core), Updates.installOrder(core, app.packageName, null, keysInstalled = true))
        // Updating Core Keys on its own row installs only Core Keys.
        assertEquals(listOf(keys), Updates.installOrder(keys, app.packageName, keys, keysInstalled = true))
    }

    @Test
    fun theFeedsNewAndFixedListsReachThePrompt() {
        val json = JSONObject("""{"new":[{"title":"A prompt","detail":"Home shows it."}],
            "fixed":[{"title":"Updates install","detail":""}],"highlights":["Ignored."]}""")
        val (added, fixed) = Updates.notesFrom(json)
        assertEquals(listOf(Updates.Note("A prompt", "Home shows it.")), added)
        assertEquals(listOf(Updates.Note("Updates install", null)), fixed)
    }

    @Test
    fun aFeedFromBeforeTheListsShowsItsHighlightsAsNew() {
        val (added, fixed) = Updates.notesFrom(JSONObject("""{"highlights":["Core Keys add-on.","  "]}"""))
        assertEquals(listOf(Updates.Note("Core Keys add-on", null)), added)
        assertTrue(fixed.isEmpty())
    }

    @Test
    fun thePromptShowsOncePerVersionThenAgainAfterThreeDays() {
        val v7 = offer(7)
        assertTrue(Updates.promptDue(app, v7, nowMs = 1_000L))
        Updates.markPrompted(app, v7, nowMs = 1_000L)
        assertFalse(Updates.promptDue(app, v7, nowMs = 2_000L))
        assertTrue(Updates.promptDue(app, v7, nowMs = 1_000L + Updates.PROMPT_AGAIN_MS))
        // A newer version is new news.
        assertTrue(Updates.promptDue(app, offer(8), nowMs = 2_000L))
        // Customise's Later stops it for that version.
        Updates.dismiss(app, 8)
        assertFalse(Updates.promptDue(app, offer(8), nowMs = 1_000L + Updates.PROMPT_AGAIN_MS * 2))
    }

    @Test
    fun notesWaitUntilTheirVersionIsInstalledAndShowOnce() {
        val installed = Updates.installedCode(app)
        Updates.rememberNotes(app, Updates.Offer("next", installed + 1, "", null, emptyList(), app.packageName, listOf(Updates.Note("New", null))))
        assertNull(Updates.takeUpdatedNotes(app)) // not installed yet
        Updates.rememberNotes(app, Updates.Offer("now", installed, "", null, emptyList(), app.packageName, fixed = listOf(Updates.Note("Fix", "Detail."))))
        val shown = Updates.takeUpdatedNotes(app)
        assertEquals(listOf(Updates.Note("Fix", "Detail.")), shown?.fixed)
        assertNull(Updates.takeUpdatedNotes(app))
    }
}
