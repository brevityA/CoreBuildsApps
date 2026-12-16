package tv.corebuilds.launcher

import android.content.Context
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FoldersTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun clean() {
        context.getSharedPreferences("folders", Context.MODE_PRIVATE).edit().clear().commit()
        Folders.reset()
    }

    @Test fun survivesARestart() {
        val kids = Folders.create(context, "Kids", "a.b")!!
        Folders.add(context, kids.id, "c.d")
        Folders.reset() // as if Core had restarted
        val back = Folders.get(context, kids.id)!!
        assertEquals("Kids", back.name)
        assertEquals(listOf("a.b", "c.d"), back.members)
    }

    @Test fun anAppIsInOneFolderAtMost() {
        val one = Folders.create(context, "One", "a.b")!!
        val two = Folders.create(context, "Two")!!
        Folders.add(context, two.id, "a.b")
        assertEquals(emptyList<String>(), Folders.get(context, one.id)!!.members)
        assertEquals(two.id, Folders.of(context, "a.b")!!.id)
    }

    @Test fun deletingAFolderKeepsItsAppsOutOfNoFolder() {
        val f = Folders.create(context, "Gone", "a.b")!!
        assertTrue(Folders.delete(context, f.id))
        assertNull(Folders.of(context, "a.b"))
    }

    @Test fun membersStayWhenTheyAreNotShown() {
        // Hidden or uninstalled apps are filtered when drawn, never dropped from the folder.
        val f = Folders.create(context, "Keep", "gone.app")!!
        Folders.reset()
        assertEquals(listOf("gone.app"), Folders.get(context, f.id)!!.members)
    }

    @Test fun aNewerOrBrokenDocumentReadsAsNoFolders() {
        assertEquals(emptyList<Folder>(), Folders.decode("""{"schemaVersion":99,"collections":[{"id":"x","type":"folder","name":"N","members":[]}]}"""))
        assertEquals(emptyList<Folder>(), Folders.decode("not json"))
    }

    @Test fun decodeKeepsOrderAndTheFirstClaimOnAnApp() {
        val json = """{"schemaVersion":1,"collections":[
            {"id":"b","type":"folder","name":"B","order":1,"members":["x","y"]},
            {"id":"a","type":"folder","name":"A","order":0,"members":["x"]},
            {"id":"c","type":"category","name":"C","order":2,"members":["z"]}]}"""
        val list = Folders.decode(json)
        assertEquals(listOf("a", "b"), list.map { it.id })
        assertEquals(listOf("x"), list[0].members)
        assertEquals(listOf("y"), list[1].members)
        assertEquals(list, Folders.decode(Folders.encode(list)))
    }

    @Test fun arrowsStopAtTheEdgesOfTheGrid() {
        val L = KeyEvent.KEYCODE_DPAD_LEFT; val R = KeyEvent.KEYCODE_DPAD_RIGHT
        val U = KeyEvent.KEYCODE_DPAD_UP; val D = KeyEvent.KEYCODE_DPAD_DOWN
        // 12 apps, 5 wide: rows 0-4, 5-9, 10-11.
        assertEquals(0, FolderOverlay.step(0, L, 12, 5))
        assertEquals(4, FolderOverlay.step(4, R, 12, 5))
        assertEquals(5, FolderOverlay.step(5, L, 12, 5))
        assertEquals(2, FolderOverlay.step(2, U, 12, 5))
        assertEquals(7, FolderOverlay.step(2, D, 12, 5))
        assertEquals(11, FolderOverlay.step(8, D, 12, 5)) // above the short last row: its last card
        assertEquals(11, FolderOverlay.step(11, D, 12, 5))
        assertEquals(11, FolderOverlay.step(11, R, 12, 5))
        assertEquals(6, FolderOverlay.step(11, U, 12, 5))
    }
}
