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

    @Test
    fun coloursBordersCornersAndPicturesAreKept() {
        val full = WidgetLook(WidgetStyle.CARD, WidgetTint.OWN, 10, 115, ClockFace.DIAL, WidgetSize.WIDE, WidgetBorder.THICK, WidgetCorners.CUT, true, 0xFF0A8F3C.toInt(), "widget-1767150000000.jpg")
        val each = listOf(full, WidgetLook(border = WidgetBorder.NONE), WidgetLook(corners = WidgetCorners.EXTRA), WidgetLook(fill = true),
            WidgetLook(tint = WidgetTint.OWN, colour = 0xFF000001.toInt()), WidgetLook(picture = "widget-7.jpg"))
        for (look in each) assertEquals(mapOf(WidgetKind.CLOCK to look), WidgetLook.parse(WidgetLook.stored(mapOf(WidgetKind.CLOCK to look))))
        val two = mapOf(WidgetKind.STATS to full, WidgetKind.RADIO to each[1])
        assertEquals(two, WidgetLook.parse(WidgetLook.stored(two)))
        // What 0.15.1-test3 wrote is written the same, and read the same.
        for (old in listOf("CLOCK:/RED/0/100", "CLOCK:CARD/SAME/0/100/DIAL", "WEATHER:/SAME/0/100/STANDARD/TALL")) assertEquals(old, WidgetLook.stored(WidgetLook.parse(old)))
        // A file name that is not one of ours never reaches the disk, and a colour that cannot be read is none.
        val bad = WidgetLook.parse("CLOCK:/OWN/0/115/DIAL/WIDE/WAVY/OVAL/yes/ZZZZZZ/..").getValue(WidgetKind.CLOCK)
        assertEquals(WidgetLook(text = 115, face = ClockFace.DIAL, size = WidgetSize.WIDE), bad)
        assertFalse(WidgetPictures.named("../widget-1.jpg"))
    }

    /** The step before Your own is White: the hue must turn from there too. */
    @Test
    fun yourOwnColourCanBeTurnedFromAnyColour() = home(hub()) { activity ->
        fun row(title: Int) = activity.widgetPage(WidgetKind.CLOCK).items.first { it.title == activity.getString(title) }
        for (tint in WidgetTint.entries.filter { it != WidgetTint.OWN }) {
            change(activity) { it.copy(widgetLooks = mapOf(WidgetKind.CLOCK to WidgetLook(tint = tint))) }
            while (saved().widgetLooks[WidgetKind.CLOCK]?.tint != WidgetTint.OWN) row(R.string.colour_custom).onDirection!!(View.FOCUS_RIGHT)
            for (title in listOf(R.string.colour_hue, R.string.colour_saturation, R.string.colour_brightness)) {
                val before = saved().widgetLooks.getValue(WidgetKind.CLOCK).colour
                row(title).onDirection!!(View.FOCUS_LEFT)
                if (saved().widgetLooks.getValue(WidgetKind.CLOCK).colour == before) row(title).onDirection!!(View.FOCUS_RIGHT)
                assertTrue("$tint: ${activity.getString(title)} moves", saved().widgetLooks.getValue(WidgetKind.CLOCK).colour != before)
            }
        }
    }

    /** Any colour there is on the card and on its words, and any picture behind them. */
    @Test
    fun everyColourAndPictureStaysReadable() {
        val colours = (0..350 step 30).flatMap { h -> listOf(0.1f, 0.5f, 1f).flatMap { s -> listOf(0.3f, 0.6f, 1f).map { v -> android.graphics.Color.HSVToColor(floatArrayOf(h.toFloat(), s, v)) } } } +
            WidgetTint.entries.map { it.argb }.filter { it != 0 }
        for (surface in SurfaceTone.entries) for (text in TextTone.entries) for (high in listOf(false, true)) {
            Palette.use(surface, text, highContrast = high)
            for (c in colours) for (through in WidgetLook.THROUGH + -1) {
                val ground = if (through < 0) WidgetCard.filledGround(c, WidgetCard.GLASS_THROUGH, glass = true) else WidgetCard.filledGround(c, through, glass = false)
                assertTrue("$surface $text ${Integer.toHexString(c)} $through: text", Palette.contrast(Palette.onSurface(app), ground) >= 4.5)
                assertTrue("$surface $text ${Integer.toHexString(c)} $through: label", Palette.contrast(legibleOn(c, ground), ground) >= 4.5)
            }
            for (bright in listOf(-1, 0xFFFFFF00.toInt(), 0xFF808080.toInt(), 0xFF000000.toInt()) + colours) {
                val main = Palette.text(app)
                val shade = WidgetCard.pictureShade(bright, main)
                assertTrue("$text $high over ${Integer.toHexString(bright)}: $shade", Palette.contrast(main, Palette.mix(bright, WidgetCard.SHADE, shade)) >= if (high) 7.0 else 4.5)
                assertTrue("something of it is left: $shade", shade <= 0.85f)
            }
        }
    }

    private fun jpeg(w: Int, h: Int, paint: (android.graphics.Canvas) -> Unit): ByteArray {
        val b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        paint(android.graphics.Canvas(b))
        return java.io.ByteArrayOutputStream().also { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    private fun sky() = jpeg(1920, 1080) { c ->
        c.drawPaint(android.graphics.Paint().apply { shader = android.graphics.LinearGradient(0f, 0f, 1920f, 1080f, intArrayOf(0xFFFFC46B.toInt(), 0xFFFF7A59.toInt(), 0xFF3B2A7A.toInt()), null, android.graphics.Shader.TileMode.CLAMP) })
        c.drawCircle(1500f, 260f, 140f, android.graphics.Paint().apply { color = -1 })
    }

    private fun drawn(card: WidgetCard) = android.graphics.Bitmap.createBitmap(card.width, card.height, android.graphics.Bitmap.Config.ARGB_8888).also { card.draw(android.graphics.Canvas(it)) }

    private fun waitFor(what: String, test: () -> Boolean) {
        repeat(200) { if (test()) return; Thread.sleep(20); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
        assertTrue(what, test())
    }

    @Test
    fun bordersAndCornersAreDrawnOnThatWidgetAlone() {
        for (theme in listOf(LauncherTheme.CORE, LauncherTheme.GOOGLE_TV)) home(hub().copy(theme = theme)) { activity ->
            val pink = WidgetTint.PINK.argb
            val before = drawn(card(activity, WidgetKind.NOW_PLAYING))
            for (corners in WidgetCorners.entries.drop(1)) {
                change(activity) { it.copy(widgetLooks = mapOf(WidgetKind.STATS to WidgetLook(box = WidgetStyle.CARD, tint = WidgetTint.PINK, border = WidgetBorder.THICK, corners = corners))) }
                val b = drawn(card(activity, WidgetKind.STATS))
                val d = activity.resources.displayMetrics.density
                assertEquals("$theme $corners: border at the side", pink, b.getPixel((1 * d).toInt(), b.height / 2))
                val at = (3 * d).toInt()
                assertEquals("$theme $corners: the corner is ${if (corners == WidgetCorners.SQUARE) "filled" else "cut away"}", corners == WidgetCorners.SQUARE, android.graphics.Color.alpha(b.getPixel(at, at)) > 128)
                picture(card(activity, WidgetKind.STATS), "own-${theme.name.lowercase()}-${corners.name.lowercase()}")
            }
            change(activity) { it.copy(widgetLooks = mapOf(WidgetKind.STATS to WidgetLook(border = WidgetBorder.NONE))) }
            assertTrue("$theme: the others are as they were", before.sameAs(drawn(card(activity, WidgetKind.NOW_PLAYING))))
        }
    }

    /** The clock stands on the wallpaper with no card: picking a picture or a coloured card gives it one. */
    @Test
    fun aPictureGoesBehindTheWordsAndComesOffAgain() {
        for (place in WidgetPlace.entries) home(hub().copy(widgetPlace = place)) { activity ->
            assertFalse(card(activity, WidgetKind.CLOCK).showsEdge)
            activity.takeWidgetPicture(WidgetKind.CLOCK) { sky() }
            waitFor("$place: the picture is up") { card(activity, WidgetKind.CLOCK).pictured }
            HomeHarness.settle()
            HomeHarness.render(activity, "widget-picture-${place.name.lowercase()}")
            picture(card(activity, WidgetKind.CLOCK), "own-picture-${place.name.lowercase()}")
            val first = saved().widgetLooks.getValue(WidgetKind.CLOCK).picture
            val files = java.io.File(app.filesDir, "custom_art")
            assertTrue(java.io.File(files, first).isFile)
            val size = android.graphics.BitmapFactory.decodeFile(java.io.File(files, first).path)
            assertEquals(960 to 540, size.width to size.height)
            // Undo takes it off, and its file stays for as long as something names it.
            activity.undoLast()
            waitFor("$place: undone") { !card(activity, WidgetKind.CLOCK).pictured }
            assertEquals("", saved().widgetLooks[WidgetKind.CLOCK]?.picture.orEmpty())
            activity.takeWidgetPicture(WidgetKind.STATS) { ByteArray(40) }
            HomeHarness.settle()
            assertFalse("not a picture", card(activity, WidgetKind.STATS).pictured)
            // One whose file is gone is a plain card, not a crash.
            change(activity) { it.copy(widgetLooks = mapOf(WidgetKind.STATS to WidgetLook(picture = "widget-5.jpg"))) }
            assertFalse(card(activity, WidgetKind.STATS).pictured)
        }
    }

    @Test
    fun onlyPicturesNothingNamesAreDeleted() {
        val dir = java.io.File(app.filesDir, "custom_art").apply { mkdirs() }
        for (n in listOf("widget-1.jpg", "widget-2.jpg", "widget-3.jpg", "folder-4.png")) java.io.File(dir, n).writeText("x")
        app.getSharedPreferences("profiles", android.content.Context.MODE_PRIVATE).edit().putString("data:b", "CLOCK:/SAME/0/100/STANDARD/MEDIUM/SAME/SAME/0//widget-2.jpg").commit()
        WidgetPictures.sweep(app) { it == "widget-3.jpg" }
        assertEquals(setOf("widget-2.jpg", "widget-3.jpg", "folder-4.png"), dir.list().orEmpty().filter { it.matches(Regex(".*-[1-4]\\.(jpg|png)")) }.toSet())
    }

    /** Android moves a settings file aside to save it: read at that moment it closed Home, and half of one would lose a picture still in use. */
    @Test
    fun nothingIsDeletedWhileSettingsAreBeingSaved() {
        val dir = java.io.File(app.cacheDir, "prefs-test").apply { deleteRecursively(); mkdirs() }
        val one = java.io.File(dir, "one.xml").apply { writeText("<map>\n    <string name=\"a\">widget-2.jpg</string>\n</map>\n") }
        java.io.File(dir, "none.xml").writeText("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map />\n")
        assertEquals(2, WidgetPictures.savedSettings(dir)?.size)
        one.writeText("<map>\n    <string name=")
        assertEquals("half written", null, WidgetPictures.savedSettings(dir))
        one.writeText("<map>\n</map>\n")
        val aside = java.io.File(dir, "one.xml.bak").apply { writeText("<map>\n</map>\n") }
        assertEquals("being saved", null, WidgetPictures.savedSettings(dir))
        aside.delete()
        java.io.File(dir, "gone.xml").mkdirs()
        assertEquals("cannot be read", null, WidgetPictures.savedSettings(dir))
    }

    @Test
    fun aBackgroundJobThatFailsDoesNotCloseHome() {
        quietly { throw java.io.FileNotFoundException("gone") }
        quietly { error("no") }
    }

    /** Every widget with its own colour, card and border, in every look above the rows and on light cards. */
    @Test
    fun ownColoursOnEveryWidget() {
        for (hubLook in HubLook.entries) for (surface in listOf(SurfaceTone.DARK, SurfaceTone.LIGHT)) {
            val s = hub().copy(hubLook = hubLook, weather = true, widgets = listOf(WidgetKind.CLOCK, WidgetKind.STATS, WidgetKind.UP_NEXT, WidgetKind.WEATHER))
            home(s.copy(style = s.style.copy(surface = surface), widgetLooks = mapOf(
                WidgetKind.CLOCK to WidgetLook(box = WidgetStyle.CARD, tint = WidgetTint.PINK, fill = true, border = WidgetBorder.THICK, corners = WidgetCorners.CUT),
                WidgetKind.STATS to WidgetLook(box = WidgetStyle.CARD, tint = WidgetTint.OWN, colour = 0xFF7CFC00.toInt(), fill = true, corners = WidgetCorners.EXTRA, border = WidgetBorder.THIN),
                WidgetKind.UP_NEXT to WidgetLook(box = WidgetStyle.GLASS, tint = WidgetTint.OWN, colour = 0xFF2030A0.toInt(), fill = true, border = WidgetBorder.NONE, corners = WidgetCorners.SQUARE),
            ))) { activity ->
                reading(activity)
                HomeHarness.render(activity, "own-colours-${hubLook.name.lowercase()}-${surface.name.lowercase()}")
            }
        }
    }

    /** A damaged saved forecast is on disk: it must not stop Home each time it starts. Found by feeding it broken text. */
    @Test
    fun aForecastWithAnImpossibleDayIsLeftOut() {
        val outlook = WeatherStore.Outlook.parse("31.4;-12.6;9:21.0:3;214748364820800:2:30.0:-10.0,20800:2:30.0:-10.0")!!
        assertEquals(listOf(20800L), outlook.days.map { it.epochDay })
        Widgets.weather(app, true, Weather(21.0, 2), outlook, "Leeds", TempUnit.CELSIUS, 1_797_000_000_000L)
    }

    /** Four bugs planted on purpose got past every other test; each line here notices one. */
    @Test
    fun plantedBugsAreNoticed() {
        assertEquals("half a colour is no colour", emptyMap<WidgetKind, WidgetLook>(), WidgetLook.parse("CLOCK:/OWN/0/100/STANDARD/MEDIUM/SAME/SAME/0/7CF"))
        assertTrue("a dark picture is still shaded", WidgetCard.pictureShade(0xFF000000.toInt(), -1) >= 0.33f)
        assertEquals("skies out of step with the hours are left out", emptyList<Int>(), WeatherStore.Outlook.parse("31.4;-12.6;9:21.0:3,10:14.0")!!.codes)
        home(hub().let { it.copy(style = it.style.copy(cardShape = CardShape.NONE), widgetLooks = mapOf(WidgetKind.STATS to WidgetLook(tint = WidgetTint.PINK, fill = true))) }) { activity ->
            assertTrue("a coloured card is drawn where cards have no shape", card(activity, WidgetKind.STATS).showsEdge)
            assertFalse("the others keep none", card(activity, WidgetKind.UP_NEXT).showsEdge)
        }
    }

    /** A TV rounds each letter up to whole pixels at every size (this PC does not), so "1:36 PM" came out as "1:36 P…". */
    @Test
    fun aLineFitsWithLettersRoundedAsOnATv() {
        val letters = floatArrayOf(0.559f, 0.286f, 0.559f, 0.559f, 0.26f, 0.627f, 0.982f)
        fun measure(size: Float) = letters.map { kotlin.math.ceil(it * size) }.sum()
        var scaledAloneIsCut = 0
        for (width in 100..500) {
            val wide = measure(200f)
            if (wide <= width) continue
            if (measure(200f * width / wide * 0.99f) > width) scaledAloneIsCut++
            val size = FitColumn.oneLine(200f, wide, width, ::measure)
            assertTrue("$width: ${measure(size)} at $size", measure(size) <= width)
            assertTrue("$width: not much smaller than it need be", measure(size) >= width * 0.9f)
        }
        assertTrue("the case is real: $scaledAloneIsCut", scaledAloneIsCut > 20)
    }

    /** The whole clock widget, at every minute of the day. */
    @Test
    fun theTimeIsWholeAtEveryMinute() {
        for (hubLook in HubLook.entries) for (count in listOf(4, 6)) home(hub().copy(hubLook = hubLook, widgets = WidgetKind.entries.take(count))) { activity ->
            val card = card(activity, WidgetKind.CLOCK)
            val cut = mutableListOf<String>()
            for (minute in 0 until 1440) {
                val time = "${(minute / 60 + 11) % 12 + 1}:${"%02d".format(minute % 60)} ${if (minute < 720) "AM" else "PM"}"
                fun shown(): TextView? {
                    card.show(WidgetContent("Clock & weather", time, listOf("Friday, January 1")))
                    org.robolectric.shadows.ShadowLooper.idleMainLooper()
                    return HomeHarness.descendants(card).filterIsInstance<TextView>().firstOrNull { it.text.toString() == time }
                }
                // Home writes the real time over it when a minute passes meanwhile: once more is enough.
                val text = shown() ?: shown() ?: error("$time is not on the card")
                if ((0 until text.layout.lineCount).any { text.layout.getEllipsisCount(it) > 0 }) cut += "$time at ${text.textSize} in ${text.width}"
            }
            assertTrue("$hubLook with $count: ${cut.size} of 1440 cut, ${cut.take(3)}", cut.isEmpty())
        }
    }

    /** The small name over a widget (Weather's place) was the accent as it is: bright cyan on a light card. Measured on what is drawn. */
    @Test
    fun namesReadOnLightCardsInEveryAccent() {
        for (accent in listOf(0xFF22D3EE, 0xFF7CFC00, 0xFFFFFF00, 0xFFFFFFFF, 0xFF1E3A8A).map { it.toInt() }) {
            val s = hub().copy(weather = true, accent = AccentMode.CUSTOM, widgets = listOf(WidgetKind.CLOCK, WidgetKind.STATS, WidgetKind.UP_NEXT, WidgetKind.WEATHER))
            home(s.copy(style = s.style.copy(surface = SurfaceTone.LIGHT, accentColor = accent))) { activity ->
                reading(activity)
                activity.updateHomeWidgets(s.widgets.map { card(activity, it) })
                HomeHarness.settle()
                for (kind in s.widgets) {
                    val card = card(activity, kind)
                    if (!card.showsEdge) continue
                    val pixels = drawn(card)
                    for (text in HomeHarness.descendants(card).filterIsInstance<TextView>().filter { it.isShown && it.text.isNotBlank() }) {
                        val at = android.graphics.Rect(0, 0, text.width, text.height).also { card.offsetDescendantRectToMyCoords(text, it) }
                        val ground = pixels.getPixel((at.left - 4).coerceAtLeast(8), at.centerY())
                        val ratio = Palette.contrast(text.currentTextColor, ground)
                        assertTrue("$kind '${text.text}' in ${Integer.toHexString(accent)}: $ratio", ratio >= 4.5)
                    }
                }
                if (accent == 0xFF22D3EE.toInt()) HomeHarness.render(activity, "names-light")
            }
        }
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

    /** Every word and bar showing in the widget is whole inside it, drawn no smaller than it can be read. */
    private fun wordsFit(card: WidgetCard, what: String, text: Int = 100) {
        val inside = android.graphics.Rect()
        val at = IntArray(2)
        card.getLocationOnScreen(at)
        val top = at[1]
        val column = HomeHarness.descendants(card).filterIsInstance<FitColumn>().first()
        for (i in 0 until column.inner.childCount) {
            val v = column.inner.getChildAt(i)
            if (v.visibility != View.VISIBLE || v.height == 0) continue
            v.getLocationOnScreen(at)
            inside.set(0, at[1] - top, 1, at[1] - top + (v.height * column.fit * card.scaleY).toInt())
            assertTrue("$what: part $i is at ${inside.top}..${inside.bottom} of ${card.height * card.scaleY}", inside.top >= 2 && inside.bottom <= card.height * card.scaleY - 2)
        }
        // Against the standard size: words set larger may shrink back by as much.
        assertTrue("$what is drawn at ${column.fit} of $text%", column.fit * text / 100f >= 0.7f)
    }

    /** The widget alone, as it is now: a whole Home would first put today's words back. */
    private fun picture(card: WidgetCard, name: String) {
        val bitmap = android.graphics.Bitmap.createBitmap(card.width, card.height, android.graphics.Bitmap.Config.ARGB_8888)
        card.draw(android.graphics.Canvas(bitmap).apply { drawColor(0xFF070B0F.toInt()) })
        java.io.File(System.getProperty("launcher.screens.dir") ?: "build/screens").apply { mkdirs() }.resolve("$name.png").outputStream()
            .use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** RB3's TV reports its processor speed: a line more than the emulators have, and the widget's title and last bar were cut (2026-12-31). */
    @Test
    fun everyWidgetsWordsFitInsideIt() {
        val gb = 1024L * 1024 * 1024
        val rb3 = DeviceStats.Snapshot(1024, 1843, 1200, null, 3, 1, storageUsed = 0.66f, storageFreeBytes = 29 * gb / 10)
        val worst = rb3.copy(tempC = 61f, thermal = android.os.PowerManager.THERMAL_STATUS_SEVERE)
        val long = WidgetContent("Scores · NBA · Live", "Trail Blazers 118 – 121 Timberwolves", List(3) { "Next Buffalo Sabres 3 – 3 Florida Panthers · on ESPN+, KONG and KJZZ-TV" })
        for ((place, hubLook) in listOf(WidgetPlace.FREE to HubLook.SHAPES) + HubLook.entries.map { WidgetPlace.HUB to it })
            home(hub().copy(widgetPlace = place, hubLook = hubLook, widgets = listOf(WidgetKind.STATS, WidgetKind.SCORES, WidgetKind.UP_NEXT))) { activity ->
                for (size in listOf(WidgetSize.SMALL, WidgetSize.MEDIUM, WidgetSize.WIDE)) for (text in listOf(100, WidgetLook.TEXT.max())) {
                    change(activity) { it.copy(widgetLooks = listOf(WidgetKind.STATS, WidgetKind.SCORES, WidgetKind.UP_NEXT).associateWith { WidgetLook(size = size, text = text) }) }
                    for ((name, content) in listOf("rb3" to Widgets.stats(activity, rb3), "worst" to Widgets.stats(activity, worst), "long" to long)) {
                        val cards = if (name == "long") listOf(WidgetKind.SCORES, WidgetKind.UP_NEXT) else listOf(WidgetKind.STATS)
                        cards.forEach { card(activity, it).show(content) }
                        org.robolectric.shadows.ShadowLooper.idleMainLooper()
                        if (text == 100 && size == WidgetSize.MEDIUM) HomeHarness.render(activity, "fit-$name-${place.name.lowercase()}-${hubLook.name.lowercase()}")
                        // Home's own tick may have put today's words back while it was drawn.
                        cards.forEach { card(activity, it).show(content) }
                        org.robolectric.shadows.ShadowLooper.idleMainLooper()
                        assertTrue(cards.all { card(activity, it).contentDescription.contains(content.headline) })
                        cards.forEach { wordsFit(card(activity, it), "$name $it $place $hubLook $size $text%", text) }
                        if (name != "long" && size == WidgetSize.MEDIUM && text == 100) picture(card(activity, WidgetKind.STATS), "card-$name-${place.name.lowercase()}-${hubLook.name.lowercase()}")
                    }
                }
            }
    }

    /** Words that got smaller to fit are full size again once there is room. */
    @Test
    fun wordsGrowBackWhenThereIsRoom() = home(hub().copy(widgets = listOf(WidgetKind.UP_NEXT))) { activity ->
        val card = card(activity, WidgetKind.UP_NEXT)
        fun size(headline: String): Float {
            card.show(WidgetContent("Up next", headline, listOf("Live games and shows land here")))
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            return HomeHarness.descendants(card).filterIsInstance<TextView>().first { it.text.toString() == headline }.textSize
        }
        val full = size("Hockey")
        assertEquals(26 * activity.resources.displayMetrics.density, full, 1.5f)
        assertTrue(size("Portland Trail Blazers at Minnesota Timberwolves") < full)
        assertEquals(full, size("Hockey"), 0.5f)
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
    @Test @Config(qualifiers = "+it") fun weatherDrawsInItalian() = weatherSizes("it")
    @Test @Config(qualifiers = "+nl") fun weatherDrawsInDutch() = weatherSizes("nl")
    @Test @Config(qualifiers = "+pl") fun weatherDrawsInPolish() = weatherSizes("pl")
    @Test @Config(qualifiers = "+sv") fun weatherDrawsInSwedish() = weatherSizes("sv")
    @Test @Config(qualifiers = "+da") fun weatherDrawsInDanish() = weatherSizes("da")
    @Test @Config(qualifiers = "+nb") fun weatherDrawsInNorwegian() = weatherSizes("nb")
    @Test @Config(qualifiers = "+tr") fun weatherDrawsInTurkish() = weatherSizes("tr")

    @Test
    fun weatherSaysSoWhenItIsOffOrHasNoReading() = home(hub().copy(weather = false, widgets = listOf(WidgetKind.WEATHER))) { activity ->
        assertTrue(seen(card(activity, WidgetKind.WEATHER)).contains(activity.getString(R.string.widget_weather_off)))
        activity.getSharedPreferences("weather", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        change(activity) { it.copy(weather = true) }
        // A zone that names a city, whatever the computer running this is set to (GitHub's are on UTC).
        val zone = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/London"))
            activity.updateHomeWidgets(listOf(card(activity, WidgetKind.WEATHER)))
            assertTrue(seen(card(activity, WidgetKind.WEATHER)).contains(activity.getString(R.string.weather_location_looking)))
        } finally {
            java.util.TimeZone.setDefault(zone)
        }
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
    fun everyWidgetHasAPageAndResetPutsItBack() = home(hub().copy(widgets = WidgetKind.entries.take(WidgetKind.MAX))) { activity ->
        for (kind in WidgetKind.entries) {
            val plain = activity.widgetPage(kind)
            assertTrue("$kind", plain.items.size in 3..18)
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
