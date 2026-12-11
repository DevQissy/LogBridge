package com.logbridge.ui.connect

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.logbridge.R
import com.logbridge.adb.AdbConnectionState
import com.logbridge.adb.AdbFailure
import com.logbridge.adb.HandshakeStep
import com.logbridge.adb.LinkKind
import com.logbridge.log.LogSource
import com.logbridge.ui.components.LogButton
import com.logbridge.ui.components.LogOutlinedButton
import com.logbridge.ui.components.LogTextButton
import com.logbridge.ui.components.SectionCard
import com.logbridge.ui.components.TroubleshootingList
import com.logbridge.ui.theme.LogAmber
import com.logbridge.ui.theme.LogBackground
import com.logbridge.ui.theme.LogBlue
import com.logbridge.ui.theme.LogOutline
import com.logbridge.ui.theme.LogPrimary
import com.logbridge.ui.theme.LogRed
import com.logbridge.ui.theme.LogSurface
import com.logbridge.ui.theme.LogText
import com.logbridge.ui.theme.LogTextMuted
import com.logbridge.ui.theme.TerminalFontFamily
import com.logbridge.usb.UsbDeviceReport
import com.logbridge.usb.UsbInterfaceInfo

/**
 * One page for the whole link: pick a device, authorize it, and — when something is wrong — see
 * exactly what the host sees (USB support, descriptors, permission, handshake milestones).
 *
 * The connection screen and the diagnostics screen used to be two pages that showed the same
 * facts twice; they are merged here, together with the auto-scroll preference.
 */
@Composable
fun ConnectionScreen(
    state: ConnectUiState,
    autoScroll: Boolean,
    onAutoScrollChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onConnect: (String) -> Unit,
    onDisconnect: () -> Unit,
    onRunTest: () -> Unit,
    onDismissNotice: () -> Unit,
    onWifiAddressChange: (String) -> Unit,
    onPairAddressChange: (String) -> Unit,
    onPairCodeChange: (String) -> Unit,
    onWifiDiscover: () -> Unit,
    onWifiPair: () -> Unit,
    onWifiConnect: () -> Unit,
    onWifiDisconnect: () -> Unit,
    onClearLog: () -> Unit,
    onSourceChange: (LogSource) -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(Unit) { onRefresh() }

    val report = state.diagnostics

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(LogBackground),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.diagnostics_back),
                        tint = LogText,
                    )
                }
                Text(
                    text = stringResource(R.string.connection_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = LogText,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                LogTextButton(onClick = onRefresh, contentColor = LogText) {
                    Text(stringResource(R.string.action_refresh))
                }
            }
        }

        item {
            SourceCard(
                source = state.source,
                logsPermission = state.logsPermission,
                onSourceChange = onSourceChange,
            )
        }

        // Everything below the selector belongs to the third-party device: with "this device"
        // selected there is no cable to plug in, no wireless debugging to pair and no handshake to
        // watch, so those cards are removed instead of shown as dead controls.
        if (state.source == LogSource.REMOTE) {
            item { StatusCard(state = state, onDisconnect = onDisconnect, onRunTest = onRunTest) }

            item {
                WifiCard(
                    wifi = state.wifi,
                    activeLink = state.activeLink,
                    onAddressChange = onWifiAddressChange,
                    onPairAddressChange = onPairAddressChange,
                    onCodeChange = onPairCodeChange,
                    onDiscover = onWifiDiscover,
                    onPair = onWifiPair,
                    onConnect = onWifiConnect,
                    onDisconnect = onWifiDisconnect,
                )
            }

            val notice = state.notice
            if (notice != null) {
                item { NoticeBanner(notice = notice, onDismiss = onDismissNotice) }
            }
        }

        item {
            SectionCard(title = stringResource(R.string.settings_display_title)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_auto_scroll),
                            style = MaterialTheme.typography.titleSmall,
                            color = LogText,
                        )
                        Text(
                            text = stringResource(R.string.settings_auto_scroll_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = LogTextMuted,
                        )
                    }
                    Switch(
                        checked = autoScroll,
                        onCheckedChange = onAutoScrollChange,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = LogBackground,
                            checkedTrackColor = LogPrimary,
                            uncheckedThumbColor = LogTextMuted,
                            uncheckedTrackColor = LogOutline,
                        ),
                    )
                }
            }
        }

        if (state.source == LogSource.REMOTE) {
            item {
                DevicesCard(
                    devices = state.devices,
                    reports = report?.devices.orEmpty(),
                    activeDeviceId = state.activeDeviceId,
                    connection = state.connection,
                    isBusy = state.isBusy,
                    onConnect = onConnect,
                )
            }

            val info = state.deviceInfo
            if (info != null) {
                item { DeviceInfoCard(info) }
            }

            item { LinkCard(state = state, report = report) }
        }

        item { ConnectionLogCard(log = state.log, onClear = onClearLog) }
    }
}

