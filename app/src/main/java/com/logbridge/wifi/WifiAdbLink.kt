package com.logbridge.wifi

import android.content.Context
import android.os.Build
import com.logbridge.adb.AdbConnection
import com.logbridge.adb.AdbConnectionState
import com.logbridge.adb.AdbFailure
import com.logbridge.adb.AdbKeyManager
import com.logbridge.adb.AdbLink
import com.logbridge.adb.ShellStream
import com.logbridge.adb.StreamRead
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbAuthenticationFailedException
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.AdbStream as LibAdbStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.ConnectException
import java.security.PrivateKey
import java.security.cert.Certificate
import java.util.concurrent.TimeUnit

/** A `host:port` pair discovered on the local network or typed by the user. */
data class WifiEndpoint(val host: String, val port: Int) {
    override fun toString(): String = "$host:$port"

    companion object {
        /** Parses `192.168.1.5:37421` (spaces and a missing scheme are tolerated). */
        fun parse(text: String): WifiEndpoint? {
            val cleaned = text.trim().removePrefix("adb://").removePrefix("tcp://")
            val separator = cleaned.lastIndexOf(':')
            if (separator <= 0 || separator == cleaned.lastIndex) return null
            val host = cleaned.substring(0, separator).trim()
            val port = cleaned.substring(separator + 1).trim().toIntOrNull() ?: return null
            if (host.isEmpty() || port !in 1..65535) return null
            return WifiEndpoint(host, port)
        }
    }
}

/** What the mDNS scan found; either side may be missing on a network that filters multicast. */
data class WifiDiscovery(val connect: WifiEndpoint?, val pairing: WifiEndpoint?)

/**
 * ADB over Wi-Fi, using the daemon that Android 11+ exposes through "Wireless debugging".
 *
 * The protocol work is delegated to `libadb-android` (Apache-2.0), which implements the two
 * things we cannot reasonably reimplement: the SPAKE2 pairing exchange that trades the 6 digit
 * code for a trusted key, and the TLS upgrade (`A_STLS`) that wireless debugging requires on the
 * connect port. Everything the app does with the resulting stream goes through [AdbLink], so the
 * log pipeline is identical to the USB path.
 *
 * Flow on Android 11+:
 *  1. the user enables Wireless debugging and opens "Pair device with pairing code";
 *  2. [pair] sends the code to the pairing port, the daemon stores our public key;
 *  3. [connect] opens the TLS connect port, where our key is now already trusted;
 *  4. `shell:logcat …` behaves exactly like it does over the cable.
 *
 * Android 10 and lower have no pairing at all: the daemon must be switched to TCP mode first
 * (`adb tcpip 5555` from a computer, or the "ADB over network" toggle some ROMs provide), and
 * then [connect] to port 5555 works with the key authorized over USB.
 */
