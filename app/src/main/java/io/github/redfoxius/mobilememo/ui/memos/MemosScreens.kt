package io.github.redfoxius.mobilememo.ui.memos

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.redfoxius.mobilememo.R
import io.github.redfoxius.mobilememo.data.Memo
import io.github.redfoxius.mobilememo.ui.EmptyState
import io.github.redfoxius.mobilememo.ui.PinAndTags
import io.github.redfoxius.mobilememo.ui.PinButton
import io.github.redfoxius.mobilememo.ui.TagEditor
import io.github.redfoxius.mobilememo.ui.TagFilterRow
import io.github.redfoxius.mobilememo.ui.relativeTime

@Composable
fun MemosList(viewModel: MemosViewModel, contentPadding: PaddingValues) {
    val memos by viewModel.memos.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val allTags by viewModel.allTags.collectAsStateWithLifecycle()
    val tag by viewModel.tag.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().padding(contentPadding)) {
        OutlinedTextField(
            value = query,
            onValueChange = viewModel::setQuery,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            placeholder = { Text(stringResource(R.string.memos_search)) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { viewModel.setQuery("") }) {
                        Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.action_clear))
                    }
                }
            },
            singleLine = true,
        )
        TagFilterRow(allTags, tag, viewModel::toggleTagFilter)
        when {
            memos.isEmpty() && (query.isNotBlank() || tag != null) -> EmptyState(stringResource(R.string.memos_search_empty))
            memos.isEmpty() -> EmptyState(stringResource(R.string.memos_empty))
            else -> LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(memos, key = { it.id }) { memo ->
                    MemoCard(memo, onClick = { viewModel.open(memo) }, modifier = Modifier.animateItem())
                }
            }
        }
    }
}

@Composable
private fun MemoCard(memo: Memo, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Card(onClick = onClick, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(
                memo.title.ifBlank { stringResource(R.string.memo_untitled) },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (memo.body.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    memo.body,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(8.dp))
            PinAndTags(memo.pinned, memo.tags)
            if (memo.pinned || memo.tags.isNotEmpty()) Spacer(Modifier.height(4.dp))
            Text(
                relativeTime(memo.updatedAt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemoEditor(draft: MemoDraft, viewModel: MemosViewModel, onTrashed: (Memo) -> Unit) {
    val allTags by viewModel.allTags.collectAsStateWithLifecycle()
    BackHandler { viewModel.closeEditor() }

    val transparent = TextFieldDefaults.colors(
        focusedContainerColor = Color.Transparent,
        unfocusedContainerColor = Color.Transparent,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (draft.isNew) R.string.memo_new else R.string.memo_edit)) },
                navigationIcon = {
                    IconButton(onClick = viewModel::closeEditor) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    PinButton(draft.pinned, viewModel::togglePinned)
                    if (!draft.isNew) {
                        IconButton(onClick = { viewModel.trashOpen()?.let(onTrashed) }) {
                            Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.action_trash))
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState()),
        ) {
            TextField(
                value = draft.title,
                onValueChange = viewModel::updateTitle,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.memo_title)) },
                textStyle = MaterialTheme.typography.titleLarge,
                colors = transparent,
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            TextField(
                value = draft.body,
                onValueChange = viewModel::updateBody,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.memo_body)) },
                textStyle = MaterialTheme.typography.bodyLarge,
                colors = transparent,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            TagEditor(
                tags = draft.tags,
                suggestions = allTags,
                onChange = viewModel::setTags,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}
