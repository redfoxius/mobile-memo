package io.github.redfoxius.mobilememo.ui.settings

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.redfoxius.mobilememo.backup.AutoBackup
import io.github.redfoxius.mobilememo.backup.AutoBackupConfig
import io.github.redfoxius.mobilememo.backup.AutoBackupResult
import io.github.redfoxius.mobilememo.backup.BackupInterval
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AutoBackupViewModel(private val autoBackup: AutoBackup) : ViewModel() {

    val config: StateFlow<AutoBackupConfig> = autoBackup.config
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AutoBackupConfig())

    private val _working = MutableStateFlow(false)
    val working: StateFlow<Boolean> = _working.asStateFlow()

    private val _passwordPrompt = MutableStateFlow(false)
    val passwordPrompt: StateFlow<Boolean> = _passwordPrompt.asStateFlow()

    private val _results = Channel<AutoBackupResult>(Channel.BUFFERED)
    val results = _results.receiveAsFlow()

    fun setEnabled(enabled: Boolean) = act {
        autoBackup.setEnabled(enabled)
        // Turning it on makes the first backup right away if everything is set.
        if (enabled) autoBackup.runIfDue()
    }

    fun setInterval(interval: BackupInterval) = act { autoBackup.setInterval(interval) }

    fun setFolder(uri: Uri) = act {
        autoBackup.setFolder(uri)
        autoBackup.runIfDue()
    }

    fun askPassword() {
        _passwordPrompt.value = true
    }

    fun dismissPassword() {
        _passwordPrompt.value = false
    }

    fun setPassword(password: CharArray) {
        _passwordPrompt.value = false
        act {
            autoBackup.setPassword(password)
            autoBackup.runIfDue()
        }
    }

    fun backupNow() = act { _results.send(autoBackup.backupNow()) }

    private fun act(block: suspend () -> Unit) {
        viewModelScope.launch {
            _working.value = true
            try {
                block()
            } catch (e: Exception) {
                Log.e("AutoBackup", "Settings action failed", e)
            } finally {
                _working.value = false
            }
        }
    }

    companion object {
        fun factory(autoBackup: AutoBackup): ViewModelProvider.Factory = viewModelFactory {
            initializer { AutoBackupViewModel(autoBackup) }
        }
    }
}
