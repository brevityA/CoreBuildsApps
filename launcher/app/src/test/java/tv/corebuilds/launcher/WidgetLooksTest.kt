package tv.corebuilds.launcher

import android.app.Application
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A look and contents for each widget: kept apart from what older versions saved, readable, and put back with one press. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetLooksTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun tv() = HomeHarness.prepareTv()

    @After
    fun dark() {
        Palette.use(SurfaceTone.DARK, TextTone.BRIGHT, highContrast = false)
        CoreTime.mode = HourFormat.AUTO
    }

    private fun saved() = LauncherPreferences.readSettings(app)

    private fun home(settings: HomeSettings, body: (LauncherActivity) -> Unit) {
        LauncherPreferences.saveSettings(app, settings)
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                HomeHarness.settle()
                body(activity)
            }
        }
    }

    /** A setting changed as Customise does it, once Home has drawn it. */
    private fun change(activity: LauncherActivity, to: (HomeSettings) -> HomeSettings) { activity.updateSettings { to(it) }; HomeHarness.waitForApps(activity); HomeHarness.settle() }

    private fun hub() = saved().copy(homeLayout = HomeLayout.ROWS, showWidgets = true, widgets = WidgetKind.DEFAULTS, widgetPlace = WidgetPlace.HUB)

    private fun card(activity: LauncherActivity, kind: WidgetKind) =
        activity.navRows.flatMap { it.cards }.filterIsInstance<WidgetCard>().first { it.widget == kind }

    private fun texts(v: View) = HomeHarness.descendants(v).filterIsInstance<TextView>().filter { it.visibility == View.VISIBLE }.map { it.text.toString() }.filter { it.isNotBlank() }.toList()

    /** A tester looked for °F and °C on the weather widget: its unit, place and hours are on the clock itself. */
    @Test
    fun theClockHasItsUnitPlaceAndHours() = home(hub().copy(weather = true)) { activity ->
        assertEquals(listOf(R.string.setting_hours, R.string.setting_temp_unit, R.string.setting_weather_location).map(activity::getString), activity.clockItems().map { it.title })
        val titles = activity.widgetPage(WidgetKind.CLOCK).items.map { it.title }
        assertTrue("$titles", titles.contains(activity.getString(R.string.setting_temp_unit)))
        assertEquals("each once: $titles", titles.size, titles.distinct().size)
        change(activity) { it.copy(weather = false) }
        assertEquals(listOf(R.string.setting_hours, R.string.setting_weather).map(activity::getString), activity.clockItems().map { it.title })
    }

    @Test
    fun everyTimeFollowsTheChosenHours() {
        val evening = java.util.Calendar.getInstance().apply { set(2026, 11, 31, 21, 5, 0) }.timeInMillis
        fun clock() = Widgets.clock(app, null, null, TempUnit.AUTO, evening).headline
        LauncherPreferences.saveSettings(app, saved().copy(hourFormat = HourFormat.H24))
        assertEquals("21:05", clock())
        assertEquals(HourFormat.H24, saved().hourFormat)
        assertEquals("21:05", StageWords.clock(app, evening))
        LauncherPreferences.saveSettings(app, saved().copy(hourFormat = HourFormat.H12))
        assertTrue(clock(), clock().startsWith("9:05"))
        LauncherPreferences.saveSettings(app, saved().copy(hourFormat = HourFormat.AUTO))
        assertEquals(android.text.format.DateFormat.getTimeFormat(app).format(java.util.Date(evening)), clock())
    }

    @Test
    fun aFaceIsKeptAndOldLooksHaveTheStandardOne() {
        val looks = mapOf(WidgetKind.CLOCK to WidgetLook(tint = WidgetTint.PINK, face = ClockFace.HEXAGON))
        assertEquals(looks, WidgetLook.parse(WidgetLook.stored(looks)))
        assertEquals(ClockFace.STANDARD, WidgetLook.parse("CLOCK:CARD/RED/0/115").getValue(WidgetKind.CLOCK).face)
        assertEquals("as older versions wrote it", "CLOCK:/RED/0/100", WidgetLook.stored(mapOf(WidgetKind.CLOCK to WidgetLook(tint = WidgetTint.RED))))
    }

    /** Each face fills its box with something, keeps inside it, and leaves the words a screen reader says. */
    @Test
    fun everyFaceDrawsAndSaysTheTime() = home(hub().copy(weather = false)) { activity ->
        val said = card(activity, WidgetKind.CLOCK).contentDescription.toString()
        for (face in ClockFace.entries) {
            change(activity) { it.copy(widgetLooks = mapOf(WidgetKind.CLOCK to WidgetLook(face = face))) }
            activity.updateHomeWidgets(listOf(card(activity, WidgetKind.CLOCK)))
            HomeHarness.settle()
            HomeHarness.render(activity, "clock-face-${face.name.lowercase()}")
            val card = card(activity, WidgetKind.CLOCK)
            val view = HomeHarness.descendants(card).filterIsInstance<ClockFaceView>().firstOrNull()
            assertEquals("$face says the time", said.substringBefore('.'), card.contentDescription.toString().substringBefore('.'))
            if (face == ClockFace.STANDARD) { assertEquals(null, view); continue }
            assertTrue("$face has room: ${view!!.width}×${view.height}", view.width > 60 && view.height > 40)
            val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            val inked = (0 until bitmap.height).sumOf { y -> (0 until bitmap.width).count { x -> android.graphics.Color.alpha(bitmap.getPixel(x, y)) > 200 } }
            assertTrue("$face draws ($inked px)", inked > 200)
            assertEquals("$face: the date is there unless the time is alone", !face.alone, seen(card).any { it.isNotBlank() })
            assertEquals(face == ClockFace.HEXAGON && !Performance.light, card.seconds)
        }
        change(activity) { it.copy(widgetShows = WidgetShows(off = setOf(WidgetPart.DATE)), widgetLooks = mapOf(WidgetKind.CLOCK to WidgetLook(face = ClockFace.DIAL))) }
        assertEquals("nothing beside it", emptyList<String>(), seen(card(activity, WidgetKind.CLOCK)))
        change(activity) { it.copy(widgetLooks = emptyMap()) }
        assertTrue("Standard is back", seen(card(activity, WidgetKind.CLOCK)).any { it.contains(':') })
    }

    /** However many widgets share the line, the words beside a face have room to be read, or are not there. */
    @Test
    fun wordsBesideAFaceAreNeverSquashed() {
        for (count in 1..6) home(hub().copy(weather = true, widgets = WidgetKind.entries.take(count))) { activity ->
            reading(activity)
            for (face in ClockFace.entries.filter { it.beside }) {
                change(activity) { it.copy(widgetLooks = mapOf(WidgetKind.CLOCK to WidgetLook(face = face))) }
                activity.updateHomeWidgets(listOf(card(activity, WidgetKind.CLOCK)))
                HomeHarness.settle()
                val card = card(activity, WidgetKind.CLOCK)
                if (face == ClockFace.HEXAGON) HomeHarness.render(activity, "clock-of-$count")
                val density = activity.resources.displayMetrics.density
                val view = HomeHarness.descendants(card).filterIsInstance<ClockFaceView>().first()
                assertTrue("$face of $count: ${view.width}×${view.height}", view.width >= 60 * density)
                HomeHarness.descendants(card).filterIsInstance<TextView>().filter { it.text.toString() in seen(card) }.forEach {
                    assertTrue("$face of $count: '${it.text}' has ${it.width / density} dp", it.width >= 50 * density)
                }
            }
        }
    }

    /** The words in the widget that are really showing: nothing above them is hidden either. */
    private fun seen(card: WidgetCard) = HomeHarness.descendants(card).filterIsInstance<android.widget.TextView>().filter { v ->
        generateSequence<android.view.View>(v) { if (it === card) null else it.parent as? android.view.View }.all { it.visibility == android.view.View.VISIBLE }
    }.map { it.text.toString() }.filter { it.isNotBlank() }.toList()

    @Test
    fun aSizeIsKeptAndTallIsMediumAboveTheRows() {
        val looks = mapOf(WidgetKind.CLOCK to WidgetLook(size = WidgetSize.WIDE), WidgetKind.WEATHER to WidgetLook(size = WidgetSize.TALL))
        assertEquals(looks, WidgetLook.parse(WidgetLook.stored(looks)))
        // Every mix of sizes stays on the screen, in order, with nothing over the next.
        for (a in WidgetSize.entries) for (b in WidgetSize.entries) for (c in WidgetSize.entries) for (align in RowsAlign.entries) {
            val sizes = listOf(a, b, c, WidgetSize.MEDIUM)
            val spots = Placement.hubSpots(sizes, 960, 540, 90, 48, align)
            assertEquals(4, spots.size)
            spots.forEach { assertTrue("$sizes $align $it", it.x * 960 / 1000 >= 47 && it.x * 960 / 1000 + it.wDp <= 960 - 46 && it.size != WidgetSize.TALL) }
            spots.zipWithNext { l, n -> assertTrue("$sizes $align overlap", n.y > l.y || n.x * 960 / 1000 >= l.x * 960 / 1000 + l.wDp) }
        }
        // Widgets nobody has placed: all Medium stand where they always did, and other sizes never overlap or leave the screen.
        for (n in 1..6) assertEquals((0 until n).map { Placement.defaultSpot(it, 960, 540) }, Placement.defaultSpots(List(n) { WidgetSize.MEDIUM }, 960, 540))
        for (a in WidgetSize.entries) for (b in WidgetSize.entries) for (c in WidgetSize.entries) {
            val free = Placement.defaultSpots(listOf(a, b, c), 960, 540)
            free.forEach { assertTrue("$a $b $c $it", it.x >= 45 && it.x * 960 / 1000 + it.wDp <= 960 - 46) }
            for (i in free.indices) for (j in 0 until i) {
                val l = free[i]; val o = free[j]
                assertTrue("$a $b $c overlap", l.x * 960 / 1000 + l.wDp <= o.x * 960 / 1000 + 1 || o.x * 960 / 1000 + o.wDp <= l.x * 960 / 1000 + 1 || o.y * 540 / 1000 + o.hDp <= l.y * 540 / 1000 + 1)
            }
        }
        // Free: one made wider moves off the one it would cover, and a tall one stays above the rows.
        val spots = Placement.settle(listOf(WidgetKind.CLOCK, WidgetKind.WEATHER),
            mapOf(WidgetKind.CLOCK to WidgetSpot(20, 170, 100, WidgetSize.WIDE), WidgetKind.WEATHER to WidgetSpot(320, 700, 100, WidgetSize.TALL)), 960, 540)
        val clock = spots.getValue(WidgetKind.CLOCK)
        val tall = spots.getValue(WidgetKind.WEATHER)
        assertTrue(tall.y * 540 / 1000 + tall.hDp <= WidgetSpot.ZONE_BOTTOM * 540 / 1000 + 1)
        assertTrue("$clock $tall", clock.x * 960 / 1000 + clock.wDp <= tall.x * 960 / 1000 || tall.y >= clock.y + clock.hDp * 1000 / 540)
    }

    private fun reading(activity: android.app.Activity, now: Long = System.currentTimeMillis()) {
        val today = java.time.LocalDate.now().toEpochDay()
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val outlook = WeatherStore.Outlook(31.4, -12.6, (0..5).map { (hour + it) % 24 to 21.0 - it * 7 }, listOf(3, 0, 2, 61, 95, 71), (1..5).map { WeatherStore.Day(today + it, listOf(0, 2, 61, 95, 71)[it - 1], 30.0 - it, -10.0 - it) })
        assertEquals(outlook, WeatherStore.Outlook.parse(outlook.stored()))
        activity.getSharedPreferences("weather", android.content.Context.MODE_PRIVATE).edit().putFloat("tc", 21.4f).putInt("c", 2).putLong("at", now)
            .putString("label", "Llanfairpwllgwyngyll, Wales, GB").putString("outlook", outlook.stored()).commit()
    }

    /** The whole of a drawn widget fits: nothing is inked on its outermost pixels. */
    private fun fits(view: android.view.View, what: String) {
        val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bitmap))
        var ink = 0
        for (x in 0 until bitmap.width) for (y in 0 until bitmap.height) if (android.graphics.Color.alpha(bitmap.getPixel(x, y)) > 200) {
            ink++
            assertTrue("$what is cut at $x,$y of ${bitmap.width}×${bitmap.height}", y > 0 && y < bitmap.height - 1 && x < bitmap.width - 1)
        }
        assertTrue("$what draws ($ink px)", ink > 200)
    }

    private fun weatherSizes(name: String) {
        for (place in WidgetPlace.entries) home(hub().copy(weather = true, widgetPlace = place, widgets = listOf(WidgetKind.WEATHER, WidgetKind.CLOCK))) { activity ->
            reading(activity)
            for (size in WidgetSize.entries) {
                change(activity) { it.copy(widgetLooks = mapOf(WidgetKind.WEATHER to WidgetLook(size = size))) }
                activity.updateHomeWidgets(listOf(card(activity, WidgetKind.WEATHER)))
                HomeHarness.settle()
                HomeHarness.render(activity, "weather-$name-${place.name.lowercase()}-${size.name.lowercase()}")
                val card = card(activity, WidgetKind.WEATHER)
                val view = HomeHarness.descendants(card).filterIsInstance<WeatherView>().first()
                assertEquals(if (place == WidgetPlace.HUB) size.inHub else size, view.size)
                fits(view, "$name $place $size")
                assertTrue("a screen reader hears it", card.contentDescription.toString().contains("21°") || card.contentDescription.toString().contains("71°"))
            }
        }
    }

    @Test fun weatherDrawsAtEverySize() = weatherSizes("en")
    @Test @Config(qualifiers = "+de") fun weatherDrawsInGerman() = weatherSizes("de")
    @Test @Config(qualifiers = "+es") fun weatherDrawsInSpanish() = weatherSizes("es")
    @Test @Config(qualifiers = "+fr") fun weatherDrawsInFrench() = weatherSizes("fr")
    @Test @Config(qualifiers = "+pt") fun weatherDrawsInPortuguese() = weatherSizes("pt")

    @Test
    fun weatherSaysSoWhenItIsOffOrHasNoReading() = home(hub().copy(weather = false, widgets = listOf(WidgetKind.WEATHER))) { activity ->
        assertTrue(seen(card(activity, WidgetKind.WEATHER)).contains(activity.getString(R.string.widget_weather_off)))
        activity.getSharedPreferences("weather", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        change(activity) { it.copy(weather = true) }
        activity.updateHomeWidgets(listOf(card(activity, WidgetKind.WEATHER)))
        assertTrue(seen(card(activity, WidgetKind.WEATHER)).contains(activity.getString(R.string.weather_location_looking)))
        val zone = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("GMT"))
            activity.updateHomeWidgets(listOf(card(activity, WidgetKind.WEATHER)))
            assertTrue("no city to find: it asks for one", seen(card(activity, WidgetKind.WEATHER)).contains(activity.getString(R.string.weather_location_no_city)))
        } finally {
            java.util.TimeZone.setDefault(zone)
        }
        // A reading an older version saved has no days: Wide falls back to today, and it is asked for again.
        activity.getSharedPreferences("weather", android.content.Context.MODE_PRIVATE).edit().putFloat("tc", 4f).putInt("c", 3).putLong("at", System.currentTimeMillis()).putString("outlook", "6.0;1.0;14:4.0,15:3.0").commit()
        assertEquals(false, WeatherStore.fresh(activity))
        change(activity) { it.copy(widgetLooks = mapOf(WidgetKind.WEATHER to WidgetLook(size = WidgetSize.WIDE))) }
        activity.updateHomeWidgets(listOf(card(activity, WidgetKind.WEATHER)))
        fits(HomeHarness.descendants(card(activity, WidgetKind.WEATHER)).filterIsInstance<WeatherView>().first(), "an old reading")
    }

    @Test
    fun looksRoundTripAndBadPartsFallBack() {
        val looks = mapOf(WidgetKind.CLOCK to WidgetLook(WidgetStyle.GLASS, WidgetTint.PINK, 0, 115), WidgetKind.STATS to WidgetLook(through = 20))
        assertEquals(looks, WidgetLook.parse(WidgetLook.stored(looks)))
        assertEquals(mapOf(WidgetKind.CLOCK to WidgetLook(tint = WidgetTint.RED)), WidgetLook.parse("GONE:CARD/RED/0/100,CLOCK:HEX/RED/95/900"))
        assertEquals(emptyMap<WidgetKind, WidgetLook>(), WidgetLook.parse(null))
        assertEquals("nothing changed, nothing stored", "", WidgetLook.stored(mapOf(WidgetKind.CLOCK to WidgetLook())))
    }

    @Test
    fun showsRoundTripAndBadPartsFallBack() {
        val shows = WidgetShows(setOf(WidgetPart.CPU, WidgetPart.PICTURE), 1, setOf("nfl", "nba"))
        assertEquals(shows, WidgetShows.parse(shows.stored()))
        assertEquals(WidgetShows(), WidgetShows.parse("GONE;9;cricketx"))
        assertEquals(WidgetShows(), WidgetShows.parse(null))
        assertEquals(WidgetShows(), WidgetShows.parse(""))
        assertEquals(setOf(WidgetPart.PICTURE), shows.without(WidgetKind.STATS).off)
    }

    /** An update must not redraw anyone's Home: a box saved for a free widget is not used above the rows. */
    @Test
    fun boxesSavedForFreeWidgetsStayOutOfTheHub() = home(hub().copy(widgetStyles = mapOf(WidgetKind.STATS to WidgetStyle.BARE))) { activity ->
        assertTrue(card(activity, WidgetKind.STATS).showsEdge)
        assertEquals(emptyMap<WidgetKind, WidgetLook>(), saved().widgetLooks)
    }

    @Test
    fun oneWidgetChangesAndTheOthersDoNot() = home(hub()) { activity ->
        assertTrue(card(activity, WidgetKind.STATS).showsEdge)
        change(activity) { it.copy(widgetLooks = mapOf(WidgetKind.STATS to WidgetLook(box = WidgetStyle.BARE, tint = WidgetTint.PINK))) }
        assertFalse(card(activity, WidgetKind.STATS).showsEdge)
        assertEquals(WidgetTint.PINK.argb, card(activity, WidgetKind.STATS).edgeAccent)
        assertTrue(card(activity, WidgetKind.NOW_PLAYING).showsEdge)
        HomeHarness.render(activity, "widget-look-one")
        change(activity) { it.copy(widgetLooks = emptyMap()) }
        assertTrue("put back", card(activity, WidgetKind.STATS).showsEdge)
    }

    @Test
    fun aPickedBoxIsDrawnInEveryHubLook() {
        for (look in HubLook.entries) home(hub().copy(hubLook = look, widgetLooks = mapOf(WidgetKind.CLOCK to WidgetLook(box = WidgetStyle.CARD)))) { activity ->
            assertTrue("$look", card(activity, WidgetKind.CLOCK).showsEdge)
        }
    }

    @Test
    fun theClockLeavesOutItsDate() = home(hub()) { activity ->
        val before = texts(card(activity, WidgetKind.CLOCK))
        change(activity) { it.copy(widgetShows = WidgetShows(off = setOf(WidgetPart.DATE, WidgetPart.WEATHER))) }
        val after = texts(card(activity, WidgetKind.CLOCK))
        assertTrue("$before to $after", after.size < before.size)
        assertTrue("the time stays", texts(card(activity, WidgetKind.CLOCK)).any { ':' in it || '.' in it })
    }

    @Test
    fun upNextListsAsManyAsAsked() {
        val items = (1L..3L).map { WatchItem(it, "Game $it", null, null, null, 0, 0, "pkg", null, null, startMs = 1_000 * it) }
        val all = listOf(AppChannel(1, "pkg", "Feed", items))
        assertEquals(1, Widgets.upcoming(all, 0, WidgetShows(next = 1).next).size)
        assertEquals(3, Widgets.upcoming(all, 0, WidgetShows().next).size)
    }

    @Test
    fun scoresKeepToTheirLeaguesAndNeverEmptyThemselves() {
        fun game(id: String, league: String) = Scores.Game(id, league, Scores.State.UPCOMING, 1, "", null, null, id, emptyList())
        val all = listOf(game("a", "NFL"), game("b", "NBA"))
        assertEquals(all, WidgetShows().games(all, listOf("nfl", "nba")))
        assertEquals(listOf("b"), WidgetShows(leagues = setOf("nba")).games(all, listOf("nfl", "nba")).map { it.id })
        assertEquals("a league no longer followed", all, WidgetShows(leagues = setOf("mlb")).games(all, listOf("nfl", "nba")))
    }

    /** Every see-through step, card surface and own colour, over the worst wallpaper there is. */
    @Test
    fun everyChoiceStaysReadable() {
        for (surface in SurfaceTone.entries) for (text in TextTone.entries) {
            Palette.use(surface, text, highContrast = false)
            for (accent in WidgetTint.entries.drop(1)) for (through in WidgetLook.THROUGH.drop(1)) {
                val ground = WidgetCard.worstGround(accent.argb, through)
                val main = Palette.contrast(Palette.onSurface(app), ground)
                assertTrue("$surface $text $accent $through: text $main", main >= 4.5)
                for (tint in WidgetTint.entries.drop(1)) {
                    val c = Palette.contrast(legibleOn(tint.argb, ground), ground)
                    assertTrue("$surface $accent $through $tint: label $c", c >= 4.5)
                }
            }
        }
    }

    @Test
    fun everyWidgetHasAPageAndResetPutsItBack() = home(hub().copy(widgets = WidgetKind.entries.toList())) { activity ->
        for (kind in WidgetKind.entries) {
            val plain = activity.widgetPage(kind)
            assertTrue("$kind", plain.items.size in 3..14)
            assertFalse("nothing to put back", plain.items.any { it.title == activity.getString(R.string.widget_reset) })
        }
        change(activity) { it.copy(widgetLooks = mapOf(WidgetKind.CLOCK to WidgetLook(text = 115), WidgetKind.STATS to WidgetLook(text = 85)), widgetShows = WidgetShows(off = setOf(WidgetPart.DATE, WidgetPart.CPU))) }
        activity.widgetPage(WidgetKind.CLOCK).items.first { it.title == activity.getString(R.string.widget_reset) }.onSelect()
        assertEquals(setOf(WidgetKind.STATS), saved().widgetLooks.keys)
        assertEquals(setOf(WidgetPart.CPU), saved().widgetShows.off)
    }

    /** Styling widgets one after another: each menu closes back onto its own widget, not the first one. */
    @Test
    fun closingAWidgetsMenuReturnsToThatWidget() = home(hub()) { activity ->
        for ((round, kind) in listOf(WidgetKind.STATS, WidgetKind.CLOCK, WidgetKind.STATS).withIndex()) {
            card(activity, kind).requestFocus()
            card(activity, kind).performLongClick()
            HomeHarness.settle()
            assertTrue("$kind menu", activity.panel.isOpen)
            activity.panel.close()
            HomeHarness.settle()
            val on = HomeHarness.focused(activity)
            assertEquals("round $round: on ${HomeHarness.name(on)}", kind, (on as? WidgetCard)?.widget)
        }
    }

    @Test
    fun aSharedLookCarriesTheWidgetLooksButNotWhatTheyShow() {
        assertTrue(LookShare.isLookKey("widget_looks"))
        assertFalse(LookShare.isLookKey("widget_shows"))
    }
}
