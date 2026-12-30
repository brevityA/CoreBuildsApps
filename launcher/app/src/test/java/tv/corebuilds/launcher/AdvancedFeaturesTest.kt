package tv.corebuilds.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 0.7.0: per-app and double-press remote mappings, Continue watching filters, stats parsing. */
class AdvancedFeaturesTest {

    private val netflix = "com.netflix.ninja"

    @Test fun oldThreeFieldLinesStillParse() {
        val m = KeyRemap.parseLine("183\tSHORT\tqs")!!
        assertEquals(KeyMapping(183, Press.SHORT, KeyAction.QuickSettings, null), m)
        assertEquals("183\tSHORT\tqs", KeyRemap.line(m))
    }

    @Test fun appScopedLinesRoundTrip() {
        val m = KeyMapping(183, Press.DOUBLE, KeyAction.OpenApp("org.jellyfin.androidtv"), netflix)
        assertEquals(m, KeyRemap.parseLine(KeyRemap.line(m)))
        assertNull(KeyRemap.parseLine("183\tTRIPLE\tqs"))
        assertNull(KeyRemap.parseLine("x\tSHORT\tqs"))
    }

    @Test fun anAppsOwnMappingWinsThenEverywhereApplies() {
        val all = listOf(
            KeyMapping(183, Press.SHORT, KeyAction.QuickSettings),
            KeyMapping(183, Press.SHORT, KeyAction.PlayPause, netflix),
            KeyMapping(183, Press.LONG, KeyAction.Mute),
        )
        assertEquals(KeyAction.PlayPause, KeyRemap.pick(all, 183, Press.SHORT, netflix))
        assertEquals(KeyAction.QuickSettings, KeyRemap.pick(all, 183, Press.SHORT, "other.app"))
        assertEquals(KeyAction.QuickSettings, KeyRemap.pick(all, 183, Press.SHORT, null))
        // Netflix has no hold of its own: the everywhere one applies.
        assertEquals(KeyAction.Mute, KeyRemap.pick(all, 183, Press.LONG, netflix))
        // The settings pages read one scope only.
        assertNull(KeyRemap.pick(all, 183, Press.LONG, netflix, exact = true))
        assertEquals(KeyAction.QuickSettings, KeyRemap.pick(all, 183, Press.SHORT, null, exact = true))
        assertNull(KeyRemap.pick(all, 183, Press.DOUBLE, null))
    }

    private fun show(id: Long, engaged: Long, started: Boolean = true) =
        WatchItem(id, "Show $id", null, null, null, 0, 0, "pkg", null, null, engagedMs = engaged, started = started)

    @Test fun ageAndStartedFiltersKeepTheRightShows() {
        val day = 86_400_000L
        val now = 100 * day
        val items = listOf(show(1, now - 2 * day), show(2, now - 20 * day), show(3, now - 60 * day), show(4, 0), show(5, now - day, started = false))
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), WatchInfo().keep(items, now).map { it.id })
        assertEquals(listOf(1L, 4L, 5L), WatchInfo(age = WatchAge.WEEK).keep(items, now).map { it.id })
        assertEquals(listOf(1L, 2L, 4L, 5L), WatchInfo(age = WatchAge.MONTH).keep(items, now).map { it.id })
        assertEquals(listOf(1L, 2L, 3L, 4L), WatchInfo(startedOnly = true).keep(items, now).map { it.id })
    }

    @Test fun watchInfoStoresTheNewFieldsAndReadsOldValues() {
        val w = WatchInfo(age = WatchAge.QUARTER, startedOnly = true, hero = false, honeycomb = false)
        assertEquals(w, WatchInfo.parse(w.stored()))
        val old = WatchInfo.parse("CARD,true,true,true,true,false,THEME,true")
        assertEquals(WatchAge.ANY, old.age)
        assertEquals(false, old.startedOnly)
        assertEquals("an update changes no one's Home", true, old.honeycomb)
        assertEquals(WatchLayout.CARD, old.layout)
    }

    @Test fun thermalReadingsInEitherUnit() {
        assertEquals(52f, DeviceStats.celsius(52000), 0.01f)
        assertEquals(52f, DeviceStats.celsius(52), 0.01f)
        assertEquals("3.4 Mb/s", DeviceStats.rate(3400))
        assertEquals("820 kb/s", DeviceStats.rate(820))
        assertEquals("999.9 Mb/s", DeviceStats.rate(999_900))
        assertEquals("1.25 Gb/s", DeviceStats.rate(1_250_000))
        assertEquals(1700, DeviceStats.fastestMhz(listOf(1_200_000, 1_700_000)))
        assertNull(DeviceStats.fastestMhz(listOf(1, 1, 0)))
    }
}
