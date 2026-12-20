package io.github.redfoxius.mobilememo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.redfoxius.mobilememo.R

/** A row of tags to filter a list by. Hidden when nothing is tagged. */
@Composable
fun TagFilterRow(tags: List<String>, selected: String?, onToggle: (String) -> Unit) {
    if (tags.isEmpty()) return
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(tags, key = { it }) { tag ->
            FilterChip(
                selected = tag.equals(selected, ignoreCase = true),
                onClick = { onToggle(tag) },
                label = { Text(tag) },
            )
        }
    }
}

/** Small pin mark and tag labels for list cards. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PinAndTags(pinned: Boolean, tags: List<String>, attachments: Int = 0) {
    if (!pinned && tags.isEmpty() && attachments == 0) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (attachments > 0) {
            Icon(
                Icons.Outlined.AttachFile,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                attachments.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (pinned) {
            Icon(
                Icons.Outlined.PushPin,
                contentDescription = stringResource(R.string.pinned),
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        tags.forEach { tag ->
            Text(
                "#$tag",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/**
 * Edits a list of tags: chips with a remove button, a field to add one, and the
 * tags already used elsewhere as one-tap suggestions.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagEditor(
    tags: List<String>,
    suggestions: List<String>,
    onChange: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    var input by rememberSaveable { mutableStateOf("") }
    fun add(value: String) {
        if (value.isNotBlank()) onChange(tags + value)
        input = ""
    }
    val unused = suggestions.filter { s -> tags.none { it.equals(s, ignoreCase = true) } }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (tags.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tags.forEach { tag ->
                    InputChip(
                        selected = false,
                        onClick = { onChange(tags - tag) },
                        label = { Text(tag) },
                        trailingIcon = {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.tag_remove, tag),
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                }
            }
        }
        OutlinedTextField(
            value = input,
            // A comma or Enter finishes a tag.
            onValueChange = { v -> if (v.endsWith(",")) add(v.dropLast(1)) else input = v },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.tag_add)) },
            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Label, contentDescription = null) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { add(input) }),
        )
        if (unused.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                unused.take(12).forEach { s ->
                    AssistChip(onClick = { onChange(tags + s) }, label = { Text("+ $s") })
                }
            }
        }
    }
}

/** Pin / unpin toggle for editor top bars. */
@Composable
fun PinButton(pinned: Boolean, onToggle: () -> Unit) {
    androidx.compose.material3.IconToggleButton(checked = pinned, onCheckedChange = { onToggle() }) {
        Icon(
            if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
            contentDescription = stringResource(if (pinned) R.string.action_unpin else R.string.action_pin),
        )
    }
}
