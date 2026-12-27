package tv.corebuilds.launcher

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.RSAPublicKey

/**
 * The ADB wire protocol, spoken to this TV's own adbd on 127.0.0.1:5555, the way
 * Launcher Manager runs its shell commands. It works only where the owner switched on
 * network debugging (a TV's "ADB over network", or `adb tcpip 5555` once from a computer),
 * and the first time the TV shows Android's "Allow debugging?" prompt for Core's key.
 * Nothing leaves the TV: the socket is the loopback address. Where only Android's Wireless
 * debugging is on (TLS on a random port), Core speaks that too once it is paired (AdbPair.kt).
 */
internal object SelfAdb {
    const val HOST = "127.0.0.1"
    const val PORT = 5555
    /** How long a command may print nothing; [shell]'s default. */
    const val QUIET_MS = 20_000
    private const val KEY_ALIAS = "core_self_adb"

    private const val A_CNXN = 0x4e584e43
    private const val A_AUTH = 0x48545541
    private const val A_OPEN = 0x4e45504f
    private const val A_OKAY = 0x59414b4f
    private const val A_CLSE = 0x45534c43
    private const val A_WRTE = 0x45545257
    private const val A_STLS = 0x534c5453
    private const val STLS_VERSION = 0x01000000
    private const val VERSION = 0x01000001
    private const val MAX_DATA = 256 * 1024
    private const val AUTH_TOKEN = 1
    private const val AUTH_SIGNATURE = 2
    private const val AUTH_RSAPUBLICKEY = 3

    /** How a command went: its output, or what stopped it, named. */
    sealed class Result {
        data class Ok(val output: String) : Result()
        /** Nothing listening on 5555: network debugging is off. */
        object NoPort : Result()
        /** The TV showed (or refused) "Allow debugging?" and did not let Core in in time. */
        object NotAllowed : Result()
        /** The port wants TLS (Wireless debugging) and Core is not paired with this TV yet. */
        object NeedsTls : Result()
        /** Paired, but Wireless debugging is off and Core cannot switch it on itself. */
        object WirelessOff : Result()
        /** Wireless debugging no longer trusts Core's key (unpaired in the TV's settings). */
        object NotPaired : Result()
        data class Failed(val why: String) : Result()

        /** For logs: the minified build can merge these objects' classes, so toString() names the wrong one. */
        fun name(): String = when (this) {
            is Ok -> "ok"
            NoPort -> "no port"
            NotAllowed -> "not allowed"
            NeedsTls -> "needs TLS"
            WirelessOff -> "wireless off"
            NotPaired -> "not paired"
            is Failed -> "failed: $why"
        }
    }

    class Message(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    fun encode(m: Message): ByteArray {
        val b = ByteBuffer.allocate(24 + m.data.size).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(m.command).putInt(m.arg0).putInt(m.arg1).putInt(m.data.size)
        b.putInt(m.data.fold(0) { acc, x -> acc + (x.toInt() and 0xFF) })
        b.putInt(m.command xor -1)
        b.put(m.data)
        return b.array()
    }

    private fun read(input: DataInputStream): Message {
        val h = ByteArray(24).also { input.readFully(it) }
        val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = b.int; val a0 = b.int; val a1 = b.int; val len = b.int
        b.int // checksum, unchecked: adbd since Android 9 sends 0
        if (b.int != cmd xor -1) error("bad magic")
        if (len < 0 || len > MAX_DATA) error("bad length $len")
        val data = ByteArray(len).also { input.readFully(it) }
        return Message(cmd, a0, a1, data)
    }

    /**
     * Android's own public-key format (adb_auth.h): word count, n0inv, modulus and R^2 mod n
     * little-endian, exponent; base64, then " name".
     */
    fun androidPublicKey(key: RSAPublicKey, name: String): ByteArray {
        val words = 64
        val n = key.modulus
        val r32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = n.mod(r32).modInverse(r32).negate().mod(r32).toInt()
        val rr = BigInteger.ONE.shiftLeft(words * 32 * 2).mod(n)
        val b = ByteBuffer.allocate(4 + 4 + words * 4 * 2 + 4).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(words).putInt(n0inv)
        fun putLe(v: BigInteger) { var x = v; repeat(words) { b.putInt(x.mod(r32).toInt()); x = x.shiftRight(32) } }
        putLe(n); putLe(rr)
        b.putInt(key.publicExponent.toInt())
        return (Base64.encodeToString(b.array(), Base64.NO_WRAP) + " $name\u0000").toByteArray()
    }

    /** ADB signs the 20-byte token as if it were a SHA-1 digest: DigestInfo prefix, PKCS#1 v1.5. */
    private val SHA1_PREFIX = byteArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14)

