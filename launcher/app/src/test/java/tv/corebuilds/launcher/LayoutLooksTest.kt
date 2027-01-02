package tv.corebuilds.launcher

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.view.View
import android.view.ViewGroup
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Control Room's arrangements, and the settings each of Core's own layouts has. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LayoutLooksTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val pkg = HomeHarness.ALL_APPS.first().pkg

    @Before fun tv() = HomeHarness.prepareTv()
    @After fun clear() { WatchNext.artCache.evictAll(); WatchNext.bigCache.evictAll(); HomeStage.shape = TileShape.CUT }

    private fun picture(w: Int, h: Int, a: Int, b: Int): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), a, b, Shader.TileMode.CLAMP) }
        val c = Canvas(it)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null; p.color = 0x55FFFFFF
        c.drawCircle(w * 0.72f, h * 0.35f, h * 0.22f, p)
    }

    private val games = System.currentTimeMillis().let { now ->
        listOf(-30 to "Harbour City v Northgate", 75 to "Copper Valley v Rivermouth", 150 to "Late Show: The Signal").mapIndexed { i, (min, title) ->
            WatchItem(i + 1L, title, null, null, null, 0, 0, pkg, "test://$i", null, live = min <= 0, startMs = now + min * 60_000L)
        }
    }
    private val watched = listOf(WatchItem(9, "The Long Tide", "1", "6", "The Eye", 23 * 60_000L, 57 * 60_000L, HomeHarness.ALL_APPS[1].pkg, "test://9", null,
        engagedMs = System.currentTimeMillis() - 50 * 60_000L))

    private fun save(layout: HomeLayout, look: StageLook) = LauncherPreferences.saveSettings(app,
        LauncherPreferences.readSettings(app).let { it.copy(homeLayout = layout, layoutLooks = it.layoutLooks.with(layout, look)) })

    private fun home(layout: HomeLayout, look: StageLook = StageLook(), shows: Boolean = true, body: (LauncherActivity) -> Unit) {
        listOf(0xFF7C2D12 to 0xFFF59E0B, 0xFF1E3A8A to 0xFF22D3EE, 0xFF4C1D95 to 0xFFDB2777).forEachIndexed { i, (a, b) -> WatchNext.artCache.put("test://$i", picture(640, 360, a.toInt(), b.toInt())) }
        WatchNext.artCache.put("test://9", picture(640, 360, 0xFF064E3B.toInt(), 0xFF84CC16.toInt()))
        WatchNext.bigCache.put("test://0", picture(1280, 720, 0xFF7C2D12.toInt(), 0xFFF59E0B.toInt()))
        save(layout, look)
        ActivityScenario.launch(LauncherActivity::class.java).use { s ->
            s.onActivity { a ->
                HomeHarness.waitForApps(a, expectCards = false)
                if (shows) { a.showWatching(watched); a.showChannels(listOf(AppChannel(1, pkg, "Live", games))) }
                HomeHarness.settle()
                body(a)
            }
        }
    }

    private fun stage(a: LauncherActivity) = a.homeStage!!
    private fun places(st: HomeStage) = HomeHarness.descendants(st).filter { it.isFocusable && it.isShown && it is HomeStage.Keyed }.toList()
    private fun box(v: View, root: ViewGroup) = Rect(0, 0, v.width, v.height).also { root.offsetDescendantRectToMyCoords(v, it) }

    @Test
    fun whatIsStoredComesBackAndRubbishIsTheDefault() {
        val look = StageLook(Arrange.WIDE, 2, 1, false, TileShape.ROUND, 5, false, false, false, true, false, false, setOf(WidgetKind.STATS, WidgetKind.CLOCK))
        val all = LayoutLooks().with(HomeLayout.CONTROL_ROOM, look).with(HomeLayout.HIVE, StageLook(headline = false))
        assertEquals(all, LayoutLooks.parse(all.stored()))
        assertEquals(look, LayoutLooks.parse(all.stored()).of(HomeLayout.CONTROL_ROOM))
        assertEquals(StageLook(), LayoutLooks.parse(all.stored()).of(HomeLayout.NOW_LINE))
        // Every field is stored: a new one left out of stored() would be lost at the next start.
        assertEquals(13, look.stored().split(',').size)
        for (bad in listOf(null, "", ";;", "CONTROL_ROOM", ":x", "ROWS:next=1", "CONTROL_ROOM:next=99,arrange=UP,apps=7,sides=0,shape=,barTop=yes,off=RADIO+X", "NOPE:next=1"))
            assertEquals("$bad", LayoutLooks(), LayoutLooks.parse(bad))
        // Put back to the defaults, nothing is left behind to read as changed.
        assertEquals(LayoutLooks(), LayoutLooks().with(HomeLayout.HIVE, look).with(HomeLayout.HIVE, StageLook()))
    }

    @Test
    fun aTvThatUpdatesStartsAtTheDefaultsAndAProfileCarriesItsOwn() {
        save(HomeLayout.CONTROL_ROOM, StageLook(arrange = Arrange.WIDE))
        val mine = SettingsSnapshot.take(app, SettingsSnapshot.FILES)
        // As stored by a version from before these settings.
        app.getSharedPreferences(LauncherPreferences.FILE, 0).edit().remove("layout_looks").commit()
        assertEquals(LayoutLooks(), LauncherPreferences.readSettings(app).layoutLooks)
        SettingsSnapshot.write(app, mine)
        assertEquals(Arrange.WIDE, LauncherPreferences.readSettings(app).layoutLooks.of(HomeLayout.CONTROL_ROOM).arrange)
    }

    /** Every arrangement, bar place and number of shows: arrows reach everything, and nothing overlaps or leaves the screen. */
    @Test
    fun everyArrangementCanBeWalkedAndFits() = home(HomeLayout.CONTROL_ROOM) { a ->
        for (arrange in Arrange.entries) for (top in listOf(false, true)) for (next in 0..3) {
            a.updateSettings { it.copy(layoutLooks = it.layoutLooks.with(HomeLayout.CONTROL_ROOM, StageLook(arrange = arrange, barTop = top, next = next))) }
            HomeHarness.settle()
            check("$arrange top=$top next=$next", a, next)
            if (next == 3) HomeHarness.render(a, "arrange-${arrange.name.lowercase()}-${if (top) "top" else "bottom"}")
        }
    }

    /** The largest and smallest tiles leave the least and the most room: the title is always readable. */
    @Test
    fun everyArrangementTakesTheLargestAndSmallestTiles() = home(HomeLayout.CONTROL_ROOM) { a ->
        for (scale in listOf(60, 130, 180)) for (arrange in Arrange.entries) for (top in listOf(false, true)) {
            a.updateSettings { it.copy(cardScale = scale, layoutLooks = it.layoutLooks.with(HomeLayout.CONTROL_ROOM, StageLook(arrange = arrange, barTop = top))) }
            HomeHarness.settle()
            check("$scale% $arrange top=$top", a, null)
            if (scale == 180) HomeHarness.render(a, "arrange-${arrange.name.lowercase()}-180-${if (top) "top" else "bottom"}")
        }
    }

    /** Names under icons, off: a wide picture stands alone, everything else keeps its name, and nothing is cut or overlaps. */
    @Test
    fun namesGoOnlyWhereThePictureHasThem() = home(HomeLayout.CONTROL_ROOM) { a ->
        fun tiles() = HomeHarness.descendants(stage(a)).filterIsInstance<SourceTile>().toList()
        val before = tiles()
        assertTrue(before.all { it.named })
        HomeHarness.render(a, "names-on")
        for (arrange in Arrange.entries) for (top in listOf(false, true)) {
            a.updateSettings { it.copy(layoutLooks = it.layoutLooks.with(HomeLayout.CONTROL_ROOM, StageLook(arrange = arrange, barTop = top, names = false))) }
            HomeHarness.settle()
            val now = tiles()
            assertEquals(before.map { it.source.key }, now.map { it.source.key })
            assertTrue(now.any { !it.named })
            for (t in now) {
                assertEquals(t.source.label, t.source.art?.banner == null, t.named)
                assertEquals("said aloud either way", t.source.label, t.contentDescription.toString())
                assertTrue("lower than with names", t.height < before.first().height)
                val window = t.artWindow()
                if (!t.named) assertEquals("16:9, so a banner's own words are not cut", 16f / 9f, window.width() / window.height(), 0.05f)
            }
            check("names off $arrange top=$top", a, null)
            if (!top) HomeHarness.render(a, "names-off-${arrange.name.lowercase()}")
        }
    }

    @Test
    fun anAppThatPlaysStillShowsItWithoutItsName() {
        val art = CardArt(picture(320, 180, 0xFF101820.toInt(), 0xFF101820.toInt()), null, 0, null, ArtSource.PACK)
        fun drawn(playing: Boolean) = Bitmap.createBitmap(300, 172, Bitmap.Config.ARGB_8888).also { b ->
            SourceTile(app, StageSource("k", "Films", art, playing = playing), 1, banner = true, names = false).apply {
                measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(172, View.MeasureSpec.EXACTLY))
                layout(0, 0, 300, 172)
                draw(Canvas(b))
            }
        }
        assertFalse(drawn(true).sameAs(drawn(false)))
    }

    /** VLC's pack icon reaches the top of its space, where the number used to cover its name. */
    @Test
    fun aNumberNeverCoversAClearLogo() {
        // Tall and wide logos, red to their very edges on a clear ground.
        for ((lw, lh) in listOf(200 to 170, 300 to 160, 120 to 175)) for (names in listOf(true, false)) for (w in listOf(240, 420)) {
            val logo = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
            val x = (320 - lw) / 2; val y = (180 - lh) / 2
            // An open frame, so it is a logo and not a picture that fills its box.
            Canvas(logo).drawRect(x + 5f, y + 5f, x + lw - 5f, y + lh - 5f, Paint().apply { color = Color.RED; style = Paint.Style.STROKE; strokeWidth = 10f })
            val art = CardArt(logo, null, 0, null, ArtSource.PACK)
            assertTrue("clear art", IconFx.floats(art, HomeStage.plate))
            val h = BannerBus.height(w, 6, if (names) 52 else 6)
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            SourceTile(app, StageSource("k", "VLC", art), 6, banner = true, names = names).apply {
                measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                layout(0, 0, w, h)
                draw(Canvas(b))
            }
            fun rows(which: (Int) -> Boolean) = (0 until h / 2).filter { r -> (0 until w).any { which(b.getPixel(it, r)) } }
            val number = rows { Color.alpha(it) > 60 && Color.blue(it) > 100 }
            val red = rows { Color.alpha(it) > 60 && Color.red(it) > 100 && Color.blue(it) < 60 }
            val what = "$lw×$lh names=$names w=$w: number $number, logo from ${red.firstOrNull()}"
            assertTrue("both drawn $what", number.isNotEmpty() && red.isNotEmpty())
            assertTrue("covered $what", number.last() < red.first())
            assertTrue("number whole $what", number.first() > 0)
        }
    }

    /** Presses faster than an app scan: each builds on the one before, and a scan begun earlier takes none of them back. */
    @Test
    fun quickChangesAreNotLostToAScanBegunBeforeThem() = home(HomeLayout.CONTROL_ROOM) { a ->
        fun press(t: Int) = a.stageLookPage(HomeLayout.CONTROL_ROOM).items.first { it.title == a.getString(t) }.onSelect()
        for (t in listOf(R.string.stage_arrange, R.string.stage_numbers, R.string.stage_names, R.string.stage_bar, R.string.stage_shape, R.string.stage_fill_opened)) {
            press(t)
            Thread.sleep(15)
            HomeHarness.idle()
        }
        HomeHarness.waitForApps(a, expectCards = false)
        val want = StageLook(arrange = Arrange.RIGHT, numbers = false, names = false, barTop = true, shape = TileShape.ROUND, opened = false)
        assertEquals(want, a.state.settings.layoutLooks.of(HomeLayout.CONTROL_ROOM))
        assertEquals(want, LauncherPreferences.readSettings(app).layoutLooks.of(HomeLayout.CONTROL_ROOM))
    }

    @Test
    fun nowLineAndHiveCanBeWalkedInEverySetting() {
        home(HomeLayout.NOW_LINE) { a ->
            for (top in listOf(false, true)) for (sides in 1..2) for (headline in listOf(true, false)) {
                a.updateSettings { it.copy(layoutLooks = it.layoutLooks.with(HomeLayout.NOW_LINE, StageLook(barTop = top, sides = sides, headline = headline))) }
                HomeHarness.settle()
                check("line top=$top sides=$sides headline=$headline", a, null)
                HomeHarness.render(a, "line-${if (top) "top" else "bottom"}-$sides-${if (headline) "title" else "bare"}")
            }
        }
        home(HomeLayout.HIVE) { a ->
            for (off in listOf(emptySet(), setOf(WidgetKind.CLOCK), StageLook.CELLS.toSet())) for (headline in listOf(true, false)) {
                a.updateSettings { it.copy(layoutLooks = it.layoutLooks.with(HomeLayout.HIVE, StageLook(off = off, headline = headline))) }
                HomeHarness.settle()
                val st = stage(a)
                assertTrue(HomeHarness.descendants(st).filterIsInstance<HexCell>().none { it.widget?.kind in off })
                walk("hive off=$off", st)
                HomeHarness.render(a, "hive-${off.size}-${if (headline) "title" else "bare"}")
            }
        }
    }

    private fun check(name: String, a: LauncherActivity, next: Int?) {
        val st = stage(a)
        val cards = places(st).filter { it is ProgramCard || it is NextLine }
        if (next != null) assertEquals("$name: shows", next, cards.size)
        walk(name, st)
        val picture = HomeHarness.descendants(st).filterIsInstance<ProgramMonitor>().singleOrNull()
        val solid = (cards + listOfNotNull(picture) + places(st).filterIsInstance<SourceTile>())
        val boxes = solid.map { it to box(it, st) }
        val bar = box(a.customiseButton, a.window.decorView as ViewGroup).bottom
        for ((v, r) in boxes) {
            assertTrue("$name: ${v.javaClass.simpleName} $r is on the screen", r.left >= 0 && r.top >= bar && r.bottom <= st.height && !r.isEmpty)
            assertTrue("$name: $r", r.right <= st.width || v is SourceTile)
        }
        for (i in boxes.indices) for (j in i + 1 until boxes.size)
            assertFalse("$name: ${boxes[i].first.javaClass.simpleName} ${boxes[i].second} over ${boxes[j].first.javaClass.simpleName} ${boxes[j].second}", Rect.intersects(boxes[i].second, boxes[j].second))
        picture?.let { assertTrue("$name: room for the words, ${it.height}", it.height >= app.dp(98)) }
    }

    private fun walk(name: String, st: HomeStage) {
        val all = places(st)
        val reached = HashSet<View>()
        for (from in all) for (way in listOf(View.FOCUS_LEFT, View.FOCUS_RIGHT, View.FOCUS_UP, View.FOCUS_DOWN)) {
            assertTrue(from.requestFocus())
            val stayed = st.move(from, way)
            val to = st.findFocus()
            assertTrue("$name: $way from ${from.contentDescription}", to in all)
            if (!stayed) assertTrue("$name: only Up and Down leave", to === from && (way == View.FOCUS_UP || way == View.FOCUS_DOWN))
            if (to !== from) reached += to!!
        }
        assertEquals("$name: everything can be reached", all.toSet(), reached)
        all.first { it is SourceTile || it is HexCell }.requestFocus()
    }

    /** Full picture puts the show behind Home, and takes it away again however it is left. */
    @Test
    fun fullPictureComesAndGoes() = home(HomeLayout.CONTROL_ROOM, StageLook(arrange = Arrange.FULL)) { a ->
        fun art() = HomeHarness.descendants(a.window.decorView).filterIsInstance<ShowArtView>().single()
        fun rest() { org.robolectric.shadows.ShadowLooper.idleMainLooper(900, java.util.concurrent.TimeUnit.MILLISECONDS); HomeHarness.settle() }
        fun look(l: StageLook) { a.updateSettings { it.copy(layoutLooks = it.layoutLooks.with(HomeLayout.CONTROL_ROOM, l)) }; rest() }
        places(stage(a)).first { it is SourceTile }.requestFocus()
        rest()
        assertEquals(1280, art().showing?.width)
        HomeHarness.render(a, "arrange-full-picture")
        // An app with nothing on: the wallpaper, not the last show under this app's name.
        places(stage(a)).last { it is SourceTile }.requestFocus()
        rest()
        assertNull(art().showing)
        places(stage(a)).first { it is SourceTile }.requestFocus()
        rest()
        assertNotNull(art().showing)
        look(StageLook())
        assertNull("another arrangement", art().showing)
        look(StageLook(arrange = Arrange.FULL))
        assertNotNull(art().showing)
        look(StageLook(arrange = Arrange.FULL, art = false))
        assertNull("What's on switched off", art().showing)
        look(StageLook(arrange = Arrange.FULL))
        assertNotNull(art().showing)
        a.updateSettings { it.copy(homeLayout = HomeLayout.ROWS) }
        rest()
        assertNull("another layout", art().showing)
    }

    /** A game whose app sends only badges has no picture for the screen: they show beside the title instead of nothing. */
    @Test
    fun aGameWithOnlyBadgesShowsThemOverAFullPicture() = home(HomeLayout.CONTROL_ROOM, StageLook(arrange = Arrange.FULL)) { a ->
        val badges = WatchItem(1, "Golden Valley Wanderers v Minnow Bay Timberwolves", null, null, null, 0, 0, pkg, "test://0", null, live = true,
            startMs = System.currentTimeMillis() - 30 * 60_000L, cover = true)
        a.showChannels(listOf(AppChannel(1, pkg, "Live", listOf(badges, badges.copy(id = 2, title = "Copper Valley v Rivermouth")))))
        HomeHarness.settle()
        val monitor = HomeHarness.descendants(stage(a)).filterIsInstance<ProgramMonitor>().single()
        places(stage(a)).first { it is SourceTile }.requestFocus()
        HomeHarness.settle()
        assertNotNull(monitor.cardArt())
        HomeHarness.descendants(stage(a)).filterIsInstance<NextLine>().first().requestFocus()
        HomeHarness.settle()
        HomeHarness.render(a, "arrange-full-badges")
        a.updateSettings { it.copy(layoutLooks = LayoutLooks()) }
        HomeHarness.settle()
        assertNull(HomeHarness.descendants(stage(a)).filterIsInstance<ProgramMonitor>().single().cardArt())
    }

    /** Every row of each page does something, Home follows, and Reset puts it all back. */
    @Test
    fun everySettingOnThePageWorks() {
        for (layout in listOf(HomeLayout.CONTROL_ROOM, HomeLayout.NOW_LINE, HomeLayout.HIVE)) home(layout) { a ->
            a.openPanel { a.stageLookPage(layout) }
            HomeHarness.settle()
            HomeHarness.render(a, "customise-${layout.name.lowercase()}")
            val reset = a.getString(R.string.stage_reset)
            val titles = a.stageLookPage(layout).items.filter { it.kind == ItemKind.TOGGLE || it.kind == ItemKind.CYCLE }.map { it.title }
            assertTrue("$layout: ${titles.size}", titles.size >= 8)
            for (t in titles) {
                val before = a.state.settings
                a.stageLookPage(layout).items.first { it.title == t }.onSelect()
                HomeHarness.settle()
                assertTrue("$layout: $t changes something", a.state.settings != before)
                assertTrue("$layout: $t leaves Home with something to be on", places(stage(a)).isNotEmpty())
                assertEquals("$t is kept", a.state.settings.layoutLooks, LauncherPreferences.readSettings(app).layoutLooks)
            }
            a.stageLookPage(layout).items.first { it.title == reset }.onSelect()
            assertEquals(StageLook(), a.state.settings.layoutLooks.of(layout))
            assertTrue(a.stageLookPage(layout).items.none { it.title == reset })
        }
    }

    @Test
    fun appsAndInputsKeepToWhatWasAsked() = home(HomeLayout.CONTROL_ROOM) { a ->
        val before = HomeHarness.descendants(stage(a)).filterIsInstance<SourceTile>().count { it.source.app != null }
        assertEquals(3, before)
        for (p in HomeHarness.OTHER_APPS.take(4)) a.setFavourite(a.apps.first { it.packageName == p.pkg }, true, announce = false)
        a.updateSettings { it.copy(layoutLooks = it.layoutLooks.with(HomeLayout.CONTROL_ROOM, StageLook(apps = 4, numbers = false))) }
        HomeHarness.settle()
        val tiles = HomeHarness.descendants(stage(a)).filterIsInstance<SourceTile>().toList()
        assertEquals(4, tiles.count { it.source.app != null })
        assertTrue("All apps is always there", tiles.last().source.allApps)
        // Inputs off for all of Home: turning them on here turns them on.
        a.updateSettings { it.copy(showInputs = false) }
        a.stageLookPage(HomeLayout.CONTROL_ROOM).items.first { it.title == a.getString(R.string.row_inputs) }.onSelect()
        assertTrue(a.state.settings.showInputs && a.state.settings.layoutLooks.of(HomeLayout.CONTROL_ROOM).inputs)
        a.stageLookPage(HomeLayout.CONTROL_ROOM).items.first { it.title == a.getString(R.string.row_inputs) }.onSelect()
        assertTrue("off here leaves the row on Home alone", a.state.settings.showInputs)
        assertFalse(a.state.settings.layoutLooks.of(HomeLayout.CONTROL_ROOM).inputs)
    }

    /** Every row's title and value has room on the page, in the languages with the longest words. */
    private fun pagesFit(name: String) {
        for (layout in listOf(HomeLayout.CONTROL_ROOM, HomeLayout.NOW_LINE, HomeLayout.HIVE)) home(layout) { a ->
            a.openPanel { a.stageLookPage(layout) }
            HomeHarness.settle()
            HomeHarness.render(a, "customise-$name-${layout.name.lowercase()}")
            val titles = a.stageLookPage(layout).items.map { it.title }.toSet()
            val shown = HomeHarness.descendants(a.window.decorView).filterIsInstance<android.widget.TextView>().filter { it.isShown && it.text.toString() in titles }.toList()
            assertTrue("$layout: ${shown.size}", shown.size >= 3)
            for (t in shown) t.layout?.let { l -> assertEquals("$name $layout: ${t.text}", 0, l.getEllipsisCount(l.lineCount - 1)) }
        }
    }

    @Test @Config(qualifiers = "de-w960dp-h540dp-land-television-xhdpi") fun germanPagesFit() = pagesFit("de")
    @Test @Config(qualifiers = "fr-w960dp-h540dp-land-television-xhdpi") fun frenchPagesFit() = pagesFit("fr")
    @Test @Config(qualifiers = "es-w960dp-h540dp-land-television-xhdpi") fun spanishPagesFit() = pagesFit("es")
    @Test @Config(qualifiers = "pt-w960dp-h540dp-land-television-xhdpi") fun portuguesePagesFit() = pagesFit("pt")
    @Test @Config(qualifiers = "it-w960dp-h540dp-land-television-xhdpi") fun italianPagesFit() = pagesFit("it")
    @Test @Config(qualifiers = "nl-w960dp-h540dp-land-television-xhdpi") fun dutchPagesFit() = pagesFit("nl")
    @Test @Config(qualifiers = "pl-w960dp-h540dp-land-television-xhdpi") fun polishPagesFit() = pagesFit("pl")
    @Test @Config(qualifiers = "sv-w960dp-h540dp-land-television-xhdpi") fun swedishPagesFit() = pagesFit("sv")
    @Test @Config(qualifiers = "da-w960dp-h540dp-land-television-xhdpi") fun danishPagesFit() = pagesFit("da")
    @Test @Config(qualifiers = "nb-w960dp-h540dp-land-television-xhdpi") fun norwegianPagesFit() = pagesFit("nb")
    @Test @Config(qualifiers = "tr-w960dp-h540dp-land-television-xhdpi") fun turkishPagesFit() = pagesFit("tr")
}
