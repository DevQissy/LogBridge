package com.logbridge.adb

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Wire format of the ADB transport protocol (the framing used between an ADB host and `adbd`).
 *
 * The packet layout is documented in the AOSP sources (`system/core/adb/protocol.h`):
 *
 * ```
 * struct amessage {
 *     unsigned command;      // command identifier constant
 *     unsigned arg0;         // first argument
 *     unsigned arg1;         // second argument
 *     unsigned data_length;  // length of payload (0 is allowed)
 *     unsigned data_check;   // checksum of data payload
 *     unsigned magic;        // command ^ 0xffffffff
 * };
 * ```
 *
 * All integers are little endian. The implementation below is adapted from AdbLib by
 * Cameron Gutman (BSD-3-Clause); see NOTICE.md for the full attribution.
 */
object AdbProtocol {

    /** Size of the fixed packet header in bytes. */
    const val HEADER_LENGTH = 24

    /** Hard cap for an incoming payload, protects against corrupt length fields. */
    const val MAX_PAYLOAD = 1024 * 1024

    const val CMD_SYNC = 0x434e5953
    const val CMD_CNXN = 0x4e584e43
    const val CMD_AUTH = 0x48545541
    const val CMD_OPEN = 0x4e45504f
    const val CMD_OKAY = 0x59414b4f
    const val CMD_CLSE = 0x45534c43
    const val CMD_WRTE = 0x45545257

    /** Protocol version advertised in CNXN: 0x01000000. */
    const val CONNECT_VERSION = 0x01000000

    /**
     * Smallest payload any `adbd` accepts (MAX_PAYLOAD_V1). The daemon never sends less.
     */
    const val MIN_PAYLOAD = 4096

    /**
     * Maximum payload we advertise in CNXN.
     *
     * `adbd` sends `min(ours, its own)`, so asking for 256 KB (MAX_PAYLOAD_V2, API 24+) never
     * breaks an older device — it just keeps its smaller value. It matters a lot for logcat:
     * a 4 KB advertisement turns a 5 MB burst into ~1300 packets instead of ~20.
     */
    const val CONNECT_MAXDATA = 256 * 1024

    const val AUTH_TYPE_TOKEN = 1
    const val AUTH_TYPE_SIGNATURE = 2
    const val AUTH_TYPE_RSA_PUBLIC = 3

    /** Banner sent in the CNXN payload. */
    val CONNECT_PAYLOAD: ByteArray = "host::\u0000".toByteArray(Charsets.UTF_8)

    /** Sum of the unsigned bytes of the payload, as required by `data_check`. */
    fun checksum(payload: ByteArray, offset: Int = 0, length: Int = payload.size): Int {
        var sum = 0
        val end = offset + length
        for (i in offset until end) {
            sum += payload[i].toInt() and 0xFF
        }
        return sum
    }

    /** Serialises a complete packet (header + payload) into a byte array. */
    fun encode(command: Int, arg0: Int, arg1: Int, payload: ByteArray?): ByteArray {
        val payloadLength = payload?.size ?: 0
        val buffer = ByteBuffer.allocate(HEADER_LENGTH + payloadLength).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(command)
        buffer.putInt(arg0)
        buffer.putInt(arg1)
        buffer.putInt(payloadLength)
        buffer.putInt(if (payload == null) 0 else checksum(payload))
        buffer.putInt(command xor -1)
        if (payload != null) {
            buffer.put(payload)
        }
        return buffer.array()
    }

    /** Payload of an OPEN packet: the service name terminated by a NUL byte. */
    fun openPayload(destination: String): ByteArray {
        val encoded = destination.toByteArray(Charsets.UTF_8)
        return encoded + byteArrayOf(0)
    }

    /** Human readable command name, used by the protocol log. */
    fun commandName(command: Int): String = when (command) {
        CMD_CNXN -> "CNXN"
        CMD_AUTH -> "AUTH"
        CMD_OPEN -> "OPEN"
        CMD_OKAY -> "OKAY"
        CMD_CLSE -> "CLSE"
        CMD_WRTE -> "WRTE"
        CMD_SYNC -> "SYNC"
        else -> "0x" + command.toUInt().toString(16)
    }

    /** A decoded packet received from `adbd`. */
    class Message(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val checksum: Int,
        val payload: ByteArray?,
    ) {
        val name: String get() = commandName(command)

        override fun toString(): String =
            "$name(arg0=$arg0, arg1=$arg1, payload=${payload?.size ?: 0}B)"
    }

    /**
     * Decodes a 24 byte header into a [Message]. The caller must fill [Message.payload]
     * with `payload.size` bytes before calling [verifyChecksum].
     *
     * @throws IOException if the magic or the declared length is invalid.
     */
    fun decodeHeader(header: ByteArray): Message {
        require(header.size == HEADER_LENGTH) { "Header must be $HEADER_LENGTH bytes" }
        val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val command = buffer.int
        val arg0 = buffer.int
        val arg1 = buffer.int
        val payloadLength = buffer.int
        val checksum = buffer.int
        val magic = buffer.int

        if (magic != command xor -1) {
            throw IOException("Invalid magic for ${commandName(command)} packet")
        }
        if (payloadLength < 0 || payloadLength > MAX_PAYLOAD) {
            throw IOException("Invalid payload length $payloadLength for ${commandName(command)}")
        }
        return Message(
            command = command,
            arg0 = arg0,
            arg1 = arg1,
            checksum = checksum,
            payload = if (payloadLength == 0) null else ByteArray(payloadLength),
        )
    }

    /** Verifies the `data_check` field of a decoded message. */
    fun verifyChecksum(message: Message) {
        val payload = message.payload ?: return
        if (checksum(payload) != message.checksum) {
            throw IOException("Invalid checksum for ${message.name} packet")
        }
    }
}
