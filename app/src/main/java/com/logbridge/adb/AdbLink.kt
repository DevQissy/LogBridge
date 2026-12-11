package com.logbridge.adb

import kotlinx.coroutines.flow.StateFlow

/**
 * A readable service stream, independent of the transport that carries it.
 *
 * USB streams come from our own ADB engine ([AdbStream]); Wi-Fi streams come from the libadb
 * connection manager, whose `AdbStream` has a completely different shape. Both are wrapped behind
 * this interface so the log pipeline does not care which one is live.
 */
interface ShellStream {

    /**
     * Returns the next chunk of data, waiting at most [timeoutMs].
     *
     * Must not block indefinitely: the capture loop relies on [StreamRead.Timeout] to notice
     * cancellation.
     */
    fun read(timeoutMs: Long): StreamRead

    /** Closes the service; safe to call more than once. */
    fun close()
}

/**
 * One ADB link, whatever carries it: a USB cable or the Wi-Fi debugging socket.
 *
 * Everything above this interface (the log session, the terminal, the save dialog) is transport
 * agnostic; [AdbLinkHub] decides which link is currently live.
 */
interface AdbLink {

    /** Lifecycle of this link, observed by the terminal to start and stop the capture. */
    val state: StateFlow<AdbConnectionState>

    /** True only while the ADB handshake is complete and the link is usable. */
    val isConnected: Boolean

    /** Opens a service on the target device (`shell:…`, `logcat`, …). */
    suspend fun openStream(destination: String): ShellStream

    /** Runs a shell command and returns everything it printed. */
    suspend fun execShell(
        command: String,
        timeoutMs: Long = AdbConnection.DEFAULT_SHELL_TIMEOUT_MS,
    ): String

    /** Closes this link. */
    fun disconnect()
}
