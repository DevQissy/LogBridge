package com.logbridge.log

import android.content.Context
import androidx.core.content.edit
import com.logbridge.adb.AdbConnectionState
import com.logbridge.adb.AdbLink
import com.logbridge.adb.AdbLinkHub
import com.logbridge.adb.LinkKind
import com.logbridge.adb.ShellStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Whose logs the terminal shows. */
enum class LogSource {
    /** This phone, captured with a local `logcat` process. */
    LOCAL,

    /** A second phone, captured over ADB (USB or wireless debugging). */
    REMOTE,
}

/**
 * Chooses between the two log sources and hides the one that is not selected.
 *
 * Everything downstream — [LogSession], the terminal bar, the connection page — talks to a single
 * [AdbLink], so the switch is a one line redirect rather than a second capture pipeline. The two
 * links stay alive independently: unplugging the cable or dropping Wi-Fi while the local source is
 * selected must not disturb the running capture, which is why [state] only mirrors the *selected*
 * link instead of merging both.
 *
 * The choice is persisted, because "which phone am I looking at" is a property of the session, not
 * of a screen.
 */
class LogSourceManager(
    context: Context,
    private val remote: AdbLinkHub,
    private val local: LocalLogLink,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : AdbLink {

    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    private val _source = MutableStateFlow(readSource())

    /** The selected source; the UI switches its whole layout on this. */
    val source: StateFlow<LogSource> = _source.asStateFlow()

    private val _active = MutableStateFlow(currentKind())

    /** Which link feeds the terminal; adds [LinkKind.LOCAL] to the hub's USB/Wi-Fi pair. */
    val active: StateFlow<LinkKind> = _active.asStateFlow()

    private val _state = MutableStateFlow(currentLink().state.value)
    override val state: StateFlow<AdbConnectionState> = _state.asStateFlow()

    init {
        scope.launch {
            remote.state.collect { if (_source.value == LogSource.REMOTE) _state.value = it }
        }
        scope.launch {
            local.state.collect { if (_source.value == LogSource.LOCAL) _state.value = it }
        }
        scope.launch {
            remote.active.collect { if (_source.value == LogSource.REMOTE) _active.value = it }
        }
    }

    /** Switches the source and mirrors the new link's state straight away. */
    fun setSource(value: LogSource) {
        if (_source.value == value) return
        _source.value = value
        preferences.edit { putString(KEY_SOURCE, value.name) }
        _active.value = currentKind()
        _state.value = currentLink().state.value
    }

    private fun readSource(): LogSource {
        val stored = preferences.getString(KEY_SOURCE, null)
        // A device that has never chosen anything starts where the app has always worked: on the
        // target phone.
        return LogSource.entries.firstOrNull { it.name == stored } ?: LogSource.REMOTE
    }

    private fun currentKind(): LinkKind =
        if (_source.value == LogSource.LOCAL) LinkKind.LOCAL else remote.active.value

    private fun currentLink(): AdbLink =
        if (_source.value == LogSource.LOCAL) local else remote

    override val isConnected: Boolean
        get() = currentLink().isConnected

    override suspend fun openStream(destination: String): ShellStream =
        currentLink().openStream(destination)

    override suspend fun execShell(command: String, timeoutMs: Long): String =
        currentLink().execShell(command, timeoutMs)

    override fun disconnect() = currentLink().disconnect()

    private companion object {
        const val PREFERENCES = "logbridge"
        const val KEY_SOURCE = "log_source"
    }
}
