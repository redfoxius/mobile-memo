package io.github.redfoxius.mobilememo.ui.secrets

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.redfoxius.mobilememo.R
import io.github.redfoxius.mobilememo.attachments.AttachmentsSection
import io.github.redfoxius.mobilememo.attachments.AttachmentsViewModel
import io.github.redfoxius.mobilememo.data.Secret
import io.github.redfoxius.mobilememo.ui.EmptyState
import io.github.redfoxius.mobilememo.ui.PinAndTags
import io.github.redfoxius.mobilememo.ui.PinButton
import io.github.redfoxius.mobilememo.ui.TagEditor
import io.github.redfoxius.mobilememo.ui.TagFilterRow
import io.github.redfoxius.mobilememo.ui.copyToClipboard

@Composable
fun SecretsList(viewModel: SecretsViewModel, contentPadding: PaddingValues, attachmentCounts: Map<String, Int> = emptyMap()) {
    val context = LocalContext.current
    val secrets by viewModel.secrets.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val allTags by viewModel.allTags.collectAsStateWithLifecycle()
    val tag by viewModel.tag.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().padding(contentPadding)) {
        OutlinedTextField(
            value = query,
            onValueChange = viewModel::setQuery,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            placeholder = { Text(stringResource(R.string.secrets_search)) },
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
            secrets.isEmpty() && (query.isNotBlank() || tag != null) -> EmptyState(stringResource(R.string.memos_search_empty))
            secrets.isEmpty() -> EmptyState(stringResource(R.string.secrets_empty))
            else -> LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(secrets, key = { it.id }) { secret ->
                    SecretCard(
                        secret,
                        attachments = attachmentCounts[secret.uid] ?: 0,
                        onClick = { viewModel.open(secret) },
                        onCopyPassword = {
                            copyToClipboard(context, "password", secret.password, sensitive = true)
                        },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

@Composable
private fun SecretCard(
    secret: Secret,
    attachments: Int,
    onClick: () -> Unit,
    onCopyPassword: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(onClick = onClick, modifier = modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.size(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    secret.name.ifBlank { stringResource(R.string.memo_untitled) },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = secret.username.ifBlank { secret.url }
                if (subtitle.isNotBlank()) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                PinAndTags(secret.pinned, secret.tags, attachments)
            }
            if (secret.password.isNotEmpty()) {
                IconButton(onClick = onCopyPassword) {
                    Icon(
                        Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(R.string.secret_copy_password),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SecretEditor(
    draft: SecretDraft,
    viewModel: SecretsViewModel,
    attachments: AttachmentsViewModel,
    onExternalActivity: () -> Unit,
    onTrashed: (Secret) -> Unit,
) {
    val allTags by viewModel.allTags.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // New secrets start visible so the user can see what they type; saved ones start hidden.
    var showPassword by remember { mutableStateOf(draft.isNew) }
    BackHandler { viewModel.closeEditor() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (draft.isNew) R.string.secret_new else R.string.secret_edit)) },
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
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = draft.name,
                onValueChange = { v -> viewModel.edit { it.copy(name = v) } },
                label = { Text(stringResource(R.string.secret_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            OutlinedTextField(
                value = draft.username,
                onValueChange = { v -> viewModel.edit { it.copy(username = v) } },
                label = { Text(stringResource(R.string.secret_username)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false),
                trailingIcon = {
                    if (draft.username.isNotEmpty()) {
                        CopyButton { copyToClipboard(context, "login", draft.username, sensitive = false) }
                    }
                },
            )
            OutlinedTextField(
                value = draft.password,
                onValueChange = { v -> viewModel.edit { it.copy(password = v) } },
                label = { Text(stringResource(R.string.secret_password)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                trailingIcon = {
                    Row {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = stringResource(if (showPassword) R.string.secret_hide else R.string.secret_show),
                            )
                        }
                        if (draft.password.isNotEmpty()) {
                            CopyButton { copyToClipboard(context, "password", draft.password, sensitive = true) }
                        }
                    }
                },
            )
            TextButton(onClick = { viewModel.generatePassword(); showPassword = true }) {
                Icon(Icons.Outlined.Password, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.secret_generate))
            }
            OutlinedTextField(
                value = draft.url,
                onValueChange = { v -> viewModel.edit { it.copy(url = v) } },
                label = { Text(stringResource(R.string.secret_url)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
            )
            OutlinedTextField(
                value = draft.notes,
                onValueChange = { v -> viewModel.edit { it.copy(notes = v) } },
                label = { Text(stringResource(R.string.secret_notes)) },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            AttachmentsSection(
                ownerUid = draft.uid,
                viewModel = attachments,
                onExternalActivity = onExternalActivity,
                onCountChange = { viewModel.setHasAttachments(it > 0) },
            )
            TagEditor(tags = draft.tags, suggestions = allTags, onChange = viewModel::setTags)
        }
    }
}

@Composable
private fun CopyButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.action_copy))
    }
}