/**
 * The two-state switch that decides whose logs the terminal shows.
 *
 * It sits above everything else because it changes what the rest of the page *is*: the connection
 * cards belong to the third-party device, and this phone needs none of them.
 */
@Composable
private fun SourceCard(
    source: LogSource,
    logsPermission: Boolean,
    onSourceChange: (LogSource) -> Unit,
) {
    val packageName = LocalContext.current.packageName

    SectionCard(title = stringResource(R.string.source_title)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SourceOption(
                label = stringResource(R.string.source_local),
                selected = source == LogSource.LOCAL,
                onClick = { onSourceChange(LogSource.LOCAL) },
                modifier = Modifier.weight(1f),
            )
            SourceOption(
                label = stringResource(R.string.source_remote),
                selected = source == LogSource.REMOTE,
                onClick = { onSourceChange(LogSource.REMOTE) },
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        val local = source == LogSource.LOCAL
        Text(
            text = when {
                !local -> stringResource(R.string.source_remote_hint)
                logsPermission -> stringResource(R.string.source_local_granted)
                else -> stringResource(R.string.source_local_hint)
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (local && !logsPermission) LogAmber else LogTextMuted,
        )

        if (local && !logsPermission) {
            // The one command that turns a nearly empty terminal into the whole system buffer.
            Spacer(modifier = Modifier.height(6.dp))
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Text(
                    text = "adb shell pm grant $packageName android.permission.READ_LOGS",
                    fontFamily = TerminalFontFamily,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = LogTextMuted,
                )
            }
        }
    }
}

@Composable
private fun SourceOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = if (selected) LogPrimary else LogTextMuted
    Box(
        modifier = modifier
            .height(44.dp)
            .background(if (selected) LogPrimary.copy(alpha = 0.14f) else LogBackground)
            .border(
                width = 1.dp,
                color = if (selected) LogPrimary.copy(alpha = 0.55f) else LogOutline,
                shape = RectangleShape,
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = accent,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The protocol trace of the last attempts: which port was tried, what the daemon answered, why the
 * handshake stopped. Without it a failed Wi-Fi connection is a dead end for the user.
 */
@Composable
private fun ConnectionLogCard(log: List<String>, onClear: () -> Unit) {
    SectionCard(
        title = stringResource(R.string.connection_log_title),
        subtitle = if (log.isEmpty()) {
            stringResource(R.string.connection_log_empty)
        } else {
            pluralStringResource(R.plurals.connection_log_count, log.size, log.size)
        },
        action = {
            if (log.isNotEmpty()) {
                LogTextButton(onClick = onClear, contentColor = LogTextMuted) {
                    Text(stringResource(R.string.terminal_action_clear))
                }
            }
        },
    ) {
        if (log.isEmpty()) {
            Text(
                text = stringResource(R.string.connection_log_empty_hint),
                style = MaterialTheme.typography.bodySmall,
                color = LogTextMuted,
            )
            return@SectionCard
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                log.takeLast(LOG_ROWS).forEach { line ->
                    Text(
                        text = line,
                        fontFamily = TerminalFontFamily,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = LogTextMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Newest lines only: the card is a trace, not an archive. */
private const val LOG_ROWS = 12

@Composable
private fun StatusCard(
    state: ConnectUiState,
    onDisconnect: () -> Unit,
    onRunTest: () -> Unit,
) {
    val connection = state.connection
    val accent = when (connection) {
        is AdbConnectionState.Connected -> LogPrimary
        is AdbConnectionState.Failed -> LogRed
        is AdbConnectionState.Connecting, is AdbConnectionState.WaitingForAuthorization -> LogAmber
        else -> LogTextMuted
    }
    val title = when (connection) {
        is AdbConnectionState.Idle -> stringResource(R.string.status_idle)
        is AdbConnectionState.Connecting -> stringResource(R.string.status_connecting)
        is AdbConnectionState.WaitingForAuthorization -> stringResource(R.string.status_waiting_auth)
        is AdbConnectionState.Connected -> stringResource(R.string.status_connected)
        is AdbConnectionState.Disconnected -> stringResource(R.string.status_disconnected)
        is AdbConnectionState.Failed -> stringResource(R.string.status_failed)
    }
    val hint = when (connection) {
        is AdbConnectionState.Idle -> stringResource(R.string.status_idle_hint)
        is AdbConnectionState.Connecting -> stringResource(R.string.status_connecting_hint)
        is AdbConnectionState.WaitingForAuthorization -> stringResource(R.string.status_waiting_auth_hint)
        is AdbConnectionState.Connected -> stringResource(R.string.status_connected_hint)
        is AdbConnectionState.Disconnected -> stringResource(R.string.error_disconnected)
        is AdbConnectionState.Failed -> connection.failure.toUserMessage()
    }
    val busy = state.isBusy ||
        connection is AdbConnectionState.Connecting ||
        connection is AdbConnectionState.WaitingForAuthorization

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RectangleShape,
        color = LogSurface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(accent),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = accent,
                    modifier = Modifier.weight(1f),
                )
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = accent,
                        strokeWidth = 2.dp,
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = LogTextMuted,
            )

            if (connection is AdbConnectionState.Connected) {
                Spacer(modifier = Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LogButton(onClick = onRunTest, enabled = !state.isBusy) {
                        Text(stringResource(R.string.action_run_test))
                    }
                    LogOutlinedButton(onClick = onDisconnect) {
                        Text(stringResource(R.string.action_disconnect))
                    }
                }
            }
        }
    }
}

/**
 * The Wi-Fi transport: wireless debugging on Android 11+ needs a one time pairing, so the card
 * asks for the two endpoints the target displays and the six digit code, in that order.
 */
@Composable
private fun WifiCard(
    wifi: WifiUiState,
    activeLink: LinkKind,
    onAddressChange: (String) -> Unit,
    onPairAddressChange: (String) -> Unit,
    onCodeChange: (String) -> Unit,
    onDiscover: () -> Unit,
    onPair: () -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val connected = wifi.connection is AdbConnectionState.Connected
    val live = connected && activeLink == LinkKind.WIFI

    SectionCard(
        title = stringResource(R.string.wifi_title),
        subtitle = when {
            live -> stringResource(R.string.wifi_in_use)
            connected -> stringResource(R.string.status_connected)
            wifi.connection is AdbConnectionState.Connecting -> stringResource(R.string.status_connecting)
            wifi.connection is AdbConnectionState.Failed -> stringResource(R.string.status_failed)
            else -> null
        },
        action = {
            if (connected) {
                LogTextButton(onClick = onDisconnect, contentColor = LogAmber) {
                    Text(stringResource(R.string.wifi_disconnect))
                }
            } else {
                Badge(
                    text = if (activeLink == LinkKind.USB) {
                        stringResource(R.string.wifi_badge_usb)
                    } else {
                        stringResource(R.string.wifi_badge_wifi)
                    },
                    color = if (activeLink == LinkKind.USB) LogBlue else LogPrimary,
                )
            }
        },
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            WifiField(
                label = stringResource(R.string.wifi_address),
                value = wifi.address,
                placeholder = stringResource(R.string.wifi_address_hint),
                keyboardType = KeyboardType.Uri,
                onValueChange = onAddressChange,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            LogTextButton(onClick = onDiscover, enabled = !wifi.busy) {
                if (wifi.busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = LogPrimary,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Text(stringResource(R.string.wifi_discover))
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Row {
            WifiField(
                label = stringResource(R.string.wifi_pair_address),
                value = wifi.pairAddress,
                placeholder = stringResource(R.string.wifi_address_hint),
                keyboardType = KeyboardType.Uri,
                onValueChange = onPairAddressChange,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            WifiField(
                label = stringResource(R.string.wifi_code),
                value = wifi.code,
                placeholder = stringResource(R.string.wifi_code_hint),
                keyboardType = KeyboardType.NumberPassword,
                onValueChange = onCodeChange,
                modifier = Modifier.width(104.dp),
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LogButton(onClick = onPair, enabled = !wifi.busy) {
                Text(stringResource(R.string.wifi_pair_connect))
            }
            LogOutlinedButton(onClick = onConnect, enabled = !wifi.busy) {
                Text(stringResource(R.string.wifi_connect))
            }
        }

        val failure = (wifi.connection as? AdbConnectionState.Failed)?.failure
        if (failure != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = failure.toUserMessage(),
                style = MaterialTheme.typography.bodySmall,
                color = LogRed,
            )
        }

        val notice = wifi.notice
        if (notice != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(notice.messageRes()),
                style = MaterialTheme.typography.bodySmall,
                color = when (notice) {
                    WifiNotice.PairedAndConnected, WifiNotice.PairSucceeded -> LogPrimary
                    else -> LogAmber
                },
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.wifi_hint_android11),
            style = MaterialTheme.typography.bodySmall,
            color = LogTextMuted,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.wifi_hint_legacy),
            style = MaterialTheme.typography.bodySmall,
            color = LogTextMuted,
        )
    }
}

/** Compact text field: the addresses are long, so a full Material field wastes the page. */
@Composable
private fun WifiField(
    label: String,
    value: String,
    placeholder: String,
    keyboardType: KeyboardType,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            fontSize = 10.sp,
            color = LogTextMuted,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .background(LogBackground)
                .border(1.dp, LogOutline, RectangleShape)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = LogText,
                        fontFamily = TerminalFontFamily,
                        fontSize = 12.sp,
                    ),
                    cursorBrush = SolidColor(LogPrimary),
                    keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (value.isEmpty()) {
                                Text(
                                    text = placeholder,
                                    color = LogTextMuted.copy(alpha = 0.6f),
                                    fontFamily = TerminalFontFamily,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            inner()
                        }
                    },
                )
            }
        }
    }
}

private fun WifiNotice.messageRes(): Int = when (this) {
    WifiNotice.FoundBoth -> R.string.wifi_notice_found_both
    WifiNotice.FoundConnect -> R.string.wifi_notice_found_connect
    WifiNotice.FoundPairing -> R.string.wifi_notice_found_pairing
    WifiNotice.NotFound -> R.string.wifi_notice_not_found
    WifiNotice.PairSucceeded -> R.string.wifi_notice_pair_ok
    WifiNotice.PairedAndConnected -> R.string.wifi_notice_paired_connected
    WifiNotice.PairFailed -> R.string.wifi_notice_pair_failed
    WifiNotice.BadAddress -> R.string.wifi_notice_bad_address
    WifiNotice.CodeRequired -> R.string.wifi_notice_code_required
}

@Composable
private fun NoticeBanner(notice: UiNotice, onDismiss: () -> Unit) {
    val text = when (notice) {
        UiNotice.PermissionDenied -> stringResource(R.string.error_permission)
        UiNotice.CableRemoved -> stringResource(R.string.cable_removed)
        UiNotice.NoAdbInterface -> stringResource(R.string.error_no_adb_interface)
        UiNotice.TestFinished -> stringResource(R.string.test_done)
    }
    val color = when (notice) {
        UiNotice.PermissionDenied -> LogRed
        UiNotice.CableRemoved, UiNotice.NoAdbInterface -> LogAmber
        UiNotice.TestFinished -> LogPrimary
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RectangleShape,
        color = color.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.30f)),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = color,
                modifier = Modifier.weight(1f),
            )
            LogTextButton(onClick = onDismiss, contentColor = color) {
                Text(stringResource(R.string.action_dismiss))
            }
        }
    }
}

