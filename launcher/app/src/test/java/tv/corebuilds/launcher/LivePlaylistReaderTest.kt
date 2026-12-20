package tv.corebuilds.launcher

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.StringReader

/** LivePlaylist.reader splits a download the way Core Line's BoundedLineReader does. */
class LivePlaylistReaderTest {
    private fun lines(text: String, max: Int = 16 * 1024): List<String> {
        val r = LivePlaylist.LineReader(StringReader(text), max)
        return generateSequence { r.readLine() }.toList()
    }

    @Test
    fun splitsOnNewlineOnlyAndDropsATrailingCarriageReturn() {
        assertEquals(listOf("a", "b", "Lone\rCarriage", "", "end"), lines("a\r\nb\nLone\rCarriage\n\nend"))
        assertEquals(listOf("a"), lines("a\n"))
        assertEquals(emptyList<String>(), lines(""))
    }

    @Test
    fun capsALongLineAndKeepsReadingAfterIt() {
        assertEquals(listOf("abc", "xy", "abc"), lines("abcdefgh\nxy\nabcd", max = 3))
    }

    @Test
    fun aLineAcrossTheReadBufferEdgeStaysWhole() {
        val long = "x".repeat(64 * 1024 - 2) + "yz" + "tail"
        assertEquals(listOf("first", long, "last"), lines("first\n$long\r\nlast", max = 200_000))
    }
}
