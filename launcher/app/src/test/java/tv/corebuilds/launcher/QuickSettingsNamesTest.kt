package tv.corebuilds.launcher

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The names and marks on the tiles of Quick settings. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuickSettingsNamesTest {
    private fun texts(v: View): List<TextView> = when (v) {
        is TextView -> listOf(v)
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun restartIsWhole(size: QsSize) {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        QsConfig.write(activity, QsConfig(size = size))
        val quick = QuickSettings(activity)
        activity.setContentView(quick)
        quick.open()
        val w = activity.dp(960); val h = activity.dp(540)
        quick.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        quick.layout(0, 0, w, h)
        val name = activity.getString(R.string.restart_core)
        val title = texts(quick).single { it.text.toString() == name }
        val lines = title.layout
        assertTrue("$name is cut at $size", (0 until lines.lineCount).all { lines.getEllipsisCount(it) == 0 } && lines.getLineEnd(lines.lineCount - 1) == name.length)
        assertTrue("$name is taller than its tile", title.height <= activity.dp(size.tileDp))
    }

    @Test @Config(sdk = [35], qualifiers = "w960dp-h540dp-xhdpi")
    fun restartCoreIsWhole() = QsSize.entries.forEach { restartIsWhole(it) }

    @Test @Config(sdk = [35], qualifiers = "de-w960dp-h540dp-xhdpi")
    fun restartCoreIsWholeInGerman() = restartIsWhole(QsSize.SMALL)

    @Test @Config(sdk = [35], qualifiers = "fr-w960dp-h540dp-xhdpi")
    fun restartCoreIsWholeInFrench() = restartIsWhole(QsSize.SMALL)

    @Test @Config(sdk = [35], qualifiers = "pt-w960dp-h540dp-xhdpi")
    fun restartCoreIsWholeInPortuguese() = restartIsWhole(QsSize.SMALL)

    @Test @Config(sdk = [35], qualifiers = "it-w960dp-h540dp-xhdpi")
    fun restartCoreIsWholeInItalian() = restartIsWhole(QsSize.SMALL)

    @Test @Config(sdk = [35], qualifiers = "nl-w960dp-h540dp-xhdpi")
    fun restartCoreIsWholeInDutch() = restartIsWhole(QsSize.SMALL)

    @Test @Config(sdk = [35], qualifiers = "pl-w960dp-h540dp-xhdpi")
    fun restartCoreIsWholeInPolish() = restartIsWhole(QsSize.SMALL)

    @Test @Config(sdk = [35], qualifiers = "sv-w960dp-h540dp-xhdpi")
    fun restartCoreIsWholeInSwedish() = restartIsWhole(QsSize.SMALL)

    @Test @Config(sdk = [35], qualifiers = "da-w960dp-h540dp-xhdpi")
    fun restartCoreIsWholeInDanish() = restartIsWhole(QsSize.SMALL)

    @Test @Config(sdk = [35], qualifiers = "nb-w960dp-h540dp-xhdpi")
    fun restartCoreIsWholeInNorwegian() = restartIsWhole(QsSize.SMALL)

    @Test @Config(sdk = [35], qualifiers = "tr-w960dp-h540dp-xhdpi")
    fun restartCoreIsWholeInTurkish() = restartIsWhole(QsSize.SMALL)

    @Test @Config(sdk = [35])
    fun aDeviceOnAnInputShowsAController() {
        assertEquals(R.drawable.qs_game, TvInputs.icon(HdmiInput("h2", "HDMI 2", "Xbox")))
        assertEquals(R.drawable.qs_game, TvInputs.icon(HdmiInput("h2", "Xbox X", "HDMI 2 · Xbox", named = true)))
        assertEquals(R.drawable.qs_input, TvInputs.icon(HdmiInput("h1", "HDMI 1", null)))
        assertEquals(R.drawable.qs_input, TvInputs.icon(HdmiInput("h1", "Netflix", "HDMI 1", named = true)))
    }
}
