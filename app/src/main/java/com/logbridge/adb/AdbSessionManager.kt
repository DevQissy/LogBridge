package com.logbridge.adb

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns the single active USB [AdbConnection].
 *
 * Lives in the application container so the connection can outlive a screen (and, in later
 * phases, be driven by the capture foreground service).
 */
class AdbSessionManager(private val keyManager: AdbKeyManager) : AdbLink {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow<AdbConnectionState>(AdbConnectionState.Idle)
    override val state: StateFlow<AdbConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<AdbEvent>(
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Protocol events (log line + optional handshake milestone), shown in the terminal log. */
    val events: SharedFlow<AdbEvent> = _events.asSharedFlow()

    private var connection: AdbConnection? = null
    private var stateJob: Job? = null

    /**
     * Opens [transport] and performs the ADB handshake.
     *
     * Blocking; runs on [Dispatchers.IO]. Throws [AdbFailure] on failure, and [state] reflects
     * the failure at the same time.
     */
    suspend fun connect(transport: AdbTransport) = withContext(Dispatchers.IO) {
        disconnect()
        _state.value = AdbConnectionState.Connecting

        val crypto = AdbCrypto(keyManager.getOrCreateKeyPair())
        val newConnection = AdbConnection(
            transport = transport,
            crypto = crypto,
            logger = { event -> _events.tryEmit(event) },
        )
        connection = newConnection
        stateJob = scope.launch {
            newConnection.state.collect { _state.value = it }
        }
        newConnection.connect()
    }

    /** Closes the connection and resets the state to [AdbConnectionState.Idle]. */
    override fun disconnect() {
        stateJob?.cancel()
        stateJob = null
        connection?.close()
        connection = null
        _state.value = AdbConnectionState.Idle
    }

    override val isConnected: Boolean
        get() = connection?.isConnected == true

    /** Runs a shell command on the target device and returns its output. */
    override suspend fun execShell(
        command: String,
        timeoutMs: Long,
    ): String = withContext(Dispatchers.IO) {
        val active = connection ?: throw AdbFailure.Disconnected()
        active.execShell(command, timeoutMs)
    }

    /** Opens a service stream on the target device. */
    override suspend fun openStream(destination: String): ShellStream = withContext(Dispatchers.IO) {
        val active = connection ?: throw AdbFailure.Disconnected()
        active.open(destination)
    }
}
