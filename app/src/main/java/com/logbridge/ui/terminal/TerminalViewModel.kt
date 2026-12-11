package com.logbridge.ui.terminal

import android.app.Application
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.logbridge.LogBridgeApp
import com.logbridge.R
import com.logbridge.adb.AdbConnectionState
import com.logbridge.adb.DeviceProps
import com.logbridge.export.LogFileWriter
import com.logbridge.export.StorageUnavailable
import com.logbridge.log.CaptureState
import com.logbridge.log.LogFilter
import com.logbridge.log.LogSession
import com.logbridge.log.LogSource
import com.logbridge.service.CaptureService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Progress of the "save the log to Downloads" dialog. */
sealed interface SaveUiState {
    data object Hidden : SaveUiState

    /** Step one: the confirmation question, with the number of lines that would be written. */
    data class Confirm(val lines: Int) : SaveUiState

    /** Step two: the file is being written; the dialog shows a spinner. */
    data class Writing(val lines: Int) : SaveUiState

    data class Done(val lines: Int, val path: String) : SaveUiState
    data class Failed(val message: String) : SaveUiState
}

/**
 * Thin bridge between the terminal UI and the application scoped [LogSession].
 *
 * The session owns the state, so rotating the screen or leaving the activity does not interrupt
 * the capture; this class only decides when to start it (as soon as the ADB link is ready), keeps
 * the foreground service in sync with it, and writes the log file when asked to.
 */
class TerminalViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as LogBridgeApp).container
    private val source = container.logSource
    private val logSession: LogSession = container.logSession

    val entries = logSession.entries
    val captureState = logSession.state
    val stats = logSession.stats
    val filter = logSession.filter

    /** State of the *selected* source; the remote links do not leak into the local view. */
    val connection: StateFlow<AdbConnectionState> = source.state

    private val _saveState = MutableStateFlow<SaveUiState>(SaveUiState.Hidden)
    val saveState: StateFlow<SaveUiState> = _saveState.asStateFlow()

    /**
     * Auto-scroll lives here, not in the screen, because two places change it: the terminal
     * (scrolling up pauses it) and the connection page (the switch). The value is persisted so
     * the choice survives a restart.
     */
    private val preferences =
        application.getSharedPreferences(PREFERENCES, Application.MODE_PRIVATE)

    private val _autoScroll = MutableStateFlow(preferences.getBoolean(KEY_AUTO_SCROLL, true))
    val autoScroll: StateFlow<Boolean> = _autoScroll.asStateFlow()

    fun setAutoScroll(enabled: Boolean) {
        // Called on every scroll frame once the user scrolls away; without this guard each
        // frame would schedule another SharedPreferences write.
        if (_autoScroll.value == enabled) return
        _autoScroll.value = enabled
        preferences.edit { putBoolean(KEY_AUTO_SCROLL, enabled) }
    }

    private var filterJob: Job? = null
    private var pendingFilter: LogFilter? = null
    private var saveJob: Job? = null

    init {
        viewModelScope.launch {
            source.state.collect { state ->
                when (state) {
                    is AdbConnectionState.Connected -> logSession.startIfNeeded()
                    // A deliberate disconnect is not an error; a dropped link is.
                    is AdbConnectionState.Idle -> {
                        if (logSession.state.value.isActive) logSession.stop()
                    }

                    is AdbConnectionState.Disconnected, is AdbConnectionState.Failed -> {
                        if (logSession.state.value.isActive) {
                            logSession.stop(application.getString(R.string.error_disconnected))
                        } else {
                            logSession.stop()
                        }
                    }

                    else -> Unit
                }
            }
        }
        viewModelScope.launch {
            logSession.state.collect { state -> syncService(state) }
        }
        // Moving the terminal between the cable, Wi-Fi and this phone's own logcat must restart
        // the stream: the old one belongs to the old transport and would go silent.
        viewModelScope.launch {
            source.active.drop(1).collect {
                if (logSession.state.value.isActive) {
                    logSession.stop()
                    logSession.start()
                }
            }
        }
        // A local capture never fails, so the one thing the user must understand is what an app
        // is allowed to see: without READ_LOGS only this app's own lines arrive.
        viewModelScope.launch {
            source.source.collect { selected ->
                if (selected == LogSource.LOCAL) {
                    logSession.note(application.getString(R.string.local_capture_note))
                }
            }
        }
    }

    /**
     * Applies a filter change.
     *
     * Debounced because re-filtering the whole buffer on every keystroke is wasted work; the
     * pending filter accumulates so fast taps and typing never lose each other.
     */
    fun updateFilter(transform: (LogFilter) -> LogFilter) {
        val next = transform(pendingFilter ?: logSession.filter.value)
        pendingFilter = next
        filterJob?.cancel()
        filterJob = viewModelScope.launch {
            delay(FILTER_DEBOUNCE_MS)
            pendingFilter = null
            logSession.setFilter(next)
        }
    }

    fun start() = logSession.start()

    fun stop() = logSession.stop()

    /** Pause/resume in one action, driven by the pause button. */
    fun togglePause() {
        when (logSession.state.value) {
            is CaptureState.Paused -> logSession.resume()
            is CaptureState.Running -> logSession.pause()
            else -> Unit
        }
    }

    fun clear() = logSession.clear()

    // ------------------------------------------------------------------- save

    /** Opens the confirmation step of the save dialog. */
    fun requestSave() {
        val lines = logSession.savableLineCount
        _saveState.value = if (lines == 0) {
            SaveUiState.Failed(getApplication<Application>().getString(R.string.save_nothing))
        } else {
            SaveUiState.Confirm(lines)
        }
    }

    /** Step two: writes the file. Safe to call twice; a running save is not restarted. */
    fun confirmSave() {
        if (saveJob?.isActive == true) return
        val lines = logSession.savableLineCount
        if (lines == 0) {
            _saveState.value = SaveUiState.Failed(getApplication<Application>().getString(R.string.save_nothing))
            return
        }

        _saveState.value = SaveUiState.Writing(lines)
        saveJob = viewModelScope.launch {
            val result = runCatching {
                // The snapshot is taken once and used for the header, the file and the count, so
                // the dialog never reports a different number than the file contains.
                val snapshot = logSession.saveSnapshot()
                val path = LogFileWriter.write(
                    getApplication(),
                    snapshot,
                    buildHeader(snapshot.size),
                )
                path to snapshot.size
            }
            _saveState.value = result.fold(
                onSuccess = { (path, count) -> SaveUiState.Done(count, path) },
                onFailure = { error ->
                    val message = if (error is StorageUnavailable) {
                        getApplication<Application>().getString(R.string.save_no_permission)
                    } else {
                        error.message ?: error.javaClass.simpleName
                    }
                    SaveUiState.Failed(message)
                },
            )
        }
    }

    /** The user refused the storage permission the save needs on Android 8 and 9. */
    fun storageDenied() {
        _saveState.value = SaveUiState.Failed(
            getApplication<Application>().getString(R.string.save_no_permission),
        )
    }

    /** Closes the dialog in any state. */
    fun dismissSave() {
        if (_saveState.value is SaveUiState.Writing) return
        _saveState.value = SaveUiState.Hidden
    }

    private suspend fun buildHeader(lines: Int): List<String> = withContext(Dispatchers.IO) {
        // Short timeout: the header is a nicety, and a dead link must not hold the dialog open
        // for the full 30 s shell timeout. Reading it from the selected source means a local
        // capture is labelled with this phone, not with a target that is no longer connected.
        val props = runCatching {
            DeviceProps.parse(source.execShell(DeviceProps.COMMAND, HEADER_TIMEOUT_MS))
        }.getOrDefault(emptyMap())

        val device = listOfNotNull(
            props[DeviceProps.MANUFACTURER]?.takeIf { it.isNotBlank() },
            props[DeviceProps.MODEL]?.takeIf { it.isNotBlank() },
        ).joinToString(" ").ifBlank { "unknown" }

        listOf(
            "LogBridge capture",
            "device: $device",
            "android: ${props[DeviceProps.RELEASE].orEmpty().ifBlank { "?" }} " +
                "(API ${props[DeviceProps.SDK].orEmpty().ifBlank { "?" }})",
            "serial: ${props[DeviceProps.SERIAL].orEmpty().ifBlank { "?" }}",
            "date: ${LocalDateTime.now().format(HEADER_STAMP)}",
            "lines: $lines",
            "source: logcat -b all -v threadtime",
        )
    }

    private fun syncService(state: CaptureState) {
        val context = getApplication<Application>()
        runCatching {
            if (state.isActive) CaptureService.start(context) else CaptureService.stop(context)
        }
    }

    private companion object {
        const val FILTER_DEBOUNCE_MS = 180L
        const val HEADER_TIMEOUT_MS = 5_000L
        const val PREFERENCES = "logbridge"
        const val KEY_AUTO_SCROLL = "auto_scroll"
        val HEADER_STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }
}
