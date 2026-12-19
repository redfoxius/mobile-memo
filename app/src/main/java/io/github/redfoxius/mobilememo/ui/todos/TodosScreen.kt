package io.github.redfoxius.mobilememo.ui.todos

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.redfoxius.mobilememo.R
import io.github.redfoxius.mobilememo.data.Todo
import io.github.redfoxius.mobilememo.ui.EmptyState

@Composable
fun TodosList(viewModel: TodosViewModel, contentPadding: PaddingValues, onDeleted: (Todo) -> Unit) {
    val todos by viewModel.todos.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }

    val submit = {
        viewModel.add(input)
        input = ""
    }

    Column(Modifier.fillMaxSize().padding(contentPadding)) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            placeholder = { Text(stringResource(R.string.todo_add_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            trailingIcon = {
                IconButton(onClick = submit, enabled = input.isNotBlank()) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.todo_add))
                }
            },
        )

        if (todos.isEmpty()) {
            EmptyState(stringResource(R.string.todos_empty))
            return@Column
        }

        val (open, done) = todos.partition { !it.done }
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            items(open, key = { it.id }) { todo ->
                TodoRow(todo, viewModel::toggle, onDelete = { viewModel.delete(todo); onDeleted(todo) },
                    Modifier.animateItem())
            }
            if (done.isNotEmpty()) {
                item(key = "done-header") {
                    Text(
                        stringResource(R.string.todos_done_header, done.size),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp).animateItem(),
                    )
                }
                items(done, key = { it.id }) { todo ->
                    TodoRow(todo, viewModel::toggle, onDelete = { viewModel.delete(todo); onDeleted(todo) },
                        Modifier.animateItem())
                }
            }
        }
    }
}

@Composable
private fun TodoRow(todo: Todo, onToggle: (Todo) -> Unit, onDelete: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onToggle(todo) }
            .padding(start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = todo.done, onCheckedChange = { onToggle(todo) })
        Text(
            todo.text,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            textDecoration = if (todo.done) TextDecoration.LineThrough else null,
            color = if (todo.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
        IconButton(onClick = onDelete) {
            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_delete))
        }
    }
}
