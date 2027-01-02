package tv.corebuilds.launcher

import android.util.Log
import java.io.Closeable
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * The page and the one address it talks to, on the TV's own home-network address. Nothing else
 * is served: GET / is the page, which holds no secret, and POST /c carries sealed messages
 * ([PhoneCrypto]). Runs only between [PhoneLink.start] and [PhoneLink.stop].
 */
internal class PhoneServer(
    private val page: () -> ByteArray,
    /** A sealed request and its sealed answer; null refuses it. */
    private val answer: (ByteArray) -> ByteArray?,
) : Closeable {
    private val server = ServerSocket()
    private val open = ConcurrentHashMap.newKeySet<Socket>()
    private val workers = ThreadPoolExecutor(WORKERS, WORKERS, 5, TimeUnit.SECONDS, ArrayBlockingQueue(WAITING)).apply { allowCoreThreadTimeOut(true) }
    @Volatile private var closed = false
    val port get() = server.localPort

    fun start(address: InetAddress) {
        server.reuseAddress = true
        server.bind(InetSocketAddress(address, 0), WAITING)
        Thread({ accept() }, "CorePhone").apply { isDaemon = true }.start()
    }

    private fun accept() {
        while (!closed) {
            val s = try { server.accept() } catch (_: java.io.IOException) { if (closed) return; continue }
            if (!homeAddress(s.inetAddress) && !(server.inetAddress.isLoopbackAddress && s.inetAddress.isLoopbackAddress)) { shut(s); continue }
            open += s
            // close() may have run between accept and here.
            if (closed) { shut(s); return }
            try {
                workers.execute { try { serve(s) } finally { shut(s) } }
            } catch (_: RejectedExecutionException) {
                shut(s)
            }
        }
    }

    private fun shut(s: Socket) {
        open -= s
        try { s.close() } catch (_: java.io.IOException) {}
    }

    private fun serve(s: Socket) {
        try {
            // Browsers open connections ahead of need: one that says nothing does not hold a worker for long.
            s.soTimeout = FIRST_MS
            s.tcpNoDelay = true
            val until = System.nanoTime() + REQUEST_MS * 1_000_000L
            val input = s.getInputStream().buffered()
            val head = readHead(input, until) ?: return send(s, 400)
            s.soTimeout = READ_MS
            val lines = head.split("\r\n")
            val (method, target) = lines[0].split(' ').takeIf { it.size == 3 } ?: return send(s, 400)
            when {
                method == "GET" && target == "/" -> send(s, 200, "text/html; charset=utf-8", page())
                method == "GET" -> send(s, 404)
                method == "POST" && target == "/c" -> {
                    val size = lines.firstOrNull { it.startsWith("content-length:", ignoreCase = true) }?.substringAfter(':')?.trim()?.toIntOrNull()
                    when {
                        size == null || size < 0 -> send(s, 411)
                        size > MAX_BODY -> send(s, 413)
                        else -> {
                            val body = readBody(input, size, until) ?: return send(s, 408)
                            val out = answer(body)
                            if (out == null) send(s, 403) else send(s, 200, "application/octet-stream", out)
                        }
                    }
                }
                else -> send(s, 405)
            }
        } catch (_: java.io.IOException) {
            // The phone went away.
        } catch (e: Exception) {
            // Never the message: a request can hold what somebody typed.
            Log.w("CorePhone", "request failed: ${e.javaClass.simpleName}")
        } catch (_: OutOfMemoryError) {
            Log.w("CorePhone", "a picture too large for this TV")
        }
    }

    private fun send(s: Socket, status: Int, type: String = "text/plain", body: ByteArray = ByteArray(0)) {
        val out = s.getOutputStream()
        out.write(("HTTP/1.1 $status ${if (status == 200) "OK" else "No"}\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n$HEADERS\r\n").toByteArray())
        out.write(body)
        out.flush()
    }

    override fun close() {
        closed = true
        try { server.close() } catch (_: java.io.IOException) {}
        open.forEach(::shut)
        workers.shutdownNow()
    }

    companion object {
        private const val WORKERS = 6
        private const val WAITING = 16
        private const val FIRST_MS = 3_000
        private const val READ_MS = 10_000
        private const val REQUEST_MS = 40_000L
        private const val MAX_HEAD = 16 * 1024
        /** A 4K photo the page has already made smaller. */
        const val MAX_BODY = 12 * 1024 * 1024
        /** The page runs only its own code, talks only to this TV, and cannot be put inside another page. */
        private const val HEADERS = "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\n" +
            "Content-Security-Policy: default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src blob: data:; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'\r\n" +
            "Connection: close\r\n"

        internal fun readHead(input: InputStream, until: Long): String? {
            val b = StringBuilder()
            while (b.length < MAX_HEAD) {
                if (System.nanoTime() > until) return null
                val c = input.read()
                if (c < 0) return null
                b.append(c.toChar())
                if (c == '\n'.code && b.endsWith("\r\n\r\n")) return b.toString()
            }
            return null
        }

        private fun readBody(input: InputStream, size: Int, until: Long): ByteArray? {
            val out = ByteArray(size)
            var at = 0
            while (at < size) {
                if (System.nanoTime() > until) return null
                val n = input.read(out, at, size - at)
                if (n < 0) return null
                at += n
            }
            return out
        }

        /** 10.x, 172.16–31.x or 192.168.x: a home network, never the internet. */
        fun homeAddress(a: InetAddress?): Boolean = a is Inet4Address && a.isSiteLocalAddress

        /** The TV's address on the home network: Ethernet or Wi-Fi, never a VPN's. */
        fun lanAddress(): InetAddress? = try {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isPointToPoint && !it.name.startsWith("p2p") && !it.name.startsWith("tun") }
                .sortedBy { if (it.name.startsWith("eth")) 0 else if (it.name.startsWith("wlan")) 1 else 2 }
                .firstNotNullOfOrNull { n -> n.inetAddresses.toList().firstOrNull(::homeAddress) }
        } catch (_: java.net.SocketException) {
            null
        }
    }
}
