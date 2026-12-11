package com.logbridge.log

/** Lifecycle of the logcat capture, independent of the ADB link state. */
sealed interface CaptureState {
    data object Idle : CaptureState
    data object Starting : CaptureState
    data object Running : CaptureState
    data object Paused : CaptureState
    data object Stopped : CaptureState
    data class Failed(val message: String) : CaptureState

    val isActive: Boolean
        get() = this is Starting || this is Running || this is Paused
}

/** Counters shown in the terminal status bar. */
data class CaptureStats(
    /** Every line received from the device, including lines dropped by the filters. */
    val receivedLines: Long = 0,
    /** Lines currently held in the terminal (capped at 20 000). */
    val bufferedLines: Int = 0,
    /** Lines pushed out of the ring buffer. */
    val droppedLines: Long = 0,
    /** Lines that arrived while the terminal was paused and were not displayed. */
    val skippedLines: Long = 0,
    val bytes: Long = 0,
    val linesPerSecond: Int = 0,
)
