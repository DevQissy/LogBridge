package com.logbridge.ui.terminal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import com.logbridge.R
import com.logbridge.ui.components.LogButton
import com.logbridge.ui.components.LogOutlinedButton
import com.logbridge.ui.components.LogTextButton
import com.logbridge.ui.theme.LogPrimary
import com.logbridge.ui.theme.LogRed
import com.logbridge.ui.theme.LogSurface
import com.logbridge.ui.theme.LogText
import com.logbridge.ui.theme.LogTextMuted
import com.logbridge.ui.theme.TerminalFontFamily
import java.util.Locale

/**
 * Two step save dialog: first the question (with the exact number of lines), then the result —
 * with the spinner living inside the same dialog while the file is being written, so the user
 * never loses the context of what is happening.
 */
@Composable
fun SaveLogDialog(
    state: SaveUiState,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (state is SaveUiState.Hidden) return

    val busy = state is SaveUiState.Writing

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        shape = RectangleShape,
        containerColor = LogSurface,
        titleContentColor = LogText,
        textContentColor = LogTextMuted,
        title = {
            Text(
                text = when (state) {
                    is SaveUiState.Confirm -> stringResource(
                        R.string.save_title,
                        formatCount(state.lines),
                    )

                    is SaveUiState.Writing -> stringResource(
                        R.string.save_title,
                        formatCount(state.lines),
                    )

                    is SaveUiState.Done -> stringResource(R.string.save_done_title)
                    is SaveUiState.Failed -> stringResource(R.string.save_failed_title)
                    SaveUiState.Hidden -> ""
                },
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
            )
        },
        text = {
            when (state) {
                is SaveUiState.Confirm -> Text(
                    text = stringResource(R.string.save_question),
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )

                is SaveUiState.Writing -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = LogPrimary,
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = stringResource(R.string.save_writing),
                        fontSize = 13.sp,
                    )
                }

                is SaveUiState.Done -> Column {
                    Text(
                        text = stringResource(R.string.save_done_body, formatCount(state.lines)),
                        fontSize = 13.sp,
                        color = LogText,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(
                            text = state.path,
                            fontFamily = TerminalFontFamily,
                            fontSize = 11.sp,
                            color = LogPrimary,
                        )
                    }
                }

                is SaveUiState.Failed -> Text(
                    text = state.message,
                    fontSize = 13.sp,
                    color = LogRed,
                )

                SaveUiState.Hidden -> Unit
            }
        },
        confirmButton = {
            when (state) {
                is SaveUiState.Confirm -> LogTextButton(onClick = onConfirm) {
                    Text(stringResource(R.string.save_yes), color = LogPrimary)
                }

                is SaveUiState.Writing -> Unit

                else -> LogTextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.save_ok), color = LogPrimary)
                }
            }
        },
        dismissButton = {
            if (state is SaveUiState.Confirm) {
                LogTextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.save_no), color = LogTextMuted)
                }
            }
        },
    )
}

private fun formatCount(value: Int): String = String.format(Locale.US, "%,d", value)
