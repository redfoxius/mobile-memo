package io.github.redfoxius.mobilememo.ui.memos

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.FormatItalic
import androidx.compose.material.icons.outlined.Title
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import io.github.redfoxius.mobilememo.markdown.Markdown
import io.github.redfoxius.mobilememo.markdown.MarkdownView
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
import io.github.redfoxius.mobilememo.attachments.AttachmentsSection
import io.github.redfoxius.mobilememo.attachments.AttachmentsViewModel
import io.github.redfoxius.mobilememo.data.Memo
import io.github.redfoxius.mobilememo.ui.EmptyState
import io.github.redfoxius.mobilememo.ui.PinAndTags
import io.github.redfoxius.mobilememo.ui.PinButton
import io.github.redfoxius.mobilememo.ui.TagEditor
import io.github.redfoxius.mobilememo.ui.TagFilterRow
import io.github.redfoxius.mobilememo.ui.relativeTime

@Composable
fun MemosList(viewModel: MemosViewModel, contentPadding: PaddingValues, attachmentCounts: Map<String, Int> = emptyMap()) {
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
                    MemoCard(memo, attachmentCounts[memo.uid] ?: 0, onClick = { viewModel.open(memo) }, modifier = Modifier.animateItem())
                }
            }
        }
    }
}

@Composable
private fun MemoCard(memo: Memo, attachments: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Card(onClick = onClick, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(
                memo.title.ifBlank { stringResource(R.string.memo_untitled) },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val preview = remember(memo.body) { Markdown.preview(memo.body) }
            if (preview.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    preview,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val progress = remember(memo.body) { Markdown.taskProgress(memo.body) }
            if (progress != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.memo_tasks_progress, progress.done, progress.total),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (progress.done == progress.total) MaterialTheme.colorScheme.tertiary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            PinAndTags(memo.pinned, memo.tags, attachments)
            if (memo.pinned || memo.tags.isNotEmpty() || attachments > 0) Spacer(Modifier.height(4.dp))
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
fun MemoEditor(
    draft: MemoDraft,
    viewModel: MemosViewModel,
    attachments: AttachmentsViewModel,
    onExternalActivity: () -> Unit,
    onTrashed: (Memo) -> Unit,
) {
    val allTags by viewModel.allTags.collectAsStateWithLifecycle()
    BackHandler { viewModel.closeEditor() }

    val noteKey = draft.uid
    // Saved notes open as rendered Markdown; new or empty ones open for editing.
    var editing by rememberSaveable(noteKey) { mutableStateOf(draft.isNew || draft.body.isBlank()) }
    var body by remember(noteKey) { mutableStateOf(TextFieldValue(draft.body, TextRange(draft.body.length))) }
    // Ticking a box in view mode changes the draft; keep the edit field in step.
    LaunchedEffect(draft.body) {
        if (draft.body != body.text) body = TextFieldValue(draft.body, TextRange(draft.body.length))
    }
    fun setBody(value: TextFieldValue) {
        body = value
        viewModel.updateBody(value.text)
    }
    fun applyEdit(edit: Markdown.Edit) = setBody(TextFieldValue(edit.text, TextRange(edit.cursor)))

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
                    if (draft.body.isNotBlank()) {
                        IconButton(onClick = { editing = !editing }) {
                            Icon(
                                if (editing) Icons.Outlined.Visibility else Icons.Outlined.Edit,
                                contentDescription = stringResource(if (editing) R.string.memo_view else R.string.memo_edit_action),
                            )
                        }
                    }
                    PinButton(draft.pinned, viewModel::togglePinned)
                    if (!draft.isNew) {
                        IconButton(onClick = { viewModel.trashOpen()?.let(onTrashed) }) {
                            Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.action_trash))
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (editing) {
                FormatToolbar(
                    onTask = { applyEdit(Markdown.togglePrefix(body.text, body.selection.start, "- [ ] ")) },
                    onBullet = { applyEdit(Markdown.togglePrefix(body.text, body.selection.start, "- ")) },
                    onHeading = { applyEdit(Markdown.togglePrefix(body.text, body.selection.start, "## ")) },
                    onBold = { applyEdit(Markdown.wrap(body.text, body.selection.start, body.selection.end, "**")) },
                    onItalic = { applyEdit(Markdown.wrap(body.text, body.selection.start, body.selection.end, "*")) },
                )
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .verticalScroll(rememberScrollState()),
        ) {
            if (editing) {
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
                    value = body,
                    onValueChange = { new ->
                        setBody(
                            Markdown.afterEnter(body.text, new.text, new.selection.start)
                                ?.let { TextFieldValue(it.text, TextRange(it.cursor)) }
                                ?: new
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.memo_body_hint)) },
                    textStyle = MaterialTheme.typography.bodyLarge,
                    colors = transparent,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
            } else {
                // Tapping the note (outside boxes and links) switches to editing.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable(interactionSource = null, indication = null) { editing = true }
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (draft.title.isNotBlank()) {
                        Text(draft.title, style = MaterialTheme.typography.titleLarge)
                    }
                    MarkdownView(
                        source = draft.body,
                        onToggleTask = { line -> viewModel.updateBody(Markdown.toggleTask(draft.body, line)) },
                    )
                }
            }
            AttachmentsSection(
                ownerUid = draft.uid,
                viewModel = attachments,
                onExternalActivity = onExternalActivity,
                onCountChange = { viewModel.setHasAttachments(it > 0) },
                modifier = Modifier.padding(horizontal = 16.dp),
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

@Composable
private fun FormatToolbar(
    onTask: () -> Unit,
    onBullet: () -> Unit,
    onHeading: () -> Unit,
    onBold: () -> Unit,
    onItalic: () -> Unit,
) {
    Surface(tonalElevation = 3.dp) {
        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 8.dp),
        ) {
            IconButton(onClick = onTask) {
                Icon(Icons.Outlined.CheckBox, contentDescription = stringResource(R.string.format_task))
            }
            IconButton(onClick = onBullet) {
                Icon(Icons.AutoMirrored.Outlined.FormatListBulleted, contentDescription = stringResource(R.string.format_bullet))
            }
            IconButton(onClick = onHeading) {
                Icon(Icons.Outlined.Title, contentDescription = stringResource(R.string.format_heading))
            }
            IconButton(onClick = onBold) {
                Icon(Icons.Outlined.FormatBold, contentDescription = stringResource(R.string.format_bold))
            }
            IconButton(onClick = onItalic) {
                Icon(Icons.Outlined.FormatItalic, contentDescription = stringResource(R.string.format_italic))
            }
        }
    }
}
