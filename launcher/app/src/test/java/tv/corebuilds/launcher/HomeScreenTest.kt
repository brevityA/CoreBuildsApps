package tv.corebuilds.launcher

import android.app.Application
import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.corebuilds.launcher.HomeHarness.appCards
import tv.corebuilds.launcher.HomeHarness.cards
import tv.corebuilds.launcher.HomeHarness.focused
import tv.corebuilds.launcher.HomeHarness.name
import tv.corebuilds.launcher.HomeHarness.press

/**
 * The home screen as the remote uses it, on the real activity: what it opens
 * on, where every arrow goes, that a focused card is never clipped, that text
 * fits, and that every option and setting does what it says and survives a
 * restart. Renders land in build/screens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeScreenTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun tv() = HomeHarness.prepareTv()

    private fun home(block: (LauncherActivity) -> Unit) {
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity {
                HomeHarness.waitForApps(it)
                block(it)
            }
        }
    }

    private fun favouriteLabels(activity: LauncherActivity) = appCards(activity, RowKind.FAVOURITES).map { it.app.label }

    @Test
    fun opensOnTheFirstFavouriteWithCoreBuildsAppsSeeded() = home { activity ->
        assertEquals(listOf("Core Builds Icon Pack", "Core Shift", "Core EQ"), favouriteLabels(activity))
        assertEquals("FAVOURITES:Core Builds Icon Pack", name(focused(activity)))
        HomeHarness.render(activity, "01-home")
    }

    @Test
    fun everyCardAndCustomiseAreReachableByRemote() = home { activity ->
        val all = cards(activity).toSet<View>() + activity.findViewById<View>(android.R.id.content).let { root ->
            HomeHarness.descendants(root).filter { it.contentDescription == context.getString(R.string.customise_description) }.toSet()
        }
        val seen = linkedSetOf(focused(activity)!!)
        val queue = ArrayDeque(seen.toList())
        val keys = intArrayOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)
        while (queue.isNotEmpty()) {
            val from = queue.removeFirst()
            for (key in keys) {
                from.requestFocus()
                HomeHarness.idle()
                activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
                HomeHarness.idle()
                val now = focused(activity) ?: continue
                if (seen.add(now)) queue.addLast(now)
            }
        }
        val missed = all - seen
        assertTrue("unreachable: ${missed.joinToString { name(it) }}", missed.isEmpty())
    }

    @Test
    fun rowEndsHoldFocusAndUpFromTheTopReachesCustomise() = home { activity ->
        // Right along Favourites ends on the Add card and stays there.
        repeat(6) { press(activity, KeyEvent.KEYCODE_DPAD_RIGHT) }
        assertEquals("Add card", name(focused(activity)))
        // Left back to the first card, and once more stays.
        repeat(6) { press(activity, KeyEvent.KEYCODE_DPAD_LEFT) }
        assertEquals("FAVOURITES:Core Builds Icon Pack", name(focused(activity)))
        // Up from the first row is Customise; Down comes back to the same card.
        press(activity, KeyEvent.KEYCODE_DPAD_UP)
        assertEquals(context.getString(R.string.customise_description), focused(activity)?.contentDescription)
        repeat(3) { press(activity, KeyEvent.KEYCODE_DPAD_LEFT) }
        repeat(3) { press(activity, KeyEvent.KEYCODE_DPAD_RIGHT) }
        assertEquals(context.getString(R.string.customise_description), focused(activity)?.contentDescription)
        press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("FAVOURITES:Core Builds Icon Pack", name(focused(activity)))

        // In All apps, Right at a row's end stays in the row (0.1 jumped to the top bar).
        press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
        val rowStart = focused(activity) as AppCard
        assertEquals(RowKind.ALL_APPS, rowStart.kind)
        repeat(8) { press(activity, KeyEvent.KEYCODE_DPAD_RIGHT) }
        val rowEnd = focused(activity) as AppCard
        assertEquals(RowKind.ALL_APPS, rowEnd.kind)
        assertSame(rowStart.parent, rowEnd.parent)
        // Down to the last row and once more stays there.
        repeat(12) { press(activity, KeyEvent.KEYCODE_DPAD_DOWN) }
        val bottom = focused(activity)
        press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
        assertSame(bottom, focused(activity))
        HomeHarness.render(activity, "02-all-apps-bottom")
    }

    @Test
    fun aFocusedCardIsAlwaysWholeOnScreen() = home { activity ->
        // Walk every row from its first card to its last and check each focused
        // card shows whole on screen, its 1.1x lift and ring included.
        val visited = HashSet<View>()
        var rowStart: View? = null
        repeat(12) {
            repeat(8) { press(activity, KeyEvent.KEYCODE_DPAD_LEFT) }
            val first = focused(activity)
            if (first === rowStart) return@repeat
            rowStart = first
            var card = focused(activity)
            while (card is FocusCard && visited.add(card)) {
                val share = HomeHarness.shownShare(card)
                assertTrue("${name(card)} shows ${"%.2f".format(share)} of itself", share >= 0.99)
                press(activity, KeyEvent.KEYCODE_DPAD_RIGHT)
                card = focused(activity)
            }
            press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
        }
        assertEquals(cards(activity).size, visited.size)
    }

    @Test
    fun textFitsItsBoxIncludingALongAppNameInTheInfoArea() = home { activity ->
        assertEquals(emptyList<String>(), HomeHarness.textProblems(activity))
        val long = cards(activity).filterIsInstance<AppCard>().first { it.app.packageName == "org.example.longname" }
        long.requestFocus()
        HomeHarness.settle()
        assertEquals(emptyList<String>(), HomeHarness.textProblems(activity))
        HomeHarness.render(activity, "03-long-name")
    }

    @Test
    fun holdingOkOpensAppOptionsAndBackReturnsToTheCard() = home { activity ->
        val card = focused(activity) as AppCard
        card.performLongClick()
        HomeHarness.settle()
        val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
        assertTrue(panel.isOpen)
        val titles = HomeHarness.descendants(panel).filterIsInstance<android.widget.TextView>().map { it.text.toString() }.toList()
        for (expected in listOf(R.string.option_open, R.string.option_remove_favourite, R.string.option_move, R.string.option_hide,
                                R.string.folder_option_add, R.string.app_more_title)) {
            assertTrue("options lack ${context.getString(expected)}", context.getString(expected) in titles)
        }
        HomeHarness.render(activity, "04-app-options")
        // Arrows stay in the panel: Left and Right do nothing, Up and Down stop at the ends.
        repeat(3) { press(activity, KeyEvent.KEYCODE_DPAD_LEFT) }
        repeat(panel.rowCount + 2) { press(activity, KeyEvent.KEYCODE_DPAD_DOWN) }
        assertEquals(panel.rowCount - 1, panel.focusedIndex)
        repeat(panel.rowCount + 2) { press(activity, KeyEvent.KEYCODE_DPAD_UP) }
        assertEquals(0, panel.focusedIndex)
        activity.handleBack()
        HomeHarness.settle()
        assertFalse(panel.isOpen)
        assertSame(card, focused(activity))
    }

    @Test
    fun theMenuKeyOpensOptionsToo() = home { activity ->
        press(activity, KeyEvent.KEYCODE_MENU)
        val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
        assertTrue(panel.isOpen)
    }

    @Test
    fun moveRowCarriesTheWholeRowAndKeepsFocus() = home { activity ->
        val card = focused(activity) as AppCard
        val before = LauncherPreferences.readSettings(activity).rowOrder
        card.performLongClick()
        HomeHarness.settle()
        val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
        HomeHarness.descendants(panel).first { it.contentDescription?.toString().orEmpty().startsWith(context.getString(R.string.app_more_title)) }.performClick()
        HomeHarness.settle()
        HomeHarness.descendants(panel).first {
            it.contentDescription?.toString().orEmpty().startsWith(context.getString(R.string.option_move_row))
        }.performClick()
        HomeHarness.settle()
        assertFalse(panel.isOpen)
        press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
        HomeHarness.settle()
        val after = LauncherPreferences.readSettings(activity).rowOrder
        assertTrue("Favourites should sit lower: $before -> $after", after.indexOf(card.kind) > before.indexOf(card.kind))
        assertEquals(card.kind, (focused(activity) as FocusCard).kind)
        press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
        HomeHarness.settle()
        // Done: arrows move focus again instead of the row.
        press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(after, LauncherPreferences.readSettings(activity).rowOrder)
    }

    @Test
    fun moveReordersFavouritesAndTheOrderIsSaved() {
        home { activity ->
            press(activity, KeyEvent.KEYCODE_DPAD_RIGHT) // Core Shift
            val card = focused(activity) as AppCard
            card.performLongClick()
            HomeHarness.settle()
            val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
            HomeHarness.descendants(panel).first {
                val d = it.contentDescription?.toString().orEmpty()
                d.startsWith(context.getString(R.string.option_move)) && !d.startsWith(context.getString(R.string.option_move_row))
            }.performClick()
            HomeHarness.settle()
            assertFalse(panel.isOpen)
            assertTrue(card.moving)
            HomeHarness.render(activity, "05-moving")
            press(activity, KeyEvent.KEYCODE_DPAD_LEFT)
            press(activity, KeyEvent.KEYCODE_DPAD_UP) // ignored while moving
            assertSame(card, focused(activity))
            assertEquals(listOf("Core Shift", "Core Builds Icon Pack", "Core EQ"), favouriteLabels(activity))
            press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
            assertFalse(card.moving)
        }
        // A fresh start reads the saved order.
        home { activity -> assertEquals(listOf("Core Shift", "Core Builds Icon Pack", "Core EQ"), favouriteLabels(activity)) }
    }

    @Test
    fun addingAFavouritePutsItAtTheEndAndHidingAnAppTakesItOutOfAllApps() {
        home { activity ->
            val atlas = appCards(activity, RowKind.ALL_APPS).first { it.app.label == "Atlas Video" }
            atlas.requestFocus()
            HomeHarness.settle()
            atlas.performLongClick()
            HomeHarness.settle()
            clickOption(activity, R.string.option_add_favourite)
            HomeHarness.waitForApps(activity)
            assertEquals(listOf("Core Builds Icon Pack", "Core Shift", "Core EQ", "Atlas Video"), favouriteLabels(activity))

            val beacon = appCards(activity, RowKind.ALL_APPS).first { it.app.label == "Beacon Music" }
            beacon.requestFocus()
            HomeHarness.settle()
            beacon.performLongClick()
            HomeHarness.settle()
            clickOption(activity, R.string.option_hide)
            HomeHarness.waitForApps(activity)
            assertTrue(appCards(activity, RowKind.ALL_APPS).none { it.app.label == "Beacon Music" })
        }
        home { activity ->
            assertEquals(listOf("Core Builds Icon Pack", "Core Shift", "Core EQ", "Atlas Video"), favouriteLabels(activity))
            assertTrue(appCards(activity, RowKind.ALL_APPS).none { it.app.label == "Beacon Music" })
            // Customise › Hidden apps lists it, and OK brings it back.
            openCustomise(activity)
            clickRow(activity, R.string.group_apps)
            clickRow(activity, R.string.setting_hidden)
            HomeHarness.render(activity, "06-hidden-apps")
            val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
            HomeHarness.descendants(panel).first { it.contentDescription?.startsWith("Beacon Music") == true }.performClick()
            HomeHarness.waitForApps(activity)
            assertTrue(appCards(activity, RowKind.ALL_APPS).any { it.app.label == "Beacon Music" })
        }
    }

    @Test
    fun recentlyOpenedShowsLaunchedAppsAndTheSettingTurnsItOff() {
        LauncherPreferences.recordLaunch(context, "org.example.harbor")
        LauncherPreferences.recordLaunch(context, "org.example.cinder")
        LauncherPreferences.recordLaunch(context, "tv.corebuilds.eq") // a favourite: never in Recent
        home { activity ->
            assertEquals(listOf("Cinder Live", "Harbor News"), appCards(activity, RowKind.RECENT).map { it.app.label })
            press(activity, KeyEvent.KEYCODE_DPAD_DOWN)
            HomeHarness.render(activity, "07-recent")
            openCustomise(activity)
            clickRow(activity, R.string.group_layout)
            clickRow(activity, R.string.rows_shown)
            clickRow(activity, R.string.row_recent)
            HomeHarness.waitForApps(activity)
            assertTrue(appCards(activity, RowKind.RECENT).isEmpty())
        }
    }

    @Test
    fun cardSizeChangesHowManyCardsARowHoldsAndIsSaved() {
        home { activity ->
            assertEquals(5, allAppsFirstRow(activity).size)
            openCustomise(activity)
            HomeHarness.render(activity, "08-customise")
            clickRow(activity, R.string.group_look)
            clickRow(activity, R.string.setting_card_size)
            HomeHarness.render(activity, "09-card-size")
            clickRow(activity, R.string.card_size_large)
            HomeHarness.waitForApps(activity)
            assertEquals(4, allAppsFirstRow(activity).size)
            activity.handleBack()
            activity.handleBack()
            activity.handleBack()
            HomeHarness.settle()
            HomeHarness.render(activity, "10-large-cards")
        }
        home { activity -> assertEquals(4, allAppsFirstRow(activity).size) }
    }

    @Test
    fun backgroundAndClockSettingsApplyAtOnce() = home { activity ->
        val backdrop = HomeHarness.descendants(activity.window.decorView).filterIsInstance<BackdropView>().single()
        assertEquals(Backdrop.FOCUSED_APP, backdrop.mode)
        openCustomise(activity)
        clickRow(activity, R.string.group_background)
        clickRow(activity, R.string.setting_background)
        clickRow(activity, R.string.background_core)
        assertEquals(Backdrop.CORE_BUILDS, backdrop.mode)
        activity.handleBack()
        activity.handleBack()
        clickRow(activity, R.string.group_top)
        clickRow(activity, R.string.setting_clock)
        val clock = HomeHarness.descendants(activity.window.decorView).filterIsInstance<CoreClock>().first()
        assertFalse(clock.isShown)
        activity.handleBack()
        activity.handleBack()
        HomeHarness.settle()
        HomeHarness.render(activity, "11-core-builds-background")
        assertEquals(Backdrop.CORE_BUILDS, LauncherPreferences.readSettings(context).backdrop)
        assertFalse(LauncherPreferences.readSettings(context).showClock)
    }

    @Test
    fun theAddCardOpensTheFavouritesPicker() = home { activity ->
        val add = cards(activity).single { it is AddCard }
        add.requestFocus()
        HomeHarness.settle()
        add.performClick()
        HomeHarness.settle()
        HomeHarness.render(activity, "12-favourites-picker")
        val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
        assertTrue(panel.isOpen)
        HomeHarness.descendants(panel).first { it.contentDescription?.startsWith("Drift Player") == true }.performClick()
        HomeHarness.waitForApps(activity)
        assertEquals("Drift Player", favouriteLabels(activity).last())
    }

    @Test
    fun homePressedOnHomeReturnsToTheFirstCard() = home { activity ->
        repeat(4) { press(activity, KeyEvent.KEYCODE_DPAD_DOWN) }
        assertTrue((focused(activity) as AppCard).kind == RowKind.ALL_APPS)
        activity.onNewIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        HomeHarness.settle()
        assertEquals("FAVOURITES:Core Builds Icon Pack", name(focused(activity)))
    }

    @Test
    fun anInstalledAppAppearsWithoutLeavingHome() = home { activity ->
        val fresh = HomeHarness.FakeApp("org.example.quartz", "Quartz Clips", tv = true, banner = true, color = 0xFF0EA5E9.toInt())
        HomeHarness.install(fresh)
        activity.sendBroadcast(Intent(Intent.ACTION_PACKAGE_ADDED).setData(android.net.Uri.fromParts("package", fresh.pkg, null)).setPackage(activity.packageName))
        HomeHarness.waitForApps(activity)
        assertTrue(appCards(activity, RowKind.ALL_APPS).any { it.app.label == "Quartz Clips" })
    }

    @Test
    fun launchingAnAppStartsItsTvEntryAndRecordsIt() = home { activity ->
        val card = focused(activity) as AppCard
        press(activity, KeyEvent.KEYCODE_DPAD_CENTER)
        val started = shadowOf(activity).nextStartedActivity
        assertNotNull(started)
        assertEquals(card.app.activityName, started.component?.className)
        assertTrue(started.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER))
    }

    @Test
    fun anImageOnTheTvBecomesAnAppsCardAndResetsFromCustomise() = home { activity ->
        val glide = appCards(activity, RowKind.ALL_APPS).first { it.app.label == "Glide Files" }
        assertEquals(ArtSource.APP, glide.app.art.source)
        assertTrue("an icon-only app starts with no banner", glide.app.art.banner == null)
        glide.requestFocus()
        HomeHarness.settle()
        glide.performLongClick()
        HomeHarness.settle()
        clickRow(activity, R.string.app_more_title)
        clickRow(activity, R.string.option_change_artwork)
        waitForPanelRow(activity, R.string.art_image)
        HomeHarness.render(activity, "13-change-artwork")

        // A wide image from the TV's storage: the picker hands back a content URI.
        val image = android.net.Uri.parse("content://org.example.files/wide.png")
        val png = java.io.ByteArrayOutputStream().also { out ->
            android.graphics.Bitmap.createBitmap(1280, 720, android.graphics.Bitmap.Config.ARGB_8888).apply {
                eraseColor(0xFF7C3AED.toInt())
            }.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        }.toByteArray()
        shadowOf(activity.contentResolver).registerInputStreamSupplier(image) { java.io.ByteArrayInputStream(png) }
        // A TV with a files app: Core only asks for a file when something can return one
        // (with none it says so, instead of looping through Android's chooser).
        shadowOf(activity.packageManager).addResolveInfoForIntent(
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),
            android.content.pm.ResolveInfo().apply {
                activityInfo = android.content.pm.ActivityInfo().apply {
                    packageName = "org.example.files"; name = "org.example.files.Pick"
                    applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = "org.example.files" }
                }
            },
        )
        clickRow(activity, R.string.art_image)
        val request = shadowOf(activity).nextStartedActivityForResult
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, request.intent.action)
        shadowOf(activity).receiveResult(request.intent, android.app.Activity.RESULT_OK, Intent().setData(image))
        HomeHarness.waitForApps(activity)

        val custom = appCards(activity, RowKind.ALL_APPS).first { it.app.label == "Glide Files" }
        assertEquals(ArtSource.CUSTOM, custom.app.art.source)
        assertNotNull("a wide image fills the card", custom.app.art.banner)
        custom.requestFocus()
        HomeHarness.settle()
        HomeHarness.render(activity, "14-custom-artwork")

        // Customise › Custom artwork lists it; OK puts it back and deletes the copy.
        openCustomise(activity)
        clickRow(activity, R.string.group_apps)
        clickRow(activity, R.string.setting_custom_art)
        val files = java.io.File(activity.filesDir, "custom_art").listFiles().orEmpty()
        assertEquals(1, files.size)
        val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
        HomeHarness.descendants(panel).first { it.contentDescription?.startsWith("Glide Files") == true }.performClick()
        HomeHarness.waitForApps(activity)
        assertEquals(ArtSource.APP, appCards(activity, RowKind.ALL_APPS).first { it.app.label == "Glide Files" }.app.art.source)
        val left = java.io.File(activity.filesDir, "custom_art").listFiles().orEmpty()
        assertEquals("left: ${left.map { it.name }} before: ${files.map { it.name }} prefs: ${activity.getSharedPreferences(LauncherPreferences.FILE, 0).all.filterKeys { it.contains("art") }}", 0, left.size)
    }

    /** The artwork page opens after the packs are read on the loader thread. */
    private fun waitForPanelRow(activity: LauncherActivity, title: Int) {
        val label = context.getString(title)
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            HomeHarness.idle()
            val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
            if (HomeHarness.descendants(panel).any { it.contentDescription?.startsWith(label) == true }) break
            Thread.sleep(10)
        }
        HomeHarness.settle()
    }

    private fun allAppsFirstRow(activity: LauncherActivity): List<AppCard> {
        val all = appCards(activity, RowKind.ALL_APPS)
        return all.filter { it.parent === all.first().parent }
    }

    @Test
    fun watchInJankyShowsOnlyWithJankyAndOpensIt() {
        LiveTv.saveSource(context, LiveTv.Source(kind = LiveTv.Kind.M3U, playlist = "http://example.invalid/list.m3u"))
        fun liveRows(activity: LauncherActivity): List<String> {
            openCustomise(activity)
            clickRow(activity, R.string.live_title)
            val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
            return HomeHarness.descendants(panel).filter { it.isFocusable }.mapNotNull { it.contentDescription?.toString() }.toList()
        }
        val janky = context.getString(R.string.live_janky)
        home { activity -> assertTrue(liveRows(activity).none { it.startsWith(janky) }) }

        HomeHarness.install(HomeHarness.FakeApp(LiveTv.JANKY, "Janky", tv = true, banner = false, color = 0xFF7C3AED.toInt()))
        home { activity ->
            assertTrue(liveRows(activity).any { it.startsWith(janky) })
            clickRow(activity, R.string.live_janky)
            val started = shadowOf(activity).nextStartedActivity
            assertNotNull(started)
            assertEquals(LiveTv.JANKY, started.component?.packageName)
            assertTrue(started.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER))
        }
    }

    private fun panelShows(activity: LauncherActivity, text: Int): Boolean {
        val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
        val want = context.getString(text)
        return HomeHarness.descendants(panel).filterIsInstance<android.widget.TextView>().any { it.isShown && it.text.toString() == want }
    }

    /** Settles until [text] is on the panel: some pages open after a read on a background thread. */
    private fun waitForPanel(activity: LauncherActivity, text: String) {
        val deadline = System.currentTimeMillis() + 5_000
        val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
        while (System.currentTimeMillis() < deadline) {
            if (HomeHarness.descendants(panel).filterIsInstance<android.widget.TextView>().any { it.isShown && it.text.toString() == text }) return
            Thread.sleep(25)
            HomeHarness.settle()
        }
        throw AssertionError("the panel never showed \"$text\"")
    }

    @Test
    fun artworkListsEveryAppAndComesBackAfterEachPick() = home { activity ->
        openCustomise(activity)
        clickRow(activity, R.string.group_apps)
        clickRow(activity, R.string.setting_artwork)
        clickRow(activity, R.string.artwork_every_app)
        assertTrue(panelShows(activity, R.string.artwork_apps_title))
        // Every app is a row, including ones not on Home.
        val rows = HomeHarness.descendants(HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single())
            .filter { it.isFocusable }.mapNotNull { it.contentDescription?.toString() }
        assertTrue(rows.any { it.startsWith("Atlas Video") })

        val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
        val atlas = HomeHarness.descendants(panel).first { it.isFocusable && it.contentDescription?.startsWith("Atlas Video") == true }
        atlas.requestFocus(); atlas.performClick()
        waitForPanel(activity, context.getString(R.string.art_title, "Atlas Video"))
        clickRow(activity, R.string.art_default)
        // Back on the list for the next app, not dropped back on Home.
        assertTrue(panelShows(activity, R.string.artwork_apps_title))
    }

    @Test
    fun artworkListKeepsEachNameWholeAndSaysWhereItsArtComesFrom() {
        LauncherPreferences.setCustomArt(context, "org.example.atlas", CustomArt.PackResource("org.example.pack", "art_atlas"))
        home { activity ->
            openCustomise(activity)
            clickRow(activity, R.string.group_apps)
            clickRow(activity, R.string.setting_artwork)
            clickRow(activity, R.string.artwork_every_app)
            val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
            val texts = HomeHarness.descendants(panel).filterIsInstance<android.widget.TextView>().filter { it.isShown }.toList()
            // The source is the line under the name, not a value squeezing the name from the right.
            assertTrue(texts.any { it.text.toString() == context.getString(R.string.custom_art_state) })
            assertTrue(texts.any { it.text.toString() == context.getString(R.string.artwork_own) })
            val names = texts.filter { t -> HomeHarness.CORE_APPS.any { it.label == t.text.toString() } }
            assertTrue(names.any { it.text.toString() == "Core Builds Icon Pack" })
            names.forEach { name ->
                val layout = name.layout ?: return@forEach
                assertTrue("${name.text} is cut short", (0 until layout.lineCount).all { layout.getEllipsisCount(it) == 0 })
            }
        }
    }

    @Test
    fun putEveryAppBackClearsTheArtworkYouPicked() {
        listOf("org.example.atlas", "tv.corebuilds.eq").forEach { LauncherPreferences.setCustomArt(context, it, CustomArt.PackResource("org.example.pack", "art_$it")) }
        home { activity ->
            openCustomise(activity)
            clickRow(activity, R.string.group_apps)
            clickRow(activity, R.string.setting_custom_art)
            clickRow(activity, R.string.custom_art_reset_all)
            val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog() as android.app.AlertDialog
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            HomeHarness.settle()
            assertTrue(LauncherPreferences.readCustomArt(context).isEmpty())
        }
    }

    private fun openCustomise(activity: LauncherActivity) {
        val button = HomeHarness.descendants(activity.window.decorView)
            .first { it.contentDescription == context.getString(R.string.customise_description) }
        button.requestFocus()
        button.performClick()
        HomeHarness.settle()
    }

    private fun clickRow(activity: LauncherActivity, title: Int) {
        val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
        val label = context.getString(title)
        val row = HomeHarness.descendants(panel).first { it.isFocusable && it.contentDescription?.startsWith(label) == true }
        row.requestFocus()
        row.performClick()
        HomeHarness.settle()
    }

    private fun clickOption(activity: LauncherActivity, title: Int) = clickRow(activity, title)
}

/** Every supported Android opens Home with a focused card: API 30 (Android 11) to the newest Robolectric runs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 31, 32, 33, 34, 35], qualifiers = HomeHarness.TV)
class HomeOpensTest {
    @Before
    fun tv() = HomeHarness.prepareTv(HomeHarness.CORE_APPS)

    @Test
    fun homeOpensWithAFocusedCard() {
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                assertTrue("no card has focus: ${name(focused(activity))}", focused(activity) is AppCard)
            }
        }
    }
}
