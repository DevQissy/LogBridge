package com.logbridge.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val OnAccent = Color(0xFF07120E)

private val LogBridgeColorScheme = darkColorScheme(
    primary = LogPrimary,
    onPrimary = OnAccent,
    primaryContainer = LogPrimaryDim,
    onPrimaryContainer = LogText,
    secondary = LogBlue,
    onSecondary = OnAccent,
    tertiary = LogAmber,
    background = LogBackground,
    onBackground = LogText,
    surface = LogSurface,
    onSurface = LogText,
    surfaceVariant = LogSurfaceElevated,
    onSurfaceVariant = LogTextMuted,
    outline = LogOutline,
    outlineVariant = LogOutline,
    error = LogRed,
    onError = LogBackground,
)

/**
 * The app is dark only. Dynamic colour is intentionally disabled so the terminal look stays
 * identical on every device.
 */
@Composable
fun LogBridgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LogBridgeColorScheme,
        typography = LogBridgeTypography,
        content = content,
    )
}
