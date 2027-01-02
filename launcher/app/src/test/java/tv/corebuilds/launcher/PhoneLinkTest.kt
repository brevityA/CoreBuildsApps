package tv.corebuilds.launcher

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask

/** The phone link: its cipher, who it lets in, when it ends, and what it may do to Home. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = HomeHarness.TV)
class PhoneLinkTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val here = InetAddress.getLoopbackAddress()

    @Before fun fresh() { HomeHarness.prepareTv(); AppLock.clear(app); KidsLimits.forgetForTest(); PhoneLink.stop() }
    @After fun over() { PhoneLink.stop(); PhoneLink.home = null; PhoneLink.onChange = null }

    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** Off the main thread, which is kept running meanwhile: the link asks it things. */
    private fun <T> away(act: () -> T): T {
        val task = FutureTask(Callable { act() })
        Thread(task).start()
        val until = System.nanoTime() + 20_000_000_000L
        while (!task.isDone) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(2); check(System.nanoTime() < until) { "no answer" } }
        return task.get()
    }

    private val port get() = Regex(":(\\d+)/#").find(PhoneLink.link!!)!!.groupValues[1].toInt()
    private val key get() = Base64.decode(PhoneLink.link!!.substringAfter('#'), Base64.URL_SAFE)

    private fun http(port: Int, head: String, body: ByteArray = ByteArray(0)): Pair<Int, ByteArray> = Socket(here, port).use { s ->
        s.soTimeout = 8_000
        s.getOutputStream().apply { write(head.toByteArray()); write(body); flush() }
        val all = try { s.getInputStream().readBytes() } catch (_: java.net.SocketException) { ByteArray(0) }
        val text = String(all, Charsets.ISO_8859_1)
        val at = text.indexOf("\r\n\r\n")
        if (at < 0) 0 to ByteArray(0) else text.substring(9, 12).toInt() to all.copyOfRange(at + 4, all.size)
    }

    private fun post(sealed: ByteArray, p: Int = port) = away { http(p, "POST /c HTTP/1.1\r\nHost: tv\r\nContent-Length: ${sealed.size}\r\n\r\n", sealed) }

    private var n = 0L
    private fun sealed(json: JSONObject, extra: ByteArray = ByteArray(0), k: ByteArray = key, page: String = "0123456789ab", number: Long = ++n) =
        PhoneCrypto.seal(k, PhoneCrypto.TO_TV, PhoneLink.pack(json.put("page", page).put("n", number)) + extra)

    private fun ask(json: JSONObject, extra: ByteArray = ByteArray(0)): JSONObject {
        val k = key
        val (status, body) = post(sealed(json, extra))
        assertEquals(200, status)
        val plain = PhoneCrypto.open(k, PhoneCrypto.TO_PHONE, body)!!
        return JSONObject(String(plain, 4, ByteBuffer.wrap(plain).int)).also { assertEquals(n, it.getLong("n")) }
    }
    private fun ask(what: String) = ask(JSONObject().put("do", what))

    @Test fun theCipherIsTheStandardOne() {
        // RFC 8439, 2.8.2; tests/test_launcher_phone.py holds the page's own to the same answer.
        val k = ByteArray(32) { (0x80 + it).toByte() }
        val text = "Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, sunscreen would be it.".toByteArray()
        val aad = String(hex("50515253"), Charsets.ISO_8859_1)
        val s = PhoneCrypto.seal(k, aad, text, hex("070000004041424344454647"))
        assertArrayEquals(hex("d31a8d34648e60db7b86afbc53ef7ec2"), s.copyOfRange(12, 28))
        assertArrayEquals(text, PhoneCrypto.open(k, aad, s))
        assertNull("another way", PhoneCrypto.open(k, PhoneCrypto.TO_TV, s))
        s[20] = (s[20] + 1).toByte()
        assertNull("changed on the way", PhoneCrypto.open(k, aad, s))
        assertNull(PhoneCrypto.open(k, aad, ByteArray(5)))
    }

    @Test fun offUntilStartedAndANewKeyEachTime() {
        assertFalse(PhoneLink.on)
        assertNull(PhoneLink.link)
        assertFalse("no network", PhoneLink.start(app, null))
        assertTrue(PhoneLink.start(app, here))
        val first = PhoneLink.link!!
        val firstPort = port
        assertEquals(32, key.size)
        assertTrue(app.getSharedPreferences(Bridge.PREFS, Context.MODE_PRIVATE).getBoolean(PhoneLink.KEY_ON, false))
        assertTrue(PhoneLink.start(app, here))
        assertNotEquals(first.substringAfter('#'), PhoneLink.link!!.substringAfter('#'))
        val now = port
        PhoneLink.stop()
        assertFalse(app.getSharedPreferences(Bridge.PREFS, Context.MODE_PRIVATE).getBoolean(PhoneLink.KEY_ON, false))
        for (p in setOf(firstPort, now)) assertTrue("closed", try { Socket(here, p).close(); false } catch (_: java.io.IOException) { true })
    }

    @Test fun thePageHoldsNoSecretAndNothingElseIsServed() {
        PhoneLink.start(app, here)
        val p = port
        val (status, body) = away { http(p, "GET / HTTP/1.1\r\nHost: tv\r\n\r\n") }
        val page = String(body)
        assertEquals(200, status)
        assertFalse(page.contains(PhoneLink.link!!.substringAfter('#')))
        assertFalse("__WORDS__ or __LANG__ left in", page.contains("__"))
        assertTrue(page.contains(app.getString(R.string.phone_type_hint)))
        assertEquals(404, away { http(p, "GET /../shared_prefs HTTP/1.1\r\n\r\n") }.first)
        assertEquals(405, away { http(p, "DELETE / HTTP/1.1\r\n\r\n") }.first)
        assertEquals(400, away { http(p, "nonsense\r\n\r\n") }.first)
        assertEquals(411, away { http(p, "POST /c HTTP/1.1\r\n\r\n") }.first)
        assertEquals(413, away { http(p, "POST /c HTTP/1.1\r\nContent-Length: 99999999\r\n\r\n") }.first)
        assertEquals(411, away { http(p, "POST /c HTTP/1.1\r\nContent-Length: -4\r\n\r\n") }.first)
    }

    @Test fun onlyTheScannedKeyAndOnlyOnce() {
        PhoneLink.start(app, here)
        val hello = { JSONObject().put("do", "hello") }
        assertEquals(403, post(sealed(hello(), k = PhoneCrypto.newKey())).first)
        assertEquals(403, post(ByteArray(40)).first)
        assertFalse(PhoneLink.joined)
        val good = sealed(hello())
        assertEquals(200, post(good).first)
        assertTrue(PhoneLink.joined)
        assertEquals("sent again", 403, post(good).first)
        assertEquals("older", 403, post(sealed(hello(), number = n)).first)
        assertEquals("another phone counts for itself", 200, post(sealed(hello(), page = "ba9876543210", number = 1)).first)
        assertEquals("the last key", 403, run { val old = key; PhoneLink.start(app, here); post(sealed(hello(), k = old)).first })
    }

    @Test fun itEndsByItselfAndFromThePhone() {
        PhoneLink.start(app, here)
        ask("hello")
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(PhoneLink.IDLE_MS - 60_000))
        assertTrue(PhoneLink.on)
        ask("hello")
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(PhoneLink.IDLE_MS - 60_000))
        assertTrue("used since", PhoneLink.on)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(61_000))
        assertFalse("30 minutes unused", PhoneLink.on)
        PhoneLink.start(app, here)
        assertTrue(ask("bye").getBoolean("ok"))
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        assertFalse(PhoneLink.on)
    }

    @Test fun nonsenseIsTurnedDownAndChangesNothing() {
        PhoneLink.start(app, here)
        for (bad in listOf("key", "text", "x", "")) assertFalse(bad, ask(bad).getBoolean("ok"))
        assertFalse(ask(JSONObject().put("do", "key").put("key", "power")).getBoolean("ok"))
        assertFalse(ask(JSONObject().put("do", "text").put("text", "a".repeat(2_001))).getBoolean("ok"))
        assertEquals("no Home", "home", ask("home").getString("why"))
        assertEquals("nothing in front", "apps", ask(JSONObject().put("do", "key").put("key", "up")).getString("why"))
    }

    @Test fun homeIsArrangedOnlyWhileItIsOnScreen() {
        ActivityScenario.launch(LauncherActivity::class.java).use { sc ->
            HomeHarness.settle()
            PhoneLink.start(app, here)
            lateinit var favs: List<String>
            sc.onActivity { a -> a.apps.take(3).forEach { if (it.packageName !in a.state.favourites) a.setFavourite(it, true, announce = false) }; favs = a.state.favourites }
            HomeHarness.settle()
            val home = ask("home")
            assertEquals(favs, (0 until home.getJSONArray("favourites").length()).map { home.getJSONArray("favourites").getJSONObject(it).getString("id") })
            val turned = favs.reversed()
            assertTrue(ask(JSONObject().put("do", "favourites").put("order", org.json.JSONArray(turned + "gone.app"))).getBoolean("ok"))
            sc.onActivity { assertEquals(turned, it.state.favourites) }
            val rows = home.getJSONArray("rows")
            val order = (0 until rows.length()).map { rows.getJSONObject(it).getString("id") }.reversed()
            assertTrue(ask(JSONObject().put("do", "rows").put("order", org.json.JSONArray(order))).getBoolean("ok"))
            sc.onActivity {
                assertEquals(RowKind.WIDGETS, it.state.settings.rowOrder.first())
                assertEquals(order, it.state.settings.rowOrder.map { k -> k.name }.filter { k -> k in order })
                assertEquals(order.size + 1, it.state.settings.rowOrder.size)
            }
            assertTrue(ask(JSONObject().put("do", "row").put("id", "RECENT").put("on", false)).getBoolean("ok"))
            val app0 = favs[0]
            assertTrue(ask(JSONObject().put("do", "app").put("id", app0).put("hidden", true)).getBoolean("ok"))
            sc.onActivity { assertFalse(it.state.settings.showRecents); assertTrue(app0 in it.state.hidden) }
            assertFalse(ask(JSONObject().put("do", "app").put("id", "not.there").put("hidden", true)).getBoolean("ok"))
            assertFalse("no picture", ask(JSONObject().put("do", "picture")).getBoolean("ok"))
            assertFalse("not a look", ask(JSONObject().put("do", "use look").put("look", "{}")).getBoolean("ok"))
            val look = ask("look").getString("look")
            assertTrue(ask(JSONObject().put("do", "use look").put("look", look)).getBoolean("ok"))
            // The kids' lock over Home: the phone is no way round it.
            sc.onActivity { it.showKidsLock(KidsLimits.State(0, KidsLimits.Why.BEDTIME, System.currentTimeMillis() + 1)) }
            assertEquals("home", ask(JSONObject().put("do", "row").put("id", "RECENT").put("on", true)).getString("why"))
            sc.onActivity { it.hideKidsLock() }
            sc.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            assertEquals("home", ask(JSONObject().put("do", "favourites").put("order", org.json.JSONArray(favs))).getString("why"))
        }
        assertNull("Home has gone", PhoneLink.home)
    }

    @Test fun onlyPlainWordsReachTheShell() {
        assertEquals("tom%shanks%s1994", PhoneInput.shellText("tom hanks 1994"))
        assertEquals("me@example.com", PhoneInput.shellText("me@example.com"))
        for (bad in listOf("it's", "a;reboot", "\$(id)", "`id`", "a\nb", "é", "100%", "a\\b", "\"", "a&b", "", "x".repeat(501))) assertNull(bad, PhoneInput.shellText(bad))
    }

    @Test fun whatThePhoneDidNotKnowOfStays() {
        assertEquals(listOf("c", "a", "b"), PhoneHomeOf.inOrder(listOf("a", "b", "c"), listOf("c", "c", "x", "a")))
        assertEquals(listOf("a", "b"), PhoneHomeOf.inOrder(listOf("a", "b"), emptyList()))
    }

    @Test fun onlyAHomeNetworkMayCall() {
        fun home(s: String) = PhoneServer.homeAddress(InetAddress.getByName(s))
        for (yes in listOf("192.168.1.9", "10.0.0.2", "172.16.0.1", "172.31.255.1")) assertTrue(yes, home(yes))
        for (no in listOf("8.8.8.8", "172.32.0.1", "127.0.0.1", "169.254.1.1", "0.0.0.0", "fe80::1", "fd00::1")) assertFalse(no, home(no))
    }
}
