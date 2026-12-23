package tv.corebuilds.launcher

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.13.0's folded-in work: voice answers kept, the Remote safety line, Simple, Google shortcuts. */
class Features0130Test {
    // ---------------------------------------------------------------- voice grace

    @Test
    fun voiceKeysAreTheMicAndAssistantButtons() {
        assertTrue(VoiceGrace.isVoiceKey(KeyEvent.KEYCODE_SEARCH))
        assertTrue(VoiceGrace.isVoiceKey(KeyEvent.KEYCODE_VOICE_ASSIST))
        assertTrue(VoiceGrace.isVoiceKey(KeyEvent.KEYCODE_ASSIST))
        assertFalse(VoiceGrace.isVoiceKey(KeyEvent.KEYCODE_HOME))
        assertFalse(VoiceGrace.isVoiceKey(KeyEvent.KEYCODE_DPAD_CENTER))
    }

    @Test
    fun stockHomeIsLeftAloneForTenSecondsAfterVoice() {
        val t = 1_000_000L
        // Mic pressed 3 s ago: the answer opening in Google TV's Home stays.
        assertTrue(VoiceGrace.holdBack(t, voiceKeyAt = t - 3_000, assistantAt = 0))
        // The assistant came up 9 s ago (opened from a tile, not the key).
        assertTrue(VoiceGrace.holdBack(t, voiceKeyAt = 0, assistantAt = t - 9_000))
        // Long after: stock Home is bounced back to Core as before.
        assertFalse(VoiceGrace.holdBack(t, voiceKeyAt = t - 10_001, assistantAt = t - 20_000))
        // Never voiced at all.
        assertFalse(VoiceGrace.holdBack(t, voiceKeyAt = 0, assistantAt = 0))
        // A clock that went backwards never holds back.
        assertFalse(VoiceGrace.holdBack(t, voiceKeyAt = t + 5_000, assistantAt = 0))
    }

    // ---------------------------------------------------------------- remote safety

    @Test
    fun takenListsOnlyWhatCoreKeysActsOn() {
        val maps = listOf(
            KeyMapping(KeyEvent.KEYCODE_PROG_RED, Press.SHORT, KeyAction.QuickSettings),
            KeyMapping(KeyEvent.KEYCODE_PROG_RED, Press.LONG, KeyAction.Customise),
            KeyMapping(KeyEvent.KEYCODE_BUTTON_6, Press.SHORT, KeyAction.Customise),
        )
        val kept = KeyRemap.taken(maps, homeKept = true)
        assertEquals("Home", kept.first())
        // Settings and BUTTON_6 share a name: listed once. Two presses on Red: listed once.
        assertEquals(kept.size, kept.distinct().size)
        assertEquals(3, kept.size)
        val notKept = KeyRemap.taken(emptyList(), homeKept = false)
        assertEquals(listOf(KeyRemap.keyName(KeyEvent.KEYCODE_SETTINGS)), notKept)
    }

    // ---------------------------------------------------------------- Simple

    @Test
    fun simpleIsAPlainHomeAndLeavingKeepsIt() {
        val busy = HomeSettings(homeLayout = HomeLayout.HIVE, showRecents = true, showChannels = true, mediaRows = true,
            showWidgets = true, showFavourites = false, showContinue = false, showAllApps = false)
        val s = Simple.apply(busy)
        assertTrue(s.simple)
        assertEquals(HomeLayout.ROWS, s.homeLayout)
        assertTrue(s.showFavourites && s.showContinue && s.showAllApps)
        assertFalse(s.showRecents || s.showChannels || s.mediaRows || s.showWidgets)
        // Look is not Simple's business.
        assertEquals(busy.theme, s.theme)
        val out = Simple.leave(s)
        assertFalse(out.simple)
        assertEquals(s.copy(simple = false), out)
        // Applying twice changes nothing more.
        assertEquals(s, Simple.apply(s))
    }

    @Test
    fun simpleKeepsSearchAndSystemInItsShortList() {
        assertTrue(Simple.Item.SEARCH in Simple.ESSENTIALS)
        assertTrue(Simple.Item.SYSTEM in Simple.ESSENTIALS)
        assertTrue(Simple.ESSENTIALS.size <= 8)
    }

    @Test
    fun simpleIsOffByDefault() {
        assertFalse(HomeSettings().simple)
    }

    // ---------------------------------------------------------------- Google shortcuts

    @Test
    fun shortcutNamesRoundTripAndNeverLookLikeAPackage() {
        for (kind in Shortcuts.Kind.entries) {
            val name = Shortcuts.packageOf(kind)
            assertTrue(Shortcuts.isShortcut(name))
            assertEquals(kind, Shortcuts.kindOf(name))
        }
        assertFalse(Shortcuts.isShortcut("com.google.android.katniss"))
        assertNull(Shortcuts.kindOf("core.shortcut.unknown"))
        assertNull(Shortcuts.kindOf("com.example.app"))
    }
}
