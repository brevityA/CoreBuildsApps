package tv.corebuilds.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedUpTest {
    @Test
    fun readsPackageNamesAndDropsCoreAndAnythingOdd() {
        val out = "package:com.zeta.player\npackage:tv.corebuilds.launcher.prototype.beta\r\n" +
            "package:org.videolan.vlc\n\npackage:com.zeta.player\npackage:evil; reboot\npackage:noDots\nWARNING: x\n"
        val got = SpeedUp.parsePackages(out, setOf("tv.corebuilds.launcher.prototype.beta"))
        assertEquals(listOf("com.zeta.player", "org.videolan.vlc"), got)
    }

    @Test
    fun oneAdbLinePerBatchWithoutForce() {
        assertEquals(
            "cmd package compile -m speed-profile a.b ; cmd package compile -m speed-profile c.d",
            SpeedUp.command(listOf("a.b", "c.d")),
        )
    }

    @Test
    fun countsAndroidsAnswerPerApp() {
        assertEquals(2, SpeedUp.successes("Success\nFailure: package c.d could not be compiled\nSuccess\n"))
        assertEquals(0, SpeedUp.successes("Error: unknown package\nNot Success"))
    }
}
