package com.logbridge.log

/**
 * Turns a raw byte stream from `logcat -b all -v threadtime` into [LogEntry] items.
 *
 * Chunks arrive at arbitrary offsets, so bytes are buffered until a newline is seen and only
 * then decoded as UTF-8 — otherwise a multi-byte character split across two chunks would be
 * corrupted. Lines that do not match the `threadtime` layout (stack traces, `--------- beginning
 * of main`) are kept as continuation lines that inherit the previous level, tag and pid, so a
 * filter on `com.example.app` still shows its stack traces.
 */
class LogcatParser {

    private var buffer = ByteArray(INITIAL_BUFFER)
    private var end = 0

    private var lastLevel = LogLevel.VERBOSE
    private var lastTag = ""
    private var lastPid = 0
    private var lastTid = 0

    /** True while the lines being read belong to a crash report. */
    private var inCrashBlock = false

    /** PID that owns the crash report, so an interleaved process ends the block. */
    private var crashPid = -1

    fun feed(chunk: ByteArray, offset: Int, length: Int, sink: (LogEntry) -> Unit) {
        append(chunk, offset, length)

        var lineStart = 0
        var index = 0
        while (index < end) {
            if (buffer[index] == NEW_LINE) {
                var lineEnd = index
                if (lineEnd > lineStart && buffer[lineEnd - 1] == CARRIAGE_RETURN) {
                    lineEnd--
                }
                if (lineEnd > lineStart) {
                    sink(parse(String(buffer, lineStart, lineEnd - lineStart, Charsets.UTF_8)))
                }
                lineStart = index + 1
            }
            index++
        }

        if (lineStart > 0) {
            val remaining = end - lineStart
            if (remaining > 0) {
                System.arraycopy(buffer, lineStart, buffer, 0, remaining)
            }
            end = remaining
        }

        // A line without a newline that outgrows the buffer: emit it rather than grow forever.
        if (end >= MAX_LINE_BYTES) {
            sink(parse(String(buffer, 0, end, Charsets.UTF_8)))
            end = 0
        }
    }

    /** Emits whatever is still buffered (used when the stream closes). */
    fun flush(sink: (LogEntry) -> Unit) {
        if (end > 0) {
            sink(parse(String(buffer, 0, end, Charsets.UTF_8)))
            end = 0
        }
    }

    private fun append(chunk: ByteArray, offset: Int, length: Int) {
        if (end + length > buffer.size) {
            var newSize = buffer.size
            while (newSize < end + length) newSize *= 2
            buffer = buffer.copyOf(newSize)
        }
        System.arraycopy(chunk, offset, buffer, end, length)
        end += length
    }

    private fun parse(line: String): LogEntry {
        val match = THREADTIME.find(line)
        if (match != null) {
            val level = LogLevel.fromChar(match.groupValues[5][0])
            val tag = match.groupValues[6].trim()
            val message = match.groupValues[7]
            val pid = match.groupValues[3].toIntOrNull() ?: lastPid
            val tid = match.groupValues[4].toIntOrNull() ?: lastTid

            lastLevel = level
            lastTag = tag
            lastPid = pid
            lastTid = tid

            val headline = isCrashHeadline(tag, message)
            // A stack trace keeps the same pid as its headline; any other process ends the block,
            // because logcat interleaves buffers from every process in the system.
            val crash = when {
                headline -> {
                    crashPid = pid
                    inCrashBlock = true
                    true
                }

                inCrashBlock && pid == crashPid -> true

                else -> {
                    inCrashBlock = false
                    false
                }
            }

            return LogEntry(
                id = LogEntry.nextId(),
                time = "${match.groupValues[1]} ${match.groupValues[2]}",
                pid = pid,
                tid = tid,
                level = level,
                tag = tag,
                message = message,
                raw = line,
                isCrash = crash,
            )
        }

        return LogEntry(
            id = LogEntry.nextId(),
            time = "",
            pid = lastPid,
            tid = lastTid,
            level = lastLevel,
            tag = lastTag,
            message = line,
            raw = line,
            isCrash = inCrashBlock,
        )
    }

    /** The three crash shapes the "crashes only" filter looks for. */
    private fun isCrashHeadline(tag: String, message: String): Boolean =
        message.contains("FATAL EXCEPTION") ||
            message.contains("ANR in ") ||
            message.contains("Fatal signal") ||
            message.startsWith("*** *** ***") ||
            (tag == "DEBUG" && message.contains("*** ***"))

    private companion object {
        const val INITIAL_BUFFER = 64 * 1024
        const val MAX_LINE_BYTES = 256 * 1024
        const val NEW_LINE: Byte = '\n'.code.toByte()
        const val CARRIAGE_RETURN: Byte = '\r'.code.toByte()

        /**
         * `MM-DD HH:MM:SS.mmm  PID  TID L TAG: message`
         *
         * The tag is matched lazily up to the first colon, which is how logcat separates the
         * (padded) tag from the message.
         */
        val THREADTIME = Regex(
            "^\\s*(\\d{2}-\\d{2})\\s+(\\d{2}:\\d{2}:\\d{2}\\.\\d{3})\\s+(\\d+)\\s+(\\d+)\\s+" +
                "([VDIWEFA])\\s(.*?):\\s?(.*)$",
        )
    }
}
