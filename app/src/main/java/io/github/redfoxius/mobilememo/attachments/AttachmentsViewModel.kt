package io.github.redfoxius.mobilememo.attachments

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.redfoxius.mobilememo.data.Attachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class AttachmentsViewModel(private val store: AttachmentStore) : ViewModel() {

    /** Attachment count per note/secret uid, for the list cards. */
    val counts: StateFlow<Map<String, Int>> = store.observeCounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _adding = MutableStateFlow(0)
    /** Photos still being compressed and encrypted. */
    val adding: StateFlow<Int> = _adding.asStateFlow()

    private val _viewing = MutableStateFlow<Attachment?>(null)
    val viewing: StateFlow<Attachment?> = _viewing.asStateFlow()

    private val _errors = Channel<Unit>(Channel.BUFFERED)
    val errors = _errors.receiveAsFlow()

    /** The camera writes here; the file is deleted as soon as it is encrypted. */
    private var pendingCapture: File? = null

    private val perOwner = mutableMapOf<String, StateFlow<List<Attachment>>>()

    /**
     * The photos of one note or secret. Held in this view model's scope, which locking
     * cancels before the database closes: a screen still on display when the app comes
     * back then reads the last list instead of querying a closed database (which crashed
     * the app when it had been locked with a note open).
     */
    fun observeFor(ownerUid: String): StateFlow<List<Attachment>> = perOwner.getOrPut(ownerUid) {
        store.observeFor(ownerUid)
            .catch { e ->
                Log.w("Attachments", "Could not read the photo list", e)
                emit(emptyList())
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    }

    suspend fun thumbnail(attachment: Attachment, maxSide: Int) = store.loadBitmap(attachment, maxSide)

    fun add(ownerUid: String, uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _adding.value += uris.size
            for (uri in uris) {
                try {
                    store.add(ownerUid, uri)
                } catch (e: Exception) {
                    Log.w("Attachments", "Could not add an image", e)
                    _errors.send(Unit)
                } finally {
                    _adding.value -= 1
                }
            }
        }
    }

    /** A content:// uri the camera app may write a photo to. */
    fun newCaptureUri(context: Context): Uri {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        // Leftovers from a capture that never came back.
        dir.listFiles()?.forEach { it.delete() }
        val file = File.createTempFile("capture", ".jpg", dir)
        pendingCapture = file
        return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    fun onCaptured(ownerUid: String, success: Boolean, uri: Uri?) {
        val file = pendingCapture
        pendingCapture = null
        if (!success || uri == null) {
            file?.delete()
            return
        }
        viewModelScope.launch {
            _adding.value += 1
            try {
                store.add(ownerUid, uri, name = "scan.jpg")
            } catch (e: Exception) {
                Log.w("Attachments", "Could not add the photo", e)
                _errors.send(Unit)
            } finally {
                _adding.value -= 1
                // The unencrypted photo must not stay on disk.
                withContext(Dispatchers.IO) { file?.delete() }
            }
        }
    }

    fun view(attachment: Attachment) {
        _viewing.value = attachment
    }

    fun closeViewer() {
        _viewing.value = null
    }

    fun delete(attachment: Attachment) {
        if (_viewing.value == attachment) _viewing.value = null
        viewModelScope.launch { store.delete(attachment) }
    }

    companion object {
        fun factory(store: AttachmentStore): ViewModelProvider.Factory = viewModelFactory {
            initializer { AttachmentsViewModel(store) }
        }
    }
}