    fun sign(key: PrivateKey, token: ByteArray): ByteArray =
        Signature.getInstance("NONEwithRSA").run { initSign(key); update(SHA1_PREFIX + token); sign() }

    /** Core's key, made once in the Android Keystore; the private half never leaves it. */
    private fun keyPair(): Pair<PrivateKey, RSAPublicKey> {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias(KEY_ALIAS)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setKeySize(2048)
                    .setDigests(KeyProperties.DIGEST_NONE)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                    .build())
            }.generateKeyPair()
        }
        val priv = ks.getKey(KEY_ALIAS, null) as PrivateKey
        val pub = ks.getCertificate(KEY_ALIAS).publicKey as RSAPublicKey
        return priv to pub
    }

    /** Is anything listening? Cheap, no prompt. Network: off the main thread. */
    fun portOpen(): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(HOST, PORT), 800); true }
    } catch (_: Exception) {
        false
    }

    /**
     * Runs one shell command as the shell user. Network and possibly a 30-second wait for
     * the TV owner to press Allow: off the main thread. [quietMs] is how long the command may
     * print nothing before it counts as failed; a compile of a big app is silent for longer.
     */
    fun shell(context: Context, command: String, allowWaitMs: Int = 30_000, quietMs: Int = QUIET_MS): Result =
        shellOnce(context, command, allowWaitMs, quietMs).also { r ->
        // Remembered for work no one asked for (freeing memory when idle): it only runs where the TV
        // already let Core in, so it never puts "Allow debugging?" on screen by itself.
        when (r) {
            is Result.Ok -> setTrusted(context, true)
            Result.NotAllowed, Result.NotPaired, Result.NoPort -> setTrusted(context, false)
            else -> Unit
        }
    }

    private fun shellOnce(context: Context, command: String, allowWaitMs: Int, quietMs: Int): Result {
        val plain = shellAt(context, HOST, PORT, command, allowWaitMs, quietMs)
        if ((plain != Result.NoPort && plain != Result.NeedsTls) || !AdbWireless.paired(context)) {
            if (plain is Result.Ok) lastPath = Path.PORT
            return plain
        }
        return wireless(context, command, quietMs).also { if (it is Result.Ok) lastPath = Path.WIRELESS }
    }

    private fun trust(context: Context) = context.getSharedPreferences("self_adb", Context.MODE_PRIVATE)

    /** Whether the last command reached adbd: the TV let Core in, and has not refused it since. */
    fun trusted(context: Context): Boolean = trust(context).getBoolean("trusted", false)

    private fun setTrusted(context: Context, on: Boolean) {
        if (trusted(context) != on) trust(context).edit().putBoolean("trusted", on).apply()
    }

    /** How the last command that worked reached adbd: the debug port, or paired Wireless debugging. */
    enum class Path { PORT, WIRELESS }
    @Volatile var lastPath: Path? = null

    /**
     * Through Wireless debugging. Off after every restart on some TVs: with the settings
     * permission Core turns it on for the command and off again after.
     */
    private fun wireless(context: Context, command: String, quietMs: Int): Result {
        // The port that worked last time, first: Wireless debugging keeps it until it is switched
        // off, and asking mDNS costs up to four seconds on every command. Only a command that ran
        // there counts: a port Wireless debugging gave up can be closed, held by something else or
        // refuse Core's key, and each of those is a reason to look the port up again, not an answer.
        AdbWireless.lastConnect(context)?.let { (host, port) ->
            val r = shellAt(context, host, port, command, 10_000, quietMs)
            if (r is Result.Ok) return r
            AdbWireless.rememberConnect(context, null)
        }
        var service = AdbWireless.find(context, AdbWireless.CONNECT, 4000)
        var switched = false
        if (service == null && !AdbWireless.on(context) && AdbWireless.setOn(context, true)) {
            switched = true
            service = AdbWireless.find(context, AdbWireless.CONNECT, 10_000)
        }
        try {
            val found = service ?: return Result.WirelessOff
            var last: Result = Result.NoPort
            for (host in AdbWireless.hostsFor(found.hosts)) {
                last = shellAt(context, host, found.port, command, 10_000, quietMs)
                // Remembered only while Wireless debugging stays on: one Core switched on goes off after.
                if (last is Result.Ok && !switched) AdbWireless.rememberConnect(context, host to found.port)
                if (last != Result.NoPort) return last
            }
            return last
        } finally {
            if (switched) AdbWireless.setOn(context, false)
        }
    }

    private fun shellAt(context: Context, host: String, port: Int, command: String, allowWaitMs: Int, quietMs: Int): Result {
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(host, port), 1500)
        } catch (_: Exception) {
            return Result.NoPort
        }
        var tls = false
        return try {
            var s: Socket = socket
            try {
                s.soTimeout = allowWaitMs
                var input = DataInputStream(s.getInputStream().buffered())
                var out = s.getOutputStream()
                send(out, Message(A_CNXN, VERSION, MAX_DATA, "host::\u0000".toByteArray()))
                var offeredKey = false
                var signed = false
                while (true) {
                    val m = read(input)
                    when (m.command) {
                        A_STLS -> {
                            if (!AdbWireless.paired(context)) return Result.NeedsTls
                            // Wireless debugging: TLS from here on; Core's certificate is its key.
                            send(out, Message(A_STLS, STLS_VERSION, 0, ByteArray(0)))
                            tls = true
                            s = AdbIdentity.wrap(context, s, host, port)
                            input = DataInputStream(s.inputStream.buffered())
                            out = s.outputStream
                        }
                        A_CNXN -> break
                        A_AUTH -> if (m.arg0 == AUTH_TOKEN) {
                            val (priv, pub) = keyPair()
                            if (!signed) {
                                signed = true
                                send(out, Message(A_AUTH, AUTH_SIGNATURE, 0, sign(priv, m.data)))
                            } else if (!offeredKey) {
                                // Not known yet: offer the key; the TV asks "Allow debugging?".
                                offeredKey = true
                                send(out, Message(A_AUTH, AUTH_RSAPUBLICKEY, 0, androidPublicKey(pub, "core-launcher@tv")))
                            } else return Result.NotAllowed
                        }
                        else -> return Result.Failed("unexpected ${Integer.toHexString(m.command)} before connect")
                    }
                }
                val local = 1
                send(out, Message(A_OPEN, local, 0, "shell:$command\u0000".toByteArray()))
                val output = ByteArrayOutputStream()
                s.soTimeout = quietMs
                while (true) {
                    val m = read(input)
                    when (m.command) {
                        A_OKAY -> Unit
                        A_WRTE -> { output.write(m.data); send(out, Message(A_OKAY, local, m.arg0, ByteArray(0))) }
                        A_CLSE -> break
                        else -> Unit
                    }
                }
                Result.Ok(output.toString(Charsets.UTF_8.name()).trim())
            } finally {
                try { s.close() } catch (_: Exception) {}
            }
        } catch (_: java.net.SocketTimeoutException) {
            Result.NotAllowed
        } catch (e: java.io.IOException) {
            // adbd drops a TLS client whose key it has not paired.
            android.util.Log.w("CoreAdb", "adb at $host:$port", e)
            if (tls) Result.NotPaired else Result.Failed(e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
        } catch (e: Exception) {
            Result.Failed(e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
        }
    }

    private fun send(out: OutputStream, m: Message) {
        out.write(encode(m))
        out.flush()
    }
}

