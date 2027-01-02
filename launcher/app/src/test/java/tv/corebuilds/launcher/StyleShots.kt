package tv.corebuilds.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.KeyEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Per-row sizes, carousel, Continue Watching layouts, colours and type: rendered, and the key behaviours checked. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StyleShots {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val installed = HomeHarness.ALL_APPS.map { it.pkg }

    @Before
    fun tv() {
        HomeHarness.prepareTv()
        listOf("org.example.atlas", "org.example.beacon", "org.example.cinder", "tv.corebuilds.eq")
            .forEach { LauncherPreferences.setFavourite(context, it, true, installed) }
    }

    private fun art(a: Int, b: Int): Bitmap = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888).also {
        Canvas(it).drawRect(0f, 0f, 640f, 360f, Paint().apply { shader = LinearGradient(0f, 0f, 640f, 360f, a, b, Shader.TileMode.CLAMP) })
    }

    private fun watching(): List<WatchItem> {
        val shows = listOf(
            Triple("Night Harbour", 0xFF1E3A8A.toInt(), 0xFF06B6D4.toInt()),
            Triple("The Long Signal", 0xFF7C2D12.toInt(), 0xFFF59E0B.toInt()),
            Triple("Glass Mountains", 0xFF14532D.toInt(), 0xFF84CC16.toInt()),
            Triple("Orbit Kitchen", 0xFF581C87.toInt(), 0xFFF472B6.toInt()),
        )
        return shows.mapIndexed { i, (title, a, b) ->
            val uri = "content://fake/art/$i"
            WatchNext.artCache.put(uri, art(a, b))
            WatchItem(i.toLong(), title, "1", "${i + 3}", "Episode ${i + 3}", 600_000L * (i + 1), 2_700_000L,
                "org.example.atlas", uri, null)
        }
    }

    private fun shot(name: String, settings: HomeSettings, before: (LauncherActivity) -> Unit = {}): LauncherActivity? {
        LauncherPreferences.saveSettings(context, settings.copy(homeLayout = HomeLayout.ROWS))
        var seen: LauncherActivity? = null
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                HomeHarness.waitForApps(activity)
                activity.showWatching(watching())
                HomeHarness.settle()
                before(activity)
                HomeHarness.settle()
                HomeHarness.render(activity, name)
                seen = activity
            }
        }
        return seen
    }

    @Test
    fun styles() {
        val base = HomeSettings().copy(weather = false)
        shot("sy-1-default", base)

        // Fit: every favourite on screen; wide Continue Watching cards; no Add card.
        val fit = base.copy(style = base.style
            .withRow(RowKind.FAVOURITES, RowStyle(size = RowSize.FIT))
            .withRow(RowKind.CONTINUE, RowStyle(size = RowSize.LARGE))
            .copy(addCard = false, watch = WatchInfo(layout = WatchLayout.CARD, appName = true)),
            rowOrder = listOf(RowKind.CONTINUE, RowKind.FAVOURITES, RowKind.INPUTS, RowKind.RECENT, RowKind.ALL_APPS))
        shot("sy-2-fit-cards", fit) { activity ->
            val favs = HomeHarness.cards(activity).filter { it.kind == RowKind.FAVOURITES }
            assertTrue("favourites shown", favs.size >= 4)
            assertTrue("no Add card", favs.none { it is AddCard })
            // Fit: every favourite is on screen at once.
            val screenW = activity.window.decorView.width
            assertTrue(favs.all { val l = IntArray(2).also(it::getLocationOnScreen); l[0] + it.width <= screenW })
        }

        // Hold OK on a Continue Watching card: that row's settings open, the page titled for the row.
        shot("sy-6-hold-watching", base) { activity ->
            val card = HomeHarness.cards(activity).first { it is WatchCard }
            card.requestFocus()
            HomeHarness.settle()
            card.performLongClick()
            HomeHarness.settle()
            val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
            assertTrue("panel open", panel.isOpen)
            val texts = HomeHarness.descendants(panel).filterIsInstance<android.widget.TextView>().map { it.text.toString() }
            assertTrue("Continue Watching row settings", context.getString(R.string.row_continue) in texts)
            assertTrue("row size setting", context.getString(R.string.row_size) in texts)
        }

        // Hold OK on an app in All apps: its options lead with the row's settings.
        shot("sy-7-hold-app", base) { activity ->
            val card = HomeHarness.cards(activity).first { it is AppCard && it.kind == RowKind.ALL_APPS }
            card.requestFocus()
            HomeHarness.settle()
            card.performLongClick()
            HomeHarness.settle()
            val panel = HomeHarness.descendants(activity.window.decorView).filterIsInstance<SidePanel>().single()
            HomeHarness.descendants(panel).first { it.contentDescription?.toString().orEmpty().startsWith(context.getString(R.string.app_more_title)) }.performClick()
            HomeHarness.settle()
            val row = HomeHarness.descendants(panel).first { it.isFocusable && it.contentDescription?.startsWith(context.getString(R.string.row_settings)) == true }
            assertTrue("names the row", HomeHarness.descendants(panel).filterIsInstance<android.widget.TextView>().any { it.text.toString() == context.getString(R.string.row_all_apps) })
            row.performClick()
            HomeHarness.settle()
            val texts = HomeHarness.descendants(panel).filterIsInstance<android.widget.TextView>().map { it.text.toString() }
            assertTrue("All apps row page", context.getString(R.string.row_size) in texts)
        }

        // Carousel: Right from the last favourite wraps to the first.
        val carousel = base.copy(style = base.style.withRow(RowKind.FAVOURITES, RowStyle(carousel = true)))
        shot("sy-3-carousel", carousel) { activity ->
            val favs = HomeHarness.cards(activity).filter { it.kind == RowKind.FAVOURITES }
            favs.last().requestFocus()
            HomeHarness.settle()
            HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_RIGHT)
            HomeHarness.settle()
            assertTrue("wrapped to the first card", HomeHarness.focused(activity) === favs.first())
            HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_RIGHT)
            HomeHarness.press(activity, KeyEvent.KEYCODE_DPAD_RIGHT)
        }

        // Colours: a picked violet, tinted cards, soft text.
        val tinted = base.copy(accent = AccentMode.CUSTOM, style = base.style.copy(accentColor = ACCENT_SWATCHES[2],
            surface = SurfaceTone.TINTED, textTone = TextTone.SOFT))
        shot("sy-4-tinted", tinted)

        // Light cards, amber, condensed type at 115%.
        val light = base.copy(accent = AccentMode.CUSTOM, style = base.style.copy(accentColor = ACCENT_SWATCHES[5],
            surface = SurfaceTone.LIGHT, headlineFont = FontChoice.CONDENSED, bodyFont = FontChoice.SANS, textScale = 115))
        shot("sy-5-light-type", light)

        // High contrast keeps text and focus readable: white text, a ring well clear of the background.
        assertTrue(Palette.contrast(Palette.focus(0xFF1E3A8A.toInt()), 0xFF0A0D10.toInt()) >= 3.0)
    }
}