@Composable
private fun DevicesCard(
    devices: List<DeviceItem>,
    reports: List<UsbDeviceReport>,
    activeDeviceId: String?,
    connection: AdbConnectionState,
    isBusy: Boolean,
    onConnect: (String) -> Unit,
) {
    SectionCard(
        title = stringResource(R.string.devices_title),
        subtitle = if (devices.isEmpty()) {
            stringResource(R.string.devices_subtitle)
        } else {
            pluralStringResource(R.plurals.devices_count, devices.size, devices.size)
        },
    ) {
        if (devices.isEmpty()) {
            Text(
                text = stringResource(R.string.devices_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = LogText,
            )
            Spacer(modifier = Modifier.height(10.dp))
            TroubleshootingList()
        } else {
            devices.forEachIndexed { index, device ->
                if (index > 0) {
                    HorizontalDivider(color = LogOutline, thickness = 1.dp)
                }
                DeviceRow(
                    device = device,
                    report = reports.firstOrNull { it.deviceId == device.id },
                    isActive = connection is AdbConnectionState.Connected &&
                        device.id == activeDeviceId,
                    isBusy = isBusy,
                    onConnect = onConnect,
                )
            }
        }
    }
}

@Composable
private fun DeviceRow(
    device: DeviceItem,
    report: UsbDeviceReport?,
    isActive: Boolean,
    isBusy: Boolean,
    onConnect: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = device.name,
                style = MaterialTheme.typography.titleSmall,
                color = LogText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (isActive) {
                Text(
                    text = stringResource(R.string.status_connected),
                    style = MaterialTheme.typography.labelLarge,
                    color = LogPrimary,
                )
            } else {
                LogButton(onClick = { onConnect(device.id) }, enabled = !isBusy) {
                    Text(stringResource(R.string.action_connect))
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = device.vidPid,
                    fontFamily = TerminalFontFamily,
                    fontSize = 11.sp,
                    color = LogTextMuted,
                )
                if (report != null) {
                    Text(
                        text = "class=${"%02X".format(report.deviceClass)}",
                        fontFamily = TerminalFontFamily,
                        fontSize = 11.sp,
                        color = LogTextMuted,
                    )
                }
                Badge(
                    text = stringResource(R.string.device_adb_badge),
                    color = LogPrimary,
                )
                if (!device.hasPermission) {
                    Badge(
                        text = stringResource(R.string.diagnostics_permission_missing),
                        color = LogAmber,
                    )
                }
            }
        }

        report?.interfaces?.forEach { usbInterface ->
            InterfaceRow(usbInterface)
        }
    }
}

