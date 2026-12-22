package dev.corebuilds.line

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.5.0's in-app update failed its checksum and said nothing: the page had
 * promised "the installer opens when ready" and the installer never came.
 * Every failure now names a reason and the way out.
 */
class UpdateFailureTest {
    private fun message(why: String) = UpdateManager.failureMessage(IllegalStateException(why))

    @Test
    fun `a checksum mismatch says the download did not match`() {
        val m = message("APK checksum mismatch")
        assertTrue(m, m.contains("did not match the published update"))
        assertTrue(m, m.contains("Downloader code 7375676"))
    }

    @Test
    fun `a signature mismatch says so`() {
        assertTrue(message("APK signature does not match installed app").contains("signed differently"))
    }

    @Test
    fun `anything else is a failed download, never a raw exception`() {
        val m = message("java.net.SocketTimeoutException: https://example/secret")
        assertTrue(m, m.contains("the download failed"))
        assertTrue(m, !m.contains("example"))
    }
}
