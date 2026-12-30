package tv.corebuilds.launcher

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Your own apps, icons and order in Quick settings, and changing them from a held tile. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-xhdpi")
class QuickSettingsTilesTest {
    private val activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    private fun install(pkg: String) {
        val pm = shadowOf(activity.packageManager)
        val main = ComponentName(pkg, "$pkg.Main")
        pm.addActivityIfNotPresent(main)
        pm.addIntentFilterForActivity(main, IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER); addCategory(Intent.CATEGORY_DEFAULT)
        })
    }

    private fun opened(c: QsConfig): QuickSettings {
        QsConfig.write(activity, c)
        return QuickSettings(activity).also { activity.setContentView(it); it.open(); lay(it) }
    }

    private fun lay(q: View) {
        val w = activity.dp(960); val h = activity.dp(540)
        q.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        q.layout(0, 0, w, h)
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun tiles(q: View) = views(q).filter { it.isFocusable && it.contentDescription != null && it is ViewGroup }.map { it.contentDescription.toString().substringBefore(". ") }
    private fun tile(q: View, name: String) = views(q).first { it.isFocusable && it.contentDescription?.toString()?.substringBefore(". ") == name }
    private fun s(id: Int) = activity.getString(id)

    private val three = QsConfig(order = listOf(QsTile.PICTURE, QsTile.SOUND, QsTile.NETWORK) + (QsTile.entries - setOf(QsTile.PICTURE, QsTile.SOUND, QsTile.NETWORK)),
        hidden = QsTile.entries.toSet() - setOf(QsTile.PICTURE, QsTile.SOUND, QsTile.NETWORK))

    @Test
    fun everythingIsKept() {
        val c = three.toggleApp("a.b", "Films\tand\nmore").copy(shape = QsShape.HEXAGON, colour = QsColour.ACCENT,
            icons = mapOf("PICTURE" to QsIcon.Glyph("console"), "app:a.b" to QsIcon.Pack("p.q", "x"), "input:com.tv/.In/HW5" to QsIcon.Picture("QUJD+/=")))
        QsConfig.write(activity, c)
        assertEquals(c, QsConfig.read(activity))
        assertEquals("Films and more", c.names["a.b"])
        assertTrue(c.toggleApp("a.b").names.isEmpty())
    }

    /** Asking an app for its name opens its file; on the main thread that froze Core Keys. */
    @Test
    fun theNameIsTheOneKeptOrTheUsersOwn() {
        install("x.Films")
        val q = opened(three.toggleApp("x.Films", "Films"))
        assertTrue("Films" in tiles(q))
        AppTweaks.setName(activity, "x.Films", "Movie night", "Films")
        q.open(); lay(q)
        assertTrue("Movie night" in tiles(q))
        assertFalse(java.io.File("src/main/java/tv/corebuilds/launcher/QuickSettings.kt").readText().contains("loadLabel"))
    }

    @Test
    fun whatAnOlderCoreSavedStillReads() {
        activity.getSharedPreferences(QuickSettings.PREFS, 0).edit().clear().putString("qs_order", "SOUND,GONE,PICTURE").putString("qs_hidden", "VOLUME").commit()
        val c = QsConfig.read(activity)
        assertEquals(listOf(QsTile.SOUND, QsTile.PICTURE), c.order.take(2))
        assertEquals(QsTile.entries.size, c.order.size)
        assertEquals(setOf<QsItem>(QsTile.VOLUME), c.hidden)
        assertEquals(QsShape.CIRCLE, c.shape)
        assertTrue(c.icons.isEmpty())
        assertNull(QsIcon.parse("core|no such icon"))
        assertNull(QsIcon.parse("nonsense"))
    }

    @Test
    fun anAppHasATileWhileItIsInstalled() {
        install("x.Films")
        val q = opened(three.toggleApp("x.Films", "Films").toggleApp("x.Gone"))
        assertEquals(listOf(s(R.string.qs_picture), s(R.string.qs_sound), s(R.string.qs_network), "Films"), tiles(q))
        tile(q, "Films").performClick()
        assertEquals("x.Films", shadowOf(activity).nextStartedActivity.component?.packageName)
        // Its place waits for it.
        assertTrue(QsApp("x.Gone") in QsConfig.read(activity).order)
    }

    @Test
    fun aLockedAppAsksFirst() {
        install("x.Films")
        AppLock.setPin(activity, "1234")
        AppLock.setLocked(activity, "x.Films", true)
        val q = opened(three.toggleApp("x.Films", "Films"))
        var asked: String? = null
        q.onLocked = { asked = it }
        tile(q, "Films").performClick()
        assertEquals("x.Films", asked)
        assertNull(shadowOf(activity).nextStartedActivity)
        AppLock.clear(activity)
    }

    @Test
    fun holdOkMovesATile() {
        val q = opened(three)
        tile(q, s(R.string.qs_picture)).performLongClick()
        lay(q)
        assertEquals(listOf(R.string.option_move, R.string.input_change_icon, R.string.above_hide, R.string.qs_add_app).map(::s), tiles(q))
        tile(q, s(R.string.option_move)).performClick()
        lay(q)
        assertTrue(tile(q, s(R.string.qs_picture)).isFocused)
        q.move(View.FOCUS_RIGHT); lay(q)
        assertEquals(listOf(R.string.qs_sound, R.string.qs_picture, R.string.qs_network).map(::s), tiles(q))
        q.move(View.FOCUS_DOWN); lay(q)
        assertEquals(listOf(R.string.qs_sound, R.string.qs_network, R.string.qs_picture).map(::s), tiles(q))
        // Past the end: it stays.
        q.move(View.FOCUS_DOWN); q.move(View.FOCUS_RIGHT); lay(q)
        assertTrue(tile(q, s(R.string.qs_picture)).isFocused)
        // OK puts it down and opens nothing; the arrows walk again.
        tile(q, s(R.string.qs_picture)).performClick(); lay(q)
        assertNull(shadowOf(activity).nextStartedActivity)
        assertEquals(listOf(QsTile.SOUND, QsTile.NETWORK, QsTile.PICTURE), QsConfig.read(activity).shown)
        q.move(View.FOCUS_UP)
        assertTrue(tile(q, s(R.string.qs_sound)).isFocused)
    }

    @Test
    fun backStepsOutAndClosingKeepsTheMove() {
        val q = opened(three)
        tile(q, s(R.string.qs_picture)).performLongClick(); lay(q)
        q.back(); lay(q)
        assertTrue(q.isOpen)
        assertTrue(tile(q, s(R.string.qs_picture)).isFocused)
        tile(q, s(R.string.qs_picture)).performLongClick(); lay(q)
        tile(q, s(R.string.option_move)).performClick(); lay(q)
        q.move(View.FOCUS_RIGHT)
        q.close()
        assertFalse(q.isOpen)
        assertEquals(QsTile.SOUND, QsConfig.read(activity).shown.first())
    }

    @Test
    fun hideAndRemove() {
        install("x.Films")
        val q = opened(three.toggleApp("x.Films", "Films"))
        tile(q, s(R.string.qs_sound)).performLongClick(); lay(q)
        tile(q, s(R.string.above_hide)).performClick(); lay(q)
        assertEquals(listOf(s(R.string.qs_picture), s(R.string.qs_network), "Films"), tiles(q))
        assertTrue(QsTile.SOUND in QsConfig.read(activity).order)
        tile(q, "Films").performLongClick(); lay(q)
        tile(q, s(R.string.live_section_remove)).performClick(); lay(q)
        assertFalse(QsApp("x.Films") in QsConfig.read(activity).order)
    }

    @Test
    fun aPinOnCustomiseCoversTheTilesToo() {
        AppLock.setPin(activity, "1234")
        AppLock.setCustomiseLocked(activity, true)
        AppLock.unlocked = false
        val q = opened(three)
        var place: String? = null
        q.onEdit = { place = it }
        tile(q, s(R.string.qs_picture)).performLongClick()
        assertEquals(QuickSettings.EDIT_PAGE, place)
        assertFalse(q.isOpen)
        AppLock.clear(activity)
    }

    @Test
    fun theInputsMoveAsOne() {
        val c = QsConfig()
        val moved = c.moved(QsTile.INPUTS, QsTile.VOLUME, after = false)
        assertEquals(listOf(QsTile.INPUTS, QsTile.VOLUME, QsTile.PICTURE), moved.order.take(3))
        assertEquals(c.order.toSet(), moved.order.toSet())
        assertEquals(c, c.moved(QsApp("not.there"), QsTile.VOLUME, after = true))
    }

    @Test
    fun aPictureIsKeptSmallAndDrawnWhole() {
        fun picture(w: Int, h: Int, colour: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }
        val photo = QsIcons.make(64) { BitmapDrawable(activity.resources, picture(800, 300, Color.RED)) }!!
        assertTrue(photo.solid)
        assertEquals(Color.RED, photo.bitmap.getPixel(0, 0))
        // A logo on a clear background is fitted, not cut.
        val logo = picture(400, 100, Color.TRANSPARENT).apply { for (x in 0 until 400) for (y in 40 until 60) setPixel(x, y, Color.GREEN) }
        val drawn = QsIcons.make(64) { BitmapDrawable(activity.resources, logo) }!!
        assertFalse(drawn.solid)
        assertTrue(Color.alpha(drawn.bitmap.getPixel(2, 32)) > 200)
        assertEquals(0, Color.alpha(drawn.bitmap.getPixel(32, 4)))

        val file = java.io.File(activity.cacheDir, "big.png").apply { outputStream().use { picture(1600, 1600, Color.BLUE).compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val art = CustomArtStore.importImage(activity, android.net.Uri.fromFile(file), "quick")!!
        val kept = QsIcons.keep(activity, art) as QsIcon.Picture
        assertTrue("kept in ${kept.data.length} characters", kept.data.length < 12_000)
        assertNull("the saved copy goes", CustomArtStore.load(activity, art))
        assertNotNull(QsIcons.drawable(activity, QsIcon.parse(kept.stored())!!))
        assertNull(QsIcons.drawable(activity, QsIcon.Picture("not base64 !")))
    }
}
