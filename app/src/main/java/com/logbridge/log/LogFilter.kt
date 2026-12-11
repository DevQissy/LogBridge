package com.logbridge.log

/** Active filters of the terminal. An empty filter matches everything. */
data class LogFilter(
    val minLevel: LogLevel = LogLevel.VERBOSE,
    val tag: String = "",
    val query: String = "",
    val packageName: String = "",
    val pids: Set<Int> = emptySet(),
    val crashesOnly: Boolean = false,
) {
    /** True when nothing is filtered out, so the terminal can skip the predicate pass. */
    val isIdentity: Boolean
        get() = minLevel == LogLevel.VERBOSE &&
            tag.isEmpty() &&
            query.isEmpty() &&
            packageName.isEmpty() &&
            pids.isEmpty() &&
            !crashesOnly

    fun matches(entry: LogEntry): Boolean {
        if (entry.level.priority < minLevel.priority) return false
        if (crashesOnly && !entry.isCrash) return false
        // A package filter is translated to PIDs. Until one is found nothing can match, which is
        // the honest answer for "show me only this app" — the panel explains the empty state.
        if (packageName.isNotEmpty() && (pids.isEmpty() || entry.pid !in pids)) return false
        if (tag.isNotEmpty() && !entry.tag.contains(tag, ignoreCase = true)) return false
        if (query.isNotEmpty() && !entry.message.contains(query, ignoreCase = true)) return false
        return true
    }
}
