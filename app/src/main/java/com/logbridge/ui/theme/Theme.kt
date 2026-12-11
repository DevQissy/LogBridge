package com.logbridge.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember

/**
 * Maps the palette onto the Material roles the stock components read.
 *
 * Starting from the platform default scheme of the right polarity keeps the roles this app never
 * touches (surface containers, inverse surfaces) sane in both themes.
 */
private fun colorSchemeFor(palette: LogPalette, dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = palette.primary,
        onPrimary = palette.onAccent,
        primaryContainer = palette.primaryDim,
        onPrimaryContainer = palette.text,
        secondary = palette.blue,
        onSecondary = palette.onAccent,
        tertiary = palette.amber,
        background = palette.background,
        onBackground = palette.text,
        surface = palette.surface,
        onSurface = palette.text,
        surfaceVariant = palette.surfaceElevated,
        onSurfaceVariant = palette.textMuted,
        outline = palette.outline,
        outlineVariant = palette.outline,
        error = palette.red,
        onError = palette.onAccent,
    )
}

/**
 * Follows the Android theme. There is deliberately no in-app switch: the palette, the system bar
 * icons and the terminal all derive from the same setting, so the app can never end up lighter
 * than the notification shade above it.
 *
 * Dynamic colour stays off in both modes so a screenshot of a log looks the same on every device.
 */
@Composable
fun LogBridgeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkPalette else LightPalette
    val colorScheme = remember(darkTheme) { colorSchemeFor(palette, darkTheme) }

    CompositionLocalProvider(LocalLogPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = LogBridgeTypography,
            content = content,
        )
    }
}
