package tv.corebuilds.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdleTidyTest {
    private val services = """
ACTIVITY MANAGER SERVICES (dumpsys activity services)
  User 0 active services:
  * ServiceRecord{1a2b u0 com.radio.app/.PlayerService}
    intent={cmp=com.radio.app/.PlayerService}
    isForeground=true foregroundId=7 types=0x00000002
  * ServiceRecord{3c4d u0 com.quiet.app/.SyncService}
    intent={cmp=com.quiet.app/.SyncService}
    isForeground=false foregroundId=0
  * ServiceRecord{5e6f u0 com.vpn.app/.Tunnel}
    isForeground=true foregroundId=1
""".trimIndent()

    private val sessions = """
MEDIA SESSION SERVICE (dumpsys media_session)
  Sessions Stack - have 2 sessions:
    Player com.video.app/Player/12 (userId=0)
      ownerPid=1234, ownerUid=10120, userId=0
      package=com.video.app
      active=true
      state=PlaybackState {state=3, position=1200, buffered position=0, speed=1.0}
    Music com.paused.app/Music/3 (userId=0)
      package=com.paused.app
      state=PlaybackState {state=2, position=0, buffered position=0, speed=0.0}
""".trimIndent()

    @Test fun readsForegroundServicesAndPlayingSessions() {
        assertEquals(setOf("com.radio.app", "com.vpn.app"), IdleTidy.foregroundServices(services))
        assertEquals(setOf("com.video.app"), IdleTidy.playingSessions(sessions))
        assertTrue(IdleTidy.foregroundServices("").isEmpty())
    }

    @Test fun stopsOnlyWhatNoOneNeeds() {
        val survey = IdleTidy.Survey(
            open = listOf("com.last.app", "com.radio.app", "com.video.app", "com.kept.app", "com.google.android.youtube.tv", "com.old.app", "tv.corebuilds.launcher.prototype.xgimi"),
            foreground = setOf("com.radio.app"), playing = setOf("com.video.app"))
        val stop = IdleTidy.victims(survey, keep = setOf("com.kept.app"), system = { it.startsWith("com.google.") }, last = null)
        // The newest (last used), a foreground service, a playing session, the keep list, system apps and Core all stay.
        assertEquals(listOf("com.old.app"), stop)
        assertEquals(listOf("com.last.app", "com.old.app"),
            IdleTidy.victims(survey, setOf("com.kept.app"), { it.startsWith("com.google.") }, last = "com.something.else"))
    }

    @Test fun runsOnlyWhenOnQuietAndNotTooSoon() {
        val now = 100 * 60_000L
        assertTrue(IdleTidy.due(on = true, soundPlaying = false, lastAt = 0L, now = now))
        assertFalse(IdleTidy.due(on = false, soundPlaying = false, lastAt = 0L, now = now))
        assertFalse(IdleTidy.due(on = true, soundPlaying = true, lastAt = 0L, now = now))
        assertFalse(IdleTidy.due(on = true, soundPlaying = false, lastAt = now - IdleTidy.MIN_GAP_MS + 1, now = now))
        assertTrue(IdleTidy.due(on = true, soundPlaying = false, lastAt = now - IdleTidy.MIN_GAP_MS, now = now))
        // A clock set back never blocks it for good.
        assertTrue(IdleTidy.due(on = true, soundPlaying = false, lastAt = now + 60_000L, now = now))
    }

    @Test fun theSurveySplitsIntoItsThreeParts() {
        val recents = "* Recent #0: Task{a #5 type=standard A=10120:com.old.app U=0}\n"
        val out = recents + "__core_processes__\ncom.old.app\n__core_services__\n" + services + "\n__core_sessions__\n" + sessions
        val s = IdleTidy.parseSurvey(out)
        assertEquals(listOf("com.old.app"), s.open)
        assertEquals(setOf("com.radio.app", "com.vpn.app"), s.foreground)
        assertEquals(setOf("com.video.app"), s.playing)
    }
}
