package io.github.redfoxius.mobilememo.ui.trash

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.redfoxius.mobilememo.R
import io.github.redfoxius.mobilememo.ui.ConfirmDeleteDialog
import io.github.redfoxius.mobilememo.ui.EmptyState
import io.github.redfoxius.mobilememo.ui.relativeTime

/** Trashed notes and secrets, newest first. Items are purged after [TrashViewModel.KEEP_DAYS]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(viewModel: TrashViewModel, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val memos by viewModel.memos.collectAsStateWithLifecycle()
    val secrets by viewModel.secrets.collectAsStateWithLifecycle()
    var confirmEmpty by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.trash_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    if (memos.isNotEmpty() || secrets.isNotEmpty()) {
                        TextButton(onClick = { confirmEmpty = true }) { Text(stringResource(R.string.trash_empty)) }
                    }
                },
            )
        },
    ) { padding ->
        if (memos.isEmpty() && secrets.isEmpty()) {
            EmptyState(stringResource(R.string.trash_nothing, TrashViewModel.KEEP_DAYS), Modifier.padding(padding))
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "hint") {
                Text(
                    stringResource(R.string.trash_hint, TrashViewModel.KEEP_DAYS),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (memos.isNotEmpty()) {
                item(key = "memos") { Section(stringResource(R.string.tab_memos)) }
                items(memos, key = { "m${it.id}" }) { memo ->
                    TrashCard(
                        title = memo.title.ifBlank { memo.body.lineSequence().firstOrNull().orEmpty() }
                            .ifBlank { stringResource(R.string.memo_untitled) },
                        deletedAt = memo.deletedAt ?: 0,
                        onRestore = { viewModel.restore(memo) },
                        onDelete = { viewModel.deleteForever(memo) },
                    )
                }
            }
            if (secrets.isNotEmpty()) {
                item(key = "secrets") { Section(stringResource(R.string.tab_secrets)) }
                items(secrets, key = { "s${it.id}" }) { secret ->
                    TrashCard(
                        title = secret.name.ifBlank { stringResource(R.string.memo_untitled) },
                        deletedAt = secret.deletedAt ?: 0,
                        onRestore = { viewModel.restore(secret) },
                        onDelete = { viewModel.deleteForever(secret) },
                    )
                }
            }
        }
    }

    if (confirmEmpty) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.trash_empty_confirm),
            onConfirm = { confirmEmpty = false; viewModel.empty() },
            onDismiss = { confirmEmpty = false },
        )
    }
}

@Composable
private fun Section(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun TrashCard(title: String, deletedAt: Long, onRestore: () -> Unit, onDelete: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(R.string.trash_deleted_at, relativeTime(deletedAt)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onRestore) {
                Icon(Icons.Outlined.RestoreFromTrash, contentDescription = stringResource(R.string.trash_restore))
            }
            IconButton(onClick = { confirm = true }) {
                Icon(Icons.Outlined.DeleteForever, contentDescription = stringResource(R.string.trash_delete_forever))
            }
        }
    }
    if (confirm) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.trash_delete_forever_confirm),
            onConfirm = { confirm = false; onDelete() },
            onDismiss = { confirm = false },
        )
    }
}
