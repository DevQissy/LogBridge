package com.logbridge.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Every colour the UI draws with, in one record.
 *
 * The app used to hold the palette as top level constants, which hard-wired it to dark. Two
 * instances now exist — [DarkPalette] and [LightPalette] — and the accessors at the bottom of this
 * file read whichever one the theme installed, so no call site had to change.
 */
@Immutable
data class LogPalette(
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val outline: Color,
    val primary: Color,
    val primaryDim: Color,
    val blue: Color,
    val amber: Color,
    val red: Color,
    val text: Color,
    val textMuted: Color,
    val terminalBackground: Color,
    val terminalText: Color,
    /** Text and icons drawn on top of [primary]; flips with the theme, not with the accent. */
    val onAccent: Color,
)

val DarkPalette = LogPalette(
    background = Color(0xFF070B10),
    surface = Color(0xFF0F1620),
    surfaceElevated = Color(0xFF16202B),
    outline = Color(0xFF243040),
    primary = Color(0xFF35D0A0),
    primaryDim = Color(0xFF1B5F4C),
    blue = Color(0xFF7AA2F7),
    amber = Color(0xFFE0AF68),
    red = Color(0xFFF7768E),
    text = Color(0xFFE6EDF3),
    textMuted = Color(0xFF8B98A5),
    terminalBackground = Color(0xFF04070A),
    terminalText = Color(0xFFC9D4E0),
    onAccent = Color(0xFF07120E),
)

/**
 * The light side is not the dark side inverted: the accent hues are darkened until they clear 4.5:1
 * against a white surface, because the bright teal that reads well on near-black is illegible on
 * paper white.
 */
val LightPalette = LogPalette(
    background = Color(0xFFF6F8FA),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFE9EEF4),
    outline = Color(0xFFC6D0DB),
    primary = Color(0xFF0A7A5A),
    primaryDim = Color(0xFFCDEBE0),
    blue = Color(0xFF2563C9),
    amber = Color(0xFF8A5A00),
    red = Color(0xFFC02A3C),
    text = Color(0xFF0F1720),
    textMuted = Color(0xFF5B6874),
    terminalBackground = Color(0xFFFCFDFE),
    terminalText = Color(0xFF16202B),
    onAccent = Color(0xFFFFFFFF),
)

internal val LocalLogPalette = staticCompositionLocalOf { DarkPalette }

// Read-only accessors: they resolve the palette the theme installed, so a screen keeps saying
// `color = LogText` instead of threading a palette object through every composable.

val LogBackground: Color
    @Composable @ReadOnlyComposable get() = LocalLogPalette.current.background

val LogSurface: Color
    @Composable @ReadOnlyComposable get() = LocalLogPalette.current.surface

val LogSurfaceElevated: Color
    @Composable @ReadOnlyComposable get() = LocalLogPalette.current.surfaceElevated

val LogOutline: Color
    @Composable @ReadOnlyComposable get() = LocalLogPalette.current.outline

val LogPrimary: Color
    @Composable @ReadOnlyComposable get() = LocalLogPalette.current.primary

val LogPrimaryDim: Color
    @Composable @ReadOnlyComposable get() = LocalLogPalette.current.primaryDim

val LogBlue: Color
    @Composable @ReadOnlyComposable get() = LocalLogPalette.current.blue

val LogAmber: Color
    @Composable @ReadOnlyComposable get() = LocalLogPalette.current.amber

val LogRed: Color
    @Composable @ReadOnlyComposable get() = LocalLogPalette.current.red

val LogText: Color
    @Composable @ReadOnlyComposable get() = LocalLogPalette.current.text

val LogTextMuted: Color
    @Composable @ReadOnlyComposable get() = LocalLogPalette.current.textMuted

val TerminalBackground: Color
    @Composable @ReadOnlyComposable get() = LocalLogPalette.current.terminalBackground

val TerminalText: Color
    @Composable @ReadOnlyComposable get() = LocalLogPalette.current.terminalText

val LogOnAccent: Color
    @Composable @ReadOnlyComposable get() = LocalLogPalette.current.onAccent
