package tv.corebuilds.drive

import android.app.Notification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandsTest {
    private fun p(s: String) = VoiceCommands.parse(s)

    @Test fun navigation() {
        assertEquals(Command.NavigateHome, p("Take me home"))
        assertEquals(Command.NavigateHome, p("navigate home please"))
        assertEquals(Command.NavigateHome, p("navigate to home"))
        assertEquals(Command.NavigateWork, p("Drive to work."))
        assertEquals(Command.NavigateTo("sydney opera house"), p("Navigate to Sydney Opera House"))
        assertEquals(Command.NavigateTo("the airport"), p("take me to the airport"))
        assertEquals(Command.NavigateTo("bunnings"), p("go to Bunnings"))
    }

    @Test fun findNearby() {
        assertEquals(Command.Find("petrol station"), p("find the nearest petrol station"))
        assertEquals(Command.Find("coffee"), p("where's a coffee"))
    }

    @Test fun media() {
        assertEquals(Command.Play, p("Play"))
        assertEquals(Command.Pause, p("pause music"))
        assertEquals(Command.Next, p("skip this"))
        assertEquals(Command.Previous, p("previous song"))
    }

    @Test fun callsMessagesAndApps() {
        assertEquals(Command.Call("mum"), p("Call Mum"))
        assertEquals(Command.Call("sam smith"), p("ring Sam Smith"))
        assertEquals(Command.ReadMessages, p("read my messages"))
        assertEquals(Command.Reply, p("reply"))
        assertEquals(Command.Reply, p("reply to Sam"))
        assertEquals(Command.Open("spotify"), p("open Spotify"))
    }

    @Test fun nonsenseIsUnknown() {
        assertTrue(p("purple elephants") is Command.Unknown)
        assertTrue(p("") is Command.Unknown)
        // "go" must not swallow words that only start with it.
        assertTrue(p("google something") is Command.Unknown)
    }

    @Test fun bestMatch() {
        val names = listOf("Sam Smith", "Mum", "Samantha Jones", "Work Office")
        assertEquals(1, VoiceCommands.bestMatch(names, "mum"))
        assertEquals(0, VoiceCommands.bestMatch(names, "sam smith"))
        assertEquals(0, VoiceCommands.bestMatch(names, "sam"))
        assertEquals(3, VoiceCommands.bestMatch(names, "the office"))
        assertEquals(-1, VoiceCommands.bestMatch(names, "dave"))
    }
}

class MessageRulesTest {
    private fun fields(
        category: String? = Notification.CATEGORY_MESSAGE, ongoing: Boolean = false, summary: Boolean = false, reply: Boolean = true,
        title: String? = "Sam", text: String? = "running late", styleSender: String? = null, styleText: String? = null,
        style: Boolean = false, conversation: String? = null, group: Boolean = false,
    ) = MessageFields(category, ongoing, summary, reply, title, text, styleSender, styleText, style, conversation, group)

    @Test fun plainMessage() {
        assertEquals(Triple("Sam", "Sam", "running late"), MessageRules.read(fields()))
    }

    @Test fun messagingStyleUsesTheLastMessage() {
        val r = MessageRules.read(fields(style = true, styleSender = "Alex", styleText = "here now", conversation = "Family", group = true))
        assertEquals(Triple("Alex", "Family", "here now"), r)
    }

    @Test fun theDriversOwnReplyIsNotReadBack() {
        assertNull(MessageRules.read(fields(style = true, styleSender = null, styleText = "Driving, I'll reply soon")))
    }

    @Test fun summariesOngoingAndNonMessagesAreSkipped() {
        assertNull(MessageRules.read(fields(summary = true)))
        assertNull(MessageRules.read(fields(ongoing = true)))
        assertNull(MessageRules.read(fields(category = Notification.CATEGORY_EMAIL, reply = false)))
        assertNull(MessageRules.read(fields(text = "  ")))
    }

    @Test fun longTextIsCut() {
        assertEquals(MessageRules.MAX_TEXT, MessageRules.read(fields(text = "x".repeat(1000)))!!.third.length)
    }

