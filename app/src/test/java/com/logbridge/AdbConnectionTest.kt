package com.logbridge

import com.logbridge.adb.AdbConnection
import com.logbridge.adb.AdbConnectionState
import com.logbridge.adb.AdbCrypto
import com.logbridge.adb.AdbFailure
import com.logbridge.adb.AdbProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * Drives the real protocol engine against a simulated `adbd`, covering CNXN, AUTH, OPEN, OKAY,
 * WRTE and CLSE without any hardware.
 */
class AdbConnectionTest {

    private val token = ByteArray(20) { (it * 7).toByte() }
    private val deviceMaxData = 256 * 1024

    @Test
    fun `handshake auth and shell round trip`() {
        val transport = FakeAdbdTransport()
        val crypto = AdbCrypto.generate()
        val connection = AdbConnection(transport, crypto)
        // Keeps the fake device thread (and therefore its pipe) alive until the test is done.
        val deviceDone = java.util.concurrent.CountDownLatch(1)

        val adbd = Thread({
            // CNXN from the host.
            val cnxn = transport.readMessage()
            assertEquals(AdbProtocol.CMD_CNXN, cnxn.command)
            assertEquals(AdbProtocol.CONNECT_VERSION, cnxn.arg0)
            assertEquals("host::\u0000", String(cnxn.payload!!, Charsets.UTF_8))

            // First challenge: the host must sign the token.
            transport.send(AdbProtocol.CMD_AUTH, AdbProtocol.AUTH_TYPE_TOKEN, 0, token)
            val signature = transport.readMessage()
            assertEquals(AdbProtocol.CMD_AUTH, signature.command)
            assertEquals(AdbProtocol.AUTH_TYPE_SIGNATURE, signature.arg0)
            assertEquals(256, signature.payload!!.size)
            assertTrue(
                "the signature must verify against the host public key",
                verifyTokenSignature(crypto, signature.payload!!),
            )

            // Second challenge: the host presents its public key.
            transport.send(AdbProtocol.CMD_AUTH, AdbProtocol.AUTH_TYPE_TOKEN, 0, token)
            val publicKey = transport.readMessage()
            assertEquals(AdbProtocol.AUTH_TYPE_RSA_PUBLIC, publicKey.arg0)
            val keyText = String(publicKey.payload!!, Charsets.UTF_8)
            assertTrue(keyText.endsWith(" logbridge@android\u0000"))
            assertEquals(524, Base64.getDecoder().decode(keyText.substringBefore(' ')).size)

            // Authorization accepted.
            transport.send(
                AdbProtocol.CMD_CNXN,
                AdbProtocol.CONNECT_VERSION,
                deviceMaxData,
                "device::ro.product.model=Pixel 7;".toByteArray(),
            )

            // OPEN shell:echo hi
            val open = transport.readMessage()
            assertEquals(AdbProtocol.CMD_OPEN, open.command)
            val destination = String(open.payload!!, Charsets.UTF_8).trimEnd('\u0000')
            assertEquals("shell:echo hi", destination)

            val localId = open.arg0
            val remoteId = 7
            transport.send(AdbProtocol.CMD_OKAY, remoteId, localId, null)
            transport.send(AdbProtocol.CMD_WRTE, remoteId, localId, "hi\n".toByteArray())

            // The host must acknowledge the write before the stream closes.
            val ack = transport.readMessage()
            assertEquals(AdbProtocol.CMD_OKAY, ack.command)
            assertEquals(localId, ack.arg0)
            assertEquals(remoteId, ack.arg1)

            transport.send(AdbProtocol.CMD_CLSE, remoteId, localId, null)

            // Stay alive: a dead writer thread would make the client read fail.
            deviceDone.await(5, java.util.concurrent.TimeUnit.SECONDS)
        }, "fake-adbd").apply { isDaemon = true }
        adbd.start()

        connection.connect(5_000)
        assertEquals(AdbConnectionState.Connected, connection.state.value)

        val output = connection.execShell("echo hi", 5_000)
        assertEquals("hi\n", output)

        connection.close()
        assertEquals(AdbConnectionState.Disconnected, connection.state.value)

        deviceDone.countDown()
        adbd.join(2_000)
    }

    @Test
    fun `a third challenge means the key was rejected`() {
        val transport = FakeAdbdTransport()
        val connection = AdbConnection(transport, AdbCrypto.generate())

        val adbd = Thread({
            transport.readMessage() // CNXN

            transport.send(AdbProtocol.CMD_AUTH, AdbProtocol.AUTH_TYPE_TOKEN, 0, token)
            transport.readMessage() // signature

            transport.send(AdbProtocol.CMD_AUTH, AdbProtocol.AUTH_TYPE_TOKEN, 0, token)
            transport.readMessage() // public key

            transport.send(AdbProtocol.CMD_AUTH, AdbProtocol.AUTH_TYPE_TOKEN, 0, token)
        }, "fake-adbd-unauthorized").apply { isDaemon = true }
        adbd.start()

        val failure = assertThrows(AdbFailure.Unauthorized::class.java) {
            connection.connect(5_000)
        }
        assertTrue(connection.state.value is AdbConnectionState.Failed)
        assertEquals(AdbFailure.Unauthorized::class.java, failure.javaClass)
        connection.close()
    }

    @Test
    fun `silent device times out`() {
        val transport = FakeAdbdTransport()
        val connection = AdbConnection(transport, AdbCrypto.generate())

        val failure = assertThrows(AdbFailure.Timeout::class.java) {
            connection.connect(300)
        }
        assertTrue(failure.message!!.contains("No answer"))
        connection.close()
    }

    @Test
    fun `opening a service before connecting is refused`() {
        val transport = FakeAdbdTransport()
        val connection = AdbConnection(transport, AdbCrypto.generate())

        assertThrows(AdbFailure.Disconnected::class.java) {
            connection.open("shell:echo hi")
        }
        connection.close()
    }

    private fun verifyTokenSignature(crypto: AdbCrypto, signature: ByteArray): Boolean {
        // Recover the padded block with the public key and compare it byte for byte.
        val cipher = javax.crypto.Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE, crypto.keyPair.public)
        val recovered = cipher.doFinal(signature)
        val expected = pkcs1Sha1Padding(signature.size) + token
        return recovered.contentEquals(expected)
    }

    private fun pkcs1Sha1Padding(keySize: Int): ByteArray {
        val digestInfo = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2B, 0x0E, 0x03, 0x02, 0x1A,
            0x05, 0x00, 0x04, 0x14,
        )
        val total = keySize - token.size
        val ps = total - 3 - digestInfo.size
        val out = ByteArray(total)
        out[0] = 0x00
        out[1] = 0x01
        java.util.Arrays.fill(out, 2, 2 + ps, 0xFF.toByte())
        out[2 + ps] = 0x00
        System.arraycopy(digestInfo, 0, out, 3 + ps, digestInfo.size)
        return out
    }
}
