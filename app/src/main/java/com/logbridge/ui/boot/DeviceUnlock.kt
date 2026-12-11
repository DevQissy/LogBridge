package com.logbridge.ui.boot

import android.app.Activity
import android.app.KeyguardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.logbridge.R

/**
 * Asks for the phone's own lock screen credential before the app opens.
 *
 * This deliberately uses the platform's confirm-credential screen instead of a biometric prompt:
 * the requirement is the *device* password, not a fingerprint, and `KeyguardManager` shows exactly
 * the PIN / pattern / password the user already unlocks the phone with — no new dependency, and no
 * activity base class to change (androidx.biometric's prompt requires a FragmentActivity).
 *
 * [onUnavailable] fires when the phone has no screen lock at all. There is nothing to verify in
 * that case, so the caller is told rather than being quietly let through.
 *
 * @return a function that shows the prompt; safe to call repeatedly.
 */
@Composable
internal fun rememberDeviceUnlock(
    onUnlocked: () -> Unit,
    onCancelled: () -> Unit,
    onUnavailable: () -> Unit,
): () -> Unit {
    val context = LocalContext.current

    // The callbacks are new lambdas on every recomposition; the launcher is not. Reading them
    // through these keeps the launcher's callback from calling into a stale composition.
    val currentOnUnlocked by rememberUpdatedState(onUnlocked)
    val currentOnCancelled by rememberUpdatedState(onCancelled)
    val currentOnUnavailable by rememberUpdatedState(onUnavailable)

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            currentOnUnlocked()
        } else {
            // Back, or a wrong credential entered too many times: both come back as cancelled.
            currentOnCancelled()
        }
    }

    val title = stringResource(R.string.unlock_title)
    val body = stringResource(R.string.unlock_body)

    return remember(context, launcher, title, body) {
        {
            val keyguard = context.getSystemService(KeyguardManager::class.java)
            // createConfirmDeviceCredentialIntent returns null on a device with no credential set,
            // so the isDeviceSecure check and the null check guard the same condition from two
            // sides — some OEM builds answer one but not the other.
            val intent = if (keyguard != null && keyguard.isDeviceSecure) {
                keyguard.createConfirmDeviceCredentialIntent(title, body)
            } else {
                null
            }
            if (intent == null) currentOnUnavailable() else launcher.launch(intent)
        }
    }
}
