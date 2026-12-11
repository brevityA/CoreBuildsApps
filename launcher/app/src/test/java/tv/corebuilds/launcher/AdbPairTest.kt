package tv.corebuilds.launcher

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.util.Date
import kotlin.concurrent.thread

/** Wireless debugging pairing, checked against published vectors and a stand-in TV. */
class AdbPairTest {
    private fun hex(s: String) = Spake2.hex(s)
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    @Test
    fun theCurvePointsRoundTripAndTheBaseHasOrderL() {
        for (p in listOf(Spake2.BASE, Spake2.M, Spake2.N)) assertArrayEquals(Spake2.encode(p), Spake2.encode(Spake2.decode(Spake2.encode(p))))
        assertEquals("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e", Spake2.encode(Spake2.M).hex())
        // [l]B is the identity, which encodes as y = 1.
        assertEquals("01" + "00".repeat(31), Spake2.encode(Spake2.mul(Spake2.L, Spake2.BASE)).hex())
        // [2]B, the RFC 8032 doubling of the base point.
        assertEquals("c9a3f86aae465f0e56513864510f3997561fa2c9e85ea21dc2292309f3cd6022",
            Spake2.encode(Spake2.add(Spake2.BASE, Spake2.BASE)).hex())
    }

    @Test
    fun thePasswordScalarIsAMultipleOfEightAndTheHashModL() {
        repeat(20) { i ->
            val h = MessageDigest.getInstance("SHA-512").digest("code $i".toByteArray())
            val s = Spake2.passwordScalar(h)
            assertEquals(0, s.mod(BigInteger.valueOf(8)).toInt())
            assertEquals(Spake2.fromLittleEndian(h).mod(Spake2.L), s.mod(Spake2.L))
            assertTrue(s < Spake2.L.shiftLeft(3))
        }
    }

    @Test
    fun bothSidesAgreeOnTheKeyOnlyWithTheSamePassword() {
        val a = Spake2.Context(Spake2.Role.ALICE, AdbPairing.CLIENT_NAME, AdbPairing.SERVER_NAME, "123456".toByteArray())
        val b = Spake2.Context(Spake2.Role.BOB, AdbPairing.SERVER_NAME, AdbPairing.CLIENT_NAME, "123456".toByteArray())
        assertArrayEquals(a.finish(b.message), b.finish(a.message))
        val c = Spake2.Context(Spake2.Role.ALICE, AdbPairing.CLIENT_NAME, AdbPairing.SERVER_NAME, "123456".toByteArray())
        val d = Spake2.Context(Spake2.Role.BOB, AdbPairing.SERVER_NAME, AdbPairing.CLIENT_NAME, "654321".toByteArray())
        assertFalse(c.finish(d.message).contentEquals(d.finish(c.message)))
    }

    @Test
    fun hkdfMatchesRfc5869() {
        // Test case 1.
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
            PairingCipher.hkdf(hex("0b".repeat(22)), hex("f0f1f2f3f4f5f6f7f8f9"), 42, salt = hex("000102030405060708090a0b0c")).hex())
        // Test case 3: no salt, no info, as adbd calls it (with its own info string).
        assertEquals("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8",
            PairingCipher.hkdf(hex("0b".repeat(22)), ByteArray(0), 42).hex())
    }

    @Test
    fun theCipherCountsEachWay() {
        val key = ByteArray(64) { it.toByte() }
        val me = PairingCipher(key)
        val tv = PairingCipher(key)
        repeat(3) { i ->
            assertArrayEquals("hello $i".toByteArray(), tv.decrypt(me.encrypt("hello $i".toByteArray())))
            assertArrayEquals("back $i".toByteArray(), me.decrypt(tv.encrypt("back $i".toByteArray())))
        }
    }

    /** A stand-in for adbd's pairing server: the BOB side, its checks in its order. */
    private fun standInTv(password: String, toCore: PipedOutputStream, fromCore: PipedInputStream, seen: (ByteArray) -> Unit) = thread {
        val input = DataInputStream(fromCore)
        val bob = Spake2.Context(Spake2.Role.BOB, AdbPairing.SERVER_NAME, AdbPairing.CLIENT_NAME, password.toByteArray())
        val theirs = AdbPairing.readPacket(input, AdbPairing.SPAKE2_MSG)
        toCore.write(AdbPairing.header(AdbPairing.SPAKE2_MSG, bob.message.size) + bob.message); toCore.flush()
        val cipher = PairingCipher(bob.finish(theirs))
        val info = try { cipher.decrypt(AdbPairing.readPacket(input, AdbPairing.PEER_INFO)) } catch (_: Exception) { toCore.close(); return@thread }
        seen(info)
        val mine = cipher.encrypt(ByteArray(AdbPairing.PEER_INFO_SIZE).also { it[0] = 1; "guid".toByteArray().copyInto(it, 1) })
        toCore.write(AdbPairing.header(AdbPairing.PEER_INFO, mine.size) + mine); toCore.flush()
    }

    private fun pairWith(tvPassword: String, corePassword: String): Pair<AdbPairing.Result, ByteArray?> {
        val coreIn = PipedInputStream(1 shl 16); val tvOut = PipedOutputStream(coreIn)
        val tvIn = PipedInputStream(1 shl 16); val coreOut = PipedOutputStream(tvIn)
        var got: ByteArray? = null
        val tv = standInTv(tvPassword, tvOut, tvIn) { got = it }
        val r = AdbPairing.exchange(DataInputStream(coreIn), coreOut, corePassword.toByteArray(), "QUJD core-launcher@tv\u0000".toByteArray())
        tv.join(5000)
        return r to got
    }

    @Test
    fun pairingWithTheRightCodeHandsOverCoresKey() {
        val (r, info) = pairWith("482913+exported", "482913+exported")
        assertEquals(AdbPairing.Result.Paired, r)
        assertEquals(AdbPairing.PEER_INFO_SIZE, info!!.size)
        assertEquals(0, info[0].toInt())
        assertEquals("QUJD core-launcher@tv", String(info, 1, 21))
    }

    @Test
    fun aWrongCodeIsSaidSo() {
        assertEquals(AdbPairing.Result.WrongCode, pairWith("482913+exported", "482914+exported").first)
    }

    @Test
    fun theCertificateCarriesCoresKeyAndVerifies() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val cert = AdbIdentity.certificate(pair, Date())
        cert.verify(pair.public)
        cert.checkValidity()
        assertArrayEquals(pair.public.encoded, cert.publicKey.encoded)
        assertEquals("CN=Core Launcher", cert.subjectX500Principal.name)
        assertEquals(3, cert.version)
        // Past 2049 the dates switch to GeneralizedTime and still parse.
        AdbIdentity.certificate(pair, Date(2_600_000_000_000L)).verify(pair.public)
    }

    @Test
    fun objectIdentifiersEncodeAsDer() {
        assertEquals("06092a864886f70d01010b", Der.oid("1.2.840.113549.1.1.11").hex())
        assertEquals("0603550403", Der.oid("2.5.4.3").hex())
    }

    @Test
    fun codesAreSixDigits() {
        assertTrue(AdbSetup.validCode("012345"))
        assertFalse(AdbSetup.validCode("12345"))
        assertFalse(AdbSetup.validCode("12345a"))
    }
}
