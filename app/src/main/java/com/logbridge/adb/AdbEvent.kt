package com.logbridge.adb

/**
 * Ordered milestones of an ADB handshake, reported as they actually happen.
 *
 * The diagnostics screen renders this list, so it reflects the real protocol run instead of a
 * guessed checklist.
 */
enum class HandshakeStep {
    /** Transport opened, CNXN about to be written. */
    CONNECT,

    /** `CNXN` (version + maxdata + `host::`) written to the device. */
    CNXN_SENT,

    /** First `AUTH` challenge answered with an RSA signature of the token. */
    AUTH_SIGNATURE,

    /** Second `AUTH` challenge answered with the public key; the device now shows its dialog. */
    AUTH_PUBLIC_KEY,

    /** `CNXN` received from `adbd`: the link is live. */
    CNXN_RECEIVED,

    /** Handshake finished and the connection is usable. */
    READY,

    /** A service (`shell:…`) was opened successfully. */
    SERVICE_OPENED,
}

/** A protocol log line, optionally tied to a [HandshakeStep]. */
data class AdbEvent(
    val line: String,
    val step: HandshakeStep? = null,
)
