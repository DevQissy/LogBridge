package com.logbridge.adb

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import javax.crypto.Cipher

/**
 * RSA handling required by ADB authentication.
 *
 * `adbd` challenges the host with a 20 byte SHA-1 token. The host answers with a raw
 * PKCS#1 v1.5 signature of that token (`RSA/ECB/NoPadding` over an explicit padding block),
 * and — when the key is not yet trusted — with its public key in the Android specific
 * `RSAPublicKey` layout, base64 encoded and suffixed with `user@host`.
 *
 * Adapted from AdbLib by Cameron Gutman (BSD-3-Clause); see NOTICE.md.
 */
class AdbCrypto(val keyPair: KeyPair) {

    /**
     * Signs an authentication token with the host private key.
     *
     * The token is already a SHA-1 digest, therefore only the DigestInfo prefix and the
     * PKCS#1 padding have to be added before the raw RSA operation.
     */
    fun signToken(token: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keyPair.private)
        cipher.update(buildSha1Padding(token.size))
        return cipher.doFinal(token)
    }

    /**
     * Public key in the format expected by `AUTH` type [AdbProtocol.AUTH_TYPE_RSA_PUBLIC]:
     * base64 of the 524 byte Android `RSAPublicKey` struct, a space, an identity, and a NUL.
     */
    fun publicKeyPayload(identity: String): ByteArray {
        val encoded = Base64.getEncoder().encodeToString(publicKeyAdbFormat())
        return "$encoded $identity\u0000".toByteArray(Charsets.UTF_8)
    }

    /** The 524 byte Android `RSAPublicKey` structure. */
    fun publicKeyAdbFormat(): ByteArray {
        val publicKey = keyPair.public as RSAPublicKey
        val modulus = publicKey.modulus

        val r32 = BigInteger.ZERO.setBit(32)
        val r = BigInteger.ZERO.setBit(KEY_LENGTH_WORDS * 32)
        val n0inv = modulus.remainder(r32).modInverse(r32)

        var rr = r.modPow(BigInteger.valueOf(2), modulus)
        var n = modulus
        val nWords = IntArray(KEY_LENGTH_WORDS)
        val rrWords = IntArray(KEY_LENGTH_WORDS)

        for (i in 0 until KEY_LENGTH_WORDS) {
            var result = rr.divideAndRemainder(r32)
            rr = result[0]
            rrWords[i] = result[1].toInt()

            result = n.divideAndRemainder(r32)
            n = result[0]
            nWords[i] = result[1].toInt()
        }

        val buffer = ByteBuffer.allocate(KEY_STRUCT_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(KEY_LENGTH_WORDS)
        buffer.putInt(n0inv.negate().toInt())
        for (word in nWords) buffer.putInt(word)
        for (word in rrWords) buffer.putInt(word)
        buffer.putInt(publicKey.publicExponent.toInt())
        return buffer.array()
    }

    /** `EM = 0x00 || 0x01 || PS || 0x00 || DigestInfo`, sized to the RSA modulus. */
    private fun buildSha1Padding(hashLength: Int): ByteArray {
        val total = KEY_LENGTH_BYTES - hashLength
        val paddingLength = total - 3 - SHA1_DIGEST_INFO.size
        require(paddingLength >= 8) {
            "Unexpected token length $hashLength for a $KEY_LENGTH_BYTES byte RSA key"
        }
        val out = ByteArray(total)
        out[0] = 0x00
        out[1] = 0x01
        java.util.Arrays.fill(out, 2, 2 + paddingLength, 0xFF.toByte())
        out[2 + paddingLength] = 0x00
        System.arraycopy(SHA1_DIGEST_INFO, 0, out, 3 + paddingLength, SHA1_DIGEST_INFO.size)
        return out
    }

    companion object {
        const val KEY_LENGTH_BITS = 2048
        private const val KEY_LENGTH_BYTES = KEY_LENGTH_BITS / 8
        private const val KEY_LENGTH_WORDS = KEY_LENGTH_BYTES / 4
        private const val KEY_STRUCT_BYTES = 524

        /** ASN.1 DigestInfo prefix for SHA-1 (RFC 8017). */
        private val SHA1_DIGEST_INFO = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2B, 0x0E, 0x03, 0x02, 0x1A,
            0x05, 0x00, 0x04, 0x14,
        )

        /** Generates a fresh 2048 bit RSA key pair, as required by `adbd`. */
        fun generate(): AdbCrypto {
            val generator = KeyPairGenerator.getInstance("RSA")
            generator.initialize(KEY_LENGTH_BITS)
            return AdbCrypto(generator.generateKeyPair())
        }
    }
}
