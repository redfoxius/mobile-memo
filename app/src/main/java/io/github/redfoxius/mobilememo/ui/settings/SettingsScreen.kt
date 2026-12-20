package io.github.redfoxius.mobilememo.ui.settings

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.redfoxius.mobilememo.R
import io.github.redfoxius.mobilememo.backup.AutoBackupError
import io.github.redfoxius.mobilememo.backup.AutoBackupResult
import io.github.redfoxius.mobilememo.backup.BackupInterval
import io.github.redfoxius.mobilememo.sync.SyncError
import io.github.redfoxius.mobilememo.sync.SyncResult
import io.github.redfoxius.mobilememo.transfer.ExportFormat
import io.github.redfoxius.mobilememo.transfer.TransferProblem
import io.github.redfoxius.mobilememo.ui.backup.BackupEvent
import io.github.redfoxius.mobilememo.ui.backup.BackupPasswordDialog
import io.github.redfoxius.mobilememo.ui.backup.BackupViewModel
import io.github.redfoxius.mobilememo.ui.backup.PasswordDialog
import io.github.redfoxius.mobilememo.ui.backup.PasswordPrompt
import io.github.redfoxius.mobilememo.ui.relativeTime
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    sync: SyncViewModel,
    autoBackup: AutoBackupViewModel,
    backup: BackupViewModel,
    transfer: TransferViewModel,
    onExternalActivity: () -> Unit,
    onClose: () -> Unit,
) {
    var showAbout by rememberSaveable { mutableStateOf(false) }
    var showLanguage by rememberSaveable { mutableStateOf(false) }
    if (showLanguage) {
        LanguageDialog(
            current = AppLanguage.current(),
            onPick = { language ->
                showLanguage = false
                AppLanguage.set(language)
            },
            onDismiss = { showLanguage = false },
        )
    }
    if (showAbout) {
        AboutScreen(onClose = { showAbout = false })
        return
    }
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val resolver = context.contentResolver
    val snackbar = remember { SnackbarHostState() }

    val config by autoBackup.config.collectAsStateWithLifecycle()
    val autoWorking by autoBackup.working.collectAsStateWithLifecycle()
    val askAutoPassword by autoBackup.passwordPrompt.collectAsStateWithLifecycle()
    val backupWorking by backup.working.collectAsStateWithLifecycle()
    val backupPrompt by backup.prompt.collectAsStateWithLifecycle()
    val transferWorking by transfer.working.collectAsStateWithLifecycle()
    val transferPrompt by transfer.prompt.collectAsStateWithLifecycle()
    val syncConfig by sync.config.collectAsStateWithLifecycle()
    val syncWorking by sync.working.collectAsStateWithLifecycle()
    val askSyncPassword by sync.passwordPrompt.collectAsStateWithLifecycle()
    val working = autoWorking || backupWorking || transferWorking || syncWorking

    // ---- pickers ----
    val syncFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) sync.setFolder(uri)
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) autoBackup.setFolder(uri)
    }
    val backupExportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri -> backup.export(resolver, uri) }
    val backupImportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) backup.onImportFileChosen(uri)
    }
    val transferImportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) transfer.onImportFile(resolver, uri)
    }
    val kdbxExportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ExportFormat.KEEPASS.mimeType),
    ) { uri -> transfer.export(resolver, uri) }
    val bitwardenExportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ExportFormat.BITWARDEN.mimeType),
    ) { uri -> transfer.export(resolver, uri) }

    fun <I> launchExternal(launcher: androidx.activity.result.ActivityResultLauncher<I>, input: I) {
        onExternalActivity()
        launcher.launch(input)
    }

    // ---- results ----
    LaunchedEffect(sync) {
        sync.events.collect { event ->
            val message = when (event) {
                is SyncEvent.PasswordRejected -> context.getString(event.error.messageRes())
                is SyncEvent.Result -> when (val r = event.result) {
                    is SyncResult.Done -> context.getString(R.string.sync_done, r.changedHere)
                    is SyncResult.Failed -> context.getString(r.error.messageRes())
                    SyncResult.NotConfigured -> context.getString(R.string.sync_not_configured)
                    SyncResult.TooSoon -> null
                }
            }
            if (message != null) snackbar.showSnackbar(message)
        }
    }
    LaunchedEffect(autoBackup) {
        autoBackup.results.collect { result ->
            val message = when (result) {
                is AutoBackupResult.Written -> context.getString(R.string.backup_exported)
                AutoBackupResult.Unchanged -> context.getString(R.string.autobackup_unchanged)
                AutoBackupResult.NotConfigured -> context.getString(R.string.autobackup_not_configured)
                is AutoBackupResult.Failed -> context.getString(result.error.messageRes())
                AutoBackupResult.NotDue -> null
            }
            if (message != null) snackbar.showSnackbar(message)
        }
    }
    LaunchedEffect(backup) {
        backup.events.collect { event ->
            snackbar.showSnackbar(
                when (event) {
                    BackupEvent.Exported -> context.getString(R.string.backup_exported)
                    is BackupEvent.Imported ->
                        context.getString(R.string.backup_imported, event.memos, event.todos, event.secrets)
                    BackupEvent.WrongPassword -> context.getString(R.string.backup_wrong_password)
                    BackupEvent.InvalidFile -> context.getString(R.string.backup_invalid_file)
                    BackupEvent.Failed -> context.getString(R.string.backup_failed)
                }
            )
        }
    }
    LaunchedEffect(transfer) {
        transfer.events.collect { event ->
            snackbar.showSnackbar(
                when (event) {
                    is TransferEvent.Imported ->
                        context.getString(R.string.transfer_imported, event.added, event.duplicates, event.unsupported)
                    is TransferEvent.Exported -> context.getString(R.string.transfer_exported, event.count)
                    TransferEvent.NothingToExport -> context.getString(R.string.transfer_nothing)
                    is TransferEvent.Problem -> context.getString(event.problem.messageRes())
                    TransferEvent.Failed -> context.getString(R.string.backup_failed)
                }
            )
        }
    }

    // ---- dialogs ----
    if (askSyncPassword) {
        PasswordDialog(
            title = stringResource(R.string.sync_password),
            hint = stringResource(R.string.sync_password_hint),
            confirmLabel = stringResource(R.string.settings_password_confirm),
            // On a second device the password must match the existing file, so don't ask twice.
            newPassword = false,
            onSubmit = sync::setPassword,
            onDismiss = sync::dismissPassword,
        )
    }
    if (askAutoPassword) {
        PasswordDialog(
            title = stringResource(R.string.settings_password),
            hint = stringResource(R.string.settings_password_hint),
            confirmLabel = stringResource(R.string.settings_password_confirm),
            newPassword = true,
            onSubmit = autoBackup::setPassword,
            onDismiss = autoBackup::dismissPassword,
        )
    }
    backupPrompt?.let { prompt ->
        BackupPasswordDialog(
            forExport = prompt == PasswordPrompt.EXPORT,
            onSubmit = { password ->
                if (prompt == PasswordPrompt.EXPORT) {
                    backup.onExportPassword(password)
                    launchExternal(backupExportPicker, "mobile-memo-${LocalDate.now()}.mmbak")
                } else {
                    backup.import(resolver, password)
                }
            },
            onDismiss = backup::dismissPrompt,
        )
    }
    when (val prompt = transferPrompt) {
        TransferPrompt.Import -> PasswordDialog(
            title = stringResource(R.string.transfer_import_title),
            hint = stringResource(R.string.transfer_import_hint),
            confirmLabel = stringResource(R.string.backup_import_action),
            newPassword = false,
            label = stringResource(R.string.secret_password),
            onSubmit = transfer::onImportPassword,
            onDismiss = transfer::dismissPrompt,
        )
        is TransferPrompt.Export -> PasswordDialog(
            title = stringResource(
                if (prompt.format == ExportFormat.KEEPASS) R.string.transfer_export_title_keepass
                else R.string.transfer_export_title_bitwarden
            ),
            hint = stringResource(R.string.transfer_export_hint),
            confirmLabel = stringResource(R.string.backup_choose_file),
            newPassword = true,
            label = stringResource(R.string.secret_password),
            onSubmit = { password ->
                transfer.onExportPassword(password)
                val name = "mobile-memo-secrets-${LocalDate.now()}.${prompt.format.extension}"
                launchExternal(
                    if (prompt.format == ExportFormat.KEEPASS) kdbxExportPicker else bitwardenExportPicker,
                    name,
                )
            },
            onDismiss = transfer::dismissPrompt,
        )
        null -> Unit
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            if (working) LinearProgressIndicator(Modifier.fillMaxWidth())

            // ---- sync ----
            SectionTitle(stringResource(R.string.sync_section))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = syncConfig.ready || syncConfig.enabled) { sync.setEnabled(!syncConfig.enabled) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.sync_enable), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Switch(
                    checked = syncConfig.enabled,
                    onCheckedChange = sync::setEnabled,
                    enabled = syncConfig.ready || syncConfig.enabled,
                )
            }
            Text(
                stringResource(R.string.sync_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            val syncFolderName = remember(syncConfig.folderUri) {
                syncConfig.folderUri?.let { DocumentFile.fromTreeUri(context, it)?.name }
            }
            SettingRow(
                icon = Icons.Outlined.Folder,
                title = stringResource(R.string.settings_folder),
                value = syncFolderName ?: stringResource(R.string.settings_folder_none),
                onClick = { launchExternal(syncFolderPicker, syncConfig.folderUri) },
            )
            SettingRow(
                icon = Icons.Outlined.Password,
                title = stringResource(R.string.sync_password),
                value = stringResource(if (syncConfig.hasKey) R.string.settings_password_set else R.string.settings_password_not_set),
                enabled = syncConfig.folderUri != null,
                onClick = sync::askPassword,
            )
            val syncStatus = syncConfig.lastError?.let { stringResource(it.messageRes()) }
                ?: syncConfig.lastSyncAt?.let { stringResource(R.string.sync_last, relativeTime(it)) }
                ?: stringResource(R.string.sync_never)
            Text(
                syncStatus,
                style = MaterialTheme.typography.bodyMedium,
                color = if (syncConfig.lastError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            OutlinedButton(
                onClick = sync::syncNow,
                enabled = syncConfig.ready && !working,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            ) { Text(stringResource(R.string.sync_now)) }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            // ---- automatic backups ----
            SectionTitle(stringResource(R.string.settings_auto_section))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = config.ready || config.enabled) { autoBackup.setEnabled(!config.enabled) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.settings_auto_enable), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Switch(
                    checked = config.enabled,
                    onCheckedChange = autoBackup::setEnabled,
                    enabled = config.ready || config.enabled,
                )
            }
            Text(
                stringResource(R.string.settings_auto_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            val folderName = remember(config.folderUri) {
                config.folderUri?.let { DocumentFile.fromTreeUri(context, it)?.name }
            }
            SettingRow(
                icon = Icons.Outlined.Folder,
                title = stringResource(R.string.settings_folder),
                value = folderName ?: stringResource(R.string.settings_folder_none),
                onClick = { launchExternal(folderPicker, config.folderUri) },
            )
            SettingRow(
                icon = Icons.Outlined.Password,
                title = stringResource(R.string.settings_password),
                value = stringResource(if (config.hasPassword) R.string.settings_password_set else R.string.settings_password_not_set),
                onClick = autoBackup::askPassword,
            )
            Text(
                stringResource(R.string.settings_interval),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(start = 16.dp, top = 8.dp),
            )
            Row(Modifier.padding(horizontal = 4.dp)) {
                BackupInterval.entries.forEach { interval ->
                    Row(
                        Modifier
                            .selectable(
                                selected = config.interval == interval,
                                onClick = { autoBackup.setInterval(interval) },
                                role = Role.RadioButton,
                            )
                            .padding(end = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = config.interval == interval, onClick = null, modifier = Modifier.padding(12.dp))
                        Text(stringResource(if (interval == BackupInterval.DAILY) R.string.interval_daily else R.string.interval_weekly))
                    }
                }
            }
            val status = config.lastError?.let { stringResource(it.messageRes()) }
                ?: config.lastWrittenAt?.let { stringResource(R.string.settings_last_backup, relativeTime(it)) }
                ?: stringResource(R.string.settings_never)
            Text(
                status,
                style = MaterialTheme.typography.bodyMedium,
                color = if (config.lastError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            OutlinedButton(
                onClick = autoBackup::backupNow,
                enabled = config.ready && !working,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            ) { Text(stringResource(R.string.settings_backup_now)) }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            // ---- manual backup file ----
            SectionTitle(stringResource(R.string.settings_manual_section))
            SettingRow(Icons.Outlined.Upload, stringResource(R.string.menu_export), null, enabled = !working) {
                backup.startExport()
            }
            SettingRow(Icons.Outlined.Download, stringResource(R.string.menu_import), null, enabled = !working) {
                launchExternal(backupImportPicker, arrayOf("*/*"))
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            // ---- KeePass / Bitwarden ----
            SectionTitle(stringResource(R.string.settings_transfer_section))
            Text(
                stringResource(R.string.settings_transfer_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            SettingRow(Icons.Outlined.Download, stringResource(R.string.transfer_import), null, enabled = !working) {
                launchExternal(transferImportPicker, arrayOf("*/*"))
            }
            SettingRow(Icons.Outlined.Key, stringResource(R.string.transfer_export_keepass), null, enabled = !working) {
                transfer.startExport(ExportFormat.KEEPASS)
            }
            SettingRow(Icons.Outlined.Key, stringResource(R.string.transfer_export_bitwarden), null, enabled = !working) {
                transfer.startExport(ExportFormat.BITWARDEN)
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            val language = remember { AppLanguage.current() }
            SettingRow(Icons.Outlined.Language, stringResource(R.string.language_title), language.label()) {
                showLanguage = true
            }
            SettingRow(Icons.Outlined.Info, stringResource(R.string.about_title), null) { showAbout = true }
            Spacer(Modifier.size(24.dp))
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
    )
}

@Composable
private fun SettingRow(
    icon: ImageVector,
    title: String,
    value: String?,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (value != null) {
                Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun AutoBackupError.messageRes() = when (this) {
    AutoBackupError.FOLDER_UNAVAILABLE -> R.string.settings_error_folder
    AutoBackupError.WRITE_FAILED -> R.string.settings_error_write
}

private fun SyncError.messageRes() = when (this) {
    SyncError.FOLDER_UNAVAILABLE -> R.string.settings_error_folder
    SyncError.PASSWORD_CHANGED -> R.string.sync_error_password_changed
    SyncError.WRONG_PASSWORD -> R.string.backup_wrong_password
    SyncError.INVALID_FILE -> R.string.sync_error_invalid
    SyncError.FAILED -> R.string.sync_error_failed
}

private fun TransferProblem.messageRes() = when (this) {
    TransferProblem.WRONG_PASSWORD -> R.string.backup_wrong_password
    TransferProblem.INVALID_FILE -> R.string.transfer_invalid
    TransferProblem.BITWARDEN_ACCOUNT_ENCRYPTED -> R.string.transfer_bw_account
    TransferProblem.BITWARDEN_ARGON2 -> R.string.transfer_bw_argon
}
