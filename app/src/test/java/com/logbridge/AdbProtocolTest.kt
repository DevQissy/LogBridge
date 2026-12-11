package com.logbridge

import com.logbridge.adb.AdbProtocol
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AdbProtocolTest {

    @Test
    fun `cnxn packet has the documented layout`() {
        val packet = AdbProtocol.encode(
            AdbProtocol.CMD_CNXN,
            AdbProtocol.CONNECT_VERSION,
            AdbProtocol.CONNECT_MAXDATA,
            AdbProtocol.CONNECT_PAYLOAD,
        )

        assertEquals(AdbProtocol.HEADER_LENGTH + AdbProtocol.CONNECT_PAYLOAD.size, packet.size)

        val buffer = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(AdbProtocol.CMD_CNXN, buffer.int)
        assertEquals(AdbProtocol.CONNECT_VERSION, buffer.int)
        assertEquals(AdbProtocol.CONNECT_MAXDATA, buffer.int)
        assertEquals(AdbProtocol.CONNECT_PAYLOAD.size, buffer.int)
        assertEquals(AdbProtocol.checksum(AdbProtocol.CONNECT_PAYLOAD), buffer.int)
        assertEquals(AdbProtocol.CMD_CNXN xor -1, buffer.int)
    }

    @Test
    fun `connect payload is the host banner`() {
        assertEquals("host::\u0000", String(AdbProtocol.CONNECT_PAYLOAD, Charsets.UTF_8))
    }

    @Test
    fun `checksum treats bytes as unsigned`() {
        val payload = byteArrayOf(0xFF.toByte(), 0x01, 0x80.toByte())
        assertEquals(0xFF + 0x01 + 0x80, AdbProtocol.checksum(payload))
    }

    @Test
    fun `header round trip keeps all fields`() {
        val original = AdbProtocol.encode(
            AdbProtocol.CMD_WRTE,
            42,
            7,
            "logcat".toByteArray(),
        )
        val header = original.copyOfRange(0, AdbProtocol.HEADER_LENGTH)
        val message = AdbProtocol.decodeHeader(header)

        assertEquals(AdbProtocol.CMD_WRTE, message.command)
        assertEquals("WRTE", message.name)
        assertEquals(42, message.arg0)
        assertEquals(7, message.arg1)
        assertEquals(6, message.payload!!.size)

        System.arraycopy(original, AdbProtocol.HEADER_LENGTH, message.payload, 0, 6)
        AdbProtocol.verifyChecksum(message)
    }

    @Test
    fun `header without payload yields null payload`() {
        val packet = AdbProtocol.encode(AdbProtocol.CMD_OKAY, 1, 2, null)
        val message = AdbProtocol.decodeHeader(packet.copyOfRange(0, AdbProtocol.HEADER_LENGTH))

        assertNull(message.payload)
        assertEquals(0, message.checksum)
    }

    @Test(expected = java.io.IOException::class)
    fun `bad magic is rejected`() {
        val packet = AdbProtocol.encode(AdbProtocol.CMD_CNXN, 1, 2, null)
        packet[20] = (packet[20] + 1).toByte()
        AdbProtocol.decodeHeader(packet)
    }

    @Test(expected = java.io.IOException::class)
    fun `bad checksum is rejected`() {
        val payload = "abc".toByteArray()
        val packet = AdbProtocol.encode(AdbProtocol.CMD_WRTE, 1, 1, payload)
        packet[AdbProtocol.HEADER_LENGTH] = 'z'.code.toByte()
        val message = AdbProtocol.decodeHeader(packet.copyOfRange(0, AdbProtocol.HEADER_LENGTH))
        System.arraycopy(packet, AdbProtocol.HEADER_LENGTH, message.payload!!, 0, payload.size)
        AdbProtocol.verifyChecksum(message)
    }

    @Test
    fun `open payload is nul terminated`() {
        val payload = AdbProtocol.openPayload("shell:logcat -b all -v threadtime")
        assertNotNull(payload)
        assertEquals(0, payload.last().toInt())
        assertArrayEquals(
            "shell:logcat -b all -v threadtime".toByteArray(),
            payload.copyOfRange(0, payload.size - 1),
        )
    }

    @Test
    fun `command names cover the protocol set`() {
        assertEquals("CNXN", AdbProtocol.commandName(AdbProtocol.CMD_CNXN))
        assertEquals("AUTH", AdbProtocol.commandName(AdbProtocol.CMD_AUTH))
        assertEquals("OPEN", AdbProtocol.commandName(AdbProtocol.CMD_OPEN))
        assertEquals("OKAY", AdbProtocol.commandName(AdbProtocol.CMD_OKAY))
        assertEquals("WRTE", AdbProtocol.commandName(AdbProtocol.CMD_WRTE))
        assertEquals("CLSE", AdbProtocol.commandName(AdbProtocol.CMD_CLSE))
        assertTrue(AdbProtocol.commandName(0x1234).startsWith("0x"))
    }
}
