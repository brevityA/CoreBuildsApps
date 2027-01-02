package tv.corebuilds.launcher

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * What the phone page and the TV say to each other, sealed with ChaCha20-Poly1305 (RFC 8439).
 *
 * The page comes over plain http, where a browser offers no crypto of its own, so the page
 * carries this cipher itself (assets/phone/index.html). The key is in the QR code, after the
 * address's #, which a browser never sends: nothing on the network sees it.
 */
internal object PhoneCrypto {
    const val KEY_BYTES = 32
    private const val NONCE_BYTES = 12
    private const val TAG_BYTES = 16
    private val random = SecureRandom()

    fun newKey(): ByteArray = ByteArray(KEY_BYTES).also(random::nextBytes)

    /** nonce, then the sealed bytes with their tag. [way] keeps a request from being sent back as an answer. */
    fun seal(key: ByteArray, way: String, plain: ByteArray, nonce: ByteArray = ByteArray(NONCE_BYTES).also(random::nextBytes)): ByteArray =
        nonce + cipher(Cipher.ENCRYPT_MODE, key, nonce, way).doFinal(plain)

    /** Null when it was not sealed with [key] for [way]. */
    fun open(key: ByteArray, way: String, sealed: ByteArray): ByteArray? {
        if (sealed.size < NONCE_BYTES + TAG_BYTES) return null
        return try {
            cipher(Cipher.DECRYPT_MODE, key, sealed.copyOf(NONCE_BYTES), way).doFinal(sealed, NONCE_BYTES, sealed.size - NONCE_BYTES)
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray, way: String): Cipher {
        // Android's name for it, then the JDK's.
        val c = try { Cipher.getInstance("ChaCha20/Poly1305/NoPadding") } catch (_: GeneralSecurityException) { Cipher.getInstance("ChaCha20-Poly1305") }
        c.init(mode, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce))
        c.updateAAD(way.toByteArray())
        return c
    }

    const val TO_TV = "core-phone-1 to tv"
    const val TO_PHONE = "core-phone-1 to phone"
}
