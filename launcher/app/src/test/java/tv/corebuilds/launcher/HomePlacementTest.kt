package tv.corebuilds.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HomePlacementTest {
    @Test
    fun spotsRoundTripAndDropBrokenEntries() {
        val spots = mapOf(WidgetKind.CLOCK to WidgetSpot(120, 80, 130), WidgetKind.RADIO to WidgetSpot(600, 700))
        assertEquals(spots, Placement.parseSpots(Placement.storeSpots(spots)))
        assertEquals(mapOf(WidgetKind.STATS to WidgetSpot(1000, 0, 180)), Placement.parseSpots("STATS:2000:-5:999,GONE:1:1:100,CLOCK:x:1:100,UP_NEXT:1"))
        assertEquals(emptyMap<WidgetKind, WidgetSpot>(), Placement.parseSpots(null))
    }

    @Test
    fun nudgeAndResizeKeepTheWidgetOnScreen() {
        // 960×540 dp: a 260 dp widget may start no further right than 729 thousandths.
        val edge = Placement.nudge(WidgetSpot(720, 0), 1, -1, 960, 540)
        assertEquals(729, edge.x)
        assertEquals(0, edge.y)
        assertEquals(WidgetSpot(520, 520, 100), Placement.nudge(WidgetSpot(500, 500), 1, 1, 960, 540))
        assertEquals(560, Placement.nudge(WidgetSpot(500, 500), 1, 0, 960, 540, fast = true).x)
        assertEquals(WidgetSpot.MAX_SCALE, Placement.resize(WidgetSpot(0, 0, 175), 1, 960, 540).scale)
        assertEquals(WidgetSpot.MIN_SCALE, Placement.resize(WidgetSpot(0, 0, 70), -1, 960, 540).scale)
        // Growing at the right edge pulls it back in.
        val grown = Placement.resize(WidgetSpot(729, 0, 100), 4, 960, 540)
        assertTrue(grown.x + 260 * 140 / 100 * 1000 / 960 <= 1000)
    }

    @Test
    fun defaultSpotsLineUpFromTheRightAndWrap() {
        val a = Placement.defaultSpot(0, 960, 540)
        val b = Placement.defaultSpot(1, 960, 540)
        val d = Placement.defaultSpot(3, 960, 540)
        assertTrue(b.x < a.x)
        assertEquals(a.y, b.y)
        assertTrue(d.y > a.y)
    }

    @Test
    fun anAddedWidgetFindsOpenSpace() {
        val taken = listOf(WidgetSpot(700, 150), WidgetSpot(400, 150))
        val spot = Placement.openSpot(taken, 2, 960, 540)
        val w = (260 * 1000 + 959) / 960
        val h = (140 * 1000 + 539) / 540
        taken.forEach { t -> assertTrue(spot.x >= t.x + w || t.x >= spot.x + w || spot.y >= t.y + h || t.y >= spot.y + h) }
        // A full screen falls back to the plain default.
        val full = (0..4).flatMap { r -> (0..3).map { c -> WidgetSpot(c * 250, r * 200) } }
        assertEquals(Placement.defaultSpot(1, 960, 540), Placement.openSpot(full, 1, 960, 540))
    }

    @Test
    fun topBarWalksSixPlaces() {
        assertEquals(TopBarPlace.TOP_CENTRE, TopBarPlace.TOP_RIGHT.step(-1, 0))
        assertEquals(TopBarPlace.TOP_LEFT, TopBarPlace.TOP_LEFT.step(-1, 0))
        assertEquals(TopBarPlace.BOTTOM_RIGHT, TopBarPlace.TOP_RIGHT.step(0, 1))
        assertEquals(TopBarPlace.TOP_LEFT, TopBarPlace.BOTTOM_LEFT.step(0, -1))
    }

    @Test
    fun gapsRoundTripAndClamp() {
        val gaps = mapOf(RowKind.FAVOURITES to 64, RowKind.CONTINUE to 0)
        assertEquals(mapOf(RowKind.FAVOURITES to 64), Placement.parseGaps(Placement.storeGaps(gaps)))
        assertEquals(mapOf(RowKind.ALL_APPS to Placement.GAP_MAX), Placement.parseGaps("ALL_APPS:9999,NOPE:3,CONTINUE:"))
    }

    @Test
    fun placementSettingsPersist() {
        val ctx = RuntimeEnvironment.getApplication()
        val s = LauncherPreferences.readSettings(ctx).copy(
            widgetPlace = WidgetPlace.FREE, topBarPlace = TopBarPlace.BOTTOM_CENTRE, radioApp = "com.example.music",
            widgetSpots = mapOf(WidgetKind.CLOCK to WidgetSpot(40, 60, 120)), rowGaps = mapOf(RowKind.FAVOURITES to 32))
        LauncherPreferences.saveSettings(ctx, s)
        val back = LauncherPreferences.readSettings(ctx)
        assertEquals(WidgetPlace.FREE, back.widgetPlace)
        assertEquals(TopBarPlace.BOTTOM_CENTRE, back.topBarPlace)
        assertEquals("com.example.music", back.radioApp)
        assertEquals(s.widgetSpots, back.widgetSpots)
        assertEquals(s.rowGaps, back.rowGaps)
    }

    @Test
    fun radioShowsOnlyItsOwnAppsTrack() {
        val ctx = RuntimeEnvironment.getApplication()
        val none = Widgets.radio(ctx, null, null, null, true)
        assertEquals(ctx.getString(R.string.widget_radio_none), none.headline)
        val other = Widgets.radio(ctx, "a.music", "Music", NowPlaying("Song", "Artist", "b.video", true), true)
        assertEquals("Music", other.headline)
        val mine = Widgets.radio(ctx, "a.music", "Music", NowPlaying("Song", "Artist", "a.music", true), true)
        assertEquals("Song", mine.headline)
        assertEquals("Artist", mine.lines.first())
    }
}
