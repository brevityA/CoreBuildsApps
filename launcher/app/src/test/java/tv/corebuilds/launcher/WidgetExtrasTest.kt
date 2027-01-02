package tv.corebuilds.launcher

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** Countdown, Photos and App shortcuts: what they show, what OK and the arrows do on them, and what is saved. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetExtrasTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val zone = ZoneId.of("America/Chicago")
    private val newOnes = listOf(WidgetKind.COUNTDOWN, WidgetKind.PHOTOS, WidgetKind.APPS)

    @Before fun tv() = HomeHarness.prepareTv()

    private fun saved() = LauncherPreferences.readSettings(app)
    private fun hub() = saved().copy(homeLayout = HomeLayout.ROWS, showWidgets = true, widgets = newOnes, widgetPlace = WidgetPlace.HUB)

    private fun home(settings: HomeSettings = hub(), body: (LauncherActivity) -> Unit) {
        LauncherPreferences.saveSettings(app, settings)
        ActivityScenario.launch(LauncherActivity::class.java).use { s ->
            s.onActivity { a -> HomeHarness.waitForApps(a); HomeHarness.settle(); body(a) }
        }
    }

    private fun change(a: LauncherActivity, to: (HomeSettings) -> HomeSettings) { a.updateSettings { to(it) }; HomeHarness.waitForApps(a); HomeHarness.settle() }
    private fun card(a: LauncherActivity, kind: WidgetKind) = a.navRows.flatMap { it.cards }.filterIsInstance<WidgetCard>().first { it.widget == kind }
    private fun words(c: WidgetCard) = HomeHarness.descendants(c).filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }.toList()
    private fun waitFor(what: String, test: () -> Boolean) {
        repeat(200) { if (test()) return; Thread.sleep(20); ShadowLooper.idleMainLooper() }
        assertTrue(what, test())
    }

    private fun jpeg(colour: Int) = ByteArrayOutputStream().also { o ->
        Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }.compress(Bitmap.CompressFormat.JPEG, 95, o)
    }.toByteArray()

    private fun drawn(c: WidgetCard) = Bitmap.createBitmap(c.width, c.height, Bitmap.Config.ARGB_8888).also { c.draw(Canvas(it).apply { drawColor(0xFF070B0F.toInt()) }) }
    private fun keep(c: WidgetCard, name: String) = File(System.getProperty("launcher.screens.dir") ?: "build/screens").apply { mkdirs() }.resolve("$name.png").outputStream()
        .use { drawn(c).compress(Bitmap.CompressFormat.PNG, 100, it) }.let { }

    private fun at(y: Int, m: Int, d: Int, h: Int = 0, min: Int = 0) = ZonedDateTime.of(y, m, d, h, min, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun aDateComesRoundEveryYear() {
        val birthday = Countdown(Countdown.To.DATE, month = 3, day = 9, hour = 18)
        assertEquals(at(2027, 3, 9, 18), birthday.date(at(2027, 1, 1), zone))
        // All that day it is today's, also past the hour; the day after, next year's.
        assertEquals(at(2027, 3, 9, 18), birthday.date(at(2027, 3, 9, 23, 59), zone))
        assertEquals(at(2028, 3, 9, 18), birthday.date(at(2027, 3, 10), zone))
        val leap = Countdown(Countdown.To.DATE, month = 2, day = 29)
        assertEquals(at(2027, 2, 28), leap.date(at(2027, 1, 1), zone))
        assertEquals(at(2028, 2, 29), leap.date(at(2027, 3, 1), zone))
        // 2 AM does not happen on the day the clocks go forward: the next hour does.
        assertEquals(at(2027, 3, 14, 3), Countdown(Countdown.To.DATE, month = 3, day = 14, hour = 2).date(at(2027, 3, 1), zone))
    }

    @Test
    fun theTimeLeftIsRoundedUpToTheMinute() {
        val m = 60_000L
        fun left(ms: Long) = countdownLeft(app, ms, 0L)
        assertEquals(listOf("1m", "1m", "2m", "59m", "1h 0m", "2h 14m", "23h 59m", "1 day", "1d 3h", "12 days"),
            listOf(1L, m, m + 1, 59 * m, 60 * m, 134 * m, 1439 * m, 1440 * m, (24 + 3) * 60 * m + 5 * m - 5 * m, 12 * 1440 * m).map(::left))
    }

    @Test
    fun whatIsSavedComesBackAndBrokenTextIsTheDefault() {
        for (c in listOf(Countdown(), Countdown(Countdown.To.DATE, 0, 2, 29, 23, "Mum; 60!"), Countdown(Countdown.To.PICKED, 1_800_000_000_000L, name = "Bulls vs Heat")))
            assertEquals(c, Countdown.parse(c.stored()))
        for (bad in listOf(null, "", ";", "DATE", "X;y;z;;;", ";;;;;")) assertEquals("$bad", Countdown(), Countdown.parse(bad))
        assertEquals(Countdown(Countdown.To.DATE, 0, 2, 1, 0, "n"), Countdown.parse("DATE;0;2;30;24;n"))
        val p = WidgetPhotos(listOf("widget-1.jpg", "widget-22.jpg"), 15)
        assertEquals(p, WidgetPhotos.parse(p.stored()))
        assertEquals(WidgetPhotos(listOf("widget-1.jpg")), WidgetPhotos.parse("7;widget-1.jpg+../x.jpg+widget-1.jpg"))
        for (bad in listOf(null, "", ";", "a;b")) assertEquals("$bad", WidgetPhotos(), WidgetPhotos.parse(bad))
        val s = hub().copy(countdown = Countdown(Countdown.To.DATE, 0, 12, 25, 8, "Christmas"), widgetPhotos = p, widgetApps = listOf("a.b", "c.d"))
        LauncherPreferences.saveSettings(app, s)
        assertEquals(s, saved())
        // What they show is this TV's: a look sent to another one leaves it out.
        for (key in listOf("widget_countdown", "widget_photos", "widget_apps", "widget_countdown_2", "widget_photos_3", "widget_apps_2")) assertFalse(key, LookShare.isLookKey(key))
    }

    /** What 0.15 wrote is read as it was, and one Home with no copies writes the same keys as before. */
    @Test
    fun copiesAreSavedBesideTheFirstAndLeaveItAlone() {
        val prefs = app.getSharedPreferences(LauncherPreferences.FILE, android.content.Context.MODE_PRIVATE)
        val first = hub().copy(countdown = Countdown(Countdown.To.DATE, 0, 12, 25, 8, "Christmas"), widgetPhotos = WidgetPhotos(listOf("widget-1.jpg"), 15), widgetApps = listOf("a.b"))
        LauncherPreferences.saveSettings(app, first)
        val before = prefs.all.toMap()
        assertEquals(emptyList<String>(), before.keys.filter { it.startsWith("widget_") && (it.endsWith("_2") || it.endsWith("_3")) })
        val three = first.copy(widgets = newOnes + WidgetKind.COUNTDOWN_2 + WidgetKind.PHOTOS_2 + WidgetKind.APPS_3)
            .withCountdown(WidgetKind.COUNTDOWN_2, Countdown(Countdown.To.DATE, 0, 3, 9, 0, "Mum"))
            .withPhotos(WidgetKind.PHOTOS_2, WidgetPhotos(listOf("widget-2.jpg"), 60)).withApps(WidgetKind.APPS_3, listOf("c.d"))
        LauncherPreferences.saveSettings(app, three)
        assertEquals(three, saved())
        for ((k, v) in before) if (k != "widgets") assertEquals(k, v, prefs.all[k])
        // Put back as they came, nothing of them stays.
        LauncherPreferences.saveSettings(app, first)
        assertEquals(before, prefs.all.toMap())
        // An older Core drops the names it does not know, as this one does.
        assertEquals(listOf(WidgetKind.CLOCK, WidgetKind.COUNTDOWN), WidgetKind.parse("CLOCK,COUNTDOWN,COUNTDOWN_9"))
    }

    @Test
    fun eachCopyHasItsOwnContentsAndName() {
        val now = System.currentTimeMillis()
        val two = hub().copy(widgets = newOnes + listOf(WidgetKind.COUNTDOWN_2, WidgetKind.APPS_2), countdown = Countdown(Countdown.To.DATE, 0, 12, 25, 0, "Christmas"))
        home(two.withCountdown(WidgetKind.COUNTDOWN_2, Countdown(Countdown.To.DATE, 0, 3, 9, 0, "Mum"))) { a ->
            assertTrue(words(card(a, WidgetKind.COUNTDOWN)).any { "Christmas" in it })
            assertTrue(words(card(a, WidgetKind.COUNTDOWN_2)).any { "Mum" in it })
            assertEquals("the card does not count itself", a.countdownContent(now).eyebrow, a.countdownContent(now, WidgetKind.COUNTDOWN_2).eyebrow)
            assertEquals("Countdown 2", Widgets.name(a, WidgetKind.COUNTDOWN_2))
            // Choosing an app for the second leaves the first's alone.
            val first = a.widgetApps()
            a.widgetAppsPage(WidgetKind.APPS_2).items.first { !it.selected }.onSelect()
            assertEquals(first, a.widgetApps())
            assertEquals(first.size + 1, a.widgetApps(WidgetKind.APPS_2).size)
            // Resetting the second does not reach the first.
            change(a) { it.withoutContents(WidgetKind.COUNTDOWN_2) }
            assertEquals("Christmas", a.state.settings.countdown.name)
            assertEquals(Countdown(), a.state.settings.countdownOf(WidgetKind.COUNTDOWN_2))
        }
    }

    @Test
    fun aCopysPicturesAreItsOwnAndAreKept() = home(hub().copy(widgets = newOnes + WidgetKind.PHOTOS_2)) { a ->
        a.addPhotos(WidgetKind.PHOTOS_2, listOf({ jpeg(0xFF2266AA.toInt()) }))
        waitFor("added") { a.state.settings.photosOf(WidgetKind.PHOTOS_2).names.size == 1 }
        assertTrue(a.state.settings.widgetPhotos.names.isEmpty())
        val file = File(app.filesDir, "custom_art/" + a.state.settings.photosOf(WidgetKind.PHOTOS_2).names.single())
        WidgetPictures.fresh.clear()
        a.sweepPictures()
        repeat(20) { Thread.sleep(10); ShadowLooper.idleMainLooper() }
        assertTrue("the clean-up knows the copy's pictures", file.exists())
        waitFor("shown") { card(a, WidgetKind.PHOTOS_2).photoName == file.name }
        assertNull(card(a, WidgetKind.PHOTOS).photoName)
    }

    @Test
    fun anotherGoesBesideItsSiblingUntilThreeOrHomeIsFull() = home(hub().copy(widgets = listOf(WidgetKind.COUNTDOWN, WidgetKind.CLOCK))) { a ->
        fun add() = a.anotherWidgetItems(listOf(WidgetKind.COUNTDOWN)).singleOrNull()?.onSelect?.invoke()
        add()
        assertEquals(listOf(WidgetKind.COUNTDOWN, WidgetKind.COUNTDOWN_2, WidgetKind.CLOCK), a.state.settings.widgets)
        add()
        assertEquals(listOf(WidgetKind.COUNTDOWN, WidgetKind.COUNTDOWN_2, WidgetKind.COUNTDOWN_3, WidgetKind.CLOCK), a.state.settings.widgets)
        assertTrue("three is all", a.anotherWidgetItems(a.state.settings.widgets).isEmpty())
        // The place a removed one leaves is used again.
        change(a) { it.copy(widgets = it.widgets - WidgetKind.COUNTDOWN_2) }
        add()
        assertTrue(WidgetKind.COUNTDOWN_2 in a.state.settings.widgets)
        change(a) { it.copy(widgets = WidgetKind.entries.take(WidgetKind.MAX)) }
        add()
        assertEquals(WidgetKind.MAX, a.state.settings.widgets.size)
        // The switches elsewhere that put a widget on Home keep to it too.
        val full = WidgetKind.entries.filter { it != WidgetKind.SCORES && it != WidgetKind.RADIO }.take(WidgetKind.MAX)
        change(a) { it.copy(widgets = full) }
        Scores.setEnabled(a, true)
        a.scoresPage().items.first { it.title == a.getString(R.string.scores_widget) }.onSelect()
        a.radioAppPage().items.first().onSelect()
        assertEquals(full, a.state.settings.widgets)
    }

    @Test
    fun tenWidgetsWithCopiesStayOnScreen() = home(hub().copy(widgets = listOf(WidgetKind.CLOCK) + WidgetKind.entries.filter { it.base in newOnes })) { a ->
        val cards = a.state.settings.widgets.map { card(a, it) }
        assertEquals(10, cards.size)
        for (c in cards) assertTrue("${c.widget}", c.width > 0 && c.left >= 0 && c.right <= (c.parent as android.view.View).width)
        for (i in cards.indices) for (j in 0 until i) { val (x, y) = cards[i] to cards[j]
            assertFalse("${x.widget} over ${y.widget}", x.left < y.right && y.left < x.right && x.top < y.bottom && y.top < x.bottom) }
    }

    @Test
    fun picturesTakeTurnsAndMissingOnesArePassedOver() {
        val p = WidgetPhotos(listOf("a", "b", "c"), 5)
        assertEquals(listOf("a", "a", "b", "c", "a"), listOf(0L, 4, 5, 10, 15).map { p.at(it * 60_000L, 0) })
        assertEquals("c", p.at(0, 2)); assertEquals("c", p.at(0, -1))
        assertEquals("c", p.at(5 * 60_000L, 0, setOf("b")))
        assertNull(p.at(0, 0, setOf("a", "b", "c")))
        assertNull(WidgetPhotos().at(0, 3))
    }

    private fun shows(vararg starts: Pair<String, Long>, live: String? = null) = listOf(AppChannel(1, HomeHarness.ALL_APPS.first().pkg, "Live", starts.mapIndexed { i, (title, at) ->
        WatchItem(i + 1L, title, null, null, null, 0, 0, HomeHarness.ALL_APPS.first().pkg, "test://$i", null, live = title == live, startMs = at)
    }))

    @Test
    fun okOnTheClockOpensItsPage() = home { a ->
        a.widgetClicked(WidgetKind.CLOCK); HomeHarness.settle()
        assertTrue(HomeHarness.descendants(a.window.decorView).filterIsInstance<SidePanel>().single().isOpen)
    }

    @Test
    fun countdownGoesToTheNextShowAPickedOneOrADate() = home { a ->
        val now = System.currentTimeMillis()
        val hour = 3_600_000L
        fun head() = a.countdownContent(System.currentTimeMillis())
        assertEquals(app.getString(R.string.countdown_nothing), head().headline)
        a.showChannels(shows("On now" to now - hour, "Soon" to now + 2 * hour + 30_000, "Later" to now + 26 * hour, live = "On now")); HomeHarness.settle()
        assertEquals("Soon", head().lines.first())
        assertTrue(words(card(a, WidgetKind.COUNTDOWN)).toString(), "Soon" in words(card(a, WidgetKind.COUNTDOWN)))
        keep(card(a, WidgetKind.COUNTDOWN), "extras-countdown")
        fun row(title: Int) = a.widgetPage(WidgetKind.COUNTDOWN).items.first { it.title == app.getString(title) }
        row(R.string.countdown_pick).onSelect(); HomeHarness.settle()
        change(a) { it.copy(countdown = Countdown(Countdown.To.PICKED, now + 26 * hour, name = "Later")) }
        assertEquals("Later", head().lines.first())
        // The feed moves it an hour: the widget follows. The feed drops it: its name and start are kept.
        a.showChannels(shows("Soon" to now + 2 * hour, "Later" to now + 27 * hour)); HomeHarness.settle()
        assertEquals(countdownLeft(app, now + 27 * hour, now), a.countdownContent(now).headline)
        a.showChannels(shows("Soon" to now + 2 * hour)); HomeHarness.settle()
        assertEquals("Later", head().lines.first())
        // Started, then long over: back to what is next.
        assertEquals(app.getString(R.string.countdown_started), a.countdownContent(now + 27 * hour).headline)
        assertTrue(a.countdownContent(now + 27 * hour).live)
        change(a) { it.copy(countdown = it.countdown.copy(at = now - Countdown.STARTED_MS - 1)) }
        assertEquals("Soon", head().lines.first())
        change(a) { it.copy(countdown = Countdown(Countdown.To.DATE, month = 12, day = 25, name = "Christmas")) }
        assertEquals("Christmas", head().lines.first())
        // A month with fewer days takes the day with it.
        change(a) { it.copy(countdown = it.countdown.copy(month = 1, day = 31)) }
        row(R.string.countdown_month).onDirection!!(android.view.View.FOCUS_RIGHT)
        assertEquals(2 to 29, saved().countdown.let { it.month to it.day })
        row(R.string.widget_reset).onSelect()
        assertEquals(Countdown(), saved().countdown)
    }

    @Test
    fun photosShowTurnAndComeOff() = home { a ->
        val c = card(a, WidgetKind.PHOTOS)
        assertTrue(words(c).toString(), app.getString(R.string.photos_none) in words(c))
        val colours = listOf(0xFFD02020.toInt(), 0xFF20A040.toInt(), 0xFF2040D0.toInt())
        a.addPhotos(WidgetKind.PHOTOS, colours.map { { jpeg(it) } } + listOf { ByteArray(10) })
        waitFor("added") { saved().widgetPhotos.names.size == 3 }
        waitFor("shown") { card(a, WidgetKind.PHOTOS).let { it.photoName != null && words(it).isEmpty() } }
        HomeHarness.settle()
        fun middle() = drawn(card(a, WidgetKind.PHOTOS)).let { it.getPixel(it.width / 2, it.height / 2) }
        fun near(p: Int) = colours.indexOfFirst { q -> listOf(16, 8, 0).all { kotlin.math.abs((p shr it and 255) - (q shr it and 255)) < 24 } }
        keep(card(a, WidgetKind.PHOTOS), "extras-photos")
        val seen = ArrayList<Int>()
        repeat(3) {
            seen += near(middle())
            val was = card(a, WidgetKind.PHOTOS).photoName
            a.widgetClicked(WidgetKind.PHOTOS)
            waitFor("next") { card(a, WidgetKind.PHOTOS).photoName != was && near(middle()) != seen.last() && near(middle()) >= 0 }
        }
        assertEquals("$seen", setOf(0, 1, 2), seen.toSet())
        // One whose file is gone is passed over; with none left it says so again.
        val kept = saved().widgetPhotos.names.last()
        val names = listOf("widget-1.jpg", "widget-2.jpg", kept)
        change(a) { it.copy(widgetPhotos = it.widgetPhotos.copy(names = names)) }
        waitFor("the one that is there") { card(a, WidgetKind.PHOTOS).let { it.photoName == kept && near(middle()) >= 0 } }
        a.widgetClicked(WidgetKind.PHOTOS)
        waitFor("still there") { card(a, WidgetKind.PHOTOS).let { it.photoName == kept && words(it).isEmpty() } }
        change(a) { it.copy(widgetPhotos = it.widgetPhotos.copy(names = names.dropLast(1))) }
        waitFor("none left") { app.getString(R.string.photos_none) in words(card(a, WidgetKind.PHOTOS)) }
        a.photosPage().items.last().onSelect()
        assertEquals(names.take(1), saved().widgetPhotos.names)
    }

    /** What the TV's file picker hands back: several at once, or one the plain way. */
    @Test
    fun picturesPickedOnTheTvAreAdded() = home { a ->
        val from = org.robolectric.Shadows.shadowOf(a.contentResolver)
        val uris = List(3) { android.net.Uri.parse("content://pictures/$it") }
        uris.forEachIndexed { i, u -> from.registerInputStream(u, jpeg(0xFF202020.toInt() + i * 0x404040).inputStream()) }
        fun picked(data: android.content.Intent) {
            a.pendingArtApp = LauncherActivity.WIDGET_ART + WidgetKind.PHOTOS.name
            LauncherActivity::class.java.getDeclaredMethod("onActivityResult", Int::class.java, Int::class.java, android.content.Intent::class.java)
                .apply { isAccessible = true }.invoke(a, LauncherActivity.REQUEST_PICK_IMAGE, android.app.Activity.RESULT_OK, data)
        }
        picked(android.content.Intent().apply {
            clipData = android.content.ClipData.newRawUri("", uris[0]).apply { addItem(android.content.ClipData.Item(uris[1])) }
        })
        waitFor("two") { saved().widgetPhotos.names.size == 2 }
        picked(android.content.Intent().setData(uris[2]))
        waitFor("one more") { saved().widgetPhotos.names.size == 3 }
    }

    /** Saved in the same millisecond they had one name, and the last one was all of them; and a sweep meanwhile took the ones not added yet. */
    @Test
    fun picturesSavedTogetherAllStay() {
        WidgetPictures.fresh.clear()
        val names = List(8) { WidgetPictures.save(app, jpeg(0xFF000000.toInt() or it * 30)) }
        assertEquals(8, names.filterNotNull().distinct().size)
        WidgetPictures.sweep(app) { false }
        assertTrue(names.all { File(File(app.filesDir, "custom_art"), it!!).isFile })
        WidgetPictures.fresh.clear()
    }

    /** A picture taken off goes from the disk once Undo no longer has it; the ones in use stay. */
    @Test
    fun picturesInUseAreNeverSweptAway() = home { a ->
        a.addPhotos(WidgetKind.PHOTOS, listOf({ jpeg(-1) }, { jpeg(0xFF000000.toInt()) }))
        waitFor("added") { saved().widgetPhotos.names.size == 2 }
        val dir = File(app.filesDir, "custom_art")
        val stray = File(dir, "widget-7.jpg").apply { writeText("x") }
        a.takeWidgetPicture(WidgetKind.APPS) { jpeg(0xFF336699.toInt()) }
        waitFor("swept") { !stray.exists() }
        assertTrue(saved().widgetPhotos.names.all { File(dir, it).isFile })
    }

    @Test
    fun theArrowsGoThroughTheAppsBeforeTheyLeave() = home { a ->
        val six = a.apps.take(6).map { it.packageName }
        change(a) { it.copy(widgets = listOf(WidgetKind.CLOCK, WidgetKind.APPS, WidgetKind.STATS), widgetApps = six) }
        val c = card(a, WidgetKind.APPS)
        keep(c, "extras-apps")
        card(a, WidgetKind.CLOCK).requestFocus()
        fun key(k: Int): String? { HomeHarness.press(a, k); HomeHarness.settle(); return (HomeHarness.focused(a) as? WidgetCard)?.let { it.app?.packageName ?: it.widget.name } }
        val right = KeyEvent.KEYCODE_DPAD_RIGHT; val left = KeyEvent.KEYCODE_DPAD_LEFT
        assertEquals(listOf(six[0], six[1], six[2], "STATS"), List(4) { key(right) })
        assertEquals(listOf(six[2], six[1]), List(2) { key(left) })
        assertEquals(six[4], key(KeyEvent.KEYCODE_DPAD_DOWN))
        keep(c, "extras-apps-focus")
        assertTrue(c.contentDescription.toString(), a.apps[4].label in c.contentDescription)
        assertEquals(six[1], key(KeyEvent.KEYCODE_DPAD_UP))
        key(KeyEvent.KEYCODE_DPAD_DOWN); HomeHarness.press(a, KeyEvent.KEYCODE_DPAD_DOWN); HomeHarness.settle()
        assertFalse("down off the last line leaves", HomeHarness.focused(a) is WidgetCard)
        c.requestFocus()
        // In another order, then off and on again: the chosen app stays chosen.
        val chosen = c.app!!.packageName
        assertTrue(chosen != six[0])
        change(a) { it.copy(widgetApps = six.reversed()) }
        assertEquals(chosen, c.app!!.packageName)
        change(a) { it.copy(widgets = listOf(WidgetKind.CLOCK)) }
        change(a) { it.copy(widgets = listOf(WidgetKind.CLOCK, WidgetKind.APPS)) }
        assertTrue(card(a, WidgetKind.APPS) !== c)
        assertEquals(chosen, card(a, WidgetKind.APPS).app!!.packageName)
        card(a, WidgetKind.APPS).performClick(); HomeHarness.settle()
        var opened = org.robolectric.Shadows.shadowOf(app).nextStartedActivity
        repeat(100) { if (opened == null) { Thread.sleep(10); ShadowLooper.idleMainLooper(); ShadowLooper.runUiThreadTasksIncludingDelayedTasks(); opened = org.robolectric.Shadows.shadowOf(app).nextStartedActivity } }
        assertEquals(chosen, opened?.component?.packageName)
    }

    /** The ring of the first app was cut off on the left (emulator, 2027-01-01): its side is the leftmost thing drawn, and whole. */
    @Test
    fun theChosenAppsRingIsWholeAtEveryEdge() = home { a ->
        val six = a.apps.take(6).map { it.packageName }
        for (count in 1..6) {
            change(a) { it.copy(widgets = WidgetKind.entries.take(3) + WidgetKind.APPS, widgetApps = six.take(count)) }
            val grid = HomeHarness.descendants(card(a, WidgetKind.APPS)).filterIsInstance<AppGrid>().first()
            if (count == 6) assertEquals(3, grid.cols)
            grid.lit = true
            grid.ringColour = 0xFFFF00FF.toInt()
            for (pkg in six.take(count)) {
                grid.choose(pkg)
                val b = Bitmap.createBitmap(grid.width, grid.height, Bitmap.Config.ARGB_8888).also { grid.draw(Canvas(it)) }
                fun ring(x: Int, y: Int) = b.getPixel(x, y) == 0xFFFF00FF.toInt()
                val xs = (0 until b.width).filter { x -> (0 until b.height).any { ring(x, it) } }
                val ys = (0 until b.height).filter { y -> (0 until b.width).any { ring(it, y) } }
                val w = xs.last() - xs.first(); val h = ys.last() - ys.first()
                val midX = (xs.first() + xs.last()) / 2; val midY = (ys.first() + ys.last()) / 2
                val thick = app.resources.displayMetrics.density * 1.5f
                fun run(at: (Int) -> Boolean, from: Int, step: Int) = generateSequence(from) { it + step }.takeWhile(at).count()
                val sides = listOf(run({ it < b.width && ring(it, midY) }, xs.first(), 1), run({ it >= 0 && ring(it, midY) }, xs.last(), -1),
                    run({ it < b.height && ring(midX, it) }, ys.first(), 1), run({ it >= 0 && ring(midX, it) }, ys.last(), -1))
                assertTrue("$count apps, $pkg: sides $sides of $w x $h", sides.all { it >= thick })
            }
        }
    }

    @Test
    fun theFirstFavouritesStandInUntilAppsAreChosen() = home { a ->
        assertEquals(a.favouritesShown().filter { f -> a.apps.any { it.packageName == f } }.take(6), a.widgetApps().map { it.packageName })
        change(a) { it.copy(widgetApps = listOf("gone.app", a.apps[3].packageName, a.apps[1].packageName)) }
        assertEquals(listOf(a.apps[3].packageName, a.apps[1].packageName), a.widgetApps().map { it.packageName })
        fun row(label: String) = a.widgetAppsPage().items.first { it.title == label }
        row(a.apps[1].label).onSelect()
        // The last one stays: with none the favourites would come back.
        row(a.apps[3].label).onSelect()
        assertEquals(listOf(a.apps[3].packageName), saved().widgetApps)
        repeat(8) { a.widgetAppsPage().items.last().onSelect() }
        assertEquals(6, saved().widgetApps.size)
    }

    /** Every box, look and size, above the rows and free, on dark and light cards: drawn, and the grid keeps to its card. */
    @Test
    fun everyLookAndSizeDraws() {
        for (tone in listOf(SurfaceTone.DARK, SurfaceTone.LIGHT)) for (look in HubLook.entries) for (place in WidgetPlace.entries)
            home(hub().let { it.copy(hubLook = look, widgetPlace = place, style = it.style.copy(surface = tone)) }) { a ->
                for (size in listOf(WidgetSize.SMALL, WidgetSize.MEDIUM, WidgetSize.WIDE)) {
                    change(a) { it.copy(widgetLooks = newOnes.associateWith { WidgetLook(size = size) }) }
                    for (kind in newOnes) drawn(card(a, kind))
                    if (look == HubLook.SHAPES && place == WidgetPlace.HUB) HomeHarness.render(a, "extras-${tone.name}-${size.name}".lowercase())
                }
                assertTrue(card(a, WidgetKind.PHOTOS).showsEdge)
            }
    }
}
