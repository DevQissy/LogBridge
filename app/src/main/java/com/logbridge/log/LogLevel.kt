package com.logbridge.log

/** Android log priorities, matching the `threadtime` level letter. */
enum class LogLevel(val letter: Char, val priority: Int) {
    VERBOSE('V', 2),
    DEBUG('D', 3),
    INFO('I', 4),
    WARN('W', 5),
    ERROR('E', 6),
    FATAL('F', 7),
    ASSERT('A', 7),
    ;

    companion object {
        fun fromChar(letter: Char): LogLevel =
            entries.firstOrNull { it.letter == letter } ?: VERBOSE
    }
}
