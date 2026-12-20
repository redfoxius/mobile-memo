package io.github.redfoxius.mobilememo.ui.todos

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.redfoxius.mobilememo.data.Todo
import io.github.redfoxius.mobilememo.data.TodoDao
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class TodosViewModel(private val dao: TodoDao) : ViewModel() {

    val todos: StateFlow<List<Todo>> = dao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun add(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch { dao.insert(Todo(text = trimmed, createdAt = System.currentTimeMillis())) }
    }

    fun toggle(todo: Todo) {
        viewModelScope.launch { dao.update(todo.copy(done = !todo.done, updatedAt = System.currentTimeMillis())) }
    }

    fun delete(todo: Todo) {
        viewModelScope.launch { dao.delete(todo) }
    }

    /** Undo for [delete]. A newer update time makes sync prefer it over the deletion. */
    fun restore(todo: Todo) {
        viewModelScope.launch { dao.insert(todo.copy(updatedAt = System.currentTimeMillis())) }
    }

    fun clearDone() {
        viewModelScope.launch { dao.deleteDone() }
    }

    companion object {
        fun factory(dao: TodoDao): ViewModelProvider.Factory = viewModelFactory {
            initializer { TodosViewModel(dao) }
        }
    }
}