    private fun msg(group: Boolean = false, reply: Boolean = true, pkg: String = "com.whatsapp") =
        IncomingMessage("k", pkg, "Sam", "Sam", "hi", group, 0L, reply = if (reply) Notification.Action(0, "Reply", null) else null)

    @Test fun autoReplyRules() {
        val on = DriveSettings(autoReply = true)
        assertTrue(MessageRules.shouldAutoReply(on, msg(), driving = true, replied = emptySet()))
        assertFalse("off by default", MessageRules.shouldAutoReply(DriveSettings(), msg(), true, emptySet()))
        assertFalse("not while parked", MessageRules.shouldAutoReply(on, msg(), false, emptySet()))
        assertFalse("never to groups", MessageRules.shouldAutoReply(on, msg(group = true), true, emptySet()))
        assertFalse("app has no reply", MessageRules.shouldAutoReply(on, msg(reply = false), true, emptySet()))
        assertFalse("once per person", MessageRules.shouldAutoReply(on, msg(), true, setOf("com.whatsapp|Sam")))
        assertFalse("muted app", MessageRules.shouldAutoReply(on.copy(autoReplyMuted = setOf("com.whatsapp")), msg(), true, emptySet()))
    }
}

class CallRulesTest {
    @Test fun phases() {
        assertEquals(CallPhase.RINGING, CallRules.phase(Notification.CATEGORY_CALL, CallRules.TYPE_INCOMING, true, true))
        assertEquals(CallPhase.ACTIVE, CallRules.phase(Notification.CATEGORY_CALL, CallRules.TYPE_ONGOING, true, false))
        assertEquals(CallPhase.RINGING, CallRules.phase(null, CallRules.TYPE_SCREENING, false, false))
        assertEquals(CallPhase.RINGING, CallRules.phase(Notification.CATEGORY_CALL, 0, false, true))
        assertEquals(CallPhase.ACTIVE, CallRules.phase(Notification.CATEGORY_CALL, 0, true, false))
        assertNull(CallRules.phase(Notification.CATEGORY_MESSAGE, 0, false, false))
        assertNull("a missed call is not a call in progress", CallRules.phase(Notification.CATEGORY_CALL, 0, false, false))
    }

    @Test fun duration() {
        assertEquals("0:05", CallRules.duration(5_400))
        assertEquals("12:00", CallRules.duration(720_000))
        assertEquals("1:02:03", CallRules.duration(3_723_000))
    }
}

class DriveRulesTest {
    @Test fun active() {
        assertTrue(DriveRules.active(screenOpen = true, carPresentSince = null, now = 0))
        assertTrue(DriveRules.active(false, 1_000L, 2_000L))
        assertFalse(DriveRules.active(false, null, 2_000L))
        assertFalse("a missed disconnect expires", DriveRules.active(false, 0L, DriveRules.CAR_STALE_MS + 1))
    }

    @Test fun quietIsRestoredOnlyIfUnchanged() {
        val all = 1; val priority = 2; val none = 3
        assertEquals(all, DriveRules.restoreQuiet(current = priority, setByDrive = priority, previous = all))
        assertNull("the driver changed it meanwhile", DriveRules.restoreQuiet(none, priority, all))
        assertNull(DriveRules.restoreQuiet(priority, priority, priority))
    }
}

class StorageTest {
    @Test fun contactsRoundTrip() {
        val list = listOf(Contact("Sam, Smith", "+61 400 000 000"), Contact("Mum", "0400111222"))
        assertEquals(list, DrivePrefs.splitContacts(DrivePrefs.joinContacts(list)))
        assertEquals(emptyList<Contact>(), DrivePrefs.splitContacts(null))
    }

    @Test fun searchLinks() {
        assertEquals("geo:0,0?q=petrol%20station", Navigation.search(MapsApp.GOOGLE, "petrol station").uri)
        assertEquals("https://waze.com/ul?q=petrol%20station", Navigation.search(MapsApp.WAZE, "petrol station").uri)
    }
}
