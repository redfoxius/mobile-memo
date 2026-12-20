package io.github.redfoxius.mobilememo.ui.backup

import android.content.ContentResolver
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.redfoxius.mobilememo.attachments.AttachmentStore
import io.github.redfoxius.mobilememo.data.BackupCodec
import io.github.redfoxius.mobilememo.data.InvalidBackupFileException
import io.github.redfoxius.mobilememo.data.MemoDatabase
import io.github.redfoxius.mobilememo.data.WrongBackupPasswordException
import io.github.redfoxius.mobilememo.data.importBackup
import io.github.redfoxius.mobilememo.data.readBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface BackupEvent {
    data object Exported : BackupEvent
    data class Imported(val memos: Int, val todos: Int, val secrets: Int) : BackupEvent
    data object WrongPassword : BackupEvent
    data object InvalidFile : BackupEvent
    data object Failed : BackupEvent
}

/** Which password dialog is open, if any. */
enum class PasswordPrompt { EXPORT, IMPORT }

class BackupViewModel(private val db: MemoDatabase, private val attachments: AttachmentStore) : ViewModel() {

    private val _working = MutableStateFlow(false)
    val working: StateFlow<Boolean> = _working.asStateFlow()

    private val _prompt = MutableStateFlow<PasswordPrompt?>(null)
    val prompt: StateFlow<PasswordPrompt?> = _prompt.asStateFlow()

    private val _events = Channel<BackupEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    // Held in memory only between the password dialog and the file picker.
    private var pendingPassword: CharArray? = null
    private var pendingImportUri: Uri? = null

    /** Export: password first, then the caller opens the "save file" picker. */
    fun startExport() {
        _prompt.value = PasswordPrompt.EXPORT
    }

    fun onExportPassword(password: CharArray) {
        _prompt.value = null
        pendingPassword = password
    }

    /** Import: the caller opens the picker first, then asks for the password. */
    fun onImportFileChosen(uri: Uri) {
        pendingImportUri = uri
        _prompt.value = PasswordPrompt.IMPORT
    }

    fun dismissPrompt() {
        _prompt.value = null
        clearPending()
    }

    fun export(resolver: ContentResolver, uri: Uri?) {
        val password = pendingPassword
        pendingPassword = null
        if (uri == null || password == null) {
            password?.fill('\u0000')
            return
        }
        perform {
            try {
                val bytes = withContext(Dispatchers.IO) { BackupCodec.encode(db.readBackup(attachments), password) }
                withContext(Dispatchers.IO) {
                    resolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
                }
                BackupEvent.Exported
            } finally {
                password.fill('\u0000')
            }
        }
    }

    fun import(resolver: ContentResolver, password: CharArray) {
        _prompt.value = null
        val uri = pendingImportUri ?: return
        pendingImportUri = null
        perform {
            try {
                val data = withContext(Dispatchers.IO) {
                    val bytes = resolver.openInputStream(uri)!!.use { it.readBytes() }
                    BackupCodec.decode(bytes, password)
                }
                db.importBackup(data, attachments)
                BackupEvent.Imported(data.memos.size, data.todos.size, data.secrets.size)
            } finally {
                password.fill('\u0000')
            }
        }
    }

    private fun perform(block: suspend () -> BackupEvent) {
        viewModelScope.launch {
            _working.value = true
            val event = try {
                block()
            } catch (e: WrongBackupPasswordException) {
                BackupEvent.WrongPassword
            } catch (e: InvalidBackupFileException) {
                BackupEvent.InvalidFile
            } catch (e: Exception) {
                Log.e("Backup", "Backup failed", e)
                BackupEvent.Failed
            } finally {
                _working.value = false
            }
            _events.send(event)
        }
    }

    private fun clearPending() {
        pendingPassword?.fill('\u0000')
        pendingPassword = null
        pendingImportUri = null
    }

    override fun onCleared() = clearPending()

    companion object {
        fun factory(db: MemoDatabase, attachments: AttachmentStore): ViewModelProvider.Factory = viewModelFactory {
            initializer { BackupViewModel(db, attachments) }
        }
    }
}
