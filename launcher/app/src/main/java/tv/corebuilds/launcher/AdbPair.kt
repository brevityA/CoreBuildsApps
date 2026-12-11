package tv.corebuilds.launcher

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.DataInputStream
import java.io.File
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.TimeZone
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * SPAKE2 over edwards25519, exactly as BoringSSL's spake25519.c, which adbd uses for
 * Wireless debugging's "Pair device with pairing code". Plain BigInteger arithmetic: one
 * handshake per pairing, so speed does not matter and every step can be read against the C.
 */
internal object Spake2 {
    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val D: BigInteger = BigInteger.valueOf(-121665).multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val D2: BigInteger = D.shiftLeft(1).mod(P)
    val L: BigInteger = BigInteger.ONE.shiftLeft(252).add(BigInteger("27742317777372353535851937790883648493"))
    private val SQRT_M1: BigInteger = BigInteger.valueOf(2).modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)

    /** A point in extended coordinates (X:Y:Z:T), x = X/Z, y = Y/Z, xy = T/Z. */
    class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger)

    private val IDENTITY = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
    val BASE: Point = decode(hex("5866666666666666666666666666666666666666666666666666666666666666"))

    /** BoringSSL's M and N: the first points from SHA-256 chains of their seed strings. */
    val M: Point = decode(hex("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e"))
    val N: Point = decode(hex("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778"))

    fun add(a: Point, b: Point): Point {
        val aa = a.y.subtract(a.x).multiply(b.y.subtract(b.x)).mod(P)
        val bb = a.y.add(a.x).multiply(b.y.add(b.x)).mod(P)
        val cc = a.t.multiply(D2).multiply(b.t).mod(P)
        val dd = a.z.shiftLeft(1).multiply(b.z).mod(P)
        val e = bb.subtract(aa); val f = dd.subtract(cc); val g = dd.add(cc); val h = bb.add(aa)
        return Point(e.multiply(f).mod(P), g.multiply(h).mod(P), f.multiply(g).mod(P), e.multiply(h).mod(P))
    }

    fun negate(a: Point) = Point(P.subtract(a.x).mod(P), a.y, a.z, P.subtract(a.t).mod(P))

    /** [k]·a for any non-negative k: the whole integer, so small-order parts are kept as the C keeps them. */
    fun mul(k: BigInteger, a: Point): Point {
        var r = IDENTITY
        for (i in k.bitLength() - 1 downTo 0) {
            r = add(r, r)
            if (k.testBit(i)) r = add(r, a)
        }
        return r
    }

    fun encode(a: Point): ByteArray {
        val zi = a.z.modInverse(P)
        val x = a.x.multiply(zi).mod(P)
        val y = a.y.multiply(zi).mod(P)
        val out = littleEndian(y, 32)
        if (x.testBit(0)) out[31] = (out[31].toInt() or 0x80).toByte()
        return out
    }

    fun decode(bytes: ByteArray): Point {
        require(bytes.size == 32) { "point is ${bytes.size} bytes" }
        val sign = (bytes[31].toInt() shr 7) and 1
        val y = fromLittleEndian(bytes.copyOf().also { it[31] = (it[31].toInt() and 0x7f).toByte() })
        require(y < P) { "not a field element" }
        val y2 = y.multiply(y).mod(P)
        val x2 = y2.subtract(BigInteger.ONE).multiply(D.multiply(y2).add(BigInteger.ONE).modInverse(P)).mod(P)
        var x = x2.modPow(P.add(BigInteger.valueOf(3)).shiftRight(3), P)
        if (x.multiply(x).subtract(x2).mod(P).signum() != 0) x = x.multiply(SQRT_M1).mod(P)
        require(x.multiply(x).subtract(x2).mod(P).signum() == 0) { "not on the curve" }
        if ((if (x.testBit(0)) 1 else 0) != sign) x = P.subtract(x).mod(P)
        return Point(x, y, BigInteger.ONE, x.multiply(y).mod(P))
    }

    /**
     * The password scalar: SHA-512 reduced mod l, then multiples of l added until the bottom three
     * bits are clear, one bit at a time, as BoringSSL's "password scalar hack" does.
     */
    fun passwordScalar(passwordHash: ByteArray): BigInteger {
        var s = fromLittleEndian(passwordHash).mod(L)
        var order = L
        for (bit in 0..2) {
            if (s.testBit(bit)) s = s.add(order)
            order = order.shiftLeft(1)
        }
        return s
    }

    enum class Role { ALICE, BOB }

    /** One side of a SPAKE2 exchange. [message] goes to the peer; [finish] takes theirs. */
    class Context(
        private val role: Role,
        private val myName: ByteArray,
        private val theirName: ByteArray,
        password: ByteArray,
        random: SecureRandom = SecureRandom(),
    ) {
        private val passwordHash = MessageDigest.getInstance("SHA-512").digest(password)
        private val pwScalar = passwordScalar(passwordHash)
        // A random scalar mod l, times the cofactor eight (BoringSSL's left_shift_3).
        private val privateKey = fromLittleEndian(ByteArray(64).also { random.nextBytes(it) }).mod(L).shiftLeft(3)
        val message: ByteArray = encode(add(mul(privateKey, BASE), mul(pwScalar, if (role == Role.ALICE) M else N)))

        fun finish(theirMessage: ByteArray): ByteArray {
            val qStar = decode(theirMessage)
            val peersMask = mul(pwScalar, if (role == Role.ALICE) N else M)
            val shared = encode(mul(privateKey, add(qStar, negate(peersMask))))
            val sha = MessageDigest.getInstance("SHA-512")
            fun put(b: ByteArray) { sha.update(littleEndian(BigInteger.valueOf(b.size.toLong()), 8)); sha.update(b) }
            if (role == Role.ALICE) { put(myName); put(theirName); put(message); put(theirMessage) }
            else { put(theirName); put(myName); put(theirMessage); put(message) }
            put(shared)
            put(passwordHash)
            return sha.digest()
        }
    }

    fun littleEndian(v: BigInteger, size: Int): ByteArray {
        val be = v.toByteArray()
        val out = ByteArray(size)
        for (i in be.indices) {
            val j = be.size - 1 - i
            if (j < size) out[j] = be[i]
        }
        return out
    }

    fun fromLittleEndian(b: ByteArray): BigInteger = BigInteger(1, b.reversedArray())

    fun hex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

