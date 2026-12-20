package io.github.redfoxius.mobilememo.ui.settings

import android.content.ContentResolver
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.redfoxius.mobilememo.data.SecretDao
import io.github.redfoxius.mobilememo.transfer.ExportFormat
import io.github.redfoxius.mobilememo.transfer.Transfer
import io.github.redfoxius.mobilememo.transfer.TransferException
import io.github.redfoxius.mobilememo.transfer.TransferProblem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface TransferEvent {
    data class Imported(val added: Int, val duplicates: Int, val unsupported: Int) : TransferEvent
    data class Exported(val count: Int) : TransferEvent
    data object NothingToExport : TransferEvent
    data class Problem(val problem: TransferProblem) : TransferEvent
    data object Failed : TransferEvent
}

/** Which password dialog is open. */
sealed interface TransferPrompt {
    data object Import : TransferPrompt
    data class Export(val format: ExportFormat) : TransferPrompt
}

/** Moves secrets in from and out to KeePass and Bitwarden files. */
class TransferViewModel(private val dao: SecretDao) : ViewModel() {

    private val _working = MutableStateFlow(false)
    val working: StateFlow<Boolean> = _working.asStateFlow()

    private val _prompt = MutableStateFlow<TransferPrompt?>(null)
    val prompt: StateFlow<TransferPrompt?> = _prompt.asStateFlow()

    private val _events = Channel<TransferEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var pendingFile: ByteArray? = null
    private var pendingPassword: CharArray? = null
    private var pendingFormat: ExportFormat? = null

    /** Step 1 of import: the user picked a file. Asks for a password only if the file needs one. */
    fun onImportFile(resolver: ContentResolver, uri: Uri) = perform {
        val bytes = withContext(Dispatchers.IO) { resolver.openInputStream(uri)!!.use { it.readBytes() } }
        if (Transfer.needsPassword(bytes)) {
            pendingFile = bytes
            _prompt.value = TransferPrompt.Import
            null
        } else {
            importBytes(bytes, null)
        }
    }

    /** Step 2 of import, for KeePass and password-protected Bitwarden files. */
    fun onImportPassword(password: CharArray) {
        _prompt.value = null
        val bytes = pendingFile ?: return
        pendingFile = null
        perform {
            try {
                importBytes(bytes, password)
            } finally {
                password.fill('\u0000')
            }
        }
    }

    /** Export: password first, then the caller opens the "save file" picker. */
    fun startExport(format: ExportFormat) {
        _prompt.value = TransferPrompt.Export(format)
    }

    fun onExportPassword(password: CharArray) {
        val format = (_prompt.value as? TransferPrompt.Export)?.format ?: return
        _prompt.value = null
        pendingPassword = password
        pendingFormat = format
    }

    fun export(resolver: ContentResolver, uri: Uri?) {
        val password = pendingPassword
        val format = pendingFormat
        pendingPassword = null
        pendingFormat = null
        if (uri == null || password == null || format == null) {
            password?.fill('\u0000')
            return
        }
        perform {
            try {
                val secrets = dao.getAll()
                if (secrets.isEmpty()) return@perform TransferEvent.NothingToExport
                val bytes = withContext(Dispatchers.Default) { Transfer.write(format, secrets, password) }
                withContext(Dispatchers.IO) {
                    resolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
                }
                TransferEvent.Exported(secrets.size)
            } finally {
                password.fill('\u0000')
            }
        }
    }

    fun dismissPrompt() {
        _prompt.value = null
        pendingFile = null
        pendingPassword?.fill('\u0000')
        pendingPassword = null
        pendingFormat = null
    }

    private suspend fun importBytes(bytes: ByteArray, password: CharArray?): TransferEvent {
        // KeePass key derivation (Argon2) is CPU-heavy.
        val result = withContext(Dispatchers.Default) { Transfer.read(bytes, password) }
        val fresh = Transfer.withoutDuplicates(result.secrets, dao.getAll())
        val now = System.currentTimeMillis()
        dao.insertAll(fresh.map { it.toSecret(now) })
        return TransferEvent.Imported(
            added = fresh.size,
            duplicates = result.secrets.size - fresh.size,
            unsupported = result.skippedItems,
        )
    }

    /** Runs [block] with a progress flag; a null result means "nothing to report yet". */
    private fun perform(block: suspend () -> TransferEvent?) {
        viewModelScope.launch {
            _working.value = true
            val event = try {
                block()
            } catch (e: TransferException) {
                TransferEvent.Problem(e.problem)
            } catch (e: Exception) {
                Log.e("Transfer", "Transfer failed", e)
                TransferEvent.Failed
            } finally {
                _working.value = false
            }
            if (event != null) _events.send(event)
        }
    }

    override fun onCleared() = dismissPrompt()

    companion object {
        fun factory(dao: SecretDao): ViewModelProvider.Factory = viewModelFactory {
            initializer { TransferViewModel(dao) }
        }
    }
}
