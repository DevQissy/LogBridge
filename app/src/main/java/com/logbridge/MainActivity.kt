package com.logbridge

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.logbridge.adb.AdbConnectionState
import com.logbridge.adb.LinkKind
import com.logbridge.ui.boot.BootScreen
import com.logbridge.ui.connect.ConnectViewModel
import com.logbridge.ui.connect.ConnectionScreen
import com.logbridge.ui.terminal.TerminalScreen
import com.logbridge.ui.terminal.TerminalViewModel
import com.logbridge.ui.theme.LogBridgeTheme
import com.logbridge.ui.theme.TerminalBackground

class MainActivity : ComponentActivity() {

    /** Device id when the activity was started by `USB_DEVICE_ATTACHED`. */
    private val attachedDeviceId = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        captureAttachIntent(intent)

        setContent {
            val darkTheme = isSystemInDarkTheme()
            // uiMode is in configChanges, so flipping the system theme does not recreate the
            // activity: enableEdgeToEdge() ran once in onCreate and its icon polarity would stay
            // on the old theme. Re-assert it whenever the palette changes.
            SystemBarsEffect(darkTheme)

            LogBridgeTheme(darkTheme = darkTheme) {
                // The UI is English, so the layout runs left to right regardless of the system
                // locale; a Persian device would otherwise mirror every row.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    // The boot screen runs once per launch and not once per rotation: the flag is
                    // saved, so turning the phone while the question is on screen does not replay
                    // the typing, and entering the app is not undone by a configuration change.
                    var booted by rememberSaveable { mutableStateOf(false) }

                    if (!booted) {
                        BootScreen(
                            onStart = { booted = true },
                            onExit = { finishAffinity() },
                            modifier = Modifier
                                .fillMaxSize()
                                .windowInsetsPadding(WindowInsets.safeDrawing),
                        )
                        return@CompositionLocalProvider
                    }

                    val connectViewModel: ConnectViewModel = viewModel()
                    val terminalViewModel: TerminalViewModel = viewModel()

                    val connectState by connectViewModel.uiState.collectAsStateWithLifecycle()
                    val entries by terminalViewModel.entries.collectAsStateWithLifecycle()
                    val capture by terminalViewModel.captureState.collectAsStateWithLifecycle()
                    val stats by terminalViewModel.stats.collectAsStateWithLifecycle()
                    val filter by terminalViewModel.filter.collectAsStateWithLifecycle()
                    val connection by terminalViewModel.connection.collectAsStateWithLifecycle()
                    val autoScroll by terminalViewModel.autoScroll.collectAsStateWithLifecycle()
                    val saveState by terminalViewModel.saveState.collectAsStateWithLifecycle()

                    var route by rememberSaveable { mutableIntStateOf(ROUTE_TERMINAL) }
                    val pendingAttach by attachedDeviceId

                    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                        connectViewModel.refreshDevices()
                    }

                    // Launched from the "open app for this USB device" dialog: the user already
                    // granted access, so go straight to the handshake.
                    LaunchedEffect(pendingAttach) {
                        val deviceId = pendingAttach ?: return@LaunchedEffect
                        attachedDeviceId.value = null
                        connectViewModel.onUsbDeviceAttached(deviceId)
                    }

                    // Plugged in and already authorized: connect without any extra tap.
                    LaunchedEffect(Unit) { connectViewModel.autoConnect() }

                    // A live link always lands back on the terminal, where the log appears. The
                    // local source is deliberately excluded: switching to "this device" must not
                    // yank the page away before the user has read the capture note.
                    LaunchedEffect(connection, connectState.activeLink) {
                        if (connection is AdbConnectionState.Connected &&
                            connectState.activeLink != LinkKind.LOCAL
                        ) {
                            route = ROUTE_TERMINAL
                        }
                    }

                    NotificationPermissionEffect(captureActive = capture.isActive)

                    BackHandler(enabled = route != ROUTE_TERMINAL) { route = ROUTE_TERMINAL }

                    Box(modifier = Modifier.fillMaxSize().background(TerminalBackground)) {
                        when (route) {
                            ROUTE_CONNECTION -> ConnectionScreen(
                                state = connectState,
                                autoScroll = autoScroll,
                                onAutoScrollChange = terminalViewModel::setAutoScroll,
                                onBack = { route = ROUTE_TERMINAL },
                                // Refreshing the report also re-enumerates the bus, so one call
                                // keeps the device list, the descriptors and the host facts in
                                // sync instead of leaving the host card on "loading" forever.
                                onRefresh = connectViewModel::refreshDiagnostics,
                                onConnect = connectViewModel::connect,
                                onDisconnect = connectViewModel::disconnect,
                                onRunTest = connectViewModel::runDiagnostics,
                                onDismissNotice = connectViewModel::dismissNotice,
                                onWifiAddressChange = connectViewModel::onWifiAddressChange,
                                onPairAddressChange = connectViewModel::onPairAddressChange,
                                onPairCodeChange = connectViewModel::onPairCodeChange,
                                onWifiDiscover = connectViewModel::discoverWifi,
                                onWifiPair = connectViewModel::pairWifi,
                                onWifiConnect = connectViewModel::connectWifi,
                                onWifiDisconnect = connectViewModel::disconnectWifi,
                                onClearLog = connectViewModel::clearLog,
                                onSourceChange = connectViewModel::setLogSource,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .windowInsetsPadding(WindowInsets.safeDrawing),
                            )

                            else -> TerminalScreen(
                                entries = entries,
                                capture = capture,
                                stats = stats,
                                filter = filter,
                                connection = connection,
                                activeLink = connectState.activeLink,
                                autoScroll = autoScroll,
                                onAutoScrollChange = terminalViewModel::setAutoScroll,
                                saveState = saveState,
                                onStart = terminalViewModel::start,
                                onTogglePause = terminalViewModel::togglePause,
                                onClear = terminalViewModel::clear,
                                onFilterChange = terminalViewModel::updateFilter,
                                onRequestSave = terminalViewModel::requestSave,
                                onConfirmSave = terminalViewModel::confirmSave,
                                onStorageDenied = terminalViewModel::storageDenied,
                                onDismissSave = terminalViewModel::dismissSave,
                                onOpenConnection = { route = ROUTE_CONNECTION },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .windowInsetsPadding(WindowInsets.safeDrawing),
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureAttachIntent(intent)
    }

    private fun captureAttachIntent(intent: Intent?) {
        if (intent?.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return
        attachedDeviceId.value = intent.usbDevice()?.deviceName
    }

    @Suppress("DEPRECATION")
    private fun Intent.usbDevice(): UsbDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }

    private companion object {
        const val ROUTE_TERMINAL = 0
        const val ROUTE_CONNECTION = 1
    }
}

/**
 * Keeps the status and navigation bar icons legible: dark glyphs on the light palette, light
 * glyphs on the dark one. Only the icon polarity is ours to set — the bars themselves stay
 * transparent and the system decides the shade behind them.
 */
@Composable
private fun SystemBarsEffect(darkTheme: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return

    SideEffect {
        val window = view.context.findActivity()?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !darkTheme
            isAppearanceLightNavigationBars = !darkTheme
        }
    }
}

private fun Context.findActivity(): Activity? =
    generateSequence(this) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<Activity>()
        .firstOrNull()

/**
 * Asks for the notification permission the first time a capture starts, so the foreground
 * service notification is actually visible on Android 13+.
 */
@Composable
private fun NotificationPermissionEffect(captureActive: Boolean) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { },
    )
    var requested by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(captureActive) {
        if (!captureActive || requested) return@LaunchedEffect
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            requested = true
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
