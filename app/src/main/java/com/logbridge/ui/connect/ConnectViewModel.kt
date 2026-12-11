package com.logbridge.ui.connect

import android.Manifest
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.logbridge.LogBridgeApp
import com.logbridge.adb.AdbConnectionState
import com.logbridge.adb.AdbFailure
import com.logbridge.adb.AdbLink
import com.logbridge.adb.DeviceProps
import com.logbridge.adb.HandshakeStep
import com.logbridge.adb.LinkKind
import com.logbridge.log.LogSource
import com.logbridge.usb.AdbUsbDevice
import com.logbridge.usb.AdbUsbFinder
import com.logbridge.usb.HostReport
import com.logbridge.usb.UsbAdbTransport
import com.logbridge.usb.UsbDiagnostics
import com.logbridge.usb.UsbEventBus
import com.logbridge.usb.UsbEventReceiver
import com.logbridge.usb.UsbPermissionResult
import com.logbridge.wifi.WifiEndpoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** A USB device shown in the device list. */
data class DeviceItem(
    val id: String,
    val name: String,
    val vidPid: String,
    val hasPermission: Boolean,
)

/** Properties read from the target device after a successful handshake. */
data class DeviceInfo(
    val model: String,
    val manufacturer: String,
    val androidVersion: String,
    val sdk: String,
    val serial: String,
)

/** Feedback from the Wi-Fi card, mapped to Persian strings in the screen. */
enum class WifiNotice {
    FoundBoth,
    FoundConnect,
    FoundPairing,
    NotFound,
    PairSucceeded,
    PairedAndConnected,
    PairFailed,
    BadAddress,
    CodeRequired,
}

/** State of the Wi-Fi (wireless debugging) transport. */
data class WifiUiState(
    val connection: AdbConnectionState = AdbConnectionState.Idle,
    val address: String = "",
    val pairAddress: String = "",
    val code: String = "",
    val busy: Boolean = false,
    val notice: WifiNotice? = null,
)

/** Short lived messages shown as a banner. */
enum class UiNotice {
    PermissionDenied,
    CableRemoved,
    NoAdbInterface,
    TestFinished,
}

data class ConnectUiState(
    val devices: List<DeviceItem> = emptyList(),
    val connection: AdbConnectionState = AdbConnectionState.Idle,
    val log: List<String> = emptyList(),
    val deviceInfo: DeviceInfo? = null,
    val activeDeviceId: String? = null,
    val isBusy: Boolean = false,
    val notice: UiNotice? = null,
    val handshakeSteps: Set<HandshakeStep> = emptySet(),
    val diagnostics: HostReport? = null,
    val wifi: WifiUiState = WifiUiState(),
    val activeLink: LinkKind = LinkKind.USB,
    val source: LogSource = LogSource.REMOTE,
    /** Whether `READ_LOGS` was granted; without it a local capture only sees this app. */
    val logsPermission: Boolean = false,
)

class ConnectViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as LogBridgeApp).container
    private val usbManager = container.usbManager
    private val session = container.sessionManager
    private val wifiLink = container.wifiLink
    private val linkHub = container.linkHub
    private val logSource = container.logSource
    private val appContext = application.applicationContext
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

    private val _uiState = MutableStateFlow(ConnectUiState())
    val uiState: StateFlow<ConnectUiState> = _uiState.asStateFlow()

    private var pendingDeviceId: String? = null

    /** Guards [autoConnect] so it never fights a user action or loops after a failure. */
    private var autoConnectAttempted = false

    /** Steps completed during the current (or last) handshake, in arrival order. */
    private val completedSteps = linkedSetOf<HandshakeStep>()

    init {
        viewModelScope.launch {
            session.events.collect { event ->
                appendLog(event.line)
                val step = event.step ?: return@collect
                completedSteps += step
                val snapshot = completedSteps.toSet()
                _uiState.update { it.copy(handshakeSteps = snapshot) }
            }
        }
        viewModelScope.launch {
            session.state.collect { state ->
                _uiState.update { current ->
                    // Keep the selection while connecting, drop it once the link is gone.
                    current.copy(
                        activeDeviceId = when (state) {
                            is AdbConnectionState.Failed,
                            is AdbConnectionState.Disconnected,
                            -> null

                            else -> current.activeDeviceId
                        },
                    )
                }
            }
        }
        // The status card follows whichever source is actually feeding the terminal.
        viewModelScope.launch {
            logSource.state.collect { state ->
                _uiState.update { current ->
                    current.copy(
                        connection = state,
                        deviceInfo = if (state is AdbConnectionState.Connected) {
                            current.deviceInfo
                        } else {
                            null
                        },
                    )
                }
            }
        }
        viewModelScope.launch {
            UsbEventBus.permissions.collect { result -> onPermissionResult(result) }
        }
        viewModelScope.launch {
            wifiLink.state.collect { state ->
                _uiState.update { it.copy(wifi = it.wifi.copy(connection = state)) }
            }
        }
        // Without this the Wi-Fi protocol trace (pairing, discovery, refused ports) never reaches
        // the page, which is exactly the information needed when a connection fails.
        viewModelScope.launch {
            wifiLink.events.collect { line -> appendLog(line) }
        }
        viewModelScope.launch {
            logSource.active.collect { kind -> _uiState.update { it.copy(activeLink = kind) } }
        }
        viewModelScope.launch {
            logSource.source.collect { source ->
                _uiState.update { it.copy(source = source, logsPermission = hasLogsPermission()) }
            }
        }
        refreshDevices()
    }

    /** Switches between this phone's own logcat and the connected target. */
    fun setLogSource(source: LogSource) {
        if (_uiState.value.source == source) return
        logSource.setSource(source)
        appendLog("SOURCE  ${if (source == LogSource.LOCAL) "this device" else "third-party device"}")
    }

    /**
     * `READ_LOGS` is a development permission: a normal install never gets it, and then the local
     * capture only sees LogBridge's own lines. Checking it lets the card say so instead of leaving
     * the user staring at an almost empty terminal.
     */
    private fun hasLogsPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_LOGS) ==
            PackageManager.PERMISSION_GRANTED

    /** Re-enumerates the USB bus. */
    fun refreshDevices() {
        viewModelScope.launch {
            val devices = withContext(Dispatchers.IO) {
                AdbUsbFinder.findDevices(usbManager).map { adbDevice ->
                    DeviceItem(
                        id = adbDevice.deviceName,
                        name = adbDevice.displayName,
                        vidPid = adbDevice.vidPid,
                        hasPermission = usbManager.hasPermission(adbDevice.device),
                    )
                }
            }
            _uiState.update { it.copy(devices = devices) }
        }
    }

    /** Collects the host side facts for the diagnostics screen. */
    fun refreshDiagnostics() {
        viewModelScope.launch {
            val report = withContext(Dispatchers.IO) {
                UsbDiagnostics.buildHostReport(appContext, usbManager)
            }
            // The permission may have been granted over adb while the app was in the background.
            _uiState.update { it.copy(diagnostics = report, logsPermission = hasLogsPermission()) }
            // The permission column must stay in sync with the live bus.
            refreshDevices()
        }
    }

    /**
     * Connects without any user interaction when the phone is already allowed to use a device.
     *
     * USB permission survives as long as the cable stays plugged in, so relaunching the app with
     * the target still attached goes straight back to a live terminal. Runs at most once per
     * process, and only when nothing else is in flight.
     */
    fun autoConnect() {
        if (autoConnectAttempted) return
        // With "this device" selected there is no target to reach; leave the one-shot available
        // so switching to the third-party source later still connects on its own.
        if (logSource.source.value == LogSource.LOCAL) return
        autoConnectAttempted = true
        if (session.isConnected || _uiState.value.isBusy) return

        viewModelScope.launch {
            val candidate = withContext(Dispatchers.IO) {
                AdbUsbFinder.findDevices(usbManager).firstOrNull { usbManager.hasPermission(it.device) }
            } ?: return@launch
            appendLog("USB     auto-connect to ${candidate.deviceName}")
            openConnection(candidate)
        }
    }

    /**
     * Called when the activity was started by `USB_DEVICE_ATTACHED`.
     *
     * Accepting that dialog already grants USB permission for the attached device, so we can go
     * straight to the handshake.
     */
    fun onUsbDeviceAttached(deviceId: String?) {
        appendLog("USB     device attached: ${deviceId ?: "unknown"}")
        refreshDevices()
        refreshDiagnostics()
        if (deviceId != null) connect(deviceId)
    }

    /** Requests USB permission if needed, then opens the ADB session. */
    fun connect(deviceId: String) {
        if (_uiState.value.isBusy) return
        viewModelScope.launch {
            val adbDevice = withContext(Dispatchers.IO) {
                AdbUsbFinder.findDevices(usbManager).firstOrNull { it.deviceName == deviceId }
            }
            if (adbDevice == null) {
                _uiState.update { it.copy(notice = UiNotice.NoAdbInterface) }
                refreshDiagnostics()
                return@launch
            }
            if (!usbManager.hasPermission(adbDevice.device)) {
                pendingDeviceId = deviceId
                // Keep the buttons disabled until the system dialog is answered, otherwise a
                // second tap opens a second permission request for the same device.
                _uiState.update { it.copy(isBusy = true) }
                requestUsbPermission(adbDevice.device)
            } else {
                openConnection(adbDevice)
            }
        }
    }

    /** Closes whichever link is live; both, actually, since either may still be up. */
    fun disconnect() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                session.disconnect()
                wifiLink.disconnect()
            }
            _uiState.update {
                it.copy(deviceInfo = null, activeDeviceId = null, isBusy = false)
            }
            appendLog("LINK    disconnected by user")
        }
    }

    /** Re-reads the device properties over the live connection. */
    fun runDiagnostics() {
        viewModelScope.launch {
            if (!logSource.isConnected) {
                appendLog("ERROR   no active connection")
                return@launch
            }
            appendLog("TEST    reading device properties")
            runCatching { logSource.execShell(DeviceProps.COMMAND) }
                .onSuccess { output ->
                    val info = parseDeviceInfo(output)
                    _uiState.update { it.copy(deviceInfo = info, notice = UiNotice.TestFinished) }
                    appendLog(
                        "TEST    ${info.manufacturer} ${info.model} · Android " +
                            "${info.androidVersion} · API ${info.sdk}",
                    )
                }
                .onFailure { error ->
                    appendLog("ERROR   ${error.message ?: error.javaClass.simpleName}")
                }
        }
    }

    /** Reads the target properties over [link] without touching the UI busy flag. */
    private fun loadDeviceInfo(link: AdbLink) {
        viewModelScope.launch {
            runCatching { link.execShell(DeviceProps.COMMAND) }
                .onSuccess { output ->
                    _uiState.update { it.copy(deviceInfo = parseDeviceInfo(output)) }
                }
        }
    }

    fun clearLog() {
        _uiState.update { it.copy(log = emptyList()) }
    }

    fun dismissNotice() {
        _uiState.update { it.copy(notice = null) }
    }

    // ------------------------------------------------------------------ Wi-Fi

    fun onWifiAddressChange(value: String) {
        _uiState.update { it.copy(wifi = it.wifi.copy(address = value, notice = null)) }
    }

    fun onPairAddressChange(value: String) {
        _uiState.update { it.copy(wifi = it.wifi.copy(pairAddress = value, notice = null)) }
    }

    /** The pairing code is always exactly six digits. */
    fun onPairCodeChange(value: String) {
        val digits = value.filter { it.isDigit() }.take(6)
        _uiState.update { it.copy(wifi = it.wifi.copy(code = digits, notice = null)) }
    }

    /** Scans the network for the wireless-debugging services. */
    fun discoverWifi() {
        if (_uiState.value.wifi.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(wifi = it.wifi.copy(busy = true, notice = null)) }
            val found = runCatching { wifiLink.discover() }.getOrNull()
            _uiState.update { state ->
                val wifi = state.wifi
                val connect = found?.connect
                val pairing = found?.pairing
                state.copy(
                    wifi = wifi.copy(
                        busy = false,
                        address = connect?.toString() ?: wifi.address,
                        pairAddress = pairing?.toString() ?: wifi.pairAddress,
                        notice = when {
                            connect != null && pairing != null -> WifiNotice.FoundBoth
                            connect != null -> WifiNotice.FoundConnect
                            pairing != null -> WifiNotice.FoundPairing
                            else -> WifiNotice.NotFound
                        },
                    ),
                )
            }
            appendLog(
                "WIFI    search: connect=${found?.connect ?: "—"} pairing=${found?.pairing ?: "—"}",
            )
        }
    }

    /**
     * Pairs with the six digit code and then opens the session in one go.
     *
     * Wireless debugging uses **two different ports**: the pairing port shown in the
     * "Pair device with pairing code" dialog, and a separate connect port that changes every time
     * the toggle is switched. Asking the user to copy both is the single most common way this flow
     * fails, so the connect port is looked up over mDNS instead of being typed.
     */
    fun pairWifi() {
        val wifi = _uiState.value.wifi
        if (wifi.busy) return
        if (wifi.code.length < PAIRING_CODE_LENGTH) {
            _uiState.update { it.copy(wifi = it.wifi.copy(notice = WifiNotice.CodeRequired)) }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(wifi = it.wifi.copy(busy = true, notice = null)) }

            // The pairing port is only advertised while the dialog is open, so discover it when
            // the field was left empty rather than refusing to start.
            var pairing = WifiEndpoint.parse(wifi.pairAddress)
            if (pairing == null) {
                appendLog("WIFI    looking for the pairing service")
                pairing = runCatching { wifiLink.discoverPairing() }.getOrNull()
                if (pairing != null) {
                    _uiState.update {
                        it.copy(wifi = it.wifi.copy(pairAddress = pairing.toString()))
                    }
                }
            }
            if (pairing == null) {
                _uiState.update {
                    it.copy(wifi = it.wifi.copy(busy = false, notice = WifiNotice.BadAddress))
                }
                appendLog("WIFI    no pairing endpoint; type the address shown in the dialog")
                return@launch
            }

            val paired = wifiLink.pair(pairing.host, pairing.port, wifi.code)
            if (!paired) {
                _uiState.update {
                    it.copy(wifi = it.wifi.copy(busy = false, notice = WifiNotice.PairFailed))
                }
                appendLog("WIFI    pairing failed on $pairing")
                return@launch
            }
            appendLog("WIFI    paired on $pairing; looking for the connect port")

            // A successful pairing proves the two phones can reach each other, so the connect
            // endpoint is normally advertised by now.
            val target = runCatching { wifiLink.discoverConnect() }.getOrNull()
                ?: WifiEndpoint.parse(_uiState.value.wifi.address)
            if (target == null) {
                _uiState.update {
                    it.copy(wifi = it.wifi.copy(busy = false, notice = WifiNotice.PairSucceeded))
                }
                appendLog("WIFI    paired, but no connect port was found")
                return@launch
            }

            _uiState.update { it.copy(wifi = it.wifi.copy(address = target.toString())) }
            val connected = wifiLink.connect(target.host, target.port)
            _uiState.update {
                it.copy(
                    wifi = it.wifi.copy(
                        busy = false,
                        notice = if (connected) {
                            WifiNotice.PairedAndConnected
                        } else {
                            WifiNotice.PairSucceeded
                        },
                    ),
                )
            }
            if (connected) {
                appendLog("WIFI    session ready on $target")
                loadDeviceInfo(wifiLink)
            } else {
                appendLog("WIFI    paired, but the session on $target did not open")
            }
        }
    }

    /** Opens the TLS connect port; the log starts as soon as the link is up. */
    fun connectWifi() {
        val wifi = _uiState.value.wifi
        if (wifi.busy) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(wifi = it.wifi.copy(busy = true, notice = null), notice = null)
            }

            // An empty field means "find it for me" rather than "invalid address".
            var endpoint = WifiEndpoint.parse(wifi.address)
            if (endpoint == null) {
                appendLog("WIFI    looking for the connect service")
                endpoint = runCatching { wifiLink.discoverConnect() }.getOrNull()
            }
            if (endpoint == null) {
                _uiState.update {
                    it.copy(wifi = it.wifi.copy(busy = false, notice = WifiNotice.BadAddress))
                }
                appendLog("WIFI    no endpoint; type IP:port or press search")
                return@launch
            }

            _uiState.update { it.copy(wifi = it.wifi.copy(address = endpoint.toString())) }
            val connected = wifiLink.connect(endpoint.host, endpoint.port)
            _uiState.update { it.copy(wifi = it.wifi.copy(busy = false)) }
            if (connected) {
                appendLog("WIFI    session ready on $endpoint")
                loadDeviceInfo(wifiLink)
            } else {
                appendLog("WIFI    connection to $endpoint failed")
            }
        }
    }

    fun disconnectWifi() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { wifiLink.disconnect() }
            _uiState.update { it.copy(deviceInfo = null) }
        }
    }

    /**
     * Asks the system for permission to open [device].
     *
     * The intent is explicit twice over: it names our receiver *and* restricts the package.
     * `FLAG_MUTABLE` is mandatory here — `UsbUserPermissionManager` calls
     * `PendingIntent.send(context, 0, intent)` with `EXTRA_DEVICE` / `EXTRA_PERMISSION_GRANTED`,
     * and `PendingIntentRecord#sendInner` only merges those extras for mutable intents. With
     * `FLAG_IMMUTABLE` the receiver would silently see `device == null` and `granted == false`.
     * Android 14's ban on mutable *implicit* pending intents does not apply, because an intent
     * with a package (or component) set is not implicit.
     */
    private fun requestUsbPermission(device: UsbDevice) {
        val intent = Intent(appContext, UsbEventReceiver::class.java)
            .setAction(UsbEventReceiver.ACTION_USB_PERMISSION)
            .setPackage(appContext.packageName)
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            0,
            intent,
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        usbManager.requestPermission(device, pendingIntent)
        appendLog("USB     permission requested for ${device.deviceName}")
    }

    private fun onPermissionResult(result: UsbPermissionResult) {
        if (result.deviceId != pendingDeviceId) return
        pendingDeviceId = null

        if (!result.granted) {
            appendLog("USB     permission denied")
            _uiState.update { it.copy(notice = UiNotice.PermissionDenied, isBusy = false) }
            return
        }
        appendLog("USB     permission granted")
        viewModelScope.launch {
            val adbDevice = withContext(Dispatchers.IO) {
                AdbUsbFinder.findDevices(usbManager).firstOrNull { it.deviceName == result.deviceId }
            }
            if (adbDevice == null) {
                _uiState.update { it.copy(notice = UiNotice.CableRemoved, isBusy = false) }
            } else {
                openConnection(adbDevice)
            }
        }
    }

    private fun openConnection(adbDevice: AdbUsbDevice) {
        viewModelScope.launch {
            completedSteps.clear()
            _uiState.update {
                it.copy(
                    isBusy = true,
                    notice = null,
                    deviceInfo = null,
                    activeDeviceId = adbDevice.deviceName,
                    handshakeSteps = emptySet(),
                )
            }
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val transport = UsbAdbTransport(usbManager, adbDevice)
                    session.connect(transport)
                }
            }
            _uiState.update { it.copy(isBusy = false) }

            outcome.onFailure { error ->
                appendLog("ERROR   ${error.message ?: error.javaClass.simpleName}")
                val unplugged = error is AdbFailure.Disconnected &&
                    !usbManager.deviceList.containsKey(adbDevice.deviceName)
                if (unplugged) {
                    _uiState.update { it.copy(notice = UiNotice.CableRemoved) }
                }
            }

            if (outcome.isSuccess) {
                appendLog("USB     session ready on ${adbDevice.deviceName}")
                // Read the properties over the link we just opened, not over whatever the hub
                // still considers active (it switches asynchronously).
                loadDeviceInfo(session)
            }
            refreshDevices()
        }
    }

    private fun appendLog(line: String) {
        val stamp = LocalTime.now().format(timeFormatter)
        _uiState.update { state ->
            val entries = state.log + "$stamp  $line"
            state.copy(
                log = if (entries.size > MAX_LOG_LINES) {
                    entries.subList(entries.size - MAX_LOG_LINES, entries.size).toList()
                } else {
                    entries
                },
            )
        }
    }

    private fun parseDeviceInfo(output: String): DeviceInfo {
        val values = DeviceProps.parse(output)

        fun value(key: String): String = values[key].orEmpty().ifBlank { "—" }

        return DeviceInfo(
            model = value(DeviceProps.MODEL),
            manufacturer = value(DeviceProps.MANUFACTURER),
            androidVersion = value(DeviceProps.RELEASE),
            sdk = value(DeviceProps.SDK),
            serial = value(DeviceProps.SERIAL),
        )
    }

    // No onCleared() override on purpose: the connection and the log terminal are application
    // scoped, so rotating the screen or leaving the activity must not close them.

    private companion object {
        const val MAX_LOG_LINES = 300
        const val PAIRING_CODE_LENGTH = 6
    }
}
