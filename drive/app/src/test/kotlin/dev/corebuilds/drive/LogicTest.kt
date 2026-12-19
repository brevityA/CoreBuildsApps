package dev.corebuilds.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationTest {
    @Test
    fun eachMapsAppGetsItsOwnNavigationLink() {
        val d = "10 Downing St, London"
        assertEquals(NavTarget("google.navigation:q=10%20Downing%20St%2C%20London&mode=d", "com.google.android.apps.maps"), Navigation.to(MapsApp.GOOGLE, d))
        assertEquals(NavTarget("https://waze.com/ul?q=10%20Downing%20St%2C%20London&navigate=yes", "com.waze"), Navigation.to(MapsApp.WAZE, d))
        assertEquals(NavTarget("geo:0,0?q=10%20Downing%20St%2C%20London", "net.osmand.plus"), Navigation.to(MapsApp.OSMAND_PLUS, d))
        assertEquals(NavTarget("geo:0,0?q=10%20Downing%20St%2C%20London", null), Navigation.to(MapsApp.ANY, d))
    }

    @Test
    fun coordinatesAndSymbolsAreEncoded() {
        assertEquals("google.navigation:q=-33.86%2C151.21&mode=d", Navigation.to(MapsApp.GOOGLE, " -33.86,151.21 ").uri)
        assertEquals("geo:0,0?q=Caf%C3%A9%20%26%20Bar%20%231", Navigation.to(MapsApp.ANY, "Café & Bar #1").uri)
    }

    @Test
    fun theChosenAppIsUsedOnlyWhenInstalled() {
        assertEquals(MapsApp.WAZE, Navigation.pick(MapsApp.WAZE, setOf("com.waze", "com.google.android.apps.maps")))
        assertEquals(MapsApp.GOOGLE, Navigation.pick(MapsApp.WAZE, setOf("com.google.android.apps.maps")))
        assertEquals(MapsApp.OSMAND, Navigation.pick(MapsApp.GOOGLE, setOf("net.osmand")))
        assertEquals(MapsApp.ANY, Navigation.pick(MapsApp.GOOGLE, emptySet()))
        assertEquals(MapsApp.GOOGLE, Navigation.pick(MapsApp.ANY, setOf("com.google.android.apps.maps")))
    }
}

class SpeedTest {
    @Test
    fun convertsToTheDriversUnit() {
        assertEquals(100, Speed.value(27.78f, 0, SpeedUnit.KMH))
        assertEquals(62, Speed.value(27.78f, 0, SpeedUnit.MPH))
    }

    @Test
    fun parkedDriftReadsZeroAndOldOrMissingReadsADash() {
        assertEquals(0, Speed.value(0.4f, 0, SpeedUnit.KMH))
        assertEquals(0, Speed.value(-1f, 0, SpeedUnit.KMH))
        assertNull(Speed.value(20f, Speed.STALE_MS + 1, SpeedUnit.KMH))
        assertNull(Speed.value(null, 0, SpeedUnit.KMH))
        assertNull(Speed.value(Float.NaN, 0, SpeedUnit.KMH))
        assertEquals("—", Speed.text(null, 0, SpeedUnit.KMH))
        assertEquals("72", Speed.text(20f, Speed.STALE_MS, SpeedUnit.KMH))
    }
}

class DayNightTest {
    @Test
    fun autoFollowsTheClockAndTheButtonFlips() {
        assertTrue(DayNight.isNight(Shade.AUTO, 6))
        assertFalse(DayNight.isNight(Shade.AUTO, 7))
        assertFalse(DayNight.isNight(Shade.AUTO, 18))
        assertTrue(DayNight.isNight(Shade.AUTO, 19))
        assertTrue(DayNight.isNight(Shade.NIGHT, 12))
        assertFalse(DayNight.isNight(Shade.DAY, 23))
        assertEquals(Shade.NIGHT, DayNight.toggled(Shade.AUTO, 12))
        assertEquals(Shade.DAY, DayNight.toggled(Shade.AUTO, 22))
        assertEquals(Shade.DAY, DayNight.toggled(Shade.NIGHT, 12))
    }
}

class MediaChoiceTest {
    @Test
    fun showsThePlayingSessionElseTheMostRecentButNeverItself() {
        val s = listOf(SessionInfo("com.spotify.music", false), SessionInfo("au.com.shiftyjelly.pocketcasts", true))
        assertEquals(1, MediaChoice.choose(s, "dev.corebuilds.drive"))
        assertEquals(0, MediaChoice.choose(s.map { it.copy(playing = false) }, "dev.corebuilds.drive"))
        assertEquals(1, MediaChoice.choose(listOf(SessionInfo("dev.corebuilds.drive", true), SessionInfo("x", false)), "dev.corebuilds.drive"))
        assertEquals(-1, MediaChoice.choose(emptyList(), "dev.corebuilds.drive"))
    }
}

class CarRulesTest {
    private val car = DriveSettings(carAddress = "AA:BB:CC:DD:EE:FF")

    @Test
    fun opensAndClosesOnlyForTheChosenCarAndOnlyWhenWanted() {
        assertTrue(CarRules.openOnAppeared(car, "aa:bb:cc:dd:ee:ff"))
        assertFalse(CarRules.openOnAppeared(car, "11:22:33:44:55:66"))
        assertFalse(CarRules.openOnAppeared(car, null))
        assertFalse(CarRules.openOnAppeared(car.copy(openWithCar = false), "AA:BB:CC:DD:EE:FF"))
        assertFalse(CarRules.openOnAppeared(DriveSettings(), "AA:BB:CC:DD:EE:FF"))
        assertTrue(CarRules.closeOnGone(car, "AA:BB:CC:DD:EE:FF"))
        assertFalse(CarRules.closeOnGone(car.copy(closeWithCar = false), "AA:BB:CC:DD:EE:FF"))
    }
}

class PrefsTest {
    @Test
    fun favouritesRoundTripInOrderWithoutDuplicatesOrOverflow() {
        val many = (1..10).map { "app.$it" }
        assertEquals(many.take(DriveSettings.MAX_FAVOURITES), DrivePrefs.splitFavourites(DrivePrefs.joinFavourites(many + "app.1")))
        assertEquals(listOf("b", "a"), DrivePrefs.splitFavourites(" b ,a,,b"))
        assertEquals(emptyList<String>(), DrivePrefs.splitFavourites(null))
    }
}
