package com.logbridge.log

import java.util.concurrent.atomic.AtomicLong

/** Where a terminal line came from. */
enum class EntryKind {
    /** A real `logcat -v threadtime` line, the only kind that filters apply to. */
    LOGCAT,

    /** A message produced by LogBridge itself (start, stop, errors). */
    SYSTEM,
}

/**
 * One line of `logcat -v threadtime`.
 *
 * [raw] is the untouched line and is what the terminal renders, so the output stays byte for
 * byte what Android produced. The parsed fields exist only for filtering and colouring.
 */
data class LogEntry(
    val id: Long,
    val time: String,
    val pid: Int,
    val tid: Int,
    val level: LogLevel,
    val tag: String,
    val message: String,
    val raw: String,
    /** True for a crash headline and for the stack trace lines that follow it. */
    val isCrash: Boolean = false,
    val kind: EntryKind = EntryKind.LOGCAT,
) {
    companion object {
        private val ids = AtomicLong(0L)

        /** Monotonic across capture restarts, so list keys stay unique. */
        fun nextId(): Long = ids.incrementAndGet()
    }
}
