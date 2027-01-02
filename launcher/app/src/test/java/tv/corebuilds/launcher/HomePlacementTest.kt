package tv.corebuilds.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertEquals(WidgetSpot(520, 420, 100), Placement.nudge(WidgetSpot(500, 400), 1, 1, 960, 540))
        // The widget zone: no widget's foot below ZONE_BOTTOM, so the rows always have the screen under it.
        val low = Placement.nudge(WidgetSpot(500, 700), 0, 1, 960, 540)
        assertEquals(WidgetSpot.ZONE_BOTTOM - (140 * 1000 + 539) / 540, low.y)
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
    fun savedSpotsSettleIntoTheZoneWithoutOverlap() {
        val w = (260 * 1000 + 959) / 960
        val h = (140 * 1000 + 539) / 540
        // Saved before the zone (too low), and one sitting on another.
        val saved = mapOf(
            WidgetKind.CLOCK to WidgetSpot(100, 200),
            WidgetKind.STATS to WidgetSpot(150, 250),
            WidgetKind.UP_NEXT to WidgetSpot(600, 900),
        )
        val settled = Placement.settle(listOf(WidgetKind.CLOCK, WidgetKind.STATS, WidgetKind.UP_NEXT), saved, 960, 540)
        assertEquals(saved[WidgetKind.CLOCK], settled[WidgetKind.CLOCK])
        settled.values.forEach { assertTrue(it.y + (140 * it.scale / 100 * 1000 + 539) / 540 <= WidgetSpot.ZONE_BOTTOM) }
        val list = settled.values.toList()
        for (i in list.indices) for (j in i + 1 until list.size) {
            val a = list[i]; val b = list[j]
            val aw = w * a.scale / 100; val bw = w * b.scale / 100; val ah = h * a.scale / 100; val bh = h * b.scale / 100
            assertTrue("$a overlaps $b", a.x >= b.x + bw || b.x >= a.x + aw || a.y >= b.y + bh || b.y >= a.y + ah)
        }
        // Already whole: nothing moves.
        assertEquals(settled, Placement.settle(listOf(WidgetKind.CLOCK, WidgetKind.STATS, WidgetKind.UP_NEXT), settled, 960, 540))
    }

    @Test
    fun rowsStartUnderTheLowestWidget() {
        assertEquals(0, Placement.floorDp(emptyList(), 540))
        // 400 thousandths of 540 dp is 216 dp down; 140 dp tall at 100 %.
        assertEquals(216 + 140, Placement.floorDp(listOf(WidgetSpot(0, 100), WidgetSpot(500, 400)), 540))
        assertEquals(54 + 210, Placement.floorDp(listOf(WidgetSpot(0, 100, 150)), 540))
    }

    @Test
    fun widgetStylesRoundTripWithDefaults() {
        assertEquals(WidgetStyle.BARE, WidgetStyle.default(WidgetKind.CLOCK))
        assertEquals(WidgetStyle.GLASS, WidgetStyle.default(WidgetKind.STATS))
        assertEquals(WidgetStyle.CARD, WidgetStyle.default(WidgetKind.RADIO))
        val styles = mapOf(WidgetKind.RADIO to WidgetStyle.BARE, WidgetKind.CLOCK to WidgetStyle.CARD)
        assertEquals(styles, WidgetStyle.parse(WidgetStyle.stored(styles)))
        assertEquals(mapOf(WidgetKind.STATS to WidgetStyle.GLASS), WidgetStyle.parse("STATS:GLASS,GONE:CARD,CLOCK:FOG,"))
        val ctx = RuntimeEnvironment.getApplication()
        LauncherPreferences.saveSettings(ctx, LauncherPreferences.readSettings(ctx).copy(widgetStyles = styles))
        assertEquals(styles, LauncherPreferences.readSettings(ctx).widgetStyles)
    }

    @Test
    fun mediaWidgetsSayWhenTheyPlay() {
        val ctx = RuntimeEnvironment.getApplication()
        assertTrue(Widgets.radio(ctx, "a.music", "Music", NowPlaying("Song", null, "a.music", true), true).playing)
        assertTrue(!Widgets.radio(ctx, "a.music", "Music", NowPlaying("Song", null, "a.music", false), true).playing)
        assertTrue(Widgets.nowPlaying(ctx, NowPlaying("Song", null, "b", true), true) { null }.playing)
        assertTrue(WidgetKind.RADIO.media && WidgetKind.NOW_PLAYING.media && !WidgetKind.CLOCK.media)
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
        // Landing: no space, a little, more than the window holds, and a row taller than the window.
        assertEquals(500, Placement.landing(500, 800, 0, 600))
        assertEquals(400, Placement.landing(500, 800, 100, 600))
        assertEquals(200, Placement.landing(500, 800, 900, 600))
        assertEquals(500, Placement.landing(500, 1400, 100, 600))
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

    @Test
    fun hubIsTheDefaultAndFitsFourWidgetsInOneLine() {
        assertEquals(WidgetPlace.HUB, HomeSettings().widgetPlace)
        // Shapes is the hub's look until the user picks Strip or Masthead.
        assertEquals(HubLook.SHAPES, HomeSettings().hubLook)
        // A 960x540 dp screen (1080p at 320 dpi) with 48 dp sides: four widgets shrink to one line.
        val spots = Placement.hubSpots(4, 960, 540, 89, 48, RowsAlign.LEFT)
        assertEquals(4, spots.size)
        assertTrue(spots.all { it.y == spots[0].y })
        assertTrue(spots.all { it.scale == spots[0].scale && it.scale in WidgetSpot.MIN_SCALE..100 })
        assertEquals(48 * 1000 / 960, spots[0].x)
        // Left to right, none overlapping, the last inside the right margin.
        val w = spots[0].wDp
        spots.zipWithNext().forEach { (a, b) -> assertTrue(b.x * 960 / 1000 >= a.x * 960 / 1000 + w) }
        assertTrue(spots.last().x * 960 / 1000 + w <= 960 - 48)
    }

    @Test
    fun hubFollowsTheRowsAlignmentAndWrapsOnlyPastTheSmallestSize() {
        val one = Placement.hubSpots(1, 960, 540, 89, 48, RowsAlign.LEFT).single()
        assertEquals(100, one.scale)
        val right = Placement.hubSpots(2, 960, 540, 89, 48, RowsAlign.RIGHT)
        val w = right[1].wDp
        assertTrue(960 - 48 - (right[1].x * 960 / 1000 + w) in 0..2)
        val centre = Placement.hubSpots(2, 960, 540, 89, 48, RowsAlign.CENTRE)
        val left = centre[0].x * 960 / 1000
        val rightGap = 960 - (centre[1].x * 960 / 1000 + w)
        assertTrue(kotlin.math.abs(left - rightGap) <= 2)
        // Six can't fit one line at the smallest size: they wrap.
        val six = Placement.hubSpots(6, 960, 540, 89, 48, RowsAlign.LEFT)
        assertEquals(WidgetSpot.MIN_SCALE, six[0].scale)
        assertEquals(2, six.map { it.y }.distinct().size)
        assertTrue(Placement.hubSpots(0, 960, 540, 89, 48, RowsAlign.LEFT).isEmpty())
    }

    /** Five widgets once wrapped, and the row in focus was a strip at the foot of the screen. */
    @Test
    fun everyHubLeavesTheRowsRoomForACard() {
        for (count in 1..WidgetKind.MAX) for (align in RowsAlign.entries) {
            val spots = Placement.hubSpots(count, 960, 540, 89, 48, align)
            val h = Placement.hubHeight(spots)
            assertTrue("$count inside the margins", spots.all { it.x * 960 / 1000 >= 47 && it.x * 960 / 1000 + it.wDp <= 960 - 47 })
            // No empty end, and no line with one lonely widget: every line of three or more widgets' Home reaches both margins.
            if (count >= 3) spots.groupBy { it.y }.values.forEach { line ->
                assertTrue("$count: a line of ${line.size} ends at ${line.last().x * 960 / 1000 + line.last().wDp}", line.last().x * 960 / 1000 + line.last().wDp >= 960 - 48 - 2)
                assertTrue(line.first().x * 960 / 1000 <= 48)
            }
            val lines = spots.groupBy { it.y }.values.map { it.size }
            assertTrue("$count splits as $lines", lines.max() - lines.min() <= 1)
            spots.zipWithNext().filter { (a, b) -> a.y == b.y }.forEach { (a, b) -> assertTrue(b.x * 960 / 1000 >= a.x * 960 / 1000 + a.wDp) }
            spots.zipWithNext().filter { (a, b) -> a.y != b.y }.forEach { (a, b) -> assertTrue(b.y * 540 / 1000 >= a.y * 540 / 1000 + h) }
            val rowsTop = spots.maxOf { it.y * 540 / 1000 } + h + LauncherActivity.HUB_LINE_CLEAR_DP + LauncherActivity.HUB_INFO_DP + 8
            // The fade band, the row's title and a Standard card (88 dp) with its lift.
            assertTrue("$count widgets: rows start at $rowsTop", 540 - rowsTop >= LauncherActivity.FADE_DP + 14 + 12 + 88)
        }
        assertEquals(1, Placement.hubSpots(5, 960, 540, 89, 48, RowsAlign.LEFT).map { it.y }.distinct().size)
    }

    @Test
    fun upNextReadsOverTheBrightestAndDarkestPoster() {
        fun over(top: Int, under: Int): Int {
            val a = top ushr 24 and 0xFF
            fun c(shift: Int) = ((top shr shift and 0xFF) * a + (under shr shift and 0xFF) * (255 - a)) / 255 shl shift
            return c(16) or c(8) or c(0) or (0xFF shl 24)
        }
        fun lum(c: Int): Double {
            fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
            return 0.2126 * ch(c shr 16 and 0xFF) + 0.7152 * ch(c shr 8 and 0xFF) + 0.0722 * ch(c and 0xFF)
        }
        fun contrast(a: Int, b: Int): Double { val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }
        // The dark look's second text on a white poster, and the light look's on a black one.
        for ((ground, text, art) in listOf(Triple(0xFF0A0D10.toInt(), 0xFFAAB4C0.toInt(), 0xFFFFFFFF.toInt()), Triple(0xFFEEF3F7.toInt(), 0xFF4A5563.toInt(), 0xFF000000.toInt())))
            WidgetCard.posterScrim(ground).forEach { stop ->
                val c = contrast(text, over(stop, art))
                assertTrue("contrast $c", c >= 4.5)
            }
        // White badges behind dark cards' words: their second text at 7:1, not just enough.
        WidgetCard.posterScrim(0xFF0A0D10.toInt(), pale = true).forEach { stop ->
            val c = contrast(0xFFAAB4C0.toInt(), over(stop, 0xFFFFFFFF.toInt()))
            assertTrue("pale contrast $c", c >= 7.0)
        }
    }

    @Test
    fun aPalePictureIsToldFromADarkOne() {
        fun art(ground: Int) = android.graphics.Bitmap.createBitmap(320, 180, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(ground) }
        val white = art(0xFFF4F4F4.toInt()); val night = art(0xFF1B2430.toInt())
        WidgetPictures.note(white, white); WidgetPictures.note(night, night)
        assertTrue(WidgetPictures.pale(white))
        assertFalse(WidgetPictures.pale(night))
        assertFalse("one nobody looked at", WidgetPictures.pale(art(0xFFFFFFFF.toInt())))
    }
}