@Composable
private fun InterfaceRow(usbInterface: UsbInterfaceInfo) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier = Modifier.padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "#${usbInterface.index} ${usbInterface.triple}",
                fontFamily = TerminalFontFamily,
                fontSize = 10.sp,
                color = if (usbInterface.isAdb) LogPrimary else LogTextMuted,
            )
            if (usbInterface.isAdb) {
                Badge(text = stringResource(R.string.device_adb_badge), color = LogPrimary)
            }
            if (usbInterface.endpoints.isNotEmpty()) {
                Text(
                    text = pluralStringResource(
                        R.plurals.diagnostics_endpoints,
                        usbInterface.endpoints.size,
                        usbInterface.endpoints.size,
                    ),
                    fontFamily = TerminalFontFamily,
                    fontSize = 10.sp,
                    color = LogTextMuted,
                )
            }
        }
    }
}

@Composable
private fun DeviceInfoCard(info: DeviceInfo) {
    SectionCard(title = stringResource(R.string.device_info_title)) {
        InfoRow(R.string.device_info_manufacturer, info.manufacturer)
        InfoRow(R.string.device_info_model, info.model)
        InfoRow(R.string.device_info_android, info.androidVersion)
        InfoRow(R.string.device_info_sdk, info.sdk)
        InfoRow(R.string.device_info_serial, info.serial)
    }
}

