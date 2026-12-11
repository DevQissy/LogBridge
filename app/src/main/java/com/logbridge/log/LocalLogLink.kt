package com.logbridge.log

import com.logbridge.adb.AdbConnectionState
import com.logbridge.adb.AdbLink
import com.logbridge.adb.ShellStream
import com.logbridge.adb.StreamRead
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

/**
 * `logcat` on **this** phone, with no ADB and no cable.
 *
 * The terminal, the filters, the save dialog and the parser are written against [AdbLink], so
 * "read the logs of the phone in your hand" is the same pipeline with a different transport: a
 * local shell instead of `shell:` over USB or TLS.
 *
 * The link always reports [AdbConnectionState.Connected] because there is no handshake to fail —
 * spawning `logcat` is the only thing that can go wrong, and that surfaces as a capture error.
 *
 * ## What an app is allowed to see
 *
 * Since Android 4.1 `READ_LOGS` is `signature|privileged|development`, so a normal install gets
 * no system-wide buffer: logd only hands over the entries written by this app's own UID. The
 * manifest declares the permission anyway — a `development` level permission can be granted by
 * hand with `adb shell pm grant`, and then the whole buffer opens up. The UI checks it and shows
 * the exact command, so the difference is never a mystery.
 */
class LocalLogLink : AdbLink {

    private val _state = MutableStateFlow<AdbConnectionState>(AdbConnectionState.Connected)
    override val state: StateFlow<AdbConnectionState> = _state.asStateFlow()

    override val isConnected: Boolean
        get() = true

    override suspend fun openStream(destination: String): ShellStream =
        withContext(Dispatchers.IO) {
            val command = destination.removePrefix(SHELL_PREFIX).trim()
            // stderr is merged so a refused command still reaches the parser as text instead of
            // leaving the terminal silently empty.
            val process = ProcessBuilder(SHELL, "-c", command)
                .redirectErrorStream(true)
                .start()
            ProcessShellStream(process)
        }

    override suspend fun execShell(command: String, timeoutMs: Long): String =
        withContext(Dispatchers.IO) {
            val stream = openStream(SHELL_PREFIX + command)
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

    override fun disconnect() {
        // Nothing to close: every stream belongs to the caller that opened it and LogSession
        // closes its own when the capture stops.
    }

    /**
     * Adapts a child process' stdout to [ShellStream].
     *
     * `read` on a pipe blocks, and a `logcat` that goes quiet would then pin the capture loop
     * forever, so the timeout is honoured by polling `available()` instead.
     */
    private class ProcessShellStream(private val process: Process) : ShellStream {

        private val input: InputStream = process.inputStream
        private val buffer = ByteArray(64 * 1024)

        override fun read(timeoutMs: Long): StreamRead {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (true) {
                val available = try {
                    input.available()
                } catch (_: IOException) {
                    return StreamRead.Closed
                }
                if (available > 0) {
                    val read = try {
                        input.read(buffer, 0, minOf(available, buffer.size))
                    } catch (_: IOException) {
                        return StreamRead.Closed
                    }
                    return if (read <= 0) {
                        StreamRead.Closed
                    } else {
                        StreamRead.Data(buffer.copyOf(read))
                    }
                }
                // `logcat` was killed or exited: no more data is coming, even if the buffer was
                // momentarily empty.
                if (!process.isAlive) return StreamRead.Closed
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
            runCatching { process.destroy() }
            // `logcat` ignores SIGTERM in some ROMs; a short grace period then a hard kill keeps
            // a stopped capture from leaving a zombie reader behind.
            runCatching { process.waitFor(CLOSE_GRACE_MS, TimeUnit.MILLISECONDS) }
            runCatching { if (process.isAlive) process.destroyForcibly() }
            runCatching { input.close() }
        }
    }

    private companion object {
        const val SHELL = "/system/bin/sh"
        const val SHELL_PREFIX = "shell:"
        const val POLL_MS = 8L
        const val POLL_READ_MS = 500L
        const val CLOSE_GRACE_MS = 250L
    }
}
