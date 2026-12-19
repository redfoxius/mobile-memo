package io.github.redfoxius.mobilememo.ui

import androidx.compose.foundation.layout.Box
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.redfoxius.mobilememo.ui.backup.BackupEvent
import io.github.redfoxius.mobilememo.ui.backup.BackupPasswordDialog
import io.github.redfoxius.mobilememo.ui.backup.BackupViewModel
import io.github.redfoxius.mobilememo.ui.backup.PasswordPrompt
import java.time.LocalDate
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.redfoxius.mobilememo.R
import io.github.redfoxius.mobilememo.data.MemoDatabase
import io.github.redfoxius.mobilememo.ui.memos.MemoEditor
import io.github.redfoxius.mobilememo.ui.memos.MemosList
import io.github.redfoxius.mobilememo.ui.memos.MemosViewModel
import io.github.redfoxius.mobilememo.ui.secrets.SecretEditor
import io.github.redfoxius.mobilememo.ui.secrets.SecretsList
import io.github.redfoxius.mobilememo.ui.secrets.SecretsViewModel
import io.github.redfoxius.mobilememo.ui.todos.TodosList
import io.github.redfoxius.mobilememo.ui.todos.TodosViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

enum class Tab(val label: Int, val icon: ImageVector) {
    MEMOS(R.string.tab_memos, Icons.AutoMirrored.Outlined.StickyNote2),
    TODOS(R.string.tab_todos, Icons.Outlined.CheckBox),
    SECRETS(R.string.tab_secrets, Icons.Outlined.Key),
}

/** Remembers the selected tab across lock/unlock (the UI tree is rebuilt then). */
class ShellViewModel : ViewModel() {
    val tab = MutableStateFlow(Tab.MEMOS)
}

/**
 * The unlocked app. All view models are scoped to the activity, so drafts and the
 * open screen survive an auto-lock.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(database: MemoDatabase, onLock: () -> Unit, onExternalActivity: () -> Unit) {
    val shell: ShellViewModel = viewModel()
    val memos: MemosViewModel = viewModel(factory = MemosViewModel.factory(database.memoDao()))
    val todos: TodosViewModel = viewModel(factory = TodosViewModel.factory(database.todoDao()))
    val secrets: SecretsViewModel = viewModel(factory = SecretsViewModel.factory(database.secretDao()))
    val backup: BackupViewModel = viewModel(factory = BackupViewModel.factory(database))

    val tab by shell.tab.collectAsStateWithLifecycle()
    val memoDraft by memos.draft.collectAsStateWithLifecycle()
    val secretDraft by secrets.draft.collectAsStateWithLifecycle()

    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val undoLabel = stringResource(R.string.action_undo)
    val memoDeleted = stringResource(R.string.memo_deleted)
    val todoDeleted = stringResource(R.string.todo_deleted)
    val secretDeleted = stringResource(R.string.secret_deleted)

    fun offerUndo(message: String, undo: () -> Unit) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(message, undoLabel, duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) undo()
        }
    }

    val context = LocalContext.current
    val resolver = context.contentResolver
    val backupWorking by backup.working.collectAsStateWithLifecycle()
    val backupPrompt by backup.prompt.collectAsStateWithLifecycle()
    var menuOpen by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri -> backup.export(resolver, uri) }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) backup.onImportFileChosen(uri) }

    LaunchedEffect(backup) {
        backup.events.collect { event ->
            val message = when (event) {
                BackupEvent.Exported -> context.getString(R.string.backup_exported)
                is BackupEvent.Imported ->
                    context.getString(R.string.backup_imported, event.memos, event.todos, event.secrets)
                BackupEvent.WrongPassword -> context.getString(R.string.backup_wrong_password)
                BackupEvent.InvalidFile -> context.getString(R.string.backup_invalid_file)
                BackupEvent.Failed -> context.getString(R.string.backup_failed)
            }
            snackbar.showSnackbar(message)
        }
    }

    backupPrompt?.let { prompt ->
        BackupPasswordDialog(
            forExport = prompt == PasswordPrompt.EXPORT,
            onSubmit = { password ->
                if (prompt == PasswordPrompt.EXPORT) {
                    backup.onExportPassword(password)
                    onExternalActivity()
                    exportLauncher.launch("mobile-memo-${LocalDate.now()}.mmbak")
                } else {
                    backup.import(resolver, password)
                }
            },
            onDismiss = backup::dismissPrompt,
        )
    }

    memoDraft?.let { draft ->
        MemoEditor(draft, memos, onDeleted = { m -> offerUndo(memoDeleted) { memos.restore(m) } })
        return
    }
    secretDraft?.let { draft ->
        SecretEditor(draft, secrets, onDeleted = { s -> offerUndo(secretDeleted) { secrets.restore(s) } })
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(tab.label)) },
                actions = {
                    if (tab == Tab.TODOS) {
                        IconButton(onClick = todos::clearDone) {
                            Icon(Icons.Outlined.DeleteSweep, contentDescription = stringResource(R.string.todos_clear_done))
                        }
                    }
                    IconButton(onClick = onLock) {
                        Icon(Icons.Outlined.Lock, contentDescription = stringResource(R.string.action_lock))
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }, enabled = !backupWorking) {
                            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.menu_more))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.menu_export)) },
                                leadingIcon = { Icon(Icons.Outlined.Upload, contentDescription = null) },
                                onClick = { menuOpen = false; backup.startExport() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.menu_import)) },
                                leadingIcon = { Icon(Icons.Outlined.Download, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    onExternalActivity()
                                    importLauncher.launch(arrayOf("*/*"))
                                },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = t == tab,
                        onClick = { shell.tab.value = t },
                        icon = { Icon(t.icon, contentDescription = null) },
                        label = { Text(stringResource(t.label)) },
                    )
                }
            }
        },
        floatingActionButton = {
            val onAdd: (() -> Unit)? = when (tab) {
                Tab.MEMOS -> memos::openNew
                Tab.SECRETS -> secrets::openNew
                Tab.TODOS -> null
            }
            if (onAdd != null) {
                FloatingActionButton(onClick = onAdd) {
                    Icon(Icons.Filled.Add, contentDescription = stringResource(
                        if (tab == Tab.MEMOS) R.string.memo_new else R.string.secret_new,
                    ))
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize()) {
            when (tab) {
                Tab.MEMOS -> MemosList(memos, padding)
                Tab.TODOS -> TodosList(todos, padding, onDeleted = { t -> offerUndo(todoDeleted) { todos.restore(t) } })
                Tab.SECRETS -> SecretsList(secrets, padding)
            }
            if (backupWorking) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = padding.calculateTopPadding()))
            }
        }
    }
}