@Composable
private fun InfoRow(labelRes: Int, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.bodySmall,
            color = LogTextMuted,
            modifier = Modifier.width(80.dp),
        )
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = LogText,
                fontFamily = TerminalFontFamily,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Host facts and handshake milestones: the "why is nothing happening" card. */
@Composable
private fun LinkCard(state: ConnectUiState, report: com.logbridge.usb.HostReport?) {
    SectionCard(title = stringResource(R.string.diagnostics_host_title)) {
        if (report == null) {
            Text(
                text = stringResource(R.string.diagnostics_loading),
                style = MaterialTheme.typography.bodySmall,
                color = LogTextMuted,
            )
            return@SectionCard
        }

        FlagRow(
            label = stringResource(R.string.diagnostics_host_feature),
            value = report.hostFeature,
            positiveText = stringResource(R.string.diagnostics_yes),
            negativeText = stringResource(R.string.diagnostics_no),
        )
        ValueRow(stringResource(R.string.diagnostics_host_device), report.model)
        ValueRow(
            stringResource(R.string.diagnostics_host_android),
            "${report.androidRelease} / API ${report.sdkInt}",
        )
        ValueRow(
            stringResource(R.string.diagnostics_host_adb_count),
            report.adbDeviceCount.toString(),
            highlight = report.adbDeviceCount > 0,
        )

        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider(color = LogOutline, thickness = 1.dp)
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.diagnostics_steps_title),
            style = MaterialTheme.typography.titleSmall,
            color = LogText,
        )
        Spacer(modifier = Modifier.height(4.dp))
        if (state.handshakeSteps.isEmpty()) {
            Text(
                text = stringResource(R.string.diagnostics_steps_empty),
                style = MaterialTheme.typography.bodySmall,
                color = LogTextMuted,
            )
        } else {
            HandshakeStep.entries.forEach { step ->
                StepRow(step = step, done = step in state.handshakeSteps)
            }
        }

        if (report.adbDeviceCount == 0) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.diagnostics_no_adb_hint),
                style = MaterialTheme.typography.bodySmall,
                color = LogAmber,
            )
        }
    }
}

