package dev.corebuilds.line

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** XMLTV times the launcher's copy (Xmltv.time in LiveXmltv.kt) must read the same: ticker/tests/fixtures/xmltv-times.json. */
class SharedFixturesTest {
    @Test
    fun readsTheSharedXmltvTimes() {
        val cases = JSONObject(File("../../tests/fixtures/xmltv-times.json").readText()).getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONArray(i)
            val want = if (c.isNull(1)) null else c.getLong(1)
            assertEquals("\"${c.getString(0)}\"", want, XmltvTime.parse(c.getString(0)))
        }
    }
}
