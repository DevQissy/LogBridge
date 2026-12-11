package com.logbridge.log

import com.logbridge.adb.AdbLink
import com.logbridge.adb.ShellStream
import com.logbridge.adb.StreamRead
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * The live log terminal: owns the `logcat` stream, the line buffer and the filters.
 *
 * Application scoped on purpose. The capture must survive the activity being recreated (rotation,
 * going to the background behind [com.logbridge.service.CaptureService]), so nothing here depends
 * on a `ViewModel` or a `Context`.
 *
 * Threading: [captureLoop] runs on [Dispatchers.IO] and is the only writer of [raw]; the UI thread
 * only reads through the published [entries] snapshot. All buffer mutation is guarded by [lock].
 */
class LogSession(
    private val session: AdbLink,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {

    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())

    /** Terminal lines, oldest first. Capped at [MAX_ENTRIES]. */
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    private val _state = MutableStateFlow<CaptureState>(CaptureState.Idle)
    val state: StateFlow<CaptureState> = _state.asStateFlow()

    private val _stats = MutableStateFlow(CaptureStats())
    val stats: StateFlow<CaptureStats> = _stats.asStateFlow()

    private val _filter = MutableStateFlow(LogFilter())
    val filter: StateFlow<LogFilter> = _filter.asStateFlow()


    private val lock = Any()

    /** Everything received, before filtering. Re-filtering rebuilds [visible] from this. */
    private val raw = ArrayDeque<LogEntry>(MAX_ENTRIES)

    /** What the terminal shows. */
    private val visible = ArrayList<LogEntry>()

    private var captureJob: Job? = null

    /**
     * Identifies the current capture run.
     *
     * Switching transports stops the old loop and starts a new one immediately; without this
     * token the dying loop's `finally` could publish [CaptureState.Stopped] *after* the new loop
     * already reported [CaptureState.Running], leaving the bar stuck on "stopped".
     */
    private val runId = AtomicInteger(0)
    private var pidJob: Job? = null
    private var rateJob: Job? = null

    private val received = AtomicLong()
    private val dropped = AtomicLong()
    private val skipped = AtomicLong()
    private val bytes = AtomicLong()

    private var rateMark = System.currentTimeMillis()
    private var rateLines = 0L

    // ---------------------------------------------------------------- capture

    /** Starts capturing every logcat buffer. No-op when already running. */
    fun start() {
        if (captureJob?.isActive == true) return
        if (!session.isConnected) {
            _state.value = CaptureState.Failed(NOT_CONNECTED)
            return
        }
        val run = runId.incrementAndGet()
        captureJob = scope.launch(Dispatchers.IO) { captureLoop(run) }
        startRateTicker()
        // The PID resolver is cancelled by stop(); a package filter must keep working across
        // a stop/start cycle without the user touching the filter again.
        val packageName = _filter.value.packageName
        if (packageName.isNotBlank()) startPidResolver(packageName)
    }

    /** Starts only when nothing is running, so a reconnection does not restart a manual stop. */
    fun startIfNeeded() {
        val current = _state.value
        if (current is CaptureState.Running || current is CaptureState.Starting) return
        start()
    }

    /**
     * Stops the capture.
     *
     * @param reason when given, the terminal reports this failure instead of a plain stop.
     */
    fun stop(reason: String? = null) {
        // Invalidate the running loop first: its finally block must not overwrite the state
        // this method is about to publish.
        runId.incrementAndGet()
        val wasActive = captureJob?.isActive == true
        if (reason != null) {
            _state.value = CaptureState.Failed(reason)
        } else if (wasActive || _state.value is CaptureState.Starting) {
            _state.value = CaptureState.Stopped
        }
        captureJob?.cancel()
        captureJob = null
        pidJob?.cancel()
        pidJob = null
        rateJob?.cancel()
        rateJob = null
        _stats.update { it.copy(linesPerSecond = 0) }
    }

    fun pause() {
        if (_state.value is CaptureState.Running) {
            _state.value = CaptureState.Paused
            appendSystem("paused")
        }
    }

    fun resume() {
        if (_state.value is CaptureState.Paused) {
            _state.value = CaptureState.Running
            // Lines that arrived while paused were buffered but not shown; catch up now, and
            // clear the counter so the note cannot report a stale number on the next pause.
            rebuildVisible()
            skipped.set(0)
            publishStats()
            appendSystem("resumed")
        }
    }

    /** Empties the terminal but keeps capturing. */
    fun clear() {
        synchronized(lock) {
            raw.clear()
            visible.clear()
            _entries.value = emptyList()
        }
        received.set(0)
        dropped.set(0)
        skipped.set(0)
        bytes.set(0)
        rateLines = 0
        rateMark = System.currentTimeMillis()
        publishStats()
    }

    /**
     * Adds one of LogBridge's own notes to the terminal.
     *
     * Used for one-off explanations that belong next to the log lines — the local capture's
     * permission caveat, for instance — without teaching [LogSession] about log sources.
     */
    fun note(text: String) = appendSystem(text)

    /**
     * Copy of the unfiltered buffer, oldest first.
     *
     * Saving must never be shaped by what the user happens to be filtering on, so this returns
     * every line the device sent, not [entries].
     */
    fun saveSnapshot(): List<LogEntry> = synchronized(lock) { ArrayList(raw) }

    /** Number of lines [saveSnapshot] would return. */
    val savableLineCount: Int
        get() = synchronized(lock) { raw.size }

    private suspend fun captureLoop(run: Int) {
        _state.value = CaptureState.Starting
        appendSystem("$ logcat -b all -v threadtime")

        var stream: ShellStream? = null
        var failure: String? = null
        try {
            val logcat = session.openStream(LOGCAT_COMMAND)
            stream = logcat
            _state.value = CaptureState.Running
            appendSystem("streaming all buffers")

            val parser = LogcatParser()
            val batch = ArrayList<LogEntry>(BATCH_SIZE)
            var lastFlush = System.currentTimeMillis()

            while (currentCoroutineContext().isActive) {
                when (val read = logcat.read(READ_TIMEOUT_MS)) {
                    is StreamRead.Data -> {
                        bytes.addAndGet(read.bytes.size.toLong())
                        parser.feed(read.bytes, 0, read.bytes.size) { entry -> batch.add(entry) }
                    }

                    StreamRead.Timeout -> Unit

                    StreamRead.Closed -> {
                        parser.flush { entry -> batch.add(entry) }
                        flush(batch)
                        break
                    }
                }

                val now = System.currentTimeMillis()
                if (batch.isNotEmpty() &&
                    (batch.size >= BATCH_SIZE || now - lastFlush >= FLUSH_INTERVAL_MS)
                ) {
                    flush(batch)
                    lastFlush = now
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            failure = e.message ?: e.javaClass.simpleName
        } finally {
            runCatching { stream?.close() }
            // Only the newest run may publish a final state; an older, cancelled loop must not.
            if (runId.get() == run) {
                when {
                    failure != null -> _state.value = CaptureState.Failed(failure)
                    _state.value is CaptureState.Running || _state.value is CaptureState.Paused ->
                        _state.value = CaptureState.Stopped
                    else -> Unit
                }
            }
        }
    }

    private fun flush(batch: MutableList<LogEntry>) {
        if (batch.isEmpty()) return
        ingest(batch)
        batch.clear()
    }

    /**
     * Adds [batch] to the buffers.
     *
     * @param force bypasses the pause gate and the filters; used for LogBridge's own messages and
     *   for shell output, which are direct answers to something the user did.
     */
    private fun ingest(batch: List<LogEntry>, force: Boolean = false) {
        // Only device lines count as "received"; LogBridge's own lines would inflate the rate.
        val deviceLines = batch.count { it.kind == EntryKind.LOGCAT }
        if (deviceLines > 0) received.addAndGet(deviceLines.toLong())

        if (!force && _state.value is CaptureState.Paused && deviceLines > 0) {
            skipped.addAndGet(deviceLines.toLong())
        }

        val paused = !force && _state.value is CaptureState.Paused
        val filter = _filter.value
        val accepted = ArrayList<LogEntry>(batch.size)
        synchronized(lock) {
            for (entry in batch) {
                // Even while paused the line is kept, so a saved file never has a gap; only the
                // visible list is frozen.
                raw.addLast(entry)
                if (raw.size > MAX_ENTRIES) {
                    raw.removeFirst()
                    dropped.incrementAndGet()
                }
                if (!paused && (force || matches(filter, entry))) accepted.add(entry)
            }
            if (accepted.isNotEmpty()) {
                visible.addAll(accepted)
                val overflow = visible.size - MAX_ENTRIES
                if (overflow > 0) visible.subList(0, overflow).clear()
                _entries.value = ArrayList(visible)
            }
        }
        publishStats()
    }

    // ----------------------------------------------------------------- filters

    /**
     * Applies [filter] to new lines and re-applies it to the last [MAX_ENTRIES] lines, so a filter
     * change is visible immediately instead of only for lines that arrive afterwards.
     */
    fun setFilter(filter: LogFilter) {
        _filter.value = filter
        rebuildVisible()
        if (filter.packageName.isNotBlank()) startPidResolver(filter.packageName) else stopPidResolver()
    }

    private fun rebuildVisible() {
        val filter = _filter.value
        synchronized(lock) {
            visible.clear()
            for (entry in raw) {
                if (matches(filter, entry)) visible.add(entry)
            }
            val overflow = visible.size - MAX_ENTRIES
            if (overflow > 0) visible.subList(0, overflow).clear()
            _entries.value = ArrayList(visible)
        }
        publishStats()
    }

    /** LogBridge's own lines and shell output ignore the filters. */
    private fun matches(filter: LogFilter, entry: LogEntry): Boolean =
        entry.kind != EntryKind.LOGCAT || filter.matches(entry)

    /**
     * Keeps the PID set of a package filter up to date: an app restarts, so its PID changes while
     * the terminal is open.
     */
    private fun startPidResolver(packageName: String) {
        if (!isValidPackageName(packageName)) {
            stopPidResolver()
            return
        }
        pidJob?.cancel()
        pidJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                val pids = resolvePids(packageName)
                if (pids != _filter.value.pids) {
                    _filter.value = _filter.value.copy(pids = pids)
                    rebuildVisible()
                }
                delay(PID_REFRESH_MS)
            }
        }
    }

    private fun stopPidResolver() {
        pidJob?.cancel()
        pidJob = null
        if (_filter.value.pids.isNotEmpty()) {
            _filter.value = _filter.value.copy(pids = emptySet())
            rebuildVisible()
        }
    }

    private suspend fun resolvePids(packageName: String): Set<Int> {
        val direct = runCatching { session.execShell("pidof $packageName") }.getOrNull().orEmpty()
        val parsed = direct.split(WHITESPACE)
            .mapNotNull { it.trim().toIntOrNull() }
            .toSet()
        if (parsed.isNotEmpty()) return parsed

        // Older shells have no pidof; `ps -A -o PID,NAME` is the portable fallback.
        val ps = runCatching { session.execShell("ps -A -o PID,NAME") }
            .recoverCatching { session.execShell("ps") }
            .getOrNull()
            .orEmpty()
        return ps.lineSequence()
            .mapNotNull { line ->
                val parts = line.trim().split(WHITESPACE)
                if (parts.size >= 2 && parts.last() == packageName) parts[0].toIntOrNull() else null
            }
            .toSet()
    }

    // ----------------------------------------------------------------- output

    /** Adds one line of LogBridge output; a multi-line [text] becomes one entry per line. */
    private fun appendSystem(text: String) {
        val lines = text.split('\n')
        val entries = ArrayList<LogEntry>(lines.size)
        for (line in lines) {
            entries.add(
                LogEntry(
                    id = LogEntry.nextId(),
                    time = now(),
                    pid = 0,
                    tid = 0,
                    level = LogLevel.INFO,
                    tag = SYSTEM_TAG,
                    message = line,
                    raw = line,
                    kind = EntryKind.SYSTEM,
                ),
            )
        }
        ingest(entries, force = true)
    }

    // ------------------------------------------------------------------ stats

    private fun startRateTicker() {
        rateJob?.cancel()
        rateMark = System.currentTimeMillis()
        rateLines = received.get()
        rateJob = scope.launch {
            while (isActive) {
                delay(RATE_INTERVAL_MS)
                val now = System.currentTimeMillis()
                val total = received.get()
                val elapsed = (now - rateMark).coerceAtLeast(1)
                val perSecond = ((total - rateLines) * 1000 / elapsed).toInt()
                rateMark = now
                rateLines = total
                _stats.update { it.copy(linesPerSecond = perSecond) }
            }
        }
    }

    private fun publishStats() {
        val buffered = synchronized(lock) { visible.size }
        _stats.update {
            it.copy(
                receivedLines = received.get(),
                bufferedLines = buffered,
                droppedLines = dropped.get(),
                skippedLines = skipped.get(),
                bytes = bytes.get(),
            )
        }
    }

    private fun now(): String = LocalTime.now().format(TIME_FORMAT)

    private fun isValidPackageName(value: String): Boolean =
        value.length in 3..MAX_PACKAGE_LENGTH && value.all { it.isLetterOrDigit() || it in PACKAGE_EXTRA }

    companion object {
        /** Hard cap of the in-memory terminal, as required by the spec. */
        const val MAX_ENTRIES = 20_000

        /**
         * `-b all` merges every buffer the device has (main, system, crash, events, kernel,
         * radio, security, stats), which is what "the whole Android log" means: no process and no
         * subsystem is left out.
         */
        const val LOGCAT_COMMAND = "shell:logcat -b all -v threadtime"

        private const val BATCH_SIZE = 250
        private const val FLUSH_INTERVAL_MS = 80L
        private const val READ_TIMEOUT_MS = 300L
        private const val PID_REFRESH_MS = 4_000L
        private const val RATE_INTERVAL_MS = 1_000L
        private const val MAX_PACKAGE_LENGTH = 128
        private const val NOT_CONNECTED = "no device connected"
        private const val SYSTEM_TAG = "logbridge"

        private val PACKAGE_EXTRA = charArrayOf('.', '_', ':')
        private val WHITESPACE = Regex("\\s+")
        private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    }
}
