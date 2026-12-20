package io.github.redfoxius.mobilememo.ui.memos

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.redfoxius.mobilememo.data.Memo
import io.github.redfoxius.mobilememo.data.MemoDao
import io.github.redfoxius.mobilememo.data.Tags
import io.github.redfoxius.mobilememo.data.newUid
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the editor is showing. [original] is null for a note that is not saved yet. */
data class MemoDraft(
    val original: Memo?,
    val title: String,
    val body: String,
    val pinned: Boolean = false,
    val tags: List<String> = emptyList(),
    /** Known before the first save, so photos can be attached to a new note. */
    val uid: String = original?.uid ?: newUid(),
    val hasAttachments: Boolean = false,
) {
    val isNew get() = original == null
    val isEmpty get() = title.isBlank() && body.isBlank() && !hasAttachments

    fun differsFrom(m: Memo) =
        m.title != title.trim() || m.body != body || m.pinned != pinned || m.tags != Tags.normalize(tags)

    /** The saved form of this draft. */
    fun toMemo(now: Long): Memo {
        val base = original ?: Memo(title = "", body = "", createdAt = now, updatedAt = now, uid = uid)
        return base.copy(title = title.trim(), body = body, pinned = pinned, tags = Tags.normalize(tags), updatedAt = now)
    }

    companion object {
        fun of(m: Memo) = MemoDraft(m, m.title, m.body, m.pinned, m.tags)
    }
}

class MemosViewModel(private val dao: MemoDao) : ViewModel() {

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _tag = MutableStateFlow<String?>(null)
    val tag: StateFlow<String?> = _tag.asStateFlow()

    /** Every tag in use, for the filter row and for suggestions in the editor. */
    val allTags: StateFlow<List<String>> = dao.observeAll()
        .map { list -> Tags.all(list.map { it.tags }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val memos: StateFlow<List<Memo>> = combine(
        _query.flatMapLatest { q -> if (q.isBlank()) dao.observeAll() else dao.search(q.trim()) },
        _tag,
    ) { list, tag ->
        if (tag == null) list else list.filter { m -> m.tags.any { it.equals(tag, ignoreCase = true) } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _draft = MutableStateFlow<MemoDraft?>(null)
    val draft: StateFlow<MemoDraft?> = _draft.asStateFlow()

    fun setQuery(value: String) {
        _query.value = value
    }

    /** Selects a tag to filter by; selecting the same tag again clears the filter. */
    fun toggleTagFilter(tag: String) = _tag.update { if (it == tag) null else tag }

    fun openNew() {
        // A new note made while filtering by a tag gets that tag.
        _draft.value = MemoDraft(original = null, title = "", body = "", tags = listOfNotNull(_tag.value))
    }

    /** A new, unsaved note with text shared from another app. */
    fun openShared(title: String, body: String) {
        _draft.value = MemoDraft(original = null, title = title, body = body)
    }

    fun open(memo: Memo) {
        _draft.value = MemoDraft.of(memo)
    }

    fun updateTitle(value: String) = _draft.update { it?.copy(title = value) }

    fun updateBody(value: String) = _draft.update { it?.copy(body = value) }

    fun togglePinned() = _draft.update { it?.copy(pinned = !it.pinned) }

    fun setTags(tags: List<String>) = _draft.update { it?.copy(tags = Tags.normalize(tags)) }

    private val savingNew = mutableSetOf<String>()

    /**
     * Called by the editor with whether the note has photos. A new note is saved as soon
     * as it gets its first photo, so the photo always has a note to belong to.
     */
    fun setHasAttachments(has: Boolean) {
        val d = _draft.value ?: return
        if (d.hasAttachments != has) _draft.value = d.copy(hasAttachments = has)
        if (!has || d.original != null || !savingNew.add(d.uid)) return
        viewModelScope.launch {
            val memo = d.toMemo(System.currentTimeMillis())
            val id = dao.insert(memo)
            _draft.update { cur -> if (cur?.uid == d.uid) cur.copy(original = memo.copy(id = id)) else cur }
            savingNew.remove(d.uid)
        }
    }

    /** Saves the draft (if it changed) and closes the editor. An emptied note is removed. */
    fun closeEditor() {
        val d = _draft.value ?: return
        _draft.value = null
        // Not cancelled if the session ends (and this view model with it) mid-write.
        viewModelScope.launch { withContext(NonCancellable) { persist(d) } }
    }

    /** The app is locking: save the open draft now (the editor goes away with the session). */
    suspend fun saveDraftBeforeLock() {
        val d = _draft.value ?: return
        _draft.value = null
        persist(d)
    }

    private suspend fun persist(d: MemoDraft) {
        val original = d.original
        val now = System.currentTimeMillis()
        when {
            original == null && !d.isEmpty -> dao.insert(d.toMemo(now))
            original != null && d.isEmpty -> dao.delete(original)
            original != null && d.differsFrom(original) -> dao.update(d.toMemo(now))
        }
    }

    /** Moves the open note (with any edits) to the trash. Returns it so the caller can offer undo. */
    fun trashOpen(): Memo? {
        val d = _draft.value ?: return null
        _draft.value = null
        if (d.original == null) return null
        val now = System.currentTimeMillis()
        val trashed = d.toMemo(now).copy(deletedAt = now)
        viewModelScope.launch { dao.update(trashed) }
        return trashed
    }

    /** Undo for [trashOpen]. */
    fun restore(memo: Memo) {
        viewModelScope.launch {
            dao.update(memo.copy(deletedAt = null, updatedAt = System.currentTimeMillis()))
        }
    }

    companion object {
        fun factory(dao: MemoDao): ViewModelProvider.Factory = viewModelFactory {
            initializer { MemosViewModel(dao) }
        }
    }
}