/**
 * adbd's pairing_auth: the SPAKE2 key, then AES-128-GCM keyed by HKDF-SHA256 with an
 * 8-byte little-endian message counter as the nonce, one counter each way.
 */
internal class PairingCipher(keyMaterial: ByteArray) {
    private val key = SecretKeySpec(hkdf(keyMaterial, INFO, 16), "AES")
    private var sent = 0L
    private var received = 0L

    fun encrypt(plain: ByteArray): ByteArray = run(Cipher.ENCRYPT_MODE, sent++, plain)
    fun decrypt(sealed: ByteArray): ByteArray = run(Cipher.DECRYPT_MODE, received++, sealed)

    private fun run(mode: Int, counter: Long, data: ByteArray): ByteArray {
        val nonce = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putLong(counter).array()
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(mode, key, GCMParameterSpec(128, nonce))
            doFinal(data)
        }
    }

    companion object {
        val INFO = "adb pairing_auth aes-128-gcm key".toByteArray()

        /** RFC 5869 with no salt (HashLen zero bytes, which is what an empty HMAC key pads to). */
        fun hkdf(ikm: ByteArray, info: ByteArray, length: Int, salt: ByteArray = ByteArray(32)): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(salt, "HmacSHA256"))
            val prk = mac.doFinal(ikm)
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            val out = java.io.ByteArrayOutputStream()
            var block = ByteArray(0)
            var i = 1
            while (out.size() < length) {
                mac.update(block); mac.update(info); mac.update(i++.toByte())
                block = mac.doFinal()
                out.write(block)
            }
            return out.toByteArray().copyOf(length)
        }
    }
}

