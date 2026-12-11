package com.logbridge.ui.terminal

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.logbridge.R
import com.logbridge.adb.AdbConnectionState
import com.logbridge.adb.LinkKind
import com.logbridge.log.CaptureState
import com.logbridge.log.CaptureStats
import com.logbridge.log.EntryKind
import com.logbridge.log.LogEntry
import com.logbridge.log.LogFilter
import com.logbridge.log.LogLevel
import com.logbridge.ui.theme.LogAmber
import com.logbridge.ui.theme.LogBlue
import com.logbridge.ui.theme.LogOutline
import com.logbridge.ui.theme.LogPrimary
import com.logbridge.ui.theme.LogRed
import com.logbridge.ui.theme.LogSurface
import com.logbridge.ui.theme.LogTextMuted
import com.logbridge.ui.theme.TerminalFontFamily
import com.logbridge.ui.theme.TerminalBackground

/**
 * The terminal, full screen, in the spirit of Termux.
 *
 * The log owns the screen; every control sits in one strip at the bottom, where a thumb reaches
 * it. Rows are composed lazily and the newest line is pinned to the bottom, so thousands of lines
 * per second stay readable.
 */
@Composable
fun TerminalScreen(
    entries: List<LogEntry>,
    capture: CaptureState,
    stats: CaptureStats,
    filter: LogFilter,
    connection: AdbConnectionState,
    activeLink: LinkKind,
    autoScroll: Boolean,
    onAutoScrollChange: (Boolean) -> Unit,
    saveState: SaveUiState,
    onStart: () -> Unit,
    onTogglePause: () -> Unit,
    onClear: () -> Unit,
    onFilterChange: ((LogFilter) -> LogFilter) -> Unit,
    onRequestSave: () -> Unit,
    onConfirmSave: () -> Unit,
    onStorageDenied: () -> Unit,
    onDismissSave: () -> Unit,
    onOpenConnection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val connected = connection is AdbConnectionState.Connected

    var filtersOpen by rememberSaveable { mutableStateOf(false) }
    var packageText by rememberSaveable { mutableStateOf(filter.packageName) }
    var tagText by rememberSaveable { mutableStateOf(filter.tag) }
    var queryText by rememberSaveable { mutableStateOf(filter.query) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(TerminalBackground),
    ) {
        TerminalList(
            entries = entries,
            filter = filter,
            connected = connected,
            autoScroll = autoScroll,
            onScrollAway = { onAutoScrollChange(false) },
            onOpenConnection = onOpenConnection,
            modifier = Modifier.weight(1f),
        )

        if (capture is CaptureState.Paused) {
            Text(
                text = stringResource(
                    R.string.terminal_paused_note,
                    formatCount(stats.skippedLines),
                ),
                color = LogAmber,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(LogAmber.copy(alpha = 0.12f))
                    .padding(horizontal = 10.dp, vertical = 3.dp),
            )
        }

        if (filtersOpen) {
            FilterPanel(
                filter = filter,
                packageText = packageText,
                onPackageChange = { value ->
                    packageText = value
                    onFilterChange { it.copy(packageName = value) }
                },
                tagText = tagText,
                onTagChange = { value ->
                    tagText = value
                    onFilterChange { it.copy(tag = value) }
                },
                queryText = queryText,
                onQueryChange = { value ->
                    queryText = value
                    onFilterChange { it.copy(query = value) }
                },
                onLevelChange = { level -> onFilterChange { it.copy(minLevel = level) } },
                onCrashesChange = { only -> onFilterChange { it.copy(crashesOnly = only) } },
                onReset = {
                    packageText = ""
                    tagText = ""
                    queryText = ""
                    onFilterChange { LogFilter() }
                },
            )
        }

        TerminalBar(
            connected = connected,
            activeLink = activeLink,
            capture = capture,
            filtersOpen = filtersOpen,
            filterActive = !filter.isIdentity,
            // Enabled whenever there is anything to write, even if a filter hides every line.
            canSave = stats.receivedLines > 0,
            onTogglePause = onTogglePause,
            onStart = onStart,
            onToggleFilters = { filtersOpen = !filtersOpen },
            onSave = onRequestSave,
            onClear = onClear,
            onOpenConnection = onOpenConnection,
        )
    }

    // Android 8 and 9 need WRITE_EXTERNAL_STORAGE to write into Download/; 10+ uses MediaStore.
    val context = LocalContext.current
    val storagePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) onConfirmSave() else onStorageDenied() }

    SaveLogDialog(
        state = saveState,
        onConfirm = {
            if (needsLegacyStoragePermission(context)) {
                storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else {
                onConfirmSave()
            }
        },
        onDismiss = onDismissSave,
    )
}

