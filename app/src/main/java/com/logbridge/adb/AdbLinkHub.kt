package com.logbridge.adb

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Which wire is carrying the log right now. */
enum class LinkKind {
    /** The target phone over the USB cable. */
    USB,

    /** The target phone over wireless debugging. */
    WIFI,

    /** No wire at all: this phone's own `logcat`, spawned locally. */
    LOCAL,
}

/**
 * Picks the link the rest of the app talks to.
 *
 * Both transports stay connected independently (USB can remain plugged in while Wi-Fi is used),
 * so something has to decide which one feeds the log. The rule is deliberately simple and
 * predictable: the link that most recently became [AdbConnectionState.Connected] is the active
 * one, and if it drops the app falls back to the other link when that one is still alive.
 */
class AdbLinkHub(
    val usb: AdbSessionManager,
    val wifi: AdbLink,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : AdbLink {

    private val _active = MutableStateFlow(LinkKind.USB)

    /** The link currently feeding the terminal. */
    val active: StateFlow<LinkKind> = _active.asStateFlow()

    private val _state = MutableStateFlow<AdbConnectionState>(AdbConnectionState.Idle)
    override val state: StateFlow<AdbConnectionState> = _state.asStateFlow()

    init {
        scope.launch { usb.state.collect { onLinkState(LinkKind.USB, it) } }
        scope.launch { wifi.state.collect { onLinkState(LinkKind.WIFI, it) } }
    }

    private fun onLinkState(kind: LinkKind, state: AdbConnectionState) {
        val other = if (kind == LinkKind.USB) wifi else usb

        if (state is AdbConnectionState.Connected && _active.value != kind) {
            // Whoever just came up wins: the user asked for that one a moment ago.
            _active.value = kind
            _state.value = state
            return
        }
        if (_active.value != kind) return

        _state.value = state

        // A link that dies — or that the user closed on purpose — hands the terminal back to the
        // other one, if it is still up.
        val lost = state is AdbConnectionState.Disconnected ||
            state is AdbConnectionState.Failed ||
            state is AdbConnectionState.Idle
        if (lost && other.isConnected) {
            _active.value = if (kind == LinkKind.USB) LinkKind.WIFI else LinkKind.USB
            _state.value = other.state.value
        }
    }

    private fun current(): AdbLink = if (_active.value == LinkKind.WIFI) wifi else usb

    override val isConnected: Boolean
        get() = current().isConnected

    override suspend fun openStream(destination: String): ShellStream =
        current().openStream(destination)

    override suspend fun execShell(command: String, timeoutMs: Long): String =
        current().execShell(command, timeoutMs)

    override fun disconnect() = current().disconnect()
}
