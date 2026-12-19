package tv.corebuilds.launcher

import android.app.AlarmManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.tv.TvContentRating
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowToast
import java.io.ByteArrayInputStream
import java.io.File
import java.time.Instant
import java.util.TimeZone

/**
 * Live TV's catch-up, programme list, reminders, last channel and search, the family locks on
 * channel groups, and On TV now honouring the TV's parental controls.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveFamilyTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext<Application>()
    private fun bytes(s: String) = ByteArrayInputStream(s.toByteArray())
    private val hour = 3600_000L

    @Before
    fun tv() {
        HomeHarness.prepareTv()
        LiveReminders.onDue = null
        LiveTv.remove(context)
    }

    @After
    fun done() {
        LiveTv.remove(context)
        LiveReminders.onDue = null
    }

    // ------------------------------------------------------------ engine

    @Test
    fun xtreamCatchUpDaysAreReadAndKeptInTheSavedLineup() {
        val json = """[
          {"num":1,"name":"BBC One","stream_type":"live","stream_id":101,"category_id":"1","tv_archive":1,"tv_archive_duration":"7"},
          {"num":2,"name":"No archive","stream_type":"live","stream_id":102,"category_id":"1","tv_archive":0,"tv_archive_duration":7},
          {"num":3,"name":"Archive, no days","stream_type":"live","stream_id":103,"category_id":"1","tv_archive":"1"}
        ]"""
        val out = ArrayList<LiveTv.Channel>()
        LiveTv.Xtream.readStreams(bytes(json), "http://h", "u", "p", "ts", out)
        assertEquals(listOf(7, 0, 1), out.map { it.archiveDays })

        val saved = """{"at":5,"tz":"Europe/London","cats":[["1","News"]],"chs":[["101",1,"BBC One","1","","","http://h/live/u/p/101.ts",7]]}"""
        val lu = LiveTv.readLineup(bytes(saved))
        assertEquals(7, lu.channel("101")?.archiveDays)
        assertEquals("Europe/London", lu.zone)
        // Saved before catch-up: seven fields, no zone.
        val old = LiveTv.readLineup(bytes("""{"at":5,"cats":[],"chs":[["9",1,"Old","","","","http://h/live/u/p/9.ts"]]}"""))
        assertEquals(0, old.channel("9")?.archiveDays)
        assertEquals("", old.zone)
    }

    @Test
    fun catchUpLinksNameTheStartInTheServersTime() {
        val ch = LiveTv.Channel("101", 1, "BBC One", "1", "", "", "http://h.example:8080/live/u%40x/p%2B1/101.m3u8", archiveDays = 3)
        val start = Instant.parse("2026-12-18T20:00:00Z").toEpochMilli()
        val p = LiveTv.Programme(start, start + 90 * 60_000L + 1, "Film", "")
        assertEquals("http://h.example:8080/timeshift/u%40x/p%2B1/91/2026-12-18:20-00/101.m3u8", LiveTv.catchUpUrl(ch, p, TimeZone.getTimeZone("UTC")))
        assertEquals("http://h.example:8080/timeshift/u%40x/p%2B1/91/2026-12-18:15-00/101.m3u8", LiveTv.catchUpUrl(ch, p, TimeZone.getTimeZone("America/New_York")))
        // Not an Xtream live link: no catch-up link.
        assertNull(LiveTv.catchUpUrl(ch.copy(url = "http://h/stream/101"), p, TimeZone.getTimeZone("UTC")))

        val now = start + 2 * hour
        assertTrue(LiveTv.canCatchUp(ch, p, now))
        assertFalse("still to come", LiveTv.canCatchUp(ch, p, start - 1))
        assertFalse("older than the days kept", LiveTv.canCatchUp(ch, p, start + 4 * 24 * hour))
        assertFalse("no catch-up", LiveTv.canCatchUp(ch.copy(archiveDays = 0), p, now))
    }

    @Test
    fun theProgrammeListHasThePastOnlyForCatchUpChannels() {
        val now = 100 * 24 * hour
        fun prog(fromH: Long, toH: Long, t: String) = LiveTv.Programme(now + fromH * hour, now + toH * hour, t, "")
        val past = listOf(prog(-50, -49, "Too old"), prog(-3, -2, "Earlier"), prog(-1, 1, "On now"))
        val ahead = listOf(prog(-1, 1, "On now"), prog(1, 2, "Later"))
        assertEquals(listOf("Earlier", "On now", "Later"), LiveTv.timeline(past, ahead, now, archiveDays = 1).map { it.title })
        assertEquals(listOf("On now", "Later"), LiveTv.timeline(past, ahead, now, archiveDays = 0).map { it.title })
    }

    @Test
    fun searchFindsChannelNamesFirstThenProgrammesWithoutMindingAccents() {
        val a = LiveTv.Channel("1", 1, "Fútbol Plus", "1", "", "", "http://h/1.ts")
        val b = LiveTv.Channel("2", 2, "BBC One", "1", "", "", "http://h/2.ts")
        val c = LiveTv.Channel("3", 3, "Futbol Classics", "1", "", "", "http://h/3.ts")
        val now = 1_000_000L
        val guide = mapOf("2" to listOf(LiveTv.Programme(now - 10, now + 10, "Futbol tonight", "")))
        assertEquals(listOf("1", "3", "2"), LiveTv.search(listOf(a, b, c), " FUTBOL ", now) { guide[it.id].orEmpty() }.map { it.id })
        // A programme that has finished doesn't count.
        assertTrue(LiveTv.search(listOf(b), "tonight", now + 20) { guide[it.id].orEmpty() }.isEmpty())
        assertTrue(LiveTv.search(listOf(a, b, c), "  ", now) { emptyList() }.isEmpty())
    }

    @Test
    fun adultGroupsAreLockedOnlyWhenAskedAndOneCanBeLetThrough() {
        listOf("XXX Adults", "Adult", "FOR ADULTS", "Porn HD", "Erotica", "18+ Movies", "+18").forEach { assertTrue(it, LiveTv.looksAdult(it)) }
        listOf("Sports", "Essex Radio", "Kids", "Movies 1080p", "UK | News").forEach { assertFalse(it, LiveTv.looksAdult(it)) }

        val xxx = LiveTv.Category("9", "XXX Adults")
        val kids = LiveTv.Category("3", "Kids")
        val lu = LiveTv.Lineup(listOf(xxx, kids), emptyList(), 0)
        assertTrue("off until turned on", LiveTv.lockedGroups(context, lu).isEmpty())
        LiveTv.setLockAdult(context, true)
        assertEquals(setOf("9"), LiveTv.lockedGroups(context, lu))
        LiveTv.setGroupLocked(context, kids, true)
        assertEquals(setOf("9", "3"), LiveTv.lockedGroups(context, lu))
        // Unlocking a group the adult rule matches keeps it unlocked.
        LiveTv.setGroupLocked(context, xxx, false)
        assertEquals(setOf("3"), LiveTv.lockedGroups(context, lu))
        LiveTv.setGroupLocked(context, xxx, true)
        assertEquals(setOf("9", "3"), LiveTv.lockedGroups(context, lu))
    }

    @Test
    fun aChannelIsLockedWithItsGroup() {
        // Home's score cards and Live TV cards ask isLocked before playing, as the guide does.
        val news = LiveTv.Category("1", "News")
        val sport = LiveTv.Category("2", "Sport")
        val bbc = LiveTv.Channel("101", 1, "BBC News", "1", "", "", "http://h/101.ts")
        val sky = LiveTv.Channel("202", 2, "Sky Sports", "2", "", "", "http://h/202.ts")
        val lu = LiveTv.Lineup(listOf(news, sport), listOf(bbc, sky), 0)
        assertFalse(LiveTv.isLocked(context, lu, sky))
        LiveTv.setGroupLocked(context, sport, true)
        assertTrue(LiveTv.isLocked(context, lu, sky))
        assertFalse(LiveTv.isLocked(context, lu, bbc))
        LiveTv.setGroupLocked(context, sport, false)
        assertFalse(LiveTv.isLocked(context, lu, sky))
    }

    @Test
    fun remindersAreTimedSaidOnceAndDroppedWhenTooLate() {
        val now = System.currentTimeMillis()
        val ch = LiveTv.Channel("101", 1, "BBC One", "1", "", "", "http://h/live/u/p/101.ts")
        val later = LiveTv.Programme(now + 2 * hour, now + 3 * hour, "Quiz Night", "")
        assertTrue(LiveReminders.toggle(context, ch, later))
        assertTrue(LiveReminders.has(context, "101", later.start))
        val alarm = shadowOf(context.getSystemService(AlarmManager::class.java)).nextScheduledAlarm
        assertNotNull("an alarm stands behind the timer", alarm)
        assertEquals(later.start - LiveReminders.LEAD_MS, alarm!!.triggerAtTime)
        assertFalse(LiveReminders.toggle(context, ch, later))
        assertNull("nothing left to time", shadowOf(context.getSystemService(AlarmManager::class.java)).nextScheduledAlarm)

        // Due: said as a toast when Home isn't in front, then gone.
        val soon = LiveTv.Programme(now + 30_000L, now + hour, "Evening News", "")
        LiveReminders.toggle(context, ch, soon)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(context.getString(R.string.live_reminder_now, "Evening News", "BBC One"), ShadowToast.getTextOfLatestToast())
        assertTrue(LiveReminders.all(context).isEmpty())

        // Home in front says it itself.
        val said = ArrayList<String>()
        LiveReminders.onDue = { said += it.title; true }
        LiveReminders.toggle(context, ch, soon.copy(title = "Match"))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("Match"), said)

        val r = { start: Long -> LiveReminders.Reminder("1", "X", start, "t") }
        val (say, keep) = LiveReminders.split(listOf(r(now - 20 * 60_000L), r(now + 30_000L), r(now + hour)), now)
        assertEquals("one too late is dropped unsaid", listOf(now + 30_000L), say.map { it.start })
        assertEquals(listOf(now + hour), keep.map { it.start })
    }

    @Test
    fun onTvNowLeavesOutWhatTheTvsParentalControlsBlock() {
        val blocksMa: (TvContentRating) -> Boolean = { it.mainRating == "US_TV_MA" }
        assertFalse("controls off", TvGuide.blocked("com.android.tv/US_TV/US_TV_MA", false, blocksMa))
        assertTrue(TvGuide.blocked("com.android.tv/US_TV/US_TV_MA", true, blocksMa))
        assertFalse(TvGuide.blocked("com.android.tv/US_TV/US_TV_G", true, blocksMa))
        assertTrue("any of several", TvGuide.blocked("com.android.tv/US_TV/US_TV_G, com.android.tv/US_TV/US_TV_MA", true, blocksMa))
        assertTrue("unreadable is not safe", TvGuide.blocked("garbage", true, blocksMa))
        assertFalse("unrated", TvGuide.blocked(null, true, blocksMa))
    }

    // ------------------------------------------------------------ the guide

    /**
     * A provider with BBC One (7 days of catch-up; a past, a current and a later programme),
     * Fútbol Plus, and Night Show in an adult group.
     */
    private fun provider(lockAdult: Boolean = true) {
        LiveTv.saveSource(context, LiveTv.Source(kind = LiveTv.Kind.M3U, playlist = "http://example.invalid/list.m3u"))
        val now = System.currentTimeMillis()
        val dir = File(context.filesDir, "live").apply { mkdirs() }
        File(dir, "lineup.json").writeText("""{"at":$now,"cats":[["1","Sports"],["9","XXX Adults"]],"chs":[
            ["101",1,"BBC One","1","","","http://h/live/u/p/101.ts",7],
            ["102",2,"Fútbol Plus","1","","","http://h/live/u/p/102.ts",0],
            ["201",3,"Night Show","9","","","http://h/live/u/p/201.ts",0]]}""")
        File(dir, "guide.tsv").writeText(listOf(
            listOf("101", now - 3 * hour, now - 2 * hour, "Old Film", "Black and white"),
            listOf("101", now - hour / 2, now + hour / 2, "Evening News", "Headlines"),
            listOf("101", now + hour / 2, now + 3 * hour / 2, "Quiz Night", "Questions"),
            listOf("102", now - hour / 2, now + hour / 2, "Match Day", ""),
        ).joinToString("\n") { it.joinToString("\t") })
        LiveTv.setLockAdult(context, lockAdult)
        assertNotNull(LiveTv.lineup(context))
    }

    private fun guide(block: (LauncherActivity, LiveGuide) -> Unit) {
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                activity.openLiveGuide()
                HomeHarness.settle()
                val g = HomeHarness.descendants(activity.window.decorView).filterIsInstance<LiveGuide>().single()
                assertTrue(g.isOpen)
                block(activity, g)
            }
        }
    }

    private fun shown(v: View) = HomeHarness.descendants(v).filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }.toList()

    private fun playedUrl(activity: LauncherActivity): String? {
        val started = shadowOf(activity).nextStartedActivity ?: return null
        val inner = if (started.action == Intent.ACTION_CHOOSER) started.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else started
        return inner?.dataString
    }

    /** Types [text] into the open dialog and presses OK. */
    private fun answer(text: String) {
        HomeHarness.idle()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("a dialog asks", dialog)
        HomeHarness.descendants(dialog.window!!.decorView).filterIsInstance<EditText>().first().setText(text)
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        HomeHarness.settle()
    }

    @Test
    fun rightListsProgrammesEarlierOnesPlayFromTheStartLaterOnesSetReminders() {
        provider()
        guide { activity, g ->
            HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_RIGHT)
            HomeHarness.render(activity, "live-programmes")
            val texts = shown(g)
            assertTrue(texts.toString(), texts.containsAll(listOf("Old Film", "Evening News", "Quiz Night", context.getString(R.string.live_catchup), context.getString(R.string.live_on_now))))
            assertFalse("the categories make room", texts.contains(context.getString(R.string.live_all)))
            assertTrue("on now is chosen first, and says OK starts it over", texts.any { it.endsWith(context.getString(R.string.live_act_restart)) })

            HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_UP)
            assertTrue(shown(g).any { it.endsWith(context.getString(R.string.live_act_watch)) })
            HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
            val url = playedUrl(activity)
            assertTrue(url, url!!.startsWith("http://h/timeshift/u/p/60/") && url.endsWith("/101.ts"))

            HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
            HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
            HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
            assertEquals(1, LiveReminders.all(context).size)
            assertEquals("Quiz Night", LiveReminders.all(context).single().title)
            assertTrue(shown(g).contains(context.getString(R.string.live_reminder_on)))
            HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
            assertTrue("OK again clears it", LiveReminders.all(context).isEmpty())

            HomeHarness.press(activity, KeyEvent.KEYCODE_BACK)
            assertTrue("back to the channels, categories again", shown(g).contains(context.getString(R.string.live_all)))
        }
    }

    @Test
    fun lastChannelAndZeroGoBackToTheChannelBefore() {
        provider()
        guide { activity, _ ->
            HomeHarness.press(activity, KeyEvent.KEYCODE_LAST_CHANNEL)
            assertNull("nothing watched yet", playedUrl(activity))
            HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
            assertEquals("http://h/live/u/p/101.ts", playedUrl(activity))
            HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
            HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
            assertEquals("http://h/live/u/p/102.ts", playedUrl(activity))

            HomeHarness.press(activity, KeyEvent.KEYCODE_LAST_CHANNEL)
            assertEquals("http://h/live/u/p/101.ts", playedUrl(activity))
            HomeHarness.press(activity, KeyEvent.KEYCODE_0)
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1500))
            assertEquals("0 on its own swaps back", "http://h/live/u/p/102.ts", playedUrl(activity))
        }
    }

    @Test
    fun searchFindsChannelsAndProgrammes() {
        provider()
        guide { activity, g ->
            HomeHarness.press(activity, KeyEvent.KEYCODE_SEARCH)
            answer("futbol")
            assertTrue(shown(g).contains(context.getString(R.string.live_search_for, "futbol")))
            assertTrue(shown(g).contains("Fútbol Plus"))
            assertFalse(shown(g).contains("BBC One"))

            HomeHarness.press(activity, KeyEvent.KEYCODE_SEARCH)
            answer("quiz")
            assertTrue("found by a later programme", shown(g).contains("BBC One"))
            assertFalse(shown(g).contains("Fútbol Plus"))

            HomeHarness.press(activity, KeyEvent.KEYCODE_SEARCH)
            answer("night")
            assertFalse("a locked group's channel isn't found", shown(g).contains("Night Show"))
        }
    }

    @Test
    fun lockedGroupsAreHiddenWithoutAPinAndOpenWithOne() {
        provider()
        guide { activity, g ->
            assertFalse(shown(g).contains("XXX Adults"))
            assertTrue(shown(g).contains("Sports"))
            HomeHarness.press(activity, KeyEvent.KEYCODE_BACK)
            HomeHarness.press(activity, KeyEvent.KEYCODE_BACK)
            assertFalse(g.isOpen)
        }
        AppLock.setPin(context, "2468")
        guide { activity, g ->
            HomeHarness.render(activity, "live-locked-groups")
            val texts = shown(g)
            assertTrue(texts.contains("XXX Adults"))
            assertTrue("marked as needing the PIN", texts.contains(context.getString(R.string.live_locked_mark)))
            assertFalse(texts.contains("Night Show"))
            // To the categories, down to the locked group: its channels stay hidden until the PIN.
            HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_LEFT)
            repeat(3) { HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_DOWN) }
            assertFalse(shown(g).contains("Night Show"))
            HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
            answer("2468")
            assertTrue(shown(g).contains("Night Show"))
        }
    }

    @Test
    fun homeRowsLeaveOutLockedGroups() {
        provider()
        LiveTv.setHomeRows(context, listOf("9", "1"))
        val rows = LiveTv.homeChannels(context)
        assertEquals(listOf(context.getString(R.string.live_row_name, "Sports")), rows.map { it.name })
    }
}
