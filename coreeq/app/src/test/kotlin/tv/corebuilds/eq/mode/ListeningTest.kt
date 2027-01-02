package tv.corebuilds.eq.mode

import android.app.Application
import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.corebuilds.eq.ListeningActivity
import tv.corebuilds.eq.R
import tv.corebuilds.eq.dsp.PeakingFilter
import tv.corebuilds.eq.ui.screens.ScreenHarness

/** One choice over the two old stores, and nothing already chosen changes until it is used. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = ScreenHarness.TV)
class ListeningTest {

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val types get() = app.getSharedPreferences(ContentTypePrefs.PREFS_NAME, Context.MODE_PRIVATE)
    private lateinit var modes: ContentModeStore
    private lateinit var listening: ListeningSettings

    private val netflix = "com.netflix.ninja"
    private val spotify = "com.spotify.tv.android"
    private val unknown = "com.example.player"

    @Before fun setUp() {
        ScreenHarness.prepareTv()
        modes = ContentModeStore(app)
        listening = ListeningSettings(app, modes)
    }

    /** What the service does when it sees these apps playing. */
    private fun playing(vararg apps: String) = modes.resolve(apps.toSet(), advanceTemporaryOverride = true).mode

    /** Both old screens, as they stored a choice. */
    private fun oldScreens(mode: ContentMode?, autoMode: Boolean?, type: ContentType?, autoType: Boolean?) {
        mode?.let { modes.selectMode(it) }
        autoMode?.let { modes.setAutomaticSwitching(it) }
        types.edit().apply {
            type?.let { putString(ContentTypePrefs.KEY_MANUAL_TYPE, it.key) }
            autoType?.let { putBoolean(ContentTypePrefs.KEY_AUTO_SWITCH, it) }
        }.commit()
    }

    @Test fun `opening the screen changes no stored choice, whatever the old screens left`() {
        for (mode in listOf(null) + ContentMode.entries) for (autoMode in listOf(null, true, false))
            for (type in listOf(null, ContentType.ANIME, ContentType.MUSIC)) for (autoType in listOf(null, true, false)) {
                app.getSharedPreferences("core_eq_modes", Context.MODE_PRIVATE).edit().clear().commit()
                types.edit().clear().commit()
                oldScreens(mode, autoMode, type, autoType)
                val before = app.getSharedPreferences("core_eq_modes", Context.MODE_PRIVATE).all to types.all
                ActivityScenario.launch(ListeningActivity::class.java).use { it.onActivity { ScreenHarness.idle() } }
                assertEquals(before, app.getSharedPreferences("core_eq_modes", Context.MODE_PRIVATE).all to types.all)
            }
    }

    @Test fun `before it is used, a known app without a rule still plays on the Everyday sound`() {
        oldScreens(null, true, null, null)
        assertEquals(ContentMode.EVERYDAY, playing(netflix))
        assertEquals(ContentType.MOVIE, listening.contentType())
    }

    @Test fun `a new install picks for itself, and says movies while a film app plays`() {
        assertTrue(listening.pickForMe)
        assertEquals(Listening.EVERYDAY, listening.current())
        playing(netflix)
        assertEquals(Listening.MOVIES, listening.current())
    }

    @Test fun `switching it on lets a known app choose both halves`() {
        oldScreens(ContentMode.GAMING, null, ContentType.ANIME, false)
        assertFalse(listening.pickForMe)
        listening.setPickForMe(true)
        assertEquals(ContentMode.MOVIE_TV, playing(netflix))
        assertEquals(ContentType.MOVIE, listening.contentType())
        assertEquals(ContentMode.EVERYDAY, playing(spotify))
        assertEquals(Listening.MUSIC, listening.current())
        assertEquals(ContentMode.EVERYDAY, playing(unknown))
        assertEquals(Listening.EVERYDAY, listening.current())
    }

    @Test fun `switching it off stays on what is playing`() {
        listening.setPickForMe(true)
        playing(netflix)
        listening.setPickForMe(false)
        playing(spotify)
        assertFalse(listening.pickForMe || listening.onlyPartFollowsApp)
        assertEquals(Listening.MOVIES, listening.current())
    }

    @Test fun `a choice made while it picks lasts until another app plays, content type included`() {
        listening.setPickForMe(true)
        playing(netflix)
        listening.choose(Listening.NEWS)
        assertEquals(Listening.NEWS, listening.current())
        assertEquals(ContentType.NEWS, listening.contentType(setOf(netflix)))
        playing(netflix)
        assertEquals("the same app keeps it", Listening.NEWS, listening.current())
        playing(spotify)
        assertEquals(Listening.MUSIC, listening.current())
        assertNull(modes.overrideType())
    }

    @Test fun `every row can be chosen, with and without Pick for me`() {
        for (pick in listOf(true, false)) for (kind in Listening.entries) {
            listening.setPickForMe(pick)
            listening.choose(kind)
            assertEquals("pick=$pick", kind, listening.current())
            assertEquals(pick, listening.pickForMe)
        }
    }

    @Test fun `a finer type from the old screen survives choosing its own row, not another`() {
        oldScreens(ContentMode.MOVIE_TV, false, ContentType.ANIME, false)
        assertEquals(Listening.MOVIES, listening.current())
        listening.choose(Listening.MOVIES)
        assertEquals(ContentType.ANIME, listening.contentType())
        listening.choose(Listening.GAMING)
        listening.choose(Listening.MOVIES)
        assertEquals(ContentType.MOVIE, listening.contentType())
    }

    @Test fun `a mode chosen by hand while the type follows the app is shown as part following`() {
        oldScreens(ContentMode.GAMING, null, null, null)
        assertFalse(listening.pickForMe)
        assertTrue(listening.onlyPartFollowsApp)
        listening.choose(Listening.GAMING)
        assertFalse(listening.onlyPartFollowsApp)
        playing(spotify)
        assertEquals(ContentType.GAMING, listening.contentType())
    }

    @Test fun `an app rule decides both halves, beats the known list, and can be forgotten`() {
        listening.setAppRule(netflix, Listening.NEWS)
        assertEquals(ContentMode.EVERYDAY, playing(netflix))
        assertEquals(Listening.NEWS, listening.current())
        assertEquals(mapOf(netflix to Listening.NEWS), listening.appRules())
        listening.setAppRule(netflix, null)
        playing(netflix)
        assertEquals(Listening.MOVIES, listening.current())
        assertTrue(listening.appRules().isEmpty())
    }

    @Test fun `a rule from the old screen keeps its mode and leaves the type alone`() {
        modes.setAutomaticSwitching(true)
        modes.setAppRule(spotify, ContentMode.GAMING)
        assertEquals(ContentMode.GAMING, playing(spotify))
        assertEquals(ContentType.MUSIC, listening.contentType())
        assertEquals(Listening.GAMING, listening.appRules()[spotify])
    }

    private val boost = listOf(PeakingFilter(100.0, 1.0, 3.0))

    @Test fun `on a new install a sound saved for movies plays when a film app does`() {
        listening.saveSound("room", ContentMode.MOVIE_TV, boost)
        assertTrue(listening.pickForMe)
        assertEquals(ContentMode.MOVIE_TV, playing(netflix))
        assertEquals(ContentMode.EVERYDAY, playing(spotify))
    }

    @Test fun `a movie sound saved by an earlier version waits until Pick for me is switched on`() {
        modes.saveModeFilters("room", ContentMode.MOVIE_TV, boost)
        assertFalse(listening.pickForMe)
        assertTrue(listening.onlyPartFollowsApp)
        assertEquals(ContentMode.EVERYDAY, playing(netflix))
        listening.saveSound("room", ContentMode.GAMING, boost)
        assertEquals("saving another one does not start it either", ContentMode.EVERYDAY, playing(netflix))
        listening.setPickForMe(true)
        assertEquals(ContentMode.MOVIE_TV, playing(netflix))
    }

    @Test fun `saving a sound keeps the row chosen just now`() {
        modes.setAutomaticSwitching(true)
        playing(netflix)
        listening.choose(Listening.GAMING)
        listening.saveSound("room", ContentMode.GAMING, boost)
        assertEquals(Listening.GAMING, listening.current())
        assertEquals(ContentMode.GAMING, playing(netflix))
    }

    @Test fun `a content type belongs to exactly one row, and the screen uses the same words`() {
        for (type in ContentType.entries) assertEquals(type.name, 1, Listening.entries.count { it.covers(type) })
        val words = mapOf(
            Listening.MOVIES to (R.string.listening_movies to R.string.listening_movies_note),
            Listening.EVERYDAY to (R.string.listening_everyday to R.string.listening_everyday_note),
            Listening.GAMING to (R.string.listening_gaming to R.string.listening_gaming_note),
            Listening.MUSIC to (R.string.listening_music to R.string.listening_music_note),
            Listening.NEWS to (R.string.listening_news to R.string.listening_news_note)
        )
        for (kind in Listening.entries) {
            assertEquals(kind.title, app.getString(words.getValue(kind).first))
            assertEquals(kind.examples, app.getString(words.getValue(kind).second))
        }
    }
}
