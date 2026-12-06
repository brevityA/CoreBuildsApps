package tv.corebuilds.launcher

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.view.KeyEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A home feed shaped like a sports app's, read the way Core finds a real one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppFeedsTest {
    class Feed : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? {
            val now = NOW
            val hour = 3_600_000L
            return when (uri.lastPathSegment) {
                "info" -> MatrixCursor(arrayOf("title", "guide_uri")).apply { addRow(arrayOf("Games", "sports://guide")) }
                "items" -> if (empty) MatrixCursor(arrayOf("_id", "title")) else MatrixCursor(arrayOf("_id", "row", "title", "subtitle", "state", "start_time", "end_time", "intent_uri")).apply {
                    addRow(arrayOf(1, "Live & upcoming", "Late game", "NBA", "upcoming", now + 5 * hour, now + 7 * hour, "sports://events?id=1"))
                    addRow(arrayOf(2, "Live & upcoming", "Early game", "NHL", "upcoming", now + 1 * hour, now + 3 * hour, "sports://events?id=2"))
                    addRow(arrayOf(3, "Live & upcoming", "Derby", "88 – 79", "live", now - hour, now + hour, "sports://events?id=3"))
                    // Marked upcoming, but its start has passed: it is on now.
                    addRow(arrayOf(4, "Live & upcoming", "Kick-off passed", null, "upcoming", now - 60_000, now + hour, "sports://events?id=4"))
                    addRow(arrayOf(5, "Results", "Old game", "31 – 24", "final", now - 20 * hour, now - 18 * hour, "sports://events?id=5"))
                    addRow(arrayOf(6, "Results", null, "no title: skipped", "final", 0, 0, null))
                }
                else -> null
            }
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    }

    companion object {
        const val PKG = "com.example.sports"
        const val AUTH = "com.example.sports.corefeed"
        val NOW = System.currentTimeMillis()
        @Volatile var empty = false

        fun register() {
            val info = ProviderInfo().apply {
                authority = AUTH
                packageName = PKG
                name = Feed::class.java.name
                exported = true
                applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = PKG }
            }
            Robolectric.buildContentProvider(Feed::class.java).create(info)
            val pm = ApplicationProvider.getApplicationContext<android.content.Context>().packageManager
            shadowOf(pm).addResolveInfoForIntent(Intent(AppFeeds.ACTION), ResolveInfo().apply { providerInfo = info })
        }
    }

    @Before
    fun tv() {
        HomeHarness.prepareTv()
        empty = false
    }

    @Test
    fun anEmptyAnswerKeepsTheLastRows() {
        register()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        AppFeeds.load(context, NOW)
        empty = true
        // The app answers with no games: its rows stay, results included, guide card once.
        val rows = AppFeeds.load(context, NOW + 20 * 60_000L)
        assertEquals(listOf("Live & upcoming", "Results"), rows.map { it.name })
        assertEquals(listOf("Derby", "Kick-off passed", "Early game", "Late game", "TV Guide"), rows[0].items.map { it.title })
        assertEquals(listOf("Old game"), rows[1].items.map { it.title })
        // Past half an hour, only the guide is left.
        assertEquals(listOf("TV Guide"), AppFeeds.load(context, NOW + 31 * 60_000L).flatMap { ch -> ch.items.map { it.title } })
    }

    @Test
    fun readsRowsInOrder() {
        register()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val rows = AppFeeds.load(context, NOW)
        assertEquals(listOf("Live & upcoming", "Results"), rows.map { it.name })
        val first = rows[0].items
        // Live first (app order kept), then soonest start, then the guide card.
        assertEquals(listOf("Derby", "Kick-off passed", "Early game", "Late game", "TV Guide"), first.map { it.title })
        assertTrue(first[0].live && first[1].live)
        assertEquals("LIVE", first[0].badge)
        assertFalse(first[2].live)
        assertTrue(first[2].episodeTitle!!.contains("NHL"))
        // A plain link opens in the feed's own app.
        val open = first[2].intent()!!
        assertEquals(PKG, open.`package`)
        assertEquals(Uri.parse("sports://events?id=2"), open.data)
        assertEquals(Uri.parse("sports://guide"), first.last().intent()!!.data)
        assertEquals(listOf("Old game"), rows[1].items.map { it.title })
        assertTrue(rows[1].items[0].episodeTitle!!.startsWith("Final"))
        // Ids stay put between reads, so the hide switches hold.
        assertEquals(rows.map { it.id }, AppFeeds.load(context, NOW).map { it.id })
        assertTrue(rows.all { it.id < 0 })
    }

    @Test
    fun homeShowsTheFeed() {
        register()
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                activity.showChannels(AppFeeds.load(activity, NOW))
                HomeHarness.settle()
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
                HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
                HomeHarness.render(activity, "feed-1-live")
                val badges = HomeHarness.descendants(activity.window.decorView)
                    .filterIsInstance<android.widget.TextView>().count { it.text == "LIVE" }
                assertEquals(2, badges)
            }
        }
    }
}
