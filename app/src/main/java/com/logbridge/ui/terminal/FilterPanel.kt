package com.logbridge.ui.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.logbridge.R
import com.logbridge.log.LogFilter
import com.logbridge.log.LogLevel
import com.logbridge.ui.theme.LogAmber
import com.logbridge.ui.theme.LogOutline
import com.logbridge.ui.theme.LogPrimary
import com.logbridge.ui.theme.TerminalFontFamily
import com.logbridge.ui.theme.LogSurfaceElevated
import com.logbridge.ui.theme.LogTextMuted
import com.logbridge.ui.theme.TerminalBackground
import com.logbridge.ui.theme.TerminalText

/**
 * The filter strip above the terminal.
 *
 * Kept as a compact row of terminal keys instead of Material text fields, so it reads as part of
 * the terminal rather than as a form.
 */
@Composable
fun FilterPanel(
    filter: LogFilter,
    packageText: String,
    onPackageChange: (String) -> Unit,
    tagText: String,
    onTagChange: (String) -> Unit,
    queryText: String,
    onQueryChange: (String) -> Unit,
    onLevelChange: (LogLevel) -> Unit,
    onCrashesChange: (Boolean) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(LogSurfaceElevated)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.filter_level),
                style = MaterialTheme.typography.labelSmall,
                color = LogTextMuted,
            )
            Spacer(modifier = Modifier.width(2.dp))
            LogLevel.entries.forEach { level ->
                TerminalKey(
                    label = level.letter.toString(),
                    selected = filter.minLevel == level,
                    onClick = { onLevelChange(level) },
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            TerminalKey(label = stringResource(R.string.filter_reset), onClick = onReset)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TerminalField(
                value = packageText,
                hintRes = R.string.filter_package_hint,
                onValueChange = onPackageChange,
                modifier = Modifier.weight(1f),
            )
            TerminalField(
                value = tagText,
                hintRes = R.string.filter_tag,
                onValueChange = onTagChange,
                modifier = Modifier.weight(1f),
            )
        }

        if (filter.packageName.isNotBlank() && filter.pids.isEmpty()) {
            Text(
                text = stringResource(R.string.filter_package_pending),
                style = MaterialTheme.typography.labelSmall,
                color = LogAmber,
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            TerminalField(
                value = queryText,
                hintRes = R.string.filter_search,
                onValueChange = onQueryChange,
                modifier = Modifier.weight(1f),
            )
            TerminalKey(
                label = stringResource(R.string.filter_crashes),
                selected = filter.crashesOnly,
                onClick = { onCrashesChange(!filter.crashesOnly) },
            )
        }
    }
}

@Composable
private fun TerminalField(
    value: String,
    hintRes: Int,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Package names and tags are Latin text: inside the RTL screen they must still read (and
    // be typed) left to right, exactly like the log lines below them.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier = modifier
                .height(32.dp)
                .background(TerminalBackground, RectangleShape)
                .border(1.dp, LogOutline, RectangleShape)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(
                    text = stringResource(hintRes),
                    fontFamily = TerminalFontFamily,
                    fontSize = 11.sp,
                    color = LogTextMuted.copy(alpha = 0.65f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = TerminalText,
                    fontFamily = TerminalFontFamily,
                    fontSize = 11.sp,
                ),
                cursorBrush = SolidColor(LogPrimary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** A terminal style key used for the filter chips. */
@Composable
fun TerminalKey(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
) {
    val accent = if (selected) LogPrimary else LogTextMuted
    Box(
        modifier = modifier
            .height(30.dp)
            .background(
                color = if (selected) LogPrimary.copy(alpha = 0.16f) else TerminalBackground,
                shape = RectangleShape,
            )
            .border(
                width = 1.dp,
                color = if (selected) LogPrimary.copy(alpha = 0.55f) else LogOutline,
                shape = RectangleShape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontFamily = TerminalFontFamily,
            fontSize = 11.sp,
            color = accent,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}
