package io.github.redfoxius.mobilememo.ui.settings

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.redfoxius.mobilememo.sync.FileSync
import io.github.redfoxius.mobilememo.sync.SyncConfig
import io.github.redfoxius.mobilememo.sync.SyncError
import io.github.redfoxius.mobilememo.sync.SyncResult
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface SyncEvent {
    data class Result(val result: SyncResult) : SyncEvent
    data class PasswordRejected(val error: SyncError) : SyncEvent
}

class SyncViewModel(private val sync: FileSync) : ViewModel() {

    val config: StateFlow<SyncConfig> = sync.config
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SyncConfig())

    private val _working = MutableStateFlow(false)
    val working: StateFlow<Boolean> = _working.asStateFlow()

    private val _passwordPrompt = MutableStateFlow(false)
    val passwordPrompt: StateFlow<Boolean> = _passwordPrompt.asStateFlow()

    private val _events = Channel<SyncEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    fun setEnabled(enabled: Boolean) = act {
        sync.setEnabled(enabled)
        if (enabled) _events.send(SyncEvent.Result(sync.syncNow()))
    }

    fun setFolder(uri: Uri) = act { sync.setFolder(uri) }

    fun askPassword() {
        _passwordPrompt.value = true
    }

    fun dismissPassword() {
        _passwordPrompt.value = false
    }

    fun setPassword(password: CharArray) {
        _passwordPrompt.value = false
        act {
            val error = sync.setPassword(password)
            if (error != null) _events.send(SyncEvent.PasswordRejected(error))
            else if (config.value.enabled) _events.send(SyncEvent.Result(sync.syncNow()))
        }
    }

    fun syncNow() = act { _events.send(SyncEvent.Result(sync.syncNow())) }

    private fun act(block: suspend () -> Unit) {
        viewModelScope.launch {
            _working.value = true
            try {
                block()
            } catch (e: Exception) {
                Log.e("FileSync", "Settings action failed", e)
            } finally {
                _working.value = false
            }
        }
    }

    companion object {
        fun factory(sync: FileSync): ViewModelProvider.Factory = viewModelFactory {
            initializer { SyncViewModel(sync) }
        }
    }
}