/** Which stock launchers Core disabled for Make Core the only Home, so Undo enables exactly those. */
internal object OnlyHome {
    /** Google TV, Android TV and the setup-time Home: the launchers Launcher Manager switches off. */
    val STOCK = listOf("com.google.android.apps.tv.launcherx", "com.google.android.tvlauncher", "com.android.tv.launcher")
    /** Fire TV's own launcher. It comes with the TV like [STOCK], but Core never offers to switch it off. */
    const val FIRE_TV = "com.amazon.tv.launcher"
    private const val PREFS = "only_home"

    /**
     * The launcher the TV opens for Home when it is neither Core nor a stock one: one the
     * user chose, such as Monet or Projectivy. Core is Home leaves that choice alone; it is
     * for TVs whose own launcher keeps Home after Core was chosen.
     */
    fun otherHome(context: Context, core: String): String? = try {
        context.packageManager.resolveActivity(
            android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME),
            android.content.pm.PackageManager.MATCH_DEFAULT_ONLY,
        )?.activityInfo?.packageName?.takeIf { it != core && it != "android" && it !in STOCK && it != FIRE_TV }
    } catch (_: RuntimeException) {
        null
    }

    fun disabled(context: Context): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("off", "").orEmpty().split(',').filter { it.isNotBlank() }

    fun setDisabled(context: Context, packages: List<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("off", packages.joinToString(",")).apply()
    }
}