class WifiAdbLink(
    context: Context,
    private val keyManager: AdbKeyManager,
) : AdbLink {

    private val appContext = context.applicationContext

    /** Finds the daemon on the local network; see [AdbNsdDiscovery] for why this is not the library's. */
    private val nsd = AdbNsdDiscovery(appContext)

    private val _state = MutableStateFlow<AdbConnectionState>(AdbConnectionState.Idle)
    override val state: StateFlow<AdbConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<String>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Human readable protocol lines for the connection page. */
    val events: SharedFlow<String> = _events.asSharedFlow()

    /** Serialises connect/pair/disconnect: the underlying manager is stateful. */
    private val mutex = Mutex()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Watches for a dropped socket: the library does not push that event anywhere. */
    private var watchdog: Job? = null

    private val manager = object : AbsAdbConnectionManager() {
        override fun getPrivateKey(): PrivateKey = keyManager.getOrCreateKeyPair().private

        override fun getCertificate(): Certificate =
            AdbCertificate.get(appContext, keyManager.getOrCreateKeyPair())

        override fun getDeviceName(): String = "logbridge@${Build.MODEL}"
    }.apply {
        // `adbd` runs on the target and we cannot know its API level before connecting. The
        // version we advertise is a one way choice: a daemon older than the advertised level
        // rejects the connection outright, so advertise the oldest level that still supports
        // 256 KB packets (API 24) rather than the local one. Checksums stay enabled, which every
        // daemon accepts; the only cost is a few bytes per packet.
        setApi(LEGACY_PROTOCOL_API)
        setTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        // A rejected key is a normal state here (it means "not paired yet"), not an exception.
        setThrowOnUnauthorised(false)
    }

    override val isConnected: Boolean
        get() = runCatching { manager.isConnected }.getOrDefault(false)

    // ------------------------------------------------------------------ pairing

    /**
     * Pairs with the daemon using the 6 digit code shown on the target.
     *
     * @return true when the daemon accepted the code and stored our public key.
     */
    suspend fun pair(host: String, port: Int, code: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            emit("PAIR    sending code to $host:$port")
            try {
                val ok = manager.pair(host, port, code)
                if (ok) {
                    emit("PAIR    accepted; the device now trusts this key")
                } else {
                    emit("PAIR    rejected; check the code and the pairing port")
                }
                ok
            } catch (e: Throwable) {
                emit("PAIR    failed: ${e.message ?: e.javaClass.simpleName}")
                false
            }
        }
    }

    // ------------------------------------------------------------------ connect

    /**
     * Opens the ADB connection to [host]:[port] and completes the TLS handshake.
     *
     * @return true when the link is ready; failures are also published through [state].
     */
    suspend fun connect(host: String, port: Int): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            // The manager refuses to connect twice and returns false in that case, which we
            // would misread as a rejected key. Start from a clean socket every time.
            if (runCatching { manager.isConnected }.getOrDefault(false)) {
                runCatching { manager.disconnect() }
            }
            _state.value = AdbConnectionState.Connecting
            emit("TCP     connecting to $host:$port")
            try {
                if (manager.connect(host, port)) {
                    _state.value = AdbConnectionState.Connected
                    emit("TCP     link ready")
                    startWatchdog()
                    true
                } else {
                    // `setThrowOnUnauthorised(false)`: a false return means the daemon refused
                    // the key, which on a paired device should not happen.
                    fail(AdbFailure.Unauthorized())
                    false
                }
            } catch (e: AdbPairingRequiredException) {
                fail(AdbFailure.PairingRequired())
                false
            } catch (e: AdbAuthenticationFailedException) {
                fail(AdbFailure.Unauthorized())
                false
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                emit("TCP     no answer from $host:$port")
                fail(AdbFailure.Timeout("The Wi-Fi handshake timed out"))
                false
            } catch (e: ConnectException) {
                // Nothing is listening there: almost always the pairing port, or a port left over
                // from a previous wireless-debugging session.
                emit("TCP     $host:$port refused the connection")
                fail(AdbFailure.Disconnected(e))
                false
            } catch (e: IOException) {
                fail(AdbFailure.Disconnected(e))
                false
            } catch (e: Throwable) {
                fail(AdbFailure.Protocol(e.message ?: e.javaClass.simpleName))
                false
            }
        }
    }

    /**
     * Publishes [AdbConnectionState.Disconnected] when the socket dies.
     *
     * Without this the terminal would keep showing "connected" after the target leaves the
     * network, because the library only flips its own flag.
     */
    private fun startWatchdog() {
        watchdog?.cancel()
        watchdog = scope.launch {
            while (isActive) {
                delay(WATCHDOG_INTERVAL_MS)
                val alive = runCatching { manager.isConnected }.getOrDefault(false)
                if (!alive) {
                    if (_state.value is AdbConnectionState.Connected) {
                        _state.value = AdbConnectionState.Disconnected
                        emit("TCP     link lost")
                    }
                    return@launch
                }
            }
        }
    }

    private fun fail(failure: AdbFailure) {
        _state.value = AdbConnectionState.Failed(failure)
        emit("ERROR   ${failure.message}")
        runCatching { manager.disconnect() }
    }

    override fun disconnect() {
        watchdog?.cancel()
        watchdog = null
        runCatching { manager.disconnect() }
        _state.value = AdbConnectionState.Idle
        emit("TCP     disconnected")
    }

    // ------------------------------------------------------------------- stream

    override suspend fun openStream(destination: String): ShellStream =
        withContext(Dispatchers.IO) {
            WifiShellStream(manager.openStream(destination))
        }

    override suspend fun execShell(command: String, timeoutMs: Long): String =
        withContext(Dispatchers.IO) {
            // Go through the polling wrapper: libadb's read blocks forever, and a command that
            // never closes its stream would hang the caller (the save dialog, for instance).
            val stream = WifiShellStream(manager.openStream("shell:$command"))
            val output = StringBuilder()
            val deadline = System.currentTimeMillis() + timeoutMs
            try {
                while (true) {
                    val remaining = deadline - System.currentTimeMillis()
                    if (remaining <= 0) break
                    when (val read = stream.read(minOf(POLL_READ_MS, remaining))) {
                        is StreamRead.Data ->
                            output.append(String(read.bytes, 0, read.bytes.size, Charsets.UTF_8))

                        StreamRead.Timeout -> continue
                        StreamRead.Closed -> break
                    }
                }
            } finally {
                stream.close()
            }
            output.toString()
        }

    // ---------------------------------------------------------------- discovery

    /**
     * Looks for every advertised service at once.
     *
     * `_adb-tls-connect._tcp` is the port to connect to; `_adb-tls-pairing._tcp` only exists while
     * the "Pair device with pairing code" dialog is open on the target; `_adb._tcp` is the plain
     * TCP port of Android 10 and lower. mDNS is best effort — some networks drop multicast — so
     * every field stays editable by hand.
     */
    suspend fun discover(timeoutMs: Long = DISCOVERY_TIMEOUT_MS): WifiDiscovery = coroutineScope {
        val connect = async { discoverConnect(timeoutMs) }
        val pairing = async { nsd.find(AdbNsdDiscovery.SERVICE_TYPE_TLS_PAIRING, timeoutMs) }
        val discovery = WifiDiscovery(connect = connect.await(), pairing = pairing.await())
        emit(
            "MDNS    connect=${discovery.connect ?: "—"} pairing=${discovery.pairing ?: "—"}",
        )
        discovery
    }

    /**
     * The endpoint to open the session on.
     *
     * Wireless debugging advertises a TLS port that changes every time it is toggled, so the port
     * can never be typed once and reused. Both service types are queried in parallel and the TLS
     * one wins, because a daemon that offers TLS refuses the plain handshake on that socket.
     */
    suspend fun discoverConnect(timeoutMs: Long = DISCOVERY_TIMEOUT_MS): WifiEndpoint? =
        coroutineScope {
            val tls = async { nsd.find(AdbNsdDiscovery.SERVICE_TYPE_TLS_CONNECT, timeoutMs) }
            val legacy = async { nsd.find(AdbNsdDiscovery.SERVICE_TYPE_LEGACY_ADB, timeoutMs) }
            tls.await() ?: legacy.await()
        }

    /** The pairing endpoint, available only while the pairing dialog is open on the target. */
    suspend fun discoverPairing(timeoutMs: Long = DISCOVERY_TIMEOUT_MS): WifiEndpoint? =
        nsd.find(AdbNsdDiscovery.SERVICE_TYPE_TLS_PAIRING, timeoutMs)

    private fun emit(line: String) {
        _events.tryEmit(line)
    }

    private companion object {
        const val CONNECT_TIMEOUT_SECONDS = 20L
        const val DISCOVERY_TIMEOUT_MS = 6_000L
        const val POLL_MS = 8L
        const val POLL_READ_MS = 500L
        const val WATCHDOG_INTERVAL_MS = 2_000L

        /** API 27: protocol version 0x01000000 (checksums) and 256 KB payloads. */
        const val LEGACY_PROTOCOL_API = 27
    }

    /**
     * Adapts libadb's blocking stream to [ShellStream].
     *
     * `read` on that stream waits forever, which would make cancellation unreliable when the
     * device goes silent, so the wrapper polls `available()` and honours the timeout itself.
     */
    private class WifiShellStream(private val stream: LibAdbStream) : ShellStream {

        private val buffer = ByteArray(64 * 1024)

        override fun read(timeoutMs: Long): StreamRead {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (true) {
                val available = try {
                    stream.available()
                } catch (_: IOException) {
                    return StreamRead.Closed
                }
                if (available > 0) {
                    val size = minOf(available, buffer.size)
                    val read = try {
                        stream.read(buffer, 0, size)
                    } catch (_: IOException) {
                        return StreamRead.Closed
                    }
                    return if (read <= 0) {
                        StreamRead.Closed
                    } else {
                        StreamRead.Data(buffer.copyOf(read))
                    }
                }
                if (stream.isClosed) return StreamRead.Closed
                if (System.currentTimeMillis() >= deadline) return StreamRead.Timeout
                try {
                    Thread.sleep(POLL_MS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return StreamRead.Closed
                }
            }
        }

        override fun close() {
            runCatching { stream.close() }
        }
    }
}
