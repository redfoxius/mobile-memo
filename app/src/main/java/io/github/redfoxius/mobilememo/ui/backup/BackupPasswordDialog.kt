package io.github.redfoxius.mobilememo.ui.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.redfoxius.mobilememo.R
import io.github.redfoxius.mobilememo.data.BackupCodec

/**
 * Asks for the backup password. For export it must be typed twice and be at least
 * [BackupCodec.MIN_PASSWORD_LENGTH] characters long.
 */
@Composable
fun BackupPasswordDialog(
    forExport: Boolean,
    onSubmit: (CharArray) -> Unit,
    onDismiss: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }

    val tooShort = forExport && password.length < BackupCodec.MIN_PASSWORD_LENGTH
    val mismatch = forExport && repeat.isNotEmpty() && repeat != password
    val canSubmit = password.isNotEmpty() && !tooShort && (!forExport || repeat == password)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(if (forExport) R.string.backup_export_title else R.string.backup_import_title))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(if (forExport) R.string.backup_export_hint else R.string.backup_import_hint),
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.backup_password)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    supportingText = if (tooShort && password.isNotEmpty()) {
                        { Text(stringResource(R.string.backup_password_too_short, BackupCodec.MIN_PASSWORD_LENGTH)) }
                    } else null,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (forExport) {
                    OutlinedTextField(
                        value = repeat,
                        onValueChange = { repeat = it },
                        label = { Text(stringResource(R.string.backup_password_repeat)) },
                        singleLine = true,
                        isError = mismatch,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        supportingText = if (mismatch) {
                            { Text(stringResource(R.string.backup_password_mismatch)) }
                        } else null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSubmit(password.toCharArray()) }, enabled = canSubmit) {
                Text(stringResource(if (forExport) R.string.backup_choose_file else R.string.backup_import_action))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
