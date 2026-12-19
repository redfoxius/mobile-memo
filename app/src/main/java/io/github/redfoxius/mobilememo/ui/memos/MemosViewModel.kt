package io.github.redfoxius.mobilememo.ui.memos

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.redfoxius.mobilememo.data.Memo
import io.github.redfoxius.mobilememo.data.MemoDao
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the editor is showing. [original] is null for a note that is not saved yet. */
data class MemoDraft(
    val original: Memo?,
    val title: String,
    val body: String,
) {
    val isNew get() = original == null
}

class MemosViewModel(private val dao: MemoDao) : ViewModel() {

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val memos: StateFlow<List<Memo>> = _query
        .flatMapLatest { q -> if (q.isBlank()) dao.observeAll() else dao.search(q.trim()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _draft = MutableStateFlow<MemoDraft?>(null)
    val draft: StateFlow<MemoDraft?> = _draft.asStateFlow()

    fun setQuery(value: String) {
        _query.value = value
    }

    fun openNew() {
        _draft.value = MemoDraft(original = null, title = "", body = "")
    }

    fun open(memo: Memo) {
        _draft.value = MemoDraft(original = memo, title = memo.title, body = memo.body)
    }

    fun updateTitle(value: String) = _draft.update { it?.copy(title = value) }

    fun updateBody(value: String) = _draft.update { it?.copy(body = value) }

    /** Saves the draft (if it changed) and closes the editor. An emptied note is removed. */
    fun closeEditor() {
        val d = _draft.value ?: return
        _draft.value = null
        val original = d.original
        val empty = d.title.isBlank() && d.body.isBlank()
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            when {
                original == null && !empty ->
                    dao.insert(Memo(title = d.title.trim(), body = d.body, createdAt = now, updatedAt = now))
                original != null && empty -> dao.delete(original)
                original != null && (original.title != d.title.trim() || original.body != d.body) ->
                    dao.update(original.copy(title = d.title.trim(), body = d.body, updatedAt = now))
            }
        }
    }

    /** Deletes the note open in the editor. Returns it so the caller can offer undo. */
    fun deleteOpen(): Memo? {
        val original = _draft.value?.original
        _draft.value = null
        if (original != null) viewModelScope.launch { dao.delete(original) }
        return original
    }

    fun restore(memo: Memo) {
        viewModelScope.launch { dao.insert(memo) }
    }

    companion object {
        fun factory(dao: MemoDao): ViewModelProvider.Factory = viewModelFactory {
            initializer { MemosViewModel(dao) }
        }
    }
}
