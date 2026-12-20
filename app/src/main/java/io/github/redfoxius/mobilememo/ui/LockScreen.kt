package io.github.redfoxius.mobilememo.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.redfoxius.mobilememo.R
import io.github.redfoxius.mobilememo.security.Vault

@Composable
fun LockScreen(
    state: Vault.State,
    deviceSecure: Boolean,
    /** Ask for the fingerprint as soon as the app is locked (not after the lock button). */
    autoPrompt: Boolean,
    onUnlock: () -> Unit,
    onWipe: () -> Unit,
    /** The lock/unlock event log, for reporting a problem. */
    diagnostics: () -> String = { "" },
) {
    val context = LocalContext.current
    var confirmWipe by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    // Survives rotation, so the prompt is not shown twice.
    var autoPrompted by rememberSaveable { mutableStateOf(false) }

    // Ask right away once locking has finished (the database must be closed first).
    LaunchedEffect(state) {
        if (!autoPrompted && autoPrompt && deviceSecure && state == Vault.State.Locked) {
            autoPrompted = true
            onUnlock()
        }
    }

    Surface(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                Icons.Outlined.Lock,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(24.dp))
            Text(stringResource(R.string.lock_title), style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.lock_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(32.dp))

            val failure = (state as? Vault.State.Failed)?.reason
            when {
                !deviceSecure -> {
                    Message(stringResource(R.string.lock_no_screen_lock))
                    Button(onClick = {
                        context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                    }) { Text(stringResource(R.string.lock_open_settings)) }
                }
                state == Vault.State.Unlocking || state == Vault.State.Locking -> CircularProgressIndicator()
                failure == Vault.FailureReason.KEY_INVALIDATED -> {
                    Message(stringResource(R.string.lock_key_invalidated))
                    Button(onClick = { confirmWipe = true }) { Text(stringResource(R.string.lock_wipe)) }
                }
                else -> {
                    when (failure) {
                        Vault.FailureReason.AUTH_REJECTED -> Message(stringResource(R.string.lock_auth_rejected))
                        Vault.FailureReason.UNKNOWN -> Message(stringResource(R.string.lock_unknown_error))
                        else -> Unit
                    }
                    Button(onClick = onUnlock) {
                        Icon(Icons.Filled.Fingerprint, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text(stringResource(R.string.lock_unlock))
                    }
                    if (failure == Vault.FailureReason.UNKNOWN) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = { confirmWipe = true }) {
                            Text(stringResource(R.string.lock_wipe))
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            TextButton(onClick = { showDiagnostics = true }) {
                Text(stringResource(R.string.diagnostics_title), style = MaterialTheme.typography.labelMedium)
            }
        }
    }

    if (showDiagnostics) {
        val report = remember { diagnostics() }
        AlertDialog(
            onDismissRequest = { showDiagnostics = false },
            title = { Text(stringResource(R.string.diagnostics_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.diagnostics_hint), style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        report,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    copyToClipboard(context, "Mobile Memo diagnostics", report, sensitive = false)
                    showDiagnostics = false
                }) { Text(stringResource(R.string.action_copy)) }
            },
            dismissButton = {
                TextButton(onClick = { showDiagnostics = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    if (confirmWipe) {
        AlertDialog(
            onDismissRequest = { confirmWipe = false },
            title = { Text(stringResource(R.string.lock_wipe_title)) },
            text = { Text(stringResource(R.string.lock_wipe_text)) },
            confirmButton = {
                TextButton(onClick = { confirmWipe = false; onWipe() }) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmWipe = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun Message(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(bottom = 16.dp),
    )
}
