package tv.corebuilds.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** On a Spanish TV, search and the weather speak Spanish, and the English search words still work. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es")
class TranslationTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun searchTitlesFollowTheTvLanguage() {
        val bt = SmartSearch.search(context, "blu", emptyList(), emptyList())
        assertTrue(bt.any { it.kind == SmartSearch.Kind.SETTING && it.title == "Bluetooth" })
        // A Spanish word finds the page by its Spanish title.
        val screen = SmartSearch.search(context, "pantalla", emptyList(), emptyList())
        assertTrue(screen.any { it.title == "Pantalla" && it.meta == "Ajustes de la TV" })
        assertEquals("Buscar “dune” en Google TV", SmartSearch.search(context, "dune", emptyList(), emptyList()).last().title)
    }

    @Test
    fun theWeatherIsNamedInTheTvLanguage() {
        assertEquals("Nublado", Weather(12.0, 3).label(context))
        assertEquals("", Weather(12.0, 1000).label(context))
    }
}
