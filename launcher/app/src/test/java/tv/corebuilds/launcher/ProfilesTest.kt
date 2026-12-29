package tv.corebuilds.launcher

import android.content.Context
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProfilesTest {
    private lateinit var c: Context
    private fun home() = c.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE)

    @Before fun setUp() {
        c = ApplicationProvider.getApplicationContext()
        (SettingsSnapshot.FILES + Profiles.FILE).forEach { c.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
    }

    @Test fun aSnapshotLeavesOutWhatUseChangesAndWritesBackExactly() {
        home().edit().putString("theme", "NIGHT").putStringSet("hidden_packages", setOf("a", "b"))
            .putString("recent_packages", "x,y").putString("date_pattern_en-US", "d MMM").putInt("card_size", 2).commit()
        val snap = SettingsSnapshot.take(c)
        val homeSnap = snap.getValue(LauncherPreferences.FILE)
        assertEquals(setOf("theme", "hidden_packages", "card_size"), homeSnap.keys)

        home().edit().putString("theme", "DAY").putBoolean("show_clock", false).putString("recent_packages", "z").commit()
        SettingsSnapshot.write(c, snap)
        assertEquals("NIGHT", home().getString("theme", null))
        assertFalse(home().contains("show_clock"))
        // Use keys are never put back: what was opened since stays.
        assertEquals("z", home().getString("recent_packages", null))
        assertEquals(snap, SettingsSnapshot.take(c))
    }

    @Test fun jsonKeepsEveryType() {
        val snap = mapOf("f" to mapOf<String, Any>("b" to true, "i" to 3, "l" to 5_000_000_000L, "fl" to 0.5f, "s" to "x", "ss" to setOf("p", "q")))
        assertEquals(snap, SettingsSnapshot.fromJson(SettingsSnapshot.toJson(snap)))
        assertNull(SettingsSnapshot.fromJson("not json"))
    }

    @Test fun theFirstAddKeepsTheCurrentSetUpAsAProfile() {
        assertFalse(Profiles.shown(c))
        home().edit().putString("theme", "NIGHT").commit()
        val sam = Profiles.add(c, "  Sam  ", copyCurrent = false, firstName = "Me")
        assertNotNull(sam)
        val all = Profiles.list(c)
        assertEquals(listOf("Me", "Sam"), all.map { it.name })
        assertEquals("Me", Profiles.active(c)?.name)
        assertTrue(Profiles.shown(c))
        assertEquals(2, all.map { it.colour }.toSet().size)
    }

    @Test fun switchingSwapsEachPersonsSettingsBothWays() {
        home().edit().putString("theme", "NIGHT").putString("recent_packages", "kept").commit()
        c.getSharedPreferences(KeyRemap.FILE, Context.MODE_PRIVATE).edit().putString("lines", "mine").commit()
        val sam = Profiles.add(c, "Sam", copyCurrent = false, firstName = "Me")!!
        val me = Profiles.active(c)!!

        assertTrue(Profiles.switchTo(c, sam.id))
        assertEquals(sam.id, Profiles.active(c)?.id)
        assertFalse(home().contains("theme"))
        assertTrue(c.getSharedPreferences(KeyRemap.FILE, Context.MODE_PRIVATE).all.isEmpty())
        assertEquals("kept", home().getString("recent_packages", null))
        home().edit().putString("theme", "DAY").commit()

        assertTrue(Profiles.switchTo(c, me.id))
        assertEquals("NIGHT", home().getString("theme", null))
        assertEquals("mine", c.getSharedPreferences(KeyRemap.FILE, Context.MODE_PRIVATE).getString("lines", null))
        assertTrue(Profiles.switchTo(c, sam.id))
        assertEquals("DAY", home().getString("theme", null))
        assertFalse(Profiles.switchTo(c, sam.id))
        assertFalse(Profiles.switchTo(c, "nobody"))
    }

    @Test fun aCopyStartsAsTheCurrentSetUp() {
        home().edit().putString("theme", "NIGHT").commit()
        val sam = Profiles.add(c, "Sam", copyCurrent = true, firstName = "Me")!!
        home().edit().putString("theme", "DAY").commit()
        Profiles.switchTo(c, sam.id)
        assertEquals("NIGHT", home().getString("theme", null))
    }

    @Test fun pinTriesWaitAfterFiveWrong() {
        val sam = Profiles.add(c, "Sam", copyCurrent = false, firstName = "Me")!!
        Profiles.setPin(c, sam.id, "4321")
        assertTrue(Profiles.list(c).first { it.id == sam.id }.hasPin)
        // On its own: the salt and the hash are random hex, which now and then has these four digits in it.
        assertFalse(c.getSharedPreferences(Profiles.FILE, Context.MODE_PRIVATE).all.values.any { Regex("(?<![0-9a-f])4321(?![0-9a-f])").containsMatchIn(it.toString()) })
        val t = 1_000_000L
        repeat(5) { assertFalse(Profiles.checkPin(c, sam.id, "0000", t)) }
        assertTrue(Profiles.waitMs(c, sam.id, t) > 0)
        assertFalse(Profiles.checkPin(c, sam.id, "4321", t))
        assertTrue(Profiles.checkPin(c, sam.id, "4321", t + AppLock.COOLDOWN_MS + 1))
        Profiles.setPin(c, sam.id, null)
        assertFalse(Profiles.list(c).first { it.id == sam.id }.hasPin)
    }

    @Test fun theProfileInUseCannotBeDeletedAndTheMostIsSix() {
        val sam = Profiles.add(c, "Sam", copyCurrent = false, firstName = "Me")!!
        assertFalse(Profiles.remove(c, Profiles.active(c)!!.id))
        repeat(Profiles.MAX - 2) { assertNotNull(Profiles.add(c, "P$it", copyCurrent = false, firstName = "Me")) }
        assertNull(Profiles.add(c, "Too many", copyCurrent = false, firstName = "Me"))
        assertTrue(Profiles.remove(c, sam.id))
        assertEquals(Profiles.MAX - 1, Profiles.list(c).size)
    }

    @Test fun profileStateIsNeverPartOfASnapshot() {
        val sam = Profiles.add(c, "Sam", copyCurrent = false, firstName = "Me")!!
        Profiles.checkPin(c, sam.id, "1")
        val snap = SettingsSnapshot.take(c, listOf(Profiles.FILE)).getValue(Profiles.FILE)
        assertFalse(snap.containsKey(Profiles.ACTIVE))
        assertTrue(snap.keys.none { it.startsWith(Profiles.WRONG) || it.startsWith(Profiles.UNTIL) })
    }
}
