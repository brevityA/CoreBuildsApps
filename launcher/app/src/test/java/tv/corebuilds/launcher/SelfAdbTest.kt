package tv.corebuilds.launcher

import android.util.Base64
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The ADB framing and key format adbd expects (system/core/adb). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SelfAdbTest {
    @Test
    fun headerIsLittleEndianWithMagicAndSum() {
        val bytes = SelfAdb.encode(SelfAdb.Message(0x4e584e43, 0x01000001, 4096, "host::\u0000".toByteArray()))
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x4e584e43, b.int)
        assertEquals(0x01000001, b.int)
        assertEquals(4096, b.int)
        assertEquals(7, b.int)
        assertEquals("host::\u0000".toByteArray().sumOf { it.toInt() and 0xFF }, b.int)
        assertEquals(0x4e584e43 xor -1, b.int)
        assertEquals("CNXN", String(bytes, 0, 4))
    }

    @Test
    fun publicKeyIsAndroidsFormat() {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val pub = kp.public as RSAPublicKey
        val text = String(SelfAdb.androidPublicKey(pub, "core@tv"))
        assertTrue(text.endsWith(" core@tv\u0000"))
        val raw = Base64.decode(text.substringBefore(' '), Base64.DEFAULT)
        assertEquals(524, raw.size)
        val b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(64, b.int)
        val n0inv = b.int
        // n0inv * n == -1 mod 2^32
        assertEquals(-1, n0inv * pub.modulus.toInt())
        val n = ByteArray(256).also { b.get(it) }.reversedArray()
        assertEquals(pub.modulus, java.math.BigInteger(1, n))
        b.position(4 + 4 + 256 + 256)
        assertEquals(65537, b.int)
    }

    @Test
    fun signatureIsPkcs1OverSha1DigestInfo() {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val token = ByteArray(20) { it.toByte() }
        val sig = SelfAdb.sign(kp.private, token)
        // What adbd checks: RSA_verify(NID_sha1, token, ...), i.e. SHA1withRSA where the digest is the token itself.
        val verify = Signature.getInstance("NONEwithRSA").apply { initVerify(kp.public) }
        verify.update(byteArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14) + token)
        assertTrue(verify.verify(sig))
        assertArrayEquals(sig, SelfAdb.sign(kp.private, token))
    }
}