@Composable
private fun StepRow(step: HandshakeStep, done: Boolean) {
    val color = if (done) LogPrimary else LogTextMuted
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (done) color else Color.Transparent)
                .border(1.dp, color, CircleShape),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = stringResource(step.labelRes()),
            style = MaterialTheme.typography.bodySmall,
            color = if (done) LogText else LogTextMuted,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(
                if (done) R.string.diagnostics_step_done else R.string.diagnostics_step_pending,
            ),
            style = MaterialTheme.typography.labelSmall,
            color = color,
        )
    }
}

@Composable
private fun FlagRow(
    label: String,
    value: Boolean,
    positiveText: String,
    negativeText: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = LogTextMuted,
            modifier = Modifier.width(130.dp),
        )
        Text(
            text = if (value) positiveText else negativeText,
            style = MaterialTheme.typography.bodySmall,
            color = if (value) LogPrimary else LogRed,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun ValueRow(label: String, value: String, highlight: Boolean = false) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = LogTextMuted,
            modifier = Modifier.width(130.dp),
        )
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = if (highlight) LogBlue else LogText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Badge(text: String, color: Color) {
    Text(
        text = text,
        fontFamily = TerminalFontFamily,
        fontSize = 10.sp,
        color = color,
        modifier = Modifier
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 7.dp, vertical = 3.dp),
    )
}

@Composable
private fun AdbFailure.toUserMessage(): String = when (this) {
    is AdbFailure.Unauthorized -> stringResource(R.string.error_unauthorized)
    is AdbFailure.PermissionDenied -> stringResource(R.string.error_permission)
    is AdbFailure.Disconnected -> stringResource(R.string.error_disconnected)
    is AdbFailure.Timeout -> stringResource(R.string.error_timeout)
    is AdbFailure.Protocol -> stringResource(R.string.error_protocol)
    is AdbFailure.StreamRejected -> stringResource(R.string.error_rejected)
    is AdbFailure.NoAdbInterface -> stringResource(R.string.error_no_adb_interface)
    is AdbFailure.PairingRequired -> stringResource(R.string.error_pairing_required)
}

private fun HandshakeStep.labelRes(): Int = when (this) {
    HandshakeStep.CONNECT -> R.string.step_connect
    HandshakeStep.CNXN_SENT -> R.string.step_cnxn_sent
    HandshakeStep.AUTH_SIGNATURE -> R.string.step_auth_signature
    HandshakeStep.AUTH_PUBLIC_KEY -> R.string.step_auth_public_key
    HandshakeStep.CNXN_RECEIVED -> R.string.step_cnxn_received
    HandshakeStep.READY -> R.string.step_ready
    HandshakeStep.SERVICE_OPENED -> R.string.step_service_opened
}
