package com.logbridge.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.logbridge.R
import com.logbridge.ui.theme.LogAmber
import com.logbridge.ui.theme.LogTextMuted

/**
 * The five things that actually decide whether this phone sees an ADB device.
 *
 * Shared by the connect screen (empty state) and the diagnostics screen.
 */
@Composable
fun TroubleshootingList(modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.troubleshoot_title),
            style = MaterialTheme.typography.titleSmall,
            color = LogAmber,
        )
        Spacer(modifier = Modifier.height(8.dp))

        listOf(
            R.string.troubleshoot_swap_cable,
            R.string.troubleshoot_usb_control,
            R.string.troubleshoot_otg,
            R.string.troubleshoot_usb_debugging,
            R.string.troubleshoot_autoblocker,
        ).forEach { textRes ->
            Text(
                text = stringResource(textRes),
                style = MaterialTheme.typography.bodySmall,
                color = LogTextMuted,
            )
            Spacer(modifier = Modifier.height(6.dp))
        }

        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = stringResource(R.string.troubleshoot_role_note),
            style = MaterialTheme.typography.bodySmall,
            color = LogAmber,
        )
    }
}
