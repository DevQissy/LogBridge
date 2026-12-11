package com.logbridge.adb

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Result of a single [AdbStream.read] call. */
sealed interface StreamRead {
    class Data(val bytes: ByteArray) : StreamRead
    data object Closed : StreamRead
    data object Timeout : StreamRead
}

/**
 * One open ADB service (`shell:…`, `logcat`, `sync:`, …).
 *
 * Incoming WRTE packets are buffered; every buffer is acknowledged by the connection thread so
 * `adbd` keeps sending. Outgoing writes are flow controlled: one WRTE per OKAY, as required by
 * the protocol.
 */
class AdbStream internal constructor(
    private val connection: AdbConnection,
    val localId: Int,
) : Closeable, ShellStream {

    private val lock = Object()
    private val pending = ArrayDeque<ByteArray>()
    private val openSignal = CountDownLatch(1)

    private var writeReady = false

    @Volatile
    private var closed = false

    @Volatile
    var remoteId: Int = 0
        private set

    val isClosed: Boolean get() = closed

    /** Total bytes handed to the reader so far, handy for progress and debugging. */
    @Volatile
    var bytesReceived: Long = 0L
        private set

    internal fun awaitOpen(timeoutMs: Long): Boolean = openSignal.await(timeoutMs, TimeUnit.MILLISECONDS)

    internal fun onOkay(remoteId: Int) {
        this.remoteId = remoteId
        synchronized(lock) {
            writeReady = true
            lock.notifyAll()
        }
        openSignal.countDown()
    }

    internal fun onData(payload: ByteArray) {
        synchronized(lock) {
            if (closed) return
            pending.addLast(payload)
            bytesReceived += payload.size
            lock.notifyAll()
        }
    }

    /** Called when the peer sent CLSE, the connection dropped, or the stream was closed. */
    internal fun onClosed() {
        synchronized(lock) {
            closed = true
            lock.notifyAll()
        }
        openSignal.countDown()
    }

    /**
     * Returns the next chunk of data, blocking up to [timeoutMs].
     *
     * The returned buffer belongs to the caller and can be modified freely.
     */
    override fun read(timeoutMs: Long): StreamRead {
        val deadline = System.currentTimeMillis() + timeoutMs
        synchronized(lock) {
            while (pending.isEmpty()) {
                if (closed) return StreamRead.Closed
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) return StreamRead.Timeout
                lock.wait(remaining)
            }
            return StreamRead.Data(pending.removeFirst())
        }
    }

    /**
     * Writes [data] to the service, splitting it into packets of at most `maxdata` bytes and
     * waiting for an OKAY before each one.
     */
    @Throws(IOException::class)
    fun write(data: ByteArray, timeoutMs: Long = 15_000) {
        if (data.isEmpty()) return
        val deadline = System.currentTimeMillis() + timeoutMs
        var offset = 0
        while (offset < data.size) {
            awaitWriteReady(deadline)
            val chunkSize = minOf(connection.maxPayload, data.size - offset)
            connection.writePacket(
                AdbProtocol.CMD_WRTE,
                localId,
                remoteId,
                data.copyOfRange(offset, offset + chunkSize),
            )
            offset += chunkSize
        }
    }

    /** Convenience overload used by shell style services, which expect a NUL terminated line. */
    @Throws(IOException::class)
    fun writeLine(line: String) {
        write((line + "\n").toByteArray(Charsets.UTF_8))
    }

    private fun awaitWriteReady(deadline: Long) {
        synchronized(lock) {
            while (!writeReady) {
                if (closed) throw AdbFailure.Disconnected()
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) {
                    throw AdbFailure.Timeout("The device did not accept a write in time")
                }
                lock.wait(remaining)
            }
            writeReady = false
        }
    }

    override fun close() {
        val wasClosed: Boolean
        synchronized(lock) {
            wasClosed = closed
            closed = true
            lock.notifyAll()
        }
        if (wasClosed) return
        try {
            connection.writePacket(AdbProtocol.CMD_CLSE, localId, remoteId, null)
        } catch (_: IOException) {
            // The link is already gone; nothing left to notify.
        }
        connection.removeStream(localId)
    }
}
