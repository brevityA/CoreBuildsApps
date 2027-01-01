package tv.corebuilds.launcher

import android.app.AlertDialog
import android.content.Context
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.time.LocalDateTime
import java.time.ZoneId

/** A day's TV time and a bedtime: the rules, the count, the lock and the ways round it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
class KidsLimitsTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val zone = ZoneId.of("Europe/Paris")
    private val MIN = 60_000L

    @Before fun fresh() { HomeHarness.prepareTv(); AppLock.clear(app); KidsLimits.forgetForTest() }

    private fun at(text: String, z: ZoneId = zone) = LocalDateTime.parse(text).atZone(z).toInstant().toEpochMilli()
    private fun state(rule: KidsLimits.Rule, used: Long, now: String, open: Long = 0L) = KidsLimits.state(rule, KidsLimits.Day(0, used * MIN, open), at(now), zone)

    @Test
    fun theDaysTimeRunsOutAndComesBackAtMidnight() {
        val rule = KidsLimits.Rule(minutes = 60)
        assertEquals(KidsLimits.State(15 * MIN), state(rule, 45, "2027-01-10T16:00"))
        assertEquals(KidsLimits.State(0, KidsLimits.Why.LIMIT, at("2027-01-11T00:00")), state(rule, 60, "2027-01-10T16:00"))
        assertEquals("no limit, nothing to say", KidsLimits.State(), state(KidsLimits.Rule(), 600, "2027-01-10T16:00"))
    }

    @Test
    fun bedtimeRunsOverMidnight() {
        val rule = KidsLimits.Rule(bedtime = true, from = 20, to = 7)
        assertEquals(30 * MIN, state(rule, 0, "2027-01-10T19:30").leftMs)
        for (now in listOf("2027-01-10T20:00", "2027-01-10T23:59", "2027-01-11T00:00", "2027-01-11T06:59"))
            assertEquals(now, KidsLimits.State(0, KidsLimits.Why.BEDTIME, at("2027-01-11T07:00")), state(rule, 0, now))
        assertNull(state(rule, 0, "2027-01-11T07:00").why)
        // Within one day too, and the same hour twice is no bedtime.
        assertEquals(at("2027-01-10T15:00"), state(KidsLimits.Rule(bedtime = true, from = 13, to = 15), 0, "2027-01-10T14:00").again)
        assertEquals(KidsLimits.State(), state(KidsLimits.Rule(bedtime = true, from = 8, to = 8), 0, "2027-01-10T08:00"))
        // The night the clocks go forward.
        assertEquals(at("2027-03-28T07:00"), state(rule, 0, "2027-03-27T21:00").again)
    }

    @Test
    fun bothTogetherSayWhenTvTimeReallyStartsAgain() {
        val rule = KidsLimits.Rule(60, true, 20, 7)
        assertEquals("the nearer one counts", 10 * MIN, state(rule, 20, "2027-01-10T19:50").leftMs)
        // Used up in the afternoon: midnight is still bedtime.
        assertEquals(KidsLimits.State(0, KidsLimits.Why.LIMIT, at("2027-01-11T07:00")), state(rule, 60, "2027-01-10T16:00"))
        // Used up, in a nap that ends before the day does.
        assertEquals(at("2027-01-11T00:00"), state(KidsLimits.Rule(60, true, 13, 15), 60, "2027-01-10T14:00").again)
    }

    @Test
    fun aParentsTimeIsOverEverythingAndThenEnds() {
        val rule = KidsLimits.Rule(60, true, 20, 7)
        val until = at("2027-01-10T21:30")
        assertEquals(KidsLimits.State(15 * MIN), state(rule, 90, "2027-01-10T21:15", until))
        assertEquals(KidsLimits.Why.BEDTIME, state(rule, 90, "2027-01-10T21:30", until).why)
    }

    @Test
    fun aClockSetBackDoesNotStartTheDayAgain() {
        val used = KidsLimits.Day(100, 50 * MIN, 0)
        assertEquals(used, used.at(100))
        assertEquals(used, used.at(99))
        assertEquals(0L, used.at(101).usedMs)
        // Counted under a clock that was far ahead: put right, it must not stand still for weeks.
        assertEquals(KidsLimits.Day(60, 0, 0), used.at(60))
    }

    @Test
    fun eachWarningIsSaidOnce() {
        assertEquals(KidsLimits.WARN_MS, KidsLimits.warning(Long.MAX_VALUE, 4 * MIN))
        assertEquals(KidsLimits.WARN_MS, KidsLimits.warning(5 * MIN + 1, 5 * MIN))
        assertEquals(0L, KidsLimits.warning(5 * MIN, 4 * MIN))
        assertEquals(KidsLimits.LAST_MS, KidsLimits.warning(90_000, MIN))
        assertEquals(0L, KidsLimits.warning(MIN, 30_000))
        assertEquals(0L, KidsLimits.warning(MIN, 0))
    }

    private fun pinAnd(rule: KidsLimits.Rule) { AppLock.setPin(app, "1234"); KidsLimits.setRule(app, KidsLimits.who(app), rule) }

    @Test
    fun onlyTimeWatchedIsCounted() {
        pinAnd(KidsLimits.Rule(minutes = 30))
        // Two days on, at noon: clear of today's own looks.
        val t = LocalDateTime.now().plusDays(2).withHour(12).withMinute(0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        KidsLimits.tick(app, t)
        for (i in 1..10) KidsLimits.tick(app, t + i * 30_000L)
        assertEquals(5 * MIN, KidsLimits.usedMs(app, KidsLimits.who(app), t + 5 * MIN))
        // Two askers at once do not count twice.
        KidsLimits.tick(app, t + 5 * MIN)
        assertEquals(5 * MIN, KidsLimits.usedMs(app, KidsLimits.who(app), t + 5 * MIN))
        // Asleep for an hour, or Core was away: not watched.
        KidsLimits.tick(app, t + 65 * MIN)
        assertEquals(5 * MIN, KidsLimits.usedMs(app, KidsLimits.who(app), t + 65 * MIN))
        // Core's process came back: the count goes on from what was kept.
        KidsLimits.forgetForTest()
        KidsLimits.tick(app, t + 66 * MIN)
        assertEquals(6 * MIN, KidsLimits.usedMs(app, KidsLimits.who(app), t + 66 * MIN))
        // The screen is off.
        org.robolectric.Shadows.shadowOf(app.getSystemService(android.os.PowerManager::class.java)).turnScreenOn(false)
        KidsLimits.tick(app, t + 67 * MIN)
        assertEquals(6 * MIN, KidsLimits.usedMs(app, KidsLimits.who(app), t + 67 * MIN))
    }

    @Test
    fun noPinNoLimit() {
        pinAnd(KidsLimits.Rule(bedtime = true, from = 0, to = 23))
        val bridge = app.getSharedPreferences(Bridge.PREFS, Context.MODE_PRIVATE)
        assertTrue(bridge.getBoolean(KidsLimits.KEY_ON, false))
        assertTrue(KeysPark.Job.KIDS in KeysPark.jobs(app))
        AppLock.clear(app); KidsLimits.start(app)
        assertEquals(KidsLimits.State(), KidsLimits.now(app))
        assertFalse(bridge.getBoolean(KidsLimits.KEY_ON, false))
    }

    @Test
    fun aProfileKeepsItsLimitsWhateverHappensToTheOthers() {
        pinAnd(KidsLimits.Rule(minutes = 45))
        val first = Profiles.ensureFirst(app, "Ana")
        assertEquals("the TV's limit goes on in the first profile", 45, KidsLimits.rule(app).minutes)
        val other = Profiles.add(app, "Ben", true, "Ana")!!
        KidsLimits.setRule(app, first.id, KidsLimits.Rule(minutes = 60))
        KidsLimits.setRule(app, other.id, KidsLimits.Rule())
        assertFalse("its own 'none' is not the TV's 45", KidsLimits.rule(app, other.id).on)
        assertTrue(Profiles.remove(app, other.id))
        assertEquals("one profile left: still its own", 60, KidsLimits.rule(app).minutes)
    }

    private fun home(body: (LauncherActivity) -> Unit): Unit = ActivityScenario.launch(LauncherActivity::class.java).use { s ->
        s.onActivity { a -> HomeHarness.waitForApps(a); HomeHarness.settle(); body(a); a.hideKidsLock() }
    }

    private fun press(d: android.app.Dialog, text: String) =
        HomeHarness.descendants(d.window!!.decorView).filterIsInstance<TextView>().first { it.text.toString() == text && it.isClickable }.performClick()

    private fun typePin(pin: String) {
        HomeHarness.settle()
        val d = ShadowDialog.getLatestDialog() as AlertDialog
        HomeHarness.descendants(d.window!!.decorView).filterIsInstance<android.widget.EditText>().first().setText(pin)
        d.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        HomeHarness.settle()
    }

    private val closed = KidsLimits.Rule(bedtime = true, from = LocalDateTime.now().hour, to = (LocalDateTime.now().hour + 2) % 24)

    @Test
    fun homeIsLockedUntilThePinGivesTime() = home { a ->
        pinAnd(closed); HomeHarness.settle()
        val lock = a.kidsLock!!
        assertTrue(lock.isShowing)
        // Back does not take it away.
        @Suppress("DEPRECATION") lock.onBackPressed()
        assertTrue(lock.isShowing)
        press(lock, a.getString(R.string.kids_more, kidsTime(15)))
        typePin("9999")
        assertTrue("a wrong PIN changes nothing", a.kidsLock!!.isShowing)
        assertNotNull(KidsLimits.now(app).why)
        ShadowDialog.getLatestDialog().dismiss()
        press(a.kidsLock!!, a.getString(R.string.kids_more, kidsTime(15)))
        typePin("1234")
        assertNull(a.kidsLock)
        assertTrue(KidsLimits.now(app).leftMs!! in 14 * MIN..15 * MIN)
    }

    @Test
    fun theRestOfTheBedtimeAndTheWayToTheSettings() = home { a ->
        pinAnd(closed); HomeHarness.settle()
        press(a.kidsLock!!, a.getString(R.string.kids_settings)); typePin("1234")
        assertNull("open to change the limits", a.kidsLock)
        assertNotNull("but no time was given", KidsLimits.now(app).why)
        KidsLimits.start(app); HomeHarness.settle()
        assertNull("nor locked again under the parent's hands", a.kidsLock)
        AppLock.unlocked = false
        KidsLimits.start(app); HomeHarness.settle()
        press(a.kidsLock!!, a.getString(R.string.kids_rest)); typePin("1234")
        assertNull(a.kidsLock)
        assertNull(KidsLimits.now(app).why)
    }

    @Test
    fun leavingALimitedProfileAsksForThePin() = home { a ->
        Profiles.ensureFirst(app, "Ana")
        val other = Profiles.add(app, "Ben", true, "Ana")!!
        pinAnd(KidsLimits.Rule(minutes = 300))
        val before = ShadowDialog.getShownDialogs().size
        a.switchProfile(other)
        assertEquals("Ana", Profiles.active(app)!!.name)
        assertEquals(before + 1, ShadowDialog.getShownDialogs().size)
        typePin("1234")
        assertEquals("Ben", Profiles.active(app)!!.name)
    }

    @Test
    fun theFirstLimitAsksForAPin() = home { a ->
        val before = ShadowDialog.getShownDialogs().size
        a.kidsPage().items.first { it.title == a.getString(R.string.kids_bed) }.onSelect()
        HomeHarness.settle()
        assertEquals(before + 1, ShadowDialog.getShownDialogs().size)
        assertFalse("nothing is set until there is one", KidsLimits.rule(app).on)
    }
}
