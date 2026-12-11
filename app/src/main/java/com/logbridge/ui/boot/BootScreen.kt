package com.logbridge.ui.boot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.logbridge.R
import com.logbridge.ui.components.LogOutlinedButton
import com.logbridge.ui.theme.LogPrimary
import com.logbridge.ui.theme.LogTextMuted
import com.logbridge.ui.theme.TerminalBackground
import com.logbridge.ui.theme.TerminalFontFamily
import com.logbridge.ui.theme.TerminalText
import kotlinx.coroutines.delay

/**
 * The first thing the app shows: a character globe spinning at the top, a short boot log under it,
 * and then a question typed out one character at a time.
 *
 * The screen exists to be answered, so the input is a real text field rather than a pair of
 * dialogs — the keyboard is raised as soon as the question has finished typing, and the two
 * buttons below it are only there for a device whose keyboard refuses to appear.
 */
@Composable
fun BootScreen(
    onStart: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val prompt = stringResource(R.string.boot_prompt)
    val okLabel = stringResource(R.string.boot_ok)
    val lines = listOf(
        stringResource(R.string.boot_line_bridge),
        stringResource(R.string.boot_line_coast),
        stringResource(R.string.boot_line_link),
    )

    // The boot log reveals itself line by line, and the question only starts typing once the log
    // is complete, so the screen reads top to bottom the way a terminal would print it.
    var revealed by remember { mutableIntStateOf(0) }
    LaunchedEffect(lines.size) {
        while (revealed < lines.size) {
            delay(LINE_DELAY_MS)
            revealed++
        }
    }

    var typed by remember(prompt) { mutableIntStateOf(0) }
    LaunchedEffect(revealed, prompt) {
        if (revealed < lines.size) return@LaunchedEffect
        while (typed < prompt.length) {
            delay(TYPE_DELAY_MS)
            typed++
        }
    }
    val promptDone = typed == prompt.length

    var input by remember { mutableStateOf("") }
    var accepted by remember { mutableStateOf(false) }

    // Both the keyboard and the two buttons funnel through here, so a double answer (a tap while
    // the last keystroke is still being delivered) cannot start the app twice.
    fun decide(answer: String) {
        if (accepted) return
        when (answer.trim().lowercase()) {
            "y" -> {
                accepted = true
                onStart()
            }

            "n" -> {
                accepted = true
                onExit()
            }
        }
    }

    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(promptDone) {
        if (!promptDone) return@LaunchedEffect
        focusRequester.requestFocus()
        keyboard?.show()
    }

    val mono = TextStyle(
        fontFamily = TerminalFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp,
    )

    Column(
        modifier = modifier
            .background(TerminalBackground)
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The globe is given whatever height is left over and draws itself centred inside that
        // box, so opening the keyboard shrinks it instead of pushing the question off screen.
        // The caller pads for WindowInsets.safeDrawing, which already includes the keyboard — an
        // extra imePadding() here would push everything up by twice the keyboard height.
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            TypeGlobe(modifier = Modifier.fillMaxSize())
        }

        Column(
            modifier = Modifier
                .widthIn(max = CONTENT_MAX_WIDTH)
                .fillMaxWidth()
                .heightIn(min = LOG_BLOCK_MIN_HEIGHT),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            lines.take(revealed).forEach { line ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "· $line",
                        style = mono.copy(fontSize = 13.sp),
                        color = LogTextMuted,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = okLabel,
                        style = mono.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                        color = LogPrimary,
                    )
                }
            }
        }

        Spacer(Modifier.height(18.dp))

        Column(
            modifier = Modifier
                .widthIn(max = CONTENT_MAX_WIDTH)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = prompt.take(typed),
                style = mono.copy(fontSize = 15.sp),
                color = TerminalText,
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = ">",
                    style = mono.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                    color = LogPrimary,
                )
                Spacer(Modifier.width(10.dp))
                BasicTextField(
                    value = input,
                    onValueChange = { raw ->
                        if (raw.isEmpty()) {
                            input = ""
                        } else {
                            // One keypress is the whole answer; anything longer is a paste or a
                            // repeat, so only the last character is looked at.
                            val answer = raw.last().toString()
                            input = answer
                            decide(answer)
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester),
                    enabled = !accepted,
                    singleLine = true,
                    textStyle = mono.copy(fontSize = 15.sp, color = LogPrimary),
                    cursorBrush = SolidColor(LogPrimary),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Ascii,
                        capitalization = KeyboardCapitalization.None,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { decide(input) }),
                )
            }
        }

        Spacer(Modifier.height(22.dp))

        Row(
            modifier = Modifier.widthIn(max = CONTENT_MAX_WIDTH),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LogOutlinedButton(
                onClick = { decide("y") },
                modifier = Modifier.width(ANSWER_WIDTH),
            ) {
                Text(
                    text = stringResource(R.string.boot_key_yes),
                    style = mono.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                )
            }
            LogOutlinedButton(
                onClick = { decide("n") },
                modifier = Modifier.width(ANSWER_WIDTH),
            ) {
                Text(
                    text = stringResource(R.string.boot_key_no),
                    style = mono.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // Its own line rather than beside the buttons: at 360dp the two buttons plus this sentence
        // do not fit side by side, and a wrapped hint under a button reads as part of it.
        Text(
            text = stringResource(R.string.boot_hint),
            style = mono.copy(fontSize = 11.sp),
            color = LogTextMuted,
        )

        Spacer(Modifier.height(28.dp))
    }
}

private val CONTENT_MAX_WIDTH = 420.dp
private val ANSWER_WIDTH = 64.dp

/** Tall enough for the longest boot log, so revealing a line does not shift the question. */
private val LOG_BLOCK_MIN_HEIGHT = 74.dp

private const val LINE_DELAY_MS = 260L
private const val TYPE_DELAY_MS = 46L
