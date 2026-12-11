package com.logbridge

import com.logbridge.adb.AdbProtocol
import com.logbridge.adb.AdbTransport
import java.io.PipedInputStream
import java.io.PipedOutputStream

/**
 * In-memory stand-in for a USB/TCP link, plus a tiny fake `adbd` on the other end.
 *
 * `read`/`write` are the client (host) side; `readMessage`/`send` are the device side.
 */
class FakeAdbdTransport : AdbTransport {

    private val toDevice = PipedOutputStream()
    private val deviceInput = PipedInputStream(toDevice, BUFFER_SIZE)

    private val toClient = PipedOutputStream()
    private val clientInput = PipedInputStream(toClient, BUFFER_SIZE)

    @Volatile
    private var open = true

    override val description: String = "fake"

    override val isOpen: Boolean get() = open

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        clientInput.read(buffer, offset, length)

    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        toDevice.write(buffer, offset, length)
        toDevice.flush()
    }

    override fun close() {
        open = false
        runCatching { toClient.close() }
        runCatching { clientInput.close() }
    }

    /** Device side: reads the next packet the host sent. */
    fun readMessage(): AdbProtocol.Message {
        val header = ByteArray(AdbProtocol.HEADER_LENGTH)
        readFully(deviceInput, header)
        val message = AdbProtocol.decodeHeader(header)
        message.payload?.let { readFully(deviceInput, it) }
        return message
    }

    /** Device side: writes a packet to the host. */
    fun send(command: Int, arg0: Int, arg1: Int, payload: ByteArray?) {
        toClient.write(AdbProtocol.encode(command, arg0, arg1, payload))
        toClient.flush()
    }

    private fun readFully(input: PipedInputStream, target: ByteArray) {
        var read = 0
        while (read < target.size) {
            val count = input.read(target, read, target.size - read)
            if (count < 0) throw java.io.EOFException()
            read += count
        }
    }

    private companion object {
        const val BUFFER_SIZE = 1 shl 16
    }
}
