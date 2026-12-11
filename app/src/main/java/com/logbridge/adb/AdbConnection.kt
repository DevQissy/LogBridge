package com.logbridge.adb

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * A live ADB connection: performs the CNXN/AUTH handshake, multiplexes streams and dispatches
 * packets coming from `adbd`.
 *
 * A single dedicated reader thread owns all incoming traffic. Writes are serialised by
 * [writeLock] so packets from different streams never interleave on the wire.
 *
 * Adapted from AdbLib by Cameron Gutman (BSD-3-Clause); see NOTICE.md.
 */
class AdbConnection(
    private val transport: AdbTransport,
    private val crypto: AdbCrypto,
    private val identity: String = DEFAULT_IDENTITY,
    private val logger: (AdbEvent) -> Unit = {},
) : Closeable {

    private val _state = MutableStateFlow<AdbConnectionState>(AdbConnectionState.Idle)
    val state: StateFlow<AdbConnectionState> = _state.asStateFlow()

    private val streams = ConcurrentHashMap<Int, AdbStream>()
    private val nextLocalId = AtomicInteger(0)
    private val writeLock = Any()
    private val connectLatch = CountDownLatch(1)

    @Volatile
    private var connected = false

    @Volatile
    private var closed = false

    @Volatile
    private var failure: AdbFailure? = null

    @Volatile
    private var maxData: Int = AdbProtocol.CONNECT_MAXDATA

    @Volatile
    private var reader: Thread? = null

    private var authStep = 0

    /** Maximum payload `adbd` accepts per packet, valid after the handshake. */
    internal val maxPayload: Int get() = maxData

    val isConnected: Boolean get() = connected

    /**
     * Opens the transport handshake and blocks until `adbd` answers with CNXN.
     *
     * While the target is showing the "Allow USB debugging" dialog the call keeps waiting and
     * [state] reports [AdbConnectionState.WaitingForAuthorization].
     *
     * @throws AdbFailure if the handshake fails or times out.
     */
    @Throws(AdbFailure::class)
    fun connect(timeoutMs: Long = DEFAULT_CONNECT_TIMEOUT_MS) {
        if (connected) throw IllegalStateException("Already connected")
        if (closed) throw AdbFailure.Disconnected()

        _state.value = AdbConnectionState.Connecting
        logger(AdbEvent("CONNECT ${transport.description}", HandshakeStep.CONNECT))

        try {
            writePacket(
                AdbProtocol.CMD_CNXN,
                AdbProtocol.CONNECT_VERSION,
                AdbProtocol.CONNECT_MAXDATA,
                AdbProtocol.CONNECT_PAYLOAD,
            )
            logger(
                AdbEvent(
                    "CNXN    sent (version=0x%08X, maxdata=%d)".format(
                        AdbProtocol.CONNECT_VERSION,
                        AdbProtocol.CONNECT_MAXDATA,
                    ),
                    HandshakeStep.CNXN_SENT,
                ),
            )
        } catch (e: IOException) {
            val error = AdbFailure.Disconnected(e)
            failure = error
            closed = true
            connectLatch.countDown()
            // No reader thread exists yet, so close the link here instead of relying on close().
            runCatching { transport.close() }
            _state.value = AdbConnectionState.Failed(error)
            throw error
        }

        val thread = Thread({ readLoop() }, "logbridge-adb-reader").apply { isDaemon = true }
        reader = thread
        thread.start()

        val answered = connectLatch.await(timeoutMs, TimeUnit.MILLISECONDS)
        failure?.let { throw it }

        if (!answered || !connected) {
            val error = AdbFailure.Timeout("No answer from the device within ${timeoutMs / 1000} s")
            failure = error
            _state.value = AdbConnectionState.Failed(error)
            close()
            throw error
        }
        logger(AdbEvent("READY   connection established", HandshakeStep.READY))
    }

    /**
     * Opens a service on the device, e.g. `shell:logcat -b all -v threadtime`.
     *
     * @throws AdbFailure if the connection is down, the open times out or is rejected.
     */
    @Throws(AdbFailure::class)
    fun open(destination: String, timeoutMs: Long = DEFAULT_OPEN_TIMEOUT_MS): AdbStream {
        if (!connected) throw AdbFailure.Disconnected()

        val localId = nextLocalId.incrementAndGet()
        val stream = AdbStream(this, localId)
        streams[localId] = stream

        try {
            writePacket(AdbProtocol.CMD_OPEN, localId, 0, AdbProtocol.openPayload(destination))
        } catch (e: IOException) {
            streams.remove(localId)
            stream.onClosed()
            throw e
        }

        if (!stream.awaitOpen(timeoutMs)) {
            streams.remove(localId)
            stream.onClosed()
            throw AdbFailure.Timeout("Timed out opening '$destination'")
        }
        if (stream.isClosed) {
            streams.remove(localId)
            throw AdbFailure.StreamRejected(destination)
        }
        logger(AdbEvent("OPEN    #$localId $destination", HandshakeStep.SERVICE_OPENED))
        return stream
    }

    /**
     * Runs a one shot shell command and returns its combined output.
     *
     * Blocking: call it from an I/O dispatcher.
     */
    @Throws(AdbFailure::class)
    fun execShell(command: String, timeoutMs: Long = DEFAULT_SHELL_TIMEOUT_MS): String {
        val stream = open("shell:$command")
        val output = ByteArrayOutputStream()
        val deadline = System.currentTimeMillis() + timeoutMs
        try {
            while (true) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) break
                when (val result = stream.read(remaining)) {
                    is StreamRead.Data -> output.write(result.bytes)
                    StreamRead.Closed -> break
                    StreamRead.Timeout -> break
                }
            }
        } finally {
            runCatching { stream.close() }
        }
        return String(output.toByteArray(), Charsets.UTF_8)
    }

    /** Sends a packet, serialising concurrent writers. */
    internal fun writePacket(command: Int, arg0: Int, arg1: Int, payload: ByteArray?) {
        val bytes = AdbProtocol.encode(command, arg0, arg1, payload)
        synchronized(writeLock) {
            try {
                transport.write(bytes, 0, bytes.size)
            } catch (e: IOException) {
                throw AdbFailure.Disconnected(e)
            }
        }
    }

    internal fun removeStream(localId: Int) {
        streams.remove(localId)
    }

    private fun readLoop() {
        var error: AdbFailure? = null
        try {
            while (!closed) {
                val header = ByteArray(AdbProtocol.HEADER_LENGTH)
                if (!readFully(header, header.size)) {
                    if (!closed) error = AdbFailure.Disconnected()
                    break
                }
                val message = AdbProtocol.decodeHeader(header)
                message.payload?.let { payload ->
                    if (!readFully(payload, payload.size)) {
                        error = AdbFailure.Disconnected()
                        throw error
                    }
                    AdbProtocol.verifyChecksum(message)
                }
                handle(message)
            }
        } catch (e: AdbFailure) {
            // A failure caused by our own close() must not be reported to the user.
            error = if (closed) null else e
        } catch (e: IOException) {
            error = if (closed) null else AdbFailure.Disconnected(e)
        } catch (e: Exception) {
            error = if (closed) null else AdbFailure.Protocol(e.message ?: e.javaClass.simpleName)
        } finally {
            val wasConnected = connected
            closed = true
            connected = false
            if (error != null && failure == null) failure = error

            // While the confirmation dialog is up, a dropped link means the user declined.
            if (!wasConnected && authStep >= 2 && failure is AdbFailure.Disconnected) {
                failure = AdbFailure.Unauthorized()
            }

            // Publish the final state before releasing connect(), so callers never observe a
            // stale state after the handshake fails.
            val finalFailure = failure
            _state.value = if (finalFailure != null) {
                AdbConnectionState.Failed(finalFailure)
            } else {
                AdbConnectionState.Disconnected
            }

            connectLatch.countDown()

            streams.values.toList().forEach { it.onClosed() }
            streams.clear()
            runCatching { transport.close() }
            error?.let { logger(AdbEvent("CLOSED  ${it.message}")) }
        }
    }

    private fun handle(message: AdbProtocol.Message) {
        when (message.command) {
            AdbProtocol.CMD_CNXN -> {
                // The daemon answers with what it can actually handle; never round it up.
                maxData = message.arg1.coerceIn(AdbProtocol.MIN_PAYLOAD, AdbProtocol.MAX_PAYLOAD)
                connected = true
                _state.value = AdbConnectionState.Connected
                connectLatch.countDown()
                logger(
                    AdbEvent(
                        "CNXN    received (maxdata=${message.arg1})",
                        HandshakeStep.CNXN_RECEIVED,
                    ),
                )
            }

            AdbProtocol.CMD_AUTH -> handleAuth(message)

            AdbProtocol.CMD_OKAY -> streams[message.arg1]?.onOkay(message.arg0)

            AdbProtocol.CMD_WRTE -> {
                val stream = streams[message.arg1]
                val payload = message.payload
                if (stream != null && payload != null) {
                    stream.onData(payload)
                    // Acknowledge so the device can send the next chunk.
                    writePacket(AdbProtocol.CMD_OKAY, message.arg1, message.arg0, null)
                }
            }

            AdbProtocol.CMD_CLSE -> {
                streams.remove(message.arg1)?.onClosed()
            }

            else -> Unit
        }
    }

    private fun handleAuth(message: AdbProtocol.Message) {
        if (message.arg0 != AdbProtocol.AUTH_TYPE_TOKEN) return
        val token = message.payload ?: return

        when (authStep) {
            0 -> {
                // First challenge: prove we own the key we are about to present.
                writePacket(
                    AdbProtocol.CMD_AUTH,
                    AdbProtocol.AUTH_TYPE_SIGNATURE,
                    0,
                    crypto.signToken(token),
                )
                authStep = 1
                logger(AdbEvent("AUTH    signature sent", HandshakeStep.AUTH_SIGNATURE))
            }

            1 -> {
                // The key is unknown to the device: send it, `adbd` shows the confirmation dialog.
                writePacket(
                    AdbProtocol.CMD_AUTH,
                    AdbProtocol.AUTH_TYPE_RSA_PUBLIC,
                    0,
                    crypto.publicKeyPayload(identity),
                )
                authStep = 2
                _state.value = AdbConnectionState.WaitingForAuthorization
                logger(
                    AdbEvent(
                        "AUTH    public key sent, waiting for confirmation on the device",
                        HandshakeStep.AUTH_PUBLIC_KEY,
                    ),
                )
            }

            else -> throw AdbFailure.Unauthorized()
        }
    }

    private fun readFully(buffer: ByteArray, length: Int): Boolean {
        var read = 0
        while (read < length) {
            val count = transport.read(buffer, read, length - read)
            if (count < 0) return false
            if (count == 0) continue
            read += count
        }
        return true
    }

    override fun close() {
        if (closed) return
        closed = true
        connected = false
        runCatching { transport.close() }
        val thread = reader
        if (thread != null && thread !== Thread.currentThread()) {
            runCatching { thread.join(2_000) }
        }
        if (failure == null) {
            _state.value = AdbConnectionState.Disconnected
        }
    }

    companion object {
        const val DEFAULT_IDENTITY = "logbridge@android"
        const val DEFAULT_CONNECT_TIMEOUT_MS = 90_000L
        const val DEFAULT_OPEN_TIMEOUT_MS = 20_000L
        const val DEFAULT_SHELL_TIMEOUT_MS = 30_000L
    }
}
