package io.github.redfoxius.mobilememo.ui.secrets

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.redfoxius.mobilememo.data.Secret
import io.github.redfoxius.mobilememo.data.SecretDao
import io.github.redfoxius.mobilememo.data.Tags
import io.github.redfoxius.mobilememo.data.newUid
import io.github.redfoxius.mobilememo.security.PasswordGenerator
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SecretDraft(
    val original: Secret?,
    val name: String = "",
    val username: String = "",
    val password: String = "",
    val url: String = "",
    val notes: String = "",
    val pinned: Boolean = false,
    val tags: List<String> = emptyList(),
    val uid: String = original?.uid ?: newUid(),
    val hasAttachments: Boolean = false,
) {
    val isNew get() = original == null
    val isEmpty get() = listOf(name, username, password, url, notes).all { it.isBlank() } && !hasAttachments

    fun differsFrom(s: Secret) = toSecret(s.updatedAt) != s

    fun toSecret(now: Long): Secret {
        val base = original ?: Secret(
            name = "", username = "", password = "", url = "", notes = "", createdAt = now, updatedAt = now, uid = uid,
        )
        return base.copy(
            name = name.trim(), username = username.trim(), password = password, url = url.trim(), notes = notes,
            pinned = pinned, tags = Tags.normalize(tags), updatedAt = now,
        )
    }

    companion object {
        fun of(s: Secret) = SecretDraft(s, s.name, s.username, s.password, s.url, s.notes, s.pinned, s.tags)
    }
}

class SecretsViewModel(private val dao: SecretDao) : ViewModel() {

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _tag = MutableStateFlow<String?>(null)
    val tag: StateFlow<String?> = _tag.asStateFlow()

    val allTags: StateFlow<List<String>> = dao.observeAll()
        .map { list -> Tags.all(list.map { it.tags }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // Few enough rows to filter in memory; also matches the website, notes and tags.
    val secrets: StateFlow<List<Secret>> = combine(dao.observeAll(), _query, _tag) { all, q, tag ->
        val needle = q.trim()
        all.filter { s ->
            (tag == null || s.tags.any { it.equals(tag, ignoreCase = true) }) &&
                (needle.isEmpty() || (listOf(s.name, s.username, s.url, s.notes) + s.tags)
                    .any { it.contains(needle, ignoreCase = true) })
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun toggleTagFilter(tag: String) = _tag.update { if (it == tag) null else tag }

    fun setQuery(value: String) {
        _query.value = value
    }

    private val _draft = MutableStateFlow<SecretDraft?>(null)
    val draft: StateFlow<SecretDraft?> = _draft.asStateFlow()

    fun openNew() {
        _draft.value = SecretDraft(original = null, tags = listOfNotNull(_tag.value))
    }

    fun open(secret: Secret) {
        _draft.value = SecretDraft.of(secret)
    }

    fun edit(transform: (SecretDraft) -> SecretDraft) = _draft.update { it?.let(transform) }

    fun generatePassword() = edit { it.copy(password = PasswordGenerator.generate()) }

    fun togglePinned() = edit { it.copy(pinned = !it.pinned) }

    fun setTags(tags: List<String>) = edit { it.copy(tags = Tags.normalize(tags)) }

    private val savingNew = mutableSetOf<String>()

    /** As for notes: a new secret is saved as soon as it gets its first photo. */
    fun setHasAttachments(has: Boolean) {
        val d = _draft.value ?: return
        if (d.hasAttachments != has) _draft.value = d.copy(hasAttachments = has)
        if (!has || d.original != null || !savingNew.add(d.uid)) return
        viewModelScope.launch {
            val secret = d.toSecret(System.currentTimeMillis())
            val id = dao.insert(secret)
            _draft.update { cur -> if (cur?.uid == d.uid) cur.copy(original = secret.copy(id = id)) else cur }
            savingNew.remove(d.uid)
        }
    }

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

    private suspend fun persist(d: SecretDraft) {
        val original = d.original
        val now = System.currentTimeMillis()
        when {
            original == null && !d.isEmpty -> dao.insert(d.toSecret(now))
            original != null && d.differsFrom(original) -> dao.update(d.toSecret(now))
        }
    }

    /** Moves the open secret (with any edits) to the trash. Returns it so the caller can offer undo. */
    fun trashOpen(): Secret? {
        val d = _draft.value ?: return null
        _draft.value = null
        if (d.original == null) return null
        val now = System.currentTimeMillis()
        val trashed = d.toSecret(now).copy(deletedAt = now)
        viewModelScope.launch { dao.update(trashed) }
        return trashed
    }

    fun restore(secret: Secret) {
        viewModelScope.launch {
            dao.update(secret.copy(deletedAt = null, updatedAt = System.currentTimeMillis()))
        }
    }

    companion object {
        fun factory(dao: SecretDao): ViewModelProvider.Factory = viewModelFactory {
            initializer { SecretsViewModel(dao) }
        }
    }
}
