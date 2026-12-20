package io.github.redfoxius.mobilememo.ui

import androidx.compose.foundation.layout.Box
import io.github.redfoxius.mobilememo.ui.backup.BackupViewModel
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Settings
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
import androidx.compose.runtime.LaunchedEffect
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
import io.github.redfoxius.mobilememo.SharedText
import io.github.redfoxius.mobilememo.attachments.AttachmentStore
import io.github.redfoxius.mobilememo.attachments.AttachmentViewer
import io.github.redfoxius.mobilememo.attachments.AttachmentsViewModel
import io.github.redfoxius.mobilememo.backup.AutoBackup
import io.github.redfoxius.mobilememo.data.MemoDatabase
import io.github.redfoxius.mobilememo.sync.FileSync
import io.github.redfoxius.mobilememo.ui.settings.AutoBackupViewModel
import io.github.redfoxius.mobilememo.ui.settings.SettingsScreen
import io.github.redfoxius.mobilememo.ui.settings.SyncViewModel
import io.github.redfoxius.mobilememo.ui.settings.TransferViewModel
import io.github.redfoxius.mobilememo.ui.memos.MemoEditor
import io.github.redfoxius.mobilememo.ui.memos.MemosList
import io.github.redfoxius.mobilememo.ui.memos.MemosViewModel
import io.github.redfoxius.mobilememo.ui.secrets.SecretEditor
import io.github.redfoxius.mobilememo.ui.secrets.SecretsList
import io.github.redfoxius.mobilememo.ui.secrets.SecretsViewModel
import io.github.redfoxius.mobilememo.ui.todos.TodosList
import io.github.redfoxius.mobilememo.ui.trash.TrashScreen
import io.github.redfoxius.mobilememo.ui.trash.TrashViewModel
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

    /** Set once this session opened a draft from shared content, so closing it goes back to that app. */
    var shareHandled = false
    val showSettings = MutableStateFlow(false)
    val showTrash = MutableStateFlow(false)
}

/**
 * The unlocked app. All view models are scoped to the activity, so drafts and the
 * open screen survive an auto-lock.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    database: MemoDatabase,
    autoBackup: AutoBackup,
    fileSync: FileSync,
    attachmentStore: AttachmentStore,
    onLock: () -> Unit,
    onExternalActivity: () -> Unit,
    shared: SharedText? = null,
    onShareConsumed: () -> Unit = {},
    onSharedNoteDone: () -> Unit = {},
    /** Registers work to run before the session's database closes (saving open drafts). */
    beforeSessionCloses: (suspend () -> Unit) -> Unit = {},
) {
    val shell: ShellViewModel = viewModel()
    val memos: MemosViewModel = viewModel(factory = MemosViewModel.factory(database.memoDao()))
    val todos: TodosViewModel = viewModel(factory = TodosViewModel.factory(database.todoDao()))
    val secrets: SecretsViewModel = viewModel(factory = SecretsViewModel.factory(database.secretDao()))
    // Locking closes the database; open drafts are saved first. Registered once per session
    // (new view models come with every session).
    LaunchedEffect(memos, secrets) {
        beforeSessionCloses {
            memos.saveDraftBeforeLock()
            secrets.saveDraftBeforeLock()
        }
    }
    val backup: BackupViewModel = viewModel(factory = BackupViewModel.factory(database, attachmentStore))

    val attachments: AttachmentsViewModel = viewModel(factory = AttachmentsViewModel.factory(attachmentStore))
    val attachmentCounts by attachments.counts.collectAsStateWithLifecycle()
    val viewing by attachments.viewing.collectAsStateWithLifecycle()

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

    // Created here so the old trash is purged on every start, not only when the trash is opened.
    val trash: TrashViewModel = viewModel(factory = TrashViewModel.factory(database.memoDao(), database.secretDao()))
    val showTrash by shell.showTrash.collectAsStateWithLifecycle()
    if (showTrash) {
        TrashScreen(trash, onClose = { shell.showTrash.value = false })
        return
    }

    val showSettings by shell.showSettings.collectAsStateWithLifecycle()
    if (showSettings) {
        val autoBackupVm: AutoBackupViewModel = viewModel(factory = AutoBackupViewModel.factory(autoBackup))
        val transfer: TransferViewModel = viewModel(factory = TransferViewModel.factory(database.secretDao()))
        val syncVm: SyncViewModel = viewModel(factory = SyncViewModel.factory(fileSync))
        SettingsScreen(
            sync = syncVm,
            autoBackup = autoBackupVm,
            backup = backup,
            transfer = transfer,
            onExternalActivity = onExternalActivity,
            onClose = { shell.showSettings.value = false },
        )
        return
    }

    if (shared != null) {
        LaunchedEffect(shared) {
            shell.shareHandled = true
            shell.tab.value = Tab.MEMOS
            memos.openShared(shared.title, shared.text)
            // Shared photos go straight into the new note; it is saved with the first one.
            memos.draft.value?.let { attachments.add(it.uid, shared.images) }
            onShareConsumed()
        }
    }
    // The shared note was saved (or discarded): back to the app it came from.
    if (shell.shareHandled && memoDraft == null) {
        LaunchedEffect(Unit) { onSharedNoteDone() }
    }


    val photoFailed = stringResource(R.string.attach_failed)
    LaunchedEffect(attachments) { attachments.errors.collect { snackbar.showSnackbar(photoFailed) } }

    viewing?.let {
        AttachmentViewer(it, attachments)
        return
    }

    memoDraft?.let { draft ->
        MemoEditor(draft, memos, attachments, onExternalActivity, onTrashed = { m -> offerUndo(memoDeleted) { memos.restore(m) } })
        return
    }
    secretDraft?.let { draft ->
        SecretEditor(draft, secrets, attachments, onExternalActivity, onTrashed = { s -> offerUndo(secretDeleted) { secrets.restore(s) } })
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
                    if (tab != Tab.TODOS) {
                        IconButton(onClick = { shell.showTrash.value = true }) {
                            Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.trash_title))
                        }
                    }
                    IconButton(onClick = { shell.showSettings.value = true }) {
                        Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.settings_title))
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
                Tab.MEMOS -> MemosList(memos, padding, attachmentCounts)
                Tab.TODOS -> TodosList(todos, padding, onDeleted = { t -> offerUndo(todoDeleted) { todos.restore(t) } })
                Tab.SECRETS -> SecretsList(secrets, padding, attachmentCounts)
            }
        }
    }
}
