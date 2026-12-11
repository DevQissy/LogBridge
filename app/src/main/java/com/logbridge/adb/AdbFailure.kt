package com.logbridge.adb

import java.io.IOException

/** Typed failures so the UI can show a precise, actionable message. */
sealed class AdbFailure(message: String, cause: Throwable? = null) : IOException(message, cause) {

    /** The user declined the "Allow USB debugging" dialog, or the key was rejected. */
    class Unauthorized : AdbFailure("ADB authorization was refused by the target device")

    /** The USB permission request was denied. */
    class PermissionDenied : AdbFailure("USB permission was not granted")

    /** The cable was unplugged or the socket dropped. */
    class Disconnected(cause: Throwable? = null) :
        AdbFailure("The connection to the target device was lost", cause)

    /** The peer sent something that violates the protocol. */
    class Protocol(message: String) : AdbFailure(message)

    /** No answer within the allotted time. */
    class Timeout(message: String) : AdbFailure(message)

    /** `adbd` closed the stream we tried to open. */
    class StreamRejected(destination: String) :
        AdbFailure("The device rejected the service '$destination'")

    /** The attached USB device does not expose the ADB interface. */
    class NoAdbInterface : AdbFailure("The USB device has no ADB interface")

    /**
     * The target refused the TLS handshake because this host key was never paired with it.
     *
     * Only reachable over Wi-Fi: on Android 11+ the daemon only trusts keys exchanged through the
     * "Pair device with pairing code" flow.
     */
    class PairingRequired : AdbFailure("This device must be paired before it can be used over Wi-Fi")
}

/** Lifecycle of a single ADB connection, surfaced to the UI. */
sealed interface AdbConnectionState {

    /** Nothing connected yet. */
    data object Idle : AdbConnectionState

    /** Transport is open, waiting for the CNXN reply. */
    data object Connecting : AdbConnectionState

    /** AUTH was answered with our public key; the target is showing the confirmation dialog. */
    data object WaitingForAuthorization : AdbConnectionState

    /** CNXN received: the link is live. */
    data object Connected : AdbConnectionState

    /** The link ended without an explicit disconnect. */
    data object Disconnected : AdbConnectionState

    /** The link ended because of [failure]. */
    data class Failed(val failure: AdbFailure) : AdbConnectionState
}