/**
 * Core's identity for Wireless debugging: an RSA key adbd trusts once paired, and a
 * self-signed certificate for it (adbd matches the certificate's key against the keys it
 * has paired; nothing else in the certificate is read). The private key is kept in Core's
 * own files, sealed with an Android Keystore key that never leaves the TV.
 */
internal object AdbIdentity {
    private const val FILE = "adb_identity.bin"
    private const val WRAP_ALIAS = "core_adb_identity_wrap"
    const val NAME = "core-launcher@tv"

    @Volatile private var cached: KeyPair? = null

    fun exists(context: Context) = cached != null || File(context.noBackupFilesDir, FILE).exists()

    fun forget(context: Context) {
        cached = null
        File(context.noBackupFilesDir, FILE).delete()
    }

    @Synchronized
    fun get(context: Context): KeyPair {
        cached?.let { return it }
        val file = File(context.noBackupFilesDir, FILE)
        val pair = if (file.exists()) try { unseal(file.readBytes()) } catch (_: Exception) { null } else null
        val result = pair ?: KeyPairGenerator.getInstance("RSA").run {
            initialize(2048)
            generateKeyPair()
        }.also { file.writeBytes(seal(it)) }
        cached = result
        return result
    }

    private fun wrapKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(WRAP_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(WRAP_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
    }

    /** iv length, iv, sealed PKCS#8 private key, then the X.509 public key in the clear. */
    private fun seal(pair: KeyPair): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, wrapKey()) }
        val sealed = cipher.doFinal(pair.private.encoded)
        val pub = pair.public.encoded
        return ByteBuffer.allocate(4 + cipher.iv.size + 4 + sealed.size + pub.size)
            .putInt(cipher.iv.size).put(cipher.iv).putInt(sealed.size).put(sealed).put(pub).array()
    }

    private fun unseal(bytes: ByteArray): KeyPair {
        val b = ByteBuffer.wrap(bytes)
        val iv = ByteArray(b.int).also { b.get(it) }
        val sealed = ByteArray(b.int).also { b.get(it) }
        val pub = ByteArray(b.remaining()).also { b.get(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, iv)) }
        val kf = KeyFactory.getInstance("RSA")
        return KeyPair(kf.generatePublic(java.security.spec.X509EncodedKeySpec(pub)), kf.generatePrivate(PKCS8EncodedKeySpec(cipher.doFinal(sealed))))
    }

    /** A minimal v3 certificate, DER by hand: CN=Core Launcher, ten years, SHA256withRSA. */
    fun certificate(pair: KeyPair, now: Date = Date()): X509Certificate {
        val name = Der.seq(Der.set(Der.seq(Der.oid("2.5.4.3"), Der.tlv(0x0c, "Core Launcher".toByteArray()))))
        val alg = Der.seq(Der.oid("1.2.840.113549.1.1.11"), byteArrayOf(0x05, 0x00))
        val start = Date(now.time - 24 * 3600_000L)
        val end = Date(now.time + 10L * 365 * 24 * 3600_000L)
        val tbs = Der.seq(
            Der.tlv(0xa0, Der.integer(BigInteger.valueOf(2))),
            Der.integer(BigInteger(63, SecureRandom()).add(BigInteger.ONE)),
            alg, name,
            Der.seq(Der.time(start), Der.time(end)),
            name,
            pair.public.encoded,
        )
        val sig = Signature.getInstance("SHA256withRSA").run { initSign(pair.private); update(tbs); sign() }
        val der = Der.seq(tbs, alg, Der.tlv(0x03, byteArrayOf(0) + sig))
        return CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
    }

    fun publicKeyLine(pair: KeyPair): ByteArray = SelfAdb.androidPublicKey(pair.public as RSAPublicKey, NAME)

    /** TLS 1.3 with Core's certificate as the client's; adbd's own certificate is not checked (pairing proves the TV). */
    fun tls(context: Context): SSLContext {
        val pair = get(context)
        val cert = certificate(pair)
        val keys = object : X509ExtendedKeyManager() {
            override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
            override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
            override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: javax.net.ssl.SSLEngine?) = ALIAS
            override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?) = null
            override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?) = null
            override fun getCertificateChain(alias: String?) = arrayOf(cert)
            override fun getPrivateKey(alias: String?): PrivateKey = pair.private
        }
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        return SSLContext.getInstance("TLSv1.3").apply { init(arrayOf(keys), arrayOf(trust), SecureRandom()) }
    }

    fun wrap(context: Context, plain: Socket, host: String, port: Int): SSLSocket {
        val s = tls(context).socketFactory.createSocket(plain, host, port, true) as SSLSocket
        s.useClientMode = true
        s.enabledProtocols = arrayOf("TLSv1.3")
        s.startHandshake()
        return s
    }

    private const val ALIAS = "core"
}

