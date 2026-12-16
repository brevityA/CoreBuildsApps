package tv.corebuilds.launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Rows of the user's own: three slots, a clean name, apps in the order they were added. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MyRowsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun sixSlotsThenNoMore() {
        context.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        assertEquals(RowKind.MY_1, MyRows.create(context, "Games")!!.kind)
        assertEquals(RowKind.MY_2, MyRows.create(context, "Kids")!!.kind)
        assertEquals(RowKind.MY_3, MyRows.create(context, "Music")!!.kind)
        assertEquals(RowKind.MY_4, MyRows.create(context, "Sport")!!.kind)
        assertEquals(RowKind.MY_5, MyRows.create(context, "News")!!.kind)
        assertEquals(RowKind.MY_6, MyRows.create(context, "Docs")!!.kind)
        assertNull(MyRows.create(context, "Seventh"))
        MyRows.delete(context, RowKind.MY_2)
        assertEquals(RowKind.MY_2, MyRows.create(context, "Films")!!.kind)
    }

    @Test
    fun appsKeepTheirOrderAndToggle() {
        context.getSharedPreferences(LauncherPreferences.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        val row = MyRows.create(context, "Games")!!
        MyRows.toggle(context, row.kind, "com.b")
        MyRows.toggle(context, row.kind, "com.a")
        assertEquals(listOf("com.b", "com.a"), MyRows.get(context, row.kind)!!.apps)
        MyRows.toggle(context, row.kind, "com.b")
        assertEquals(listOf("com.a"), MyRows.get(context, row.kind)!!.apps)
    }

    @Test
    fun namesAreOneShortLine() {
        assertEquals("Kids films", MyRows.clean("  Kids\n  films "))
        assertEquals(MyRows.NAME_MAX, MyRows.clean("x".repeat(60)).length)
        assertEquals("My row", MyRows.clean("   "))
    }

    @Test
    fun savedOrderKeepsAMyRowAndAddsNone() {
        val order = parseRowOrder("FAVOURITES,MY_1,CONTINUE")
        assertEquals(order.indexOf(RowKind.FAVOURITES) + 1, order.indexOf(RowKind.MY_1))
        assertEquals(false, RowKind.MY_2 in order)
    }
}
