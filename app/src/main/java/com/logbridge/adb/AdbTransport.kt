package com.logbridge.adb

import java.io.Closeable
import java.io.IOException

/**
 * Byte oriented transport underneath the ADB protocol.
 *
 * Implementations are blocking and are only ever used from dedicated I/O threads, which keeps
 * USB (bulk transfers) and TCP (sockets) behind the exact same protocol engine.
 */
interface AdbTransport : Closeable {

    /** Short description shown in the UI, e.g. `USB · Pixel 7`. */
    val description: String

    /** False once the underlying link has been torn down. */
    val isOpen: Boolean

    /**
     * Reads up to [length] bytes into [buffer] starting at [offset].
     *
     * Blocks until at least one byte is available or the link is closed.
     *
     * @return number of bytes read, or `-1` on end of stream.
     * @throws IOException if the link fails.
     */
    @Throws(IOException::class)
    fun read(buffer: ByteArray, offset: Int, length: Int): Int

    /**
     * Writes [length] bytes from [buffer] starting at [offset], blocking until everything
     * has been handed to the link.
     *
     * @throws IOException if the link fails.
     */
    @Throws(IOException::class)
    fun write(buffer: ByteArray, offset: Int, length: Int)

    @Throws(IOException::class)
    override fun close()
}