/** Just enough DER for one certificate. */
internal object Der {
    fun tlv(tag: Int, body: ByteArray): ByteArray {
        val len = body.size
        val head = when {
            len < 0x80 -> byteArrayOf(tag.toByte(), len.toByte())
            len < 0x100 -> byteArrayOf(tag.toByte(), 0x81.toByte(), len.toByte())
            else -> byteArrayOf(tag.toByte(), 0x82.toByte(), (len shr 8).toByte(), len.toByte())
        }
        return head + body
    }

    fun seq(vararg parts: ByteArray) = tlv(0x30, parts.fold(ByteArray(0)) { a, b -> a + b })
    fun set(vararg parts: ByteArray) = tlv(0x31, parts.fold(ByteArray(0)) { a, b -> a + b })
    fun integer(v: BigInteger) = tlv(0x02, v.toByteArray())

    fun oid(dotted: String): ByteArray {
        val parts = dotted.split('.').map { it.toLong() }
        val out = java.io.ByteArrayOutputStream()
        out.write((parts[0] * 40 + parts[1]).toInt())
        for (p in parts.drop(2)) {
            val stack = ArrayList<Int>()
            var v = p
            stack += (v and 0x7f).toInt()
            v = v shr 7
            while (v > 0) { stack += ((v and 0x7f) or 0x80).toInt(); v = v shr 7 }
            stack.reversed().forEach(out::write)
        }
        return tlv(0x06, out.toByteArray())
    }

    /** UTCTime before 2050, GeneralizedTime after, as RFC 5280 asks. */
    fun time(d: Date): ByteArray {
        val year = java.util.Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { time = d }.get(java.util.Calendar.YEAR)
        val utc = year < 2050
        val f = java.text.SimpleDateFormat(if (utc) "yyMMddHHmmss'Z'" else "yyyyMMddHHmmss'Z'", java.util.Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
        return tlv(if (utc) 0x17 else 0x18, f.format(d).toByteArray())
    }
}

/**
 * The client half of adbd's "Pair device with pairing code": TLS 1.3 to the pairing port,
 * the 6-digit code plus 64 bytes exported from that TLS session as the SPAKE2 password,
 * then each side's identity in an encrypted PeerInfo. A wrong code fails the decrypt.
 */
internal object AdbPairing {
    const val SPAKE2_MSG = 0
    const val PEER_INFO = 1
    const val HEADER_VERSION = 1
    const val PEER_INFO_SIZE = 8192
    private const val RSA_PUB_KEY = 0
    val CLIENT_NAME = "adb pair client\u0000".toByteArray()
    val SERVER_NAME = "adb pair server\u0000".toByteArray()
    private const val EXPORT_LABEL = "adb-label\u0000"

