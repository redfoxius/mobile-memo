package io.github.redfoxius.mobilememo.ui.secrets

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.redfoxius.mobilememo.data.Secret
import io.github.redfoxius.mobilememo.data.SecretDao
import io.github.redfoxius.mobilememo.security.PasswordGenerator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SecretDraft(
    val original: Secret?,
    val name: String = "",
    val username: String = "",
    val password: String = "",
    val url: String = "",
    val notes: String = "",
) {
    val isNew get() = original == null
    val isEmpty get() = listOf(name, username, password, url, notes).all { it.isBlank() }

    fun differsFrom(s: Secret) =
        s.name != name.trim() || s.username != username.trim() || s.password != password ||
            s.url != url.trim() || s.notes != notes

    companion object {
        fun of(s: Secret) = SecretDraft(s, s.name, s.username, s.password, s.url, s.notes)
    }
}

class SecretsViewModel(private val dao: SecretDao) : ViewModel() {

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    // Few enough rows to filter in memory; also matches the website and notes.
    val secrets: StateFlow<List<Secret>> = combine(dao.observeAll(), _query) { all, q ->
        val needle = q.trim()
        if (needle.isEmpty()) all
        else all.filter { s ->
            listOf(s.name, s.username, s.url, s.notes).any { it.contains(needle, ignoreCase = true) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setQuery(value: String) {
        _query.value = value
    }

    private val _draft = MutableStateFlow<SecretDraft?>(null)
    val draft: StateFlow<SecretDraft?> = _draft.asStateFlow()

    fun openNew() {
        _draft.value = SecretDraft(original = null)
    }

    fun open(secret: Secret) {
        _draft.value = SecretDraft.of(secret)
    }

    fun edit(transform: (SecretDraft) -> SecretDraft) = _draft.update { it?.let(transform) }

    fun generatePassword() = edit { it.copy(password = PasswordGenerator.generate()) }

    fun closeEditor() {
        val d = _draft.value ?: return
        _draft.value = null
        val original = d.original
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            when {
                original == null && !d.isEmpty -> dao.insert(
                    Secret(
                        name = d.name.trim(), username = d.username.trim(), password = d.password,
                        url = d.url.trim(), notes = d.notes, createdAt = now, updatedAt = now,
                    )
                )
                original != null && d.differsFrom(original) -> dao.update(
                    original.copy(
                        name = d.name.trim(), username = d.username.trim(), password = d.password,
                        url = d.url.trim(), notes = d.notes, updatedAt = now,
                    )
                )
            }
        }
    }

    fun deleteOpen(): Secret? {
        val original = _draft.value?.original
        _draft.value = null
        if (original != null) viewModelScope.launch { dao.delete(original) }
        return original
    }

    fun restore(secret: Secret) {
        viewModelScope.launch { dao.insert(secret) }
    }

    companion object {
        fun factory(dao: SecretDao): ViewModelProvider.Factory = viewModelFactory {
            initializer { SecretsViewModel(dao) }
        }
    }
}
