package com.logbridge

import com.logbridge.adb.AdbCrypto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64

class AdbCryptoTest {

    private val crypto = AdbCrypto.generate()

    @Test
    fun `public key uses the 524 byte android layout`() {
        val encoded = crypto.publicKeyAdbFormat()

        assertEquals(524, encoded.size)
        val buffer = ByteBuffer.wrap(encoded).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(64, buffer.int) // number of 32 bit words in the modulus
        buffer.int // n0inv
        repeat(64) { buffer.int } // modulus, little endian
        repeat(64) { buffer.int } // R^2
        assertEquals(65537, buffer.int) // public exponent
    }

    @Test
    fun `auth payload is base64 with identity and nul terminator`() {
        val payload = crypto.publicKeyPayload("logbridge@android")
        val text = String(payload, Charsets.UTF_8)

        assertTrue(text.endsWith(" logbridge@android\u0000"))

        val base64Part = text.substringBefore(' ')
        val decoded = Base64.getDecoder().decode(base64Part)
        assertEquals(524, decoded.size)
    }

    @Test
    fun `token signature is a valid pkcs1 sha1 signature`() {
        val message = "adb authentication token".toByteArray()
        val token = MessageDigest.getInstance("SHA-1").digest(message)

        val signature = crypto.signToken(token)
        assertEquals(256, signature.size)

        val verifier = Signature.getInstance("SHA1withRSA")
        verifier.initVerify(crypto.keyPair.public)
        verifier.update(message)
        assertTrue("Signature must verify with a standard verifier", verifier.verify(signature))
    }

    @Test
    fun `signature changes with the token`() {
        val first = crypto.signToken(ByteArray(20) { 1 })
        val second = crypto.signToken(ByteArray(20) { 2 })

        assertEquals(256, first.size)
        assertEquals(256, second.size)
        assertNotNull(first)
        assertTrue(!first.contentEquals(second))
    }
}