@Composable
private fun TerminalBar(
    connected: Boolean,
    activeLink: LinkKind,
    capture: CaptureState,
    filtersOpen: Boolean,
    filterActive: Boolean,
    canSave: Boolean,
    onTogglePause: () -> Unit,
    onStart: () -> Unit,
    onToggleFilters: () -> Unit,
    onSave: () -> Unit,
    onClear: () -> Unit,
    onOpenConnection: () -> Unit,
) {
    val (statusLabel, accent) = when {
        !connected -> stringResource(R.string.terminal_status_no_device) to LogRed
        capture is CaptureState.Running -> stringResource(R.string.terminal_status_running) to LogPrimary
        capture is CaptureState.Starting -> stringResource(R.string.terminal_status_starting) to LogAmber
        capture is CaptureState.Paused -> stringResource(R.string.terminal_status_paused) to LogAmber
        capture is CaptureState.Failed -> stringResource(R.string.terminal_status_failed) to LogRed
        capture is CaptureState.Stopped -> stringResource(R.string.terminal_status_stopped) to LogTextMuted
        else -> stringResource(R.string.terminal_status_idle) to LogTextMuted
    }
    val label = if (connected) {
        val transport = when (activeLink) {
            LinkKind.WIFI -> stringResource(R.string.wifi_badge_wifi)
            LinkKind.USB -> stringResource(R.string.wifi_badge_usb)
            LinkKind.LOCAL -> stringResource(R.string.source_local)
        }
        "$statusLabel · $transport"
    } else {
        statusLabel
    }

    Column {
        HorizontalDivider(color = LogOutline, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .background(LogSurface)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(
                    if (connected) R.drawable.connected else R.drawable.disconnected,
                ),
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(7.dp))
            Text(
                text = label,
                color = accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            if (capture is CaptureState.Paused) {
                BarButton(R.drawable.play, R.string.terminal_action_resume, LogPrimary, onTogglePause)
            } else if (capture.isActive) {
                BarButton(R.drawable.pause, R.string.terminal_action_pause, LogAmber, onTogglePause)
            } else {
                BarButton(
                    iconRes = R.drawable.play,
                    descriptionRes = R.string.terminal_action_start,
                    tint = if (connected) LogPrimary else LogTextMuted,
                    onClick = onStart,
                    enabled = connected,
                )
            }

            BarButton(
                iconRes = R.drawable.save,
                descriptionRes = R.string.terminal_action_save,
                tint = if (canSave) LogPrimary else LogTextMuted,
                onClick = onSave,
                enabled = canSave,
            )

            BarButton(
                iconRes = R.drawable.trash,
                descriptionRes = R.string.terminal_action_clear,
                tint = LogTextMuted,
                onClick = onClear,
            )

            BarButton(
                iconRes = R.drawable.ic_tune,
                descriptionRes = R.string.terminal_action_connection,
                tint = LogTextMuted,
                onClick = onOpenConnection,
            )

            // The filter toggle keeps the Material glyph: it is not a terminal action but a view
            // of the log itself.
            IconButton(
                onClick = onToggleFilters,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = stringResource(R.string.terminal_action_filters),
                    tint = if (filtersOpen || filterActive) LogPrimary else LogTextMuted,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun BarButton(
    iconRes: Int,
    descriptionRes: Int,
    tint: Color,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(40.dp),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = stringResource(descriptionRes),
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun TerminalList(
    entries: List<LogEntry>,
    filter: LogFilter,
    connected: Boolean,
    autoScroll: Boolean,
    onScrollAway: () -> Unit,
    onOpenConnection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()

    // Newest line is item 0 (reverseLayout), so "follow the tail" is a scroll to the top. The
    // effect is keyed on the newest id, not on the size: at the 20 000 line cap the size stops
    // changing while lines keep arriving.
    LaunchedEffect(entries.lastOrNull()?.id, autoScroll) {
        if (autoScroll && entries.isNotEmpty()) listState.scrollToItem(0)
    }

    // Scrolling up means the user wants to read; stop yanking them back to the tail.
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.isScrollInProgress }
            .collect { (index, scrolling) ->
                if (scrolling && index > 2) onScrollAway()
            }
    }

    Box(modifier = modifier.fillMaxWidth().background(TerminalBackground)) {
        // Log output is always left to right, even inside the Persian RTL screen.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            ) {
                items(
                    count = entries.size,
                    key = { index -> entries[entries.lastIndex - index].id },
                ) { index ->
                    TerminalLine(entries[entries.lastIndex - index])
                }
            }
        }

        if (entries.isEmpty()) {
            // An active filter that hides everything is not the same thing as "no data yet";
            // saying "waiting for the device" there would send the user chasing the cable.
            if (filter.isIdentity) {
                Motd(
                    connected = connected,
                    onOpenConnection = onOpenConnection,
                    modifier = Modifier.align(Alignment.TopStart),
                )
            } else {
                FilteredEmpty(
                    filter = filter,
                    modifier = Modifier.align(Alignment.TopStart),
                )
            }
        }
    }
}

@Composable
private fun TerminalLine(entry: LogEntry) {
    Text(
        text = entry.raw,
        color = entryColor(entry),
        fontFamily = TerminalFontFamily,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        fontWeight = if (entry.kind == EntryKind.LOGCAT && entry.isCrash) {
            FontWeight.Medium
        } else {
            FontWeight.Normal
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun FilteredEmpty(filter: LogFilter, modifier: Modifier = Modifier) {
    val text = if (filter.packageName.isNotBlank() && filter.pids.isEmpty()) {
        stringResource(R.string.terminal_empty_package, filter.packageName)
    } else {
        stringResource(R.string.terminal_empty_filtered)
    }
    Text(
        text = text,
        color = LogAmber,
        fontFamily = TerminalFontFamily,
        fontSize = 11.sp,
        lineHeight = 17.sp,
        modifier = modifier.padding(14.dp),
    )
}

@Composable
private fun Motd(
    connected: Boolean,
    onOpenConnection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.padding(14.dp)) {
        Text(
            text = stringResource(R.string.terminal_motd_title),
            color = LogPrimary,
            fontFamily = TerminalFontFamily,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.terminal_motd_buffers),
            color = LogTextMuted,
            fontFamily = TerminalFontFamily,
            fontSize = 11.sp,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = if (connected) {
                stringResource(R.string.terminal_motd_waiting)
            } else {
                stringResource(R.string.terminal_motd_connect)
            },
            color = if (connected) LogAmber else LogTextMuted,
            fontSize = 12.sp,
        )
        if (!connected) {
            Spacer(modifier = Modifier.height(12.dp))
            TerminalKey(
                label = stringResource(R.string.terminal_action_connect),
                onClick = onOpenConnection,
                selected = true,
            )
        }
    }
}

/** Colours follow the logcat convention used by every IDE. */
@Composable
private fun entryColor(entry: LogEntry): Color = when (entry.kind) {
    EntryKind.SYSTEM -> LogPrimary
    EntryKind.LOGCAT -> when {
        entry.isCrash -> LogRed
        entry.level == LogLevel.VERBOSE -> LogTextMuted
        entry.level == LogLevel.DEBUG -> LogBlue
        entry.level == LogLevel.INFO -> LogPrimary
        entry.level == LogLevel.WARN -> LogAmber
        else -> LogRed
    }
}

private fun formatCount(value: Long): String = String.format(java.util.Locale.US, "%,d", value)

/** True only on Android 8 and 9, where Downloads is a plain folder that needs a permission. */
private fun needsLegacyStoragePermission(context: android.content.Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) != PackageManager.PERMISSION_GRANTED