    sealed class Result {
        object Paired : Result()
        object WrongCode : Result()
        data class Failed(val why: String) : Result()
    }

    fun header(type: Int, size: Int): ByteArray =
        ByteBuffer.allocate(6).put(HEADER_VERSION.toByte()).put(type.toByte()).putInt(size).array()

    fun readPacket(input: DataInputStream, type: Int): ByteArray {
        val version = input.readUnsignedByte()
        val got = input.readUnsignedByte()
        val size = input.readInt()
        if (version != HEADER_VERSION) error("pairing header version $version")
        if (got != type) error("pairing packet $got, wanted $type")
        if (size <= 0 || size > PEER_INFO_SIZE * 2) error("pairing packet size $size")
        return ByteArray(size).also { input.readFully(it) }
    }

    fun peerInfo(publicKeyLine: ByteArray): ByteArray = ByteArray(PEER_INFO_SIZE).also {
        it[0] = RSA_PUB_KEY.toByte()
        System.arraycopy(publicKeyLine, 0, it, 1, minOf(publicKeyLine.size, PEER_INFO_SIZE - 1))
    }

    /** The exchange after TLS, on any streams: what the tests drive against a stand-in TV. */
    fun exchange(input: DataInputStream, out: java.io.OutputStream, password: ByteArray, publicKeyLine: ByteArray): Result {
        val spake = Spake2.Context(Spake2.Role.ALICE, CLIENT_NAME, SERVER_NAME, password)
        out.write(header(SPAKE2_MSG, spake.message.size) + spake.message)
        out.flush()
        val cipher = PairingCipher(spake.finish(readPacket(input, SPAKE2_MSG)))
        val mine = cipher.encrypt(peerInfo(publicKeyLine))
        out.write(header(PEER_INFO, mine.size) + mine)
        out.flush()
        // adbd checks ours first and hangs up on a wrong code instead of answering.
        val theirs = try { readPacket(input, PEER_INFO) } catch (_: java.io.IOException) { return Result.WrongCode }
        return try {
            cipher.decrypt(theirs)
            Result.Paired
        } catch (_: javax.crypto.AEADBadTagException) {
            Result.WrongCode
        }
    }

    /**
     * 64 bytes from the TLS session (RFC 5705), so the code is bound to this connection.
     * Android 12 made this public; on Android 11 the same method on Conscrypt's socket, if
     * Android lets Core reach it.
     */
    private fun exportKeyingMaterial(tls: SSLSocket): ByteArray {
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            return android.net.ssl.SSLSockets.exportKeyingMaterial(tls, EXPORT_LABEL, null, 64) ?: error("TLS gave no keying material")
        }
        val method = try {
            tls.javaClass.getMethod("exportKeyingMaterial", String::class.java, ByteArray::class.java, Int::class.javaPrimitiveType)
        } catch (_: ReflectiveOperationException) {
            throw UnsupportedOperationException("pairing needs Android 12 or newer on this TV")
        }
        return method.invoke(tls, EXPORT_LABEL, null, 64) as? ByteArray ?: error("TLS gave no keying material")
    }

    /** Network and key generation: off the main thread. */
    fun pair(context: Context, host: String, port: Int, code: String): Result = try {
        val plain = Socket().apply { connect(InetSocketAddress(host, port), 3000); soTimeout = 15_000 }
        AdbIdentity.wrap(context, plain, host, port).use { tls ->
            val exported = exportKeyingMaterial(tls)
            exchange(DataInputStream(tls.inputStream), tls.outputStream, code.toByteArray() + exported,
                AdbIdentity.publicKeyLine(AdbIdentity.get(context)))
        }
    } catch (e: java.net.ConnectException) {
        Result.Failed("pairing port closed")
    } catch (e: UnsupportedOperationException) {
        Result.Failed(e.message ?: "unsupported")
    } catch (e: Exception) {
        Result.Failed(e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
    }
}
