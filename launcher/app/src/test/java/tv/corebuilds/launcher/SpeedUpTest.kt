package tv.corebuilds.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    fun theSecondPassLoadsEachAppsProfileBeforeItsCompile() {
        assertEquals(
            "am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE -n a.b/androidx.profileinstaller.ProfileInstallReceiver" +
                " ; cmd package compile -m speed-profile a.b" +
                " ; am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE -n c.d/androidx.profileinstaller.ProfileInstallReceiver" +
                " ; cmd package compile -m speed-profile c.d",
            SpeedUp.profileCommand(listOf("a.b", "c.d")),
        )
    }

    /** As Android 14 prints it, over adb's terminal (CR LF), cut to the lines that matter. */
    @Test
    fun readsTheMainApksStateOnAndroid14() {
        val out = """
            |Dexopt state:
            |  [android]
            |  [com.android.vending]
            |    path: /data/app/~~x==/com.android.vending-y==/base.apk
            |      x86: [status=speed-profile] [reason=install-dm] [primary-abi]
            |        [location is /data/app/~~x==/com.android.vending-y==/oat/x86/base.odex]
            |    known secondary dex files:
            |      /data/user/0/com.android.vending/app_dg_cache/2F/the.apk
            |        x86: [status=error] [reason=error] [primary-abi]
            |  [com.two.abis]
            |    path: /data/app/~~x==/com.two.abis-y==/base.apk
            |      arm64: [status=run-from-apk] [reason=unknown]
            |        [location is error]
            |      arm: [status=speed-profile] [reason=cmdline] [primary-abi]
            |  [com.split.app]
            |    path: /data/app/~~x==/com.split.app-y==/base.apk
            |      x86: [status=verify] [reason=install] [primary-abi]
            |    path: /data/app/~~x==/com.split.app-y==/split_config.apk
            |      x86: [status=speed-profile] [reason=cmdline] [primary-abi]
        """.trimMargin().replace("\n", "\r\n")
        assertEquals(
            mapOf("com.android.vending" to "speed-profile", "com.two.abis" to "speed-profile", "com.split.app" to "verify"),
            DexState.parse(out),
        )
    }

    /** Android 11 to 13: no location line and no primary-abi mark; the app's own architecture comes first. */
    @Test
    fun readsTheMainApksStateBeforeAndroid14() {
        val out = """
            |Dexopt state:
            |  [org.videolan.vlc]
            |    path: /data/app/~~x==/org.videolan.vlc-y==/base.apk
            |      arm64: [status=speed-profile] [reason=cmdline]
            |      arm: [status=verify] [reason=install]
            |      used by other apps: [com.zeta.player]
            |      known secondary dex files:
            |        /data/user/0/org.videolan.vlc/files/x.dex
            |          arm64: [status=run-from-apk] [reason=unknown]
            |  [com.broken]
            |    path: /data/app/~~x==/com.broken-y==/base.apk
            |      arm64: [Exception]: No such file
        """.trimMargin()
        assertEquals(mapOf("org.videolan.vlc" to "speed-profile"), DexState.parse(out))
        assertEquals(emptyMap<String, String>(), DexState.parse("Can't find service: package"))
    }

    @Test
    fun onlyACompiledStateCounts() {
        for (state in listOf("speed-profile", "speed", "everything")) assertTrue(state, DexState.compiled(state))
        for (state in listOf("verify", "run-from-apk", "quicken", "extract", "error", "unknown", null)) assertFalse("$state", DexState.compiled(state))
    }
}
